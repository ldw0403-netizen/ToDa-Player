package com.todaplayer.app;

import java.io.*;
import java.net.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import javax.net.ssl.*;

/**
 * Chromecast 송신(자체 구현).
 * 공개된 Cast 프로토콜(포트 8009 TLS + CastMessage protobuf 프레이밍 +
 * connection/heartbeat/receiver/media 네임스페이스)만으로 새로 작성했다.
 * Google Cast SDK(AAR 다수 + 리소스 병합)를 수동 빌드에 넣는 대신,
 * 의존성 없이 순수 Java로 기본 미디어 수신기(CC1AD845)에 LOAD 한다.
 * 기기 탐색은 MainActivity가 Android NsdManager(_googlecast._tcp)로 한다.
 */
public class Chromecast {
    public static class Device {
        public String name, host; public int port = 8009;
        public Device(String name, String host, int port) {
            this.name = name; this.host = host; this.port = port > 0 ? port : 8009;
        }
        public String toString() { return name + "@" + host + ":" + port; }
    }
    public static class CastException extends Exception {
        public CastException(String m) { super(m); }
    }

    static final String NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    static final String NS_HEARTBEAT  = "urn:x-cast:com.google.cast.tp.heartbeat";
    static final String NS_RECEIVER   = "urn:x-cast:com.google.cast.receiver";
    static final String NS_MEDIA      = "urn:x-cast:com.google.cast.media";
    static final String DEFAULT_RECEIVER = "CC1AD845";
    static final String SENDER = "sender-0";
    static final String RECEIVER = "receiver-0";

    private final Device device;
    private SSLSocket socket;
    private InputStream in; private OutputStream out;
    private volatile boolean open = false;
    private String transportId = null, sessionId = null;
    private volatile long mediaSessionId = 0;
    private int requestSeq = 1;
    private Thread reader, heartbeat;
    private final Object writeLock = new Object();

    // 수신기가 알려주는 현재 상태(폴링 표시용)
    public volatile String playerState = "";
    public volatile double currentTimeSec = -1, durationSec = -1, volumeLevel = -1;
    public volatile boolean volumeMuted = false;
    public volatile String lastError = "";
    public volatile String closeReason = "", idleReason = "";
    public volatile boolean receiverExited = false;
    public volatile long lastMessageAt = 0;

    public Chromecast(Device device) { this.device = device; }
    public Device device() { return device; }
    public boolean isOpen() { return open; }

    /* ---------- CastMessage protobuf 프레이밍 ---------- */
    static void writeVarint(ByteArrayOutputStream b, long v) {
        while (true) {
            int cur = (int) (v & 0x7f); v >>>= 7;
            if (v == 0) { b.write(cur); return; }
            b.write(cur | 0x80);
        }
    }
    static byte[] encodeMessage(String source, String dest, String ns, String payloadUtf8) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try {
            body.write(0x08); writeVarint(body, 0);                    // protocol_version
            writeStringField(body, 2, source);
            writeStringField(body, 3, dest);
            writeStringField(body, 4, ns);
            body.write(0x28); writeVarint(body, 0);                    // payload_type STRING
            writeStringField(body, 6, payloadUtf8 == null ? "" : payloadUtf8);
        } catch (IOException ignored) {}
        byte[] b = body.toByteArray();
        ByteArrayOutputStream framed = new ByteArrayOutputStream();
        framed.write((b.length >>> 24) & 0xff); framed.write((b.length >>> 16) & 0xff);
        framed.write((b.length >>> 8) & 0xff); framed.write(b.length & 0xff);
        framed.write(b, 0, b.length);
        return framed.toByteArray();
    }
    static void writeStringField(ByteArrayOutputStream b, int field, String s) throws IOException {
        byte[] data = s.getBytes("UTF-8");
        writeVarint(b, ((long) field << 3) | 2);
        writeVarint(b, data.length);
        b.write(data);
    }
    static class Message { String source = "", dest = "", ns = "", payload = ""; }
    static Message decodeMessage(byte[] b) {
        Message m = new Message();
        int[] pos = {0};
        while (pos[0] < b.length) {
            long tag = readVarint(b, pos);
            int field = (int) (tag >>> 3), wire = (int) (tag & 7);
            if (wire == 0) { readVarint(b, pos); }
            else if (wire == 2) {
                int len = (int) readVarint(b, pos);
                if (len < 0 || pos[0] + len > b.length) break;
                String s;
                try { s = new String(b, pos[0], len, "UTF-8"); }
                catch (Exception e) { s = ""; }
                pos[0] += len;
                if (field == 2) m.source = s;
                else if (field == 3) m.dest = s;
                else if (field == 4) m.ns = s;
                else if (field == 6) m.payload = s;
            } else if (wire == 1) pos[0] += 8;
            else if (wire == 5) pos[0] += 4;
            else break;
        }
        return m;
    }
    static long readVarint(byte[] b, int[] pos) {
        long v = 0; int shift = 0;
        while (pos[0] < b.length) {
            int cur = b[pos[0]++] & 0xff;
            v |= (long) (cur & 0x7f) << shift;
            if ((cur & 0x80) == 0) break;
            shift += 7;
            if (shift > 63) break;
        }
        return v;
    }

    /* ---------- JSON 최소 도구 ---------- */
    static String jsonEsc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.toString();
    }
    static String jsonStr(String json, String key) {
        if (json == null) return null;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            .matcher(json);
        if (!m.find()) return null;
        return m.group(1).replace("\\\"", "\"").replace("\\\\", "\\").replace("\\/", "/");
    }
    static double jsonNum(String json, String key, double def) {
        if (json == null) return def;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)")
            .matcher(json);
        if (!m.find()) return def;
        try { return Double.parseDouble(m.group(1)); } catch (Exception e) { return def; }
    }
    static String buildLoadJson(int requestId, String url, String mime, String title,
                                String subtitleUrl, double startSec, double durationSec) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"type\":\"LOAD\",\"requestId\":").append(requestId);
        sb.append(",\"autoplay\":true");
        if (startSec > 1) sb.append(",\"currentTime\":").append(startSec);
        if (subtitleUrl != null && !subtitleUrl.isEmpty()) sb.append(",\"activeTrackIds\":[1]");
        sb.append(",\"media\":{\"contentId\":\"").append(jsonEsc(url)).append("\"");
        sb.append(",\"contentType\":\"").append(jsonEsc(mime == null || mime.isEmpty()
            ? "video/mp4" : mime)).append("\"");
        sb.append(",\"streamType\":\"BUFFERED\"");
        if (durationSec > 0) sb.append(",\"duration\":").append(durationSec);
        sb.append(",\"metadata\":{\"type\":1,\"title\":\"").append(jsonEsc(title)).append("\"}");
        if (subtitleUrl != null && !subtitleUrl.isEmpty()) {
            sb.append(",\"tracks\":[{\"trackId\":1,\"type\":\"TEXT\"");
            sb.append(",\"trackContentId\":\"").append(jsonEsc(subtitleUrl)).append("\"");
            sb.append(",\"trackContentType\":\"text/vtt\",\"subtype\":\"SUBTITLES\"");
            sb.append(",\"name\":\"한국어\",\"language\":\"ko-KR\"}]");
            sb.append(",\"textTrackStyle\":{\"backgroundColor\":\"#00000000\",\"foregroundColor\":\"#FFFFFFFF\"")
              .append(",\"edgeType\":\"OUTLINE\",\"edgeColor\":\"#000000FF\"")
              .append(",\"fontScale\":1.0,\"fontStyle\":\"NORMAL\"}");
        }
        sb.append("}}");
        return sb.toString();
    }

    /* ---------- 연결 ---------- */
    public void connect() throws CastException {
        try {
            TrustManager[] tm = new TrustManager[]{ new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) {}
                public void checkServerTrusted(X509Certificate[] c, String a) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tm, new java.security.SecureRandom());
            socket = (SSLSocket) ctx.getSocketFactory().createSocket();
            socket.connect(new InetSocketAddress(device.host, device.port), 8000);
            socket.setSoTimeout(0);
            socket.startHandshake();
            in = socket.getInputStream(); out = socket.getOutputStream();
            open = true;
            reader = new Thread(this::readLoop, "toda-cast-reader");
            reader.setDaemon(true); reader.start();
            heartbeat = new Thread(this::heartbeatLoop, "toda-cast-heartbeat");
            heartbeat.setDaemon(true); heartbeat.start();
            send(RECEIVER, NS_CONNECTION, "{\"type\":\"CONNECT\"}");
        } catch (CastException e) { throw e; }
        catch (Exception e) {
            closeQuietly();
            throw new CastException("TV에 연결하지 못했어요. (" + e.getMessage() + ")");
        }
    }
    private void send(String dest, String ns, String payload) throws CastException {
        if (!open || out == null) throw new CastException("TV 연결이 끊겼어요.");
        synchronized (writeLock) {
            try { out.write(encodeMessage(SENDER, dest, ns, payload)); out.flush(); }
            catch (IOException e) { open = false; throw new CastException("TV로 보내지 못했어요."); }
        }
    }
    private void heartbeatLoop() {
        while (open) {
            try {
                Thread.sleep(5000);
                if (open && lastMessageAt > 0
                        && System.currentTimeMillis() - lastMessageAt > 20000) {
                    closeReason = "TV 응답이 끊겼어요(heartbeat).";
                    closeQuietly(); return;
                }
                if (open) send(RECEIVER, NS_HEARTBEAT, "{\"type\":\"PING\"}");
            } catch (Exception e) { return; }
        }
    }
    private void readLoop() {
        try {
            byte[] hdr = new byte[4];
            while (open) {
                if (!readFully(hdr)) break;
                int len = ((hdr[0] & 0xff) << 24) | ((hdr[1] & 0xff) << 16)
                        | ((hdr[2] & 0xff) << 8) | (hdr[3] & 0xff);
                if (len <= 0 || len > 1024 * 1024) break;
                byte[] body = new byte[len];
                if (!readFully(body)) break;
                Message m = decodeMessage(body);
                onMessage(m);
            }
        } catch (Exception e) {
            if (closeReason.isEmpty()) closeReason = "TV 연결 오류: " + e.getMessage();
        }
        if (closeReason.isEmpty()) closeReason = "TV가 연결을 종료했어요.";
        open = false;
        synchronized (this) { notifyAll(); }
    }
    private boolean readFully(byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }
    private void onMessage(Message m) {
        lastMessageAt = System.currentTimeMillis();
        String p = m.payload == null ? "" : m.payload;
        String type = jsonStr(p, "type");
        if (NS_HEARTBEAT.equals(m.ns)) {
            if ("PING".equals(type)) {
                try { send(RECEIVER, NS_HEARTBEAT, "{\"type\":\"PONG\"}"); }
                catch (Exception ignored) {}
            }
            return;
        }
        if (NS_RECEIVER.equals(m.ns) && "RECEIVER_STATUS".equals(type)) {
            String tid = jsonStr(p, "transportId");
            String sid = jsonStr(p, "sessionId");
            if (tid == null && transportId != null && !p.contains("\"applications\"")) {
                // applications가 비어 수신기 앱이 종료된 상태
            }
            if (tid != null) transportId = tid;
            if (sid != null) sessionId = sid;
            double lv = jsonNum(p, "level", -1);
            if (lv >= 0) volumeLevel = lv;
            volumeMuted = p.contains("\"muted\":true");
            if (transportId != null && p.replace(" ", "").contains("\"applications\":[]")) {
                receiverExited = true;
                closeReason = "TV 수신기 앱이 종료됐어요.";
                transportId = null;
            }
        }
        if (NS_MEDIA.equals(m.ns)) {
            if ("MEDIA_STATUS".equals(type)) {
                String ps = jsonStr(p, "playerState");
                String idle = jsonStr(p, "idleReason");
                if (idle != null) idleReason = idle;
                if (ps != null) playerState = ps;
                double ct = jsonNum(p, "currentTime", -1);
                if (ct >= 0) currentTimeSec = ct;
                double dur = jsonNum(p, "duration", -1);
                if (dur > 0) durationSec = dur;
                double msid = jsonNum(p, "mediaSessionId", 0);
                if (msid > 0) mediaSessionId = (long) msid;
                double lv = jsonNum(p, "level", -1);
                if (lv >= 0) volumeLevel = lv;
            } else if ("LOAD_FAILED".equals(type) || "LOAD_CANCELLED".equals(type)
                    || "INVALID_REQUEST".equals(type) || "INVALID_PLAYER_STATE".equals(type)) {
                lastError = type;
                String reason = jsonStr(p, "reason");
                if (reason != null) lastError = type + " " + reason;
            }
        }
        synchronized (this) { notifyAll(); }
    }
    private boolean waitFor(long timeoutMs, java.util.function.BooleanSupplier cond) {
        long end = System.currentTimeMillis() + timeoutMs;
        synchronized (this) {
            while (!cond.getAsBoolean()) {
                long left = end - System.currentTimeMillis();
                if (left <= 0 || !open) return cond.getAsBoolean();
                try { wait(Math.min(left, 500)); } catch (InterruptedException e) { return false; }
            }
            return true;
        }
    }

    /** 기본 미디어 수신기 실행 후 미디어 채널 연결. */
    public void launch() throws CastException {
        if (!open) connect();
        transportId = null;
        send(RECEIVER, NS_RECEIVER,
            "{\"type\":\"LAUNCH\",\"appId\":\"" + DEFAULT_RECEIVER
            + "\",\"requestId\":" + (requestSeq++) + "}");
        boolean ok = waitFor(20000, () -> transportId != null);
        if (!ok) throw new CastException("TV 수신기가 응답하지 않아요. TV 전원과 같은 Wi-Fi인지 확인해 주세요.");
        send(transportId, NS_CONNECTION, "{\"type\":\"CONNECT\"}");
    }

    /** 영상 LOAD. 재생/버퍼링 상태가 될 때까지 기다리고, 거부되면 사유를 던진다. */
    public void load(String url, String mime, String title, String subtitleUrl,
                     double startSec, double durationSec) throws CastException {
        load(url, mime, title, subtitleUrl, startSec, durationSec, null, false);
    }

    /** mediaHits: 로컬 서버 영상 요청 수 공급자(서버 접속 불가/방화벽 구분용) */
    public void load(String url, String mime, String title, String subtitleUrl,
                     double startSec, double durationSec,
                     java.util.function.IntSupplier mediaHits,
                     boolean expectServerHit) throws CastException {
        if (transportId == null) launch();
        lastError = ""; playerState = ""; idleReason = "";
        if (durationSec > 0) this.durationSec = durationSec;
        send(transportId, NS_MEDIA,
            buildLoadJson(requestSeq++, url, mime, title, subtitleUrl, startSec, durationSec));
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < 25000) {
            if (!lastError.isEmpty())
                throw new CastException("TV가 재생을 거부했어요. (" + lastError
                    + ") 코덱·컨테이너가 TV와 안 맞을 수 있어요.");
            if (!open || receiverExited)
                throw new CastException(closeReason.isEmpty()
                    ? "TV가 연결을 종료했어요." : closeReason);
            if ("PLAYING".equals(playerState) || "PAUSED".equals(playerState)) return;
            long elapsed = System.currentTimeMillis() - t0;
            int hits = mediaHits != null ? mediaHits.getAsInt() : -1;
            if ("BUFFERING".equals(playerState) && elapsed > 3000
                    && (!expectServerHit || hits > 0)) return;
            if (expectServerHit && hits == 0 && elapsed > 12000)
                throw new CastException("TV가 파일 주소에 접속하지 못했어요. "
                    + "같은 Wi-Fi인지 확인해 주세요.");
            waitFor(300, () -> false);
        }
        throw new CastException("TV 재생 시작이 확인되지 않아요. (상태 "
            + (playerState.isEmpty() ? "없음" : playerState) + ", 서버 접속 "
            + (mediaHits != null && mediaHits.getAsInt() > 0 ? "있음" : "없음") + ")");
    }

    private void mediaCmd(String json) throws CastException {
        if (transportId == null) throw new CastException("TV 연결이 없어요.");
        send(transportId, NS_MEDIA, json);
    }
    private String mediaBase(String type) {
        return "{\"type\":\"" + type + "\",\"mediaSessionId\":" + mediaSessionId
            + ",\"requestId\":" + (requestSeq++);
    }
    public void play() throws CastException { mediaCmd(mediaBase("PLAY") + "}"); }
    public void pause() throws CastException { mediaCmd(mediaBase("PAUSE") + "}"); }
    public void seek(double sec) throws CastException {
        mediaCmd(mediaBase("SEEK") + ",\"currentTime\":" + Math.max(0, sec)
            + ",\"resumeState\":\"PLAYBACK_START\"}");
        currentTimeSec = Math.max(0, sec);
    }
    public void stopMedia() throws CastException { mediaCmd(mediaBase("STOP") + "}"); }
    /** LOAD 뒤 자막 트랙을 명시적으로 활성화(트랙이 있어도 비활성인 경우 대비). */
    public void editTracks(int trackId) throws CastException {
        mediaCmd(mediaBase("EDIT_TRACKS_INFO")
            + ",\"activeTrackIds\":[" + trackId + "]}");
    }
    public void requestStatus() {
        try { mediaCmd("{\"type\":\"GET_STATUS\",\"requestId\":" + (requestSeq++) + "}"); }
        catch (Exception ignored) {}
        try {
            send(RECEIVER, NS_RECEIVER,
                "{\"type\":\"GET_STATUS\",\"requestId\":" + (requestSeq++) + "}");
        } catch (Exception ignored) {}
    }
    public void setVolume(double level) throws CastException {
        double lv = Math.max(0, Math.min(1, level));
        send(RECEIVER, NS_RECEIVER,
            "{\"type\":\"SET_VOLUME\",\"volume\":{\"level\":" + lv
            + "},\"requestId\":" + (requestSeq++) + "}");
        volumeLevel = lv;
    }
    public boolean isPlaying() {
        return "PLAYING".equals(playerState) || "BUFFERING".equals(playerState);
    }
    public void disconnect() {
        try { if (open && transportId != null) stopMedia(); }
        catch (Exception ignored) {}
        try {
            if (open && sessionId != null)
                send(RECEIVER, NS_RECEIVER,
                    "{\"type\":\"STOP\",\"sessionId\":\"" + jsonEsc(sessionId)
                    + "\",\"requestId\":" + (requestSeq++) + "}");
        } catch (Exception ignored) {}
        try { if (open) send(RECEIVER, NS_CONNECTION, "{\"type\":\"CLOSE\"}"); }
        catch (Exception ignored) {}
        // STOP/CLOSE가 TLS로 나가기 전에 소켓을 닫으면 TV가 계속 재생한다.
        try { Thread.sleep(200); } catch (Exception ignored) {}
        closeQuietly();
    }
    private void closeQuietly() {
        open = false;
        try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        socket = null;
    }
}
