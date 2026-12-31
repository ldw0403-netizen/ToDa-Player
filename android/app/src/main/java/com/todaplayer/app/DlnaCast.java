package com.todaplayer.app;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DLNA/UPnP 네트워크 영상 전송. 공개 표준(SSDP 탐색 + AVTransport SOAP 제어)만으로
 * 새로 구현했다. 외부 SDK 없이 순수 Java 소켓/XML로 동작한다.
 */
public final class DlnaCast {
    private DlnaCast() {}

    public static final String AVT_TYPE = "urn:schemas-upnp-org:service:AVTransport:1";
    public static final String RENDERER_TYPE = "urn:schemas-upnp-org:device:MediaRenderer:1";

    public static final class Device {
        public String name = "";
        public String location = "";
        public String controlUrl = "";
        public String serviceType = AVT_TYPE;
        public String host = "";
        public String toString() { return name + " <" + controlUrl + ">"; }
    }

    public static final class CastException extends Exception {
        public CastException(String msg) { super(msg); }
    }

    // ---------- SSDP 탐색 ----------
    public static String buildSearch(String st, int mx) {
        return "M-SEARCH * HTTP/1.1\r\n"
            + "HOST: 239.255.255.250:1900\r\n"
            + "MAN: \"ssdp:discover\"\r\n"
            + "MX: " + mx + "\r\n"
            + "ST: " + st + "\r\n"
            + "USER-AGENT: ToDaPlayer/1.9.5 UPnP/1.0\r\n\r\n";
    }

    public static Map<String, String> parseSsdpHeaders(String text) {
        Map<String, String> h = new HashMap<>();
        if (text == null) return h;
        for (String line : text.split("\r\n|\n")) {
            int i = line.indexOf(':');
            if (i <= 0) continue;
            h.put(line.substring(0, i).trim().toUpperCase(Locale.US),
                  line.substring(i + 1).trim());
        }
        return h;
    }

    /** LAN에서 MediaRenderer(AVTransport 보유) 기기를 찾는다. 블로킹 호출. */
    public static List<Device> discover(int timeoutMs) {
        Map<String, Device> found = new LinkedHashMap<>();
        MulticastSocket sock = null;
        try {
            sock = new MulticastSocket();
            sock.setSoTimeout(400);
            InetAddress group = InetAddress.getByName("239.255.255.250");
            String[] targets = {RENDERER_TYPE, AVT_TYPE};
            for (String st : targets) {
                byte[] data = buildSearch(st, 2).getBytes(StandardCharsets.UTF_8);
                sock.send(new DatagramPacket(data, data.length, group, 1900));
            }
            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] buf = new byte[8192];
            java.util.Set<String> locations = new java.util.HashSet<>();
            while (System.currentTimeMillis() < deadline) {
                try {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    sock.receive(p);
                    String text = new String(p.getData(), p.getOffset(), p.getLength(),
                        StandardCharsets.UTF_8);
                    Map<String, String> h = parseSsdpHeaders(text);
                    String loc = h.get("LOCATION");
                    if (loc == null || loc.isEmpty() || !locations.add(loc)) continue;
                    Device d = fetchDescription(loc);
                    if (d != null && !d.controlUrl.isEmpty())
                        found.put(d.controlUrl, d);
                } catch (java.net.SocketTimeoutException e) {
                    // 계속 대기
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            if (sock != null) try { sock.close(); } catch (Exception ignored) {}
        }
        List<Device> out = new ArrayList<>(found.values());
        Collections.sort(out, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return out;
    }

    public static Device fetchDescription(String location) {
        try {
            HttpResult r = httpRequest("GET", location, null, null, 3000);
            if (r.code != 200) return null;
            return parseDescription(location, r.body);
        } catch (Exception e) { return null; }
    }

    static final class HttpResult { int code; String body = ""; }

    /** LAN 기기용 원시 소켓 HTTP. 프록시/시스템 설정을 타지 않고 헤더를 그대로 보낸다. */
    static HttpResult httpRequest(String method, String url, byte[] data,
                                  Map<String, String> headers, int timeoutMs)
            throws IOException {
        URL u = new URL(url);
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : 80;
        String path = u.getFile() == null || u.getFile().isEmpty() ? "/" : u.getFile();
        try (Socket sock = new Socket()) {
            sock.connect(new InetSocketAddress(host, port), timeoutMs);
            sock.setSoTimeout(timeoutMs);
            OutputStream out = new BufferedOutputStream(sock.getOutputStream());
            StringBuilder sb = new StringBuilder();
            sb.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            sb.append("Host: ").append(host);
            if (u.getPort() > 0) sb.append(':').append(port);
            sb.append("\r\nUser-Agent: ToDaPlayer/1.9.5 UPnP/1.0\r\n");
            sb.append("Connection: close\r\n");
            if (headers != null) for (Map.Entry<String, String> e : headers.entrySet())
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            if (data != null) sb.append("Content-Length: ").append(data.length).append("\r\n");
            sb.append("\r\n");
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            if (data != null) out.write(data);
            out.flush();
            InputStream in = new BufferedInputStream(sock.getInputStream());
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) {
                all.write(buf, 0, n);
                if (all.size() > 1024 * 1024) break;
            }
            byte[] raw = all.toByteArray();
            int split = indexOfHeaderEnd(raw);
            if (split < 0) throw new IOException("Invalid Http response");
            String head = new String(raw, 0, split, StandardCharsets.UTF_8);
            HttpResult r = new HttpResult();
            Matcher cm = Pattern.compile("HTTP/\\S+\\s+(\\d+)").matcher(head);
            r.code = cm.find() ? Integer.parseInt(cm.group(1)) : 0;
            byte[] bodyBytes = java.util.Arrays.copyOfRange(raw, split + 4, raw.length);
            if (head.toLowerCase(Locale.US).contains("transfer-encoding: chunked"))
                bodyBytes = dechunk(bodyBytes);
            r.body = new String(bodyBytes, StandardCharsets.UTF_8);
            return r;
        }
    }
    private static int indexOfHeaderEnd(byte[] b) {
        for (int i = 0; i + 3 < b.length; i++)
            if (b[i] == '\r' && b[i+1] == '\n' && b[i+2] == '\r' && b[i+3] == '\n') return i;
        return -1;
    }
    private static byte[] dechunk(byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int pos = 0;
        while (pos < b.length) {
            int eol = -1;
            for (int i = pos; i + 1 < b.length; i++)
                if (b[i] == '\r' && b[i+1] == '\n') { eol = i; break; }
            if (eol < 0) break;
            String sizeStr = new String(b, pos, eol - pos, StandardCharsets.UTF_8).trim();
            int semi = sizeStr.indexOf(';');
            if (semi >= 0) sizeStr = sizeStr.substring(0, semi);
            int size;
            try { size = Integer.parseInt(sizeStr, 16); } catch (Exception e) { break; }
            if (size <= 0) break;
            int start = eol + 2;
            out.write(b, start, Math.min(size, b.length - start));
            pos = start + size + 2;
        }
        return out.toByteArray();
    }

    public static Device parseDescription(String location, String xml) {
        if (xml == null) return null;
        Device d = new Device();
        d.location = location;
        try { d.host = new URL(location).getHost(); } catch (Exception ignored) {}
        String base = tagText(xml, "URLBase");
        if (base == null || base.trim().isEmpty()) base = location;
        // friendlyName은 MediaRenderer device 블록 우선, 없으면 첫 번째
        d.name = firstTagText(xml, "friendlyName");
        if (d.name == null || d.name.isEmpty()) d.name = d.host;
        d.name = xmlUnescape(d.name.trim());
        // AVTransport 서비스 블록 찾기
        Matcher sm = Pattern.compile("(?is)<service>(.*?)</service>").matcher(xml);
        while (sm.find()) {
            String block = sm.group(1);
            String type = tagText(block, "serviceType");
            if (type == null || !type.contains("AVTransport")) continue;
            String control = tagText(block, "controlURL");
            if (control == null || control.trim().isEmpty()) continue;
            d.serviceType = type.trim();
            d.controlUrl = resolveUrl(base.trim(), control.trim());
            return d;
        }
        return null;
    }

    public static String resolveUrl(String base, String rel) {
        try { return new URL(new URL(base), rel).toString(); }
        catch (Exception e) { return rel; }
    }

    static String tagText(String xml, String tag) {
        Matcher m = Pattern.compile("(?is)<(?:[A-Za-z0-9_-]+:)?" + Pattern.quote(tag)
            + "(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_-]+:)?" + Pattern.quote(tag) + ">")
            .matcher(xml);
        return m.find() ? m.group(1) : null;
    }
    static String firstTagText(String xml, String tag) { return tagText(xml, tag); }

    // ---------- AVTransport SOAP ----------
    public static String buildSoap(String serviceType, String action,
                                   LinkedHashMap<String, String> args) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>");
        sb.append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"")
          .append(" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
          .append("<s:Body>");
        sb.append("<u:").append(action).append(" xmlns:u=\"").append(serviceType).append("\">");
        if (args != null) for (Map.Entry<String, String> e : args.entrySet()) {
            sb.append('<').append(e.getKey()).append('>')
              .append(xmlEscape(e.getValue() == null ? "" : e.getValue()))
              .append("</").append(e.getKey()).append('>');
        }
        sb.append("</u:").append(action).append("></s:Body></s:Envelope>");
        return sb.toString();
    }

    public static String soap(Device d, String action, LinkedHashMap<String, String> args)
            throws CastException {
        String body = buildSoap(d.serviceType, action, args);
        try {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Content-Type", "text/xml; charset=\"utf-8\"");
            headers.put("SOAPACTION", "\"" + d.serviceType + "#" + action + "\"");
            HttpResult hr = httpRequest("POST", d.controlUrl,
                body.getBytes(StandardCharsets.UTF_8), headers, 10000);
            int code = hr.code;
            String resp = hr.body;
            if (code >= 400) {
                String err = tagText(resp, "errorDescription");
                String errCode = tagText(resp, "errorCode");
                throw new CastException("TV가 거부했어요"
                    + (err != null && !err.trim().isEmpty() ? ": " + xmlUnescape(err.trim()) : "")
                    + (errCode != null ? " (" + errCode.trim() + ")" : " (HTTP " + code + ")"));
            }
            return resp;
        } catch (CastException e) { throw e; }
        catch (Exception e) {
            throw new CastException("TV와 통신하지 못했어요: " + e.getMessage());
        }
    }

    private static LinkedHashMap<String, String> args(Object... kv) {
        LinkedHashMap<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2)
            m.put(String.valueOf(kv[i]), String.valueOf(kv[i + 1]));
        return m;
    }

    public static void setUri(Device d, String uri, String metadata) throws CastException {
        soap(d, "SetAVTransportURI", args("InstanceID", 0, "CurrentURI", uri,
            "CurrentURIMetaData", metadata == null ? "" : metadata));
    }
    public static void play(Device d) throws CastException {
        soap(d, "Play", args("InstanceID", 0, "Speed", 1));
    }
    public static void pause(Device d) throws CastException {
        soap(d, "Pause", args("InstanceID", 0));
    }
    public static void stop(Device d) throws CastException {
        soap(d, "Stop", args("InstanceID", 0));
    }
    public static void seek(Device d, long ms) throws CastException {
        soap(d, "Seek", args("InstanceID", 0, "Unit", "REL_TIME",
            "Target", formatTime(ms)));
    }
    /** {positionMs, durationMs}, 실패 시 {-1,-1} */
    public static long[] position(Device d) {
        try {
            String r = soap(d, "GetPositionInfo", args("InstanceID", 0));
            return new long[]{parseTime(tagText(r, "RelTime")),
                              parseTime(tagText(r, "TrackDuration"))};
        } catch (Exception e) { return new long[]{-1, -1}; }
    }
    public static String transportState(Device d) {
        try {
            String r = soap(d, "GetTransportInfo", args("InstanceID", 0));
            String s = tagText(r, "CurrentTransportState");
            return s == null ? "" : s.trim();
        } catch (Exception e) { return ""; }
    }

    public static String formatTime(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }
    public static long parseTime(String t) {
        if (t == null) return -1;
        t = t.trim();
        Matcher m = Pattern.compile("(\\d+):(\\d{1,2}):(\\d{1,2})(?:\\.(\\d+))?").matcher(t);
        if (!m.matches()) return -1;
        long ms = (Long.parseLong(m.group(1)) * 3600 + Long.parseLong(m.group(2)) * 60
            + Long.parseLong(m.group(3))) * 1000;
        if (m.group(4) != null) {
            String f = (m.group(4) + "000").substring(0, 3);
            ms += Long.parseLong(f);
        }
        return ms;
    }

    // ---------- DIDL 메타데이터 ----------
    public static String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        int q = n.indexOf('?'); if (q >= 0) n = n.substring(0, q);
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".avi")) return "video/x-msvideo";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".wmv")) return "video/x-ms-wmv";
        if (n.endsWith(".ts") || n.endsWith(".m2ts")) return "video/mp2t";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".flac")) return "audio/flac";
        if (n.endsWith(".m4a") || n.endsWith(".aac")) return "audio/mp4";
        if (n.endsWith(".ogg") || n.endsWith(".opus")) return "audio/ogg";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".srt")) return "text/srt";
        if (n.endsWith(".vtt")) return "text/vtt";
        return "video/mp4";
    }

    public static String buildMetadata(String title, String uri, String mime,
                                       long size, long durationMs,
                                       String subtitleUri, String subtitleMime) {
        StringBuilder sb = new StringBuilder();
        sb.append("<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"")
          .append(" xmlns:dc=\"http://purl.org/dc/elements/1.1/\"")
          .append(" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"")
          .append(" xmlns:sec=\"http://www.sec.co.kr/\"")
          .append(" xmlns:pv=\"http://www.pv.com/pvns/\">");
        sb.append("<item id=\"0\" parentID=\"-1\" restricted=\"1\">");
        sb.append("<dc:title>").append(xmlEscape(title == null ? "ToDa Player" : title))
          .append("</dc:title>");
        sb.append("<upnp:class>object.item.videoItem</upnp:class>");
        sb.append("<res protocolInfo=\"http-get:*:").append(mime)
          .append(":DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\"");
        if (size > 0) sb.append(" size=\"").append(size).append('"');
        if (durationMs > 0) sb.append(" duration=\"").append(formatTime(durationMs)).append('"');
        sb.append('>').append(xmlEscape(uri)).append("</res>");
        if (subtitleUri != null && !subtitleUri.isEmpty()) {
            String sm = subtitleMime == null ? "text/srt" : subtitleMime;
            sb.append("<res protocolInfo=\"http-get:*:").append(sm).append(":*\">")
              .append(xmlEscape(subtitleUri)).append("</res>");
            sb.append("<sec:CaptionInfoEx sec:type=\"")
              .append(sm.contains("vtt") ? "vtt" : "srt").append("\">")
              .append(xmlEscape(subtitleUri)).append("</sec:CaptionInfoEx>");
            sb.append("<pv:subtitleFileUri>").append(xmlEscape(subtitleUri))
              .append("</pv:subtitleFileUri>");
        }
        sb.append("</item></DIDL-Lite>");
        return sb.toString();
    }

    // ---------- 로컬 HTTP 미디어 서버 (Range 지원, LAN 전용 토큰 경로) ----------
    public static final class MediaServer {
        private static final class Entry {
            File file; byte[] bytes; String remoteUrl; java.io.FileDescriptor fd;
            Map<String, String> headers; String mime; long size = -1;
        }
        private final Map<String, Entry> entries = new ConcurrentHashMap<>();
        private ServerSocket server;
        private volatile boolean running = false;
        private volatile String advertisedIp = "";
        public volatile int hits = 0, mediaHits = 0, subHits = 0;
        public volatile long lastHitAt = 0;

        public synchronized boolean start() { return start(null); }

        /** targetHost(TV 주소)로 라우팅되는 로컬 주소를 골라 서버를 연다.
         *  서버는 0.0.0.0에 바인딩하고, TV에 보내는 URL 호스트만 이 주소로 맞춘다. */
        public synchronized boolean start(String targetHost) {
            String ip = findLanIp(targetHost);
            if (ip.isEmpty()) return false;
            if (running) { advertisedIp = ip; return true; }
            try {
                server = new ServerSocket();
                server.bind(new InetSocketAddress("0.0.0.0", 0), 50);
            } catch (IOException e) { return false; }
            advertisedIp = ip;
            running = true;
            Thread t = new Thread(() -> {
                while (running) {
                    try {
                        Socket c = server.accept();
                        Thread h = new Thread(() -> handle(c));
                        h.setDaemon(true); h.start();
                    } catch (IOException e) { if (!running) break; }
                }
            });
            t.setDaemon(true); t.start();
            return true;
        }

        public synchronized void stop() {
            running = false;
            entries.clear();
            if (server != null) try { server.close(); } catch (Exception ignored) {}
            server = null;
        }
        public boolean isRunning() { return running; }
        public String lanIp() { return advertisedIp; }

        private String register(Entry e, String fileName) {
            String token = UUID.randomUUID().toString().replace("-", "");
            entries.put(token, e);
            String fn = fileName == null ? "stream.mp4"
                : fileName.replaceAll("[^A-Za-z0-9._-]", "_");
            if (!fn.contains(".")) fn += ".mp4";
            return "http://" + advertisedIp + ":" + server.getLocalPort()
                + "/t/" + token + "/" + fn;
        }
        public String serveFile(File f, String fileName) {
            Entry e = new Entry(); e.file = f; e.size = f.length();
            e.mime = mimeOf(fileName != null ? fileName : f.getName());
            return register(e, fileName != null ? fileName : f.getName());
        }
        public String serveFd(java.io.FileDescriptor fd, String fileName, long size) {
            Entry e = new Entry(); e.fd = fd; e.size = size; e.mime = mimeOf(fileName);
            return register(e, fileName);
        }
        public String serveBytes(byte[] data, String fileName, String mime) {
            Entry e = new Entry(); e.bytes = data; e.size = data.length; e.mime = mime;
            return register(e, fileName);
        }
        /** 같은 항목을 다른 파일명/타입으로 재등록(MKV→MP4 표기 재시도용) */
        public String alias(String uri, String fileName, String mime) {
            Matcher m = Pattern.compile("/t/([0-9a-fA-F-]+)/").matcher(uri == null ? "" : uri);
            Entry e = m.find() ? entries.get(m.group(1)) : null;
            if (e == null) return uri;
            Entry copy = new Entry();
            copy.file = e.file; copy.bytes = e.bytes; copy.remoteUrl = e.remoteUrl;
            copy.fd = e.fd; copy.headers = e.headers; copy.size = e.size;
            copy.mime = mime != null ? mime : e.mime;
            return register(copy, fileName);
        }
        public String serveRemote(String url, String fileName,
                                  Map<String, String> headers) {
            Entry e = new Entry(); e.remoteUrl = url; e.headers = headers;
            e.mime = mimeOf(fileName);
            return register(e, fileName);
        }

        private void handle(Socket c) {
            try {
                c.setSoTimeout(30000);
                InputStream in = new BufferedInputStream(c.getInputStream());
                String head = readHead(in);
                if (head == null) { c.close(); return; }
                String[] lines = head.split("\r\n");
                String[] first = lines[0].split(" ");
                if (first.length < 2) { c.close(); return; }
                String method = first[0];
                String path = first[1];
                Map<String, String> reqH = new HashMap<>();
                for (int i = 1; i < lines.length; i++) {
                    int ix = lines[i].indexOf(':');
                    if (ix > 0) reqH.put(lines[i].substring(0, ix).trim()
                        .toLowerCase(Locale.US), lines[i].substring(ix + 1).trim());
                }
                if ("OPTIONS".equalsIgnoreCase(method)) {
                    OutputStream o = new BufferedOutputStream(c.getOutputStream());
                    Map<String, String> cors = new LinkedHashMap<>();
                    cors.put("Access-Control-Allow-Origin", "*");
                    cors.put("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS");
                    cors.put("Access-Control-Allow-Headers", "Range, Content-Type");
                    cors.put("Access-Control-Max-Age", "86400");
                    writeHead(o, 204, "No Content", "text/plain", 0, cors);
                    o.flush(); c.close(); return;
                }
                Matcher m = Pattern.compile("^/t/([0-9a-fA-F-]{16,})/").matcher(path);
                Entry e = m.find() ? entries.get(m.group(1)) : null;
                if (e != null) { hits++; lastHitAt = System.currentTimeMillis();
                    if (e.bytes == null) mediaHits++; else subHits++; }
                OutputStream out = new BufferedOutputStream(c.getOutputStream());
                if (e == null) {
                    writeHead(out, 404, "Not Found", "text/plain", 0, null);
                    out.flush(); c.close(); return;
                }
                if (e.remoteUrl != null) proxy(e, method, reqH.get("range"), out);
                else serveLocal(e, method, reqH.get("range"), out);
                out.flush();
            } catch (Exception ignored) {
            } finally { try { c.close(); } catch (Exception ignored) {} }
        }

        private void serveLocal(Entry e, String method, String range,
                                OutputStream out) throws IOException {
            long total = e.file != null ? e.file.length() : e.bytes != null ? e.bytes.length : e.size;
            long[] r = parseRange(range, total);
            long start = r[0], end = r[1];
            boolean partial = range != null;
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("Accept-Ranges", "bytes");
            extra.put("transferMode.dlna.org", "Streaming");
            extra.put("contentFeatures.dlna.org",
                "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000");
            if (partial) extra.put("Content-Range",
                "bytes " + start + "-" + end + "/" + total);
            writeHead(out, partial ? 206 : 200, partial ? "Partial Content" : "OK",
                e.mime, end - start + 1, extra);
            if ("HEAD".equalsIgnoreCase(method)) return;
            if (e.file != null) {
                try (RandomAccessFile raf = new RandomAccessFile(e.file, "r")) {
                    raf.seek(start);
                    byte[] buf = new byte[64 * 1024];
                    long left = end - start + 1;
                    while (left > 0) {
                        int n = raf.read(buf, 0, (int) Math.min(buf.length, left));
                        if (n < 0) break;
                        out.write(buf, 0, n); left -= n;
                    }
                }
            } else if (e.bytes != null) {
                out.write(e.bytes, (int) start, (int) (end - start + 1));
            } else if (e.fd != null) {
                java.nio.channels.FileChannel ch =
                    new FileInputStream(e.fd).getChannel();
                java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(64 * 1024);
                long left = end - start + 1; long pos = start;
                while (left > 0) {
                    bb.clear(); bb.limit((int) Math.min(bb.capacity(), left));
                    int n = ch.read(bb, pos);
                    if (n < 0) break;
                    out.write(bb.array(), 0, n); pos += n; left -= n;
                }
            }
        }

        private void proxy(Entry e, String method, String range,
                           OutputStream out) throws IOException {
            HttpURLConnection conn =
                (HttpURLConnection) new URL(e.remoteUrl).openConnection();
            conn.setConnectTimeout(15000); conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "ToDaPlayer/1.9.5");
            if (range != null) conn.setRequestProperty("Range", range);
            if (e.headers != null) for (Map.Entry<String, String> h : e.headers.entrySet())
                conn.setRequestProperty(h.getKey(), h.getValue());
            int code = conn.getResponseCode();
            long len = conn.getContentLengthLong();
            Map<String, String> extra = new LinkedHashMap<>();
            extra.put("Accept-Ranges", "bytes");
            extra.put("transferMode.dlna.org", "Streaming");
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null) extra.put("Content-Range", cr);
            String ct = conn.getContentType();
            writeHead(out, code == 206 ? 206 : 200, code == 206 ? "Partial Content" : "OK",
                ct != null && !ct.isEmpty() ? ct : e.mime, len, extra);
            if ("HEAD".equalsIgnoreCase(method)) { conn.disconnect(); return; }
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[64 * 1024]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally { conn.disconnect(); }
        }

        private static void writeHead(OutputStream out, int code, String msg,
                                      String mime, long len,
                                      Map<String, String> extra) throws IOException {
            StringBuilder sb = new StringBuilder();
            sb.append("HTTP/1.1 ").append(code).append(' ').append(msg).append("\r\n");
            sb.append("Content-Type: ").append(mime).append("\r\n");
            if (len >= 0) sb.append("Content-Length: ").append(len).append("\r\n");
            sb.append("Connection: close\r\n");
            // 크롬캐스트 수신기는 자막 트랙(WebVTT)을 CORS로 가져간다.
            // 이 헤더가 없으면 LOAD는 성공해도 TV에 자막이 안 뜬다.
            sb.append("Access-Control-Allow-Origin: *\r\n");
            sb.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n");
            if (extra != null) for (Map.Entry<String, String> e : extra.entrySet())
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            sb.append("\r\n");
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }

        private static String readHead(InputStream in) throws IOException {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            int state = 0, b;
            while ((b = in.read()) >= 0) {
                bos.write(b);
                if (bos.size() > 16384) return null;
                if (state == 0 && b == '\r') state = 1;
                else if (state == 1 && b == '\n') state = 2;
                else if (state == 2 && b == '\r') state = 3;
                else if (state == 3 && b == '\n') break;
                else state = 0;
            }
            return bos.size() == 0 ? null
                : new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Range 헤더 파싱: {start,end} inclusive. 없거나 잘못되면 전체. */
    public static long[] parseRange(String range, long total) {
        if (total <= 0) return new long[]{0, -1};
        if (range == null) return new long[]{0, total - 1};
        Matcher m = Pattern.compile("bytes=(\\d*)-(\\d*)").matcher(range.trim());
        if (!m.find()) return new long[]{0, total - 1};
        String a = m.group(1), b = m.group(2);
        try {
            if (a.isEmpty() && !b.isEmpty()) {
                long suffix = Long.parseLong(b);
                return new long[]{Math.max(0, total - suffix), total - 1};
            }
            long start = a.isEmpty() ? 0 : Long.parseLong(a);
            long end = b.isEmpty() ? total - 1 : Long.parseLong(b);
            start = Math.max(0, Math.min(start, total - 1));
            end = Math.max(start, Math.min(end, total - 1));
            return new long[]{start, end};
        } catch (NumberFormatException e) { return new long[]{0, total - 1}; }
    }

    public static String lanIp() { return findLanIp(null); }

    /** TV 주소로 가는 라우팅 인터페이스의 로컬 IPv4를 찾는다.
     *  1) UDP 소켓을 TV 주소에 connect해 커널이 고른 로컬 주소
     *  2) 인터페이스 열거 점수제(wlan/eth·사설·같은 서브넷 우대, VPN/모바일 제외)
     *  WifiManager.getConnectionInfo는 최신 Android에서 0이 나올 수 있어 쓰지 않는다. */
    public static String findLanIp(String targetHost) {
        String routed = routedLocalIp(targetHost);
        if (!routed.isEmpty()) return routed;
        List<String> candidates = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                boolean up = false, virtual = false;
                try { up = ni.isUp(); virtual = ni.isVirtual(); } catch (Exception ignored) {}
                if (ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    String ip = a.getHostAddress();
                    if (ip == null) continue;
                    int zone = ip.indexOf('%');
                    if (zone > 0) ip = ip.substring(0, zone);
                    candidates.add(ni.getName() + "|" + ip + "|" + up + "|" + virtual);
                }
            }
        } catch (Exception ignored) {}
        return chooseLanIp(candidates, targetHost);
    }

    static String routedLocalIp(String targetHost) {
        if (targetHost == null || targetHost.isEmpty()) return "";
        DatagramSocket sock = null;
        try {
            InetAddress target = InetAddress.getByName(targetHost);
            if (!(target instanceof java.net.Inet4Address)) return "";
            sock = new DatagramSocket();
            sock.connect(target, 8009);
            InetAddress local = sock.getLocalAddress();
            String ip = local == null ? "" : local.getHostAddress();
            return isUsableIpv4(ip) ? ip : "";
        } catch (Exception e) {
            return "";
        } finally {
            if (sock != null) try { sock.close(); } catch (Exception ignored) {}
        }
    }

    /** 후보 "이름|ip|up|virtual" 중 가장 좋은 LAN IPv4를 고른다. 단위 테스트용 순수 함수. */
    public static String chooseLanIp(List<String> candidates, String targetHost) {
        String best = ""; int bestScore = Integer.MIN_VALUE;
        if (candidates == null) return "";
        for (String c : candidates) {
            if (c == null) continue;
            String[] f = c.split("\\|", -1);
            if (f.length < 2) continue;
            boolean up = f.length < 3 || "true".equals(f[2]);
            boolean virtual = f.length >= 4 && "true".equals(f[3]);
            int score = lanScore(f[0], f[1], targetHost, up, virtual);
            if (score > bestScore) { bestScore = score; best = f[1]; }
        }
        return bestScore <= -1000 ? "" : best;
    }

    public static int lanScore(String name, String ip, String targetHost,
                               boolean up, boolean virtual) {
        if (!isUsableIpv4(ip)) return -1000;
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        int score = 0;
        if (!up) score -= 200;
        if (virtual) score -= 30;
        if (isPrivateIpv4(ip)) score += 50;
        if (n.startsWith("wlan") || n.contains("wifi") || n.contains("wi-fi")
                || n.startsWith("eth") || n.startsWith("en")) score += 40;
        if (n.startsWith("tun") || n.startsWith("ppp") || n.contains("vpn")
                || n.startsWith("rmnet") || n.startsWith("ccmni")
                || n.startsWith("p2p") || n.startsWith("awdl")
                || n.contains("tailscale") || n.startsWith("utun")) score -= 80;
        int[] a = ipv4Parts(ip), t = ipv4Parts(targetHost);
        if (a != null && t != null) {
            if (a[0] == t[0] && a[1] == t[1] && a[2] == t[2]) score += 90;
            else if (a[0] == t[0] && a[1] == t[1]) score += 35;
        }
        return score;
    }

    public static boolean isUsableIpv4(String ip) {
        int[] a = ipv4Parts(ip);
        if (a == null) return false;
        if (a[0] == 0 || a[0] == 127) return false;
        if (a[0] == 169 && a[1] == 254) return false; // 링크로컬
        return true;
    }

    public static boolean isPrivateIpv4(String ip) {
        int[] a = ipv4Parts(ip);
        if (a == null) return false;
        return a[0] == 10 || (a[0] == 172 && a[1] >= 16 && a[1] <= 31)
            || (a[0] == 192 && a[1] == 168);
    }

    static int[] ipv4Parts(String ip) {
        if (ip == null) return null;
        String[] f = ip.trim().split("\\.");
        if (f.length != 4) return null;
        int[] out = new int[4];
        try {
            for (int i = 0; i < 4; i++) {
                out[i] = Integer.parseInt(f[i]);
                if (out[i] < 0 || out[i] > 255) return null;
            }
        } catch (NumberFormatException e) { return null; }
        return out;
    }

    // ---------- 자막 SRT 변환 ----------
    /** Cue 목록(start/end ms, text)을 SRT 바이트로. */
    public static byte[] cuesToSrt(List<long[]> times, List<String> texts) {
        StringBuilder sb = new StringBuilder();
        int n = Math.min(times.size(), texts.size());
        for (int i = 0; i < n; i++) {
            long s = times.get(i)[0], e = times.get(i)[1];
            if (e <= s) e = s + 2000;
            sb.append(i + 1).append('\n')
              .append(srtTime(s)).append(" --> ").append(srtTime(e)).append('\n')
              .append(texts.get(i) == null ? "" : texts.get(i).trim()).append("\n\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
    /** Cue 목록을 WebVTT 바이트로(크롬캐스트 자막 트랙용). */
    public static byte[] cuesToVtt(List<long[]> times, List<String> texts) {
        StringBuilder sb = new StringBuilder("WEBVTT\n\n");
        int n = Math.min(times.size(), texts.size());
        for (int i = 0; i < n; i++) {
            long st = times.get(i)[0], e = times.get(i)[1];
            if (e <= st) e = st + 2000;
            String text = texts.get(i) == null ? "" : texts.get(i).trim()
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&")
                .replace("&lt;", "<").replace("&gt;", ">")
                .replace("-->", "->").replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) continue;
            sb.append(srtTime(st).replace(',', '.')).append(" --> ")
              .append(srtTime(e).replace(',', '.')).append('\n')
              .append(text).append("\n\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
    static String srtTime(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d",
            s / 3600, (s % 3600) / 60, s % 60, ms % 1000);
    }

    // ---------- 공용 ----------
    static String readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > max) break;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
    public static String xmlEscape(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }
    public static String xmlUnescape(String s) {
        if (s == null) return "";
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }
    public static String urlDecode(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }
}
