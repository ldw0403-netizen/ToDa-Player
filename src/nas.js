/* ============================================================
   ToDa Player v1.4.8지푸 [수정2] NAS 통합 목록·재생 모듈
   ------------------------------------------------------------
   QuickConnect(Synology 공유 링크) / SMB / WebDAV(HTTP·HTTPS) /
   FTP / FTPS를 모두 같은 경로로 쓴다:
     nasConnect(cfg)  → { ok, items:[{name,isDir,size,url,path}], label, handle }
     항목 클릭 → url 재생(클릭 즉시 재생)
   재생 url 규칙(프로토콜별 최적 경로):
     · SMB        → UNC 경로 그대로(ffmpeg·mpv·fs 모두 네이티브 지원)
     · WebDAV     → http://127.0.0.1:47821/nasfile/<세션>/<이름> 릴레이
                    (Basic 인증 헤더·Range를 메인 프로세스가 대신 붙인다)
     · FTP/FTPS   → 동일 릴레이(PASV+REST 바이트 단위 이어받기)
     · QuickConnect→ 동일 릴레이(공유 세션 쿠키 + X-SYNO-SHARING 헤더)
   릴레이 세션은 nasSessions(메인 프로세스)에만 있어 자격증명이
   재생목록·localStorage에 노출되지 않는다.
   ============================================================ */
'use strict';
const net = require('net');
const tls = require('tls');
const fs = require('fs');
const crypto = require('crypto');
const { spawn } = require('child_process');

const NAS_MEDIA_RE = /\.(mkv|mp4|avi|mov|webm|ts|m2ts|wmv|flv|mpg|mpeg|m4v|3gp|ogv|vob|iso|rmvb|rm|asf|divx|f4v|mxf|mts|tp|trp|ogm|mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka|m3u8|mpd)$/i;

/* ---------- 공통 유틸 ---------- */
function nasError(msg) { return { ok: false, error: msg }; }
function newHandle() { return crypto.randomBytes(9).toString('hex'); }
function withTimeout(promise, ms, msg) {
  return Promise.race([promise, new Promise((_, rej) => setTimeout(() => rej(new Error(msg || '시간 초과')), ms))]);
}
function run(cmd, args, timeoutMs) {
  return new Promise((resolve) => {
    let out = '';
    let proc;
    try { proc = spawn(cmd, args, { windowsHide: true }); } catch (e) { return resolve({ code: -1, out: String(e.message || e) }); }
    const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} }, timeoutMs || 8000);
    const upd = (d) => { out += d; if (out.length > 6000) out = out.slice(-6000); };
    proc.stdout && proc.stdout.on('data', upd);
    proc.stderr && proc.stderr.on('data', upd);
    proc.on('error', (e) => { clearTimeout(killer); resolve({ code: -1, out: String(e.code || e.message || e) }); });
    proc.on('close', (code) => { clearTimeout(killer); resolve({ code, out }); });
  });
}

/* v1.5.2 NAS 버퍼링 완화: 업스트림 연결 재사용(keepAlive).
   Range 재요청·시크마다 TLS 핸드셰이크를 새로 하지 않게 에이전트를 공유한다.
   자체 서명 허용(insecure)용 에이전트는 분리해 보안 설정을 섞지 않는다. */
const _http = require('http');
const _https = require('https');
const nasAgents = {
  http: new _http.Agent({ keepAlive: true, maxSockets: 32, maxFreeSockets: 8, timeout: 60000, scheduling: 'lifo' }),
  https: new _https.Agent({ keepAlive: true, maxSockets: 32, maxFreeSockets: 8, timeout: 60000, scheduling: 'lifo' }),
  httpsInsecure: new _https.Agent({ keepAlive: true, maxSockets: 32, maxFreeSockets: 8, timeout: 60000, scheduling: 'lifo', rejectUnauthorized: false })
};
function nasAgent(u, insecure) {
  return u.protocol === 'https:' ? (insecure ? nasAgents.httpsInsecure : nasAgents.https) : nasAgents.http;
}

/* node http/https 요청(자체 서명 인증서 허용 옵션 필요 → fetch 대신 직접 구현) */
function useEnvProxy() { return !!(process.env.https_proxy || process.env.HTTPS_PROXY || process.env.http_proxy || process.env.HTTP_PROXY) && typeof fetch === 'function'; }
function httpRequest(urlStr, { method = 'GET', headers = {}, body = null, timeoutMs = 15000, insecure = false, maxBytes = 6 * 1024 * 1024 } = {}) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(urlStr); } catch { return reject(new Error('잘못된 URL이에요.')); }
    const mod = u.protocol === 'https:' ? require('https') : require('http');
    const req = mod.request(u, { method, headers, agent: useEnvProxy() ? undefined : nasAgent(u, insecure), rejectUnauthorized: !insecure, timeout: timeoutMs }, (resRaw) => {
      const chunks = []; let n = 0; let over = false;
      resRaw.on('data', (d) => { if (!over) { chunks.push(d); n += d.length; if (n >= maxBytes) over = true; } });
      resRaw.on('end', () => resolve({ status: resRaw.statusCode, headers: resRaw.headers, body: Buffer.concat(chunks).toString('utf8'), bodyBuffer: Buffer.concat(chunks), truncated: over }));
      resRaw.on('error', reject);
      if (over) { resolve({ status: resRaw.statusCode, headers: resRaw.headers, body: Buffer.concat(chunks).toString('utf8'), bodyBuffer: Buffer.concat(chunks), truncated: true }); resRaw.destroy(); }
    });
    req.on('timeout', () => { req.destroy(new Error('timeout')); });
    req.on('error', reject);
    req.end(body || undefined);
  });
}
function httpRequestStream(urlStr, { method = 'GET', headers = {}, timeoutMs = 15000, insecure = false } = {}) {
  return new Promise((resolve, reject) => {
    let u;
    try { u = new URL(urlStr); } catch { return reject(new Error('잘못된 URL이에요.')); }
    const mod = u.protocol === 'https:' ? require('https') : require('http');
    const req = mod.request(u, { method, headers, agent: useEnvProxy() ? undefined : nasAgent(u, insecure), rejectUnauthorized: !insecure, timeout: timeoutMs }, (resRaw) => resolve({ status: resRaw.statusCode, headers: resRaw.headers, stream: resRaw }));
    req.on('timeout', () => { req.destroy(new Error('timeout')); });
    req.on('error', reject);
    req.end();
  });
}

/* ============================================================
   1) SMB — Windows UNC + net use 인증
   ============================================================ */
function smbList(cfg) {
  const host = String(cfg.host || '').replace(/^[\\/]+|[\\/]+$/g, '');
  if (!host) return Promise.resolve(nasError('SMB 서버 주소를 입력하세요.'));
  const segs = String(cfg.path || '').replace(/\\/g, '/').split('/').filter(Boolean);
  if (!segs.length) return Promise.resolve(nasError('SMB는 첫 경로 조각을 공유 이름으로 넣어주세요. (예: /video)'));
  const uncRoot = `\\\\${host}\\${segs[0]}`;
  const uncPath = ['\\\\' + host + '\\' + segs[0], ...segs.slice(1)].join('\\');
  const finish = () => {
    let entries;
    try { entries = fs.readdirSync(uncPath, { withFileTypes: true }); } catch (e) {
      return nasError('SMB 폴더를 열지 못했어요: ' + (e && e.code ? e.code : String(e && e.message || e)) + ' — 공유 이름·권한을 확인하세요.');
    }
    const items = [];
    for (const e of entries) {
      if (e.isDirectory()) items.push({ name: e.name, isDir: true, path: uncPath + '\\' + e.name });
      else if (NAS_MEDIA_RE.test(e.name)) {
        let size = null;
        try { size = fs.statSync(uncPath + '\\' + e.name).size; } catch {}
        items.push({ name: e.name, isDir: false, size, path: uncPath + '\\' + e.name, url: uncPath + '\\' + e.name });
      }
    }
    return { ok: true, items, label: 'SMB \\\\' + host + '\\' + segs[0], handle: null, kind: 'smb' };
  };
  if (!cfg.user) return Promise.resolve(finish());
  return run('net', ['use', uncRoot, cfg.pass || '', '/user:' + cfg.user, '/persistent:no'], 8000).then((r) => {
    if (r.code !== 0 && !/already|이미|85|1219|has remembered|기억된/i.test(r.out)) {
      return nasError('SMB 인증 실패: ' + r.out.trim().split(/\r?\n/).filter(Boolean).pop().slice(0, 160));
    }
    return finish();
  });
}

/* ============================================================
   2) WebDAV — PROPFIND Depth:1
   ============================================================ */
function webdavNormalizePath(p) { let s = String(p || '/'); if (!s.startsWith('/')) s = '/' + s; if (s.length > 1 && s.endsWith('/')) s = s.slice(0, -1); return s; }
function webdavAttempt(cfg, proto, port) {
  const host = String(cfg.host || '').replace(/\/+$/, '');
  const base = proto + '://' + host.replace(/^https?:\/\//, '').replace(/:\d+$/, '') + (port ? ':' + port : '');
  const target = base + webdavNormalizePath(cfg.path || '/').split('/').map((x) => encodeURIComponent(x)).join('/');
  const headers = { Depth: '1' };
  if (cfg.user) headers['Authorization'] = 'Basic ' + Buffer.from(cfg.user + ':' + (cfg.pass || '')).toString('base64');
  return withTimeout(httpRequest(target, { method: 'PROPFIND', headers, timeoutMs: 5000, insecure: cfg.insecure === true }), 6500, 'WebDAV 응답 대기 시간을 넘었어요.')
    .then((r) => {
      if (r.status === 401 || r.status === 403) return { ...nasError('WebDAV 인증 실패(' + r.status + '). 아이디·비밀번호를 확인하세요.'), authFail: true };
      if (r.status !== 207 && !String(r.headers['content-type'] || '').includes('xml')) return nasError('WebDAV 응답 오류: HTTP ' + r.status);
      const xml = r.body || '';
      const items = [];
      const selfHref = webdavNormalizePath(new URL(target).pathname);
      const respRe = /<(?:[\w.-]+:)?response[^>]*>([\s\S]*?)<\/(?:[\w.-]+:)?response>/g;
      let m;
      while ((m = respRe.exec(xml))) {
        const block = m[1];
        const href = ((block.match(/<(?:[\w.-]+:)?href[^>]*>([\s\S]*?)<\/(?:[\w.-]+:)?href>/) || [])[1] || '').trim();
        if (!href) continue;
        let hrefPath;
        try { hrefPath = webdavNormalizePath(decodeURIComponent(new URL(href, base).pathname)); } catch { continue; }
        if (hrefPath === selfHref || hrefPath + '/' === selfHref || selfHref === hrefPath + '/') continue;
        const isDir = /<(?:[\w.-]+:)?collection\s*\/?>/.test(block);
        let name = ((block.match(/<(?:[\w.-]+:)?displayname[^>]*>([\s\S]*?)<\/(?:[\w.-]+:)?displayname>/) || [])[1] || '');
        name = name.replace(/<!\[CDATA\[|\]\]>/g, '').trim();
        if (!name) { const parts = hrefPath.split('/').filter(Boolean); name = parts[parts.length - 1] || ''; }
        if (!name) continue;
        if (isDir) items.push({ name, isDir: true, path: hrefPath });
        else if (NAS_MEDIA_RE.test(name)) {
          const sizeRaw = (block.match(/<(?:[\w.-]+:)?getcontentlength[^>]*>([\s\S]*?)<\/(?:[\w.-]+:)?getcontentlength>/) || [])[1];
          items.push({ name, isDir: false, size: /^\d+$/.test(String(sizeRaw).trim()) ? Number(String(sizeRaw).trim()) : null, path: hrefPath, url: base + hrefPath.split('/').map((x) => encodeURIComponent(x)).join('/') });
        }
      }
      const h = newHandle();
      return { ok: true, items, label: 'WebDAV ' + host.replace(/^https?:\/\//, ''), handle: h, kind: 'webdav', usedProto: proto, usedPort: port || '', session: { kind: 'webdav', headers, insecure: cfg.insecure === true, entryUrl: base } };
    })
    .catch((e) => nasError('WebDAV 연결 실패: ' + (e && e.message || e)));
}
async function webdavList(cfg) {
  const host = String(cfg.host || '').replace(/\/+$/, '');
  if (!host) return nasError('WebDAV 서버 주소를 입력하세요.');
  /* v1.6.4 포트 자동 탐색: 시놀로지 WebDAV 기본은 HTTPS 5006 / HTTP 5005인데
     주소만 넣고 포트를 비우면 443으로 붙어 시간 초과가 났다(실측: ddns 주소
     HTTPS 무포트 16초 실패, HTTP 5005 즉시 성공). 포트를 비웠을 때만
     기본 포트들을 차례로 시도하고, 성공한 proto/port를 돌려줘 저장하게 한다.
     인증 실패(401)는 다른 포트로 재시도하지 않는다. */
  const hostPort = (host.replace(/^https?:\/\//, '').match(/:(\d+)$/) || [])[1];
  if (cfg.port || hostPort) return webdavAttempt(cfg, cfg.proto === 'http' ? 'http' : 'https', cfg.port || hostPort);
  const cands = cfg.proto === 'http'
    ? [['http', '5005'], ['http', '']]
    : [['https', '5006'], ['https', ''], ['http', '5005']];
  let last = null;
  for (const [proto, port] of cands) {
    const r = await webdavAttempt(cfg, proto, port);
    if (r.ok || r.authFail) return r;
    last = r;
  }
  return last || nasError('WebDAV 연결 실패');
}

/* ============================================================
   3) FTP / FTPS — 최소 클라이언트(MLSD→LIST, PASV+REST+RETR)
   ============================================================ */
class FtpClient {
  constructor() { this.sock = null; this.buf = ''; this.waiters = []; this.dataTls = false; this.secureMode = 'none'; }
  connect(host, port, user, pass, secureMode, timeoutMs) {
    this.secureMode = secureMode || 'none';
    return new Promise((resolve, reject) => {
      const settled = (err) => { if (err) reject(err); else resolve(); };
      const finish = (err) => { clearTimeout(timer); settled(err); };
      const timer = setTimeout(() => { try { this.sock && this.sock.destroy(); } catch {} reject(new Error('FTP 접속 시간 초과')); }, timeoutMs || 12000);
      const startPlain = () => {
        this.sock = net.connect(port || 21, host);
        this.sock.setEncoding('utf8');
        this.sock.on('data', (d) => this._onData(d));
        this.sock.on('error', (e) => { if (!this._opened) finish(e); });
        this.sock.on('close', () => { this._opened = false; });
        this._opened = true;
        this._expect(220).then(() => finish()).catch(finish);
      };
      if (this.secureMode === 'implicit') {
        this.sock = tls.connect({ host, port: port || 990, rejectUnauthorized: false });
        this.sock.setEncoding('utf8');
        this.sock.on('data', (d) => this._onData(d));
        this.sock.on('error', (e) => { if (!this._opened) finish(e); });
        this._opened = true;
        this._expect(220).then(() => finish()).catch(finish);
      } else startPlain();
    });
  }
  _onData(d) {
    this.buf += d;
    let idx;
    while ((idx = this.buf.indexOf('\r\n')) >= 0) {
      const line = this.buf.slice(0, idx); this.buf = this.buf.slice(idx + 2);
      if (!line) continue;
      const code = Number(line.slice(0, 3));
      const multiline = line.length > 3 && line[3] === '-';
      if (!multiline) {
        const w = this.waiters.shift();
        if (w) w.resolve({ code, text: line });
      }
    }
  }
  _expect(code, timeoutMs) {
    return new Promise((resolve, reject) => {
      const w = { code, resolve, reject };
      this.waiters.push(w);
      setTimeout(() => { const i = this.waiters.indexOf(w); if (i >= 0) { this.waiters.splice(i, 1); reject(new Error('FTP 응답 시간 초과(' + code + ' 대기)')); } }, timeoutMs || 12000).unref();
    });
  }
  async cmd(line, expectCode, timeoutMs) {
    if (!this.sock || this.sock.destroyed) throw new Error('FTP 연결이 끊겼어요.');
    const p = this._expect(expectCode, timeoutMs);
    this.sock.write(line + '\r\n');
    return p;
  }
  async login(user, pass) {
    const ur = await this.cmd('USER ' + (user || 'anonymous'), 331, 8000);
    if (ur.code === 230) return;   // 비밀번호 없이 바로 로그인되는 서버
    await this.cmd('PASS ' + (pass || 'anonymous@'), 230, 8000);
  }
  async secure() {   // explicit TLS: AUTH TLS → PBSZ 0 → PROT P
    const tlsSock = await new Promise((resolve, reject) => {
      const t = tls.connect({ socket: this.sock, rejectUnauthorized: false }, () => resolve(t));
      t.on('error', reject);
      setTimeout(() => reject(new Error('TLS 승급 시간 초과')), 8000).unref();
    });
    tlsSock.setEncoding('utf8');
    tlsSock.on('data', (d) => this._onData(d));
    this.sock = tlsSock;
    this.dataTls = true;
    await this.cmd('PBSZ 0', 200, 8000);
    await this.cmd('PROT P', 200, 8000);
  }
  async _pasv() {
    const r = await this.cmd('PASV', 227, 8000);
    const m = r.text.match(/(\d+),(\d+),(\d+),(\d+),(\d+),(\d+)/);
    if (!m) throw new Error('PASV 주소를 해석하지 못했어요.');
    return { host: m[1] + '.' + m[2] + '.' + m[3] + '.' + m[4], port: Number(m[5]) * 256 + Number(m[6]) };
  }
  async list(path) {
    let feats = '';
    try { const f = await this.cmd('FEAT', 211, 6000); feats = f.text.toUpperCase(); } catch {}
    const useMlsd = feats.includes('MLSD');
    const addr = await this._pasv();
    const dataPromise = new Promise((resolve) => {
      const chunks = [];
      const ds = (this.dataTls ? tls.connect({ host: addr.host, port: addr.port, rejectUnauthorized: false }) : net.connect(addr.port, addr.host));
      ds.setEncoding('utf8');
      ds.on('data', (d) => chunks.push(d));
      ds.on('end', () => resolve(chunks.join('')));
      ds.on('error', () => resolve(chunks.join('')));
      ds.on('close', () => resolve(chunks.join('')));
    });
    const cmdLine = (useMlsd ? 'MLSD ' : 'LIST ') + (path || '.');
    const st = await this.cmd(cmdLine, 150, 10000);
    if (st.code !== 150) throw new Error('FTP 목록 명령 거부: ' + st.text);
    const text = await withTimeout(dataPromise, 15000, 'FTP 목록 수신 시간 초과');
    await this.cmd('TYPE I', 200, 6000).catch(() => {});
    return this.parseListing(text, useMlsd);
  }
  parseListing(text, mlsd) {
    const out = [];
    for (const rawLine of text.split(/\r?\n/)) {
      if (!rawLine) continue;
      if (mlsd) {
        const facts = rawLine.split(';');
        let name = facts.pop() || '';
        const fmap = {};
        facts.forEach((f) => { const i = f.indexOf('='); if (i > 0) fmap[f.slice(0, i).toLowerCase()] = f.slice(i + 1); });
        name = name.trim();
        if (!name || name === '.' || name === '..') continue;
        if (fmap.type === 'dir') out.push({ name, isDir: true });
        else if (NAS_MEDIA_RE.test(name)) out.push({ name, isDir: false, size: /^\d+$/.test(fmap.size || '') ? Number(fmap.size) : null });
      } else {
        // UNIX 형식: drwxr-xr-x 1 owner group 4096 Jan 01 12:00 name
        const unixM = rawLine.match(/^([\-dlbcps][rwxsStT\-]{9})\s+\d+\s+\S+\s+\S+\s+(\d+)\s+\w{3}\s+\d{1,2}\s+[\d:]{4,5}\s+(.+)$/);
        // DOS 형식: 01-01-24 12:00PM <DIR> name  /  01-01-24 12:00PM 4096 name
        const dosDirM = rawLine.match(/^\d{2}-\d{2}-\d{2}\s+\d{2}:\d{2}(AM|PM)\s+<DIR>\s+(.+)$/i);
        const dosFileM = rawLine.match(/^\d{2}-\d{2}-\d{2}\s+\d{2}:\d{2}(AM|PM)\s+(\d+)\s+(.+)$/i);
        if (unixM) {
          const perm = unixM[1]; const size = Number(unixM[2]); const name = unixM[3].trim();
          if (!name || name === '.' || name === '..') continue;
          if (perm[0] === 'd') out.push({ name, isDir: true });
          else if (NAS_MEDIA_RE.test(name)) out.push({ name, isDir: false, size });
        } else if (dosDirM) {
          const name = dosDirM[2].trim();
          if (name && name !== '.' && name !== '..') out.push({ name, isDir: true });
        } else if (dosFileM) {
          const name = dosFileM[3].trim();
          if (name && NAS_MEDIA_RE.test(name)) out.push({ name, isDir: false, size: Number(dosFileM[2]) });
        }
      }
    }
    return out;
  }
  async retrStream(path, start) {
    await this.cmd('TYPE I', 200, 8000);
    const addr = await this._pasv();
    const dataPromise = (this.dataTls ? tls.connect({ host: addr.host, port: addr.port, rejectUnauthorized: false }) : net.connect(addr.port, addr.host));
    if (start > 0) { const r = await this.cmd('REST ' + start, 350, 8000); if (r.code !== 350) throw new Error('FTP 이어받기(REST)가 거부됐어요.'); }
    const st = await this.cmd('RETR ' + path, 150, 10000);
    if (st.code !== 150 && st.code !== 125) { try { dataPromise.destroy(); } catch {} throw new Error('FTP 파일 열기 거부: ' + st.text); }   // 150=연결 후 시작, 125=이미 연결됨(둘 다 정상)
    return dataPromise;
  }
  quit() { try { this.sock && this.sock.write('QUIT\r\n'); } catch {} try { this.sock && this.sock.destroy(); } catch {} }
}

async function ftpList(cfg) {
  const host = String(cfg.host || '').replace(/^ftp(s)?:\/\//, '').replace(/\/+$/, '');
  if (!host) return nasError('FTP 서버 주소를 입력하세요.');
  const proto = cfg.proto || 'ftp';
  const port = cfg.port ? Number(cfg.port) : (proto === 'ftps' ? 990 : 21);
  const secureMode = proto === 'ftps' ? (cfg.ftpsMode === 'explicit' || port === 21 ? 'explicit' : 'implicit') : 'none';
  const c = new FtpClient();
  try {
    await withTimeout(c.connect(host, port, cfg.user, cfg.pass, secureMode, 12000), 15000, 'FTP 접속 시간 초과');
    if (secureMode === 'explicit') await c.secure();
    await c.login(cfg.user, cfg.pass);
    const base = (cfg.path && cfg.path !== '/') ? String(cfg.path) : '';
    const entries = await withTimeout(c.list(base), 18000, 'FTP 목록 조회 시간 초과');
    const items = entries.map((e) => ({ ...e, path: base ? base.replace(/\/$/, '') + '/' + e.name : e.name }));
    if (!items.length) return nasError('FTP 목록이 비어 있어요. 경로를 확인하세요.');
    const h = newHandle();
    const cfgForRelay = { host, port, user: cfg.user, pass: cfg.pass, secureMode };
    return { ok: true, items, label: (proto === 'ftps' ? 'FTPS ' : 'FTP ') + host, handle: h, kind: proto, session: { kind: proto, cfg: cfgForRelay } };
  } catch (e) {
    c.quit();
    return nasError('FTP 연결 실패: ' + (e && e.message || e));
  }
}

/* ============================================================
   4) QuickConnect — Synology 공유 링크
   ============================================================ */
function quickconnectParse(input) {
  let s = String(input || '').trim();
  const qcScheme = /^quickconnect:\/\/(.+)$/i.exec(s);
  if (qcScheme) s = 'https://' + qcScheme[1];
  if (!/^https?:\/\//i.test(s)) s = 'https://' + s;
  let u;
  try { u = new URL(s); } catch { return null; }
  const host = u.hostname.toLowerCase();
  if (!/(^|\.)quickconnect\.(to|cn)$/.test(host) && !/(^|\.)synology\.(me|cn)$/.test(host)) {
    // https://<qcId>.quickconnect.to 외의 호스트면 공유 링크로 보지 않는다
    if (!host) return null;
  }
  let qcId = null, linkId = null;
  const sub = host.split('.')[0];
  const segs = u.pathname.split('/').filter(Boolean);
  if (host === 'quickconnect.to' || host === 'quickconnect.cn' || host === 'global.quickconnect.to' || host === 'global.quickconnect.cn') {
    qcId = segs[0] || null; linkId = segs[1] || null;                     // quickconnect.to/<ID>/<링크코드>
  } else {
    qcId = sub;                                                            // <ID>.quickconnect.to/sharing/<링크코드>
    const shIdx = segs.indexOf('sharing');
    linkId = shIdx >= 0 ? segs[shIdx + 1] : segs[0] || null;
  }
  if (!qcId || !linkId) return null;
  return { qcId: qcId.replace(/[^0-9a-z\-_]/gi, ''), linkId: linkId.replace(/[^0-9a-zA-Z\-_]/g, ''), origin: u.origin, host };
}

async function quickconnectList(cfg, sessions) {
  const parsed = quickconnectParse(cfg.host || cfg.link || '');
  if (!parsed) return nasError('QuickConnect 링크를 인식하지 못했어요. 예: https://아이디.quickconnect.to/sharing/코드');
  const { qcId, linkId, origin } = parsed;
  const debugBase = cfg.debugBase || null;   // 하네스 실측 전용(릴리스 UI에서는 미사용)

  /* ① 코디네이터로 NAS 주소 확보 */
  let base = null, insecure = false, lastErr = '';
  if (debugBase) { base = debugBase; }
  else {
    const body = JSON.stringify([{ version: 1, command: 'get_server_info', stop_when_error: false, stop_when_success: false, id: 'dsm_https', serverID: qcId, is_gofile: false, path: linkId }]);
    let info = null;
    for (const coord of ['https://global.quickconnect.to/Serv.php', 'https://global.quickconnect.cn/Serv.php']) {
      try {
        const r = await withTimeout(httpRequest(coord, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body, timeoutMs: 15000 }), 18000, 'coordinator timeout');
        const j = JSON.parse(r.body);
        const obj = Array.isArray(j) ? j[0] : j;
        if (obj && obj.errno === 0 && obj.server) { info = obj; break; }
        lastErr = obj && obj.errinfo ? String(obj.errinfo) : ('errno ' + (obj && obj.errno));
      } catch (e) { lastErr = e && e.message || String(e); }
    }
    if (!info) return nasError('QuickConnect 서버를 찾지 못했어요. 링크가 유효한지 확인하세요. (' + String(lastErr).slice(0, 120) + ')');
    const srv = info.server;
    const cands = [];
    /* v1.5.7 직접 연결 우선: 릴레이(origin)를 먼저 잡으면 웹(직접)보다 훨씬 느리다.
       external/ddns 직접 후보를 먼저 프로브하고 릴레이는 폴백으로 둔다. */
    if (srv.external && srv.external.hostname && srv.external.port) cands.push({ host: srv.external.hostname, port: srv.external.port, insecure: false, directKind: true });
    const ddns = info.service && info.service.ddns || srv.ddns;
    if (ddns && ddns !== 'NULL') { const dm = String(ddns).match(/^(https?):\/\/([^:]+):?(\d+)?/); if (dm) cands.push({ host: dm[2], port: dm[3] || 5001, insecure: false, directKind: true }); }
    if (srv.external && srv.external.ip && srv.external.port) cands.push({ host: srv.external.ip, port: srv.external.port, insecure: true, directKind: true });
    if (origin && /quickconnect\.(to|cn)$/.test(origin)) cands.push({ direct: origin, insecure: false });
    const relay = info.service && info.service.relay_ip; if (relay) cands.push({ direct: 'https://' + relay, insecure: false });
    const lanIPs = (info.service && info.service.sdn && info.service.sdn.lan || []).slice(0, 3);
    for (const l of lanIPs) cands.push({ host: l, port: (info.service && info.service.port) || 5001, insecure: true, directKind: true });
    /* v1.6.0 후보 병렬 프로브 + 직접 후보 대기: v1.5.8은 2.5초 유예 뒤
       릴레이 성공만으로 확정해, 3초쯤 걸리는 직접 후보가 살아 있어도 릴레이로
       붙을 수 있었다(웹 15MB/s vs 앱 7MB/s 차이의 유력 원인). 직접 후보
       (external/ddns/IP/LAN)가 전부 실패로 확정되거나 하나라도 성공할 때까지
       기다리고, 릴레이만 성공한 상태에서는 확정하지 않는다(최대 5.2초). */
    {
      const probes = cands.map((c, idx) => (async () => {
        const candBase = c.direct || `https://${c.host}:${c.port}`;
        try {
          const pr = await withTimeout(httpRequest(candBase + '/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=SYNO.API.Info', { timeoutMs: 4000, insecure: c.insecure }), 5000, 'probe timeout');
          if (pr.status === 200 && pr.body.includes('"success":true')) return { idx, base: candBase, insecure: c.insecure, directKind: !!c.directKind };
          lastErr = 'probe ' + candBase + ' status ' + pr.status;
        } catch (e) { lastErr = String(e && e.message || e); }
        return null;
      })());
      const directTotal = cands.filter((c) => c.directKind).length;
      const successes = [];
      await new Promise((resolve) => {
        let done = 0; let directDone = 0; let finished = false;
        const finish = () => { if (!finished) { finished = true; resolve(); } };
        setTimeout(finish, 5200);
        if (!cands.length) return finish();
        probes.forEach((pr, idx) => pr.then((r) => {
          done += 1;
          if (cands[idx].directKind) directDone += 1;
          if (r) successes.push(r);
          if (successes.some((x) => x.directKind)) return finish();       // 직접 성공 → 즉시 확정
          if (done === probes.length) return finish();                     // 전부 확정
          if (directDone >= directTotal && successes.length) return finish(); // 직접 전부 실패 + 릴레이 성공
        }));
      });
      if (!successes.length) {
        const rest = (await Promise.all(probes)).filter(Boolean);
        successes.push(...rest);
      }
      successes.sort((a, b) => a.idx - b.idx);
      if (successes.length) { base = successes[0].base; insecure = successes[0].insecure; }
    }
    if (!base) return nasError('NAS에 도달하지 못했어요. (후보 ' + cands.length + '개 실패: ' + String(lastErr).slice(0,120) + ')');
  }
  const entryUrl = base + '/webapi/entry.cgi'; // 실측: /sharing/webapi는 코드150, /webapi가 정식
  /* v1.5.5 실측: X-SYNO-SHARING 헤더가 있으면 DSM이 Session/Initdata를 코드 150으로 거부한다.
     공유 인증은 login이 발급한 sharing_sid 쿠키만으로 한다(헤더 제거가 NAS 연결 복구). */
  const authHeaders = { 'User-Agent': 'ToDaPlayer/1.6.0' };
  let cookie = '';

  /* ② 공유 로그인(비밀번호 있는 공유면 세션 쿠키 발급) */
  const loginBody = new URLSearchParams({ api: 'SYNO.Core.Sharing.Login', version: '1', method: 'login', sharing_id: JSON.stringify(linkId), password: JSON.stringify(cfg.pass || cfg.password || '') }).toString();
  try {
    const lr = await withTimeout(httpRequest(entryUrl, { method: 'POST', headers: { 'User-Agent': 'ToDaPlayer/1.6.0', 'Content-Type': 'application/x-www-form-urlencoded' }, body: loginBody, timeoutMs: 15000, insecure }), 18000, 'login timeout');
    if (lr.status !== 200 || !lr.body.includes('"success"')) return nasError('공유 로그인 응답이 올바르지 않아요. (HTTP ' + lr.status + ' ' + lr.body.slice(0,120) + ')');
    if (!lr.body.includes('"success":true')) {
      const ec = (lr.body.match(/"code"\s*:\s*(\d+)/) || [])[1];
      return nasError(ec === '1001' ? '공유 비밀번호가 틀렸어요.' : '공유 로그인에 실패했어요. (코드 ' + (ec || '?') + ')');
    }
    try { const lj = JSON.parse(lr.body); if (lj.data && lj.data.sharing_sid) cookie = 'sharing_sid=' + lj.data.sharing_sid; } catch {}
    const setc = lr.headers['set-cookie'] || [];
    const _sc=(Array.isArray(setc)?setc:[setc]).map((c)=>String(c).split(';')[0]).filter((c)=>/sharing/i.test(c)).join('; '); if(_sc) cookie=_sc;
  } catch (e) { return nasError('공유 로그인 실패: ' + (e && e.message || e)); }
  const sessHeaders = { ...authHeaders, ...(cookie ? { Cookie: cookie } : {}) };

  /* ③ 공유 루트 확인 */
  let rootPath = null, isFolder = true, singleName = null;
  try {
    const q = new URLSearchParams({ api: 'SYNO.Core.Sharing.Initdata', version: '1', method: 'get', _sharing_id: JSON.stringify(linkId) });
    const ir = await withTimeout(httpRequest(entryUrl + '?' + q.toString(), { headers: sessHeaders, timeoutMs: 15000, insecure }), 18000, 'initdata timeout');
    const ij = JSON.parse(ir.body || '{}');
    if (!ij.success || !(ij.data && ij.data.Private && ij.data.Private.filename)) {
      // 실측: Initdata가 코드150인 DSM이 있어 Session(ExtraSession.filename/is_folder)으로 폴백
      const sq = new URLSearchParams({ api: 'SYNO.Core.Sharing.Session', version: '1', method: 'get', sharing_id: JSON.stringify(linkId), sharing_status: JSON.stringify('none') });
      const sr = await withTimeout(httpRequest(entryUrl + '?' + sq.toString(), { headers: sessHeaders, timeoutMs: 15000, insecure }), 18000, 'session timeout');
      const fn = (sr.body.match(/"filename"\s*:\s*"((?:[^"\\]|\\.)*)"/) || [])[1];
      const isf = /"is_folder"\s*:\s*true/.test(sr.body);
      if (!fn) return nasError('공유 정보를 읽지 못했어요. (Initdata 코드 ' + ((ij.error && ij.error.code) || '?') + ', Session HTTP ' + sr.status + ')');
      singleName = JSON.parse('"' + fn + '"'); isFolder = isf; rootPath = '/' + singleName;
    } else {
    const sharing = (ij.data && ij.data.Sharing && ij.data.Sharing.app) || {};
    isFolder = sharing.is_folder !== false;
    singleName = (ij.data && ij.data.Private && ij.data.Private.filename) || null;
    rootPath = '/' + (singleName || '');
    if (!singleName) return nasError('이 공유는 폴더 목록을 제공하지 않아요.');
    }
  } catch (e) { return nasError('공유 정보 조회 실패: ' + (e && e.message || e)); }

  const listFolder = async (folderPath) => {
    const q = new URLSearchParams({
      api: 'SYNO.FolderSharing.List', version: '2', method: 'list',
      offset: '0', limit: '1000', sort_by: '"name"', sort_direction: '"ASC"',
      action: '"enum"', filetype: '"all"',
      additional: JSON.stringify(['size', 'time', 'type']),
      folder_path: JSON.stringify(folderPath), _sharing_id: JSON.stringify(linkId)
    });
    const r = await withTimeout(httpRequest(entryUrl + '?' + q.toString(), { headers: sessHeaders, timeoutMs: 20000, insecure }), 25000, 'list timeout');
    const j = JSON.parse(r.body || '{}');
    if (!j.success) return nasError('공유 목록을 가져오지 못했어요. (코드 ' + ((j.error && j.error.code) || '?') + ', 경로 ' + folderPath + ')');
    const items = [];
    for (const f of (j.data && j.data.files) || []) {
      const add = f.additional || {};
      if (f.isdir) items.push({ name: f.name, isDir: true, path: f.path });
      else if (NAS_MEDIA_RE.test(f.name)) items.push({ name: f.name, isDir: false, size: add.size || null, path: f.path });
    }
    return { ok: true, items, root: rootPath };
  };

  /* ④ 목록 반환 + 릴레이용 세션 등록 */
  if (!isFolder) {
    const items = [{ name: singleName, isDir: false, path: rootPath }];
    const h = registerNasSession(sessions, { kind: 'quickconnect', entryUrl, headers: sessHeaders, insecure, linkId });
    return { ok: true, items, label: 'QuickConnect ' + qcId + ' (파일 공유)', handle: h, kind: 'quickconnect' };
  }
  let result;
  if (cfg.path && cfg.path !== '/' && cfg.path !== rootPath) {
    result = await listFolder(String(cfg.path));
    if (!result.ok) result = await listFolder(rootPath);   // 저장된 옛 경로(/video 등)가 공유 밖이면 루트로 복구
  } else result = await listFolder(rootPath);
  if (!result.ok) return result;
  const h = registerNasSession(sessions, { kind: 'quickconnect', entryUrl, headers: sessHeaders, insecure, linkId });
  return { ok: true, items: result.items, label: 'QuickConnect ' + qcId, handle: h, kind: 'quickconnect' };
}

function registerNasSession(sessions, meta) {
  if (!sessions) return null;
  const h = newHandle();
  sessions.set(h, { ...meta, files: new Map(), expires: Date.now() + 30 * 60 * 1000 });
  return h;
}

/* ============================================================
   진입점: nasConnect(cfg) — 프로토콜 통일 분기
   cfg: { proto, host, port, user, pass, path, handle?, debugBase? }
   ============================================================ */
async function nasConnect(cfg, sessions) {
  const proto = String(cfg && cfg.proto || '').toLowerCase();
  try {
    if (proto === 'smb') return await smbList(cfg);
    if (proto === 'http' || proto === 'https' || proto === 'webdav') { cfg.proto = proto === 'webdav' ? 'https' : proto; return await webdavList(cfg); }
    if (proto === 'ftp' || proto === 'ftps') return await ftpList(cfg);
    if (proto === 'quickconnect') return await quickconnectList(cfg, sessions);
    return nasError('지원하지 않는 연결 방식이에요: ' + (proto || '(없음)'));
  } catch (e) {
    return nasError('NAS 연결 중 오류가 발생했어요: ' + (e && e.message || e));
  }
}

module.exports = { nasConnect, quickconnectParse, NAS_MEDIA_RE, FtpClient, registerNasSession, httpRequest, httpRequestStream, webdavNormalizePath };
