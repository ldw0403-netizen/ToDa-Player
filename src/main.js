const { app, BrowserWindow, dialog, ipcMain, Tray, Menu, nativeImage, shell, protocol, net: electronNet, session, powerSaveBlocker, safeStorage } = require('electron');
const { pathToFileURL } = require('url');
app.setName('ToDa Player');
if (process.platform === 'win32') app.setAppUserModelId('com.todaplayer.app');
app.disableHardwareAcceleration();
protocol.registerSchemesAsPrivileged([{ scheme: 'toda', privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true } }]);
const path = require('path');
const fs = require('fs');
const net = require('net');
const { spawn } = require('child_process');
/* v1.6.9 앱 내부 저장: EXE 옆에 data 폴더를 따로 만들지 않는다.
   설정·최근 재생·로그·Whisper 엔진/모델은 앱 내부 저장소
   (%APPDATA%\ToDaPlayer)에 쌓인다. 로그는 정보의 내보내기 버튼으로 꺼낸다. */
const portableDir = process.env.PORTABLE_EXECUTABLE_DIR || '';
try {
  const internalDir = path.join(app.getPath('appData'), 'ToDaPlayer');
  fs.mkdirSync(internalDir, { recursive: true });
  app.setPath('userData', internalDir);
  app.setPath('sessionData', internalDir);
} catch {}
function logFilePath() { return path.join(app.getPath('userData'), 'toda-log.txt'); }
function todaLogLine(m) {
  try {
    fs.mkdirSync(path.dirname(logFilePath()), { recursive: true });
    fs.appendFileSync(logFilePath(), '[' + new Date().toISOString() + '] ' + m + '\n');
  } catch {}
}
/* 시작 단계 예외 하나로 창이 아예 안 뜨는 일을 막는다. 로그만 남기고 계속 간다. */
process.on('uncaughtException', (e) => { todaLogLine('[fatal] uncaughtException ' + (e && e.stack || e)); });
process.on('unhandledRejection', (e) => { todaLogLine('[fatal] unhandledRejection ' + (e && e.stack || e)); });
/* v1.6.9 기존 EXE 옆 data 폴더 마이그레이션: 설정·Mornye 폴더 기억은
   기존 data 쪽이 더 최신이면 가져오고, Whisper 엔진/모델·자막 파일은
   내부 저장소에 없는 것만 복사한다(ggml 모델 재다운로드 방지).
   기존 data 폴더는 지우지 않는다(사용자가 확인 후 정리). */
function migratePortableData() {
  if (!portableDir) return;
  const srcDir = path.join(portableDir, 'data');
  const dest = app.getPath('userData');
  if (!fs.existsSync(srcDir) || path.resolve(srcDir) === path.resolve(dest)) return;
  const newer = (src, dst) => { try { return !fs.existsSync(dst) || fs.statSync(src).mtimeMs > fs.statSync(dst).mtimeMs; } catch { return false; } };
  for (const name of ['toda-state.json', 'mornye-folder.txt']) {
    const src = path.join(srcDir, name); const dst = path.join(dest, name);
    try { if (fs.existsSync(src) && newer(src, dst)) { fs.copyFileSync(src, dst); todaLogLine('[migrate] ' + name + ' ← ' + src); } } catch {}
  }
  try {
    const logSrc = path.join(srcDir, 'toda-log.txt'); const logDst = path.join(dest, 'toda-log.txt');
    if (fs.existsSync(logSrc) && !fs.existsSync(logDst)) fs.copyFileSync(logSrc, logDst);
  } catch {}
  const copyMissing = (src, dst) => {
    let entries = []; try { entries = fs.readdirSync(src, { withFileTypes: true }); } catch { return; }
    try { fs.mkdirSync(dst, { recursive: true }); } catch {}
    for (const e of entries) {
      const s2 = path.join(src, e.name); const d2 = path.join(dst, e.name);
      try {
        if (e.isDirectory()) copyMissing(s2, d2);
        else if (e.isFile() && !fs.existsSync(d2)) { fs.copyFileSync(s2, d2); todaLogLine('[migrate] ' + d2 + ' ← ' + s2); }
      } catch {}
    }
  };
  copyMissing(path.join(srcDir, 'whisper'), path.join(dest, 'whisper'));
  try {
    for (const name of fs.readdirSync(srcDir)) {
      if (/\.srt$/i.test(name) && !fs.existsSync(path.join(dest, name))) {
        try { fs.copyFileSync(path.join(srcDir, name), path.join(dest, name)); } catch {}
      }
    }
  } catch {}
}
// v1.3.3 [패치1] (필수) yt-search 모듈 로드 — v1.3.2에서 require가 빠져 있어
// searchYouTubeVideos가 ReferenceError로 IPC가 취소되고 '조회 중...'에서 영구 멈췄다.
const { searchFirstPage, fetchNextPage, searchYouTubeVideos, YT_USER_AGENT, YT_ACCEPT_LANGUAGE } = require('./yt-search');
// v1.4.8지푸 [수정2] NAS 통합 모듈 — QuickConnect/SMB/WebDAV/FTP/FTPS를 한 목록·재생 경로로
const { nasConnect } = require('./nas');
// 자막 싱크 자동수정 코어(에너지 VAD + 오프셋/드리프트 추정)
const subtitleSync = require('./subtitle-sync');
const aiCtx = require('./ai-context');
const dlnaCast = require('./cast'); // DLNA 네트워크 전송(표준 방식 자체 구현) // v1.8.3 맥락 번역 분류·프롬프트·가사 순위 공용 로직


/* NAS 릴레이 세션 레지스트리: 자격증명·쿠키는 메인 프로세스에만 둔다(재생목록·localStorage 미노출).
   항목 url = http://127.0.0.1:47821/nasfile/<세션>/<파일명> — 릴레이가 인증 헤더와 Range를 대신 붙인다. */
const nasSessions = new Map();
const streamProbeCache = new Map();   // v1.7.1 스트림 진단 캐시
setInterval(() => { const now = Date.now(); for (const [k, v] of nasSessions) if (v.expires < now) nasSessions.delete(k); }, 60 * 1000).unref();
function nasSessionTouch(h) { const s = nasSessions.get(h); if (s) { s.expires = Date.now() + 30 * 60 * 1000; return s; } return null; }

const APP_NAME = 'ToDa Player';
const BOOK_EXTS = new Set(['.pdf','.epub','.cbz','.zip','.txt','.md','.html','.htm','.fb2','.docx','.jpg','.jpeg','.png','.gif','.webp','.bmp','.avif','.svg']);
const VIDEO_EXTS = new Set(['.mkv','.mp4','.avi','.mov','.webm','.ts','.m2ts','.wmv','.flv','.mpg','.mpeg','.m4v','.3gp','.ogv','.vob','.iso','.rmvb','.rm','.asf','.divx','.f4v','.mxf','.mts','.tp','.trp','.ogm','.wm','.mp2','.m1v','.m2v','.mp4v','.3g2','.swf','.amr','.mid','.midi','.tta','.wv','.shn','.tak','.dts','.ac3','.eac3','.m4b','.m4p','.oga','.spx','.caf','.mp3','.flac','.wav','.m4a','.aac','.ogg','.opus','.wma','.ape','.alac','.aiff','.dsf','.dff','.mka','.nut','.m3u8','.mpd']);   /* v1.4.7 [섹션1] NUT·HLS(m3u8)·DASH(mpd) 확장 — 파일 대화상자·드래그앤드롭·폴더 스캐너가 동일 상수 참조 */
let mainWindow = null;
let videoWindow = null;
let subtitleWindow = null;
let splashWindow = null;
let tray = null;
let mpvProcess = null;
let mpvSocket = null;
let mpvBuffer = '';
let mpvReady = false;
let pendingFile = null;
let videoBounds = null;
let nativeChild = null; let user32 = null; let koffiLib = null;

const defaultSettings = {
  theme: 'system', playbackTheme: 'black', aspect: 'original', audioMode: 'shared',
  hdrMode: 'auto', volume: 80, speed: 1, subtitleDelay: 0, subSize: 34,
  hwdec: 'auto', nasProtocol: 'smb', subtitleEffect: 'karaoke', subtitleColor: '#159B06', subtitleTextColor: '#ffffff', subtitleBgOpacity: 0, subtitlePos: 92, subtitleMode: 'existing', nasUrl: '', mornyeFolder: '', aiModel: 'muse-ember', apiKey: '', apiKeys: {}, opensubKey: '', zhipuEndpoint: 'cn', tmdbKey: '', aiTranslateLyrics: true, whisperSaveDir: '', aiSaveDir: '', opensubSaveDir: '', inviteLink: '', inviteCode: '9URTOM', upscaleModel: 'sharp', upscaleStrength: 35, brightness: 100
};
let settings = { ...defaultSettings };
let recent = [];

function assetPath(name) { return path.join(__dirname, '..', 'assets', name); }
function statePath() { return path.join(app.getPath('userData'), 'toda-state.json'); }
function loadState() {
  try {
    const data = JSON.parse(fs.readFileSync(statePath(), 'utf8'));
    const raw = data.settings || {};
    settings = { ...defaultSettings, ...raw };
    // v1.6.9 Jackett·qBittorrent 입력 제거: 예전 설정값도 남기지 않는다.
    for (const k of ['jackettUrl', 'jackettKey', 'qbitUrl', 'qbitUser', 'qbitPass']) delete settings[k];
    // v1.0.8까지의 자막 크기(%, 기본 100) → v1.0.9 px 값(기본 34) 마이그레이션
    if (raw.subtitleSize != null && raw.subSize == null) settings.subSize = Math.min(64, Math.max(16, Math.round(34 * raw.subtitleSize / 100)));
    settings.nasUrl = aiCtx.stripUrlUserinfo(settings.nasUrl || ''); // v1.8.3 자격증명 복제본 제거
    recent = Array.isArray(data.recent) ? data.recent.slice(0, 50) : [];
  } catch {}
}
function saveState() {
  try {
    fs.mkdirSync(path.dirname(statePath()), { recursive: true });
    const tmp = statePath() + '.tmp';
    fs.writeFileSync(tmp, JSON.stringify({ settings, recent }, null, 2));
    fs.renameSync(tmp, statePath());
    return true;
  } catch (e) {
    // v1.5.4 저장 실패를 삼키지 않는다 — Mornye 경로가 왜 안 남는지 로그로 좁힌다.
    todaLogLine('[state] 저장 실패 ' + statePath() + ' ' + (e && e.message || e));
    return false;
  }
}
/* v1.5.4 Mornye 폴더는 settings와 별도 파일에도 기억한다.
   렌더러가 옛 settings 전체를 저장하거나 settings 파일 쓰기가 경합해도
   지정 경로가 사라지지 않게 하고, 쓰기 후 읽어 검증까지 한다. */
function mornyeFolderFile() { return path.join(app.getPath('userData'), 'mornye-folder.txt'); }
function readMornyeFolder() {
  try { const v = fs.readFileSync(mornyeFolderFile(), 'utf8').trim(); if (v) return v; } catch {}
  return String(settings.mornyeFolder || '').trim();
}
function rememberMornyeFolder(dir) {
  settings.mornyeFolder = dir;
  const okState = saveState();
  let okFile = false, readback = '';
  try {
    fs.mkdirSync(path.dirname(mornyeFolderFile()), { recursive: true });
    fs.writeFileSync(mornyeFolderFile(), dir, 'utf8');
    readback = fs.readFileSync(mornyeFolderFile(), 'utf8').trim();
    okFile = readback === dir;
  } catch (e) { todaLogLine('[mornye] 폴더 파일 저장 실패 ' + dir + ' ' + (e && e.message || e)); }
  todaLogLine('[mornye] 폴더 기억 dir=' + dir + ' state=' + okState + ' file=' + okFile + ' readback=' + readback);
  return okFile;
}
function engineDir() {
  const candidates = [
    path.join(process.resourcesPath || '', 'engine'),
    path.join(__dirname, '..', 'engine'),
    path.join(path.dirname(process.execPath), 'engine')
  ];
  return candidates.find((d) => d && fs.existsSync(d)) || candidates[1];
}
function binExt(){return process.platform==='win32'?'.exe':'';}
/* v1.8.9 엔진 일괄 업데이트: 받은 엔진은 userData/engine에 두고 내장본보다 먼저 쓴다.
   설치 폴더를 건드리지 않아 권한 문제 없이 교체되고, 앱 업데이트와도 충돌하지 않는다. */
function userEngineDir(){try{return path.join(app.getPath('userData'),'engine');}catch{return '';}}
function userEngineFile(name){const d=userEngineDir();if(!d)return null;const f=path.join(d,name);return fs.existsSync(f)?f:null;}
function ytDlpPath() { const u=userEngineFile('yt-dlp'+binExt()); if(u)return u; const f = path.join(engineDir(), 'yt-dlp'+binExt()); return fs.existsSync(f) ? f : null; }
function resolveBinaryPath(name){const u=userEngineFile(name+binExt())||(process.platform==='darwin'?userEngineFile(name+'-'+process.arch):null);if(u)return u;if(process.platform==='darwin'){const a=path.join(engineDir(),name+'-'+process.arch);if(fs.existsSync(a))return a;}const f=path.join(engineDir(),name+binExt());return fs.existsSync(f)?f:name+binExt();} function ffmpegPath(){return resolveBinaryPath('ffmpeg');}
function enginePath() {
  const u=userEngineFile('mpv.exe'); if(u) return u;
  const candidates = [
    path.join(process.resourcesPath || '', 'engine', 'mpv.exe'),
    path.join(__dirname, '..', 'engine', 'mpv.exe'),
    path.join(path.dirname(process.execPath), 'engine', 'mpv.exe')
  ];
  return candidates.find((p) => p && fs.existsSync(p)) || null;
}
/* v1.6.4 트랙 전환: ffprobe로 오디오/자막 트랙 목록을 읽고,
   내장 자막은 ffmpeg로 SRT 추출해 cues로 바꾼다. 그림 자막(PGS/DVD/DVB)은
   텍스트 변환이 안 되므로 bitmap으로 표시해 렌더러가 안내하게 한다. */
const BITMAP_SUB_CODECS = new Set(['hdmv_pgs_subtitle', 'dvd_subtitle', 'dvb_subtitle', 'xsub']);
function parseSrtText(text) {
  const cues = [];
  const re = /(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)[^\n]*\n([\s\S]*?)(?=\n\n|$)/g; let m;
  while ((m = re.exec(String(text || '')))) {
    const txt = m[9].replace(/<[^>]+>/g, '').replace(/\{[^}]*\}/g, '').trim();
    if (txt) cues.push({ start: +m[1] * 3600 + +m[2] * 60 + +m[3] + +m[4] / 1000, end: +m[5] * 3600 + +m[6] * 60 + +m[7] + +m[8] / 1000, text: txt });
  }
  return cues;
}

/* v1.7.1 ASS 효과 없애기: strip=true면 오버라이드 태그·드로잉·위치/애니메이션
   명령을 전부 제거한 일반 자막, false면 굵기·기울임·밑줄·색상·줄바꿈만
   안전한 HTML로 살린다(렌더러가 다시 화이트리스트로 거른다). */
function assCueText(raw, strip) {
  let t = String(raw || '');
  // 드로잉 모드(\p1 ... \p0) 내용은 그림 명령이라 양쪽 모두 제거
  t = t.replace(/\{[^}]*\\p[1-9][^}]*\}[\s\S]*?(?:\{[^}]*\\p0[^}]*\}|$)/g, '');
  if (strip) {
    return { text: t.replace(/\{[^}]*\}/g, '').replace(/\\N/g, ' ').replace(/\\n/g, ' ').replace(/\\h/g, ' ').replace(/\s+/g, ' ').trim(), html: null };
  }
  const placeholders = [];
  const keep = (html) => { placeholders.push(html); return '\u0001' + (placeholders.length - 1) + '\u0002'; };
  t = t.replace(/\{([^}]*)\}/g, (whole, tags) => {
    let out = '';
    if (/\\b1\b/.test(tags)) out += keep('<b>');
    if (/\\b0\b/.test(tags)) out += keep('</b>');
    if (/\\i1\b/.test(tags)) out += keep('<i>');
    if (/\\i0\b/.test(tags)) out += keep('</i>');
    if (/\\u1\b/.test(tags)) out += keep('<u>');
    if (/\\u0\b/.test(tags)) out += keep('</u>');
    const cm = tags.match(/\\1?c&H([0-9A-Fa-f]{6,8})&/);
    if (cm) { const hex = cm[1].slice(-6); const rr = hex.slice(4, 6), gg = hex.slice(2, 4), bb = hex.slice(0, 2); out += keep('<span style="color:#' + rr + gg + bb + '">'); }
    if (/\\r\b/.test(tags)) out += keep('</span></b></i></u>');
    return out;
  });
  const plain = t.replace(/\\N/g, ' ').replace(/\\n/g, ' ').replace(/\\h/g, ' ').replace(/[\u0001\u0002]\d*[\u0002]?/g, '').replace(/\s+/g, ' ').trim();
  let html = t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/\\N/g, keep('<br>')).replace(/\\n/g, keep('<br>')).replace(/\\h/g, '&nbsp;');
  html = html.replace(/\u0001(\d+)\u0002/g, (m, i) => placeholders[Number(i)] || '');
  return { text: plain, html: html.trim() || null };
}
function parseAssText(text, strip) {
  const cues = [];
  const tc = (t) => { const m = String(t).trim().match(/(\d+):(\d+):(\d+(?:\.\d+)?)/); return m ? +m[1] * 3600 + +m[2] * 60 + +m[3] : 0; };
  // [Events] Format 줄로 Text 필드 위치를 확인한다(기본 10번째)
  let textIdx = 9, startIdx = 1, endIdx = 2, inEvents = false;
  String(text || '').split(/\r?\n/).forEach((l) => {
    if (/^\[Events\]/i.test(l.trim())) { inEvents = true; return; }
    if (/^\[/.test(l.trim())) inEvents = false;
    if (inEvents && /^Format:/i.test(l)) {
      const fields = l.slice(l.indexOf(':') + 1).split(',').map((x) => x.trim().toLowerCase());
      const ti = fields.indexOf('text'), si = fields.indexOf('start'), ei = fields.indexOf('end');
      if (ti >= 0) textIdx = ti; if (si >= 0) startIdx = si; if (ei >= 0) endIdx = ei;
      return;
    }
    if (!/^Dialogue:/i.test(l)) return;
    const parts = l.slice(l.indexOf(':') + 1).split(',');
    if (parts.length <= textIdx) return;
    const { text: txt, html } = assCueText(parts.slice(textIdx).join(','), strip);
    if (txt) cues.push({ start: tc(parts[startIdx]), end: tc(parts[endIdx]), text: txt, ...(html ? { html } : {}) });
  });
  return cues;
}

/* v1.7.1 NAS 자막: 릴레이로 받은 자막 바이트를 확장자별로 파싱한다. */
// v1.9.2 가사 구간 표시(v1:, [v2], Verse 1:, Chorus:)는 가사가 아니라 제거한다.
function stripLyricsPrefix(t) {
  return String(t || '')
    .replace(/^\s*(?:\[\s*)?(?:v|verse|chorus|bridge|intro|outro|pre-chorus|hook)\s*\d*\s*(?:\]|[:：.)])\s*/i, '')
    .replace(/\s+(?:v|verse)\d+\s*[:：]\s*/gi, ' ')
    .trim();
}
function parseSubtitleBuffer(buf, name, assStrip) {
  let text;
  try { text = new TextDecoder('utf-8', { fatal: true }).decode(buf); } catch { text = new TextDecoder('euc-kr').decode(buf); }
  if (/\.(ass|ssa)$/i.test(name)) return parseAssText(text, assStrip);
  if (/\.smi$/i.test(name)) {
    const cues = []; const re = /<SYNC Start=(\d+)[^>]*>([\s\S]*?)(?=<SYNC|$)/gi; let m;
    while ((m = re.exec(text))) { const t = m[2].replace(/<[^>]+>/g, ' ').replace(/&nbsp;/g, ' ').replace(/\s+/g, ' ').trim(); if (t) cues.push({ start: Number(m[1]) / 1000, end: Number(m[1]) / 1000 + 4, text: t }); }
    cues.forEach((c, i) => { if (cues[i + 1]) c.end = Math.max(c.start + 0.5, cues[i + 1].start); });
    return cues;
  }
  if (/\.lrc$/i.test(name)) {
    const cues = [];
    const _off = (text.match(/\[offset:\s*([+-]?\d+)\]/i) || [])[1];
    const offSec = _off ? Number(_off) / 1000 : 0;   // 가사 싱크 오프셋 보정
    text.split(/\r?\n/).forEach((l) => { const stamps = [...l.matchAll(/\[(\d+):(\d+(?:\.\d+)?)\]/g)]; const txt = stripLyricsPrefix(l.replace(/\[[^\]]*\]/g, '').replace(/<\d+:\d+(?:\.\d+)?>/g, '')); if (stamps.length && txt) for (const m of stamps) cues.push({ start: Math.max(0, Number(m[1]) * 60 + Number(m[2]) + offSec), end: 0, text: txt }); });
    cues.sort((a, b) => a.start - b.start); cues.forEach((c, i) => { c.end = cues[i + 1] ? cues[i + 1].start : c.start + 5; });
    return cues;
  }
  return parseSrtText(text);   // srt/vtt 공용
}
function fetchLoopbackBuffer(urlStr, maxBytes, cb) {
  let done = false; const finish = (buf) => { if (done) return; done = true; cb(buf); };
  try {
    const req = require('http').get(urlStr, (res) => {
      if (res.statusCode !== 200) { res.resume(); return finish(null); }
      const chunks = []; let n = 0;
      res.on('data', (d) => { n += d.length; if (n > (maxBytes || 8 * 1024 * 1024)) { req.destroy(); finish(null); return; } chunks.push(d); });
      res.on('end', () => finish(Buffer.concat(chunks)));
      res.on('error', () => finish(null));
    });
    req.setTimeout(20000, () => { req.destroy(); finish(null); });
    req.on('error', () => finish(null));
  } catch { finish(null); }
}
function probeStreams(file, cb) {
  const proc = spawn(resolveBinaryPath('ffprobe'), ['-v', 'error', '-print_format', 'json', '-show_streams', file], { windowsHide: true });
  let out = ''; let done = false;
  const finish = (streams) => { if (done) return; done = true; clearTimeout(killer); cb(streams); };
  const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish(null); }, 6000);
  proc.stdout.on('data', (d) => out += d);
  proc.on('error', () => finish(null));
  proc.on('close', () => { try { finish(JSON.parse(out).streams || []); } catch { finish(null); } });
}
function trackInfo(streams) {
  const pick = (type) => (streams || []).filter((x) => x.codec_type === type).map((x) => ({
    index: x.index,
    codec: x.codec_name || '',
    channels: x.channels || null,
    channelLayout: x.channel_layout || null,
    language: (x.tags && (x.tags.language || x.tags.LANGUAGE)) || '',
    title: (x.tags && (x.tags.title || x.tags.TITLE)) || '',
    default: !!(x.disposition && x.disposition.default),
    forced: !!(x.disposition && x.disposition.forced),
    bitmap: BITMAP_SUB_CODECS.has(x.codec_name || '')
  }));
  return { audio: pick('audio'), subtitle: pick('subtitle') };
}
/* v1.7.1 피드백4: language가 und여도 제목의 '한글/Korean'으로 언어를 판정 */
function trackLangMatches(t, want) {
  const w = String(want || '').toLowerCase(); if (!w) return false;
  const lang = String((t && t.language) || '').toLowerCase();
  const norm = { kor:'ko', korean:'ko', jpn:'ja', japanese:'ja', eng:'en', english:'en', chi:'zh', zho:'zh', chinese:'zh' };
  if ((norm[lang] || lang.split(/[-_]/)[0]) === w) return true;
  const title = String((t && t.title) || '');
  const byTitle = [[/한글|한국어|korean/i,'ko'],[/일본어|japanese/i,'ja'],[/영어|english/i,'en'],[/중국어|chinese/i,'zh']];
  return byTitle.some(([re, code]) => code === w && re.test(title));
}
function extractEmbeddedSubtitle(file, relIdx, cb, opts) {
  const keepAss = opts && opts.strip === false && /^(ass|ssa)$/i.test(opts.codec || '');
  const proc = spawn(ffmpegPath(), ['-hide_banner', '-loglevel', 'error', '-i', file, '-map', '0:s:' + relIdx, '-f', keepAss ? 'ass' : 'srt', 'pipe:1'], { windowsHide: true });
  let out = ''; let done = false;
  const finish = (cues) => { if (done) return; done = true; clearTimeout(killer); cb(cues); };
  const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} todaLogLine('[subtitle] 내장 자막 추출 타임아웃 strack=' + relIdx + ' ' + file); finish([]); }, 20000);
  proc.stdout.on('data', (d) => { out += d; if (out.length > 8 * 1024 * 1024) { try { proc.kill('SIGKILL'); } catch {} } });
  proc.on('error', () => finish([]));
  proc.on('close', () => { const cues = keepAss ? parseAssText(out, false) : parseSrtText(out); todaLogLine('[subtitle] 내장 자막 추출 strack=' + relIdx + ' cues=' + cues.length + ' ' + file); finish(cues); });
}
function sendEvent(data) { if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('player:event', data); }
function setTray(state) {
  if (!tray) return;
  const icon = nativeImage.createFromPath(assetPath(`status-${state}-32.png`));
  if (!icon.isEmpty()) tray.setImage(icon);
  tray.setToolTip(`${APP_NAME} - ${state}`);
}
function createSplash() {
  splashWindow = new BrowserWindow({ width: 800, height: 450, frame: false, resizable: false, center: true, backgroundColor: '#05070a', icon: assetPath('icon-256.png'), webPreferences: { contextIsolation: true } });
  splashWindow.loadFile(assetPath('splash-800x450.png'));
}
function createWindows() {
  try { createSplash(); } catch (e) { todaLogLine('[start] splash 실패: ' + (e && e.message || e)); splashWindow = null; }
  mainWindow = new BrowserWindow({
    width: 1320, height: 820, minWidth: 960, minHeight: 600, show: false,
    backgroundColor: '#05070a', title: APP_NAME, icon: assetPath('icon-256.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, backgroundThrottling: false }
  });
  /* v1.6.2 시작 검은화면 수정: 로컬 서버가 아직 안 떴거나 포트 경합으로
     loadURL이 연결 거부되면 검은 배경만 남았다. 실패 시 재시도하고,
     렌더러 오류를 로그에 남기며, ready-to-show가 안 와도 창을 띄운다. */
  let loadTries = 0;
  const loadMain = () => { loadTries += 1; mainWindow.loadURL('http://127.0.0.1:47821/index.html').catch((e) => todaLogLine('[load] loadURL 실패 ' + loadTries + '회: ' + (e && e.message || e))); };
  mainWindow.webContents.on('did-fail-load', (_e, code, desc, url, isMainFrame) => {
    todaLogLine('[load] did-fail-load code=' + code + ' ' + desc + ' url=' + url + ' mainFrame=' + isMainFrame + ' tries=' + loadTries);
    if (isMainFrame && loadTries < 20 && !mainWindow.isDestroyed()) setTimeout(loadMain, 500);
  });
  mainWindow.webContents.on('console-message', (_e, level, message) => { if (level >= 2) todaLogLine('[renderer] ' + message); });
  mainWindow.webContents.on('render-process-gone', (_e, details) => {
    todaLogLine('[load] render-process-gone reason=' + (details && details.reason));
    if (!mainWindow.isDestroyed()) setTimeout(loadMain, 500);
  });
  mainWindow.webContents.once('did-finish-load', () => todaLogLine('[load] index.html 로드 완료 tries=' + loadTries));
  loadMain();
  let shown = false;
  const showMain = () => { if (shown || mainWindow.isDestroyed()) return; shown = true; if (splashWindow) splashWindow.close(); splashWindow = null; mainWindow.show(); };
  mainWindow.once('ready-to-show', showMain);
  setTimeout(showMain, 4000);
  // 전체화면 진입/해제를 Renderer에 항상 브로드캐스트해 상태 동기화 (이슈 2)
  mainWindow.on('enter-full-screen', () => sendEvent({ type: 'fullscreen', value: true }));
  mainWindow.on('leave-full-screen', () => sendEvent({ type: 'fullscreen', value: false }));
  videoWindow = new BrowserWindow({
    parent: mainWindow, frame: false, resizable: false, movable: false, minimizable: false, maximizable: false,
    show: false, backgroundColor: '#000000', skipTaskbar: true, focusable: false,
    webPreferences: { contextIsolation: true, nodeIntegration: false }
  });
  // mpv 렌더링 창 위에서도 마우스/우클릭/더블클릭이 UI에 전달되도록 클릭 통과 처리 (이슈 2)
  videoWindow.setIgnoreMouseEvents(true);
  videoWindow.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent('<!doctype html><style>html,body{margin:0;background:#000}</style>')); // v1.9.2 about:blank 흰 창 레이어 방지
  subtitleWindow = new BrowserWindow({ parent: mainWindow, frame: false, transparent: true, resizable: false, movable: false, minimizable: false, maximizable: false, show: false, skipTaskbar: true, focusable: false, alwaysOnTop: true, hasShadow: false, webPreferences: { contextIsolation: true, nodeIntegration: false } });
  subtitleWindow.setIgnoreMouseEvents(true);
  // 자막 오버레이: 줄 위치를 setBottom(컨트롤바+12px)로 제어, 이동에 transition 적용 (이슈 4)
  subtitleWindow.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(`<!doctype html><style>html,body{margin:0;background:transparent;overflow:hidden;font-family:Segoe UI,Malgun Gothic,sans-serif}#line{position:absolute;left:4%;right:4%;bottom:12px;text-align:center;font-weight:800;line-height:1.35;font-size:34px;word-break:keep-all;white-space:pre-wrap;text-shadow:0 2px 8px #000,0 0 3px #000;transition:bottom .3s ease,padding .15s,background .15s}#line.pad{padding:2px 10px;border-radius:8px}.w{color:#fff;transition:color .12s,transform .12s;display:inline-block}.w.on{color:var(--c,#2dd4bf)}.w.pop{transform:scale(1.14)}.w.grad{color:transparent;-webkit-background-clip:text;background-clip:text;text-shadow:none;filter:drop-shadow(0 2px 3px rgba(0,0,0,.9))}</style><div id="line"></div><script>window.setBottom=(px)=>{document.getElementById('line').style.bottom=Math.max(-4,Math.round(px))+'px'};window.setKaraoke=(d)=>{const el=document.getElementById('line');el.style.fontSize=d.size+'px';el.style.setProperty('--c',d.color);el.style.color=d.textColor||'#fff';if(d.bgOpacity>0){el.classList.add('pad');el.style.background='rgba(0,0,0,'+(d.bgOpacity/100)+')'}else{el.classList.remove('pad');el.style.background='transparent'}const words=(d.text||'').split(/\\s+/).filter(Boolean);const active=Math.min(words.length,Math.ceil(words.length*d.progress));el.innerHTML=words.map((w,i)=>{if(d.effect==='gradient'){const local=Math.max(0,Math.min(1,d.progress*words.length-i));const pct=Math.round(local*100);return '<span class="w grad" style="background-image:linear-gradient(90deg,'+(d.color||'#159B06')+' 0%,#2ee66b '+Math.max(0,pct-18)+'%,#facc15 '+pct+'%,#fff '+pct+'%,#fff 100%)">'+w.replace(/[&<>]/g,'')+'</span>'}return '<span class="w'+(d.effect!=='none'&&i<active?' on':'')+(d.effect==='pop'&&i===active-1?' pop':'')+'">'+w.replace(/[&<>]/g,'')+'</span>'}).join(' ')};<\/script>`));
  subtitleWindow.webContents.on('dom-ready', () => updateSubtitleOffset());
  mainWindow.on('move', positionVideoWindow);
  mainWindow.on('resize', positionVideoWindow);
  mainWindow.on('closed', () => { stopMpv(); app.quit(); });
  try {
    tray = new Tray(nativeImage.createFromPath(assetPath('status-stopped-32.png')));
    tray.setContextMenu(Menu.buildFromTemplate([
      { label: '열기', click: () => mainWindow && mainWindow.show() },
      { label: '재생/일시정지', click: () => mpvCommand(['cycle', 'pause']) },
      { type: 'separator' }, { label: '종료', click: () => app.quit() }
    ]));
    setTray('stopped');
  } catch {}
  const argFile = process.argv.find((a) => VIDEO_EXTS.has(path.extname(a).toLowerCase()) && fs.existsSync(a));
  if (argFile) pendingFile = argFile;
}
function mainHwnd() { const buf = mainWindow.getNativeWindowHandle(); return buf.length >= 8 ? buf.readBigUInt64LE(0) : BigInt(buf.readUInt32LE(0)); }
function createNativeChild() {
  if (nativeChild || process.platform !== 'win32') return nativeChild;
  try {
    const koffi = require('koffi'); koffiLib = koffi;
    user32 = koffi.load('user32.dll');
    const CreateWindowExW = user32.func('void* __stdcall CreateWindowExW(uint32_t, const char16_t*, const char16_t*, uint32_t, int, int, int, int, void*, void*, void*, void*)');
    user32.MoveWindow = user32.func('bool __stdcall MoveWindow(void*, int, int, int, int, bool)');
    user32.ShowWindow = user32.func('bool __stdcall ShowWindow(void*, int)');
    const WS_CHILD = 0x40000000, WS_VISIBLE = 0x10000000, WS_CLIPSIBLINGS = 0x04000000;
    nativeChild = CreateWindowExW(0, 'STATIC', '', WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS, 0, 0, 640, 360, mainHwnd(), null, null, null);
    sendEvent({ type: 'log', message: 'native child hwnd=' + String(koffi.address(nativeChild)) }); todaLogLine('native child hwnd='+String(koffi.address(nativeChild)));
  } catch (e) { sendEvent({ type: 'log', message: 'native child failed ' + e.message }); nativeChild = null; }
  return nativeChild;
}
function positionVideoWindow() {
  if (!mainWindow || !videoWindow || !videoBounds) return;
  // 팝업(모달)이 열리면 네이티브 영상창이 DOM 팝업 위를 덮어 위아래가 짤려 보인다.
  // 재생은 멈추지 않고 창만 숨기고, 팝업이 닫히면 다시 보여준다.
  if (videoBounds.modalOpen) {
    // 영상창이 이미 숨은 상태(음악·유튜브)에서도 자막/네이티브 자식은 숨기므로,
    // 닫을 때 되돌릴 수 있게 진입 시점의 가시 상태를 통째로 기록한다.
    if (!videoWindow._modalState) {
      videoWindow._modalState = {
        video: videoWindow.isVisible(),
        subtitle: !!(subtitleWindow && subtitleWindow.isVisible()),
      };
    }
    if (videoWindow.isVisible()) videoWindow.hide();
    if (subtitleWindow && subtitleWindow.isVisible()) subtitleWindow.hide();
    if (nativeChild && user32) { try { user32.ShowWindow(nativeChild, 0); } catch {} }
    return;
  }
  if (videoWindow._modalState) {
    const st = videoWindow._modalState; videoWindow._modalState = null;
    if (st.video && !videoWindow.isVisible()) videoWindow.showInactive();
    if (st.subtitle && subtitleWindow && !subtitleWindow.isVisible()) subtitleWindow.showInactive();
    if (nativeChild && user32) { try { user32.ShowWindow(nativeChild, 5); } catch {} }
  }
  const content = mainWindow.getContentBounds();
  if (nativeChild && user32) {
    const { screen } = require('electron');
    const scale = screen.getDisplayMatching(content).scaleFactor || 1;
    user32.MoveWindow(nativeChild, Math.round(videoBounds.x * scale), Math.round(videoBounds.y * scale), Math.max(1, Math.round(videoBounds.width * scale)), Math.max(1, Math.round(videoBounds.height * scale)), true);
  }
  videoWindow.setBounds({
    x: Math.round(content.x + videoBounds.x), y: Math.round(content.y + videoBounds.y),
    width: Math.max(1, Math.round(videoBounds.width)), height: Math.max(1, Math.round(videoBounds.height))
  });
  // 자막 오버레이는 스테이지 하단 34% 밴드에 두고, 줄 위치는 setBottom(오프셋)으로 제어 (이슈 4)
  if (subtitleWindow) {
    const subH = Math.max(90, Math.round(videoBounds.height * 0.34));
    subtitleWindow.setBounds({
      x: Math.round(content.x + videoBounds.x), y: Math.round(content.y + videoBounds.y + videoBounds.height - subH),
      width: Math.max(1, Math.round(videoBounds.width)), height: subH
    });
  }
  updateSubtitleOffset();
  updateMpvSubPos();
}
// 컨트롤바 높이 + 12px 만큼 자막을 위로 올림 (이슈 4)
function updateSubtitleOffset() {
  if (!subtitleWindow || subtitleWindow.isDestroyed()) return;
  /* v1.8.5: 100% 초과분(최대 110%)만큼 오버레이 자막을 더 내린다.
     컨트롤이 보이면 controlsH lift가 그대로 우선해 겹치지 않고,
     사라지면 설정 위치(마이너스 여백 포함)로 복귀한다. */
  const over = Math.max(0, Math.min(110, Number(settings.subtitlePos) || 92) - 100);
  const px = Math.round(((videoBounds && videoBounds.controlsH) || 0) + 12 - over * 0.6);
  subtitleWindow.webContents.executeJavaScript(`window.setBottom&&window.setBottom(${px})`, true).catch(() => {});
}
// mpv 자체 렌더링 자막도 컨트롤바에 가려지지 않도록 sub-pos 상한 계산 (이슈 4)
function updateMpvSubPos() {
  if (!mpvReady || !videoBounds || !videoBounds.height) return;
  const safe = Math.max(10, 100 - Math.ceil((((videoBounds.controlsH || 0) + 20) / videoBounds.height) * 100));
  const pos = Math.min(settings.subtitlePos == null ? 92 : settings.subtitlePos, safe);
  mpvCommand(['set_property', 'sub-pos', pos]);
}
function hwnd() {
  videoWindow.showInactive(); positionVideoWindow();
  const buf = videoWindow.getNativeWindowHandle();
  return buf.length >= 8 ? buf.readBigUInt64LE(0).toString() : buf.readUInt32LE(0).toString();
}
function mpvArgs() {
  const args = [
    `--wid=${hwnd()}`, '--force-window=no', '--input-ipc-server=\\\\.\\pipe\\toda-player-mpv', '--idle=yes',
    '--no-osc', '--keep-open=yes', '--ytdl=yes', `--script-opts=ytdl_hook-ytdl_path=${ytDlpPath() || path.join(engineDir(), 'yt-dlp'+binExt())}`, '--ytdl-format=bestvideo[height<=2160]+bestaudio/best',
    // v1.3.3 [패치1] mpv의 ytdl_hook(yt-dlp) 요청에도 동일 UA 고정
    `--ytdl-raw-options=user-agent=${YT_USER_AGENT}`,
    '--vo=gpu', '--gpu-api=opengl', '--scale=ewa_lanczossharp', '--cscale=ewa_lanczossharp', '--demuxer-max-bytes=512MiB', '--demuxer-max-back-bytes=128MiB', '--cache=yes', '--msg-level=all=v', `--hwdec=${settings.hwdec === 'software' ? 'no' : settings.hwdec === 'hardware' ? 'yes' : 'auto-safe'}`,   /* v1.4.7 [섹션2] auto(폴백 허용)/hw(강제)/sw(강제) 3단 모드 */
    '--ao=wasapi', `--audio-exclusive=${settings.audioMode === 'exclusive' ? 'yes' : 'no'}`,
    `--volume=${Math.round(Math.pow(Math.max(0,Math.min(150,Number(settings.volume)||0))/100,1.6)*1000)/10}`, `--speed=${settings.speed}`
  ];
  if (!settings.hdrOn || settings.hdrMode === 'off') args.push('--target-colorspace-hint=no');   // v1.6.4 HDR 끄기(기본)
  else if (settings.hdrMode === 'passthrough') args.push('--target-colorspace-hint=yes');
  else if (settings.hdrMode === 'tonemap') args.push('--target-colorspace-hint=no', '--tone-mapping=auto');
  else args.push('--target-colorspace-hint=no', '--tone-mapping=auto');   // v1.9.6 자동: SDR 무보정, HDR만 톤매핑 (힌트 전환이 SDR 화질을 떨어뜨림)
  if (settings.audioMode === 'passthrough') args.push('--audio-exclusive=yes', '--audio-spdif=ac3,eac3,dts,dts-hd,truehd');
  return args;
}
function startMpv() {
  if (mpvProcess) return true;
  const exe = enginePath();
  if (!exe) { sendEvent({ type: 'engine-missing' }); return false; }
  positionVideoWindow();
  mpvProcess = spawn(exe, mpvArgs(), { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
  mpvProcess.on('error', (err) => { todaLogLine('[mpv] spawn error ' + (err && err.message || err)); mpvProcess = null; mpvReady = false; if (pendingFile) { const f = pendingFile; pendingFile = null; sendEvent({ type: 'fallback-play', file: f }); } });
  mpvProcess.stderr.on('data', (d) => { sendEvent({ type: 'log', message: String(d).slice(0, 500) }); try{fs.appendFileSync(logFilePath(), String(d));}catch{} });
  mpvProcess.on('exit', (code) => { const wasReady = mpvReady; mpvProcess = null; mpvReady = false; setTray('stopped'); sendEvent({ type: 'engine-exit', code }); if (!wasReady && pendingFile) { const f = pendingFile; pendingFile = null; todaLogLine('[mpv] ready 전 종료 code=' + code + ' HTML5 폴백'); sendEvent({ type: 'fallback-play', file: f }); } });
  connectMpv(0);
  return true;
}
function connectMpv(attempt) {
  if (attempt > 40 || !mpvProcess) return;
  mpvSocket = net.createConnection('\\\\.\\pipe\\toda-player-mpv');
  mpvSocket.on('connect', () => {
    mpvReady = true; sendEvent({ type: 'engine-ready' });
    ['time-pos','duration','pause','volume','speed','media-title','track-list','video-params','audio-params','sub-text','sub-start','sub-end'].forEach((p, i) => mpvRaw({ command: ['observe_property', i + 1, p] }));
    applySettingsToMpv();
    if (pendingFile) { const f = pendingFile; pendingFile = null; playFile(f); }
  });
  mpvSocket.on('data', (chunk) => {
    mpvBuffer += chunk.toString('utf8');
    let idx;
    while ((idx = mpvBuffer.indexOf('\n')) >= 0) {
      const line = mpvBuffer.slice(0, idx); mpvBuffer = mpvBuffer.slice(idx + 1);
      if (!line.trim()) continue;
      try {
        const msg = JSON.parse(line);
        if (msg.event === 'property-change') {
          sendEvent({ type: 'property', name: msg.name, value: msg.data });
          if (msg.name === 'pause') setTray(msg.data ? 'paused' : 'playing');
        } else if (msg.event) sendEvent({ type: 'mpv-event', event: msg.event, reason: msg.reason || null });   // v1.4.7 [패치 4-4] end-file reason(eof/stop/redirect) 전달 — 자연 종료만 반복·진행 적용
      } catch {}
    }
  });
  mpvSocket.on('error', () => { mpvReady = false; setTimeout(() => connectMpv(attempt + 1), 150); });
}
function mpvRaw(obj) { if (mpvSocket && mpvReady) mpvSocket.write(JSON.stringify(obj) + '\n'); }
function mpvCommand(command) { mpvRaw({ command }); }
function stopMpv() { try { mpvCommand(['quit']); } catch {} try { if (mpvProcess) mpvProcess.kill(); } catch {} }
function addRecent(file) {
  recent = [file, ...recent.filter((f) => f !== file)].slice(0, 50); saveState();
}
function playFile(file) {
  addRecent(file);
  if (!startMpv()) { sendEvent({ type: 'fallback-play', file }); return { ok: false, fallback: true, file }; }
  if (!mpvReady) { pendingFile = file; return { ok: true, pending: true }; }
  if (videoWindow) videoWindow.showInactive(); // 설정 서랍에서 숨겼던 네이티브 창 복원
  positionVideoWindow();
  mpvCommand(['loadfile', file, 'replace']);
  // Same-name sidecar subtitle has priority: movie.mkv -> movie.smi/.srt/.ass/.ssa/.vtt
  try {
    const dir = path.dirname(file); const base = path.basename(file, path.extname(file));
    const lrc = path.join(dir, base + '.lrc');
    if (fs.existsSync(lrc)) { const _t = fs.readFileSync(lrc, 'utf8'); const _off = (_t.match(/\[offset:\s*([+-]?\d+)\]/i) || [])[1]; const offSec = _off ? Number(_off) / 1000 : 0; const cues = _t.split(/\r?\n/).flatMap((l) => { const stamps = [...l.matchAll(/\[(\d+):(\d+(?:\.\d+)?)\]/g)]; const txt = stripLyricsPrefix(l.replace(/\[[^\]]*\]/g, '').replace(/<\d+:\d+(?:\.\d+)?>/g, '')); return stamps.length && txt ? stamps.map((m) => ({ start: Math.max(0, Number(m[1]) * 60 + Number(m[2]) + offSec), text: txt })) : []; }).sort((a, b) => a.start - b.start); cues.forEach((c, i) => { c.end = cues[i + 1] ? cues[i + 1].start : c.start + 5; }); sendEvent({ type: 'lyrics', cues }); }
    const exts = ['.smi', '.srt', '.ass', '.ssa', '.vtt'];
    const sidecar = exts.map((e) => path.join(dir, base + e)).find((f) => fs.existsSync(f));
    if (sidecar && settings.subtitleMode !== 'off') setTimeout(() => mpvCommand(['sub-add', sidecar, 'select']), 600);
    else if (settings.subtitleMode && settings.subtitleMode !== 'existing' && settings.subtitleMode !== 'off') sendEvent({ type: 'subtitle-missing', mode: settings.subtitleMode, file });
  } catch {}
  setTray('playing');
  return { ok: true };
}
function applySettingsToMpv() {
  if (!mpvReady) return;
  mpvCommand(['set_property', 'volume', settings.volume]);
  mpvCommand(['set_property', 'speed', settings.speed]);
  mpvCommand(['set_property', 'sub-delay', settings.subtitleDelay]);
  mpvCommand(['set_property', 'sub-scale', (settings.subSize || 34) / 34]);
  mpvCommand(['set_property', 'sub-pos', Math.min(100, settings.subtitlePos || 92)]);
  mpvCommand(['set_property', 'sub-color', settings.subtitleTextColor || '#ffffff']);
  const bg = Math.round((settings.subtitleBgOpacity || 0) / 100 * 255).toString(16).padStart(2, '0');
  mpvCommand(['set_property', 'sub-back-color', '#000000' + bg]);
  mpvCommand(['set_property', 'sub-visibility', settings.subtitleMode !== 'off' && settings.subtitleEffect === 'none']);
  const aspects = { original: '-1', '16:9': '16:9', '4:3': '4:3', '21:9': '21:9', '2.35:1': '2.35', '2.39:1': '2.39', '1.85:1': '1.85', '1:1': '1', '9:16': '9:16' };
  if (settings.aspect === 'fill') { mpvCommand(['set_property', 'video-aspect-override', '-1']); mpvCommand(['set_property', 'panscan', 1]); }
  else if (settings.aspect === 'stretch') { mpvCommand(['set_property', 'video-aspect-override', 'no']); mpvCommand(['set_property', 'panscan', 0]); }
  else { mpvCommand(['set_property', 'panscan', 0]); mpvCommand(['set_property', 'video-aspect-override', aspects[settings.aspect] || '-1']); }
  updateMpvSubPos();
}
const nameCmpKo = (a, b) => String(a).localeCompare(String(b), 'ko', { numeric: true, sensitivity: 'base' });
const sortPathsByName = (arr) => arr.sort((a, b) => nameCmpKo(path.basename(a), path.basename(b)) || nameCmpKo(a, b));
function scanFolder(dir, depth = 0, out = []) {
  if (depth > 2 || out.length >= 500) return out;
  let entries = [];
  try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return out; }
  entries.sort((a, b) => nameCmpKo(a.name, b.name));   // v1.7.1 이름순 기본
  for (const e of entries) {
    const full = path.join(dir, e.name);
    if (e.isDirectory()) scanFolder(full, depth + 1, out);
    else if (VIDEO_EXTS.has(path.extname(e.name).toLowerCase()) || BOOK_EXTS.has(path.extname(e.name).toLowerCase())) out.push(full);
    if (out.length >= 500) break;
  }
  if (depth === 0) sortPathsByName(out);
  return out;
}

/* ============ v1.4.8지푸 [수정5] NVENC 가용성 1회 판정 캐시 ============
   auto 모드에서 파일마다 h264_nvenc 스폰이 실패하는 것을 없앤다. 첫 스트림 요청 때
   1회(0.1초 nullsrc 테스트 인코딩)만 판정하고 30분간 캐시한다. NVENC이 없는
   AMD·인텔·가상 환경에서는 처음부터 SW 인코딩으로 시작해 첫 프레임까지의 끊김이 없다. */
let nvencCache = null;
function nvencAvailable(ff, cb) {
  if (nvencCache && Date.now() - nvencCache.ts < 30 * 60 * 1000) return cb(nvencCache.ok);
  const p = spawn(ff, ['-hide_banner', '-loglevel', 'error', '-f', 'lavfi', '-i', 'nullsrc=s=320x240:d=0.1', '-frames:v', '1', '-c:v', 'h264_nvenc', '-f', 'null', '-'], { windowsHide: true });
  let err = '';
  const killer = setTimeout(() => { try { p.kill('SIGKILL'); } catch {} }, 5000);
  p.stderr.on('data', (d) => err += d);
  const note = (ok) => { todaLogLine('[hwdec] NVENC 판정: ' + (ok ? '사용 가능' : '사용 불가 → auto 모드 SW 인코딩' + (err.trim() ? ' (' + err.trim().split('\n').pop().slice(0, 140) + ')' : ''))); };
  p.on('error', () => { clearTimeout(killer); nvencCache = { ok: false, ts: Date.now() }; note(false); cb(false); });
  p.on('close', (code) => { clearTimeout(killer); nvencCache = { ok: code === 0, ts: Date.now() }; note(nvencCache.ok); cb(nvencCache.ok); });
}

/* v1.4.8지푸 [수정4] MKV 등 일부 컨테이너는 스트림 bit_rate이 없다. 앞 3000개 패킷 표본으로
   영상·오디오 바이트 비율을 계산해 총합 비트레이트를 분할한다(8초 상한, 실패 시 무시). */
function sampleBitrateShare(ffp, file, vIdx, aIdx, cb) {
  let done = false;
  const fail = () => { if (done) return; done = true; clearTimeout(killer); try { proc && proc.kill('SIGKILL'); } catch {} cb(null); };
  let proc = null;
  const killer = setTimeout(fail, 8000);
  try {
    proc = spawn(ffp, ['-v', 'error', '-print_format', 'json', '-show_entries', 'packet=size,stream_index', '-read_intervals', '%+#3000', file], { windowsHide: true });
    let out = '';
    proc.stdout.on('data', (d) => out += d);
    proc.on('error', fail);
    proc.on('close', () => {
      if (done) return; done = true; clearTimeout(killer);
      try {
        const j = JSON.parse(out);
        const sums = {};
        (j.packets || []).forEach((pk) => { const si = Number(pk.stream_index); sums[si] = (sums[si] || 0) + (Number(pk.size) || 0); });
        const denom = (vIdx != null ? sums[vIdx] || 0 : 0) + (aIdx != null ? sums[aIdx] || 0 : 0);
        if (denom <= 0) return cb(null);
        cb({ v: vIdx != null ? (sums[vIdx] || 0) / denom : null, a: aIdx != null ? (sums[aIdx] || 0) / denom : null });
      } catch { cb(null); }
    });
  } catch { fail(); }
}

if (!app.requestSingleInstanceLock()) { todaLogLine('[start] 이미 실행 중인 인스턴스가 있어 종료'); app.quit(); }
app.on('second-instance', () => {
  todaLogLine('[start] second-instance: 기존 창 표시');
  if (mainWindow && !mainWindow.isDestroyed()) {
    if (mainWindow.isMinimized()) mainWindow.restore();
    if (!mainWindow.isVisible()) mainWindow.show();
    mainWindow.focus();
  }
});
/* v1.7.1 윈도우 최적화: 백그라운드/최소화 상태에서도 재생·자막 타이머가
   스로틀되지 않게 하고 GPU 래스터화를 켠다. */
try {
  app.commandLine.appendSwitch('disable-background-timer-throttling');
  app.commandLine.appendSwitch('disable-renderer-backgrounding');
  app.commandLine.appendSwitch('enable-gpu-rasterization');
} catch {}
app.whenReady().then(() => {
  const http = require('http');
  const mime = { '.html':'text/html', '.css':'text/css', '.js':'text/javascript', '.png':'image/png', '.svg':'image/svg+xml' };
  const localServer = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://127.0.0.1');
    if (url.pathname === '/localfile') {
      const file = url.searchParams.get('file') || '';
      const ext = path.extname(file).toLowerCase();
      if (!BOOK_EXTS.has(ext) || !fs.existsSync(file)) { res.writeHead(404); res.end(); return; }
      const mimeMap = { '.pdf':'application/pdf','.jpg':'image/jpeg','.jpeg':'image/jpeg','.png':'image/png','.gif':'image/gif','.webp':'image/webp','.bmp':'image/bmp','.avif':'image/avif','.svg':'image/svg+xml','.txt':'text/plain; charset=utf-8','.md':'text/plain; charset=utf-8','.html':'text/html; charset=utf-8','.htm':'text/html; charset=utf-8' };
      try {
        const st = fs.statSync(file);
        res.writeHead(200, { 'Content-Type': mimeMap[ext] || 'application/octet-stream', 'Content-Length': st.size });
        fs.createReadStream(file).pipe(res);
      } catch { res.writeHead(500); res.end(); }
      return;
    }
    if (url.pathname === '/tracks') {
      const file = url.searchParams.get('file') || '';
      let replied = false;
      const reply = (obj) => { if (replied) return; replied = true; try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); } catch {} };
      res.on('close', () => { replied = true; });
      probeStreams(file, (streams) => {
        const info = trackInfo(streams || []);
        todaLogLine('[tracks] audio=' + info.audio.length + ' subtitle=' + info.subtitle.length + ' ' + file);
        reply(info);
      });
      return;
    }
    if (url.pathname === '/duration') {
      const file = url.searchParams.get('file') || '';
      const ff = ffmpegPath();
      const proc = spawn(ff, ['-hide_banner','-i',file], { windowsHide: true });
      let out = '';
      /* v1.4.7 [패치 1-2] 프로브 타임아웃(6초) + 요청 중단 시 즉시 종료 — 손상·원격 파일로
         무한 대기하지 않는다(섹션1 '타임아웃·무한 대기 금지' 규칙, 대용량·원격 고려 6초). */
      let done = false;
      const finish = (dur) => { if (done) return; done = true; clearTimeout(killer); try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ duration: dur || 0 })); } catch {} };
      const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish(0); }, 6000);
      res.on('close', () => { clearTimeout(killer); try { proc.kill('SIGKILL'); } catch {} });
      proc.stderr.on('data', (d) => out += d);
      proc.on('close', () => { const m = out.match(/Duration: (\d+):(\d+):(\d+\.\d+)/); finish(m ? +m[1]*3600 + +m[2]*60 + +m[3] : 0); });
      proc.on('error', () => finish(0));
      return;
    }
    if (url.pathname === '/chapters') {
      const file = url.searchParams.get('file') || '';
      const proc = spawn(resolveBinaryPath('ffprobe'), ['-v', 'error', '-print_format', 'json', '-show_chapters', file], { windowsHide: true });
      let out = ''; let done = false;
      const finish = (chapters) => { if (done) return; done = true; clearTimeout(killer); try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ chapters })); } catch {} };
      const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish([]); }, 3500);
      res.on('close', () => { done = true; clearTimeout(killer); try { proc.kill('SIGKILL'); } catch {} });
      proc.stdout.on('data', (d) => out += d);
      proc.on('error', () => finish([]));
      proc.on('close', () => {
        try {
          const j = JSON.parse(out);
          finish((j.chapters || []).map((c, i) => ({ start: Number(c.start_time) || 0, title: (c.tags && c.tags.title) || ('챕터 ' + (i + 1)) })));
        } catch { finish([]); }
      });
      return;
    }
    if (url.pathname === '/probe') {
      /* ============ v1.4.8지푸 [수정4] ffprobe JSON 진단 우선 + 안전 폴백 ============
         ① ffprobe -print_format json -show_format -show_streams (타임아웃 10초)
         ② 실패·타임아웃·파손 JSON이면 기존 ffmpeg -i 파싍으로 무중단 전환(무한 대기 금지).
         비트레이트는 비디오/오디오/총합 모두 값이 비면 (총합−반대값)·(크기×8÷길이)로
         보충해 infoBox에 빈칸이 남지 않게 한다. */
      const file = url.searchParams.get('file') || '';
      const reply = (obj) => { try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); } catch {} };
      const todaLog = (m) => { todaLogLine(m); };
      let size = null;
      try { const st = fs.statSync(file); if (st.isFile()) size = st.size; } catch {}
      const fallbackParse = () => {   // 기존 v1.4.7 파서(ffmpeg -i 텍스트) — 2차 방어선
        const proc = spawn(ffmpegPath(), ['-hide_banner', '-i', file], { windowsHide: true });
        let out = '';
        const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} }, 2500);
        res.on('close', () => { clearTimeout(killer); try { proc.kill('SIGKILL'); } catch {} });
        proc.stderr.on('data', (d) => out += d);
        proc.on('error', () => { clearTimeout(killer); reply({ size }); });
        proc.on('close', () => {
          clearTimeout(killer);
          const dm = out.match(/Duration: (\d+):(\d+):(\d+\.\d+)/);
          const dur = dm ? (+dm[1]) * 3600 + (+dm[2]) * 60 + (+dm[3]) : 0;
          const vLine = out.split(/\r?\n/).find((l) => /Stream .*Video:/.test(l) && !/attached pic/.test(l)) || '';
          const aLine = out.split(/\r?\n/).find((l) => /Stream .*Audio:/.test(l)) || '';
          const vr = vLine.match(/(\d{2,5})x(\d{2,5})/);
          let vbr = (vLine.match(/(\d+) kb\/s/) || [])[1] || null;
          let abr = (aLine.match(/(\d+) kb\/s/) || [])[1] || null;
          let total = vbr && abr ? String(Number(vbr) + Number(abr)) : null;
          if (!total && size && dur) total = String(Math.round(size * 8 / dur / 1000));
          if (!vbr && total && abr) vbr = String(Math.max(1, Number(total) - Number(abr)));
          if (!abr && total && vbr) abr = String(Math.max(1, Number(total) - Number(vbr)));
          if (!vbr && !abr && total && !/Audio:/.test(aLine)) vbr = total;
          reply({
            duration: dur,
            video: /Video:/.test(vLine) ? { codec: (vLine.match(/Video: ([\w-]+)/) || [])[1] || null, w: vr ? +vr[1] : null, h: vr ? +vr[2] : null, fps: (vLine.match(/([\d.]+) fps/) || [])[1] || null, bitrate: vbr } : null,
            audio: /Audio:/.test(aLine) ? { codec: (aLine.match(/Audio: ([\w-]+)/) || [])[1] || null, sampleRate: (aLine.match(/(\d+) Hz/) || [])[1] || null, channels: (aLine.match(/Hz, ([^,]+)/) || [])[1] || null, bitrate: abr } : null,
            size, totalBitrate: total, source: 'ffmpeg-parse'
          });
        });
      };
      const ffp = resolveBinaryPath('ffprobe');
      const proc = spawn(ffp, ['-v', 'error', '-print_format', 'json', '-show_format', '-show_streams', file], { windowsHide: true });
      let out = '';
      let done = false;
      const finishWithFfprobe = (payload) => reply({ ...payload, source: 'ffprobe-json' });
      const goFallback = (why) => { todaLog('[probe] ffprobe ' + why + ' → ffmpeg -i 폴백 전환: ' + file); fallbackParse(); };
      const killer = setTimeout(() => { if (done) return; done = true; try { proc.kill('SIGKILL'); } catch {} goFallback('타임아웃(3.5초)'); }, 3500);
      res.on('close', () => { done = true; clearTimeout(killer); try { proc.kill('SIGKILL'); } catch {} });   // 요청 중단 시 좀비 방지
      proc.stdout.on('data', (d) => out += d);
      proc.on('error', () => { if (done) return; done = true; clearTimeout(killer); goFallback('실행 실패(' + ffp + ')'); });
      proc.on('close', (code) => {
        if (done) return; done = true; clearTimeout(killer);
        let j = null;
        try { j = JSON.parse(out); } catch {}
        if (code !== 0 || !j || !Array.isArray(j.streams) || !j.streams.length) { goFallback('오류 종료(코드 ' + code + ')'); return; }
        const fmt = j.format || {};
        const streams = j.streams || [];
        const vs = streams.find((s) => s.codec_type === 'video' && !(s.disposition && s.disposition.attached_pic)) || streams.find((s) => s.codec_type === 'video') || null;
        const as = streams.find((s) => s.codec_type === 'audio') || null;
        const dur = Number(fmt.duration) || Number(vs && vs.duration) || Number(as && as.duration) || 0;
        const kbr = (v) => { const n = Math.round(Number(v) / 1000); return isFinite(n) && n > 0 ? String(n) : null; };
        let total = kbr(fmt.bit_rate);
        let vbr = vs ? kbr(vs.bit_rate || (vs.tags && (vs.tags.BPS || vs.tags['BPS-eng']))) : null;
        let abr = as ? kbr(as.bit_rate) : null;
        if (!total && size && dur) total = String(Math.round(size * 8 / dur / 1000));
        if (!vbr && total && abr) vbr = String(Math.max(1, Number(total) - Number(abr)));
        if (!abr && total && vbr) abr = String(Math.max(1, Number(total) - Number(vbr)));
        if (!vbr && !as && total) vbr = total;
        if (!abr && !vs && as && total) abr = total;   // 오디오 단독 파일도 총합으로 채운다
        const fpsOf = (s) => { if (!s) return null; const r = s.avg_frame_rate || s.r_frame_rate; if (!r || r === '0/0') return null; const p = String(r).split('/'); const n = Number(p[0]) / Number(p[1] || 1); return isFinite(n) && n > 0 ? String(Math.round(n * 100) / 100) : null; };
        const build = () => finishWithFfprobe({
          duration: dur,
          video: vs ? { codec: vs.codec_name || null, w: vs.width || null, h: vs.height || null, fps: fpsOf(vs), bitrate: vbr } : null,
          audio: as ? { codec: as.codec_name || null, sampleRate: as.sample_rate ? String(as.sample_rate) : null, channels: as.channel_layout || (as.channels ? as.channels + 'ch' : null), bitrate: abr } : null,
          size, totalBitrate: total
        });
        /* v1.4.8지푸 [수정4] 영상·오디오 둘 다 있는데 한쪽이라도 비면 — 패킷 표본으로 총합을 분할해 빈칸을 없앤다 */
        if (vs && as && (!vbr || !abr) && total) {
          sampleBitrateShare(ffp, file, vs.index, as.index, (share) => {
            if (share) {
              if (!vbr && share.v != null) vbr = String(Math.max(1, Math.round(Number(total) * share.v)));
              if (!abr && share.a != null) abr = String(Math.max(1, Math.round(Number(total) * share.a)));
            }
            build();
          });
        } else build();
      });
      return;
    }
    /* ============ v1.4.8지푸 [수정2] /nasfile — NAS 원격 파일 릴레이(영상·음원 공용) ============
       WebDAV/FTP/FTPS/QuickConnect 원격 파일을 인증·Range와 함께 로컬 http로 내려준다.
       <video>·mpv·ffmpeg 모두 이 URL 하나로 원격 파일을 로컬처럼 재생한다(SMB는 UNC 직접 재생). */
    if (url.pathname.startsWith('/nasfile/')) {
      const rest = url.pathname.slice('/nasfile/'.length);
      const slash = rest.indexOf('/');
      const h = slash > 0 ? rest.slice(0, slash) : '';
      let name = slash > 0 ? decodeURIComponent(rest.slice(slash + 1)) : '';
      const sess = h && nasSessionTouch(h);
      if (!sess) { res.writeHead(410, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'SESSION_EXPIRED', message: 'NAS 세션이 만료됐어요. 왼쪽 NAS에서 다시 연결해 주세요.' })); return; }
      const info = sess.files && sess.files.get(name);
      if (!info) { res.writeHead(404, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'NOT_LISTED', message: '이 세션에 없는 파일이에요. 다시 연결해 주세요.' })); return; }
      const range = req.headers.range || '';
      const relEnd = () => { try { res.end(); } catch {} };
      let myUpstream = null;   // v1.5.1 요청별 업스트림만 정리(공유 _active가 다른 요청 스트림을 죽이던 결함 제거)
      res.on('close', () => { if (myUpstream) { try { myUpstream.destroy(); } catch {} myUpstream = null; } });
      const nasLog = (m) => { todaLogLine('[nasfile] ' + m); };
      /* v1.5.2 NAS 버퍼링 완화: 작은 청크를 256KB로 병합해 쓰고,
         res.write가 막히면 업스트림을 pause하는 실제 백프레셔를 건다.
         (기존 FTP 경로는 backpressure를 무시하고 write만 반복했다.) */
      const pipeNas = (upStream, onDone) => {
        let buf = []; let bufLen = 0; let ended = false;
        const flush = () => {
          if (!bufLen) return true;
          const chunk = buf.length === 1 ? buf[0] : Buffer.concat(buf, bufLen);
          buf = []; bufLen = 0;
          let ok = true;
          try { ok = res.write(chunk); } catch { ok = false; }
          if (!ok) { try { upStream.pause(); } catch {} res.once('drain', () => { try { upStream.resume(); } catch {} }); }
          return ok;
        };
        upStream.on('data', (d) => { buf.push(d); bufLen += d.length; if (bufLen >= 256 * 1024) flush(); });
        upStream.on('end', () => { if (ended) return; ended = true; flush(); if (onDone) onDone(); relEnd(); });
        upStream.on('error', () => { if (onDone) onDone(); relEnd(); });
        upStream.on('close', () => { if (!ended) { flush(); } });
      };
      if (sess.kind === 'webdav') {
        const { httpRequestStream } = require('./nas');
        httpRequestStream(info.url, { headers: { ...(sess.headers || {}), ...(range ? { Range: range } : {}) }, timeoutMs: 60000, insecure: sess.insecure === true }).then((up) => {
          if (up.status === 401 || up.status === 403) { res.writeHead(502, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'AUTH_FAILED' })); return; }
          const head = { 'Content-Type': up.headers['content-type'] || 'application/octet-stream', 'Accept-Ranges': up.headers['accept-ranges'] || 'bytes' };
          if (up.headers['content-length']) head['Content-Length'] = up.headers['content-length'];
          if (up.headers['content-range']) head['Content-Range'] = up.headers['content-range'];
          res.writeHead(up.status, head);
          myUpstream = up.stream; nasLog(sess.kind + ' ' + up.status + ' range=' + (range || '-') + ' ' + name);
          pipeNas(up.stream);
        }).catch(() => { try { if (!res.headersSent) { res.writeHead(502); } relEnd(); } catch {} });
        return;
      }
      if (sess.kind === 'quickconnect') {
        const { httpRequestStream } = require('./nas');
        /* v1.8.2 DSM 로그인 세션(dsmSid)은 FileStation.Download, 공유 링크 세션은 기존 FolderSharing.Download */
        const q = sess.dsmSid
          ? new URLSearchParams({ api: 'SYNO.FileStation.Download', version: '2', method: 'download', path: JSON.stringify([info.path]), mode: 'download', _sid: sess.dsmSid })
          : new URLSearchParams({ api: 'SYNO.FolderSharing.Download', version: '2', method: 'download', mode: '"download"', _sharing_id: JSON.stringify(sess.linkId), path: JSON.stringify([info.path]) });
        httpRequestStream(sess.entryUrl + '?' + q.toString(), { headers: { ...(sess.headers || {}), ...(range ? { Range: range } : {}) }, timeoutMs: 60000, insecure: sess.insecure === true }).then((up) => {
          const ctype = String(up.headers['content-type'] || '');
          if (String(up.status) === '416') { res.writeHead(416); relEnd(); return; }
          if (ctype.includes('application/json')) { let b=''; up.stream.on('data',(d)=>{ if(b.length<400) b+=d; }); up.stream.on('end',()=>{ nasLog('quickconnect 거부 status=' + up.status + ' body=' + b.slice(0,300)); try{ res.writeHead(502, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'SHARE_REFUSED', message: b.slice(0,200) })); }catch{} }); return; }
          const head = { 'Content-Type': ctype || 'application/octet-stream', 'Accept-Ranges': up.headers['accept-ranges'] || 'bytes' };
          if (up.headers['content-length']) head['Content-Length'] = up.headers['content-length'];
          if (up.headers['content-range']) head['Content-Range'] = up.headers['content-range'];
          res.writeHead(up.status, head);
          myUpstream = up.stream; nasLog('quickconnect ' + up.status + ' range=' + (range || '-') + ' ctype=' + ctype + ' ' + name);
          pipeNas(up.stream);
        }).catch(() => { try { if (!res.headersSent) res.writeHead(502); relEnd(); } catch {} });
        return;
      }
      if (sess.kind === 'ftp' || sess.kind === 'ftps') {
        const { FtpClient } = require('./nas');
        let start = 0;
        const rm = /^bytes=(\d+)-(\d*)/.exec(range);
        if (rm) start = Number(rm[1]);
        const c = new FtpClient();
        c.connect(sess.cfg.host, sess.cfg.port, sess.cfg.user, sess.cfg.pass, sess.cfg.secureMode, 12000).then(async () => {
          if (sess.cfg.secureMode === 'explicit') await c.secure();
          await c.login(sess.cfg.user, sess.cfg.pass);
          const stream = await c.retrStream(info.path, start);
          myUpstream = stream; nasLog(sess.kind + ' range=' + (range || '-') + ' ' + name);
          const size = info.size || null;
          if (start > 0 && size != null) {
            res.writeHead(206, { 'Content-Type': 'application/octet-stream', 'Accept-Ranges': 'bytes', 'Content-Range': `bytes ${start}-${size - 1}/${size}`, 'Content-Length': String(size - start) });
          } else if (size != null && start === 0) {
            res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Accept-Ranges': 'bytes', 'Content-Length': String(size) });
          } else {
            res.writeHead(200, { 'Content-Type': 'application/octet-stream' });
          }
          pipeNas(stream, () => { try { c.quit(); } catch {} });
        }).catch((e) => { c.quit(); try { if (!res.headersSent) { res.writeHead(502, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'FTP_RELAY_FAILED', message: String(e && e.message || e).slice(0, 160) })); } else relEnd(); } catch {} });
        return;
      }

      if (sess.kind === 'sftp') {
        const { sftpOpenStream } = require('./nas');
        let start = 0, end = null;
        const rm = /^bytes=(\d+)-(\d*)/.exec(range);
        if (rm) { start = Number(rm[1]); if (rm[2]) end = Number(rm[2]); }
        sftpOpenStream(sess.cfg, info.path, start, end).then((stream) => {
          myUpstream = stream; nasLog('sftp range=' + (range || '-') + ' ' + name);
          const size = info.size || null;
          const last = end != null ? end : (size != null ? size - 1 : null);
          if (start > 0 && size != null) {
            res.writeHead(206, { 'Content-Type': 'application/octet-stream', 'Accept-Ranges': 'bytes', 'Content-Range': `bytes ${start}-${last}/${size}`, 'Content-Length': String(last - start + 1) });
          } else if (size != null) {
            res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Accept-Ranges': 'bytes', 'Content-Length': String(size) });
          } else res.writeHead(200, { 'Content-Type': 'application/octet-stream' });
          pipeNas(stream);
        }).catch((e) => { try { if (!res.headersSent) { res.writeHead(502, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: 'SFTP_RELAY_FAILED', message: String(e && e.message || e).slice(0, 160) })); } else relEnd(); } catch {} });
        return;
      }
      res.writeHead(500); res.end();
      return;
    }
    if (url.pathname === '/subtitle') {
      const file = url.searchParams.get('file') || '';
      const strackParam = url.searchParams.get('strack');
      const assStrip = url.searchParams.get('assStrip') !== '0';
      /* v1.7.1 NAS 재생 자막: 같은 이름 자막 릴레이 URL이면 받아서 파싱하고,
         미디어 릴레이 URL이면 내장 자막 트랙을 ffmpeg로 추출한다.
         (기존에는 NAS URL을 로컬 경로로 봐서 자막이 전혀 안 나왔다) */
      if (/^http:\/\/127\.0\.0\.1:47821\/nasfile\//.test(file) && strackParam == null) {
        let replied = false;
        const replyJson = (obj) => { if (replied) return; replied = true; try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); } catch {} };
        res.on('close', () => { replied = true; });
        const nasName = decodeURIComponent(file.split('/').pop() || '');
        if (/\.(smi|srt|ass|ssa|vtt|lrc)$/i.test(nasName)) {
          fetchLoopbackBuffer(file, 8 * 1024 * 1024, (buf) => {
            const cues = buf ? parseSubtitleBuffer(buf, nasName, assStrip) : [];
            todaLogLine('[subtitle] NAS 같은 이름 자막 ' + nasName + ' cues=' + cues.length);
            replyJson({ side: nasName, cues, nasSidecar: true });
          });
          return;
        }
        probeStreams(file, (streams) => {
          const subs = trackInfo(streams || []).subtitle.filter((t) => !t.bitmap);
          if (!subs.length) { replyJson({ side: null, cues: [] }); return; }
          const all = trackInfo(streams || []).subtitle;
          const want = String(url.searchParams.get('slang') || '').toLowerCase();
          let useIdx = want ? all.findIndex((t) => !t.bitmap && trackLangMatches(t, want)) : -1;
          if (useIdx < 0) useIdx = all.findIndex((t) => t.default && !t.bitmap);
          if (useIdx < 0) useIdx = all.findIndex((t) => !t.bitmap);
          if (useIdx < 0) { replyJson({ side: null, cues: [] }); return; }
          extractEmbeddedSubtitle(file, useIdx, (cues) => {
            todaLogLine('[subtitle] NAS 내장 자막 추출 strack=' + useIdx + ' cues=' + cues.length + ' ' + nasName);
            replyJson({ side: null, cues, embedded: cues.length > 0, embeddedTrack: cues.length ? useIdx : undefined });
          }, { strip: assStrip, codec: (all[useIdx] && all[useIdx].codec) || '' });
        });
        return;
      }
      if (strackParam != null && strackParam !== '') {
        const relIdx = Math.max(0, Number(strackParam) || 0);
        let replied = false;
        res.on('close', () => { replied = true; });
        extractEmbeddedSubtitle(file, relIdx, (cues) => {
          if (replied) return; replied = true;
          try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ side: null, cues, embedded: cues.length > 0, embeddedTrack: relIdx })); } catch {}
        }, { strip: assStrip, codec: url.searchParams.get('scodec') || '' });
        return;
      }
      const base = file.replace(/\.[^.]+$/, '');
      const side = ['.smi','.srt','.ass','.ssa','.vtt','.lrc'].map((e) => base + e).find((x) => fs.existsSync(x)) || (fs.existsSync(file) && /\.(smi|srt|ass|ssa|vtt|lrc)$/i.test(file) ? file : null);
      let cues = [];
      if (side) {
        let text = fs.readFileSync(side);
        try { text = new TextDecoder('utf-8', { fatal: true }).decode(text); } catch { text = new TextDecoder('euc-kr').decode(text); }
        if (/\.lrc$/i.test(side)) {
          const _off = (text.match(/\[offset:\s*([+-]?\d+)\]/i) || [])[1];
          const offSec = _off ? Number(_off) / 1000 : 0;   // 가사 싱크 오프셋 보정
          text.split(/\r?\n/).forEach((l) => { const m = l.match(/\[(\d+):(\d+(?:\.\d+)?)\](.*)/); const txt = m ? m[3].replace(/<\d+:\d+(?:\.\d+)?>/g, '').replace(/\[\d+:\d+(?:\.\d+)?\]/g, '').replace(/^\s*v\d+\s*:\s*/i, '').trim() : '';
            const words = [];
            if (m) { const wre = /<(\d+):(\d+(?:\.\d+)?)>([^<]*)/g; let wm; while ((wm = wre.exec(m[3]))) { const wt = wm[3].replace(/^\s*v\d+\s*:\s*/i, ''); if (wt.trim()) words.push({ t: Math.max(0, Number(wm[1]) * 60 + Number(wm[2]) + offSec), text: wt }); } }
            if (m && txt) { let pos = 0; words.forEach((w) => { const core = w.text.trim(); const idx = txt.indexOf(core, pos); if (idx >= 0) { const sp = /^[ \t]+/.exec(txt.slice(idx + core.length)); w.text = core + (sp ? sp[0] : ''); pos = idx + core.length; } }); cues.push({ start: Math.max(0, Number(m[1]) * 60 + Number(m[2]) + offSec), end: 0, text: txt, words: words.length ? words : undefined }); } });
          cues.sort((a, b) => a.start - b.start);
          cues.forEach((c, i) => { c.end = cues[i + 1] ? cues[i + 1].start : c.start + 5; });
        } else if (/\.(ass|ssa)$/i.test(side)) {
          cues = parseAssText(text, assStrip);
        } else if (/\.smi$/i.test(side)) {
          const re = /<SYNC Start=(\d+)[^>]*>([\s\S]*?)(?=<SYNC|$)/gi; let m;
          while ((m = re.exec(text))) { const t = m[2].replace(/<[^>]+>/g, ' ').replace(/\b\d{1,2}:\d{2}(:\d{2})?\b/g, ' ').replace(/&nbsp;/g, ' ').trim(); if (t) cues.push({ start: Number(m[1]) / 1000, end: Number(m[1]) / 1000 + 4, text: t }); }
        } else {
          const re = /(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)[^\n]*\n([\s\S]*?)(?=\n\n|$)/g; let m;
          while ((m = re.exec(text))) cues.push({ start: +m[1]*3600 + +m[2]*60 + +m[3] + +m[4]/1000, end: +m[5]*3600 + +m[6]*60 + +m[7] + +m[8]/1000, text: m[9].replace(/<[^>]+>/g, '').replace(/^\d+:\d+:\d+.*$/gm, '').trim() });
        }
      }
      if (cues.length || !fs.existsSync(file)) {
        res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ side: side || null, cues })); return;
      }
      /* v1.6.4 같은 이름 자막이 없으면 내장 자막 트랙(기본/첫 텍스트 트랙)을
         추출해 연결한다. 기존에는 가사 태그만 봐서 MKV 내장 자막이 안 떴다. */
      if (!/\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(file)) {
        let replied = false;
        res.on('close', () => { replied = true; });
        const replyJson = (obj) => { if (replied) return; replied = true; try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(obj)); } catch {} };
        probeStreams(file, (streams) => {
          const subs = trackInfo(streams || []).subtitle;
          const wantLang = String(url.searchParams.get('slang') || '').toLowerCase();
          const byLang = wantLang ? subs.findIndex((t) => !t.bitmap && trackLangMatches(t, wantLang)) : -1;
          const relIdx = subs.findIndex((t) => t.default && !t.bitmap);
          const useIdx = byLang >= 0 ? byLang : (relIdx >= 0 ? relIdx : subs.findIndex((t) => !t.bitmap));
          if (useIdx < 0) { replyJson({ side: null, cues: [] }); return; }
          extractEmbeddedSubtitle(file, useIdx, (embeddedCues) => {
            replyJson({ side: null, cues: embeddedCues, embedded: embeddedCues.length > 0, embeddedTrack: embeddedCues.length ? useIdx : undefined });
          }, { strip: assStrip, codec: (subs[useIdx] && subs[useIdx].codec) || '' });
        });
        return;
      }
      /* v1.5.4 내장 가사: 같은 이름 파일이 없으면 ffprobe 메타데이터에서
         FLAC Vorbis comment LYRICS/UNSYNCEDLYRICS/SYNCEDLYRICS 등을 읽는다.
         동기화(LRC 타임스탬프)면 타이밍대로, 비동기면 곡 길이에 고르게 펼친다. */
      const proc = spawn(resolveBinaryPath('ffprobe'), ['-v', 'error', '-print_format', 'json', '-show_format', '-show_streams', file], { windowsHide: true });
      let out = ''; let done = false;
      const finish = (embedded) => { if (done) return; done = true; try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ side: side || null, cues: embedded || [], embedded: !!(embedded && embedded.length) })); } catch {} };
      const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish([]); }, 3500);
      res.on('close', () => { done = true; clearTimeout(killer); try { proc.kill('SIGKILL'); } catch {} });
      proc.stdout.on('data', (d) => out += d);
      proc.on('error', () => { clearTimeout(killer); finish([]); });
      proc.on('close', () => {
        clearTimeout(killer);
        try {
          const j = JSON.parse(out);
          const tagSets = [(j.format && j.format.tags) || {}, ...((j.streams || []).map((s) => s.tags || {}))];
          let raw = '';
          for (const tags of tagSets) {
            for (const k of Object.keys(tags)) {
              if (/^(syncedlyrics|lyrics|unsyncedlyrics|lyric|uslt|sylt)$/i.test(k) && String(tags[k] || '').trim()) { raw = String(tags[k]); break; }
            }
            if (raw) break;
          }
          if (!raw.trim()) return finish([]);
          const dur = Number(j.format && j.format.duration) || 0;
          const timed = [];
          raw.split(/\r?\n/).forEach((l) => {
            const stamps = [...l.matchAll(/\[(\d+):(\d+(?:\.\d+)?)\]/g)];
            const txt = stripLyricsPrefix(l.replace(/\[\d+:\d+(?:\.\d+)?\]/g, '').replace(/<\d+:\d+(?:\.\d+)?>/g, ''));
            if (stamps.length && txt) stamps.forEach((m) => timed.push({ start: Number(m[1]) * 60 + Number(m[2]), end: 0, text: txt }));
          });
          if (timed.length) {
            timed.sort((a, b) => a.start - b.start);
            timed.forEach((c, i) => { c.end = timed[i + 1] ? timed[i + 1].start : (dur > c.start ? Math.min(dur, c.start + 5) : c.start + 5); });   // v1.5.6 마지막 줄은 곡 끝을 넘기지 않게
            return finish(timed);
          }
          const lines = raw.split(/\r?\n/).map((l) => stripLyricsPrefix(l)).filter(Boolean);
          if (!lines.length) return finish([]);
          const span = dur > 0 ? dur / lines.length : 4;
          finish(lines.map((text, i) => ({ start: i * span, end: (i + 1) * span, text })));
        } catch { finish([]); }
      });
      return;
    }
    if (url.pathname === '/cover') {
      const file = url.searchParams.get('file') || '';
      const dir = path.dirname(file);
      const side = ['cover.jpg','cover.png','folder.jpg','folder.png','album.jpg','album.png']
        .map((n) => path.join(dir, n)).find((x) => fs.existsSync(x));
      if (side) { res.writeHead(200, { 'Content-Type': side.endsWith('.png') ? 'image/png' : 'image/jpeg' }); fs.createReadStream(side).pipe(res); return; }
      const ff = ffmpegPath();
      const proc = spawn(ff, ['-hide_banner','-loglevel','error','-i',file,'-an','-map','0:v:0','-vframes','1','-f','mjpeg','pipe:1'], { windowsHide: true });
      let got = false;
      res.on('close', () => { try { proc.kill('SIGKILL'); } catch {} });   // v1.4.7 [패치 1-2] 요청 중단 시 좀비 프로세스 방지
      proc.stdout.on('data', (d) => { if (!got) { got = true; res.writeHead(200, { 'Content-Type': 'image/jpeg' }); } res.write(d); });
      proc.on('close', () => { if (!got) res.writeHead(404); res.end(); });
      proc.on('error', () => { try { res.writeHead(404); res.end(); } catch {} });
      return;
    }
    if (url.pathname === '/stream') {
      const file = url.searchParams.get('file') || '';
      const ff = ffmpegPath();
      const ss = Number(url.searchParams.get('ss') || 0);
      const adelay = Math.max(-2, Math.min(2, Number(url.searchParams.get('adelay') || 0) || 0));   // v1.5.2 오디오 싱크(초, +늦게/-빠르게)
      const atrackReq = Math.max(0, Number(url.searchParams.get('atrack') || 0) || 0);   // v1.6.4 오디오 트랙 전환(상대 인덱스)
      /* v1.4.7 [패치 1-2] 스트림 프로브 타임아웃(6초) — 손상·미지원 파일에 무한 대기하지 않고
         즉시 503+원인 코드로 응답해 렌더러가 안내 토스트를 띄우게 한다(섹션1 방어 규칙).
         클라이언트 중단(시크·전환) 시에도 프로브/스트림 자식 프로세스를 즉시 정리한다. */
      let probeKilled = false;
      let probeReplied = false;
      const replyErr = (code, msg) => { if (probeReplied) return; probeReplied = true; try { res.writeHead(503, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ error: code, message: msg })); } catch {} };
      const runProbeFlow = (probe, fromCache) => { let pout = '';
      const probeKiller = setTimeout(() => { probeKilled = true; try { probe.kill('SIGKILL'); } catch {} replyErr('PROBE_TIMEOUT', '파일 진단이 6초 안에 끝나지 않아요. 네트워크 드라이브·파일 상태를 확인해 주세요.'); }, 6000);
      const abortProbe = () => { clearTimeout(probeKiller); try { probe.kill('SIGKILL'); } catch {} };
      res.on('close', () => { probeKilled = true; abortProbe(); });   // 탐색 중 클라이언트 이탈 시 프로브 종료 + 이후 스트림 spawn 차단
      probe.stderr.on('data', (d) => pout += d);
      probe.on('error', () => { clearTimeout(probeKiller); replyErr('PROBE_SPAWN_FAILED', 'ffmpeg 엔진을 실행하지 못했어요. (경로: ' + ff + ')'); return; });
      probe.on('close', () => {
        clearTimeout(probeKiller);
        if (probeKilled || probeReplied) return;
        if (!fromCache && pout) { streamProbeCache.set(probeKey, { pout, ts: Date.now() }); if (streamProbeCache.size > 64) streamProbeCache.delete(streamProbeCache.keys().next().value); }
        const vLine = pout.split(/\r?\n/).find((l) => /Stream .*Video:/.test(l) && !/attached pic/.test(l));
        const hasVideo = Boolean(vLine);
        // v1.4.7 [패치 1-2] 미지원·손상 파일 방어: 비디오·오디오 스트림이 하나도 없으면
        // 200+빈 본문(렌더러 무한 스피너)로 시작하지 않고 즉시 원인 코드로 응답한다.
        if (!hasVideo && !/Stream .*Audio:/.test(pout)) {
          todaLogLine('stream rejected, no decodable streams: ' + file);
          replyErr('UNSUPPORTED_OR_CORRUPT', '재생 가능한 스트림이 없어요. 파일이 손상됐거나 지원하지 않는 형식이에요.');
          return;
        }
        const vIdx = vLine ? (vLine.match(/Stream #0:(\d+)/) || [])[1] : null;
        const isH264 = vLine ? /Video: h264/.test(vLine) : false;
        /* v1.5.5 4K·AV1 최적화: 코덱·해상도를 프로브에서 읽어 경로를 정한다.
           하드웨어 가속 최우선(hwaccel auto + NVENC), 실패 시 소프트웨어 폴백.
           AV1 2160p는 GTX 1050급에서 HW 디코딩이 없어 SW 디코딩이 병목이라
           libdav1d(가장 빠른 SW AV1 디코더)+1920 다운스케일로 끊김을 줄인다.
           로컬 실측(VM 1.5CPU): AV1 2160p 10초 변환 12.3초 → 1080p 다운스케일 7.7초.
           H.264/HEVC 2160p는 HW 경로로 확인됐으므로 다운스케일하지 않는다. */
        const vCodec = vLine ? ((vLine.match(/Video: ([a-z0-9_]+)/i) || [])[1] || '').toLowerCase() : '';
        const vDim = vLine ? vLine.match(/(\d{3,5})x(\d{3,5})/) : null;
        const vW = vDim ? Number(vDim[1]) : 0; const vH = vDim ? Number(vDim[2]) : 0;
        const isAv1 = vCodec === 'av1';
        const bigAv1 = isAv1 && vW > 1920;
        const routeLog = (m) => { todaLogLine('[stream-route] ' + m); };
        /* v1.4.8지푸 [수정5] 오디오 코덱 판별은 '첫 오디오 트랙(a:0)' 기준으로 한다.
           멀티트랙(AC3+AAC 등)에서 2번째 트랙의 aac 때문에 1번째 AC3을 aac로 오판해
           fMP4 copy 먹깅스로 "Cannot write moov atom before AC3 packets" 즉시 종료되던 결함 수정. */
        const aLines = pout.split(/\r?\n/).filter((l) => /Stream .*Audio:/.test(l));
        const atrack = Math.min(atrackReq, Math.max(0, aLines.length - 1));
        const aLine0 = aLines[atrack];
        const isAac = aLine0 ? /Audio: aac/.test(aLine0) : false;
        const aCodec = aLine0 ? ((aLine0.match(/Audio: ([a-z0-9_]+)/i) || [])[1] || '').toLowerCase() : '';
        /* v1.6.0 HDR 판정: 프로브 비디오 줄의 색공간 표기(bt2020/smpte2084/HLG/10bit) */
        const isHdr = !!(vLine && /(smpte2084|arib-std-b67)/.test(vLine));   // v1.9.6 10bit·bt2020만으로는 SDR일 수 있어 오판 시 재인코딩으로 느려짐
        const hdrMode = settings.hdrOn ? (settings.hdrMode || 'auto') : 'off';   // v1.6.4 끄기(기본)면 필터·메타데이터 없음
        const audioMode = settings.audioMode || 'shared';
        // v1.5.2 TS 멈춤 수정: TS의 AAC는 ADTS라 MP4로 copy하면
        // "Malformed AAC bitstream"으로 muxing이 죽어 0.4초쯤에서 멈춘다.
        // AAC copy + 영상(MP4 출력)일 때만 aac_adtstoasc 필터를 붙인다.
        // (MP4/MKV의 AAC에는 무해한 no-op, AC3 등 비AAC에는 붙이면 안 됨 — 로컬 실측)
        /* v1.6.0 오디오 출력 모드 실제 분기 (기존엔 mpv 부재로 이름만 있었다):
           - shared: AAC copy 또는 192k 재인코딩 (기존)
           - exclusive(WASAPI 독점): Electron/Chromium은 장치 독점 점유를 제공하지 않아
             진짜 WASAPI exclusive는 불가. 대신 재압축 손실을 줄인 AAC 320k 다이렉트
             경로로 실제로 갈리게 하고, 한계는 보고서/토스트에 솔직히 남긴다.
           - passthrough: 원본 코덱(AC3/EAC3/DTS 등) copy 그대로. fMP4에 AC3를 넣으려면
             delay_moov가 필요함을 로컬 실측으로 확인해 outArgs에 반영한다.
             브라우저가 해당 코덱을 못 풀면 무음이 될 수 있어 사용자가 고른 경우에만. */
        /* v1.6.1 패스스루 무음 수정: Chromium(<video>)이 직접 풀 수 있는 코덱
           (aac/mp3/opus/vorbis/flac)만 원본 copy. AC3/EAC3/DTS/TrueHD 등은 copy하면
           무음이므로 채널 수를 유지한 AAC 320k로 변환해 소리가 나게 한다.
           진짜 비트스트림 패스스루는 mpv 엔진 경로(--audio-spdif)에서만 가능하다. */
        const BROWSER_AUDIO = new Set(['aac', 'mp3', 'opus', 'vorbis', 'flac']);
        const passDecodable = BROWSER_AUDIO.has(aCodec);
        const chMatch = aLine0 ? aLine0.match(/(\d+)\.1|stereo|mono/) : null;
        const passChannels = chMatch && chMatch[1] ? Math.min(6, Number(chMatch[1]) + 1) : 0;
        let aenc = isAac ? (hasVideo ? ['-c:a','copy','-bsf:a','aac_adtstoasc'] : ['-c:a','copy']) : ['-c:a','aac','-b:a','192k'];
        if (audioMode === 'passthrough' && aLine0 && passDecodable) aenc = isAac && hasVideo ? ['-c:a','copy','-bsf:a','aac_adtstoasc'] : ['-c:a','copy'];
        else if (audioMode === 'passthrough' && aLine0) aenc = ['-c:a','aac','-b:a','320k', ...(passChannels > 2 ? ['-ac', String(passChannels)] : [])];
        else if (audioMode === 'exclusive' && aLine0) aenc = ['-c:a','aac','-b:a','320k'];
        if (adelay) {
          // 오디오 싱크: copy로는 못 밀므로 AAC 재인코딩 + adelay(+)/atrim(-)
          const af = adelay > 0 ? 'adelay=' + Math.round(adelay * 1000) + ':all=1' : 'atrim=start=' + (-adelay) + ',asetpts=PTS-STARTPTS';
          aenc = ['-c:a','aac','-b:a', audioMode === 'exclusive' ? '320k' : '192k','-af',af];
        }
        const venc = !hasVideo ? ['-vn'] : isH264 ? ['-c:v','copy'] : (settings.hwdec === 'software' ? ['-c:v','libx264','-preset','ultrafast','-tune','zerolatency','-crf','23','-pix_fmt','yuv420p','-g','48'] : ['-c:v','h264_nvenc','-preset','p1','-cq','23','-pix_fmt','yuv420p','-g','48']);
        res.writeHead(200, { 'Content-Type': hasVideo ? 'video/mp4' : 'audio/aac', 'Cache-Control': 'no-store' });
        /* v1.6.0 1초 단위 fMP4 프래그먼트: 키프레임(최대 10초)까지 기다리지 않고
           브라우저가 바로 재생을 시작하게 한다(copy 경로도 로컬 실측 무해). */
        const passCopy = audioMode === 'passthrough' && aLine0 && !isAac && !adelay && BROWSER_AUDIO.has(aCodec);
        const outArgs = hasVideo ? ['-avoid_negative_ts','make_zero','-movflags','frag_keyframe+empty_moov+default_base_moof' + (passCopy ? '+delay_moov' : ''),'-frag_duration','1000000','-f','mp4','pipe:1'] : ['-f','adts','pipe:1'];
        let current = null;
        let clientGone = false;   // v1.4.7 [패치 1-2] 시크·전환 경합 방어: 클라이언트가 이미 떠났으면
                                   // 폴백으로 새로 spawn되는 SW 프로세스도 즉시 정리한다(좀비 누수 차단).
        const SW_V = ['-c:v', 'libx264', '-preset', 'ultrafast', '-tune', 'zerolatency', '-crf', '23', '-pix_fmt', 'yuv420p', '-g', '48'];
        /* v1.6.0 AV1 검정화면→시간바 끝 재수정. 기존 구조의 구멍:
           ① NVENC 판정 테스트가 64x64(최소 해상도 미달)라 항상 SW 인코딩 판정 →
              allowFallback=!swEncode 라 게이트가 안 열려도 재시도가 없었다.
           ② hwdec=hardware면 폴백에서도 libdav1d를 안 써 네이티브 av1(HW 전용)이
              또 죽었다. ③ 게이트 256KB를 못 채우면 워치독(25초)이 죽이고
              부분 본문을 흘려 ended(시간바 끝)가 됐다.
           이제 시도 단계를 둔다: 0=설정 경로, 1=SW 강제(AV1은 libdav1d+1080p+x264),
           2=AV1 720p+x264. 게이트는 64KB 또는 데이터 수신 2.5초면 열고,
           무데이터 워치독은 12초(AV1 15초)로 줄여 다음 시도로 빨리 넘어간다. */
        /* v1.6.0 HDR·업스케일·디코딩이 실제로 갈리게:
           - 필터가 필요하거나(HDR 톤매핑/업스케일) 디코딩을 강제(hardware/software)하면
             H.264도 copy를 버리고 재인코딩한다. auto+필터없음만 기존 copy 고속 경로.
           - HDR auto: HDR 소스만 zscale+tonemap(hable), SDR은 무보정.
             tonemap: HDR은 mobius+eq, SDR도 eq 강보정이라 눈으로 갈린다.
             passthrough: 필터 없음 + HDR 색 메타데이터 유지(재인코딩 시).
           - 업스케일: unsharp(+strong은 cas) 양을 모델·강도로 계산. */
        const upscaleOn = !!settings.upscaleOn && settings.upscaleModel !== 'off';
        const upStrength = Math.max(0, Math.min(100, Number(settings.upscaleStrength ?? 35))) / 100;
        const upBase = { natural: 0.7, sharp: 1.5, strong: 2.6 }[settings.upscaleModel || 'sharp'] || 1.5;
        const hdrVf = !hasVideo ? [] :
          (hdrMode === 'tonemap' && isHdr) ? ['zscale=t=linear:npl=100', 'format=gbrpf32le', 'zscale=p=bt709', 'tonemap=tonemap=mobius:desat=0', 'zscale=t=bt709:m=bt709:r=tv', 'format=yuv420p', 'eq=contrast=1.18:saturation=1.30:brightness=0.03'] :
          (hdrMode === 'auto' && isHdr) ? ['zscale=t=linear:npl=100', 'format=gbrpf32le', 'zscale=p=bt709', 'tonemap=tonemap=hable:desat=0', 'zscale=t=bt709:m=bt709:r=tv', 'format=yuv420p', 'eq=contrast=1.07:saturation=1.12'] :
          (hdrMode === 'tonemap' && !isHdr) ? ['eq=contrast=1.32:saturation=1.48:brightness=0.03'] : [];
        const upVf = (hasVideo && upscaleOn && upStrength > 0)
          ? ['unsharp=5:5:' + Math.min(4.5, upBase * upStrength * 2.4).toFixed(2) + ':5:5:0', ...(settings.upscaleModel !== 'natural' ? ['cas=' + Math.min(1, upStrength * (settings.upscaleModel === 'strong' ? 1.8 : 1.1)).toFixed(2)] : []), ...(settings.upscaleModel === 'strong' ? ['eq=contrast=1.08:saturation=1.12'] : [])] : [];
        const needReencode = hasVideo && (hdrVf.length > 0 || upVf.length > 0 || settings.hwdec === 'hardware' || settings.hwdec === 'software');
        const copyPath = isH264 && !needReencode;
        const maxAttempt = (hasVideo && !copyPath) ? (isAv1 ? 2 : 1) : 0;
        const runStream = (attempt, nvencOk) => {
          const forceSw = attempt >= 1;
          const swEncode = forceSw || settings.hwdec === 'software' || nvencOk === false;
          const v = !hasVideo ? ['-vn'] : copyPath ? ['-c:v', 'copy'] : (swEncode ? SW_V : venc);
          const av1Sw = isAv1 && (forceSw || settings.hwdec !== 'hardware');
          const inArgs = av1Sw ? ['-threads', '0', '-c:v', 'libdav1d', '-filmgrain', '0']
            : (copyPath || !hasVideo ? [] : (forceSw || settings.hwdec === 'software' ? ['-threads', '0'] : ['-hwaccel', 'auto']));
          const scaleW = attempt >= 2 ? 1280 : 1920;
          const vfParts = [...((bigAv1 && (forceSw || settings.hwdec !== 'hardware')) ? ['scale=' + scaleW + ':-2:flags=bilinear'] : []), ...hdrVf, ...upVf];
          const scaleArgs = vfParts.length ? ['-vf', vfParts.join(',')] : [];
          const colorArgs = (hasVideo && !copyPath && hdrMode === 'passthrough' && isHdr)
            ? ['-color_primaries', 'bt2020', '-color_trc', 'smpte2084', '-colorspace', 'bt2020nc'] : [];
          const args = ['-hide_banner', '-loglevel', 'error', ...(ss > 0 ? ['-ss', String(ss)] : []), ...inArgs, '-i', file, ...(hasVideo ? ['-map', '0:' + vIdx, '-map', '0:a:' + atrack + '?'] : ['-map', '0:a:' + atrack]), ...scaleArgs, ...v, ...colorArgs, ...(hasVideo ? aenc : ['-c:a', 'aac', '-b:a', audioMode === 'exclusive' ? '320k' : '192k']), ...outArgs];
          routeLog((vCodec || '?') + ' ' + vW + 'x' + vH + ' hwdec=' + settings.hwdec + ' hdrMode=' + hdrMode + ' isHdr=' + isHdr + ' audioMode=' + audioMode + (audioMode === 'passthrough' && aLine0 && !BROWSER_AUDIO.has(aCodec) ? '(fallback-aac320)' : '') + ' aCodec=' + (aCodec || '?') + ' atrack=' + atrack + '/' + aLines.length + ' upscale=' + (upscaleOn ? (settings.upscaleModel || 'sharp') + '/' + Math.round(upStrength * 100) : 'off') + ' attempt=' + attempt + ' path=' + (!hasVideo ? 'audio' : copyPath ? 'copy' : av1Sw ? 'libdav1d' + (vfParts.length ? '+vf[' + vfParts.join(',') + ']' : '') + '+' + (swEncode ? 'x264' : 'NVENC') : swEncode ? 'SW x264' : 'HW hwaccel+NVENC') + ' args=' + args.join(' '));
          const proc = spawn(ff, args, { windowsHide: true });
          if (clientGone) { try { proc.kill('SIGKILL'); } catch {} return; }
          current = proc;
          let received = 0; let gateOpen = copyPath || !hasVideo;
          const gateBuf = []; let gateBytes = 0; let gateTimer = null;
          const openGate = () => { if (gateOpen) return; gateOpen = true; if (gateTimer) clearTimeout(gateTimer); for (const b of gateBuf) { try { res.write(b); } catch {} } gateBuf.length = 0; };
          const watchdog = gateOpen ? null : setTimeout(() => {
            if (received > 0) { openGate(); return; }
            routeLog('무데이터 워치독 attempt=' + attempt + ' → ' + (attempt < maxAttempt ? '다음 시도' : '종료') + ' ' + file);
            try { proc.kill('SIGKILL'); } catch {}
          }, isAv1 ? 15000 : 12000);
          proc.stdout.on('data', (d) => {
            received += d.length;
            if (gateOpen) { try { res.write(d); } catch {} return; }
            if (!gateTimer) gateTimer = setTimeout(openGate, 2500);   // 데이터가 흐르면 64KB 전에도 연다
            gateBuf.push(d); gateBytes += d.length;
            if (gateBytes >= 65536) { if (watchdog) clearTimeout(watchdog); openGate(); }
          });
          let errTail = '';
          proc.stderr.on('data', (d) => { errTail = (errTail + String(d)).slice(-600); try { fs.appendFileSync(logFilePath(), String(d)); } catch {} });
          const streamT0 = Date.now();
          let settled = false;
          const finish = (code, signal) => {
            if (settled) return; settled = true;
            if (watchdog) clearTimeout(watchdog); if (gateTimer) clearTimeout(gateTimer);
            routeLog('스트림 종료 code=' + code + ' signal=' + signal + ' received=' + received + ' elapsed=' + Math.round((Date.now() - streamT0) / 1000) + 's gateOpen=' + gateOpen + ' attempt=' + attempt + ' codec=' + vCodec + (errTail.trim() ? ' err=' + errTail.trim().split(/\r?\n/).pop().slice(0, 200) : '') + ' file=' + file);
            if (!gateOpen && attempt < maxAttempt && !clientGone) { routeLog('게이트 미개방 → attempt ' + (attempt + 1) + ' 재시도 ' + file); runStream(attempt + 1, false); return; }
            if (!gateOpen) openGate();
            try { res.end(); } catch {}
          };
          proc.on('error', (e) => { errTail += String(e && e.message || e); finish(-1, null); });
          proc.on('close', finish);
        };
        if (settings.hwdec !== 'software' && hasVideo && !copyPath) nvencAvailable(ff, (ok) => runStream(0, ok));
        else runStream(0, null);
        res.on('close', () => { clientGone = true; abortProbe(); try{current && current.kill('SIGKILL');}catch{} });   // v1.4.7 [패치 1-2] 시크·전환 시 이전 프로세스 즉시 정리
      });
      };
/* v1.7.1 최적화: 같은 파일 시크·재시작마다 ffmpeg -i 진단을 반복하지 않는다.
         파일 경로+크기+수정시각 기준 10분 캐시. */
      let probeKey = '';
      try { const st = fs.statSync(file); probeKey = file + '|' + st.size + '|' + st.mtimeMs; } catch { probeKey = file; }
      const cachedProbe = streamProbeCache.get(probeKey);
      if (cachedProbe && Date.now() - cachedProbe.ts < 10 * 60 * 1000) {
        const fake = { stderr: { on: (ev, cb) => { if (ev === 'data') cb(cachedProbe.pout); } }, on: (ev, cb) => { if (ev === 'close') setImmediate(cb); }, kill: () => {} };
        runProbeFlow(fake, true);
      } else {
        runProbeFlow(spawn(ff, ['-hide_banner','-i',file], { windowsHide: true }), false);
      }
      return;

    }
    let file;
    if (url.pathname.startsWith('/assets/')) file = path.join(__dirname, '..', url.pathname);
    else file = path.join(__dirname, 'renderer', url.pathname === '/' ? 'index.html' : url.pathname);
    fs.readFile(file, (err, data) => {
      if (err) { res.writeHead(404); res.end(); return; }
      res.writeHead(200, { 'Content-Type': mime[path.extname(file)] || 'application/octet-stream' });
      res.end(data);
    });
  });
  /* v1.6.2: 서버가 실제로 listen된 뒤에 창을 만든다. 포트 경합(이전 인스턴스
     종료 직후 등)이면 잠시 기다려 재시도하고, 끝내 실패해도 창은 띄워
     did-fail-load 재시도가 이어받게 한다. */
  let listenTries = 0;
  let windowsStarted = false;
  const startWindowsOnce = (why) => {
    if (windowsStarted) return; windowsStarted = true;
    todaLogLine('[start] 창 생성 (' + why + ', listenTries=' + listenTries + ')');
    try { createWindows(); } catch (e) {
      todaLogLine('[start] createWindows 실패: ' + (e && e.stack || e));
      try { if (mainWindow && !mainWindow.isDestroyed()) mainWindow.show(); } catch {}
    }
  };
  const tryListen = () => {
    listenTries += 1;
    localServer.once('error', (err) => {
      todaLogLine('local server error: ' + err.message + ' (시도 ' + listenTries + ')');
      if (listenTries < 10) setTimeout(tryListen, 700);
      else startWindowsOnce('listen 실패 후 폴백');
    });
    localServer.listen(47821, '127.0.0.1', () => startWindowsOnce('listen 완료'));
  };
  tryListen();
  setTimeout(() => startWindowsOnce('listen 대기 타임아웃 폴백'), 6000);
  // v1.3.3 [패치1] 세션 UA 통일 — 임베디드 유튜브(iframe)까지 실제 데스크톱 Chrome 규격으로 고정
  try { session.defaultSession.setUserAgent(YT_USER_AGENT); } catch {}
  try {
    // v1.3.3 [패치1] 임베드 요청 헤더에도 UA/Accept-Language 명시 고정(세션 UA 이중 보강)
    session.defaultSession.webRequest.onBeforeSendHeaders({ urls: ['*://www.youtube.com/embed/*', '*://www.youtube-nocookie.com/embed/*'] }, (details, cb) => {
      const h = Object.assign({}, details.requestHeaders);
      h['Referer'] = 'https://appassets.androidplatform.net/';
      h['User-Agent'] = YT_USER_AGENT;
      h['Accept-Language'] = YT_ACCEPT_LANGUAGE;
      cb({ requestHeaders: h });
    });
  } catch {}
  Menu.setApplicationMenu(null);
  try { migratePortableData(); } catch (e) { todaLogLine('[start] migrate 실패: ' + (e && e.message || e)); }
  try { loadState(); } catch (e) { todaLogLine('[start] loadState 실패: ' + (e && e.message || e)); }
  todaLogLine('[start] ToDa Player v'+app.getVersion()+' userData=' + app.getPath('userData') + ' portableDir=' + (portableDir || '(없음)') + ' hwdec=' + settings.hwdec + ' ffmpeg=' + ffmpegPath());
});
app.on('window-all-closed', () => app.quit());
app.on('before-quit', stopMpv);

/* v1.6.4 스크린샷 즉시 저장: 렌더러 PNG 바이트를 다운로드/ToDaPlayer에 바로 쓴다.
   브라우저 다운로드 매니저를 거치지 않아 2~3초 지연이 사라진다. */
/* DLNA 네트워크 전송: 탐색·전송·제어는 메인 프로세스 cast.js가 맡는다.
   자격증명은 NAS 릴레이 세션 안에만 있고 TV에는 토큰 주소만 보인다. */
ipcMain.handle('cast:discover', async () => {
  try { return { ok: true, devices: await dlnaCast.discover(3500) }; }
  catch (e) { return { ok: false, error: String(e && e.message || e), devices: [] }; }
});
let castFirewallTried = false;
function ensureCastFirewall() {
  // TV가 PC의 미디어 서버로 들어오는 인바운드가 방화벽에 막히면 연결만 되고
  // 재생이 안 된다. 개인 네트워크 프로필로 현재 실행 파일 허용 규칙을 시도한다
  // (관리자 권한이 없으면 실패하고, 그때는 오류 안내로 수동 허용을 안내한다).
  if (castFirewallTried || process.platform !== 'win32') return;
  castFirewallTried = true;
  try {
    const { execFile } = require('child_process');
    execFile('netsh', ['advfirewall', 'firewall', 'add', 'rule',
      'name=ToDa Player Cast', 'dir=in', 'action=allow', 'protocol=TCP',
      'localport=' + (dlnaCast.CAST_PORT || 47822),
      'enable=yes', 'profile=private,public'],
    { windowsHide: true, timeout: 8000 }, (err, stdout) => {
      todaLogLine('[cast] firewall rule ' + (err
        ? 'fail(관리자 권한 필요할 수 있음) ' + String(stdout || err.message).trim().slice(0, 160)
        : 'ok'));
    });
  } catch (e) { todaLogLine('[cast] firewall rule exception ' + e.message); }
}
if (dlnaCast.setLogger) dlnaCast.setLogger((m) => todaLogLine(m));
ipcMain.handle('cast:start', async (_e, device, payload) => {
  ensureCastFirewall();
  try { return await dlnaCast.startCast(device, Object.assign({}, payload || {},
    { ffmpeg: ffmpegPath(), ffprobe: resolveBinaryPath('ffprobe'),
      tempDir: app.getPath('temp') })); }
  catch (e) { const msg = String(e && e.message || e);
    todaLogLine('[cast] start fail ' + msg);
    return { ok: false, error: msg,
      firewall: /방화벽|접속하지 못/.test(msg) }; }
});
/* 포터블/미등록 환경: 사용자가 눌러 UAC 승인으로 방화벽 규칙을 등록한다. */
ipcMain.handle('cast:firewallAllow', async () => {
  if (process.platform !== 'win32') return { ok: false, error: '윈도우 전용이에요.' };
  const port = dlnaCast.CAST_PORT || 47822;
  const ps = "Start-Process netsh -Verb RunAs -Wait -WindowStyle Hidden "
    + "-ArgumentList 'advfirewall','firewall','add','rule',"
    + "'name=ToDa Player Cast','dir=in','action=allow','protocol=TCP',"
    + "'localport=" + port + "','enable=yes','profile=private,public'";
  return new Promise((resolve) => {
    const { execFile } = require('child_process');
    execFile('powershell.exe', ['-NoProfile', '-Command', ps],
      { windowsHide: true, timeout: 120000 }, (err) => {
        todaLogLine('[cast] firewall allow (elevated) ' + (err ? 'fail ' + err.message : 'ok'));
        castFirewallTried = false;
        resolve(err ? { ok: false, error: '허용이 취소됐거나 실패했어요.' }
          : { ok: true });
      });
  });
});
ipcMain.handle('cast:openFirewallSettings', async () => {
  try {
    const { execFile } = require('child_process');
    execFile('rundll32.exe', ['shell32.dll,Control_RunDLL', 'firewall.cpl'],
      { windowsHide: true }, () => {});
    return { ok: true };
  } catch (e) { return { ok: false, error: e.message }; }
});
ipcMain.handle('cast:control', async (_e, action, value) => {
  try { return await dlnaCast.control(action, value); }
  catch (e) { return { ok: false, error: String(e && e.message || e) }; }
});
ipcMain.handle('cast:status', async () => {
  try { return await dlnaCast.status(); } catch { return { active: false }; }
});
ipcMain.handle('screenshot:save', (_e, name, bytes) => {
  try {
    const safe = String(name || 'toda-shot.png').replace(/[^\w.-]/g, '_');
    const dir = path.join(app.getPath('downloads'), 'ToDaPlayer');
    fs.mkdirSync(dir, { recursive: true });
    const file = path.join(dir, safe.endsWith('.png') ? safe : safe + '.png');
    fs.writeFileSync(file, Buffer.from(bytes));
    todaLogLine('[screenshot] 저장 ' + file);
    return { ok: true, file };
  } catch (e) {
    todaLogLine('[screenshot] 저장 실패 ' + (e && e.message || e));
    return { ok: false, error: String(e && e.message || e) };
  }
});
ipcMain.handle('gif:capture', async (_e, file, pos) => {
  try {
    /* v1.9.4 NAS 릴레이(http://127.0.0.1:47821/nasfile/…)·직접 http 주소도
       ffmpeg 입력으로 받는다. 기존에는 로컬 파일만 통과해 NAS 재생에서
       캡처 GIF가 반응 없는 것처럼 보였다. 실패 사유도 그대로 돌려준다. */
    const src = String(file || '');
    if (!src || (!/^https?:\/\//i.test(src) && !fs.existsSync(src))) return { ok: false, error: 'GIF 캡처할 영상을 찾지 못했어요.' };
    const dir = path.join(app.getPath('downloads'), 'ToDaPlayer'); fs.mkdirSync(dir, { recursive: true });
    const out = path.join(dir, 'toda-gif-' + new Date().toISOString().replace(/[:.]/g, '-') + '.gif');
    const ff = ffmpegPath();
    const r = await new Promise((res) => {
      let err = '';
      const pr = spawn(ff, ['-hide_banner','-loglevel','error','-y','-ss',String(Math.max(0,Number(pos)||0)),'-t','3','-i',src,'-an','-vf','fps=10,scale=480:-1:flags=lanczos,split[s0][s1];[s0]palettegen[p];[s1][p]paletteuse','-loop','0',out], { windowsHide: true });
      const timer = setTimeout(() => { try { pr.kill(); } catch {} }, 90000);
      if (pr.stderr) pr.stderr.on('data', (d) => { err += d; if (err.length > 4000) err = err.slice(-4000); });
      pr.on('close', (code) => { clearTimeout(timer); res({ code, err }); });
      pr.on('error', (e) => { clearTimeout(timer); res({ code: -1, err: String(e && e.message || e) }); });
    });
    const size = fs.existsSync(out) ? fs.statSync(out).size : 0;
    if (size > 0) { todaLogLine('[gif] 저장 ' + out + ' (' + size + 'B)'); return { ok: true, file: out }; }
    const why = String(r.err || '').trim().split(/\r?\n/).filter(Boolean).pop() || ('ffmpeg 종료 코드 ' + r.code);
    todaLogLine('[gif] 실패 ' + why);
    return { ok: false, error: 'GIF 생성 실패 · ' + why.slice(0, 120) };
  } catch (e) { return { ok: false, error: 'GIF 캡처 실패 · ' + String(e && e.message || e) }; }
});
/* v1.7.1 최적화: 재생 중 화면 절전·앱 일시중단 방지, 멈추면 해제 */
let powerBlockId = null;
ipcMain.handle('power:block', (_e, on) => {
  try {
    if (on && powerBlockId === null) powerBlockId = powerSaveBlocker.start('prevent-display-sleep');
    else if (!on && powerBlockId !== null) { powerSaveBlocker.stop(powerBlockId); powerBlockId = null; }
  } catch {}
  return { ok: true, blocked: powerBlockId !== null };
});

/* v1.8.3 NAS 비밀번호 안전 저장: 렌더러 localStorage에는 safeStorage 암호문(passEnc)만 둔다.
   렌더러 store가 동기 구조라 동기 IPC로 암호화/복호화한다. 사용 불가 시 평문 저장을 막는다. */
function vaultAvailable() { try { return !!(safeStorage && safeStorage.isEncryptionAvailable()); } catch { return false; } }
ipcMain.on('vault:available', (e) => { e.returnValue = vaultAvailable(); });
ipcMain.on('vault:encrypt', (e, plain) => {
  try {
    if (!vaultAvailable()) { e.returnValue = null; return; }
    e.returnValue = safeStorage.encryptString(String(plain || '')).toString('base64');
  } catch { e.returnValue = null; }
});
ipcMain.on('vault:decrypt', (e, enc) => {
  try {
    if (!vaultAvailable() || !enc) { e.returnValue = null; return; }
    e.returnValue = safeStorage.decryptString(Buffer.from(String(enc), 'base64'));
  } catch { e.returnValue = null; }
});
ipcMain.handle('state:get', () => ({ settings, recent, engine: enginePath(), version: app.getVersion() }));
ipcMain.handle('recent:clear', () => { recent = []; saveState(); return { ok: true }; });
/* v1.5.6 최근 재생 복구: 렌더러 로컬 재생(/stream 직접)은 메인 playFile(addRecent)을
   거치지 않아 최근 목록이 영영 비어 있었다. 재생 시작 시 렌더러가 이 IPC로 쌓는다. */
ipcMain.handle('recent:add', (_e, file) => { const f = String(file || '').trim(); if (f && !/^(youtube:|nasfolder:)/.test(f)) addRecent(f); return recent; });
ipcMain.on('settings:saveSync', (e, next) => { try { const patch = { ...(next || {}) }; if (patch.nasUrl != null) patch.nasUrl = aiCtx.stripUrlUserinfo(patch.nasUrl); for (const k of ['jackettUrl','jackettKey','qbitUrl','qbitUser','qbitPass']) delete patch[k]; if (!String(patch.mornyeFolder || '').trim()) patch.mornyeFolder = readMornyeFolder(); settings = { ...settings, ...patch }; saveState(); } catch {} e.returnValue = true; });
ipcMain.handle('settings:save', (_e, next) => {
  const patch = { ...(next || {}) };
  if (patch.nasUrl != null) patch.nasUrl = aiCtx.stripUrlUserinfo(patch.nasUrl); // v1.8.3
  for (const k of ['jackettUrl', 'jackettKey', 'qbitUrl', 'qbitUser', 'qbitPass']) delete patch[k];
  // v1.5.3 Mornye 경로 보존: 렌더러가 옛 state.settings 전체를 보내도
  // 메인에서 기억한 mornyeFolder를 빈 값/누락으로 덮지 않는다.
  if (!String(patch.mornyeFolder || '').trim()) patch.mornyeFolder = readMornyeFolder();
  settings = { ...settings, ...patch }; saveState(); applySettingsToMpv(); updateSubtitleOffset(); return settings;
});
ipcMain.handle('dialog:openFiles', async () => {
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openFile', 'multiSelections'], filters: [{ name: '동영상·음악·이북·만화', extensions: [...VIDEO_EXTS, ...BOOK_EXTS].map((e) => e.slice(1)) }, { name: '모든 파일', extensions: ['*'] }] });
  return r.canceled ? [] : r.filePaths;
});
ipcMain.handle('dialog:openAudio', async () => {
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openFile', 'multiSelections'], filters: [{ name: '음원 (FLAC·MP3 등)', extensions: ['mp3','flac','wav','m4a','aac','ogg','opus','wma','ape','alac','aiff','dsf','dff','mka'] }, { name: '모든 파일', extensions: ['*'] }] });
  return r.canceled ? [] : r.filePaths;
});
ipcMain.handle('dialog:openFolder', async () => {
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openDirectory'] });
  return r.canceled ? [] : scanFolder(r.filePaths[0]);
});
ipcMain.handle('dialog:openSubtitle', async () => {
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openFile'], filters: [{ name: '자막', extensions: ['srt','ass','ssa','vtt','smi'] }] });
  if (!r.canceled && r.filePaths[0]) mpvCommand(['sub-add', r.filePaths[0], 'select']);
  return r.canceled ? null : r.filePaths[0];
});
/* ============ v1.4.7 [패치 4-1] 드래그&드롭 폴더 판별·스캔 ============
   렌더러가 폴더 드롭을 '목록만 채우는' 경로로 보내게 한다(자동 play 트리거 없음).
   파일 대화상자·폴더 스캐너와 동일한 VIDEO_EXTS/scanFolder를 재사용해 판별 기준을 통일한다. */
ipcMain.handle('fs:isDir', (_e, p) => { try { return !!p && fs.statSync(String(p)).isDirectory(); } catch { return false; } });
ipcMain.handle('fs:scanFolder', (_e, dir) => scanFolder(String(dir || '')));
/* v1.7.1 목록 날짜순·크기순 정렬용 메타(로컬 파일만) */
ipcMain.handle('fs:meta', (_e, paths) => {
  const out = {};
  for (const f of (Array.isArray(paths) ? paths.slice(0, 5000) : [])) {
    try { const st = fs.statSync(String(f)); if (st.isFile()) out[f] = { size: st.size, mtime: st.mtimeMs }; } catch {}
  }
  return out;
});
/* 자막 폴더: 자막 목록 + 같은 이름 영상 짝 표시 (배포 시 짝 확인용) */
const SUB_EXTS = new Set(['.smi','.srt','.ass','.ssa','.vtt','.lrc']);
const PAIR_VIDEO_EXTS = new Set(['.mkv','.mp4','.avi','.mov','.webm','.ts','.m2ts','.wmv','.flv','.mpg','.mpeg','.m4v','.3gp','.ogv','.vob','.rmvb','.rm','.asf','.divx','.f4v','.mts','.tp','.ogm','.mp3','.flac','.wav','.m4a','.aac','.ogg','.opus','.wma','.ape','.alac','.aiff','.dsf','.dff','.mka']);
function subBase(name) { return name.replace(/\.[^.]+$/, '').replace(/\.(ko|kor|korean|en|eng|ja|jpn|zh|chs|cht)$/i, '').toLowerCase(); }
function scanSubtitleFolder(dir, depth = 0, acc = { subs: [], videos: [] }) {
  if (depth > 2 || acc.subs.length + acc.videos.length > 800) return acc;
  let entries = [];
  try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return acc; }
  for (const e of entries) {
    const full = path.join(dir, e.name);
    if (e.isDirectory()) scanSubtitleFolder(full, depth + 1, acc);
    else {
      const ext = path.extname(e.name).toLowerCase();
      if (SUB_EXTS.has(ext)) acc.subs.push(full);
      else if (PAIR_VIDEO_EXTS.has(ext)) acc.videos.push(full);
    }
  }
  return acc;
}
ipcMain.handle('dialog:openSubtitleFolder', async () => {
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openDirectory'] });
  if (r.canceled || !r.filePaths[0]) return null;
  const dir = r.filePaths[0];
  const { subs, videos } = scanSubtitleFolder(dir);
  const byBase = new Map();
  for (const v of videos) byBase.set(subBase(path.basename(v)), v);
  const items = subs.sort((a, b) => a.localeCompare(b)).map((s) => {
    const pair = byBase.get(subBase(path.basename(s))) || null;
    return { name: path.basename(s), path: s, ext: path.extname(s).slice(1).toUpperCase(),
      paired: !!pair, videoName: pair ? path.basename(pair) : null, videoPath: pair };
  });
  return { dir, items, pairedCount: items.filter((i) => i.paired).length };
});
/* v1.8.6 만화 폴더 칩: 폴더를 지정하면 기억하고, 이북·만화 파일만 모아 목록으로 돌려준다.
   항목 클릭 재생은 렌더러 play()가 기존 책·만화 뷰어(book.js)로 연결한다. */
function scanBookFolder(dir, depth = 0, out = []) {
  if (depth > 2 || out.length >= 500) return out;
  let entries = [];
  try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return out; }
  entries.sort((a, b) => nameCmpKo(a.name, b.name));
  for (const e of entries) {
    const full = path.join(dir, e.name);
    if (e.isDirectory()) scanBookFolder(full, depth + 1, out);
    else if (BOOK_EXTS.has(path.extname(e.name).toLowerCase())) out.push(full);
    if (out.length >= 500) break;
  }
  if (depth === 0) sortPathsByName(out);
  return out;
}
ipcMain.handle('dialog:openBookFolder', async () => {
  const remembered = String(settings.bookFolder || '').trim();
  const r = await dialog.showOpenDialog(mainWindow, {
    title: '만화 폴더를 선택하세요',
    properties: ['openDirectory'],
    defaultPath: remembered && fs.existsSync(remembered) ? remembered : undefined
  });
  if (r.canceled || !r.filePaths[0]) return null;
  const dir = r.filePaths[0];
  settings.bookFolder = dir; saveState();
  const files = scanBookFolder(dir);
  todaLogLine('[book] 만화 폴더 지정 ' + dir + ' · ' + files.length + '개');
  return { dir, files };
});
/* v1.8.6 다운로드 폴더 칩: 유튜브·NAS 다운로드와 스크린샷이 실제로 쌓이는
   다운로드/ToDaPlayer 폴더를 탐색기(Finder)로 연다. 없으면 만들고,
   열기에 실패하면 기본 다운로드 폴더로 물러선다.
   (토렌트는 외부 클라이언트가 받아 그쪽 폴더를 알 수 없고, 자막 저장 위치는
    설정에서 따로 지정하는 구조라 이 칩은 공용 다운로드 폴더를 연다.) */
ipcMain.handle('app:openDownloadFolder', async () => {
  const base = app.getPath('downloads');
  const dir = path.join(base, 'ToDaPlayer');
  try { fs.mkdirSync(dir, { recursive: true }); } catch {}
  let err = await shell.openPath(dir);
  if (!err) return { ok: true, dir };
  todaLogLine('[download] 폴더 열기 실패 ' + dir + ' · ' + err + ' → 기본 다운로드 폴더로 재시도');
  err = await shell.openPath(base);
  return err ? { ok: false, dir: base, error: err } : { ok: true, dir: base };
});
/* v1.8.6 앱 안 업데이트 다운로드: GitHub 릴리스 자산을 다운로드/ToDaPlayer에 받고
   진행률(%)을 렌더러에 보내며, 완료하면 설치 파일(Windows Setup) 실행 또는
   DMG 열기로 이어진다. 서명이 없어 Windows에서 알 수 없는 게시자 경고가 뜰 수 있다. */
let updateDownloading = false;
ipcMain.handle('update:download', async (_e, payload) => {
  const url = String((payload && payload.url) || '');
  const rawName = String((payload && payload.name) || '').trim() || (() => { try { return decodeURIComponent(new URL(url).pathname.split('/').pop() || 'ToDaPlayer-update'); } catch { return 'ToDaPlayer-update'; } })();
  const safeName = fixKoreanName(rawName).replace(/[<>:"\/\\|?*\x00-\x1f]/g, '_').trim() || 'ToDaPlayer-update';
  let host = ''; try { host = new URL(url).hostname; } catch {}
  if (!/^https:\/\//.test(url) || !/(^|\.)github\.com$|(^|\.)githubusercontent\.com$/.test(host)) return { ok: false, error: 'GitHub 릴리스 주소가 아니에요.' };
  if (updateDownloading) return { ok: false, error: '이미 업데이트를 받는 중이에요.' };
  updateDownloading = true;
  const outDir = path.join(app.getPath('downloads'), 'ToDaPlayer');
  try { fs.mkdirSync(outDir, { recursive: true }); } catch {}
  const dest = path.join(outDir, safeName);
  const part = dest + '.part';
  const sendProgress = (received, total, done, error) => {
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('update:download-progress', {
      received, total: total || 0, percent: total ? Math.min(100, Math.floor(received * 100 / total)) : null,
      done: !!done, error: error || '', file: done && !error ? dest : ''
    });
  };
  const https = require('https');
  const result = await new Promise((resolve) => {
    let received = 0, total = 0, settled = false, lastSent = 0;
    const fail = (msg) => { if (settled) return; settled = true; try { fs.rmSync(part, { force: true }); } catch {} sendProgress(received, total, true, msg); resolve({ ok: false, error: msg }); };
    const get = (u, redirects) => {
      const req = https.get(u, { headers: { 'User-Agent': 'ToDaPlayer-Update' } }, (res) => {
        if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location) {
          res.resume();
          if (redirects >= 5) return fail('다운로드 주소가 너무 많이 바뀌어요.');
          return get(new URL(res.headers.location, u).toString(), redirects + 1);
        }
        if (res.statusCode !== 200) { res.resume(); return fail('다운로드 실패 (HTTP ' + res.statusCode + ')'); }
        total = Number(res.headers['content-length']) || 0;
        const out = fs.createWriteStream(part);
        res.on('data', (chunk) => {
          received += chunk.length;
          const now = Date.now();
          if (now - lastSent >= 300) { lastSent = now; sendProgress(received, total, false, ''); }
        });
        res.pipe(out);
        out.on('finish', () => out.close(() => {
          if (settled) return; settled = true;
          try { fs.rmSync(dest, { force: true }); fs.renameSync(part, dest); }
          catch (e) { return resolve({ ok: false, error: '파일 저장 실패: ' + (e && e.message || e) }); }
          sendProgress(received, total || received, true, '');
          todaLogLine('[update] 다운로드 완료 ' + dest + ' (' + received + ' bytes)');
          resolve({ ok: true, file: dest });
        }));
        out.on('error', (e) => fail('파일 쓰기 실패: ' + (e && e.message || e)));
        res.on('error', (e) => fail('다운로드 중단: ' + (e && e.message || e)));
      });
      req.on('error', (e) => fail('네트워크 오류: ' + (e && e.message || e)));
      req.setTimeout(60000, () => req.destroy(new Error('응답 시간 초과')));
    };
    get(url, 0);
  });
  updateDownloading = false;
  if (result.ok) {
    const err = await shell.openPath(result.file);
    if (err) { todaLogLine('[update] 받은 파일 열기 실패 ' + result.file + ' · ' + err); return { ok: true, file: result.file, openError: err }; }
    // Windows 설치 프로그램이 실행 중인 ToDaPlayer.exe를 덮어쓸 수 있도록 앱을 종료한다.
    // (종료하지 않으면 설치가 파일 사용 중 오류로 실패한다. DMG 등 다른 플랫폼은 기존 동작 유지)
    if (process.platform === 'win32' && /\.exe$/i.test(result.file)) {
      todaLogLine('[update] 설치 프로그램 실행 — 업데이트 설치를 위해 앱 종료 ' + result.file);
      setTimeout(() => { try { stopMpv(); } catch {} try { app.quit(); } catch {} setTimeout(() => { try { app.exit(0); } catch {} }, 1500); }, 500);
    }
  }
  return result;
});
ipcMain.handle('subtitle:preview', (_e, file) => {
  try {
    const text = fs.readFileSync(String(file || ''), 'utf8');
    const lines = [];
    for (const raw of text.replace(/\r\n/g, '\n').split('\n')) {
      let t = raw.replace(/<[^>]+>/g, '').replace(/\{[^}]*\}/g, '').trim();
      if (!t || /^\d+$/.test(t) || t.includes('-->')) continue;
      if (/^dialogue:/i.test(t)) t = t.slice(t.lastIndexOf(',') + 1).trim();
      if (t) lines.push(t);
      if (lines.length >= 8) break;
    }
    return lines;
  } catch { return []; }
});
ipcMain.handle('player:play', (_e, file) => playFile(file));
ipcMain.handle('player:command', (_e, command, value, value2) => {
  if (!mpvProcess && command !== 'stop') startMpv();
  const map = {
    toggle: () => mpvCommand(['cycle', 'pause']), pause: () => mpvCommand(['set_property', 'pause', true]),
    play: () => mpvCommand(['set_property', 'pause', false]), stop: () => { mpvCommand(['stop']); setTray('stopped'); },
    seek: () => mpvCommand(['seek', value, 'absolute+exact']), osd: () => mpvCommand(['show-text', String(value || ''), 2200]), seekBy: () => mpvCommand(['seek', value, 'relative']),
    volume: () => { settings.volume = value; saveState(); mpvCommand(['set_property', 'volume', value]); },
    speed: () => { settings.speed = value; saveState(); mpvCommand(['set_property', 'speed', value]); },
    audioTrack: () => mpvCommand(['cycle', 'audio']), subtitleTrack: () => mpvCommand(['cycle', 'sub']),
    rotate: () => mpvCommand(['cycle-values', 'video-rotate', '0', '90', '180', '270']),
    screenshot: () => mpvCommand(['screenshot']),
    // 범용 mpv 속성 제어: Renderer의 set_property / add / multiply / cycle 호출 지원 (이슈 2·3·6)
    set: () => mpvCommand(['set_property', value, value2]),
    add: () => mpvCommand(['add', value, value2]),
    mult: () => mpvCommand(['multiply', value, value2]),
    cycleProp: () => mpvCommand(['cycle', value])
  };
  if (map[command]) map[command]();
  return true;
});
ipcMain.on('player:karaoke', (_e, data) => {
  if (!subtitleWindow) return;
  if (!data || !data.text) { subtitleWindow.hide(); return; }
  positionVideoWindow(); subtitleWindow.showInactive();
  subtitleWindow.webContents.executeJavaScript(`window.setKaraoke(${JSON.stringify(data)})`).catch(() => {});
});
ipcMain.on('player:bounds', (_e, bounds) => { videoBounds = bounds; positionVideoWindow(); });
// 전체화면은 mpv가 아닌 Electron 창 자체를 전환하고, enter/leave-full-screen 이벤트로 Renderer와 동기화 (이슈 2)
ipcMain.handle('window:fullscreen', (_e, value) => {
  if (!mainWindow) return false;
  mainWindow.setFullScreen(Boolean(value));
  return mainWindow.isFullScreen();
});
// 적응형 풀페이지: 전체화면과 분리, 현재 모니터 workArea(작업표시줄 위)만 채우고 해제 시 이전 bounds 복원
let fullPagePrevBounds = null;
ipcMain.handle('window:fullpage', (_e, value) => {
  if (!mainWindow) return false;
  const { screen } = require('electron');
  if (value) {
    if (mainWindow.isFullScreen()) mainWindow.setFullScreen(false);
    if (!fullPagePrevBounds) fullPagePrevBounds = mainWindow.getBounds();
    const display = screen.getDisplayMatching(mainWindow.getBounds());
    mainWindow.setBounds(display.workArea);
    return true;
  }
  if (fullPagePrevBounds) { mainWindow.setBounds(fullPagePrevBounds); fullPagePrevBounds = null; }
  return false;
});
// 앱 종료 IPC (이슈 6: 종료 버튼)
ipcMain.on('app:quit', () => { stopMpv(); app.quit(); });

/* v1.4.4 [패치2] PiP 미니 플레이어 — 본 창을 항상 위 미니 플레이어로 토글.
   재생 파이프라인(코덱·스트림)은 그대로 두고 같은 창의 시간바/시크바를 그대로 쓰게 해
   본 화면과 PiP의 시간표기가 단일 소스로 1:1 동기화된다. */
let miniPipPrevBounds = null;
ipcMain.handle('window:miniPip', (_e, value) => {
  if (!mainWindow) return false;
  if (value) {
    if (mainWindow.isFullScreen()) mainWindow.setFullScreen(false);
    if (!miniPipPrevBounds) miniPipPrevBounds = mainWindow.getBounds();
    mainWindow.setAlwaysOnTop(true, 'screen-saver');
    mainWindow.setMinimumSize(420, 300);
    try {
      const { screen } = require('electron');
      const wa = screen.getDisplayMatching(miniPipPrevBounds).workArea;
      const w = 520, h = 360;
      mainWindow.setBounds({ x: wa.x + wa.width - w - 16, y: wa.y + 16, width: w, height: h });
    } catch {
      mainWindow.setBounds({ width: 520, height: 360 });
    }
    return true;
  }
  mainWindow.setAlwaysOnTop(false);
  mainWindow.setMinimumSize(960, 600);
  if (miniPipPrevBounds) { try { mainWindow.setBounds(miniPipPrevBounds); } catch {} miniPipPrevBounds = null; }
  return false;
});

/* ============ v1.4.8지푸 [수정1] Mornye 자동 라이브러리 탐색 ============
   Mornye 버튼 → 앱 실행과 동시에 Mornye 설정에 지정된 로컬 라이브러리 폴더를 자동 탐색해
   곡 목록을 즉시 반환한다(폴더 선택 대화상자 없음).
   탐색 순서: ① Mornye 설정(appData/zarz/Mornye/shared_preferences.json → app_settings.localLibraryPath)
              ② 기본 후보(내 음악/Mornye → 다운로드/Mornye → 내 음악)
   어디에도 없으면 원인(reason)을 실어 반환 → 렌더러가 안내 후 수동 폴더 폴백으로 연결한다. */
const MORNYE_AUDIO_RE = /\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i;
/* todaLogLine은 파일 상단(포터블 data 고정)에서 정의한다. */
function scanAudioFolder(dir, depth = 0, out = []) {
  if (depth > 6 || out.length >= 5000) return out;
  let entries = [];
  try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return out; }
  entries.sort((a, b) => nameCmpKo(a.name, b.name));
  for (const e of entries) {
    if (e.name.startsWith('.')) continue;
    const full = path.join(dir, e.name);
    let isDir = e.isDirectory();
    if (!isDir && e.isSymbolicLink()) { try { isDir = fs.statSync(full).isDirectory(); } catch {} }
    if (isDir) scanAudioFolder(full, depth + 1, out);
    else if (MORNYE_AUDIO_RE.test(e.name)) out.push(full);
    if (out.length >= 5000) break;
  }
  return out;
}
/* v1.5.1 Mornye 설정 탐색: 위치를 한 곳으로 가정하지 않는다.
   Roaming/Local appData 하위에서 Mornye/SpotiFLAC/zarz 관련 폴더의
   shared_preferences.json·설정 json을 실제로 뒤져 경로형 값을 전부 수집한다. */
function mornyeConfigCandidates() {
  const roots = [];
  try { roots.push(app.getPath('appData')); } catch {}
  if (process.env.LOCALAPPDATA) roots.push(process.env.LOCALAPPDATA);
  try { roots.push(path.join(app.getPath('home'), 'Documents')); } catch {}
  if (process.platform === 'darwin') { try { roots.push(path.join(app.getPath('home'), 'Library', 'Application Support')); roots.push(path.join(app.getPath('home'), 'Library', 'Containers')); } catch {} }
  const jsonFiles = [];
  const walk = (dir, depth) => {
    if (depth > 4 || jsonFiles.length >= 60) return;
    let entries = [];
    try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return; }
    for (const e of entries) {
      const full = path.join(dir, e.name);
      if (e.isDirectory()) {
        if (/mornye|spotiflac|zarz/i.test(e.name) || depth < 1) walk(full, depth + 1);
      } else if (/shared_preferences\.json$/i.test(e.name) || (/mornye|spotiflac/i.test(dir) && /\.json$/i.test(e.name))) {
        jsonFiles.push(full);
      }
      if (jsonFiles.length >= 60) return;
    }
  };
  roots.forEach((r) => walk(r, 0));
  const found = [];
  const keyScore = (k) => /localLibraryPath/i.test(k) ? 100 : /(download|library).*(path|dir|folder)/i.test(k) ? 90 : /download/i.test(k) ? 85 : /library/i.test(k) ? 80 : /(path|dir|folder)/i.test(k) ? 50 : 0;
  const harvest = (node, key, file) => {
    if (typeof node === 'string') {
      const sc = keyScore(key || '');
      let v = node.trim();
      // flutter shared_preferences는 app_settings 전체가 JSON 문자열로 들어있을 수 있다
      // (키 이름에 path가 없어도 반드시 풀어서 안쪽 localLibraryPath를 찾는다)
      if (v.startsWith('{') || v.startsWith('[')) { try { harvest(JSON.parse(v), key, file); return; } catch {} }
      if (sc > 0) {
        let isDir = false;
        try { isDir = fs.statSync(v).isDirectory(); } catch {}
        if (isDir) found.push({ dir: v, via: 'Mornye 설정(' + path.basename(path.dirname(file)) + '/' + path.basename(file) + ' · ' + key + ')', score: sc });
      }
      return;
    }
    if (Array.isArray(node)) { node.forEach((x) => harvest(x, key, file)); return; }
    if (node && typeof node === 'object') Object.entries(node).forEach(([k, v]) => harvest(v, k, file));
  };
  for (const f of jsonFiles) {
    try { harvest(JSON.parse(fs.readFileSync(f, 'utf8')), '', f); } catch {}
  }
  todaLogLine('[mornye] 설정 후보 파일 ' + jsonFiles.length + '개, 경로 후보 ' + found.length + '개' + (found.length ? ': ' + found.map((x) => x.dir).join(' | ') : ''));
  return found;
}
function mornyeLibrary() {
  const home = app.getPath('home');
  // v1.5.2 ① 기억된 Mornye 폴더(settings.mornyeFolder)를 가장 먼저 읽는다.
  const remembered = readMornyeFolder();
  todaLogLine('[mornye] list 시작 remembered=' + (remembered || '(없음)') + ' settings=' + (settings.mornyeFolder || '(없음)'));
  if (remembered) {
    let isDir = false;
    try { isDir = fs.statSync(remembered).isDirectory(); } catch {}
    if (isDir) {
      const files = sortPathsByName(scanAudioFolder(remembered));
      todaLogLine('[mornye] 기억된 폴더 ' + remembered + ' 음원 ' + files.length + '곡');
      if (files.length) return { dir: remembered, via: '기억된 Mornye 폴더', score: 200, files };
    } else {
      todaLogLine('[mornye] 기억된 폴더가 없음 ' + remembered);
    }
  }
  const cands = mornyeConfigCandidates();
  const defaults = [
    [path.join(home, 'Downloads', 'Mornye'), '다운로드/Mornye', 60],
    [path.join(home, 'Music', 'Mornye'), '내 음악/Mornye', 60],
    [path.join(home, 'Documents', 'Mornye'), '문서/Mornye', 55],
    [path.join(home, 'Mornye'), '홈/Mornye', 55],
    [path.join(home, 'Downloads', 'SpotiFLAC'), '다운로드/SpotiFLAC', 50],
    [path.join(home, 'Music', 'SpotiFLAC'), '내 음악/SpotiFLAC', 50],
    [path.join(home, 'OneDrive', 'Music', 'Mornye'), 'OneDrive 음악/Mornye', 45],
    [path.join(home, 'OneDrive', 'Downloads', 'Mornye'), 'OneDrive 다운로드/Mornye', 45],
    [path.join(home, 'Music'), '내 음악', 20],
    [path.join(home, 'Downloads'), '다운로드', 15]
  ];
  for (const [d, via, score] of defaults) {
    try { if (fs.statSync(d).isDirectory()) cands.push({ dir: d, via, score }); } catch {}
  }
  // 곡이 실제로 가장 많은 폴더를 고른다(설정 폴더가 비어 있으면 기본 후보가 이긴다)
  let best = null;
  const seen = new Set();
  for (const c of cands.sort((a, b) => b.score - a.score)) {
    const key = c.dir.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    const files = sortPathsByName(scanAudioFolder(c.dir));
    todaLogLine('[mornye] 후보 ' + c.dir + ' (' + c.via + ') 음원 ' + files.length + '곡');
    if (files.length && (!best || c.score > best.score || (c.score === best.score && files.length > best.files.length))) best = { ...c, files };
    if (best && best.files.length > 0 && c.score < best.score) break;
  }
  return best;
}

/* ============ v1.7.1 Mornye 연동(APK와 맞춤): 메타데이터·가사 짝 ============
   라이브러리를 재생 리스트로 열고 제목·아티스트·앨범·길이와 같은 이름
   가사파일(.lrc 우선, .srt/.smi)을 목록 단계에서 짝짓는다.
   최적화: FLAC·MP3·OGG/OPUS·M4A·WAV 태그는 파일 앞부분만 읽어 직접
   파싱하고(ffprobe 스폰 없음), 결과는 경로+크기+수정시각 키로 디스크
   캐시에 남겨 다음 열기부터는 즉시 읽는다. ffprobe는 태그를 못 읽은
   파일(APE·WMA·DSF 등)만 동시 8개·3초 제한으로 보충한다. */
const mornyeMetaCache = new Map();
let mornyeMetaCacheLoaded = false;
function mornyeMetaCacheFile() { return path.join(app.getPath('userData'), 'mornye-meta-cache.json'); }
function loadMornyeMetaCache() {
  if (mornyeMetaCacheLoaded) return; mornyeMetaCacheLoaded = true;
  try {
    const j = JSON.parse(fs.readFileSync(mornyeMetaCacheFile(), 'utf8'));
    for (const [k, v] of Object.entries(j || {})) if (v && typeof v === 'object') mornyeMetaCache.set(k, v);
  } catch {}
}
let mornyeMetaSaveTimer = null;
function saveMornyeMetaCacheSoon() {
  clearTimeout(mornyeMetaSaveTimer);
  mornyeMetaSaveTimer = setTimeout(() => {
    try {
      const entries = [...mornyeMetaCache.entries()].slice(-6000);
      fs.mkdirSync(path.dirname(mornyeMetaCacheFile()), { recursive: true });
      fs.writeFileSync(mornyeMetaCacheFile(), JSON.stringify(Object.fromEntries(entries)), 'utf8');
    } catch {}
  }, 800);
}
function readHead(file, bytes) {
  let fd = null;
  try {
    fd = fs.openSync(file, 'r');
    const buf = Buffer.alloc(bytes);
    const n = fs.readSync(fd, buf, 0, bytes, 0);
    return buf.subarray(0, n);
  } catch { return Buffer.alloc(0); }
  finally { if (fd !== null) try { fs.closeSync(fd); } catch {} }
}
function cleanTag(v) { return String(v || '').replace(/\0/g, '').trim().slice(0, 300); }
function applyTagMap(meta, map) {
  const get = (...keys) => { for (const k of keys) if (map[k]) return map[k]; return ''; };
  meta.title = meta.title || cleanTag(get('title', 'tit2', '©nam', 'inam', 'name'));
  meta.artist = meta.artist || cleanTag(get('artist', 'tpe1', '©art', 'aart', 'iart', 'album_artist', 'albumartist'));
  meta.album = meta.album || cleanTag(get('album', 'talb', '©alb', 'iprd'));
  if (get('lyrics', 'unsyncedlyrics', 'syncedlyrics', 'uslt', 'sylt', '©lyr')) meta.hasEmbeddedLyrics = true;
}
function parseVorbisComment(buf, off, meta) {
  try {
    let p = off;
    const u32 = () => { const v = buf.readUInt32LE(p); p += 4; return v; };
    const vendorLen = u32(); p += vendorLen;
    const count = u32();
    const map = {};
    for (let i = 0; i < count && p + 4 <= buf.length; i++) {
      const len = u32();
      if (len < 0 || p + len > buf.length) break;
      const str = buf.toString('utf8', p, p + len); p += len;
      const eq = str.indexOf('=');
      if (eq > 0) map[str.slice(0, eq).toLowerCase()] = str.slice(eq + 1);
    }
    applyTagMap(meta, map);
  } catch {}
}
function parseFlacTags(buf, meta) {
  if (buf.length < 8 || buf.toString('ascii', 0, 4) !== 'fLaC') return;
  let p = 4;
  while (p + 4 <= buf.length) {
    const last = (buf[p] & 0x80) !== 0;
    const type = buf[p] & 0x7f;
    const len = (buf[p + 1] << 16) | (buf[p + 2] << 8) | buf[p + 3];
    const body = p + 4;
    if (type === 0 && body + 18 <= buf.length) {
      const rate = (buf[body + 10] << 12) | (buf[body + 11] << 4) | (buf[body + 12] >> 4);
      const total = Number((BigInt(buf[body + 13] & 0x0f) << 32n) | BigInt(buf.readUInt32BE(body + 14)));
      if (rate > 0 && total > 0) meta.duration = total / rate;
    } else if (type === 4) {
      parseVorbisComment(buf, body, meta);
    }
    if (last || len < 0) break;
    p = body + len;
    if (p > buf.length) break;   // 그림 블록 등 앞부분 밖이면 ffprobe 보충에 맡긴다
  }
}
function decodeId3Text(buf) {
  if (!buf.length) return '';
  const enc = buf[0]; const body = buf.subarray(1);
  try {
    if (enc === 3) return body.toString('utf8');
    if (enc === 1) return new TextDecoder('utf-16').decode(body);
    if (enc === 2) return new TextDecoder('utf-16be').decode(body);
    // 인코딩 0: 한글 태그는 EUC-KR인 경우가 많아 고바이트가 있으면 EUC-KR로 본다
    if ([...body].some((b) => b >= 0x80)) return new TextDecoder('euc-kr').decode(body);
    return body.toString('latin1');
  } catch { return body.toString('utf8'); }
}
function parseMp3Tags(buf, meta) {
  if (buf.length < 10 || buf.toString('ascii', 0, 3) !== 'ID3') return;
  const major = buf[3];
  const size = ((buf[6] & 0x7f) << 21) | ((buf[7] & 0x7f) << 14) | ((buf[8] & 0x7f) << 7) | (buf[9] & 0x7f);
  let p = 10; const end = Math.min(buf.length, 10 + size);
  const map = {};
  while (p + 10 <= end) {
    const id = buf.toString('ascii', p, p + 4);
    if (!/^[A-Z0-9]{4}$/.test(id)) break;
    const len = major >= 4
      ? ((buf[p + 4] & 0x7f) << 21) | ((buf[p + 5] & 0x7f) << 14) | ((buf[p + 6] & 0x7f) << 7) | (buf[p + 7] & 0x7f)
      : buf.readUInt32BE(p + 4);
    const body = buf.subarray(p + 10, Math.min(end, p + 10 + len));
    if (['TIT2', 'TPE1', 'TALB'].includes(id)) map[id.toLowerCase()] = decodeId3Text(body);
    else if (id === 'TLEN') { const ms = Number(decodeId3Text(body)); if (ms > 0) meta.duration = ms / 1000; }
    else if (id === 'USLT' || id === 'SYLT') meta.hasEmbeddedLyrics = true;
    if (len < 0) break;
    p += 10 + len;
  }
  applyTagMap(meta, map);
}
function parseOggTags(buf, meta) {
  const opus = buf.indexOf('OpusTags');
  if (opus >= 0) { parseVorbisComment(buf, opus + 8, meta); return; }
  const vorbis = buf.indexOf(Buffer.from([0x03, 0x76, 0x6f, 0x72, 0x62, 0x69, 0x73])); // \x03vorbis
  if (vorbis >= 0) parseVorbisComment(buf, vorbis + 7, meta);
}
function parseMp4Tags(buf, meta) {
  const map = {};
  const walk = (start, end, depth) => {
    let p = start;
    while (p + 8 <= end && depth < 6) {
      let len = buf.readUInt32BE(p);
      const type = buf.toString('latin1', p + 4, p + 8);
      let head = 8;
      if (len === 1 && p + 16 <= end) { len = Number(buf.readBigUInt64BE(p + 8)); head = 16; }
      else if (len === 0) len = end - p;
      if (len < head || p + len > buf.length + 8) break;
      const bodyStart = p + head;
      const bodyEnd = Math.min(end, p + len);
      if (['moov', 'udta', 'ilst'].includes(type)) walk(bodyStart, bodyEnd, depth + 1);
      else if (type === 'meta') walk(bodyStart + 4, bodyEnd, depth + 1);
      else if (type === 'mvhd' && bodyStart + 20 <= bodyEnd) {
        const ver = buf[bodyStart];
        const scale = ver === 1 ? buf.readUInt32BE(bodyStart + 20) : buf.readUInt32BE(bodyStart + 12);
        const dur = ver === 1 ? Number(buf.readBigUInt64BE(bodyStart + 24)) : buf.readUInt32BE(bodyStart + 16);
        if (scale > 0 && dur > 0) meta.duration = dur / scale;
      } else if (['©nam', '©ART', 'aART', '©alb', '©lyr'].includes(type)) {
        // 하위 data 원자: 크기+타입+플래그(4)+로캘(4) 뒤가 UTF-8 텍스트
        let q = bodyStart;
        while (q + 8 <= bodyEnd) {
          const dlen = buf.readUInt32BE(q);
          const dtype = buf.toString('latin1', q + 4, q + 8);
          if (dtype === 'data' && q + 16 <= bodyEnd) {
            map[type.toLowerCase()] = buf.toString('utf8', q + 16, Math.min(bodyEnd, q + dlen));
            break;
          }
          if (dlen < 8) break;
          q += dlen;
        }
      }
      p += len;
    }
  };
  try { walk(0, buf.length, 0); } catch {}
  applyTagMap(meta, map);
}
function parseWavTags(buf, meta, fileSize) {
  if (buf.length < 12 || buf.toString('ascii', 0, 4) !== 'RIFF') return;
  const map = {}; let byteRate = 0; let dataLen = 0;
  let p = 12;
  while (p + 8 <= buf.length) {
    const id = buf.toString('ascii', p, p + 4);
    const len = buf.readUInt32LE(p + 4);
    const body = p + 8;
    if (id === 'fmt ' && body + 16 <= buf.length) byteRate = buf.readUInt32LE(body + 8);
    else if (id === 'data') { dataLen = len; break; }
    else if (id === 'LIST' && buf.toString('ascii', body, body + 4) === 'INFO') {
      let q = body + 4;
      const listEnd = Math.min(buf.length, body + len);
      while (q + 8 <= listEnd) {
        const sid = buf.toString('ascii', q, q + 4).toLowerCase();
        const slen = buf.readUInt32LE(q + 4);
        const raw = buf.subarray(q + 8, Math.min(listEnd, q + 8 + slen));
        try { map[sid] = new TextDecoder('euc-kr').decode(raw); } catch { map[sid] = raw.toString('latin1'); }
        q += 8 + slen + (slen % 2);
      }
    }
    if (len < 0) break;
    p = body + len + (len % 2);
  }
  if (byteRate > 0) meta.duration = (dataLen > 0 ? dataLen : Math.max(0, fileSize - p)) / byteRate;
  applyTagMap(meta, map);
}
function mp3DurationEstimate(buf, size) {
  // ID3 뒤 첫 프레임 헤더의 비트레이트로 길이를 추정한다(CBR 기준, ffprobe 스폰 없이).
  const brV1 = [0,32,40,48,56,64,80,96,112,128,160,192,224,256,320];
  const brV2 = [0,8,16,24,32,40,48,56,64,80,96,112,128,144,160];
  let start = 0;
  if (buf.length > 10 && buf.toString('ascii', 0, 3) === 'ID3') {
    start = 10 + (((buf[6] & 0x7f) << 21) | ((buf[7] & 0x7f) << 14) | ((buf[8] & 0x7f) << 7) | (buf[9] & 0x7f));
  }
  for (let i = start; i + 4 <= Math.min(buf.length, start + 65536); i++) {
    if (buf[i] !== 0xff || (buf[i + 1] & 0xe0) !== 0xe0) continue;
    const ver = (buf[i + 1] >> 3) & 3;         // 3=MPEG1, 2/0=MPEG2/2.5
    const layer = (buf[i + 1] >> 1) & 3;       // 1=Layer III
    const brIdx = (buf[i + 2] >> 4) & 15;
    if (ver === 1 || layer !== 1 || brIdx === 0 || brIdx === 15) continue;
    const kbps = (ver === 3 ? brV1 : brV2)[brIdx];
    if (kbps > 0 && size > start) return ((size - start) * 8) / (kbps * 1000);
  }
  return 0;
}
function oggDuration(file, buf) {
  // 마지막 Ogg 페이지의 granule 위치로 길이를 구한다(Opus 48kHz 고정,
  // Vorbis는 식별 헤더의 샘플레이트 사용). 꼬리 64KB만 읽는다.
  try {
    const st = fs.statSync(file);
    const tailLen = Math.min(65536, st.size);
    const fd = fs.openSync(file, 'r');
    const tail = Buffer.alloc(tailLen);
    fs.readSync(fd, tail, 0, tailLen, st.size - tailLen);
    fs.closeSync(fd);
    const idx = tail.lastIndexOf('OggS');
    if (idx < 0 || idx + 14 > tail.length) return 0;
    const granule = Number(tail.readBigUInt64LE(idx + 6));
    if (!(granule > 0)) return 0;
    if (buf.indexOf('OpusHead') >= 0) return granule / 48000;
    const idIdx = buf.indexOf(Buffer.from([0x01, 0x76, 0x6f, 0x72, 0x62, 0x69, 0x73]));
    if (idIdx >= 0 && idIdx + 16 <= buf.length) {
      const rate = buf.readUInt32LE(idIdx + 12);
      if (rate > 0) return granule / rate;
    }
  } catch {}
  return 0;
}
function nativeAudioMeta(file, size) {
  const meta = { title: '', artist: '', album: '', duration: 0, hasEmbeddedLyrics: false };
  const ext = path.extname(file).toLowerCase();
  try {
    if (ext === '.flac') parseFlacTags(readHead(file, 512 * 1024), meta);
    else if (ext === '.mp3') { const head = readHead(file, 512 * 1024); parseMp3Tags(head, meta); if (!meta.duration) meta.duration = mp3DurationEstimate(head, size); }
    else if (ext === '.ogg' || ext === '.opus') { const head = readHead(file, 256 * 1024); parseOggTags(head, meta); if (!meta.duration) meta.duration = oggDuration(file, head); }
    else if (['.m4a', '.aac', '.alac', '.mp4'].includes(ext)) parseMp4Tags(readHead(file, 2 * 1024 * 1024), meta);
    else if (ext === '.wav') parseWavTags(readHead(file, 256 * 1024), meta, size);
  } catch {}
  return meta;
}
function ffprobeAudioMeta(file) {
  return new Promise((resolve) => {
    let out = ''; let done = false;
    const finish = (meta) => { if (!done) { done = true; resolve(meta); } };
    let proc;
    try {
      proc = spawn(resolveBinaryPath('ffprobe'),
        ['-v', 'error', '-print_format', 'json', '-show_format', file], { windowsHide: true });
    } catch { return finish(null); }
    const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish(null); }, 3000);
    proc.stdout.on('data', (d) => { out += d; if (out.length > 1024 * 1024) { try { proc.kill('SIGKILL'); } catch {} } });
    proc.on('error', () => { clearTimeout(killer); finish(null); });
    proc.on('close', () => {
      clearTimeout(killer);
      try {
        const j = JSON.parse(out);
        const tags = {};
        for (const [k, v] of Object.entries((j.format && j.format.tags) || {})) tags[k.toLowerCase()] = v;
        const meta = { title: '', artist: '', album: '', duration: Number(j.format && j.format.duration) || 0, hasEmbeddedLyrics: false };
        applyTagMap(meta, tags);
        finish(meta);
      } catch { finish(null); }
    });
  });
}
async function buildMornyeItems(files) {
  loadMornyeMetaCache();
  const dirLyrics = new Map();   // 폴더 -> Map(기본이름 소문자 -> {path,name,rank})
  const lyricsFor = (file) => {
    const dir = path.dirname(file);
    if (!dirLyrics.has(dir)) {
      const map = new Map();
      let entries = [];
      try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch {}
      for (const e of entries) {
        if (!e.isFile()) continue;
        const rank = aiCtx.lyricsRank(e.name); // v1.8.3 언어 접미사(.ko)를 확장자보다 먼저 평가
        if (rank == null) continue;
        const full = path.join(dir, e.name);
        // v1.8.3 빈/깨진 가사 파일은 짝짓지 않는다(내장 가사 폴백)
        try {
          const st = fs.statSync(full);
          if (!st.size) continue;
          const fd = fs.openSync(full, 'r'); const buf = Buffer.alloc(Math.min(4096, st.size));
          fs.readSync(fd, buf, 0, buf.length, 0); fs.closeSync(fd);
          const head = buf.toString('utf8');
          if (!/[\w\uAC00-\uD7A3]/.test(head)) continue;
        } catch { continue; }
        const keys = [[aiCtx.lyricsBaseKey(e.name), rank], ['~' + aiCtx.normalizeMatchKey(e.name), rank + 20]];
        for (const [key, r] of keys) {
          const prev = map.get(key);
          if (!prev || r < prev.rank) map.set(key, { path: full, name: e.name, rank: r });
        }
      }
      dirLyrics.set(dir, map);
    }
    const base = path.basename(file).replace(/\.[^.]+$/, '').toLowerCase();
    const map = dirLyrics.get(dir);
    // v1.8.3 1차 정확 매칭, 없으면 NFC·공백/구두점·트랙번호 정규화 2차 매칭
    return map.get(base) || map.get('~' + aiCtx.normalizeMatchKey(path.basename(file))) || null;
  };
  const items = [];
  const needProbe = [];
  for (const file of files || []) {
    let size = 0; let mtime = 0;
    try { const st = fs.statSync(file); size = st.size; mtime = Math.round(st.mtimeMs); } catch {}
    const cacheKey = file + '|' + size + '|' + mtime;
    let meta = mornyeMetaCache.get(cacheKey);
    if (!meta) {
      meta = nativeAudioMeta(file, size);
      mornyeMetaCache.set(cacheKey, meta);
      if (!meta.title && !meta.artist) needProbe.push({ file, cacheKey, meta });
    }
    const lyr = lyricsFor(file);
    items.push({
      path: file, title: meta.title || '', artist: meta.artist || '', album: meta.album || '',
      duration: meta.duration || 0, hasEmbeddedLyrics: !!meta.hasEmbeddedLyrics,
      lyricsPath: lyr ? lyr.path : '', lyricsName: lyr ? lyr.name : '',
      size, mtime
    });
  }
  if (needProbe.length) {
    let idx = 0;
    const worker = async () => {
      while (idx < needProbe.length) {
        const job = needProbe[idx++];
        const probed = await ffprobeAudioMeta(job.file);
        if (probed) {
          Object.assign(job.meta, {
            title: probed.title || job.meta.title, artist: probed.artist || job.meta.artist,
            album: probed.album || job.meta.album, duration: probed.duration || job.meta.duration,
            hasEmbeddedLyrics: probed.hasEmbeddedLyrics || job.meta.hasEmbeddedLyrics
          });
          const item = items.find((x) => x.path === job.file);
          if (item) Object.assign(item, { title: job.meta.title, artist: job.meta.artist, album: job.meta.album, duration: job.meta.duration, hasEmbeddedLyrics: job.meta.hasEmbeddedLyrics });
        }
      }
    };
    await Promise.all(Array.from({ length: Math.min(8, needProbe.length) }, worker));
  }
  saveMornyeMetaCacheSoon();
  const lyricsCount = items.filter((x) => x.lyricsPath || x.hasEmbeddedLyrics).length;
  todaLogLine('[mornye] 메타데이터 ' + items.length + '곡 · 가사 ' + lyricsCount + '곡 · ffprobe 보충 ' + needProbe.length + '곡');
  return { items, lyricsCount };
}
async function mornyeResult(lib) {
  const files = lib ? lib.files : [];
  const { items, lyricsCount } = await buildMornyeItems(files);
  return {
    ok: files.length > 0, files, items, lyricsCount,
    lib: lib ? lib.dir : null, via: lib ? lib.via : null, remembered: !!(lib && lib.dir && lib.dir === readMornyeFolder()),
    reason: files.length ? '' : '라이브러리 폴더(' + (lib ? lib.dir : '') + ')에 음원이 없어요.'
  };
}
/* v1.5.1 순서 분리: ① mornye:list = 목록만(앱 실행 없음, 파일선택창 없음)
   ② mornye:launch = 렌더러가 목록을 그린 뒤에만 앱 실행 */
ipcMain.handle('mornye:list', async () => {
  const lib = mornyeLibrary();
  if (!lib) { todaLogLine('[mornye] 라이브러리 폴더를 찾지 못함'); return { ok: false, files: [], items: [], lyricsCount: 0, remembered: !!readMornyeFolder(), lib: readMornyeFolder(), reason: 'Mornye 라이브러리·다운로드 폴더를 찾지 못했어요.' }; }
  todaLogLine('[mornye] 선택 ' + lib.dir + ' (' + lib.via + ') 음원 ' + lib.files.length + '곡');
  if (lib.files.length) rememberMornyeFolder(lib.dir);
  return mornyeResult(lib);
});
/* v1.5.2 Mornye 폴더선택 폴백: 자동 탐색으로 곡을 못 찾았을 때만 폴더선택창(openDirectory).
   파일선택창이 아니다. 지정 경로는 settings.mornyeFolder에 저장해 다음부터 자동. */
/* v1.6.9 Mornye 실행: 설치되어 있으면 실행, 없으면 설치 페이지.
   (기존에는 mornye:launch 핸들러 자체가 없어 버튼이 앱을 못 열었다.) */
ipcMain.handle('mornye:launch', async () => {
  const home = app.getPath('home');
  if (process.platform === 'darwin') {
    for (const p of ['/Applications/Mornye.app', path.join(home, 'Applications', 'Mornye.app')]) {
      try { if (fs.statSync(p).isDirectory()) { const err = await shell.openPath(p); if (!err) return { ok: true, installed: true, path: p }; } } catch {}
    }
    await shell.openExternal('https://github.com/mornyeapp/Mornye/releases');
    return { ok: false, installed: false, reason: 'Mornye가 설치되어 있지 않아 설치 페이지를 열었어요. 설치 후 다시 눌러주세요.' };
  }
  const roots = [
    path.join(process.env.LOCALAPPDATA || path.join(home, 'AppData', 'Local'), 'Programs'),
    process.env.ProgramFiles || 'C:\\Program Files',
    process.env['ProgramFiles(x86)'] || 'C:\\Program Files (x86)',
    path.join(process.env.APPDATA || path.join(home, 'AppData', 'Roaming')),
    path.join(home, 'Desktop'), home
  ];
  const found = [];
  const walk = (dir, depth) => {
    let entries = []; try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return; }
    for (const e of entries) {
      const full = path.join(dir, e.name);
      if (e.isFile() && /^mornye.*\.exe$/i.test(e.name) && !/uninstall/i.test(e.name)) found.push(full);
      else if (e.isDirectory() && depth > 0 && /mornye|zarz|spotiflac/i.test(e.name)) walk(full, depth - 1);
    }
  };
  for (const r of roots) walk(r, 2);
  // 시작 메뉴·바탕화면 바로가기
  const shortcutRoots = [
    path.join(process.env.APPDATA || '', 'Microsoft', 'Windows', 'Start Menu', 'Programs'),
    path.join(process.env.ProgramData || 'C:\\ProgramData', 'Microsoft', 'Windows', 'Start Menu', 'Programs'),
    path.join(home, 'Desktop')
  ];
  const walkLnk = (dir, depth) => {
    let entries = []; try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return; }
    for (const e of entries) {
      const full = path.join(dir, e.name);
      if (e.isFile() && /mornye.*\.lnk$/i.test(e.name)) found.push(full);
      else if (e.isDirectory() && depth > 0) walkLnk(full, depth - 1);
    }
  };
  for (const r of shortcutRoots) if (r) walkLnk(r, 2);
  todaLogLine('[mornye] 실행 후보 ' + (found.join(' | ') || '없음'));
  if (found.length) {
    const target = found.sort((a, b) => a.length - b.length)[0];
    const err = await shell.openPath(target);
    if (!err) return { ok: true, installed: true, path: target };
    todaLogLine('[mornye] 실행 실패 ' + target + ' ' + err);
  }
  await shell.openExternal('https://github.com/mornyeapp/Mornye/releases');
  return { ok: false, installed: false, reason: 'Mornye가 설치되어 있지 않아 설치 페이지를 열었어요. 설치 후 다시 눌러주세요.' };
});
ipcMain.handle('mornye:pickFolder', async () => {
  const home = app.getPath('home');
  const remembered = readMornyeFolder();
  let defaultPath = path.join(home, 'Downloads');
  try { if (remembered && fs.statSync(remembered).isDirectory()) defaultPath = remembered; } catch {}
  const r = await dialog.showOpenDialog(mainWindow, {
    title: 'Mornye 다운로드·라이브러리 폴더를 선택하세요',
    properties: ['openDirectory'],
    defaultPath
  });
  if (r.canceled || !r.filePaths || !r.filePaths.length) {
    todaLogLine('[mornye] 폴더선택 취소');
    return { ok: false, canceled: true, files: [], reason: '폴더 지정을 취소했어요.' };
  }
  const dir = r.filePaths[0];
  rememberMornyeFolder(dir);
  const files = sortPathsByName(scanAudioFolder(dir));
  todaLogLine('[mornye] 폴더 지정 ' + dir + ' 음원 ' + files.length + '곡 (기억함)');
  const picked = await mornyeResult({ dir, via: '지정한 Mornye 폴더', files });
  if (!files.length) picked.reason = '지정한 폴더(' + dir + ')에 음원이 없어요. 경로는 기억했어요.';
  return picked;
});
ipcMain.handle('mornye:open', async () => {   // 구버전 호환 경로
  const lib = mornyeLibrary();
  if (!lib) return { ok: false, files: [], items: [], lyricsCount: 0, lib: null, via: null, reason: 'Mornye 라이브러리에서 곡을 찾지 못했어요.' };
  return mornyeResult(lib);
});

/* ============ v1.4.8지푸 [수정2] NAS 통합 목록·재생 IPC ============
   QuickConnect/SMB/WebDAV/FTP/FTPS 연결을 받아 원격 파일 리스트를 반환한다.
   렌더러는 이 리스트를 재생목록에 뿌리고, 항목 클릭 시 url로 바로 재생한다.
   SMB는 UNC 경로를 직접, 나머지는 /nasfile 릴레이 URL을 사용한다. */
/* v1.8.7 NAS 최근 재생 재연결: 릴레이 세션이 살아 있는지 확인 */
ipcMain.handle('nas:session-alive', (_e, url) => {
  const m = /^http:\/\/127\.0\.0\.1:47821\/nasfile\/([^/]+)\/(.+)$/.exec(String(url || ''));
  if (!m) return { alive: false };
  const sess = nasSessionTouch(m[1]);
  let name = ''; try { name = decodeURIComponent(m[2]); } catch { name = m[2]; }
  return { alive: !!(sess && sess.files && sess.files.has(name)) };
});
ipcMain.handle('nas:connect', async (_e, cfg) => {
  const r = await nasConnect(cfg || {}, nasSessions);
  if (!r || !r.ok) { todaLogLine('[nas] 연결 실패 proto=' + (cfg && cfg.proto) + ' ' + ((r && r.error) || '알 수 없는 오류')); return r || { ok: false, error: '알 수 없는 오류' }; }
  if (r.session && r.handle) {
    nasSessions.set(r.handle, { ...r.session, files: new Map(), expires: Date.now() + 30 * 60 * 1000 });
  }
  const handle = r.handle || null;
  const sess = handle ? nasSessions.get(handle) : null;
  const items = (r.items || []).map((it) => {
    if (it.isDir || !handle || !sess) return { ...it, handle };
    const url = 'http://127.0.0.1:47821/nasfile/' + handle + '/' + encodeURIComponent(it.name);
    sess.files.set(it.name, it);   // 릴레이가 이 파일명을 찾아 인증·Range와 함께 내려준다 (자막 파일 포함)
    return { ...it, url, handle };
  });
  /* v1.7.1 NAS 같은 이름 자막 짝 연결: movie.mkv ↔ movie.smi/.srt/.ass,
     movie.ko.srt 같은 언어 접미사도 인정하고 한국어 자막을 우선한다. */
  {
    const subs = items.filter((it) => it.isSubtitle && it.url);
    const baseOf = (n) => String(n || '').replace(/\.[^.]+$/, '');
    const subBase = (n) => baseOf(n).replace(/\.(ko|kor|korean|en|eng|english|ja|jpn|zh|chi)$/i, '');
    const extRank = (n) => { const e = (String(n).match(/\.(smi|srt|ass|ssa|vtt|lrc)$/i) || [])[1] || ''; return ['smi','srt','ass','ssa','vtt','lrc'].indexOf(e.toLowerCase()); };
    items.forEach((it) => {
      if (it.isDir || it.isSubtitle || !it.url) return;
      const cands = subs.filter((x) => subBase(x.name).toLowerCase() === baseOf(it.name).toLowerCase());
      if (!cands.length) return;
      cands.sort((a, b) => {
        const score = (x) => (baseOf(x.name).toLowerCase() === baseOf(it.name).toLowerCase() ? 3 : /\.(ko|kor|korean)\./i.test(x.name) ? 2 : 1);
        return (score(b) - score(a)) || (extRank(a.name) - extRank(b.name)) || a.name.localeCompare(b.name, 'ko', { numeric: true });
      });
      it.subtitleUrl = cands[0].url; it.subtitleName = cands[0].name;
    });
    const paired = items.filter((it) => it.subtitleUrl).length;
    if (paired) todaLogLine('[nas] 같은 이름 자막 짝 연결 ' + paired + '개');
  }
  if (sess) nasSessions.set(handle, sess);
  todaLogLine('[nas] ' + (r.label || r.kind) + ' 연결 — 항목 ' + items.length + '개 entry=' + ((sess && sess.entryUrl) || ''));
  return { ok: true, items, label: r.label, handle, kind: r.kind, usedProto: r.usedProto || null, usedPort: r.usedPort != null ? r.usedPort : null };
});

/* v1.5.4 NAS 다운로드: 로컬 릴레이 자기요청을 거치지 않고 세션으로 업스트림에 직접 붙는다.
   재생은 Range 요청으로 되는데 다운로드만 Range 없이 요청해 0%에서 멈추던 경로를
   Range: bytes=0- 로 열고, 첫 바이트 타임아웃·진행 로그·취소를 둔다. */
const nasDownloads = new Map();   // url -> { cancel() }
ipcMain.handle('nas:download-cancel', (_e, url) => {
  const d = nasDownloads.get(String(url || ''));
  if (d) d.cancel();
  return { ok: !!d };
});
ipcMain.handle('nas:download', async (_e, item) => {
  const src = String((item && item.url) || '');
  const rawName = String((item && item.name) || '').trim() || (() => { try { return decodeURIComponent(src.split(/[\\/]/).pop() || 'nas-file'); } catch { return 'nas-file'; } })();
  const safeName = fixKoreanName(rawName).replace(/[<>:\"/\\|?*\x00-\x1f]/g, '_').trim() || 'nas-file';
  if (!src) return { ok: false, error: '다운로드할 NAS 파일 주소가 없어요.' };
  const outDir = path.join(app.getPath('downloads'), 'ToDaPlayer');
  try { fs.mkdirSync(outDir, { recursive: true }); } catch {}
  let dest = path.join(outDir, safeName);
  if (fs.existsSync(dest)) {
    const ext = path.extname(safeName); const stem = ext ? safeName.slice(0, -ext.length) : safeName;
    let n = 1; while (fs.existsSync(dest)) { dest = path.join(outDir, stem + ' (' + n + ')' + ext); n += 1; }
  }
  const part = dest + '.part';
  const dlLog = (m) => { todaLogLine('[nas-download] ' + m); };
  const dlStart = Date.now(); let speedBps = 0; let speedMark = { t: dlStart, bytes: 0 };
  const sendProgress = (received, total, done, error) => {
    const now = Date.now();
    if (now - speedMark.t >= 500) { speedBps = (received - speedMark.bytes) * 1000 / (now - speedMark.t); speedMark = { t: now, bytes: received }; }
    const etaSec = (total && speedBps > 0 && received < total) ? Math.round((total - received) / speedBps) : null;
    if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('nas:download-progress', { url: src, name: safeName, received, total: total || 0, percent: total ? Math.min(100, Math.floor(received * 100 / total)) : null, speedBps: Math.round(speedBps), etaSec, done: !!done, error: error || '' });
  };
  return new Promise((resolve) => {
    let received = 0; let total = Number(item && item.size) || 0; let lastSent = 0; let settled = false; let input = null; let firstByteTimer = null;
    let out = fs.createWriteStream(part, { highWaterMark: 8 * 1024 * 1024 });   // v1.5.6 16KB 기본 버퍼 pause/resume 반복이 웹보다 느린 원인
    const cleanup = () => { nasDownloads.delete(src); if (firstByteTimer) clearTimeout(firstByteTimer); };
    const fail = (msg) => {
      if (settled) return; settled = true; cleanup();
      try { input && input.destroy(); } catch {}
      try { out.destroy(); } catch {}
      try { fs.unlinkSync(part); } catch {}
      dlLog('실패 ' + safeName + ' received=' + received + ' ' + msg);
      sendProgress(received, total, false, msg);
      resolve({ ok: false, error: msg });
    };
    let canceled = false; let parallelActive = false; const activeStreams = new Set();
    nasDownloads.set(src, { cancel: () => { canceled = true; activeStreams.forEach((st) => { try { st.destroy(); } catch {} }); if (!parallelActive) fail('다운로드를 취소했어요.'); } });
    const pipe = (inp) => {
      input = inp;
      firstByteTimer = setTimeout(() => { if (!received) fail('NAS 다운로드가 시작되지 않았어요(30초 무응답). 다시 연결해 주세요.'); }, 30000);
      inp.on('data', (d) => {
        if (!received) { clearTimeout(firstByteTimer); dlLog('첫 바이트 ' + safeName); }
        received += d.length;
        const now = Date.now();
        if (now - lastSent >= 250) { lastSent = now; sendProgress(received, total, false); }
        if (!out.write(d) && out.writableLength > 16 * 1024 * 1024) { inp.pause(); out.once('drain', () => inp.resume()); }   // v1.5.6 큰 버퍼 기준 백프레셔
      });
      inp.on('end', () => out.end());
      inp.on('error', (e) => fail('NAS 다운로드 실패: ' + ((e && e.message) || e)));
      out.on('error', (e) => fail('저장 실패: ' + ((e && e.message) || e)));
      out.on('finish', () => {
        if (settled) return; settled = true; cleanup();
        if (!received) { try { fs.unlinkSync(part); } catch {} const msg = 'NAS에서 받은 데이터가 없어요. 다시 연결해 주세요.'; dlLog('실패 ' + safeName + ' ' + msg); sendProgress(0, total, false, msg); resolve({ ok: false, error: msg }); return; }
        try { fs.renameSync(part, dest); } catch (e) { try { fs.unlinkSync(part); } catch {} sendProgress(received, total, false, e.message); resolve({ ok: false, error: '저장 실패: ' + e.message }); return; }
        sendProgress(received, total || received, true);
        dlLog('완료 ' + dest + ' ' + received + ' bytes');
        resolve({ ok: true, path: dest, outDir, bytes: received });
      });
    };

    /* v1.5.7 NAS 병렬 다운로드: 같은 세션 동시 Range는 DSM이 38바이트 JSON으로 거부(실측),
       워커마다 새로 로그인한 세션으로 병렬하면 단일 0.49MB/s → 1.19MB/s(VM 실측 2.4배).
       32MB 이상 HTTP 계열만 병렬, 실패하면 단일 경로로 폴백한다. */
    const parallelHttp = async (url, makeHeaders) => {
      const { httpRequestStream } = require('./nas');
      const WORKERS = 16; const CHUNK = 2 * 1024 * 1024;   // v1.6.0 실측(VM 릴레이 32MB): 10워커/4MB 2.09→16워커/2MB 2.17→24워커 2.05MB/s. 릴레이 상한 ~2.1, 사용자 PC 직접 연결에서 워커 여유가 속도
      parallelActive = true;
      try { out.destroy(); } catch {}
      const fd = fs.openSync(part, 'w');
      let nextOffset = 0; received = 0;
      const worker = async () => {
        let cachedHeaders = null;   // v1.5.8 청크마다 재로그인하던 것을 워커당 1회로
        for (;;) {
          if (canceled) throw new Error('canceled');
          const off = nextOffset; if (off >= total) return;
          const len = Math.min(CHUNK, total - off); nextOffset += len;
          let lastErr = null;
          for (let attempt = 0; attempt < 2; attempt++) {
            let written = 0;
            try {
              if (!cachedHeaders) cachedHeaders = await makeHeaders();
              const headers = cachedHeaders;
              const up = await httpRequestStream(url, { headers: { ...headers, Range: 'bytes=' + off + '-' + (off + len - 1) }, timeoutMs: 60000, insecure: sessRef.insecure === true });
              if (up.status !== 206) { try { up.stream.resume(); } catch {} throw new Error('HTTP ' + up.status); }
              activeStreams.add(up.stream);
              await new Promise((res2, rej2) => {
                /* v1.6.0 TLS 레코드(~16KB)마다 동기 writeSync가 이벤트루프를 막던 것을
                   워커당 1MB 버퍼로 모아 쓴다(VM 실측 차이는 작지만 Windows 디스크에서 유리). */
                const bufs = []; let buflen = 0;
                const flushBufs = () => { if (!buflen) return; const b = Buffer.concat(bufs, buflen); fs.writeSync(fd, b, 0, b.length, off + written - buflen); bufs.length = 0; buflen = 0; };
                up.stream.on('data', (d) => {
                  written += d.length; received += d.length;
                  bufs.push(d); buflen += d.length;
                  if (buflen >= 1024 * 1024) { try { flushBufs(); } catch (e) { rej2(e); return; } }
                  const now = Date.now();
                  if (now - lastSent >= 250) { lastSent = now; sendProgress(received, total, false); }
                });
                up.stream.on('end', () => { try { flushBufs(); } catch (e) { rej2(e); return; } res2(); });
                up.stream.on('error', rej2);
                up.stream.on('close', () => { if (written < len) rej2(new Error('연결 종료 ' + written + '/' + len)); });
              });
              activeStreams.delete(up.stream);
              if (written !== len) throw new Error('청크 크기 불일치 ' + written + '/' + len);
              lastErr = null; break;
            } catch (e) {
              received -= written; lastErr = e; cachedHeaders = null;   // 실패 시 다음 시도에서 재로그인
              if (canceled) throw e;
            }
          }
          if (lastErr) throw lastErr;
        }
      };
      try {
        await Promise.all(Array.from({ length: WORKERS }, () => worker()));
      } finally {
        parallelActive = false;
        try { fs.closeSync(fd); } catch {}
        if (canceled) { try { fs.unlinkSync(part); } catch {} }
      }
      if (settled) return;
      settled = true; cleanup();
      try { fs.renameSync(part, dest); } catch (e) { sendProgress(received, total, false, e.message); resolve({ ok: false, error: '저장 실패: ' + e.message }); return; }
      sendProgress(total, total, true);
      dlLog('병렬 완료 ' + dest + ' ' + total + ' bytes');
      resolve({ ok: true, path: dest, outDir, bytes: total });
    };
    let sessRef = null;
    sendProgress(0, total, false);
    dlLog('시작 ' + safeName + ' total=' + (total || '?') + ' src=' + src.slice(0, 80));
    const m = /^http:\/\/127\.0\.0\.1:47821\/nasfile\/([^/]+)\/(.+)$/.exec(src);
    if (m) {
      const sess = nasSessionTouch(m[1]);
      let name = ''; try { name = decodeURIComponent(m[2]); } catch { name = m[2]; }
      const info = sess && sess.files && sess.files.get(name);
      if (!sess || !info) { fail('NAS 세션이 만료됐어요. 왼쪽 NAS에서 다시 연결해 주세요.'); return; }
      if (info.size && !total) total = info.size;
      sessRef = sess;
      const { httpRequestStream, httpRequest, FtpClient, sftpOpenStream } = require('./nas');
      const openHttp = (url, headers, makeHeaders) => {
        if (makeHeaders && total >= 32 * 1024 * 1024) {
          dlLog('병렬 다운로드 시작 workers=16 chunk=2MB total=' + total + ' entry=' + (sess.entryUrl || ''));
          parallelHttp(url, makeHeaders).catch((e) => {
            if (canceled) { fail('다운로드를 취소했어요.'); return; }
            if (settled) return;
            dlLog('병렬 실패 → 단일 폴백: ' + ((e && e.message) || e));
            received = 0; out = fs.createWriteStream(part, { highWaterMark: 8 * 1024 * 1024 });
            openHttpSingle(url, headers);
          });
          return;
        }
        openHttpSingle(url, headers);
      };
      const openHttpSingle = (url, headers) => httpRequestStream(url, { headers: { ...headers, Range: 'bytes=0-' }, timeoutMs: 60000, insecure: sess.insecure === true }).then((up) => {
        dlLog('업스트림 ' + sess.kind + ' status=' + up.status + ' ctype=' + (up.headers['content-type'] || '') + ' clen=' + (up.headers['content-length'] || '') + ' crange=' + (up.headers['content-range'] || ''));
        if (up.status !== 200 && up.status !== 206) { up.stream.resume(); fail('NAS 다운로드 실패: HTTP ' + up.status); return; }
        if (String(up.headers['content-type'] || '').includes('application/json')) { let b = ''; up.stream.on('data', (d) => { if (b.length < 400) b += d; }); up.stream.on('end', () => fail('NAS가 다운로드를 거부했어요: ' + b.slice(0, 200))); return; }
        const cr = /\/(\d+)\s*$/.exec(up.headers['content-range'] || '');
        if (cr) total = Number(cr[1]);
        else if (Number(up.headers['content-length'])) total = Number(up.headers['content-length']);
        pipe(up.stream);
      }).catch((e) => fail('NAS 다운로드 실패: ' + ((e && e.message) || e)));
      if (sess.kind === 'quickconnect') {
        /* v1.8.2 DSM 로그인 세션은 FileStation.Download + _sid, 공유 링크는 기존 FolderSharing.Download */
        const q = sess.dsmSid
          ? new URLSearchParams({ api: 'SYNO.FileStation.Download', version: '2', method: 'download', path: JSON.stringify([info.path]), mode: 'download', _sid: sess.dsmSid })
          : new URLSearchParams({ api: 'SYNO.FolderSharing.Download', version: '2', method: 'download', mode: '"download"', _sharing_id: JSON.stringify(sess.linkId), path: JSON.stringify([info.path]) });
        const freshHeaders = async () => {
          if (sess.dsmSid) {
            /* 병렬 워커마다 DSM 재로그인해 새 sid 쿠키로 받는다. 재로그인이 안 되면
               병렬이 실패해 기존 단일 경로(_sid 파라미터)로 폴백한다. */
            if (!sess.dsmUser) throw new Error('DSM 재로그인 정보 없음');
            const dsmBody = new URLSearchParams({ api: 'SYNO.API.Auth', version: '3', method: 'login', account: sess.dsmUser, passwd: sess.dsmPass || '', session: 'FileStation', format: 'sid' }).toString();
            const dlr = await httpRequest(sess.entryUrl, { method: 'POST', headers: { 'User-Agent': 'ToDaPlayer/1.8.3', 'Content-Type': 'application/x-www-form-urlencoded' }, body: dsmBody, timeoutMs: 15000, insecure: sess.insecure === true });
            let dsid = '';
            try { const dj = JSON.parse(dlr.body); if (dj.success && dj.data && dj.data.sid) dsid = dj.data.sid; } catch {}
            if (!dsid) throw new Error('DSM 재로그인 실패');
            return { 'User-Agent': 'ToDaPlayer/1.8.3', Cookie: 'id=' + dsid };
          }
          const body = new URLSearchParams({ api: 'SYNO.Core.Sharing.Login', version: '1', method: 'login', sharing_id: JSON.stringify(sess.linkId), password: JSON.stringify('') }).toString();
          const lr = await httpRequest(sess.entryUrl, { method: 'POST', headers: { 'User-Agent': 'ToDaPlayer/1.6.0', 'Content-Type': 'application/x-www-form-urlencoded' }, body, timeoutMs: 15000, insecure: sess.insecure === true });
          let cookie = '';
          try { const j = JSON.parse(lr.body); if (j.data && j.data.sharing_sid) cookie = 'sharing_sid=' + j.data.sharing_sid; } catch {}
          const setc = lr.headers['set-cookie'] || [];
          const sc = (Array.isArray(setc) ? setc : [setc]).map((c) => String(c).split(';')[0]).filter((c) => /sharing/i.test(c)).join('; ');
          if (sc) cookie = sc;
          if (!cookie) throw new Error('재로그인 쿠키 없음');
          return { 'User-Agent': 'ToDaPlayer/1.6.0', Cookie: cookie };
        };
        openHttp(sess.entryUrl + '?' + q.toString(), { ...(sess.headers || {}) }, freshHeaders);
      } else if (sess.kind === 'webdav') {
        openHttp(info.url, { ...(sess.headers || {}) }, async () => ({ ...(sess.headers || {}) }));
      } else if (sess.kind === 'ftp' || sess.kind === 'ftps') {
        const c = new FtpClient();
        c.connect(sess.cfg.host, sess.cfg.port, sess.cfg.user, sess.cfg.pass, sess.cfg.secureMode, 12000).then(async () => {
          if (sess.cfg.secureMode === 'explicit') await c.secure();
          await c.login(sess.cfg.user, sess.cfg.pass);
          const stream = await c.retrStream(info.path, 0);
          stream.on('close', () => { try { c.quit(); } catch {} });
          pipe(stream);
        }).catch((e) => { c.quit(); fail('NAS 다운로드 실패: ' + ((e && e.message) || e)); });
      } else if (sess.kind === 'sftp') {
        sftpOpenStream(sess.cfg, info.path, 0, null).then((stream) => pipe(stream))
          .catch((e) => fail('NAS 다운로드 실패: ' + ((e && e.message) || e)));
      } else fail('이 NAS 방식은 다운로드를 지원하지 않아요.');
    } else if (/^https?:\/\//i.test(src)) {
      fail('이 NAS 주소는 직접 다운로드할 수 없어요. NAS 아코디언에서 다시 연결해 주세요.');
    } else {
      try { const st = fs.statSync(src); if (!total) total = st.size; } catch (e) { fail('NAS 파일을 열 수 없어요: ' + e.message); return; }
      pipe(fs.createReadStream(src));
    }
  });
});
ipcMain.handle('app:openExternal', async (_e, url) => { if (/^https?:\/\//.test(url)) await shell.openExternal(url); return true; });
ipcMain.handle('nas:open', (_e, url) => { settings.nasUrl = aiCtx.stripUrlUserinfo(url); saveState(); return playFile(url); });

/* ============ v1.3.3 [패치1] 유튜브 조회 — 토렌트다이아 구조 ============
   · 캐시: 동일 검색어는 TTL(10분) 안에서 재요청 없이 즉시 반환(수동 새로고침 시 우회)
   · 첫 배치 즉시 반환 + sessionId 발급 → 스크롤 하단 도달 시 youtube:searchMore로 점진 수집
   · yt-dlp 폴백에도 동일 UA 고정 + 20초 타임아웃 → '조회 중...' 영구 멈춤 원천 차단 */
const YT_SEARCH_TTL = 10 * 60 * 1000;
const ytSearchCache = new Map();   // query(소문자) → { ts, items, sessionId }
const ytSessions = new Map();     // sessionId → { context, seen:Set, pages, ts }
const ytMapItem = (it) => ({ id: it.videoId, title: it.title, channel: '', duration: '', thumb: 'https://i.ytimg.com/vi/' + it.videoId + '/mqdefault.jpg', url: 'https://www.youtube.com/watch?v=' + it.videoId });
function ytPruneStores() {
  const now = Date.now();
  for (const [k, v] of ytSearchCache) if (now - v.ts > YT_SEARCH_TTL) ytSearchCache.delete(k);
  if (ytSessions.size > 12) {
    const oldest = [...ytSessions.entries()].sort((a, b) => a[1].ts - b[1].ts)[0];
    if (oldest && now - oldest[1].ts > YT_SEARCH_TTL) ytSessions.delete(oldest[0]);
  }
}
ipcMain.handle('youtube:search', async (_e, query, opts) => {
  const q = String(query || '').trim();
  if (!q) return { ok: false, error: '검색어를 입력하세요.' };
  const refresh = !!(opts && opts.refresh);          // 수동 새로고침 시 캐시 우회
  ytPruneStores();
  const key = q.toLowerCase();
  const hit = ytSearchCache.get(key);
  if (!refresh && hit && Date.now() - hit.ts < YT_SEARCH_TTL && ytSessions.has(hit.sessionId)) {
    return { ok: true, cached: true, sessionId: hit.sessionId, items: hit.items };   // 캐시 히트: 네트워크 재요청 없음
  }
  try {
    const first = await searchFirstPage(q, {});      // 첫 배치 즉시 수집(UA 통일·타임아웃 내장)
    const sessionId = 'yts-' + Date.now().toString(36) + '-' + Math.random().toString(36).slice(2, 8);
    ytSessions.set(sessionId, { context: first.context, seen: new Set(first.items.map((i) => i.videoId)), ts: Date.now() });
    const items = first.items.map(ytMapItem);
    ytSearchCache.set(key, { ts: Date.now(), items, sessionId });
    return { ok: true, sessionId, items };
  } catch (e) {
    const reason = (e && e.message) || String(e);
    const exe = ytDlpPath();
    if (!exe) return { ok: false, error: '조회 실패: ' + reason };
    return new Promise((resolve) => {
      const args = ['--flat-playlist', '--no-warnings', '--encoding', 'utf-8',
        '--user-agent', YT_USER_AGENT, '--add-header', 'Accept-Language:' + YT_ACCEPT_LANGUAGE,   // v1.3.3: UA 통일
        '--print', '%(id)s\t%(title)s\t%(channel)s\t%(duration_string)s', 'ytsearch50:' + q];
      const proc = spawn(exe, args, { windowsHide: true, env: { ...process.env, PYTHONIOENCODING: 'utf-8' } });
      let out = '', errT = '', settled = false;
      const finish = (v) => { if (!settled) { settled = true; clearTimeout(timer); resolve(v); } };
      const timer = setTimeout(() => { try { proc.kill(); } catch {} finish({ ok: false, error: '조회 시간 초과(20초). 잠시 후 새로고침으로 다시 시도해 주세요.' }); }, 20000);
      proc.stdout.setEncoding('utf8'); proc.stdout.on('data', (d) => out += d);
      proc.stderr.setEncoding('utf8'); proc.stderr.on('data', (d) => errT += d);
      proc.on('error', () => finish({ ok: false, error: 'yt-dlp 실행 실패: ' + reason }));
      proc.on('exit', () => {
        const items = out.trim().split('\n').filter(Boolean).map((line) => { const p = line.split('\t'); return p[0] ? ytMapItem({ videoId: p[0], title: p[1] || '' }) : null; }).filter(Boolean);
        finish(items.length ? { ok: true, sessionId: null, items } : { ok: false, error: '검색 결과가 없어요. ' + (errT.trim().split('\n').pop() || reason).slice(0, 140) });
      });
    });
  }
});
// v1.3.3 [패치1] 스크롤 점진 수집 — 세션의 continuation으로 다음 1페이지만 수집해 반환
ipcMain.handle('youtube:searchMore', async (_e, sessionId) => {
  const s = ytSessions.get(sessionId);
  if (!s) return { ok: false, done: true, error: '조회 세션이 만료됐어요. 다시 검색해 주세요.' };
  if (!s.context) return { ok: true, items: [], done: true };
  try {
    const r = await fetchNextPage(s.context, {});
    s.context = r.context;
    const fresh = (r.items || []).filter((it) => !s.seen.has(it.videoId));   // 중복 videoId 제거
    fresh.forEach((it) => s.seen.add(it.videoId));
    return { ok: true, items: fresh.map(ytMapItem), done: !!r.done && !fresh.length };
  } catch (e) { return { ok: false, error: '추가 수집 실패: ' + ((e && e.message) || e) }; }
});
ipcMain.on('player:hideVideo', () => { if (videoWindow) videoWindow.hide(); if (subtitleWindow) subtitleWindow.hide(); if (nativeChild && user32) { try { user32.ShowWindow(nativeChild, 0); } catch {} } mpvCommand(['set_property', 'pause', true]); });
// 캐스트 종료 후 숨겼던 네이티브 영상창 복원(재생 재개는 렌더러가 지시)
ipcMain.on('player:showVideo', () => {
  if (videoWindow) videoWindow.showInactive();
  if (nativeChild && user32) { try { user32.ShowWindow(nativeChild, 5); } catch {} }
  positionVideoWindow();
});
ipcMain.handle('link:resolve', async (_e, url) => {
  if (/buzzheavier\.com\/[\w-]+/.test(url || '')) {
    try {
      const page = await (await fetch(url)).text();
      const m = page.match(/href="([^"]*\/download[^"]*)"/i) || page.match(/(https?:\/\/[^"' ]+\.(?:mkv|mp4|avi|mov|webm)[^"' ]*)/i);
      if (m) return { ok: true, url: new URL(m[1], url).href };
      return { ok: true, url: url.replace(/\/?$/, '') + '/download' };
    } catch { return { ok: true, url: url.replace(/\/?$/, '') + '/download' }; }
  }
  const exe = ytDlpPath();
  if (!exe || !/^https?:\/\//.test(url || '')) return { ok: false };
  return new Promise((resolve) => {
    const proc = spawn(exe, ['--no-playlist','--no-warnings','-g','-f','best[height<=2160]/best', '--user-agent', YT_USER_AGENT, '--add-header', 'Accept-Language:' + YT_ACCEPT_LANGUAGE, url], { windowsHide: true });   // v1.3.3 [패치1] UA 통일
    let out = '';
    const timer = setTimeout(() => { try { proc.kill(); } catch {} resolve({ ok: false }); }, 30000);
    proc.stdout.on('data', (d) => out += d);
    proc.on('error', () => { clearTimeout(timer); resolve({ ok: false }); });
    proc.on('close', (code) => {
      clearTimeout(timer);
      const lines = out.trim().split(/\r?\n/).filter((x) => /^https?:\/\//.test(x));
      resolve(code === 0 && lines.length ? { ok: true, url: lines[0] } : { ok: false });
    });
  });
});

/* v1.9.3 가사 자동 찾기: 같은 이름·내장 가사가 없을 때 LRCLIB(무료 공개 가사 DB)에서
   아티스트+곡명으로 동기 가사(syncedLyrics)를 먼저, 없으면 일반 가사를 가져온다.
   개인 키 불필요. 실패하면 조용히 빈 결과(재생 방해 없음). */
function parseLrcCues(text) {
  const cues = [];
  const _off = (String(text || '').match(/\[offset:\s*([+-]?\d+)\]/i) || [])[1];
  const offSec = _off ? Number(_off) / 1000 : 0;   // 가사 싱크 오프셋 보정
  for (const line of String(text || '').split(/\r?\n/)) {
    const stamps = [...line.matchAll(/\[(\d+):(\d+(?:\.\d+)?)\]/g)];
    const txt = line.replace(/\[[^\]]*\]/g, '').trim();
    if (!txt) continue;
    if (stamps.length) for (const m of stamps) cues.push({ start: Math.max(0, +m[1] * 60 + +m[2] + offSec), end: 0, text: txt });
    else cues.push({ start: cues.length * 4, end: 0, text: txt });
  }
  cues.sort((a, b) => a.start - b.start);
  cues.forEach((c, i) => { c.end = cues[i + 1] ? Math.max(c.start + 0.5, cues[i + 1].start) : c.start + 4; });
  return cues;
}
ipcMain.handle('lyrics:find', async (_e, payload) => {
  try {
    const artist0 = String((payload && payload.artist) || '').trim();
    const title0 = String((payload && payload.title) || '').trim();
    const duration = Number(payload && payload.duration) || 0;
    if (!title0) return { ok: false, cues: [] };
    const headers = { 'User-Agent': 'ToDaPlayer/1.9.6 (https://github.com/ldw0403-netizen/ToDa-Player)' };
    // 제목 정리: (feat. ..), [OST], - Remaster 등 검색을 방해하는 꼬리 제거
    const clean = (s) => String(s || '')
      .replace(/\((?:feat\.?|featuring|with)[^)]*\)/gi, '')
      .replace(/\[[^\]]*\]/g, '')
      .replace(/\s*-\s*(remaster(?:ed)?|live|acoustic|instrumental|inst\.?|mr|karaoke|ost|original soundtrack).*$/i, '')
      .replace(/\s+/g, ' ').trim();
    const norm = (s) => clean(s).toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');
    const title = clean(title0) || title0;
    const artist = clean(artist0.split(/[,/&]| feat\.? /i)[0]) || artist0;
    const score = (x) => {
      if (!x || !(x.syncedLyrics || x.plainLyrics)) return -1;
      let s = x.syncedLyrics ? 40 : 10;
      const nt = norm(x.trackName), na = norm(x.artistName);
      if (nt && nt === norm(title)) s += 40; else if (nt && (nt.includes(norm(title)) || norm(title).includes(nt))) s += 22;
      if (artist && na && na === norm(artist)) s += 30; else if (artist && na && (na.includes(norm(artist)) || norm(artist).includes(na))) s += 15;
      if (duration > 0 && x.duration > 0) { const d = Math.abs(x.duration - duration); s += d <= 3 ? 25 : d <= 8 ? 12 : d > 30 ? -25 : 0; }
      return s;
    };
    const candidates = [];
    const getJson = async (u) => { try { const r = await fetch(u, { headers, signal: AbortSignal.timeout(8000) }); return r.ok ? await r.json().catch(() => null) : null; } catch { return null; } };
    if (artist) {
      const u = 'https://lrclib.net/api/get?artist_name=' + encodeURIComponent(artist) + '&track_name=' + encodeURIComponent(title)
        + (duration > 0 ? '&duration=' + Math.round(duration) : '');
      const it = await getJson(u); if (it) candidates.push(it);
    }
    if (!candidates.some((x) => score(x) >= 90)) {
      const queries = [...new Set([[artist, title].filter(Boolean).join(' '), title, [artist0, title0].filter(Boolean).join(' ')].filter(Boolean))];
      for (const q of queries) {
        const arr = await getJson('https://lrclib.net/api/search?q=' + encodeURIComponent(q));
        if (Array.isArray(arr)) candidates.push(...arr.slice(0, 20));
        if (candidates.some((x) => score(x) >= 90)) break;
      }
    }
    candidates.sort((a, b) => score(b) - score(a));
    const item = candidates.find((x) => score(x) > 0) || null;
    if (!item) return { ok: false, cues: [] };
    const cues = parseLrcCues(item.syncedLyrics || item.plainLyrics || '');
    return { ok: cues.length > 0, cues, synced: !!item.syncedLyrics, artist: item.artistName || artist, title: item.trackName || title };
  } catch (err) { return { ok: false, cues: [], error: String(err && err.message || err) }; }
});

/* 다운로드 파일명 한글 깨짐 방지: UTF-8이 latin1/cp949로 잘못 읽힌 이름 복원 + NFC 정규화 */
function fixKoreanName(name) {
  let n = String(name || '');
  try {
    if (/[\u00c3\u00ea\u00ed\ufffd]/.test(n) && !/[\uac00-\ud7a3]/.test(n)) {
      const repaired = Buffer.from(n, 'latin1').toString('utf8');
      if (/[\uac00-\ud7a3]/.test(repaired) && !repaired.includes('\ufffd')) n = repaired;
    }
  } catch {}
  return n.normalize('NFC');
}

ipcMain.handle('youtube:download', async (_e, url) => {
  if (!/^https?:\/\//.test(url || '')) return { ok: false, error: '링크를 입력하세요.' };
  const exe = ytDlpPath();
  if (!exe) return { ok: false, error: 'yt-dlp 엔진이 없어요.' };
  const outDir = path.join(app.getPath('downloads'), 'ToDaPlayer');
  fs.mkdirSync(outDir, { recursive: true });
  sendEvent({ type: 'youtube', message: '다운로드 시작: ' + outDir });
  // v1.9.3 재빌드: 진행률을 렌더러 상단 바에도 보낸다(왼쪽 로그만으로는 됐는지 알 수 없었음)
  const sendDl = (d) => { if (mainWindow && !mainWindow.isDestroyed()) mainWindow.webContents.send('youtube:download-progress', Object.assign({ outDir }, d)); };
  sendDl({ percent: null, message: '다운로드 준비 중…' });
  const attempts = [
    ['-f', 'bestvideo[height<=2160][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=2160]+bestaudio/best[height<=2160]/best', '--merge-output-format', 'mp4'],
    ['-f', 'best[height<=1080][vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]'],
    ['-f', 'best[vcodec!=none][acodec!=none]/best']
  ];
  const run = (i) => {
    const args = ['--no-playlist', '--newline', '--no-warnings', '--encoding', 'utf-8', '--ffmpeg-location', path.dirname(ffmpegPath()),
      '--user-agent', YT_USER_AGENT, '--add-header', 'Accept-Language:' + YT_ACCEPT_LANGUAGE,   // v1.3.3 [패치1] UA 통일
      '-o', path.join(outDir, '%(title)s.%(ext)s'), ...attempts[i], url];
    const proc = spawn(exe, args, { windowsHide: true, env: { ...process.env, PYTHONUTF8: '1', PYTHONIOENCODING: 'utf-8' } });
    let errTail = ''; let outBuf = ''; let dlName = '';
    proc.stdout.on('data', (d) => {
      sendEvent({ type: 'youtube', message: String(d).trim().split('\n').pop().slice(0, 200) });
      outBuf += String(d);
      const lines = outBuf.split(/\r?\n|\r/); outBuf = lines.pop() || '';
      for (const line of lines) {
        const dest = line.match(/\[download\] Destination: (.+)$/) || line.match(/\[Merger\] Merging formats into "(.+)"$/);
        if (dest) { dlName = fixKoreanName(path.basename(dest[1].trim())); sendDl({ percent: null, name: dlName, message: '다운로드 중: ' + dlName }); continue; }
        const m = line.match(/\[download\]\s+([\d.]+)% of ~?\s*([\d.]+\s*\w+) at\s+([\d.]+\s*\w+\/s)(?: ETA (\S+))?/);
        if (m) sendDl({ percent: Math.min(100, parseFloat(m[1])), name: dlName, size: m[2].replace(/\s+/g, ''), speed: m[3].replace(/\s+/g, ''), eta: m[4] || '' });
        else if (/\[download\] 100%/.test(line)) sendDl({ percent: 100, name: dlName, message: '마무리 중…' });
      }
    });
    proc.stderr.on('data', (d) => {
      errTail = (errTail + String(d)).slice(-600);
      try { fs.appendFileSync(logFilePath(), '[yt-dlp] ' + String(d)); } catch {}
    });
    proc.on('error', (e) => { sendEvent({ type: 'youtube', message: '다운로드 실행 실패: ' + e.message }); sendDl({ error: '다운로드 실행 실패: ' + e.message }); });
    proc.on('exit', (code) => {
      if (code === 0) { sendEvent({ type: 'youtube', message: '다운로드 완료: ' + outDir }); sendDl({ percent: 100, done: true, name: dlName, message: '다운로드 완료' + (dlName ? ': ' + dlName : '') }); }
      else if (i + 1 < attempts.length) { sendEvent({ type: 'youtube', message: '다른 형식으로 다시 시도해요…' }); sendDl({ percent: null, message: '다른 형식으로 다시 시도해요…' }); run(i + 1); }
      else { const msg = '다운로드 실패: ' + (errTail.trim().split('\n').pop() || ('코드 ' + code)).slice(0, 220); sendEvent({ type: 'youtube', message: msg }); sendDl({ error: msg }); }
    });
  };
  run(0);
  return { ok: true, outDir };
});

/* v1.6.9 자막 저장 위치 개별 설정: Whisper/AI 번역/OpenSubtitles가 각자
   폴더를 가진다. 비어 있으면 앱 내부 저장소(userData)가 기본 위치다. */
const SAVE_DIR_KEYS = { whisper: 'whisperSaveDir', ai: 'aiSaveDir', opensub: 'opensubSaveDir' };
const SAVE_DIR_LABELS = { whisper: 'Whisper 생성 자막', ai: 'AI 번역 자막', opensub: 'OpenSubtitles 자막' };
function subtitleSaveDir(kind) {
  const key = SAVE_DIR_KEYS[kind];
  const configured = key ? String(settings[key] || '').trim() : '';
  const dir = configured || app.getPath('userData');
  try { fs.mkdirSync(dir, { recursive: true }); return dir; }
  catch (e) {
    todaLogLine('[subtitle] 저장 폴더를 만들지 못해 기본 위치 사용 kind=' + kind + ' dir=' + dir + ' ' + (e && e.message || e));
    const fallback = app.getPath('userData');
    try { fs.mkdirSync(fallback, { recursive: true }); } catch {}
    return fallback;
  }
}
function subtitleSaveDirs() {
  return { whisper: subtitleSaveDir('whisper'), ai: subtitleSaveDir('ai'), opensub: subtitleSaveDir('opensub'),
    configured: { whisper: settings.whisperSaveDir || '', ai: settings.aiSaveDir || '', opensub: settings.opensubSaveDir || '' } };
}
ipcMain.handle('subtitle:pickSaveFolder', async (_e, kind) => {
  const key = SAVE_DIR_KEYS[kind];
  if (!key) return { ok: false, error: '알 수 없는 저장 위치예요.' };
  const current = subtitleSaveDir(kind);
  const r = await dialog.showOpenDialog(mainWindow, {
    title: SAVE_DIR_LABELS[kind] + ' 저장 폴더를 선택하세요',
    properties: ['openDirectory', 'createDirectory'],
    defaultPath: current
  });
  if (r.canceled || !r.filePaths || !r.filePaths.length) return { ok: false, canceled: true, dir: current, saveDirs: subtitleSaveDirs() };
  settings[key] = r.filePaths[0]; saveState();
  todaLogLine('[subtitle] 저장 위치 변경 kind=' + kind + ' dir=' + settings[key]);
  return { ok: true, dir: settings[key], saveDirs: subtitleSaveDirs() };
});
ipcMain.handle('subtitle:resetSaveFolder', (_e, kind) => {
  const key = SAVE_DIR_KEYS[kind];
  if (!key) return { ok: false, error: '알 수 없는 저장 위치예요.' };
  settings[key] = ''; saveState();
  return { ok: true, dir: subtitleSaveDir(kind), saveDirs: subtitleSaveDirs() };
});

/* 자막 싱크 자동수정: 로컬 영상의 오디오를 ffmpeg로 16kHz mono PCM으로
   뽑아 에너지 VAD 음성 구간을 만들고, 현재 자막 타이밍과 비교해 전체
   오프셋+드리프트를 추정한다. Whisper 모델 없이 동작한다.
   신뢰도가 낮으면 적용하지 않고 사유를 돌려준다. 원본 자막은 덮어쓰지
   않고 영상 옆에 <이름>.syncfix.srt 새 파일로 저장한다(쓰기 불가 시
   AI 자막 저장 폴더로 폴백). */
let subtitleSyncFixRunning = false;
ipcMain.handle('ai:subtitleSyncFix', async (e, payload) => {
  const file = String((payload && payload.file) || '');
  const cues = Array.isArray(payload && payload.cues) ? payload.cues.slice(0, 20000) : [];
  const sendProgress = (percent, message) => {
    try { e.sender.send('ai:subtitleProgress', { kind: 'syncfix', percent: Math.max(0, Math.min(100, Math.round(percent))), message }); } catch {}
  };
  if (subtitleSyncFixRunning) return { ok: false, error: '자막 싱크 자동수정이 이미 진행 중이에요. 끝날 때까지 기다려 주세요.' };
  if (!file) return { ok: false, error: '재생 중인 영상이 없어요. 먼저 로컬 영상을 재생해 주세요.' };
  if (/^youtube:/i.test(file)) return { ok: false, error: '유튜브 영상은 자막 싱크 자동수정을 쓸 수 없어요. 로컬 파일로 받아서 재생해 주세요.' };
  if (/127\.0\.0\.1:47821\/nasfile\//.test(file) || /^(smb|ftp|ftps|webdav):/i.test(file)) return { ok: false, error: 'NAS 직접 재생에서는 자막 싱크 자동수정을 쓸 수 없어요. NAS에서 다운로드한 뒤 로컬 파일로 재생해 주세요.' };
  if (/^https?:\/\//i.test(file)) return { ok: false, error: 'URL 스트림은 자막 싱크 자동수정을 쓸 수 없어요. 로컬 파일로 재생해 주세요.' };
  let stat = null;
  try { stat = fs.statSync(file); } catch {}
  if (!stat || !stat.isFile()) return { ok: false, error: '로컬 영상 파일을 찾을 수 없어요: ' + file };
  if (cues.length < 8) return { ok: false, error: '현재 자막이 없거나 너무 적어요(' + cues.length + '줄). 자막을 먼저 연결해 주세요.' };

  subtitleSyncFixRunning = true;
  try {
    sendProgress(2, '자막 싱크 자동수정 준비 중… 2%');
    // 전체 길이(진행률 분모)
    let duration = 0;
    await new Promise((resolve) => {
      const proc = spawn(resolveBinaryPath('ffprobe'),
        ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', file], { windowsHide: true });
      let out = '';
      const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} resolve(); }, 30000);
      proc.stdout.on('data', (d) => out += d);
      proc.on('error', () => { clearTimeout(killer); resolve(); });
      proc.on('close', () => { clearTimeout(killer); duration = parseFloat(String(out).trim()) || 0; resolve(); });
    });

    // 다채널(5.1 등)이면 센터(대사) 채널만 뽑아 VAD한다. 전체 믹스는
    // 음악·효과음이 대사를 덮어 신뢰도가 기준 아래로 떨어졌다(실기기 41%).
    let audioChannels = 0, audioLayout = '';
    await new Promise((resolve) => {
      const proc = spawn(resolveBinaryPath('ffprobe'),
        ['-v', 'error', '-select_streams', 'a:0', '-show_entries', 'stream=channels,channel_layout', '-of', 'csv=p=0', file], { windowsHide: true });
      let out = '';
      const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} resolve(); }, 30000);
      proc.stdout.on('data', (d) => out += d);
      proc.on('error', () => { clearTimeout(killer); resolve(); });
      proc.on('close', () => { clearTimeout(killer);
        const parts = String(out).trim().split(',');
        audioChannels = parseInt(parts[0], 10) || 0; audioLayout = parts[1] || '';
        resolve(); });
    });
    const useCenter = audioChannels >= 3;
    if (useCenter) todaLogLine('[syncfix] 다채널 ' + audioChannels + 'ch ' + audioLayout + ' -> 센터(대사) 채널만 분석');
    const extractPcm = (audioTrack) => new Promise((resolve) => {
      const args = ['-hide_banner', '-loglevel', 'error', '-nostats', '-i', file];
      if (audioTrack != null && Number.isInteger(audioTrack) && audioTrack >= 0) args.push('-map', '0:a:' + audioTrack);
      const af = (useCenter ? 'pan=mono|c0=c2,' : '') + 'highpass=f=80,lowpass=f=6000';
      args.push('-vn', '-ac', '1', '-ar', '16000', '-af', af, '-f', 's16le', 'pipe:1');
      const proc = spawn(ffmpegPath(), args, { windowsHide: true });
      const collector = subtitleSync.createRmsCollector(16000, subtitleSync.FRAME_SEC);
      let bytes = 0, err = '', settled = false, lastPct = -1;
      const expectedBytes = duration > 0 ? duration * 16000 * 2 : 0;
      const finish = (r) => { if (settled) return; settled = true; clearTimeout(killer); resolve(r); };
      const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish({ code: -1, err: '시간 초과(30분)' }); }, 30 * 60 * 1000);
      proc.stdout.on('data', (d) => {
        bytes += d.length;
        collector.push(d);
        if (expectedBytes > 0) {
          const pct = 5 + Math.min(65, bytes / expectedBytes * 65);
          if (Math.round(pct) !== lastPct) { lastPct = Math.round(pct); sendProgress(pct, '음성 구간 분석 중… ' + Math.round(pct) + '%'); }
        }
      });
      proc.stderr.on('data', (d) => { err = (err + String(d)).slice(-1200); });
      proc.on('error', (err2) => finish({ code: -1, err: String(err2 && err2.message || err2) }));
      proc.on('close', (code) => finish({ code, err, ...collector.finish() }));
    });

    sendProgress(5, '음성 구간 분석 중… 5%');
    let extracted = await extractPcm(payload && payload.audioTrack);
    if ((extracted.code !== 0 || !extracted.rms || !extracted.rms.length) && payload && payload.audioTrack != null) {
      todaLogLine('[syncfix] 오디오 트랙 ' + payload.audioTrack + ' 추출 실패, 기본 트랙으로 재시도');
      extracted = await extractPcm(null);
    }
    if (extracted.code !== 0 || !extracted.rms || !extracted.rms.length) {
      const tail = String(extracted.err || '').trim().split(/\r?\n/).filter(Boolean).pop() || '';
      return { ok: false, error: '오디오를 읽지 못했어요(종료 코드 ' + extracted.code + '). 오디오 트랙이 있는지 확인해 주세요.' + (tail ? ' (' + tail.slice(0, 160) + ')' : '') };
    }

    sendProgress(74, '음성 구간 검출 중… 74%');
    await new Promise((r) => setImmediate(r));
    const speech = subtitleSync.buildSpeechMask(extracted.rms, subtitleSync.FRAME_SEC);
    sendProgress(82, '자막 타이밍과 비교 중… 82%');
    await new Promise((r) => setImmediate(r));
    const result = subtitleSync.estimateSync(cues, speech);
    todaLogLine('[syncfix] file=' + file + ' cues=' + cues.length + ' speechRatio=' + speech.speechRatio.toFixed(3) +
      ' segments=' + speech.segments.length + ' ok=' + result.ok +
      (result.ok || result.confidence != null
        ? ' offsetMid=' + (result.offsetMid || 0).toFixed(2) + ' drift/h=' + (result.driftSecPerHour || 0).toFixed(2) +
          ' confidence=' + Math.round((result.confidence || 0) * 100) + '% score=' + (result.score || 0).toFixed(3)
        : ' reason=' + (result.reason || '')));
    if (!result.ok && !result.needsConfirm) {
      sendProgress(100, '자막 싱크 자동수정 중단: ' + result.reason);
      return { ok: false, error: result.reason, confidence: result.confidence, score: result.score,
        offsetMid: result.offsetMid, driftSecPerHour: result.driftSecPerHour, speechRatio: speech.speechRatio };
    }
    // needsConfirm(신뢰도 35~42%): 후보 자막은 파일로 저장해 두되
    // 현재 재생 적용 여부는 렌더러가 사용자에게 묻는다.

    sendProgress(94, '수정된 자막 저장 중… 94%');
    const corrected = subtitleSync.applySync(cues, result.model);
    const base = path.basename(file).replace(/\.[^.]+$/, '');
    let savePath = path.join(path.dirname(file), base + '.syncfix.srt');
    let savedToFallback = false;
    try {
      fs.writeFileSync(savePath, subtitleSync.cuesToSrt(corrected), 'utf8');
    } catch (writeErr) {
      savedToFallback = true;
      savePath = path.join(subtitleSaveDir('ai'), base + '.syncfix.srt');
      try { fs.writeFileSync(savePath, subtitleSync.cuesToSrt(corrected), 'utf8'); }
      catch (e2) { return { ok: false, error: '수정된 자막을 저장하지 못했어요: ' + String(e2 && e2.message || e2) }; }
      todaLogLine('[syncfix] 영상 폴더 쓰기 실패(' + String(writeErr && writeErr.message || writeErr) + '), 폴백 저장 ' + savePath);
    }
    sendProgress(100, result.needsConfirm ? '자막 싱크 후보 준비 완료 100%' : '자막 싱크 자동수정 완료 100%');
    return {
      ok: !result.needsConfirm, needsConfirm: !!result.needsConfirm,
      error: result.needsConfirm ? result.reason : undefined,
      file: savePath, savedToFallback, cues: corrected,
      offsetStart: result.offsetStart, offsetMid: result.offsetMid, offsetEnd: result.offsetEnd,
      driftPerSec: result.driftPerSec, driftTotalSec: result.driftTotalSec, driftSecPerHour: result.driftSecPerHour,
      usedDrift: result.usedDrift, confidence: result.confidence, score: result.score,
      precision: result.precision, recall: result.recall,
      speechRatio: result.speechRatio, speechSegments: result.speechSegments,
      alreadySynced: Math.abs(result.offsetMid) < 0.15 && Math.abs(result.driftTotalSec) < 0.3
    };
  } finally {
    subtitleSyncFixRunning = false;
  }
});

/* v1.6.9 AI 자막: 번역 모델 10종 실제 API 호출.
   Muse Ember/Spark·GPT·Grok·Zhipu(GLM) = OpenAI 호환 chat/completions,
   Claude = Anthropic messages, Gemini = generateContent,
   Papago/DeepL = 자막 텍스트만 뽑아 번역 후 타임스탬프 재조립.
   키는 개인 API 키만 쓰고 앱에 포함하지 않는다. 크레딧 서버는 제거. */
const AI_PROVIDERS = {
  'muse-ember': { label: 'Muse Ember 1.1 실시간', kind: 'openai', url: 'https://api.meta.ai/v1/chat/completions', model: 'muse-ember-1.1' },
  'muse-spark': { label: 'Muse Spark 1.3 고품질', kind: 'openai', url: 'https://api.meta.ai/v1/chat/completions', model: 'muse-spark-1.3' },
  'gpt': { label: 'GPT', kind: 'openai', url: 'https://api.openai.com/v1/chat/completions', model: 'gpt-4o-mini' },
  'grok': { label: 'Grok', kind: 'openai', url: 'https://api.x.ai/v1/chat/completions', model: 'grok-3-mini' },
  'zhipu': { label: 'Zhipu (GLM)', kind: 'openai', url: 'https://open.bigmodel.cn/api/paas/v4/chat/completions', model: 'glm-4-flash' },
  'claude': { label: 'Claude', kind: 'claude', url: 'https://api.anthropic.com/v1/messages', model: 'claude-sonnet-4-20250514' },
  'gemini': { label: 'Gemini', kind: 'gemini', model: 'gemini-2.5-flash' },
  'papago': { label: '네이버 Papago', kind: 'papago' },
  'deepl': { label: 'DeepL', kind: 'deepl' }
};
const AI_SYSTEM = aiCtx.buildSystemPrompt(null);
function aiHttpError(label, status, data) {
  const msg = (data && (data.error && (data.error.message || data.error.type) || data.message || data.errorMessage)) || JSON.stringify(data || {}).slice(0, 300);
  if (status === 401 || status === 403) return label + ' API 키가 거부됐어요(' + status + '). 키를 확인해 주세요: ' + msg;
  if (status === 429) return label + ' 사용 한도·요금 제한에 걸렸어요(429): ' + msg;
  return label + ' 번역 실패(' + status + '): ' + msg;
}
async function aiFetchJson(url, opts) {
  const res = await fetch(url, { ...(opts || {}), signal: aiAbort ? aiAbort.signal : undefined });
  const data = await res.json().catch(() => ({}));
  return { res, data };
}
function splitSrtChunks(text, maxChars) {
  const blocks = String(text || '').replace(/\r\n/g, '\n').split(/\n\n+/).filter((b) => b.trim());
  const chunks = []; let cur = '';
  for (const b of blocks) {
    if (cur && cur.length + b.length + 2 > maxChars) { chunks.push(cur); cur = b; }
    else cur = cur ? cur + '\n\n' + b : b;
  }
  if (cur) chunks.push(cur);
  return chunks.length ? chunks : [String(text || '')];
}
let aiAbort = null; let aiTranslateRunning = false; // v1.8.3 중단·중복 실행 가드
async function aiTranslateChunk(prov, apiKey, chunk, system) {
  const sys = system || AI_SYSTEM;
  if (prov.kind === 'openai') {
    const { res, data } = await aiFetchJson(prov.url, { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + apiKey },
      body: JSON.stringify({ model: prov.model, messages: [{ role: 'system', content: sys }, { role: 'user', content: chunk }] }) });
    if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
    return data.choices?.[0]?.message?.content || '';
  }
  if (prov.kind === 'claude') {
    const { res, data } = await aiFetchJson(prov.url, { method: 'POST', headers: { 'Content-Type': 'application/json', 'x-api-key': apiKey, 'anthropic-version': '2023-06-01' },
      body: JSON.stringify({ model: prov.model, max_tokens: 8192, system: sys, messages: [{ role: 'user', content: chunk }] }) });
    if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
    return (data.content || []).map((c) => c.text || '').join('');
  }
  if (prov.kind === 'gemini') {
    const url = 'https://generativelanguage.googleapis.com/v1beta/models/' + prov.model + ':generateContent';
    const { res, data } = await aiFetchJson(url, { method: 'POST', headers: { 'Content-Type': 'application/json', 'x-goog-api-key': apiKey },
      body: JSON.stringify({ systemInstruction: { parts: [{ text: sys }] }, contents: [{ parts: [{ text: chunk }] }] }) });
    if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
    return (data.candidates?.[0]?.content?.parts || []).map((c) => c.text || '').join('');
  }
  throw new Error('지원하지 않는 번역 모델이에요.');
}
function parseSrtBlocks(text) {
  const cues = [];
  const re = /(\d+:\d+:\d+[,.]\d+)\s*-->\s*(\d+:\d+:\d+[,.]\d+)[^\n]*\n([\s\S]*?)(?=\n\n|$)/g; let m;
  while ((m = re.exec(String(text || '').replace(/\r\n/g, '\n')))) cues.push({ start: m[1], end: m[2], text: m[3].trim() });
  return cues;
}
async function aiTranslateTexts(prov, apiKey, apiKey2, texts, onProgress) {
  const checkCancel = () => { if (aiAbort && aiAbort.signal.aborted) throw new Error('__AI_CANCELLED__'); };
  if (prov.kind === 'deepl') {
    const host = /:fx$/i.test(apiKey) ? 'https://api-free.deepl.com' : 'https://api.deepl.com';
    const out = [];
    for (let i = 0; i < texts.length; i += 40) { checkCancel();
      const batch = texts.slice(i, i + 40);
      const params = new URLSearchParams(); batch.forEach((t) => params.append('text', t || ' '));
      params.append('target_lang', 'KO');
      const { res, data } = await aiFetchJson(host + '/v2/translate', { method: 'POST', headers: { Authorization: 'DeepL-Auth-Key ' + apiKey, 'Content-Type': 'application/x-www-form-urlencoded' }, body: params.toString() });
      if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
      (data.translations || []).forEach((t) => out.push(t.text || ''));
      if (onProgress) onProgress(Math.min(texts.length, i + batch.length), texts.length);
    }
    return out;
  }
  if (prov.kind === 'papago') {
    const out = [];
    for (const t of texts) { checkCancel();
      if (!t.trim()) { out.push(t); if (onProgress) onProgress(out.length, texts.length); continue; }
      const params = new URLSearchParams({ source: 'auto', target: 'ko', text: t });
      const { res, data } = await aiFetchJson('https://naveropenapi.apigw.ntruss.com/nmt/v1/translation', { method: 'POST',
        headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'X-NCP-APIGW-API-KEY-ID': apiKey, 'X-NCP-APIGW-API-KEY': apiKey2 || '' }, body: params.toString() });
      if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
      out.push(data.message?.result?.translatedText || t);
      if (onProgress) onProgress(out.length, texts.length);
    }
    return out;
  }
  throw new Error('지원하지 않는 번역 모델이에요.');
}
ipcMain.handle('ai:translateCancel', () => { if (aiAbort) aiAbort.abort(); return { ok: true }; });
/* v1.8.3 TMDB 자동 채움: 파일명 파싱 → 검색 → 장르·줄거리·등장인물.
   개인 키만 쓰고 로그에 남기지 않는다. Bearer(JWT) 또는 api_key 둘 다 받는다. */
ipcMain.handle('ai:tmdbFill', async (_e, payload) => {
  const key = String((payload && payload.tmdbKey) || '').trim();
  const parsed = aiCtx.parseMediaFilename((payload && payload.fileName) || '');
  if (!key) return { ok: false, needKey: true, parsed, error: 'TMDB 개인 키를 입력하면 작품 정보를 자동으로 채울 수 있어요. 키 없이 직접 입력해도 돼요.' };
  if (!parsed.title) return { ok: false, parsed, error: '파일명에서 작품명을 찾지 못했어요. 직접 입력해 주세요.' };
  const isBearer = /^eyJ/.test(key) || key.length > 60;
  const headers = { Accept: 'application/json' };
  if (isBearer) headers.Authorization = 'Bearer ' + key;
  const withKey = (url) => isBearer ? url : url + (url.includes('?') ? '&' : '?') + 'api_key=' + encodeURIComponent(key);
  try {
    const q = new URLSearchParams({ query: parsed.title, language: 'ko-KR', include_adult: 'false' });
    if (parsed.year) q.set('year', String(parsed.year));
    let res = await fetch(withKey('https://api.themoviedb.org/3/search/multi?' + q.toString()), { headers });
    let data = await res.json().catch(() => ({}));
    if (!res.ok) return { ok: false, parsed, error: 'TMDB 조회 실패(' + res.status + '). 키를 확인해 주세요.' };
    let hit = (data.results || []).find((r) => r.media_type === 'movie' || r.media_type === 'tv');
    if (!hit && parsed.year) { // 연도 때문에 놓치면 연도 없이 재시도
      q.delete('year');
      res = await fetch(withKey('https://api.themoviedb.org/3/search/multi?' + q.toString()), { headers });
      data = await res.json().catch(() => ({}));
      hit = (data.results || []).find((r) => r.media_type === 'movie' || r.media_type === 'tv');
    }
    if (!hit) return { ok: false, parsed, error: '"' + parsed.title + '" 작품을 TMDB에서 찾지 못했어요. 직접 입력해 주세요.' };
    const kind = hit.media_type;
    const dRes = await fetch(withKey('https://api.themoviedb.org/3/' + kind + '/' + hit.id + '?language=ko-KR&append_to_response=credits'), { headers });
    const det = await dRes.json().catch(() => ({}));
    const title = det.title || det.name || hit.title || hit.name || parsed.title;
    const date = det.release_date || det.first_air_date || hit.release_date || hit.first_air_date || '';
    const year = date ? date.slice(0, 4) : (parsed.year || '');
    const genre = (det.genres || []).map((g) => g.name).filter(Boolean).join(', ');
    const cast = ((det.credits && det.credits.cast) || []).slice(0, 10)
      .map((c) => c.character ? c.name + '(' + c.character + ')' : c.name).filter(Boolean).join(', ');
    return { ok: true, parsed, title, year, genre, synopsis: det.overview || hit.overview || '', characters: cast };
  } catch (err) { return { ok: false, parsed, error: 'TMDB 연결 실패: ' + String(err && err.message || err) }; }
});
ipcMain.handle('ai:translate', async (e, payload) => {
  const { text, model, apiKey, apiKey2, context, options, zhipuEndpoint, currentFile } = payload || {};
  const prov0 = AI_PROVIDERS[model] || AI_PROVIDERS['muse-ember'];
  // v1.8.3 Zhipu 주소 선택(중국 본토/국제 z.ai) — 정적 표는 건드리지 않고 지역 복사본만 교체
  const prov = model === 'zhipu' ? { ...prov0, url: aiCtx.zhipuUrl(zhipuEndpoint) } : prov0;
  if (!text || !String(text).trim()) return { ok: false, error: '번역할 자막 내용이 없어요.' };
  if (!apiKey) return { ok: false, error: prov.label + ' 개인 API 키를 입력해 주세요. 키는 이 PC에만 저장돼요. 키를 넣은 뒤 다시 눌러주세요.' };
  if (prov.kind === 'papago' && !apiKey2) return { ok: false, error: 'Papago는 Client ID와 Client Secret이 둘 다 필요해요.' };
  if (aiTranslateRunning) return { ok: false, error: '이미 번역이 진행 중이에요. 끝나거나 중단한 뒤 다시 눌러주세요.' };
  const sendProgress = (percent, message) => { try { e.sender.send('ai:subtitleProgress', { kind: 'ai', percent: Math.max(0, Math.min(100, Math.round(percent))), message }); } catch {} };
  aiTranslateRunning = true; aiAbort = new AbortController();
  try {
    sendProgress(0, prov.label + ' 번역 준비 중… 0%');
    /* v1.8.3 제외 규칙: 효과음 표기·이미 한국어인 줄·(토글 끔)노래 가사는
       번역하지 않고 원본 그대로 재병합한다. 맥락은 LLM 계열에만 적용. */
    const cues = parseSrtBlocks(text);
    if (!cues.length) return { ok: false, error: 'SRT 자막 형식을 읽지 못했어요.' };
    const opts = { translateLyrics: !options || options.translateLyrics !== false };
    const kinds = cues.map((c) => aiCtx.classifyCue(c.text, opts));
    const todoIdx = cues.map((c, i) => i).filter((i) => kinds[i] === 'translate');
    const keptCount = cues.length - todoIdx.length;
    const resultTexts = cues.map((c) => c.text);
    let missing = 0;
    if (todoIdx.length && (prov.kind === 'papago' || prov.kind === 'deepl')) {
      const translated = await aiTranslateTexts(prov, apiKey, apiKey2,
        todoIdx.map((i) => cues[i].text.replace(/\n/g, ' ')),
        (done, total) => sendProgress(total ? done / total * 95 : 95, prov.label + ' 번역 중… ' + done + '/' + total + '줄 · ' + Math.round(total ? done / total * 95 : 95) + '%'));
      todoIdx.forEach((ci, k) => { if (translated[k] && translated[k].trim()) resultTexts[ci] = translated[k]; else missing++; });
    } else if (todoIdx.length) {
      const system = aiCtx.buildSystemPrompt(aiCtx.isLlmModel(model) ? context : null);
      const blocks = todoIdx.map((i) => (i + 1) + '\n' + cues[i].start + ' --> ' + cues[i].end + '\n' + cues[i].text);
      const chunks = []; let cur = [];
      for (const b of blocks) {
        if (cur.length && cur.join('\n\n').length + b.length > 6000) { chunks.push(cur); cur = []; }
        cur.push(b);
      }
      if (cur.length) chunks.push(cur);
      const byStart = new Map(todoIdx.map((i) => [cues[i].start.replace('.', ','), i]));
      let doneChunks = 0;
      for (const chunkBlocks of chunks) {
        if (aiAbort.signal.aborted) throw new Error('__AI_CANCELLED__');
        sendProgress(doneChunks / chunks.length * 95, prov.label + ' 번역 중… ' + (doneChunks + 1) + '/' + chunks.length + '구간 · ' + Math.round(doneChunks / chunks.length * 95) + '%');
        const resp = await aiTranslateChunk(prov, apiKey, chunkBlocks.join('\n\n'), system);
        const respCues = parseSrtBlocks(resp);
        const chunkIdx = chunkBlocks.map((b) => Number(/^(\d+)/.exec(b)[1]) - 1);
        const used = new Set();
        for (const rc of respCues) {
          const ci = byStart.get(rc.start.replace('.', ','));
          if (ci != null && chunkIdx.includes(ci) && !used.has(ci) && rc.text.trim()) { resultTexts[ci] = rc.text; used.add(ci); }
        }
        // 타임스탬프가 어긋난 응답은 순서로 채우고, 그래도 부족하면 원본 유지+표시
        const rest = chunkIdx.filter((ci) => !used.has(ci));
        const restResp = respCues.filter((rc) => !chunkIdx.some((ci) => cues[ci].start.replace('.', ',') === rc.start.replace('.', ',')));
        rest.forEach((ci, k) => {
          if (restResp[k] && restResp[k].text.trim()) resultTexts[ci] = restResp[k].text;
          else missing++;
        });
        doneChunks++;
        sendProgress(doneChunks / chunks.length * 95, prov.label + ' 번역 중… ' + doneChunks + '/' + chunks.length + '구간 완료 · ' + Math.round(doneChunks / chunks.length * 95) + '%');
      }
    }
    const out = cues.map((c, i) => (i + 1) + '\n' + c.start + ' --> ' + c.end + '\n' + resultTexts[i]).join('\n\n');
    if (!out.trim()) return { ok: false, error: prov.label + ' 응답이 비어 있어요.' };
    sendProgress(98, '번역 자막 저장 중… 98%');
    /* v1.8.3 같은 이름 저장: 재생 파일이 로컬이면 <이름>.ko.srt.
       AI 저장 폴더를 지정했으면 그 폴더, 아니면 영상 옆(실패 시 기본 폴더). */
    let file = path.join(subtitleSaveDir('ai'), 'ai-subtitle-ko.srt');
    const localFile = currentFile && !/^(https?:|youtube:|nasfolder:)/i.test(String(currentFile)) ? String(currentFile) : '';
    if (localFile) {
      const base = path.basename(localFile).replace(/\.[^.]+$/, '');
      const dir = String(settings.aiSaveDir || '').trim() ? subtitleSaveDir('ai') : path.dirname(localFile);
      file = path.join(dir, base + '.ko.srt');
      try { fs.writeFileSync(file, out, 'utf8'); }
      catch { file = path.join(subtitleSaveDir('ai'), base + '.ko.srt'); fs.writeFileSync(file, out, 'utf8'); }
    } else fs.writeFileSync(file, out, 'utf8');
    mpvCommand(['sub-add', file, 'select']);
    const warn = missing ? ' 응답이 부족해 ' + missing + '줄은 원본을 유지했어요.' : '';
    sendProgress(100, 'AI 한국어 번역 완료 · 100%' + warn);
    todaLogLine('[ai] 번역 완료 model=' + model + ' cues=' + cues.length + ' kept=' + keptCount + ' missing=' + missing);
    return { ok: true, file, text: out, kept: keptCount, missing, warning: warn.trim() };
  } catch (err) {
    if ((err && err.message === '__AI_CANCELLED__') || (aiAbort && aiAbort.signal.aborted))
      return { ok: false, cancelled: true, error: '번역을 중단했어요. 부분 결과는 저장하지 않았어요.' };
    return { ok: false, error: String(err && err.message || err) };
  } finally { aiTranslateRunning = false; aiAbort = null; }
});
/* v1.6.9 Whisper: 엔진(whisper-cli.exe+DLL)과 모델(ggml-*.bin)을 따로 찾고
   따로 표시한다. 기존 data/whisper에 ggml-base.bin만 넣어둔 경우도 마이그레이션해 인식.
   다운로드 버튼이 엔진 zip(whisper.cpp 공식 릴리스)과 모델을 받아 같은 폴더에 둔다. */
function whisperDirs() { return [path.join(app.getPath('userData'), 'whisper'), path.join(process.resourcesPath || '', 'engine', 'whisper'), path.join(__dirname, '..', 'engine', 'whisper')]; }
function findWhisperFile(dirs, names, depth) {
  for (const dir of dirs) {
    const walk = (d, dep) => {
      let entries = []; try { entries = fs.readdirSync(d, { withFileTypes: true }); } catch { return null; }
      for (const e of entries) if (e.isFile() && names(e.name)) return path.join(d, e.name);
      if (dep > 0) for (const e of entries) if (e.isDirectory()) { const f = walk(path.join(d, e.name), dep - 1); if (f) return f; }
      return null;
    };
    const found = walk(dir, depth);
    if (found) return found;
  }
  return null;
}
function whisperStatusInfo() {
  const dirs = whisperDirs();
  const engine = findWhisperFile(dirs, (n) => n === 'whisper-cli.exe', 2); // v1.6.9 main.exe는 다른 예제 바이너리라 절대 고르지 않는다
  const model = findWhisperFile(dirs, (n) => /^ggml-.*\.bin$/i.test(n), 2);
  const sizeOf = (f) => { try { return fs.statSync(f).size; } catch { return 0; } };
  const dlls = engine ? (() => { try { return fs.readdirSync(path.dirname(engine)).filter((n) => /\.dll$/i.test(n)); } catch { return []; } })() : [];
  return { engine: engine || null, engineName: engine ? path.basename(engine) : null, engineDir: engine ? path.dirname(engine) : null, dlls, dllCount: dlls.length, model: model || null,
    modelName: model ? path.basename(model) : null, modelSize: model ? sizeOf(model) : 0,
    dir: dirs[0], userData: app.getPath('userData'),
    subtitleFile: path.join(subtitleSaveDir('whisper'), 'whisper-subtitle.srt'), saveDirs: subtitleSaveDirs(),
    modelUrl: 'https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.bin' };
}
ipcMain.handle('ai:whisperStatus', () => whisperStatusInfo());
async function downloadToFile(url, dest, onProgress) {
  const res = await fetch(url, { headers: { 'User-Agent': 'ToDaPlayer v1.8.3' } });
  if (!res.ok || !res.body) throw new Error('다운로드 실패(' + res.status + '): ' + url);
  const total = Number(res.headers.get('content-length') || 0);
  const part = dest + '.part';
  const ws = fs.createWriteStream(part);
  let received = 0;
  const reader = res.body.getReader();
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    received += value.length;
    if (!ws.write(Buffer.from(value))) await new Promise((r) => ws.once('drain', r));
    if (onProgress) onProgress(received, total);
  }
  await new Promise((r) => ws.end(r));
  if (total > 0 && received !== total) { try { fs.unlinkSync(part); } catch {} throw new Error('다운로드가 중간에 끊겼어요(' + received + '/' + total + '바이트). 다시 눌러주세요.'); }
  fs.renameSync(part, dest);
  return received;
}
function whisperCleanExisting(dir) {
  // v1.6.9 강제 다시 받기: 내부 저장소의 기존 엔진·DLL·모델·임시파일을 지운다.
  let removed = [];
  try { for (const name of fs.readdirSync(dir)) {
    if (/^(whisper-cli|main)\.exe$/i.test(name) || /\.dll$/i.test(name) || /^ggml-.*\.bin(\.part)?$/i.test(name) || /^whisper-bin-x64\.zip(\.part)?$/i.test(name) || name === '_engine') {
      fs.rmSync(path.join(dir, name), { recursive: true, force: true }); removed.push(name);
    } } } catch {}
  return removed;
}
async function downloadWhisperEngine(e, force) {
  const dir = path.join(app.getPath('userData'), 'whisper');
  fs.mkdirSync(dir, { recursive: true });
  const send = (msg) => { try { e.sender.send('ai:whisperProgress', { message: msg }); } catch {} };
  try {
    if (force) { const removed = whisperCleanExisting(dir); send('기존 Whisper 파일 삭제: ' + (removed.length ? removed.join(', ') : '없음')); todaLogLine('[whisper] 강제 다시 받기 삭제=' + removed.join(',')); }
    let st = whisperStatusInfo();
    if (!st.engine) {
      send('Whisper 엔진 받는 중…');
      const relRes = await fetch('https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=30', { headers: { 'User-Agent': 'ToDaPlayer v1.8.3', Accept: 'application/vnd.github+json' } });
      if (!relRes.ok) throw new Error('엔진 릴리스 조회 실패(' + relRes.status + ')');
      const releases = await relRes.json();
      let asset = null; let assetTag = '';
      for (const rel of releases) { asset = (rel.assets || []).find((a) => a.name === 'whisper-bin-x64.zip'); if (asset) { assetTag = rel.tag_name || ''; break; } }
      if (!asset) throw new Error('whisper-bin-x64.zip을 릴리스에서 찾지 못했어요.');
      const zip = path.join(dir, 'whisper-bin-x64.zip');
      await downloadToFile(asset.browser_download_url, zip, (r, t) => send('Whisper 엔진 받는 중… ' + (t ? Math.round(r / t * 100) + '%' : Math.round(r / 1048576) + 'MB')));
      send('Whisper 엔진 압축 푸는 중…');
      const extractDir = path.join(dir, '_engine');
      fs.rmSync(extractDir, { recursive: true, force: true }); fs.mkdirSync(extractDir, { recursive: true });
      await new Promise((resolve, reject) => {
        const ps = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', "Expand-Archive -LiteralPath '" + zip.replace(/'/g, "''") + "' -DestinationPath '" + extractDir.replace(/'/g, "''") + "' -Force"], { windowsHide: true });
        let err = ''; ps.stderr.on('data', (d) => { err += d; });
        ps.on('error', reject); ps.on('close', (code) => code === 0 ? resolve() : reject(new Error('압축 해제 실패: ' + err.slice(-200))));
      });
      const exe = findWhisperFile([extractDir], (n) => n === 'whisper-cli.exe', 3);
      if (!exe) throw new Error('압축 안에 whisper-cli.exe가 없어요.');
      // v1.6.9 whisper-cli.exe 하나와 DLL 전부만 복사한다. main.exe·parakeet.exe 등
      // 다른 예제 exe를 섞으면 엉뚱한 엔진이 실행돼 종료 코드 1로 실패했다.
      fs.copyFileSync(exe, path.join(dir, 'whisper-cli.exe'));
      const copiedDll = new Set();
      const copyDll = (d) => { for (const en of fs.readdirSync(d, { withFileTypes: true })) {
        const p = path.join(d, en.name);
        if (en.isDirectory()) copyDll(p);
        else if (/\.dll$/i.test(en.name) && !copiedDll.has(en.name.toLowerCase())) { copiedDll.add(en.name.toLowerCase()); fs.copyFileSync(p, path.join(dir, en.name)); }
      } };
      copyDll(path.dirname(exe)); copyDll(extractDir);
      for (const name of fs.readdirSync(dir)) if (/\.exe$/i.test(name) && name !== 'whisper-cli.exe') { try { fs.unlinkSync(path.join(dir, name)); } catch {} }
      const haveDll = fs.readdirSync(dir).filter((n) => /\.dll$/i.test(n));
      const missingDll = ['whisper.dll', 'ggml.dll'].filter((n) => !haveDll.some((h) => h.toLowerCase() === n));
      if (missingDll.length) throw new Error('엔진 DLL이 빠졌어요: ' + missingDll.join(', ') + ' (받은 DLL ' + haveDll.length + '개). 강제 다시 받기를 눌러주세요.');
      todaLogLine('[whisper] 엔진 복사 whisper-cli.exe + DLL ' + haveDll.length + '개: ' + haveDll.join(','));
      try { fs.writeFileSync(path.join(dir, '.whisper-asset'), assetTag + '|' + asset.name + '|' + (asset.updated_at || '') + '|' + (asset.size || ''), 'utf8'); } catch {}
      fs.rmSync(extractDir, { recursive: true, force: true });
      try { fs.unlinkSync(zip); } catch {}
    }
    st = whisperStatusInfo();
    if (!st.model) {
      send('Whisper 모델 ggml-base.bin 받는 중… (약 148MB)');
      await downloadToFile(st.modelUrl, path.join(dir, 'ggml-base.bin'), (r, t) => send('Whisper 모델 받는 중… ' + (t ? Math.round(r / t * 100) + '%' : Math.round(r / 1048576) + 'MB')));
    }
    const done = whisperStatusInfo();
    if (!done.engine || !done.model) throw new Error('다운로드 후에도 ' + (!done.engine ? '엔진' : '모델') + '을 찾지 못했어요. 폴더: ' + dir);
    if (done.modelSize < 135 * 1048576) throw new Error('모델 파일이 너무 작아요(' + Math.round(done.modelSize / 1048576) + 'MB). 강제 다시 받기를 눌러주세요.');
    send('Whisper 엔진 실행 확인 중…');
    const chk = await new Promise((resolve) => {
      const proc = spawn(done.engine, ['-h'], { windowsHide: true, cwd: done.engineDir || dir });
      let err = ''; const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} resolve({ code: -1, err: '시간 초과' }); }, 20000);
      proc.stderr.on('data', (d) => { err = (err + d).slice(-800); }); proc.stdout.on('data', () => {});
      proc.on('error', (e2) => { clearTimeout(killer); resolve({ code: -1, err: String(e2 && e2.message || e2) }); });
      proc.on('close', (code) => { clearTimeout(killer); resolve({ code, err }); });
    });
    if (chk.code !== 0 && chk.code !== 1) throw new Error('엔진 실행 확인 실패(종료 코드 ' + chk.code + '): ' + (chk.err || '').trim().split(/\r?\n/).filter(Boolean).pop() + ' — DLL이 빠졌거나 백신 차단일 수 있어요. 강제 다시 받기를 눌러보세요.');
    send('Whisper 준비 완료');
    todaLogLine('[whisper] 다운로드 완료 engine=' + done.engine + ' model=' + done.model);
    return { ok: true, ...done };
  } catch (err) {
    send('Whisper 다운로드 실패');
    return { ok: false, error: String(err && err.message || err), ...whisperStatusInfo() };
  }
}
ipcMain.handle('ai:whisperDownload', async (e, force) => downloadWhisperEngine(e, force));
/* v1.9.0 엔진 일괄 업데이트: 정보 화면 버튼 하나로 yt-dlp·FFmpeg·Whisper·mpv를
   확인·다운로드·설치한다. 받은 파일은 userData/engine에 두고 내장본보다 먼저 쓴다.
   mpv는 v1.9.0부터 Windows 패키지에 내장(shinchiro 빌드)하고, 일괄 업데이트로
   최신 빌드를 받아 교체한다(7z 해제는 내장 7za.exe 사용). 맥은 mpv 창 임베드가
   안 돼 FFmpeg 재생을 유지하고 mpv를 내장하지 않는다. 맥 FFmpeg는 아키텍처별
   내장본을 유지한다(외부 빌드가 인텔 전용이라 arm64에서 오히려 나빠진다). */
function runCapture(cmd, args, timeoutMs) {
  return new Promise((resolve) => {
    let out = '', settled = false;
    const finish = (r) => { if (settled) return; settled = true; clearTimeout(killer); resolve(r); };
    let proc;
    try { proc = spawn(cmd, args, { windowsHide: true }); } catch (e) { return resolve({ code: -1, out: '', err: String(e && e.message || e) }); }
    const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish({ code: -1, out, err: '시간 초과' }); }, timeoutMs || 20000);
    proc.stdout.on('data', (d) => { out = (out + d).slice(-2000); });
    proc.stderr.on('data', (d) => { out = (out + d).slice(-2000); });
    proc.on('error', (e) => finish({ code: -1, out, err: String(e && e.message || e) }));
    proc.on('close', (code) => finish({ code, out, err: '' }));
  });
}
async function ghLatestRelease(repo) {
  const r = await fetch('https://api.github.com/repos/' + repo + '/releases/latest', { headers: { 'User-Agent': 'ToDaPlayer v1.9.2', Accept: 'application/vnd.github+json' } });
  if (!r.ok) throw new Error('릴리스 조회 실패(' + r.status + ')');
  return r.json();
}
function extractZip(zip, destDir) {
  fs.rmSync(destDir, { recursive: true, force: true }); fs.mkdirSync(destDir, { recursive: true });
  const cmd = process.platform === 'win32'
    ? ['powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', "Expand-Archive -LiteralPath '" + zip.replace(/'/g, "''") + "' -DestinationPath '" + destDir.replace(/'/g, "''") + "' -Force"]]
    : ['/usr/bin/ditto', ['-x', '-k', zip, destDir]];
  return new Promise((resolve, reject) => {
    const ps = spawn(cmd[0], cmd[1], { windowsHide: true });
    let err = ''; ps.stderr.on('data', (d) => { err += d; });
    ps.on('error', reject); ps.on('close', (code) => code === 0 ? resolve() : reject(new Error('압축 해제 실패: ' + err.slice(-200))));
  });
}
function findFileDeep(dir, name, depth) {
  if (depth < 0 || !fs.existsSync(dir)) return null;
  for (const en of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, en.name);
    if (en.isFile() && en.name.toLowerCase() === name.toLowerCase()) return p;
    if (en.isDirectory()) { const hit = findFileDeep(p, name, depth - 1); if (hit) return hit; }
  }
  return null;
}
let engineUpdating = false;
ipcMain.handle('engine:updateAll', async (e) => {
  if (engineUpdating) return { ok: false, error: '이미 엔진 업데이트 중이에요.' };
  engineUpdating = true;
  const send = (msg) => { try { e.sender.send('engine:update-progress', { message: msg }); } catch {} todaLogLine('[engine-update] ' + msg); };
  const results = [];
  const dir = userEngineDir();
  try { fs.mkdirSync(dir, { recursive: true }); } catch {}
  const pct = (label) => (r, t) => send(label + ' 받는 중… ' + (t ? Math.round(r / t * 100) + '%' : Math.round(r / 1048576) + 'MB'));
  try {
    /* yt-dlp (Windows·맥 공통) */
    try {
      send('yt-dlp 확인 중…');
      const cur = ytDlpPath() ? (await runCapture(ytDlpPath(), ['--version'], 15000)).out.trim().split(/\r?\n/)[0] : '';
      const rel = await ghLatestRelease('yt-dlp/yt-dlp');
      const latest = String(rel.tag_name || '').trim();
      const assetName = process.platform === 'win32' ? 'yt-dlp.exe' : 'yt-dlp_macos';
      const asset = (rel.assets || []).find((a) => a.name === assetName);
      if (!asset) throw new Error(assetName + ' 자산을 찾지 못했어요.');
      if (cur && latest && cur === latest) { results.push({ name: 'yt-dlp', status: '최신 (' + cur + ')' }); send('yt-dlp 최신이에요 (' + cur + ')'); }
      else {
        const dest = path.join(dir, 'yt-dlp' + binExt());
        await downloadToFile(asset.browser_download_url, dest, pct('yt-dlp ' + latest));
        if (process.platform !== 'win32') { try { fs.chmodSync(dest, 0o755); } catch {} }
        const chk = await runCapture(dest, ['--version'], 20000);
        if (chk.code !== 0) { try { fs.unlinkSync(dest); } catch {} throw new Error('받은 yt-dlp 실행 확인 실패'); }
        results.push({ name: 'yt-dlp', status: (cur || '없음') + ' → ' + chk.out.trim().split(/\r?\n/)[0] });
        send('yt-dlp 업데이트 완료 (' + chk.out.trim().split(/\r?\n/)[0] + ')');
      }
    } catch (err) { results.push({ name: 'yt-dlp', status: '실패: ' + String(err && err.message || err) }); send('yt-dlp 실패: ' + String(err && err.message || err)); }

    /* FFmpeg·ffprobe (Windows: BtbN GPL 빌드 / 맥: 내장본 유지 안내) */
    try {
      if (process.platform !== 'win32') {
        results.push({ name: 'FFmpeg', status: '맥은 아키텍처별 내장본 유지 (앱 업데이트로 갱신)' });
        send('FFmpeg: 맥은 내장본을 유지해요.');
      } else {
        send('FFmpeg 확인 중…');
        const rel = await ghLatestRelease('BtbN/FFmpeg-Builds');
        const asset = (rel.assets || []).find((a) => a.name === 'ffmpeg-master-latest-win64-gpl.zip');
        if (!asset) throw new Error('ffmpeg-master-latest-win64-gpl.zip 자산을 찾지 못했어요.');
        const marker = path.join(dir, '.ffmpeg-asset');
        const stamp = asset.name + '|' + (asset.updated_at || '') + '|' + (asset.size || '');
        let prev = ''; try { prev = fs.readFileSync(marker, 'utf8').trim(); } catch {}
        if (prev === stamp && userEngineFile('ffmpeg.exe')) {
          results.push({ name: 'FFmpeg', status: '최신 (받은 빌드 유지)' }); send('FFmpeg 최신이에요.');
        } else {
          const zip = path.join(dir, 'ffmpeg-update.zip');
          await downloadToFile(asset.browser_download_url, zip, pct('FFmpeg'));
          send('FFmpeg 압축 푸는 중…');
          const ex = path.join(dir, '_ffmpeg');
          await extractZip(zip, ex);
          for (const name of ['ffmpeg.exe', 'ffprobe.exe']) {
            const srcFile = findFileDeep(ex, name, 3);
            if (!srcFile) throw new Error('압축 안에 ' + name + '이 없어요.');
            fs.copyFileSync(srcFile, path.join(dir, name));
          }
          fs.rmSync(ex, { recursive: true, force: true }); try { fs.unlinkSync(zip); } catch {}
          const chk = await runCapture(path.join(dir, 'ffmpeg.exe'), ['-version'], 20000);
          if (chk.code !== 0) throw new Error('받은 FFmpeg 실행 확인 실패');
          fs.writeFileSync(marker, stamp, 'utf8');
          const ver = (chk.out.match(/ffmpeg version \S+/) || ['ffmpeg'])[0];
          results.push({ name: 'FFmpeg', status: '업데이트 완료 (' + ver + ')' });
          send('FFmpeg 업데이트 완료 (' + ver + ')');
        }
      }
    } catch (err) { results.push({ name: 'FFmpeg', status: '실패: ' + String(err && err.message || err) }); send('FFmpeg 실패: ' + String(err && err.message || err)); }

    /* Whisper (Windows만 엔진 존재): 최신 릴리스 확인 후 엔진 교체, 모델은 없으면 받기 */
    try {
      if (process.platform !== 'win32') {
        results.push({ name: 'Whisper', status: '맥 엔진 없음 (Windows 전용)' });
        send('Whisper: 맥 엔진은 없어요.');
      } else {
        send('Whisper 확인 중…');
        const st = whisperStatusInfo();
        let latestStamp = '', latestTag = '';
        try {
          const relRes = await fetch('https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=30', { headers: { 'User-Agent': 'ToDaPlayer v1.9.2', Accept: 'application/vnd.github+json' } });
          if (relRes.ok) {
            for (const rel of await relRes.json()) {
              const a = (rel.assets || []).find((x) => x.name === 'whisper-bin-x64.zip');
              if (a) { latestTag = rel.tag_name || ''; latestStamp = latestTag + '|' + a.name + '|' + (a.updated_at || '') + '|' + (a.size || ''); break; }
            }
          }
        } catch {}
        let prevStamp = ''; try { prevStamp = fs.readFileSync(path.join(st.dir, '.whisper-asset'), 'utf8').trim(); } catch {}
        const engineCurrent = st.engine && latestStamp && prevStamp === latestStamp;
        if (engineCurrent && st.model && st.modelSize >= 135 * 1048576) {
          results.push({ name: 'Whisper', status: '최신 (' + (latestTag || '엔진·모델 준비됨') + ')' });
          send('Whisper 최신이에요 (' + latestTag + ').');
        } else {
          // 엔진이 구버전이거나 없으면 기존 파일을 지우고 최신을 받는다(모델은 유지).
          if (st.engine && !engineCurrent) {
            send('Whisper 새 엔진 받는 중… (' + (latestTag || '최신') + ')');
            try { for (const name of fs.readdirSync(st.dir)) if (/^(whisper-cli|main)\.exe$/i.test(name) || /\.dll$/i.test(name)) fs.rmSync(path.join(st.dir, name), { force: true }); } catch {}
          } else send('Whisper 받는 중…');
          const r = await downloadWhisperEngine({ sender: { send: (_ch, d) => send(d && d.message ? d.message : 'Whisper 받는 중…') } }, false);
          results.push({ name: 'Whisper', status: r && r.ok ? '업데이트 완료 (' + (latestTag || '최신') + '·모델 준비됨)' : '실패: ' + ((r && r.error) || '알 수 없음') });
        }
      }
    } catch (err) { results.push({ name: 'Whisper', status: '실패: ' + String(err && err.message || err) }); send('Whisper 실패: ' + String(err && err.message || err)); }

    /* mpv (Windows 내장 + 일괄 업데이트로 최신 교체 / 맥은 창 임베드 불가라 미내장) */
    try {
      if (process.platform !== 'win32') {
        results.push({ name: 'mpv', status: '맥은 미내장 (FFmpeg 재생 사용)' });
        send('mpv: 맥은 내장하지 않아요.');
      } else {
        send('mpv 확인 중…');
        const rel = await ghLatestRelease('shinchiro/mpv-winbuild-cmake');
        const asset = (rel.assets || []).find((a) => /^mpv-x86_64-\d+-git-[0-9a-f]+\.7z$/i.test(a.name));
        if (!asset) throw new Error('mpv Windows 빌드 자산을 찾지 못했어요.');
        const marker = path.join(dir, '.mpv-asset');
        const stamp = asset.name + '|' + (asset.updated_at || '') + '|' + (asset.size || '');
        let prev = ''; try { prev = fs.readFileSync(marker, 'utf8').trim(); } catch {}
        if (prev === stamp && userEngineFile('mpv.exe')) {
          results.push({ name: 'mpv', status: '최신 (' + asset.name.replace(/\.7z$/i, '') + ')' });
          send('mpv 최신이에요.');
        } else {
          const sevenZa = [userEngineFile('7za.exe'), path.join(engineDir(), '7za.exe')].find((f) => f && fs.existsSync(f));
          if (!sevenZa) throw new Error('내장 7za.exe가 없어 mpv 압축을 풀 수 없어요.');
          const arc = path.join(dir, 'mpv-update.7z');
          await downloadToFile(asset.browser_download_url, arc, pct('mpv'));
          send('mpv 압축 푸는 중…');
          const ex = path.join(dir, '_mpv');
          fs.rmSync(ex, { recursive: true, force: true }); fs.mkdirSync(ex, { recursive: true });
          const un = await runCapture(sevenZa, ['x', '-y', '-o' + ex, arc], 180000);
          if (un.code !== 0) throw new Error('mpv 압축 해제 실패(종료 코드 ' + un.code + ')');
          for (const name of ['mpv.exe', 'mpv.com', 'd3dcompiler_43.dll']) {
            const srcFile = findFileDeep(ex, name, 2);
            if (srcFile) fs.copyFileSync(srcFile, path.join(dir, name));
            else if (name === 'mpv.exe') throw new Error('압축 안에 mpv.exe가 없어요.');
          }
          const fonts = findFileDeep(ex, 'fonts.conf', 3);
          if (fonts) { fs.mkdirSync(path.join(dir, 'mpv'), { recursive: true }); fs.copyFileSync(fonts, path.join(dir, 'mpv', 'fonts.conf')); }
          fs.rmSync(ex, { recursive: true, force: true }); try { fs.unlinkSync(arc); } catch {}
          const chk = await runCapture(path.join(dir, 'mpv.exe'), ['--version'], 20000);
          if (chk.code !== 0) throw new Error('받은 mpv 실행 확인 실패');
          fs.writeFileSync(marker, stamp, 'utf8');
          const ver = (chk.out.split(/\r?\n/)[0] || 'mpv').trim();
          results.push({ name: 'mpv', status: '업데이트 완료 (' + ver + ')' });
          send('mpv 업데이트 완료 (' + ver + '). 다음 재생부터 적용돼요.');
        }
      }
    } catch (err) { results.push({ name: 'mpv', status: '실패: ' + String(err && err.message || err) }); send('mpv 실패: ' + String(err && err.message || err)); }
    send('엔진 일괄 업데이트 끝났어요.');
    return { ok: true, results };
  } finally { engineUpdating = false; }
});
/* Whisper 실제 생성: ffmpeg로 16kHz wav 추출(0~10%) → whisper-cli 인식(10~98%).
   whisper.cpp -pp 진행률과 구간 타임스탬프를 읽어 실제 %를 렌더러에 보낸다. */
ipcMain.handle('ai:whisperGenerate', async (e, file) => {
  const st = whisperStatusInfo();
  if (!st.engine || !st.model) return { ok: false, error: 'Whisper ' + (!st.engine && !st.model ? '엔진과 모델이' : !st.engine ? '엔진이' : '모델이') + ' 없어요. 설정 AI 자막에서 다운로드해 주세요.' };
  if (!file || (!/^https?:\/\//i.test(String(file)) && !fs.existsSync(String(file)))) return { ok: false, error: '영상 파일을 찾을 수 없어요.' };
  let lastPercent = -1;
  const sendProgress = (percent, message) => {
    const pct = Math.max(0, Math.min(100, Math.round(percent)));
    if (pct === lastPercent && pct !== 100) return;
    lastPercent = pct;
    try { e.sender.send('ai:subtitleProgress', { kind: 'whisper', percent: pct, message }); } catch {}
  };
  const outBase = path.join(subtitleSaveDir('whisper'), 'whisper-subtitle');
  const wav = path.join(app.getPath('userData'), 'whisper-subtitle.wav');
  const run = (cmd, args, timeoutMs, onData) => new Promise((resolve) => {
    const proc = spawn(cmd, args, { windowsHide: true, cwd: st.engineDir || undefined });
    let err = ''; let out = ''; let settled = false;
    const finish = (r) => { if (settled) return; settled = true; clearTimeout(killer); resolve(r); };
    const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} finish({ code: -1, err: '시간 초과' }); }, timeoutMs);
    proc.stdout.on('data', (d) => { const t = String(d); out = (out + t).slice(-4000); if (onData) onData(t); });
    proc.stderr.on('data', (d) => { const t = String(d); err = (err + t).slice(-1200); if (onData) onData(t); });
    proc.on('error', (err2) => finish({ code: -1, err: String(err2 && err2.message || err2) }));
    proc.on('close', (code) => finish({ code, err, out }));
  });
  // 전체 길이: ffmpeg 추출 %와 Whisper 구간 %의 분모
  let duration = 0;
  try {
    const probe = await run(resolveBinaryPath('ffprobe'), ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', String(file)], 30000);
    duration = parseFloat(String(probe.out || '').trim()) || 0;
  } catch {}
  // ffprobe로 길이를 못 읽으면 ffmpeg Duration 헤더로 다시 읽는다.
  if (!duration) {
    const info = await run(ffmpegPath(), ['-hide_banner', '-i', String(file)], 30000);
    const m = /Duration:\s*(\d+):(\d+):([\d.]+)/.exec(info.err || '');
    if (m) duration = (+m[1]) * 3600 + (+m[2]) * 60 + parseFloat(m[3]);
  }
  sendProgress(0, 'Whisper 자막 생성 준비 중… 0%');
  const ex = await run(ffmpegPath(), ['-hide_banner', '-loglevel', 'error', '-nostats', '-progress', 'pipe:1', '-y', '-i', String(file), '-vn', '-ac', '1', '-ar', '16000', wav], 10 * 60 * 1000, (t) => {
    const m = /out_time_ms=(\d+)/g; let mm; let last = null;
    while ((mm = m.exec(t))) last = +mm[1];
    if (last != null && duration > 0) {
      const pct = Math.min(10, last / 1000000 / duration * 10);
      sendProgress(pct, '음성 추출 중… ' + Math.round(pct) + '%');
    }
  });
  if (ex.code !== 0) return { ok: false, error: '오디오 추출 실패(종료 코드 ' + ex.code + '): ' + ((ex.err || '').trim().split(/\r?\n/).filter(Boolean).pop() || 'ffmpeg 오류 메시지가 없어요') };
  sendProgress(10, 'Whisper 음성 인식 중… 10%');
  // v1.6.9 긴 영화 wav(수백MB)를 한 번에 넣으면 엔진이 종료 코드 1로 죽었다.
  // 10분 조각으로 나눠 인식하고 SRT 타임스탬프를 밀어 합친다.
  const CHUNK_SEC = 600;
  const chunkDir = path.join(app.getPath('userData'), 'whisper-chunks');
  fs.rmSync(chunkDir, { recursive: true, force: true }); fs.mkdirSync(chunkDir, { recursive: true });
  let chunks = [wav];
  if (duration > CHUNK_SEC + 60) {
    const seg = await run(ffmpegPath(), ['-hide_banner', '-loglevel', 'error', '-y', '-i', wav, '-f', 'segment', '-segment_time', String(CHUNK_SEC), '-c', 'copy', path.join(chunkDir, 'chunk%03d.wav')], 10 * 60 * 1000);
    const parts = (() => { try { return fs.readdirSync(chunkDir).filter((n) => /^chunk\d+\.wav$/.test(n)).sort().map((n) => path.join(chunkDir, n)); } catch { return []; } })();
    if (seg.code === 0 && parts.length > 1) chunks = parts;
    todaLogLine('[whisper] 조각 ' + chunks.length + '개 (길이 ' + Math.round(duration) + '초)');
  }
  const shiftSrt = (text, offsetSec, startNo) => {
    let no = startNo; const out = [];
    for (const block of String(text).replace(/\r\n/g, '\n').split(/\n\n+/)) {
      const lines = block.split('\n').filter((l) => l.trim() !== '');
      const ti = lines.findIndex((l) => l.includes('-->'));
      if (ti < 0) continue;
      const m = /(\d+):(\d+):([\d,]+)\s*-->\s*(\d+):(\d+):([\d,]+)/.exec(lines[ti]);
      if (!m) continue;
      const toSec = (h, mi, sec) => (+h) * 3600 + (+mi) * 60 + parseFloat(String(sec).replace(',', '.'));
      const fmt = (t) => { const ms = Math.round(t * 1000); const pad = (n, l) => String(n).padStart(l || 2, '0');
        return pad(Math.floor(ms / 3600000)) + ':' + pad(Math.floor(ms / 60000) % 60) + ':' + pad(Math.floor(ms / 1000) % 60) + ',' + pad(ms % 1000, 3); };
      const body = lines.slice(ti + 1).join('\n').trim();
      if (!body) continue;
      out.push((no++) + '\n' + fmt(toSec(m[1], m[2], m[3]) + offsetSec) + ' --> ' + fmt(toSec(m[4], m[5], m[6]) + offsetSec) + '\n' + body);
    }
    return { text: out.join('\n\n'), count: no - startNo };
  };
  let merged = ''; let cueNo = 1; let failInfo = null;
  for (let ci = 0; ci < chunks.length; ci++) {
    const chunkBase = path.join(chunkDir, 'part' + ci);
    const chunkSrt = chunkBase + '.srt';
    const runChunk = (withProgress) => run(st.engine,
      ['-m', st.model, '-f', chunks[ci], '-l', 'auto'].concat(withProgress ? ['-pp'] : []).concat(['-osrt', '-of', chunkBase]),
      60 * 60 * 1000, (t) => {
        let ratio = null;
        const pm = /progress\s*=\s*(\d+(?:\.\d+)?)\s*%/gi; let mm;
        while ((mm = pm.exec(t))) ratio = parseFloat(mm[1]) / 100;
        if (ratio == null) {
          const tm = /-->\s*(\d+):(\d+):([\d.]+)/g; let lastEnd = null;
          while ((mm = tm.exec(t))) lastEnd = (+mm[1]) * 3600 + (+mm[2]) * 60 + parseFloat(mm[3]);
          if (lastEnd != null) ratio = Math.min(1, lastEnd / CHUNK_SEC);
        }
        if (ratio != null) {
          const pct = 10 + ((ci + Math.max(0, Math.min(1, ratio))) / chunks.length) * 88;
          sendProgress(pct, 'Whisper 음성 인식 중… ' + Math.round(pct) + '% (' + (ci + 1) + '/' + chunks.length + '조각)');
        }
      });
    let gen = await runChunk(true);
    if (gen.code !== 0 || !fs.existsSync(chunkSrt)) {
      todaLogLine('[whisper] 조각 ' + (ci + 1) + ' 실패 코드=' + gen.code + ', -pp 없이 재시도');
      try { fs.unlinkSync(chunkSrt); } catch {}
      gen = await runChunk(false);
    }
    if (gen.code !== 0 || !fs.existsSync(chunkSrt)) { failInfo = { gen, ci }; break; }
    const part = shiftSrt(fs.readFileSync(chunkSrt, 'utf8'), ci * CHUNK_SEC, cueNo);
    if (part.text) { merged += (merged ? '\n\n' : '') + part.text; cueNo += part.count; }
    sendProgress(10 + ((ci + 1) / chunks.length) * 88, 'Whisper 음성 인식 중… ' + Math.round(10 + ((ci + 1) / chunks.length) * 88) + '% (' + (ci + 1) + '/' + chunks.length + '조각)');
  }
  const srt = outBase + '.srt';
  if (failInfo || !merged) {
    const gen = failInfo ? failInfo.gen : { code: 0, err: '', out: '' };
    const tail = ((gen.err || '') + '\n' + (gen.out || '')).split(/\r?\n/).map((l) => l.trim()).filter((l) => l && !/progress\s*=/i.test(l)).slice(-3).join(' / ');
    const wavSize = (() => { try { return Math.round(fs.statSync(wav).size / 1048576); } catch { return 0; } })();
    const dlls = (st.dlls || []).join(', ') || 'DLL 없음';
    const reason = 'Whisper 실행 실패(조각 ' + ((failInfo ? failInfo.ci : 0) + 1) + '/' + chunks.length + ', 종료 코드 ' + gen.code + '): ' + (tail || '엔진이 오류 메시지를 남기지 않았어요')
      + ' | 엔진 ' + st.engine + ' | 모델 ' + st.modelName + ' ' + Math.round((st.modelSize || 0) / 1048576) + 'MB | 음성 파일 ' + wavSize + 'MB | DLL: ' + dlls
      + ' | 설정에서 강제 다시 받기(기존 삭제)를 눌러 엔진·모델을 새로 받아보세요.';
    todaLogLine('[whisper] ' + reason);
    return { ok: false, error: reason };
  }
  fs.mkdirSync(path.dirname(srt), { recursive: true });
  fs.writeFileSync(srt, merged + '\n', 'utf8');
  fs.rmSync(chunkDir, { recursive: true, force: true });
  sendProgress(100, 'Whisper 자막 생성 완료 · 100%');
  todaLogLine('[whisper] 생성 완료 ' + srt);
  return { ok: true, file: srt };
});
/* v1.6.9 OpenSubtitles: 검색(제목) → 목록 팝업 → 이름 확인 후 다운로드·적용.
   개인 API 키(무료 발급)가 필요하다. 키 없이 조회하면 안내를 돌려준다. */
function opensubHeaders(apiKey) {
  return { 'Api-Key': apiKey, 'User-Agent': 'ToDaPlayer v1.8.3', Accept: 'application/json', 'Content-Type': 'application/json' };
}
/* v1.6.9 로그 내보내기: 내부 저장소의 toda-log.txt를 사용자가 고른 곳으로 복사 */
ipcMain.handle('log:export', async () => {
  const src = logFilePath();
  if (!fs.existsSync(src)) return { ok: false, error: '아직 로그 파일이 없어요.' };
  const d = new Date(); const pad = (n) => String(n).padStart(2, '0');
  const name = 'toda-log-' + d.getFullYear() + pad(d.getMonth() + 1) + pad(d.getDate()) + '-' + pad(d.getHours()) + pad(d.getMinutes()) + '.txt';
  let defaultPath = name;
  try { defaultPath = path.join(app.getPath('downloads'), name); } catch {}
  const r = await dialog.showSaveDialog(mainWindow, { title: 'ToDa Player 로그 내보내기', defaultPath, filters: [{ name: '텍스트 로그', extensions: ['txt'] }] });
  if (r.canceled || !r.filePath) return { ok: false, canceled: true };
  try { fs.copyFileSync(src, r.filePath); todaLogLine('[log] 내보내기 ' + r.filePath); return { ok: true, file: r.filePath }; }
  catch (err) { return { ok: false, error: String(err && err.message || err) }; }
});
ipcMain.handle('opensub:search', async (_e, payload) => {
  const { query, apiKey } = payload || {};
  if (!query || !String(query).trim()) return { ok: false, error: '검색어를 입력해 주세요.' };
  if (!apiKey) return { ok: false, error: 'OpenSubtitles API 키가 필요해요. opensubtitles.com/consumers에서 무료로 발급받아 입력해 주세요.' };
  try {
    const url = 'https://api.opensubtitles.com/api/v1/subtitles?query=' + encodeURIComponent(String(query).trim()) + '&languages=ko,en&order_by=download_count&order_direction=desc';
    const { res, data } = await aiFetchJson(url, { headers: opensubHeaders(apiKey) });
    if (!res.ok) return { ok: false, error: aiHttpError('OpenSubtitles', res.status, data) };
    const items = (data.data || []).map((d) => {
      const a = d.attributes || {}; const f = (a.files || [])[0] || {};
      return { fileId: f.file_id, fileName: f.file_name || a.release || '(이름 없음)', release: a.release || '',
        language: a.language || '', downloads: a.download_count || 0, rating: a.ratings || 0,
        feature: a.feature_details ? (a.feature_details.title || '') + (a.feature_details.year ? ' (' + a.feature_details.year + ')' : '') : '' };
    }).filter((x) => x.fileId);
    return { ok: true, items };
  } catch (err) { return { ok: false, error: String(err && err.message || err) }; }
});
ipcMain.handle('opensub:download', async (_e, payload) => {
  const { fileId, apiKey, fileName } = payload || {};
  if (!fileId) return { ok: false, error: '자막 항목을 고르지 않았어요.' };
  if (!apiKey) return { ok: false, error: 'OpenSubtitles API 키가 필요해요.' };
  try {
    const { res, data } = await aiFetchJson('https://api.opensubtitles.com/api/v1/download', { method: 'POST', headers: opensubHeaders(apiKey), body: JSON.stringify({ file_id: fileId }) });
    if (!res.ok) return { ok: false, error: aiHttpError('OpenSubtitles', res.status, data) };
    if (!data.link) return { ok: false, error: '다운로드 링크를 받지 못했어요. 일일 한도를 확인해 주세요.' };
    const subRes = await fetch(data.link, { headers: { 'User-Agent': 'ToDaPlayer v1.8.3' } });
    if (!subRes.ok) return { ok: false, error: '자막 파일 다운로드 실패(' + subRes.status + ')' };
    const text = await subRes.text();
    const safe = String(data.file_name || fileName || 'opensubtitles.srt').replace(/[\\/:*?"<>|]/g, '_');
    const file = path.join(subtitleSaveDir('opensub'), safe.endsWith('.srt') ? safe : safe + '.srt');
    fs.writeFileSync(file, text, 'utf8');
    todaLogLine('[opensub] 다운로드 ' + file);
    return { ok: true, file, text, fileName: path.basename(file), remaining: data.remaining };
  } catch (err) { return { ok: false, error: String(err && err.message || err) }; }
});
/* v1.6.9 토렌트 인덱서 36곳 — torrentdia 토렌트 서치(ENGINES 36개)와 같은 목록.
   API(JSON/RSS)는 전용 파서, HTML 사이트는 마그넷/표 행 범용 파서로 읽는다.
   결과 클릭=마그넷 기본 앱으로 열기,
   마그넷 복사=PikPak에 붙여넣기용. */
const TORRENT_TRACKERS = '&tr=' + ['udp://tracker.opentrackr.org:1337/announce', 'udp://tracker.openbittorrent.com:6969/announce', 'udp://exodus.desync.com:6969/announce', 'udp://tracker.torrent.eu.org:451/announce', 'udp://tracker.dler.org:6969/announce'].map(encodeURIComponent).join('&tr=');
function torrentMagnet(hash, name) { return 'magnet:?xt=urn:btih:' + hash + (name ? '&dn=' + encodeURIComponent(name) : '') + TORRENT_TRACKERS; }
function torrentHash(m) { const x = /xt=urn:btih:([A-Za-z0-9]+)/.exec(m || ''); return x ? x[1].toLowerCase() : ''; }
function fmtBytes(b) { b = +b || 0; if (!b) return ''; const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; while (b >= 1024 && i < u.length - 1) { b /= 1024; i++; } return (b >= 100 ? Math.round(b) : Math.round(b * 10) / 10) + ' ' + u[i]; }
async function torrentFetch(url, opts, timeoutMs) {
  const ctrl = new AbortController(); const killer = setTimeout(() => ctrl.abort(), timeoutMs || 10000);
  try {
    const res = await fetch(url, { ...(opts || {}), signal: ctrl.signal, headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) ToDaPlayer v1.8.3', Accept: '*/*', ...((opts && opts.headers) || {}) } });
    const body = await res.text();
    return { code: res.status, body };
  } finally { clearTimeout(killer); }
}
async function torrentTryUrls(urls, opts) {
  let last = null;
  for (const u of urls) {
    try {
      const r = await torrentFetch(u, opts, 7000);
      if (r.code >= 200 && r.code < 400 && r.body) return r;
      last = new Error('http ' + r.code);
    } catch (e) { last = e; }
  }
  throw last || new Error('연결 실패');
}
function htmlText(s) {
  return String(s || '').replace(/<script[\s\S]*?<\/script>/gi, ' ').replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#0?39;|&apos;/g, "'").replace(/&nbsp;/g, ' ')
    .replace(/&#(\d+);/g, (_m, n) => { try { return String.fromCharCode(+n); } catch { return ' '; } })
    .replace(/\s+/g, ' ').trim();
}
function magnetScan(body, site, cap) {
  const out = []; const seen = new Set();
  const re = /<a\b[^>]*href=["'](magnet:[^"']+)["'][^>]*>([\s\S]*?)<\/a>/gi; let m;
  while ((m = re.exec(String(body || ''))) && out.length < (cap || 25)) {
    const href = m[1].replace(/&amp;/g, '&'); const h = torrentHash(href);
    if (!h || seen.has(h)) continue; seen.add(h);
    let name = htmlText(m[2]);
    if (!name || name.length < 3) { const dn = /[?&]dn=([^&]+)/.exec(href); name = dn ? decodeURIComponent(dn[1].replace(/\+/g, ' ')) : '(no name)'; }
    out.push({ name, site, magnet: href, size: '', seeds: 0, peers: 0, date: '' });
  }
  return out;
}
function rowScan(body, site, cap) {
  const out = []; const seen = new Set();
  const rows = String(body || '').match(/<tr\b[\s\S]*?<\/tr>/gi) || [];
  for (const tr of rows) {
    if (out.length >= (cap || 25)) break;
    const mag = /href=["'](magnet:[^"']+)["']/i.exec(tr);
    let href = mag ? mag[1].replace(/&amp;/g, '&') : '';
    let h = href ? torrentHash(href) : '';
    if (!h) { const hh = /([0-9a-fA-F]{40})/.exec(tr); if (hh) h = hh[1].toLowerCase(); }
    if (!h || seen.has(h)) continue; seen.add(h);
    let name = '';
    const anchors = [...tr.matchAll(/<a\b[^>]*href=["'][^"']*["'][^>]*>([\s\S]*?)<\/a>/gi)];
    for (const a of anchors) { const t = htmlText(a[1]); if (t.length > 6 && t.length < 300 && !/^magnet:|^https?:/i.test(t)) { name = t; break; } }
    if (!name) name = htmlText(tr).slice(0, 160) || '(no name)';
    let size = ''; let seeds = 0; let peers = 0;
    const cells = [...tr.matchAll(/<t[dh]\b[^>]*>([\s\S]*?)<\/t[dh]>/gi)].map((c) => htmlText(c[1]));
    for (const c of cells) {
      if (!size && /[\d.]+\s*(KB|MB|GB|TB|KiB|MiB|GiB|TiB)/i.test(c) && c.length < 20) size = c;
      else if (/^\d[\d,]*$/.test(c) && c.replace(/,/g, '').length <= 8) {
        const n = parseInt(c.replace(/,/g, ''), 10) || 0;
        if (n > seeds) { peers = seeds; seeds = n; } else if (n > peers) peers = n;
      }
    }
    const tor = /href=["'](https?:[^"']*(?:\.torrent|\/tor\/|\/download\/|\/dl\/)[^"']*)["']/i.exec(tr);
    out.push({ name, site, magnet: href || torrentMagnet(h, name), torrent: tor ? tor[1].replace(/&amp;/g, '&') : '', size, seeds, peers, date: '' });
  }
  return out.length ? out : magnetScan(body, site, cap);
}
function rssScan(body, site, cap, filterQ) {
  const out = [];
  const items = String(body || '').match(/<item\b[\s\S]*?<\/item>/gi) || [];
  const tag = (s, name) => { const m = new RegExp('<(?:[\\w-]+:)?' + name + '(?:\\s[^>]*)?>(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?</(?:[\\w-]+:)?' + name + '>', 'i').exec(s); return m ? htmlText(m[1]) : ''; };
  for (const it of items) {
    if (out.length >= (cap || 40)) break;
    const title = tag(it, 'title') || '(no name)';
    if (filterQ && !title.toLowerCase().includes(filterQ.toLowerCase())) continue;
    const link = tag(it, 'link');
    const hash = tag(it, 'infoHash');
    const magnet = hash ? torrentMagnet(hash, title) : (/^magnet:/i.test(link) ? link : '');
    out.push({ name: title, site, magnet, torrent: /^https?:/i.test(link) && !magnet ? link : '',
      size: tag(it, 'size'), seeds: +tag(it, 'seeders') || 0, peers: +tag(it, 'leechers') || 0,
      date: tag(it, 'pubDate') ? new Date(tag(it, 'pubDate')).toISOString().slice(0, 10) : '' });
  }
  return out;
}
const htmlIndexer = (site, urls, scan) => ({ site, run: async (q) => {
  const r = await torrentTryUrls(urls(q));
  return (scan || rowScan)(r.body, site, 30);
} });
const rssIndexer = (site, urls, filter) => ({ site, run: async (q) => {
  const r = await torrentTryUrls(urls(q));
  return rssScan(r.body, site, 40, filter ? q : '');
} });
const TORRENT_INDEXERS = [
  { site: 'YTS', run: async (q) => {
    const r = await torrentFetch('https://yts.mx/api/v2/list_movies.json?query_term=' + encodeURIComponent(q) + '&limit=50&sort_by=seeds');
    const j = JSON.parse(r.body); const out = [];
    ((j.data && j.data.movies) || []).forEach((m) => (m.torrents || []).forEach((t) => out.push({
      name: (m.title_long || m.title || '(no name)') + ' [' + t.quality + ']', site: 'YTS',
      magnet: torrentMagnet(t.hash, (m.title_long || m.title || '') + ' ' + t.quality),
      size: t.size || fmtBytes(t.size_bytes), seeds: +t.seeds || 0, peers: +t.peers || 0, date: (t.date_uploaded || '').slice(0, 10) })));
    return out;
  } },
  htmlIndexer('RARBG', (q) => ['https://rargb.to/search/' + encodeURIComponent(q), 'https://rarbgmirror.com/search/' + encodeURIComponent(q), 'https://rarbg-proxy.org/search/' + encodeURIComponent(q)]),
  { site: 'TPB', run: async (q) => {
    const r = await torrentFetch('https://apibay.org/q.php?q=' + encodeURIComponent(q) + '&cat=0');
    const j = JSON.parse(r.body);
    if (!Array.isArray(j) || (j.length === 1 && j[0] && j[0].name === 'No results')) return [];
    return j.map((t) => ({ name: t.name || '(no name)', site: 'TPB', magnet: torrentMagnet(t.info_hash, t.name),
      size: fmtBytes(t.size), seeds: +t.seeders || 0, peers: +t.leechers || 0,
      date: t.added ? new Date((+t.added) * 1000).toISOString().slice(0, 10) : '' }));
  } },
  { site: '1337x', run: async (q) => {
    const r = await torrentTryUrls(['https://1337x.to', 'https://1337x.tw', 'https://1337x.st'].map((d) => d + '/search/' + encodeURIComponent(q) + '/1/'));
    const out = [];
    const rows = String(r.body || '').match(/<tr\b[\s\S]*?<\/tr>/gi) || [];
    for (const tr of rows) {
      if (out.length >= 30) break;
      const a = /<a\b[^>]*href=["']([^"']*\/torrent\/[^"']*)["'][^>]*>([\s\S]*?)<\/a>/i.exec(tr);
      if (!a) continue;
      const name = htmlText(a[2]); if (!name || name.length < 3) continue;
      const cells = [...tr.matchAll(/<td\b[^>]*>([\s\S]*?)<\/td>/gi)].map((c) => htmlText(c[1]));
      const tu = /^https?:/i.test(a[1]) ? a[1] : 'https://1337x.to' + a[1];
      out.push({ name, site: '1337x', magnet: '', torrent: tu, size: cells[4] || '',
        seeds: parseInt(String(cells[5] || '0').replace(/[^\d]/g, ''), 10) || 0,
        peers: parseInt(String(cells[6] || '0').replace(/[^\d]/g, ''), 10) || 0, date: '' });
    }
    return out;
  } },
  htmlIndexer('TGx', (q) => ['https://torrentgalaxy.to', 'https://torrentgalaxy.mx'].map((d) => d + '/torrents.php?search=' + encodeURIComponent(q) + '&lang=0&nox=2&sort=seed')),
  rssIndexer('Lime', (q) => ['https://www.limetorrents.lol', 'https://limetorrents.pro', 'https://www.limetorrents.one'].map((d) => d + '/rss/' + encodeURIComponent(q.replace(/\s+/g, '-')) + '/')),
  htmlIndexer('MagnetDL', (q) => ['https://www.magnetdl.com/' + (q.charAt(0).toLowerCase() || 'a') + '/' + encodeURIComponent(q) + '/']),
  htmlIndexer('Zooqle', (q) => ['https://zooqle.com/search?q=' + encodeURIComponent(q) + '&s=ns'], magnetScan),
  htmlIndexer('GloT', (q) => ['https://glodls.to/search_results.php?search=' + encodeURIComponent(q) + '&incldead=0']),
  htmlIndexer('YBT', (q) => ['https://yourbittorrent.com/?q=' + encodeURIComponent(q)], magnetScan),
  htmlIndexer('iBit', (q) => ['https://ibit.to/search?q=' + encodeURIComponent(q)], magnetScan),
  { site: 'Solid', run: async (q) => {
    const r = await torrentFetch('https://solidtorrents.to/api/v1/search?q=' + encodeURIComponent(q) + '&sort=seeders');
    const j = JSON.parse(r.body);
    return (j.results || []).map((t) => { const sw = t.swarm || {}; return { name: t.title || '(no name)', site: 'Solid',
      magnet: t.magnet || '', size: fmtBytes(t.size), seeds: +sw.seeders || 0, peers: +sw.leechers || 0,
      date: t.imported ? String(t.imported).slice(0, 10) : '' }; });
  } },
  { site: 'BitSearch', run: async (q) => {
    const r = await torrentFetch('https://bitsearch.to/api/search?q=' + encodeURIComponent(q) + '&limit=50');
    const j = JSON.parse(r.body);
    if (!Array.isArray(j)) return [];
    return j.map((t) => ({ name: t.name || '(no name)', site: 'BitSearch', magnet: t.magnet || '',
      size: fmtBytes(t.size), seeds: +t.seeders || 0, peers: +t.leechers || 0, date: t.date ? String(t.date).slice(0, 10) : '' }));
  } },
  { site: 'Knaben', run: async (q) => {
    let lastErr = null;
    for (const d of ['https://knaben.org', 'https://knaben.net']) {
      try {
        const r = await torrentFetch(d + '/api/v1/torrents/search', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ query: q, limit: 50 }) }, 9000);
        const j = JSON.parse(r.body);
        const arr = j.torrents || j.results || [];
        const out = arr.map((t) => { const h = String(t.infoHash || t.infohash || '').toLowerCase();
          return { name: t.title || t.name || '(no name)', site: 'Knaben',
            magnet: t.magnetUri || t.magnet || (h ? torrentMagnet(h, t.title || t.name || '') : ''),
            size: fmtBytes(t.sizeBytes || t.size || t.bytes), seeds: +t.seeders || 0, peers: +t.leechers || 0,
            date: (t.uploadDate || t.added) ? String(t.uploadDate || t.added).slice(0, 10) : '' }; }).filter((x) => x.magnet);
        if (out.length) return out.slice(0, 50);
      } catch (e) { lastErr = e; }
    }
    try {
      const r = await torrentTryUrls(['https://knaben.eu', 'https://knaben.org'].map((d) => d + '/suggest/' + encodeURIComponent(q) + '.json'));
      const j = JSON.parse(r.body);
      if (Array.isArray(j)) return j.map((t) => { const h = torrentHash(t.magnet || t.infoHash || '');
        return { name: t.title || t.name || '(no name)', site: 'Knaben', magnet: t.magnet || (h ? torrentMagnet(h, t.title || '') : ''),
          size: fmtBytes(t.size || t.bytes), seeds: +t.seeders || 0, peers: +t.leechers || 0, date: t.added ? String(t.added).slice(0, 10) : '' }; }).filter((x) => x.magnet).slice(0, 50);
    } catch (e) { lastErr = e; }
    if (lastErr) throw lastErr;
    return [];
  } },
  htmlIndexer('Torrentz2', (q) => ['https://torrentz2.nz/search?f=', 'https://torrentz2.me/search?f=', 'https://torrentz2k.org/search?f='].map((d) => d + encodeURIComponent(q))),
  htmlIndexer('TProject', (q) => ['https://torrentproject.fr/?t=', 'https://torrentproject.co/?t=', 'https://torrentproject.se/?t='].map((d) => d + encodeURIComponent(q) + '&o=seeders')),
  htmlIndexer('ExtraT', (q) => ['https://extratorrent.st/search/?search=', 'https://extratorrent.to/search/?search=', 'https://extratorrent.si/search/?search='].map((d) => d + encodeURIComponent(q))),
  htmlIndexer('Rutor', (q) => ['https://rutor.is/search/0/0/000/0/', 'https://rutor.org/search/0/0/000/0/', 'https://rutor.info/search/0/0/000/0/'].map((d) => d + encodeURIComponent(q))),
  htmlIndexer('Uindex', (q) => ['https://uindex.org', 'https://uindex.com'].map((d) => d + '/search.php?search=' + encodeURIComponent(q))),
  htmlIndexer('TorLock', (q) => ['https://www.torlock.com', 'https://torlock.com'].map((d) => d + '/all-torrents/' + encodeURIComponent(q.replace(/\s+/g, '-')) + '.html')),
  htmlIndexer('TFunk', (q) => ['https://www.torrentfunk.com', 'https://torrentfunk.com'].map((d) => d + '/all/torrents/' + encodeURIComponent(q.replace(/\s+/g, '-')) + '.html')),
  htmlIndexer('iDope', (q) => ['https://idope.top/search/' + encodeURIComponent(q), 'https://idope.top/torrent-list/' + encodeURIComponent(q) + '/', 'https://idope.club/search/' + encodeURIComponent(q)]),
  { site: 'MDL', run: async (q) => {
    const r = await torrentFetch('https://www.myanonamouse.net/tor/js/loadSearchJSON.php?tor[text]=' + encodeURIComponent(q) + '&tor[searchType]=all&tor[cat]=0');
    const j = JSON.parse(r.body);
    return ((j && j.data) || []).slice(0, 30).map((t) => ({ name: t.title || '(no name)', site: 'MDL', magnet: '',
      torrent: t.download_link || '', size: fmtBytes(t.size), seeds: +t.seeders || 0, peers: +t.leechers || 0,
      date: t.added ? String(t.added).slice(0, 10) : '' }));
  } },
  htmlIndexer('BTDig', (q) => ['https://btdig.com/search?q=' + encodeURIComponent(q) + '&order=0'], magnetScan),
  htmlIndexer('BT4G', (q) => ['https://bt4gprx.com/search?q=' + encodeURIComponent(q), 'https://bt4g.com/search/' + encodeURIComponent(q), 'https://bt4gprx.com/search/' + encodeURIComponent(q)], magnetScan),
  rssIndexer('Nyaa', (q) => ['https://nyaa.si/?page=rss&q=' + encodeURIComponent(q) + '&c=0_0&f=0']),
  htmlIndexer('AniDex', (q) => ['https://anidex.info/?q=' + encodeURIComponent(q)]),
  htmlIndexer('AniRena', (q) => ['https://www.anirena.com', 'https://anirena.com'].map((d) => d + '/?s=' + encodeURIComponent(q))),
  { site: 'ATosho', run: async (q) => {
    const r = await torrentFetch('https://animetosho.org/api/search.json?q=' + encodeURIComponent(q) + '&limit=50');
    const j = JSON.parse(r.body);
    return (Array.isArray(j) ? j : []).map((t) => ({ name: t.title || '(no name)', site: 'ATosho', magnet: t.magnet_uri || '',
      torrent: t.torrent_url || '', size: fmtBytes(t.total_size || t.size), seeds: +t.seeders || 0, peers: +t.leechers || 0,
      date: t.timestamp ? new Date(+t.timestamp * 1000).toISOString().slice(0, 10) : '' }));
  } },
  rssIndexer('TokyoT', (q) => ['https://www.tokyotosho.info/rss.php?terms=' + encodeURIComponent(q) + '&type=0']),
  { site: 'Mikan', run: async (q) => {
    const r = await torrentFetch('https://mikanani.me/Api/Search?CombineSearchResults=true&Querystr=' + encodeURIComponent(q));
    const j = JSON.parse(r.body);
    return ((j && j.substitles) || []).map((t) => ({ name: t.Title || '(no name)', site: 'Mikan', magnet: t.MagnetUri || '',
      size: fmtBytes(t.ContentFileSize), seeds: 0, peers: 0, date: t.PublishDate ? String(t.PublishDate).slice(0, 10) : '' }));
  } },
  { site: 'SubsP', run: async (q) => {
    const r = await torrentFetch('https://subsplease.org/api/?mode=search&s=' + encodeURIComponent(q));
    const j = JSON.parse(r.body); const out = [];
    if (j && j.episodes) for (const k of Object.keys(j.episodes)) {
      const ep = j.episodes[k];
      (ep.downloads || []).forEach((d) => out.push({ name: (ep.show_name || k) + ' - ' + (ep.episode || ''), site: 'SubsP',
        magnet: d.magnet || '', size: '', seeds: 0, peers: 0, date: ep.release_date ? String(ep.release_date).slice(0, 10) : '' }));
    }
    return out;
  } },
  rssIndexer('Erai', () => ['https://raw.githubusercontent.com/erai-raws/erai-raws/master/rss.xml'], true),
  rssIndexer('AcgRip', (q) => ['https://acg.rip/.api/rss.xml?q=' + encodeURIComponent(q)]),
  { site: 'EZTV', run: async (q) => {
    let lastErr = null;
    for (const d of ['https://eztvx.to', 'https://eztv.re']) {
      try {
        const r = await torrentFetch(d + '/api/eztvsearch.json?q=' + encodeURIComponent(q) + '&limit=50', null, 9000);
        const j = JSON.parse(r.body);
        return (j.torrent_list || []).map((t) => ({ name: t.filename || t.title || '(no name)', site: 'EZTV', magnet: t.magnet_uri || '',
          size: fmtBytes(t.size_bytes), seeds: +t.seeds || 0, peers: +t.peers || 0,
          date: t.date_released_unix ? new Date(t.date_released_unix * 1000).toISOString().slice(0, 10) : '' }));
      } catch (e) { lastErr = e; }
    }
    throw lastErr || new Error('EZTV 실패');
  } },
  rssIndexer('ShowRSS', () => ['https://showrss.info/other/all/shows.rss'], true)
];
ipcMain.handle('torrent:search', async (_e, payload) => {
  const { query } = payload || {};
  const q = String(query || '').trim();
  if (!q) return { ok: false, error: '검색어를 입력해 주세요.' };
  const jobs = TORRENT_INDEXERS.map((ix) => ix.run(q).then((items) => ({ site: ix.site, items })).catch((e) => ({ site: ix.site, error: String(e && e.message || e) })));
  const settled = await Promise.all(jobs);
  const seen = new Set(); const items = []; const failed = [];
  for (const s of settled) {
    if (s.error) { failed.push(s.site); continue; }
    for (const it of s.items || []) {
      if (!it.magnet && !it.torrent) continue;
      const h = torrentHash(it.magnet) || it.torrent || it.name;
      if (seen.has(h)) continue;
      seen.add(h); items.push(it);
    }
  }
  items.sort((a, b) => (b.seeds - a.seeds) || String(b.date).localeCompare(String(a.date)));
  todaLogLine('[torrent] 검색 "' + q + '" 결과 ' + items.length + '개' + (failed.length ? ' 실패 ' + failed.join(',') : ''));
  return { ok: true, items: items.slice(0, 200), failed, indexerCount: TORRENT_INDEXERS.length };
});
/* 결과 클릭 = 마그넷 기본 앱으로 열기. 별도 연동 설정은 두지 않는다. */
ipcMain.handle('torrent:openMagnet', async (_e, payload) => {
  const { magnet } = payload || {};
  if (!magnet || !/^(magnet:|https?:)/i.test(magnet)) return { ok: false, error: '마그넷 링크가 없어요.' };
  try { await shell.openExternal(magnet); todaLogLine('[torrent] 마그넷 기본 앱으로 열기'); return { ok: true, via: 'magnet' }; }
  catch (err) { return { ok: false, error: '마그넷을 열지 못했어요. 마그넷 기본 앱이 지정돼 있는지 확인해 주세요.' }; }
});
