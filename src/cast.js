'use strict';
/* 네트워크 영상 전송. 크롬캐스트(mDNS 탐색 + Cast 프로토콜)와
   DLNA/UPnP(SSDP + AVTransport)를 공개 표준만으로 새로 구현했다.
   Node 표준 모듈만 쓴다. */
const dgram = require('dgram');
const http = require('http');
const https = require('https');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const tls = require('tls');
const { spawn } = require('child_process');
const CAST_PORT = 47822; // 방화벽 규칙 등록을 쉽게 하려고 고정(사용 중이면 임의 포트 폴백)

let castLogger = null;
function clog() {
  const msg = '[cast] ' + [...arguments].map((x) =>
    x == null ? '' : typeof x === 'object' ? JSON.stringify(x) : String(x)).join(' ');
  console.log(msg);
  if (castLogger) { try { castLogger(msg); } catch {} }
}
const AVT_TYPE = 'urn:schemas-upnp-org:service:AVTransport:1';
const RENDERER_TYPE = 'urn:schemas-upnp-org:device:MediaRenderer:1';

function xmlEscape(s) {
  return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;')
    .replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&apos;');
}
function xmlUnescape(s) {
  return String(s == null ? '' : s).replace(/&lt;/g, '<').replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"').replace(/&apos;/g, "'").replace(/&amp;/g, '&');
}
function tagText(xml, tag) {
  const m = new RegExp('<(?:[A-Za-z0-9_-]+:)?' + tag + '(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[A-Za-z0-9_-]+:)?' + tag + '>', 'i').exec(xml || '');
  return m ? m[1] : null;
}
function buildSearch(st, mx) {
  return 'M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\nMX: '
    + mx + '\r\nST: ' + st + '\r\nUSER-AGENT: ToDaPlayer/1.9.6 UPnP/1.0\r\n\r\n';
}
function parseSsdpHeaders(text) {
  const h = {};
  for (const line of String(text || '').split(/\r\n|\n/)) {
    const i = line.indexOf(':');
    if (i > 0) h[line.slice(0, i).trim().toUpperCase()] = line.slice(i + 1).trim();
  }
  return h;
}
function httpRequest(method, url, data, headers, timeoutMs) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(url); } catch (e) { reject(e); return; }
    const lib = u.protocol === 'https:' ? https : http;
    const req = lib.request({
      hostname: u.hostname, port: u.port || (u.protocol === 'https:' ? 443 : 80),
      path: u.pathname + u.search, method,
      headers: Object.assign({ 'User-Agent': 'ToDaPlayer/1.9.6 UPnP/1.0', Connection: 'close' },
        headers || {}, data ? { 'Content-Length': Buffer.byteLength(data) } : {}),
      timeout: timeoutMs || 10000, rejectUnauthorized: false,
    }, (res) => {
      const chunks = [];
      res.on('data', (c) => { chunks.push(c); });
      res.on('end', () => resolve({ code: res.statusCode, body: Buffer.concat(chunks).toString('utf8') }));
    });
    req.on('timeout', () => req.destroy(new Error('timeout')));
    req.on('error', reject);
    if (data) req.write(data);
    req.end();
  });
}
function parseDescription(location, xml) {
  if (!xml) return null;
  let host = '';
  try { host = new URL(location).hostname; } catch {}
  let base = tagText(xml, 'URLBase');
  if (!base || !base.trim()) base = location;
  let name = tagText(xml, 'friendlyName');
  name = name ? xmlUnescape(name.trim()) : host;
  const services = xml.match(/<service>[\s\S]*?<\/service>/gi) || [];
  for (const block of services) {
    const type = tagText(block, 'serviceType');
    if (!type || !type.includes('AVTransport')) continue;
    const control = tagText(block, 'controlURL');
    if (!control || !control.trim()) continue;
    let controlUrl;
    try { controlUrl = new URL(control.trim(), base.trim()).toString(); }
    catch { controlUrl = control.trim(); }
    return { name, location, controlUrl, serviceType: type.trim(), host };
  }
  return null;
}
async function fetchDescription(location) {
  try {
    const r = await httpRequest('GET', location, null, null, 3000);
    if (r.code !== 200) return null;
    return parseDescription(location, r.body);
  } catch { return null; }
}
function discoverDlna(timeoutMs) {
  return new Promise((resolve) => {
    const found = new Map();
    const locations = new Set();
    const sock = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    let done = false;
    const finish = () => {
      if (done) return; done = true;
      try { sock.close(); } catch {}
      resolve([...found.values()].map((d) => Object.assign({ kind: 'dlna' }, d)));
    };
    sock.on('error', finish);
    sock.on('message', async (msg) => {
      const h = parseSsdpHeaders(msg.toString('utf8'));
      const loc = h.LOCATION;
      if (!loc || locations.has(loc)) return;
      locations.add(loc);
      const d = await fetchDescription(loc);
      if (d && d.controlUrl) found.set(d.controlUrl, d);
    });
    sock.bind(0, () => {
      for (const st of [RENDERER_TYPE, AVT_TYPE]) {
        const data = Buffer.from(buildSearch(st, 2), 'utf8');
        sock.send(data, 1900, '239.255.255.250', () => {});
      }
    });
    setTimeout(finish, timeoutMs || 3500);
  });
}
function buildSoap(serviceType, action, args) {
  let body = '<?xml version="1.0" encoding="utf-8"?>'
    + '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"'
    + ' s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>'
    + '<u:' + action + ' xmlns:u="' + serviceType + '">';
  for (const [k, v] of Object.entries(args || {}))
    body += '<' + k + '>' + xmlEscape(v) + '</' + k + '>';
  return body + '</u:' + action + '></s:Body></s:Envelope>';
}
async function soap(device, action, args) {
  const data = buildSoap(device.serviceType || AVT_TYPE, action, args);
  const r = await httpRequest('POST', device.controlUrl, data, {
    'Content-Type': 'text/xml; charset="utf-8"',
    SOAPACTION: '"' + (device.serviceType || AVT_TYPE) + '#' + action + '"',
  }, 10000);
  if (r.code >= 400) {
    const err = tagText(r.body, 'errorDescription');
    const code = tagText(r.body, 'errorCode');
    throw new Error('TV가 거부했어요'
      + (err && err.trim() ? ': ' + xmlUnescape(err.trim()) : '')
      + (code ? ' (' + code.trim() + ')' : ' (HTTP ' + r.code + ')'));
  }
  return r.body;
}
function formatTime(ms) {
  ms = Math.max(0, Math.round(ms || 0));
  const s = Math.floor(ms / 1000);
  const p = (n) => String(n).padStart(2, '0');
  return Math.floor(s / 3600) + ':' + p(Math.floor(s % 3600 / 60)) + ':' + p(s % 60);
}
function parseTime(t) {
  const m = /(\d+):(\d{1,2}):(\d{1,2})(?:\.(\d+))?/.exec(String(t || '').trim());
  if (!m) return -1;
  let ms = (Number(m[1]) * 3600 + Number(m[2]) * 60 + Number(m[3])) * 1000;
  if (m[4]) ms += Number((m[4] + '000').slice(0, 3));
  return ms;
}
function mimeOf(name) {
  const n = String(name || '').toLowerCase().split('?')[0];
  if (/\.(mp4|m4v)$/.test(n)) return 'video/mp4';
  if (/\.mkv$/.test(n)) return 'video/x-matroska';
  if (/\.avi$/.test(n)) return 'video/x-msvideo';
  if (/\.mov$/.test(n)) return 'video/quicktime';
  if (/\.wmv$/.test(n)) return 'video/x-ms-wmv';
  if (/\.(ts|m2ts|mts)$/.test(n)) return 'video/mp2t';
  if (/\.webm$/.test(n)) return 'video/webm';
  if (/\.mp3$/.test(n)) return 'audio/mpeg';
  if (/\.flac$/.test(n)) return 'audio/flac';
  if (/\.(m4a|aac)$/.test(n)) return 'audio/mp4';
  if (/\.(ogg|opus)$/.test(n)) return 'audio/ogg';
  if (/\.wav$/.test(n)) return 'audio/wav';
  if (/\.srt$/.test(n)) return 'text/srt';
  if (/\.vtt$/.test(n)) return 'text/vtt';
  return 'video/mp4';
}
function buildMetadata(title, uri, mime, size, durationMs, subtitleUri) {
  let s = '<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"'
    + ' xmlns:dc="http://purl.org/dc/elements/1.1/"'
    + ' xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"'
    + ' xmlns:sec="http://www.sec.co.kr/" xmlns:pv="http://www.pv.com/pvns/">'
    + '<item id="0" parentID="-1" restricted="1">'
    + '<dc:title>' + xmlEscape(title || 'ToDa Player') + '</dc:title>'
    + '<upnp:class>object.item.videoItem</upnp:class>'
    + '<res protocolInfo="http-get:*:' + mime
    + ':DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"';
  if (size > 0) s += ' size="' + size + '"';
  if (durationMs > 0) s += ' duration="' + formatTime(durationMs) + '"';
  s += '>' + xmlEscape(uri) + '</res>';
  if (subtitleUri) {
    s += '<res protocolInfo="http-get:*:text/srt:*">' + xmlEscape(subtitleUri) + '</res>'
      + '<sec:CaptionInfoEx sec:type="srt">' + xmlEscape(subtitleUri) + '</sec:CaptionInfoEx>'
      + '<pv:subtitleFileUri>' + xmlEscape(subtitleUri) + '</pv:subtitleFileUri>';
  }
  return s + '</item></DIDL-Lite>';
}
function cuesToSrt(cues) {
  const t = (ms) => {
    ms = Math.max(0, Math.round(ms || 0));
    const s = Math.floor(ms / 1000); const p = (n) => String(n).padStart(2, '0');
    return p(Math.floor(s / 3600)) + ':' + p(Math.floor(s % 3600 / 60)) + ':' + p(s % 60)
      + ',' + String(ms % 1000).padStart(3, '0');
  };
  return (cues || []).filter((c) => c && String(c.text || '').trim())
    .map((c, i) => (i + 1) + '\n' + t(c.start) + ' --> '
      + t(c.end > c.start ? c.end : c.start + 2000) + '\n'
      + String(c.text).replace(/\{\\[^}]*\}/g, '').replace(/\\[Nnh]/g, ' ').replace(/<[^>]+>/g, '').trim() + '\n').join('\n');
}
function cuesToVtt(cues, offsetMs) {
  const f = (ms) => {
    ms = Math.max(0, Math.round(ms || 0));
    const sec = Math.floor(ms / 1000); const p2 = (n) => String(n).padStart(2, '0');
    return p2(Math.floor(sec / 3600)) + ':' + p2(Math.floor(sec % 3600 / 60))
      + ':' + p2(sec % 60) + '.' + String(ms % 1000).padStart(3, '0');
  };
  let out = 'WEBVTT\n\n';
  for (const c of cues || []) {
    const text = String(c.text || '').replace(/\{\\[^}]*\}/g, '').replace(/\\[Nnh]/g, ' ').replace(/<[^>]+>/g, ' ')
      .replace(/&nbsp;/gi, ' ').replace(/-->/g, '->')
      .replace(/\s+/g, ' ').trim();
    if (!text) continue;
    const off = offsetMs || 0;
    const start = c.start - off;
    const end = (c.end > c.start ? c.end : c.start + 2000) - off;
    if (end <= 0) continue;
    out += f(Math.max(0, start)) + ' --> ' + f(end) + '\n' + text + '\n\n';
  }
  return Buffer.from(out, 'utf8');
}
/* MP4 박스 순서: moov가 mdat보다 앞에 있어야 수신기가 바로 재생한다.
   moov가 뒤에 있으면 TV가 앞부분만 읽다 IDLE/ERROR로 죽는다(실기기 로그). */
function mp4MoovFirst(file) {
  try {
    const fd = fs.openSync(file, 'r');
    const buf = Buffer.alloc(65536);
    const n = fs.readSync(fd, buf, 0, buf.length, 0);
    fs.closeSync(fd);
    let pos = 0;
    while (pos + 8 <= n) {
      let size = buf.readUInt32BE(pos);
      const type = buf.toString('latin1', pos + 4, pos + 8);
      if (type === 'moov') return true;
      if (type === 'mdat') return false;
      if (size === 1) { // 64비트 확장 크기
        if (pos + 16 > n) return null;
        size = Number(buf.readBigUInt64BE(pos + 8));
      } else if (size === 0) return null;
      if (size < 8) return null;
      pos += size;
    }
    return null;
  } catch { return null; }
}
function probeLocalFile(ffprobe, file) {
  return new Promise((resolve) => {
    if (!ffprobe) { resolve(null); return; }
    let out = '';
    let proc;
    try {
      proc = spawn(ffprobe, ['-v', 'error', '-show_entries',
        'stream=codec_type,codec_name,channels,pix_fmt', '-of', 'json', file],
        { windowsHide: true });
    } catch { resolve(null); return; }
    const killer = setTimeout(() => { try { proc.kill(); } catch {} }, 15000);
    proc.stdout.on('data', (d) => { out += d; });
    proc.on('error', () => { clearTimeout(killer); resolve(null); });
    proc.on('close', () => {
      clearTimeout(killer);
      try {
        const streams = JSON.parse(out).streams || [];
        const v = streams.find((s) => s.codec_type === 'video') || {};
        const a = streams.find((s) => s.codec_type === 'audio') || {};
        resolve({ vcodec: v.codec_name || '', pixFmt: v.pix_fmt || '',
          acodec: a.codec_name || '', channels: a.channels || 0 });
      } catch { resolve(null); }
    });
  });
}
/* 영상 무변환(copy) 스트림은 -ss를 줘도 직전 키프레임부터 시작한다.
   자막/위치 오프셋을 요청 위치가 아닌 실제 키프레임 시작점에 맞춰야
   자막이 키프레임 간격만큼 빨라지지 않는다. */
function prevKeyframeSec(ffprobe, file, pos) {
  return new Promise((resolve) => {
    if (!ffprobe || !(pos > 1)) { resolve(0); return; }
    let out = ''; let proc;
    const from = Math.max(0, pos - 60);
    try {
      proc = spawn(ffprobe, ['-v', 'error', '-select_streams', 'v:0',
        '-read_intervals', from + '%' + (pos + 1),
        '-show_entries', 'packet=pts_time,flags', '-of', 'csv=p=0', file],
        { windowsHide: true });
    } catch { resolve(pos); return; }
    const killer = setTimeout(() => { try { proc.kill(); } catch {} }, 15000);
    proc.stdout.on('data', (d) => { out += d; });
    proc.on('error', () => { clearTimeout(killer); resolve(pos); });
    proc.on('close', () => {
      clearTimeout(killer);
      let best = null;
      for (const line of out.split(/\r?\n/)) {
        const m = /^([0-9.]+),K/.exec(line.trim());
        if (!m) continue;
        const t = parseFloat(m[1]);
        if (isFinite(t) && t <= pos + 0.05 && (best === null || t > best)) best = t;
      }
      resolve(best === null ? pos : Math.max(0, best));
    });
  });
}
/* 직접 전송 / 리먹스(faststart+오디오 스테레오) / 영상 변환 중 경로 결정. */
function decideCastPlan(probe, fileName, moovFirst) {
  const reasons = [];
  const ext = String(fileName || '').toLowerCase().split('.').pop();
  if (!probe) return { mode: 'direct', reasons: ['probe 없음'] };
  if (probe.vcodec && !['h264', 'hevc', 'mpeg4', 'vp9', 'av1'].includes(probe.vcodec))
    return { mode: 'transcode', reasons: ['영상 코덱 ' + probe.vcodec] };
  if (!['mp4', 'm4v'].includes(ext)) reasons.push('컨테이너 ' + ext);
  if (['mp4', 'm4v'].includes(ext) && moovFirst === false) reasons.push('moov 후단');
  if (probe.channels > 2) reasons.push('오디오 ' + probe.channels + '채널');
  if (probe.acodec && !['aac', 'mp3'].includes(probe.acodec))
    reasons.push('오디오 코덱 ' + probe.acodec);
  return { mode: reasons.length ? 'remux' : 'direct', reasons };
}
function runFfmpeg(ffmpeg, args, timeoutMs, onProgress, onPct) {
  return new Promise((resolve, reject) => {
    let proc;
    try { proc = spawn(ffmpeg, args, { windowsHide: true }); }
    catch (e) { reject(e); return; }
    let errTail = ''; let lastPct = -10;
    if (pendingCast) pendingCast.proc = proc;
    const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} },
      timeoutMs || 10 * 60 * 1000);
    proc.stderr.on('data', (d) => {
      const s = String(d);
      errTail = (errTail + s).slice(-2000);
      let sec = -1;
      const om = /out_time_ms=(\d+)/g; let mm;
      while ((mm = om.exec(s))) sec = (+mm[1]) / 1e6;
      if (sec < 0) {
        const m = /time=(\d+):(\d+):(\d+(?:\.\d+)?)/g;
        while ((mm = m.exec(s))) sec = (+mm[1]) * 3600 + (+mm[2]) * 60 + (+mm[3]);
      }
      if (sec >= 0 && onProgress) {
        const pct = onProgress(sec);
        if (pct != null && onPct) onPct(Math.round(pct));
        if (pct != null && pct - lastPct >= 10) {
          lastPct = pct; clog('remux progress ' + Math.round(pct) + '%');
        }
      }
    });
    proc.on('error', (e) => { clearTimeout(killer); reject(e); });
    proc.on('close', (code) => {
      clearTimeout(killer);
      if (code === 0) resolve();
      else reject(new Error('ffmpeg 종료 코드 ' + code + ' '
        + errTail.trim().split(/\r?\n/).filter(Boolean).pop()));
    });
  });
}
/* 영상 무변환 + 오디오 AAC 스테레오 + faststart 임시 파일. 같은 파일은 재사용. */
async function remuxForCast(ffmpeg, file, probe, durationSec, tempDir, onPct) {
  const st = fs.statSync(file);
  const key = crypto.createHash('sha1')
    .update(file + '|' + st.size + '|' + Math.round(st.mtimeMs)).digest('hex').slice(0, 16);
  const dir = path.join(tempDir || os.tmpdir(), 'toda-cast');
  fs.mkdirSync(dir, { recursive: true });
  const out = path.join(dir, 'cast-' + key + '.mp4');
  if (fs.existsSync(out) && fs.statSync(out).size > 1024 * 1024) {
    clog('remux cache hit ' + out);
    return out;
  }
  // 오래된 캐시 정리(최신 2개만 유지)
  try {
    const olds = fs.readdirSync(dir).filter((f) => f.startsWith('cast-'))
      .map((f) => ({ f, t: fs.statSync(path.join(dir, f)).mtimeMs }))
      .sort((a, b) => b.t - a.t).slice(2);
    for (const o of olds) fs.unlinkSync(path.join(dir, o.f));
  } catch {}
  const part = out + '.part';
  const args = ['-hide_banner', '-loglevel', 'error', '-nostats', '-progress', 'pipe:2',
    '-y', '-i', file, '-map', '0:v:0', '-map', '0:a:0?',
    '-c:v', 'copy'];
  if (probe && probe.vcodec === 'hevc') args.push('-tag:v', 'hvc1');
  args.push('-c:a', 'aac', '-ac', '2', '-b:a', '192k',
    '-movflags', '+faststart', '-f', 'mp4', part);
  clog('remux start reasons-file=' + path.basename(file));
  const t0 = Date.now();
  await runFfmpeg(ffmpeg, args, 15 * 60 * 1000,
    (sec) => (durationSec > 0 ? Math.min(100, sec / durationSec * 100) : null), onPct);
  fs.renameSync(part, out);
  clog('remux done ' + Math.round((Date.now() - t0) / 1000) + 's size='
    + fs.statSync(out).size);
  return out;
}
function parseSmi(text) {
  const cues = [];
  const re = /<SYNC\s+Start\s*=\s*(\d+)[^>]*>([\s\S]*?)(?=<SYNC\s+Start\s*=|$)/gi;
  let m; const raw = [];
  while ((m = re.exec(String(text || '')))) {
    const txt = m[2].replace(/<[^>]+>/g, ' ').replace(/&nbsp;/gi, ' ')
      .replace(/\s+/g, ' ').trim();
    raw.push({ start: Number(m[1]), text: txt });
  }
  for (let i = 0; i < raw.length; i++) {
    if (!raw[i].text) continue;
    cues.push({ start: raw[i].start,
      end: i + 1 < raw.length ? raw[i + 1].start : raw[i].start + 3000,
      text: raw[i].text });
  }
  return cues;
}
function ipv4Parts(ip) {
  const f = String(ip || '').trim().split('.');
  if (f.length !== 4) return null;
  const out = f.map((x) => (/^\d+$/.test(x) ? Number(x) : NaN));
  return out.every((x) => x >= 0 && x <= 255) ? out : null;
}
function isUsableIpv4(ip) {
  const a = ipv4Parts(ip);
  if (!a || a[0] === 0 || a[0] === 127) return false;
  if (a[0] === 169 && a[1] === 254) return false;
  return true;
}
function isPrivateIpv4(ip) {
  const a = ipv4Parts(ip);
  return !!a && (a[0] === 10 || (a[0] === 172 && a[1] >= 16 && a[1] <= 31)
    || (a[0] === 192 && a[1] === 168));
}
function lanScore(name, ip, targetHost) {
  if (!isUsableIpv4(ip)) return -1000;
  const n = String(name || '').toLowerCase();
  let score = 0;
  if (isPrivateIpv4(ip)) score += 50;
  if (/wi-?fi|wlan|ethernet|^eth|^en\d/.test(n)) score += 40;
  if (/vpn|tailscale|virtual|vmware|vbox|hyper-v|docker|wsl|tun|ppp/.test(n)) score -= 80;
  const a = ipv4Parts(ip); const t = ipv4Parts(targetHost);
  if (a && t) {
    if (a[0] === t[0] && a[1] === t[1] && a[2] === t[2]) score += 90;
    else if (a[0] === t[0] && a[1] === t[1]) score += 35;
  }
  return score;
}
/* 후보 [{name,address}] 중 TV와 같은 LAN인 IPv4를 고른다. 단위 테스트용 순수 함수. */
function chooseLanIp(candidates, targetHost) {
  let best = ''; let bestScore = -Infinity;
  for (const c of candidates || []) {
    const score = lanScore(c && c.name, c && c.address, targetHost);
    if (score > bestScore) { bestScore = score; best = c.address; }
  }
  return bestScore <= -1000 ? '' : best;
}
function interfaceCandidates() {
  const out = [];
  for (const [name, list] of Object.entries(os.networkInterfaces())) {
    for (const a of list || []) {
      if (!a.internal && a.family === 'IPv4') out.push({ name, address: a.address });
    }
  }
  return out;
}
/* UDP 소켓을 TV 주소에 connect해 커널이 고른 로컬 주소를 얻는다. */
function routedLocalIp(targetHost) {
  return new Promise((resolve) => {
    if (!ipv4Parts(targetHost)) { resolve(''); return; }
    const sock = dgram.createSocket('udp4');
    let done = false;
    const finish = (ip) => {
      if (done) return; done = true;
      try { sock.close(); } catch {}
      resolve(isUsableIpv4(ip) ? ip : '');
    };
    sock.on('error', () => finish(''));
    try {
      sock.connect(8009, targetHost, () => {
        try { finish(sock.address().address); } catch { finish(''); }
      });
    } catch { finish(''); }
    setTimeout(() => finish(''), 1500);
  });
}
async function findLanIp(targetHost) {
  const routed = await routedLocalIp(targetHost);
  const candidates = interfaceCandidates();
  const chosen = chooseLanIp(candidates, targetHost);
  // 라우팅 주소가 TV와 다른 서브넷인데 같은 서브넷 후보가 있으면 그쪽을 우선한다
  // (VPN 기본 라우트 오선택 방지). 로그에는 IP가 남는다(로그 전용).
  const sameSubnet = (a, b) => { const x = ipv4Parts(a), y = ipv4Parts(b);
    return x && y && x[0] === y[0] && x[1] === y[1] && x[2] === y[2]; };
  let ip = routed || chosen;
  if (routed && chosen && !sameSubnet(routed, targetHost)
      && sameSubnet(chosen, targetHost)) ip = chosen;
  clog('lan ip tv=' + (targetHost || '-') + ' routed=' + (routed || '-')
    + ' chosen=' + (chosen || '-') + ' use=' + (ip || '-')
    + ' candidates=' + candidates.map((c) => c.name + ':' + c.address).join(','));
  return ip;
}
function lanIp(targetHost) {
  return chooseLanIp(interfaceCandidates(), targetHost);
}
function parseRange(range, total) {
  if (!total || total <= 0) return [0, -1];
  const m = /bytes=(\d*)-(\d*)/.exec(String(range || '').trim());
  if (!m) return [0, total - 1];
  if (!m[1] && m[2]) return [Math.max(0, total - Number(m[2])), total - 1];
  let start = m[1] ? Number(m[1]) : 0;
  let end = m[2] ? Number(m[2]) : total - 1;
  start = Math.max(0, Math.min(start, total - 1));
  end = Math.max(start, Math.min(end, total - 1));
  return [start, end];
}

/* LAN 전용 토큰 경로 미디어 서버. 전송 종료 시 닫는다. */
class MediaServer {
  constructor() { this.entries = new Map(); this.server = null; this.ip = '';
    this.hits = 0; this.mediaHits = 0; this.lastHitAt = 0; this.lastRemote = '';
    this.procs = new Set(); }
  async start(targetHost) {
    const ip = await findLanIp(targetHost);
    if (!ip) return false;
    this.ip = ip; // 서버는 0.0.0.0 바인딩, URL 호스트만 이 주소로 맞춘다
    if (this.server) return true;
    return new Promise((resolve) => {
      const srv = http.createServer((req, res) => this.handle(req, res));
      this.server = srv;
      srv.once('error', (e) => {
        clog('media server fixed port ' + CAST_PORT + ' unavailable ('
          + e.code + '), fallback random port');
        srv.listen(0, '0.0.0.0', () => resolve(true));
        srv.once('error', () => resolve(false));
      });
      srv.listen(CAST_PORT, '0.0.0.0', () => {
        clog('media server listening port=' + srv.address().port);
        resolve(true);
      });
    });
  }
  killTranscodes() {
    for (const pr of this.procs) { try { pr.kill('SIGKILL'); } catch {} }
    this.procs.clear();
  }
  stop() {
    for (const pr of this.procs) { try { pr.kill('SIGKILL'); } catch {} }
    this.procs.clear();
    this.entries.clear();
    if (this.server) { try { this.server.close(); } catch {} this.server = null; }
  }
  register(entry, fileName) {
    const token = crypto.randomUUID().replace(/-/g, '');
    this.entries.set(token, entry);
    let fn = String(fileName || 'stream.mp4').replace(/[^A-Za-z0-9._-]/g, '_');
    if (!fn.includes('.')) fn += '.mp4';
    return 'http://' + this.ip + ':' + this.server.address().port + '/t/' + token + '/' + fn;
  }
  serveFile(file, fileName) {
    const st = fs.statSync(file);
    return this.register({ file, size: st.size, mime: mimeOf(fileName || file) },
      fileName || path.basename(file));
  }
  serveBytes(data, fileName, mime) {
    const buf = Buffer.isBuffer(data) ? data : Buffer.from(String(data), 'utf8');
    return this.register({ bytes: buf, size: buf.length, mime }, fileName);
  }
  /* ffmpeg 변환 스트림(조각 MP4). GET마다 프로세스를 띄우고 끊기면 죽인다. */
  serveTranscode(spec, fileName) {
    return this.register({ transcode: spec, mime: 'video/mp4' },
      fileName || 'stream.mp4');
  }
  serveRemote(url, fileName, headers) {
    return this.register({ remoteUrl: url, headers: headers || {}, mime: mimeOf(fileName) },
      fileName);
  }
  /* 같은 항목을 다른 파일명/타입으로 다시 등록(MKV→MP4 표기 재시도용) */
  alias(uri, fileName, mime) {
    const m = /\/t\/([0-9a-fA-F-]+)\//.exec(uri || '');
    const e = m ? this.entries.get(m[1]) : null;
    if (!e) return uri;
    return this.register(Object.assign({}, e, { mime: mime || e.mime }), fileName);
  }
  /* TV에 보낼 주소로 직접 HEAD/Range를 걸어 서버·주소 자체가 닿는지 점검.
     방화벽 인바운드 차단까지는 이걸로 못 가리지만, 서버/주소 오류와 분리된다. */
  selfTest(uri) {
    return new Promise((resolve) => {
      let u; try { u = new URL(uri); } catch { resolve('bad-url'); return; }
      const req = http.request({ hostname: u.hostname, port: u.port,
        path: u.pathname, method: 'GET', timeout: 4000,
        headers: { Range: 'bytes=0-1023', 'User-Agent': 'ToDaPlayer-selftest' } },
      (res) => {
        res.resume();
        res.on('end', () => resolve('HTTP ' + res.statusCode
          + ' len=' + (res.headers['content-length'] || '-')
          + ' range=' + (res.headers['content-range'] || '-')));
      });
      req.on('timeout', () => { req.destroy(); resolve('timeout'); });
      req.on('error', (e) => resolve('error ' + e.message));
      req.end();
    });
  }
  handle(req, res) {
    if (req.method === 'OPTIONS') {
      res.writeHead(204, { 'Access-Control-Allow-Origin': '*',
        'Access-Control-Allow-Methods': 'GET, HEAD, OPTIONS',
        'Access-Control-Allow-Headers': 'Range, Content-Type',
        'Access-Control-Max-Age': '86400', 'Content-Length': 0 });
      res.end(); return;
    }
    const m = /^\/t\/([0-9a-fA-F-]{16,})\//.exec(req.url || '');
    const e = m ? this.entries.get(m[1]) : null;
    if (!e) { res.writeHead(404, { 'Content-Length': 0 }); res.end(); return; }
    this.hits++; this.lastHitAt = Date.now();
    this.lastRemote = req.socket && req.socket.remoteAddress || '';
    if (!e.bytes) this.mediaHits++; // 자막 바이트가 아닌 영상 요청만 센다
    clog('media server hit', req.method, this.lastRemote,
      'range=' + (req.headers.range || '-'),
      'ua=' + String(req.headers['user-agent'] || '').slice(0, 60));
    const dlna = {
      'Accept-Ranges': 'bytes',
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Expose-Headers': 'Content-Length, Content-Range, Accept-Ranges',
      'transferMode.dlna.org': 'Streaming',
      'contentFeatures.dlna.org':
        'DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000',
    };
    if (e.transcode) { this.transcodeStream(e, req, res, dlna); return; }
    if (e.remoteUrl) { this.proxy(e, req, res, dlna); return; }
    const total = e.file ? fs.statSync(e.file).size : e.bytes.length;
    const [start, end] = parseRange(req.headers.range, total);
    const partial = !!req.headers.range; // bytes=0- 도 206+Content-Range로 답한다
    const headers = Object.assign({}, dlna, {
      'Content-Type': e.mime, 'Content-Length': end - start + 1,
    });
    if (partial) headers['Content-Range'] = 'bytes ' + start + '-' + end + '/' + total;
    res.writeHead(partial ? 206 : 200, headers);
    clog('media serve', partial ? 206 : 200, 'bytes=' + start + '-' + end + '/' + total,
      'type=' + e.mime);
    if (req.method === 'HEAD') { res.end(); return; }
    if (e.file) {
      const rs = fs.createReadStream(e.file, { start, end, highWaterMark: 1024 * 1024 });
      let sent = 0;
      rs.on('data', (c) => { sent += c.length; });
      rs.on('error', (err) => { clog('media read error', err.message);
        try { res.destroy(); } catch {} });
      req.on('close', () => { clog('media client close sent=' + sent);
        rs.destroy(); });
      rs.pipe(res);
    } else res.end(e.bytes.subarray(start, end + 1));
  }
  transcodeStream(e, req, res, dlna) {
    const t = e.transcode;
    const headers = Object.assign({}, dlna, { 'Content-Type': 'video/mp4' });
    delete headers['Accept-Ranges'];
    res.writeHead(200, headers);
    clog('media serve transcode encoder=' + t.encoder
      + ' start=' + Math.round(t.startSec || 0));
    if (req.method === 'HEAD') { res.end(); return; }
    const args = ['-hide_banner', '-loglevel', 'error'];
    if (t.startSec > 1) args.push('-ss', String(t.startSec));
    args.push('-i', t.file, '-map', '0:v:0', '-map', '0:a:0?');
    if (t.encoder === 'copy') {
      args.push('-c:v', 'copy');
      if (t.vcodec === 'hevc') args.push('-tag:v', 'hvc1');
    } else if (t.encoder === 'h264_nvenc')
      args.push('-c:v', 'h264_nvenc', '-preset', 'p4', '-cq', '23');
    else args.push('-c:v', 'libx264', '-preset', 'veryfast', '-crf', '23');
    if (t.encoder !== 'copy') args.push('-pix_fmt', 'yuv420p', '-g', '48');
    args.push(
      '-c:a', 'aac', '-ac', '2', '-b:a', '192k',
      '-avoid_negative_ts', 'make_zero',
      '-movflags', 'frag_keyframe+empty_moov+default_base_moof',
      '-frag_duration', '1000000', '-f', 'mp4', 'pipe:1');
    let proc;
    try { proc = spawn(t.ffmpeg, args, { windowsHide: true }); this.procs.add(proc); }
    catch (err) { clog('transcode spawn fail ' + err.message); res.destroy(); return; }
    let sent = 0;
    proc.stdout.on('data', (c) => { sent += c.length; });
    proc.stderr.on('data', () => {});
    proc.on('error', (err) => clog('transcode error ' + err.message));
    proc.on('close', (code) => { this.procs.delete(proc); clog('transcode close code=' + code + ' sent=' + sent); });
    req.on('close', () => { try { proc.kill('SIGKILL'); } catch {} });
    proc.stdout.pipe(res);
  }
  proxy(e, req, res, dlna) {
    let u;
    try { u = new URL(e.remoteUrl); } catch { res.writeHead(502); res.end(); return; }
    const lib = u.protocol === 'https:' ? https : http;
    const headers = Object.assign({ 'User-Agent': 'ToDaPlayer/1.9.6' }, e.headers);
    if (req.headers.range) headers.Range = req.headers.range;
    const up = lib.request({
      hostname: u.hostname, port: u.port || (u.protocol === 'https:' ? 443 : 80),
      path: u.pathname + u.search, method: req.method === 'HEAD' ? 'HEAD' : 'GET',
      headers, rejectUnauthorized: false, timeout: 30000,
    }, (upRes) => {
      if ([301, 302, 303, 307, 308].includes(upRes.statusCode)
          && upRes.headers.location) {
        upRes.resume();
        const next = Object.assign({}, e, {
          remoteUrl: new URL(upRes.headers.location, u).toString() });
        this.proxy(next, req, res, dlna);
        return;
      }
      const headers2 = Object.assign({}, dlna, {
        'Content-Type': upRes.headers['content-type'] || e.mime,
      });
      if (upRes.headers['content-length'])
        headers2['Content-Length'] = upRes.headers['content-length'];
      if (upRes.headers['content-range'])
        headers2['Content-Range'] = upRes.headers['content-range'];
      res.writeHead(upRes.statusCode === 206 ? 206 : 200, headers2);
      if (req.method === 'HEAD') { upRes.resume(); res.end(); return; }
      upRes.pipe(res);
    });
    up.on('error', () => { try { res.writeHead(502); res.end(); } catch {} });
    up.end();
  }
}

let castState = null; // { device, server, title, playing }
let pendingCast = null; // 연결/변환 중 상태 {phase,pct,proc,cc,server,cancelled}
async function startCast(device, payload) {
  clog('start', device && device.kind, device && device.name,
    'host=' + (device && device.host), 'file=' + String(payload.file || '').slice(-80),
    'pos=' + Math.round(payload.position || 0), 'dur=' + Math.round(payload.duration || 0));
  const server = new MediaServer();
  pendingCast = { phase: '연결 중', pct: -1, proc: null, cc: null, server, cancelled: false };
  if (!(await server.start(device && device.host)))
    throw new Error('[주소] Wi-Fi 주소를 찾지 못했어요.');
  const file = String(payload.file || '');
  const title = payload.title || path.basename(file) || 'ToDa Player';
  let fileName = path.basename(file.split('?')[0]) || 'stream.mp4';
  if (!fileName.includes('.')) fileName = 'stream.mp4';
  let uri; let size = -1;
  if (/^https?:\/\//i.test(file)) {
    let needProxy = /^https:/i.test(file) || /googlevideo/i.test(file)
      || /127\.0\.0\.1|localhost/i.test(file);
    try { if (new URL(file).username) needProxy = true; } catch {}
    uri = needProxy ? server.serveRemote(file, fileName, payload.headers || {}) : file;
  } else if (fs.existsSync(file)) {
    size = fs.statSync(file).size;
    uri = server.serveFile(file, fileName);
  } else {
    server.stop();
    throw new Error('이 파일은 전송할 수 없어요. 로컬·NAS 영상을 재생해 주세요.');
  }
  let subtitleUri = null;
  let cues = Array.isArray(payload.cues) ? payload.cues : [];
  if (!cues.length && fs.existsSync(file)) {
    const base = file.replace(/\.[^.]+$/, '');
    for (const ext of ['.srt', '.vtt', '.smi', '.ass', '.ssa']) {
      const side = base + ext;
      if (!fs.existsSync(side)) continue;
      try {
        const raw = fs.readFileSync(side);
        let text = raw.toString('utf8');
        if (text.includes('\uFFFD')) {
          try { text = new TextDecoder('euc-kr').decode(raw); } catch {}
        }
        if (ext === '.smi') cues = parseSmi(text);
        else if (ext === '.srt' || ext === '.vtt') {
          subtitleUri = server.serveBytes(raw, 'subtitle' + ext,
            ext === '.vtt' ? 'text/vtt' : 'text/srt');
        }
      } catch {}
      if (subtitleUri || cues.length) break;
    }
  }
  if (!subtitleUri && cues.length)
    subtitleUri = server.serveBytes(cuesToSrt(cues), 'subtitle.srt', 'text/srt');
  let vttUri = null;
  if (cues.length) vttUri = server.serveBytes(cuesToVtt(cues), 'subtitle.vtt', 'text/vtt; charset=utf-8');
  else if (subtitleUri && subtitleUri.includes('.vtt')) vttUri = subtitleUri;
  clog('server ip=' + server.ip, 'uri=' + uri.replace(/\/t\/[0-9a-f]+\//, '/t/…/'),
    'subtitle=' + (vttUri ? 'vtt' : subtitleUri ? 'srt' : 'none'));
  if (uri.startsWith('http://' + server.ip + ':'))
    clog('server selftest', await server.selfTest(uri));
  if (device && device.kind === 'chromecast') {
    const cc = new ChromecastClient(device);
    if (pendingCast) pendingCast.cc = cc;
    let streamInfo = null;
    try {
      try { await cc.connect(); await cc.launch(); }
      catch (e) { throw new Error('[연결] ' + e.message); }
      const pos = payload.position || 0;
      const dur = payload.duration || 0;
      const isLocal = fs.existsSync(file);
      const ffmpeg = payload.ffmpeg || 'ffmpeg';
      let probe = null; let plan = { mode: 'direct', reasons: [] };
      if (isLocal) {
        probe = await probeLocalFile(payload.ffprobe, file);
        plan = decideCastPlan(probe, fileName,
          /\.(mp4|m4v)$/i.test(fileName) ? mp4MoovFirst(file) : null);
        clog('cast plan mode=' + plan.mode + ' reasons='
          + (plan.reasons.join(',') || '-') + ' probe=' + JSON.stringify(probe));
      }
      const shiftedVtt = (offsetSec) => cues.length
        ? server.serveBytes(cuesToVtt(cues, Math.round(offsetSec * 1000)),
            'subtitle.vtt', 'text/vtt; charset=utf-8')
        : null;
      let lastErr = null; let usedSub = false;
      const tryLoad = async (label, loadUri, mime, sub, startSec, loadDur) => {
        try {
          await cc.load(loadUri, mime, title, sub, startSec, loadDur,
            { server, expectServerHit: true });
          usedSub = !!sub;
          clog('LOAD ok ' + label + ' sub=' + !!sub
            + ' hits=' + server.hits + ' mediaHits=' + server.mediaHits);
          if (sub) {
            // LOAD activeTrackIds만으로 안 켜지는 수신기가 있어 재생 안정 후 재활성화
            setTimeout(() => {
              if (cc.open && ['PLAYING', 'BUFFERING'].includes(cc.playerState)) {
                cc.editTracks(1).catch(() => {});
                clog('subtitle EDIT_TRACKS_INFO delayed, hits=' + server.hits);
              }
            }, 1800);
          }
          return true;
        } catch (e) {
          lastErr = e;
          clog('LOAD attempt failed ' + label, mime,
            sub ? 'with-subtitle' : 'no-subtitle', e.message);
          return false;
        }
      };
      const dead = () => !cc.open || cc.receiverExited
        || (lastErr && /파일 주소에 접속하지 못/.test(lastErr.message));
      let ok = false;
      if (plan.mode === 'direct') {
        ok = await tryLoad('direct', uri, mimeOf(fileName), vttUri, pos, dur);
        if (!ok && vttUri && !dead())
          ok = await tryLoad('direct-nosub', uri, mimeOf(fileName), null, pos, dur);
      }
      if (!ok && isLocal && plan.mode !== 'transcode' && !dead()
          && !(pendingCast && pendingCast.cancelled)) {
        // 스트리밍 리먹스 먼저: 전체 변환을 기다리지 않고 즉시 재생 시작
        if (pendingCast) { pendingCast.phase = '스트리밍 준비 중'; pendingCast.pct = -1; }
        const actual = await prevKeyframeSec(payload.ffprobe, file, pos);
        clog('remux-stream requested=' + Math.round(pos)
          + ' actualKeyframe=' + actual.toFixed(2));
        const sUri = server.serveTranscode(
          { ffmpeg, file, startSec: actual, encoder: 'copy',
            vcodec: probe && probe.vcodec }, 'stream.mp4');
        ok = await tryLoad('remux-stream', sUri, 'video/mp4',
          shiftedVtt(actual), 0, Math.max(0, dur - actual));
        if (ok) streamInfo = { ffmpeg, ffprobe: payload.ffprobe, file,
          encoder: 'copy', vcodec: probe && probe.vcodec, offset: actual,
          fullDuration: dur, cues };
        if (!ok && vttUri && !dead() && !(pendingCast && pendingCast.cancelled)) {
          const sUri2 = server.serveTranscode(
            { ffmpeg, file, startSec: actual, encoder: 'copy',
              vcodec: probe && probe.vcodec }, 'stream.mp4');
          ok = await tryLoad('remux-stream-nosub', sUri2, 'video/mp4',
            null, 0, Math.max(0, dur - actual));
          if (ok) streamInfo = { ffmpeg, ffprobe: payload.ffprobe, file,
            encoder: 'copy', vcodec: probe && probe.vcodec, offset: actual,
            fullDuration: dur, cues };
        }
      }
      if (!ok && isLocal && plan.mode !== 'transcode' && !dead()
          && !(pendingCast && pendingCast.cancelled)) {
        try {
          if (pendingCast) { pendingCast.phase = '변환 중'; pendingCast.pct = 0; }
          const tmp = await remuxForCast(ffmpeg, file, probe, dur, payload.tempDir,
            (pct) => { if (pendingCast) pendingCast.pct = pct; });
          const remuxUri = server.serveFile(tmp, 'stream.mp4');
          ok = await tryLoad('remux', remuxUri, 'video/mp4', vttUri, pos, dur);
          if (!ok && vttUri && !dead())
            ok = await tryLoad('remux-nosub', remuxUri, 'video/mp4', null, pos, dur);
        } catch (e) { clog('remux fail ' + e.message); lastErr = e; }
      }
      if (!ok && isLocal && !dead()) {
        for (const encoder of ['h264_nvenc', 'libx264']) {
          const tUri = server.serveTranscode(
            { ffmpeg, file, startSec: pos, encoder }, 'stream.mp4');
          const sub = shiftedVtt(pos);
          ok = await tryLoad('transcode-' + encoder, tUri, 'video/mp4',
            sub, 0, Math.max(0, dur - pos));
          if (ok) {
            streamInfo = { ffmpeg, ffprobe: payload.ffprobe, file, encoder, offset: pos,
              fullDuration: dur, cues };
            break;
          }
          if (dead()) break;
        }
      }
      if (!ok) {
        clog('summary FAIL stage=재생요청 tv=' + device.host + ' serverIp='
          + server.ip + ' port=' + (server.server && server.server.address().port)
          + ' mediaHits=' + server.mediaHits + ' hits=' + server.hits
          + ' playerState=' + (cc.playerState || '-')
          + ' idle=' + (cc.idleReason || '-')
          + ' error=' + (lastErr && lastErr.message));
        throw new Error('[재생 요청] ' + (lastErr ? lastErr.message
          : 'TV 재생을 시작하지 못했어요.'));
      }
      vttUri = usedSub ? vttUri : null;
    } catch (e) { pendingCast = null; try { cc.disconnect(); } catch {} server.stop(); throw e; }
    if (castState && castState.server) castState.server.stop();
    if (castState && castState.cc) try { castState.cc.disconnect(); } catch {}
    pendingCast = null;
    castState = { device, server, title, playing: true, cc,
      hasSubtitle: !!vttUri, stream: streamInfo };
    return { ok: true, device: device.name, kind: 'chromecast',
      hasSubtitle: !!vttUri };
  }
  const meta = buildMetadata(title, uri, mimeOf(fileName), size,
    Math.round((payload.duration || 0) * 1000), subtitleUri);
  try {
    try {
      await soap(device, 'SetAVTransportURI',
        { InstanceID: 0, CurrentURI: uri, CurrentURIMetaData: meta });
      await soap(device, 'Play', { InstanceID: 0, Speed: 1 });
    } catch (e) { throw new Error('[재생 요청] ' + e.message); }
    if (payload.position > 3) {
      await new Promise((r) => setTimeout(r, 900));
      try {
        await soap(device, 'Seek', { InstanceID: 0, Unit: 'REL_TIME',
          Target: formatTime(payload.position * 1000) });
      } catch {}
    }
  } catch (e) {
    server.stop();
    throw e;
  }
  if (castState && castState.server) castState.server.stop();
  castState = { device, server, title, playing: true, hasSubtitle: !!subtitleUri };
  return { ok: true, device: device.name, hasSubtitle: !!subtitleUri };
}
async function control(action, value) {
  if (!castState && pendingCast && action === 'stop') {
    pendingCast.cancelled = true;
    if (pendingCast.proc) { try { pendingCast.proc.kill('SIGKILL'); } catch {} }
    if (pendingCast.cc) { try { pendingCast.cc.disconnect(); } catch {} }
    if (pendingCast.server) pendingCast.server.stop();
    clog('cast start cancelled by user');
    return { ok: true, stopped: true };
  }
  if (!castState) throw new Error('전송 중이 아니에요.');
  if (castState.cc) {
    const cc = castState.cc;
    const ended = castState.ended
      || (cc.playerState === 'IDLE' && cc.idleReason === 'FINISHED');
    if (action === 'play' && ended && !castState.stream) {
      clog('cast replay after finish: seek 0');
      await cc.seek(0); await cc.play();
      castState.ended = false; castState.playing = true;
    }
    else if (action === 'play' && !ended) { await cc.play(); castState.playing = true; }
    else if (action === 'pause') { await cc.pause(); castState.playing = false; }
    else if (action === 'seek' || (action === 'play' && ended)) {
      const target = action === 'play' ? 0 : Math.max(0, value || 0);
      if (action === 'play') clog('cast replay after finish: reload from 0');
      if (castState.stream) {
        // 변환 스트림은 탐색할 수 없어 새 위치에서 다시 LOAD한다.
        const st = castState.stream;
        const server = castState.server;
        const actual = st.encoder === 'copy'
          ? await prevKeyframeSec(st.ffprobe, st.file, target) : target;
        clog('cast seek requested=' + Math.round(target)
          + ' actualKeyframe=' + actual.toFixed(2)
          + ' encoder=' + st.encoder);
        server.killTranscodes(); // 옛 스트림 ffmpeg가 새 LOAD와 경합하지 않게
        const tUri = server.serveTranscode(
          { ffmpeg: st.ffmpeg, file: st.file, startSec: actual,
            encoder: st.encoder, vcodec: st.vcodec }, 'stream.mp4');
        const sub = st.cues && st.cues.length
          ? server.serveBytes(cuesToVtt(st.cues, Math.round(actual * 1000)),
              'subtitle.vtt', 'text/vtt; charset=utf-8')
          : null;
        await cc.load(tUri, 'video/mp4', castState.title, sub, 0,
          Math.max(0, st.fullDuration - actual),
          { server, expectServerHit: true });
        st.offset = actual;
        castState.ended = false;
        castState.playing = true;
        if (sub) setTimeout(() => {
          if (cc.open) cc.editTracks(1).catch(() => {});
        }, 1800);
      } else await cc.seek(target);
    }
    else if (action === 'volume') await cc.setVolume(value);
    else if (action === 'stop') {
      try { cc.disconnect(); } catch {}
      castState.server.stop(); castState = null;
      return { ok: true, stopped: true };
    }
    return { ok: true, playing: castState ? castState.playing : false,
      volume: cc.volumeLevel };
  }
  const d = castState.device;
  if (action === 'play') { await soap(d, 'Play', { InstanceID: 0, Speed: 1 }); castState.playing = true; }
  else if (action === 'pause') { await soap(d, 'Pause', { InstanceID: 0 }); castState.playing = false; }
  else if (action === 'seek') {
    await soap(d, 'Seek', { InstanceID: 0, Unit: 'REL_TIME',
      Target: formatTime((value || 0) * 1000) });
  } else if (action === 'stop') {
    try { await soap(d, 'Stop', { InstanceID: 0 }); } catch {}
    castState.server.stop(); castState = null;
    return { ok: true, stopped: true };
  }
  return { ok: true, playing: castState ? castState.playing : false };
}
async function status() {
  if (!castState) {
    if (pendingCast) return { active: false, connecting: true,
      phase: pendingCast.phase, pct: pendingCast.pct };
    return { active: false };
  }
  if (castState.cc) {
    const cc = castState.cc;
    cc.requestStatus();
    await new Promise((r) => setTimeout(r, 350));
    if (cc.playerState) castState.playing = cc.isPlaying();
    castState.ended = cc.playerState === 'IDLE' && cc.idleReason === 'FINISHED';
    if (castState.ended) castState.playing = false;
    return { active: true, device: castState.device.name, kind: 'chromecast',
      title: castState.title, playing: castState.playing,
      position: castState.stream
        ? castState.stream.offset + Math.max(0, cc.currentTimeSec)
        : cc.currentTimeSec,
      duration: castState.stream
        ? castState.stream.fullDuration : cc.durationSec,
      state: cc.playerState, idleReason: cc.idleReason, ended: !!castState.ended, volume: cc.volumeLevel,
      open: cc.open, closeReason: cc.closeReason, lastError: cc.lastError,
      serverHits: castState.server ? castState.server.mediaHits : 0 };
  }
  let position = -1; let duration = -1; let state = '';
  try {
    const r = await soap(castState.device, 'GetPositionInfo', { InstanceID: 0 });
    position = parseTime(tagText(r, 'RelTime')) / 1000;
    duration = parseTime(tagText(r, 'TrackDuration')) / 1000;
  } catch {}
  try {
    const r = await soap(castState.device, 'GetTransportInfo', { InstanceID: 0 });
    state = (tagText(r, 'CurrentTransportState') || '').trim();
    if (state === 'PLAYING') castState.playing = true;
    else if (state === 'PAUSED_PLAYBACK') castState.playing = false;
  } catch {}
  return { active: true, device: castState.device.name, title: castState.title,
    playing: castState.playing, position, duration, state };
}
function stopAll() {
  if (pendingCast) {
    pendingCast.cancelled = true;
    if (pendingCast.proc) { try { pendingCast.proc.kill('SIGKILL'); } catch {} }
    pendingCast = null;
  }
  if (castState) {
    if (castState.cc) try { castState.cc.disconnect(); } catch {}
    castState.server.stop(); castState = null;
  }
}
async function discover(timeoutMs) {
  const [cc, dlna] = await Promise.all([
    discoverChromecast(timeoutMs || 3500).catch(() => []),
    discoverDlna(timeoutMs || 3500).catch(() => []),
  ]);
  return [...cc, ...dlna];
}


/* ================= 크롬캐스트 (mDNS + Cast 프로토콜 자체 구현) ================= */
const CC_NS = {
  connection: 'urn:x-cast:com.google.cast.tp.connection',
  heartbeat: 'urn:x-cast:com.google.cast.tp.heartbeat',
  receiver: 'urn:x-cast:com.google.cast.receiver',
  media: 'urn:x-cast:com.google.cast.media',
};
function ccVarint(v) {
  const bytes = [];
  let n = v >>> 0;
  while (true) {
    const cur = n & 0x7f; n >>>= 7;
    if (!n) { bytes.push(cur); break; }
    bytes.push(cur | 0x80);
  }
  return Buffer.from(bytes);
}
function ccStringField(field, s) {
  const data = Buffer.from(String(s == null ? '' : s), 'utf8');
  return Buffer.concat([ccVarint((field << 3) | 2), ccVarint(data.length), data]);
}
function ccEncode(source, dest, ns, payload) {
  const body = Buffer.concat([
    Buffer.from([0x08, 0x00]),
    ccStringField(2, source), ccStringField(3, dest), ccStringField(4, ns),
    Buffer.from([0x28, 0x00]), ccStringField(6, payload || ''),
  ]);
  const hdr = Buffer.alloc(4); hdr.writeUInt32BE(body.length, 0);
  return Buffer.concat([hdr, body]);
}
function ccDecode(buf) {
  const m = { source: '', dest: '', ns: '', payload: '' };
  let pos = 0;
  const readVarint = () => {
    let v = 0; let shift = 0;
    while (pos < buf.length) {
      const cur = buf[pos++];
      v |= (cur & 0x7f) << shift;
      if (!(cur & 0x80)) break;
      shift += 7;
    }
    return v >>> 0;
  };
  while (pos < buf.length) {
    const tag = readVarint();
    const field = tag >>> 3; const wire = tag & 7;
    if (wire === 0) readVarint();
    else if (wire === 2) {
      const len = readVarint();
      if (pos + len > buf.length) break;
      const s = buf.slice(pos, pos + len).toString('utf8');
      pos += len;
      if (field === 2) m.source = s;
      else if (field === 3) m.dest = s;
      else if (field === 4) m.ns = s;
      else if (field === 6) m.payload = s;
    } else if (wire === 1) pos += 8;
    else if (wire === 5) pos += 4;
    else break;
  }
  return m;
}
function ccBuildLoad(requestId, url, mime, title, subtitleUrl, startSec, durationSec) {
  const media = {
    contentId: url, contentType: mime || 'video/mp4', streamType: 'BUFFERED',
    metadata: { type: 1, title: title || '' },
  };
  if (durationSec > 0) media.duration = durationSec;
  const req = { type: 'LOAD', requestId, autoplay: true, media };
  if (startSec > 1) req.currentTime = startSec;
  if (subtitleUrl) {
    req.activeTrackIds = [1];
    media.tracks = [{ trackId: 1, type: 'TEXT', trackContentId: subtitleUrl,
      trackContentType: 'text/vtt', subtype: 'SUBTITLES', name: '한국어',
      language: 'ko-KR' }];
    media.textTrackStyle = { backgroundColor: '#00000000',
      foregroundColor: '#FFFFFFFF', edgeType: 'OUTLINE',
      edgeColor: '#000000FF', fontScale: 1.0, fontStyle: 'NORMAL' };
  }
  return JSON.stringify(req);
}
class ChromecastClient {
  constructor(device) {
    this.device = device; this.open = false; this.transportId = null;
    this.sessionId = null; this.mediaSessionId = 0; this.requestSeq = 1;
    this.playerState = ''; this.currentTimeSec = -1; this.durationSec = -1;
    this.volumeLevel = -1; this.lastError = ''; this.buf = Buffer.alloc(0);
    this.closeReason = ''; this.lastMessageAt = 0; this.receiverExited = false;
    this.idleReason = ''; this.appId = ''; this.launchError = '';
    this.statusSeq = 0; this.loadStartedAt = 0;
    this.waiters = [];
  }
  connect() {
    return new Promise((resolve, reject) => {
      const sock = tls.connect({
        host: this.device.host, port: this.device.port || 8009,
        rejectUnauthorized: false, timeout: 8000,
      }, () => {
        this.open = true;
        this.send('receiver-0', CC_NS.connection, '{"type":"CONNECT"}')
          .then(resolve, reject);
        this.lastMessageAt = Date.now();
        this.heartbeat = setInterval(() => {
          if (this.open && this.lastMessageAt
              && Date.now() - this.lastMessageAt > 20000) {
            this.closeReason = 'TV 응답이 끊겼어요(heartbeat).';
            try { sock.destroy(); } catch {}
            return;
          }
          this.send('receiver-0', CC_NS.heartbeat, '{"type":"PING"}').catch(() => {});
        }, 5000);
      });
      this.sock = sock;
      sock.on('data', (chunk) => this.onData(chunk));
      sock.on('error', (e) => {
        this.closeReason = 'TV 연결 오류: ' + e.message;
        if (!this.open) reject(new Error('TV에 연결하지 못했어요. (' + e.message + ')'));
        this.open = false; this.notify();
      });
      sock.on('close', () => {
        if (!this.closeReason) this.closeReason = 'TV가 연결을 종료했어요.';
        this.open = false; this.notify();
      });
      sock.on('timeout', () => { sock.destroy(); });
    });
  }
  send(dest, ns, payload) {
    if (!this.open || !this.sock) return Promise.reject(new Error('TV 연결이 끊겼어요.'));
    return new Promise((resolve, reject) => {
      this.sock.write(ccEncode('sender-0', dest, ns, payload),
        (e) => (e ? reject(e) : resolve()));
    });
  }
  onData(chunk) {
    this.buf = Buffer.concat([this.buf, chunk]);
    while (this.buf.length >= 4) {
      const len = this.buf.readUInt32BE(0);
      if (len <= 0 || len > 1024 * 1024) { this.buf = Buffer.alloc(0); return; }
      if (this.buf.length < 4 + len) return;
      const body = this.buf.slice(4, 4 + len);
      this.buf = this.buf.slice(4 + len);
      this.onMessage(ccDecode(body));
    }
  }
  onMessage(m) {
    this.lastMessageAt = Date.now();
    let p = {};
    try { p = JSON.parse(m.payload || '{}'); } catch {}
    if (m.ns === CC_NS.heartbeat) {
      if (p.type === 'PING')
        this.send('receiver-0', CC_NS.heartbeat, '{"type":"PONG"}').catch(() => {});
      return;
    }
    if (m.ns === CC_NS.receiver && p.type === 'LAUNCH_ERROR') {
      this.launchError = 'LAUNCH_ERROR ' + (p.reason || '');
      clog('launch error', this.launchError);
      this.notify(); return;
    }
    if (m.ns === CC_NS.receiver && p.type === 'RECEIVER_STATUS' && p.status) {
      const apps = p.status.applications || [];
      const app = apps.find((a) => a && a.appId === 'CC1AD845') || null;
      clog('receiver status apps='
        + (apps.map((a) => a.appId + ':' + (a.displayName || '')).join(',') || 'none'));
      if (!app && this.transportId && this.appId === 'CC1AD845') {
        this.receiverExited = true;
        this.closeReason = 'TV 수신기 앱이 종료됐어요.';
        this.transportId = null; this.appId = '';
      }
      if (app) {
        this.appId = app.appId;
        if (app.transportId) this.transportId = app.transportId;
        if (app.sessionId) this.sessionId = app.sessionId;
      }
      if (p.status.volume && typeof p.status.volume.level === 'number')
        this.volumeLevel = p.status.volume.level;
    }
    if (m.ns === CC_NS.media) {
      if (p.type === 'MEDIA_STATUS' && p.status && p.status[0]) {
        const st = p.status[0];
        if (st.playerState) this.playerState = st.playerState;
        if (typeof st.currentTime === 'number') this.currentTimeSec = st.currentTime;
        if (st.media && typeof st.media.duration === 'number')
          this.durationSec = st.media.duration;
        if (st.mediaSessionId) this.mediaSessionId = st.mediaSessionId;
        this.idleReason = st.idleReason || '';
        this.statusSeq++;
        clog('media status', st.playerState || '-',
          'idle=' + (st.idleReason || '-'),
          't=' + (typeof st.currentTime === 'number' ? st.currentTime.toFixed(1) : '-'),
          'msid=' + (st.mediaSessionId || '-'),
          'tracks=' + JSON.stringify(st.activeTrackIds || []));
        if (st.volume && typeof st.volume.level === 'number')
          this.volumeLevel = st.volume.level;
      } else if (['LOAD_FAILED', 'LOAD_CANCELLED', 'INVALID_REQUEST',
        'INVALID_PLAYER_STATE'].includes(p.type)) {
        this.lastError = p.type + (p.reason ? ' ' + p.reason : '');
        clog('media error', this.lastError);
      }
    }
    this.notify();
  }
  notify() { this.waiters.splice(0).forEach((w) => w()); }
  waitFor(cond, timeoutMs) {
    return new Promise((resolve) => {
      const end = Date.now() + timeoutMs;
      const check = () => {
        if (cond()) { resolve(true); return; }
        if (Date.now() >= end || !this.open) { resolve(cond()); return; }
        this.waiters.push(() => setTimeout(check, 30));
        setTimeout(check, 400);
      };
      check();
    });
  }
  async launch() {
    if (!this.open) await this.connect();
    this.transportId = null; this.appId = ''; this.launchError = '';
    this.receiverExited = false;
    clog('launch CC1AD845 ->', this.device.host + ':' + (this.device.port || 8009));
    await this.send('receiver-0', CC_NS.receiver, JSON.stringify({
      type: 'LAUNCH', appId: 'CC1AD845', requestId: this.requestSeq++ }));
    const ok = await this.waitFor(
      () => (!!this.transportId && this.appId === 'CC1AD845') || !!this.launchError,
      20000);
    if (this.launchError)
      throw new Error('TV 수신기 실행이 거부됐어요. (' + this.launchError + ')');
    if (!ok) throw new Error('TV 수신기가 응답하지 않아요. TV 전원과 같은 Wi-Fi인지 확인해 주세요.');
    clog('launched transport=' + this.transportId);
    await this.send(this.transportId, CC_NS.connection, '{"type":"CONNECT"}');
  }
  async load(url, mime, title, subtitleUrl, startSec, durationSec, opts) {
    if (!this.transportId) await this.launch();
    this.lastError = ''; this.playerState = ''; this.idleReason = '';
    this.playingSince = 0; this.currentTimeSec = 0;
    const prevMsid = this.mediaSessionId || 0;
    if (durationSec > 0) this.durationSec = durationSec;
    const server = opts && opts.server;
    const expectHit = !!(opts && opts.expectServerHit);
    if (server) server.mediaHits = 0;
    clog('LOAD', mime, subtitleUrl ? 'with-subtitle' : 'no-subtitle',
      'start=' + Math.round(startSec || 0),
      'url=' + String(url).replace(/\/t\/[0-9a-f]+\//, '/t/…/'));
    await this.send(this.transportId, CC_NS.media,
      ccBuildLoad(this.requestSeq++, url, mime, title, subtitleUrl, startSec, durationSec));
    const t0 = Date.now(); this.loadStartedAt = t0;
    while (Date.now() - t0 < 25000) {
      if (this.playerState === 'IDLE' && this.idleReason
          && ['ERROR', 'CANCELLED', 'FINISHED'].includes(this.idleReason)
          && Date.now() - t0 > 1200)
        throw new Error('TV가 재생을 거부했어요. (IDLE/' + this.idleReason
          + ', 서버 접속 ' + (server && server.mediaHits > 0 ? '있음' : '없음')
          + ') ' + (server && server.mediaHits > 0
            ? '파일은 TV에 닿았지만 TV가 재생을 거부했어요. 변환 경로로 다시 시도해요.'
            : '코덱·컨테이너가 TV와 안 맞을 수 있어요.'));
      if (this.lastError)
        throw new Error('TV가 재생을 거부했어요. (' + this.lastError
          + ') 코덱·컨테이너가 TV와 안 맞을 수 있어요.');
      if (!this.open || this.receiverExited)
        throw new Error(this.closeReason || 'TV가 연결을 종료했어요.');
      const newSession = !prevMsid || this.mediaSessionId !== prevMsid;
      if (newSession && ['PLAYING', 'PAUSED'].includes(this.playerState)) {
        // 재생 직후 IDLE/ERROR로 죽는 경우(코덱 거부)를 성공으로 선언하지 않는다.
        if (!this.playingSince) this.playingSince = Date.now();
        if (Date.now() - this.playingSince > 2500) return this.playerState;
      } else if (this.playerState !== 'BUFFERING') this.playingSince = 0;
      if (newSession && this.playerState === 'BUFFERING'
          && (!expectHit || (server && server.mediaHits > 0))
          && Date.now() - t0 > 6000) return this.playerState;
      if (expectHit && server && server.mediaHits === 0
          && Date.now() - t0 > 12000)
        throw new Error('TV가 파일 주소에 접속하지 못했어요. '
          + '윈도우 방화벽에서 ToDa Player를 개인 네트워크에 허용해 주세요. '
          + '(설정 > 개인 정보 및 보안 > Windows 보안 > 방화벽 및 네트워크 보호 > '
          + '방화벽에서 앱 허용)');
      await new Promise((r) => setTimeout(r, 250));
    }
    throw new Error('TV 재생 시작이 확인되지 않아요. (상태 '
      + (this.playerState || '없음') + ', 서버 접속 '
      + (server && server.mediaHits > 0 ? '있음' : '없음') + ')');
  }
  mediaCmd(obj) {
    obj.mediaSessionId = this.mediaSessionId;
    obj.requestId = this.requestSeq++;
    return this.send(this.transportId, CC_NS.media, JSON.stringify(obj));
  }
  editTracks(trackId) {
    return this.mediaCmd({ type: 'EDIT_TRACKS_INFO', activeTrackIds: [trackId] });
  }
  play() { return this.mediaCmd({ type: 'PLAY' }); }
  pause() { return this.mediaCmd({ type: 'PAUSE' }); }
  seek(sec) {
    this.currentTimeSec = Math.max(0, sec);
    return this.mediaCmd({ type: 'SEEK', currentTime: Math.max(0, sec),
      resumeState: 'PLAYBACK_START' });
  }
  setVolume(level) {
    const lv = Math.max(0, Math.min(1, level));
    this.volumeLevel = lv;
    return this.send('receiver-0', CC_NS.receiver, JSON.stringify({
      type: 'SET_VOLUME', volume: { level: lv }, requestId: this.requestSeq++ }));
  }
  requestStatus() {
    if (!this.open) return;
    this.send(this.transportId || 'receiver-0', CC_NS.media,
      JSON.stringify({ type: 'GET_STATUS', requestId: this.requestSeq++ })).catch(() => {});
    this.send('receiver-0', CC_NS.receiver,
      JSON.stringify({ type: 'GET_STATUS', requestId: this.requestSeq++ })).catch(() => {});
  }
  isPlaying() { return this.playerState === 'PLAYING' || this.playerState === 'BUFFERING'; }
  disconnect() {
    try {
      if (this.open && this.transportId)
        this.mediaCmd({ type: 'STOP' }).catch(() => {});
      if (this.open && this.sessionId)
        this.send('receiver-0', CC_NS.receiver, JSON.stringify({
          type: 'STOP', sessionId: this.sessionId,
          requestId: this.requestSeq++ })).catch(() => {});
      if (this.open)
        this.send('receiver-0', CC_NS.connection, '{"type":"CLOSE"}').catch(() => {});
    } catch {}
    this.open = false;
    if (this.heartbeat) clearInterval(this.heartbeat);
    const sock = this.sock;
    setTimeout(() => { try { if (sock) sock.destroy(); } catch {} }, 250);
  }
}

/* mDNS(_googlecast._tcp) 탐색: DNS 패킷 직접 구성/파싱 */
function mdnsQuery(name) {
  const header = Buffer.alloc(12);
  header.writeUInt16BE(0, 0); header.writeUInt16BE(0, 2);
  header.writeUInt16BE(1, 4);
  const labels = name.split('.').filter(Boolean).map((l) => {
    const b = Buffer.from(l, 'utf8');
    return Buffer.concat([Buffer.from([b.length]), b]);
  });
  const tail = Buffer.alloc(5);
  tail.writeUInt16BE(12, 1); // PTR
  tail.writeUInt16BE(1, 3);  // IN
  return Buffer.concat([header, ...labels, tail]);
}
function mdnsName(buf, offset) {
  const labels = [];
  let pos = offset; let jumped = false; let endPos = offset;
  for (let guard = 0; guard < 32; guard++) {
    if (pos >= buf.length) break;
    const len = buf[pos];
    if (len === 0) { if (!jumped) endPos = pos + 1; break; }
    if ((len & 0xc0) === 0xc0) {
      if (!jumped) endPos = pos + 2;
      pos = ((len & 0x3f) << 8) | buf[pos + 1];
      jumped = true;
      continue;
    }
    labels.push(buf.slice(pos + 1, pos + 1 + len).toString('utf8'));
    pos += 1 + len;
    if (!jumped) endPos = pos;
  }
  return { name: labels.join('.'), end: endPos };
}
function parseMdns(buf) {
  if (!buf || buf.length < 12) return [];
  const qd = buf.readUInt16BE(4);
  const counts = [buf.readUInt16BE(6), buf.readUInt16BE(8), buf.readUInt16BE(10)];
  let pos = 12;
  for (let i = 0; i < qd; i++) {
    pos = mdnsName(buf, pos).end + 4;
  }
  const records = [];
  for (const count of counts) {
    for (let i = 0; i < count && pos + 10 <= buf.length; i++) {
      const nm = mdnsName(buf, pos); pos = nm.end;
      const type = buf.readUInt16BE(pos);
      const rdlen = buf.readUInt16BE(pos + 8);
      const rdata = pos + 10;
      const rec = { name: nm.name, type };
      if (type === 12) rec.ptr = mdnsName(buf, rdata).name;
      else if (type === 33 && rdlen >= 7) {
        rec.port = buf.readUInt16BE(rdata + 4);
        rec.target = mdnsName(buf, rdata + 6).name;
      } else if (type === 16) {
        rec.txt = {};
        let p = rdata;
        while (p < rdata + rdlen) {
          const l = buf[p];
          const kv = buf.slice(p + 1, p + 1 + l).toString('utf8');
          const eq = kv.indexOf('=');
          if (eq > 0) rec.txt[kv.slice(0, eq)] = kv.slice(eq + 1);
          p += 1 + l;
        }
      } else if (type === 1 && rdlen === 4) {
        rec.address = [...buf.slice(rdata, rdata + 4)].join('.');
      }
      records.push(rec);
      pos = rdata + rdlen;
    }
  }
  return records;
}
function discoverChromecast(timeoutMs) {
  return new Promise((resolve) => {
    const instances = new Map(); // instance -> {name, host, port, target}
    const addresses = new Map(); // hostname -> ip
    const sock = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    let done = false;
    const finish = () => {
      if (done) return; done = true;
      try { sock.close(); } catch {}
      const out = [];
      for (const inst of instances.values()) {
        const host = inst.host || addresses.get(inst.target);
        if (!host) continue;
        out.push({ kind: 'chromecast', name: inst.name || inst.instance,
          host, port: inst.port || 8009 });
      }
      resolve(out);
    };
    sock.on('error', finish);
    sock.on('message', (msg, rinfo) => {
      let records;
      try { records = parseMdns(msg); } catch { return; }
      for (const r of records) {
        if (r.type === 1 && r.address) addresses.set(r.name, r.address);
        if (r.type === 12 && r.ptr && r.ptr.includes('_googlecast')) {
          if (!instances.has(r.ptr)) instances.set(r.ptr, { instance: r.ptr });
        }
        if (r.type === 33 && r.name.includes('_googlecast')) {
          const inst = instances.get(r.name) || { instance: r.name };
          inst.port = r.port; inst.target = r.target;
          instances.set(r.name, inst);
        }
        if (r.type === 16 && r.name.includes('_googlecast') && r.txt) {
          const inst = instances.get(r.name) || { instance: r.name };
          if (r.txt.fn) inst.name = r.txt.fn;
          instances.set(r.name, inst);
        }
      }
      // 응답 송신 주소도 후보로 기록(같은 기기일 때)
      for (const inst of instances.values())
        if (!inst.host && inst.target && addresses.has(inst.target))
          inst.host = addresses.get(inst.target);
      void rinfo;
    });
    sock.bind(0, () => {
      try { sock.setMulticastTTL(255); } catch {}
      const q = mdnsQuery('_googlecast._tcp.local');
      sock.send(q, 5353, '224.0.0.251', () => {});
      setTimeout(() => { try { sock.send(q, 5353, '224.0.0.251', () => {}); } catch {} }, 1200);
    });
    setTimeout(finish, timeoutMs || 3500);
  });
}

module.exports = {
  discover, startCast, control, status, stopAll,
  setLogger: (fn) => { castLogger = fn; },
  CAST_PORT,
  _test: { buildSearch, parseSsdpHeaders, parseDescription, buildSoap,
    buildMetadata, formatTime, parseTime, parseRange, cuesToSrt, cuesToVtt,
    parseSmi, mimeOf, MediaServer, soap, ccEncode, ccDecode, ccBuildLoad,
    mdnsQuery, parseMdns, ChromecastClient, discoverChromecast,
    chooseLanIp, lanScore, isUsableIpv4, findLanIp, mp4MoovFirst,
    decideCastPlan, remuxForCast },
};
