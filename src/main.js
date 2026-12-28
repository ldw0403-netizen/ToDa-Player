const { app, BrowserWindow, dialog, ipcMain, Tray, Menu, nativeImage, shell, protocol, net: electronNet, session } = require('electron');
const { pathToFileURL } = require('url');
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


/* NAS 릴레이 세션 레지스트리: 자격증명·쿠키는 메인 프로세스에만 둔다(재생목록·localStorage 미노출).
   항목 url = http://127.0.0.1:47821/nasfile/<세션>/<파일명> — 릴레이가 인증 헤더와 Range를 대신 붙인다. */
const nasSessions = new Map();
setInterval(() => { const now = Date.now(); for (const [k, v] of nasSessions) if (v.expires < now) nasSessions.delete(k); }, 60 * 1000).unref();
function nasSessionTouch(h) { const s = nasSessions.get(h); if (s) { s.expires = Date.now() + 30 * 60 * 1000; return s; } return null; }

const APP_NAME = 'ToDa Player';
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
  hwdec: 'auto', nasProtocol: 'smb', subtitleEffect: 'karaoke', subtitleColor: '#159B06', subtitleTextColor: '#ffffff', subtitleBgOpacity: 0, subtitlePos: 92, subtitleMode: 'existing', nasUrl: '', mornyeFolder: '', aiModel: 'muse-ember', apiKey: '', apiKeys: {}, opensubKey: '', whisperSaveDir: '', aiSaveDir: '', opensubSaveDir: '', inviteLink: '', inviteCode: '9URTOM', upscaleModel: 'sharp', upscaleStrength: 35, brightness: 100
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
function ytDlpPath() { const f = path.join(engineDir(), 'yt-dlp.exe'); return fs.existsSync(f) ? f : null; }
function resolveBinaryPath(name){const f=path.join(engineDir(),name+'.exe');return fs.existsSync(f)?f:name+'.exe';} function ffmpegPath(){return resolveBinaryPath('ffmpeg');}
function enginePath() {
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
function extractEmbeddedSubtitle(file, relIdx, cb) {
  const proc = spawn(ffmpegPath(), ['-hide_banner', '-loglevel', 'error', '-i', file, '-map', '0:s:' + relIdx, '-f', 'srt', 'pipe:1'], { windowsHide: true });
  let out = ''; let done = false;
  const finish = (cues) => { if (done) return; done = true; clearTimeout(killer); cb(cues); };
  const killer = setTimeout(() => { try { proc.kill('SIGKILL'); } catch {} todaLogLine('[subtitle] 내장 자막 추출 타임아웃 strack=' + relIdx + ' ' + file); finish([]); }, 20000);
  proc.stdout.on('data', (d) => { out += d; if (out.length > 8 * 1024 * 1024) { try { proc.kill('SIGKILL'); } catch {} } });
  proc.on('error', () => finish([]));
  proc.on('close', () => { const cues = parseSrtText(out); todaLogLine('[subtitle] 내장 자막 추출 strack=' + relIdx + ' cues=' + cues.length + ' ' + file); finish(cues); });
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
  createSplash();
  mainWindow = new BrowserWindow({
    width: 1320, height: 820, minWidth: 960, minHeight: 600, show: false,
    backgroundColor: '#05070a', title: APP_NAME, icon: assetPath('icon-256.png'),
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false }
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
  videoWindow.loadURL('about:blank');
  subtitleWindow = new BrowserWindow({ parent: mainWindow, frame: false, transparent: true, resizable: false, movable: false, minimizable: false, maximizable: false, show: false, skipTaskbar: true, focusable: false, alwaysOnTop: true, hasShadow: false, webPreferences: { contextIsolation: true, nodeIntegration: false } });
  subtitleWindow.setIgnoreMouseEvents(true);
  // 자막 오버레이: 줄 위치를 setBottom(컨트롤바+12px)로 제어, 이동에 transition 적용 (이슈 4)
  subtitleWindow.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(`<!doctype html><style>html,body{margin:0;background:transparent;overflow:hidden;font-family:Segoe UI,Malgun Gothic,sans-serif}#line{position:absolute;left:4%;right:4%;bottom:12px;text-align:center;font-weight:800;line-height:1.35;font-size:34px;word-break:keep-all;white-space:pre-wrap;text-shadow:0 2px 8px #000,0 0 3px #000;transition:bottom .3s ease,padding .15s,background .15s}#line.pad{padding:2px 10px;border-radius:8px}.w{color:#fff;transition:color .12s,transform .12s;display:inline-block}.w.on{color:var(--c,#2dd4bf)}.w.pop{transform:scale(1.14)}.w.grad{color:transparent;-webkit-background-clip:text;background-clip:text;text-shadow:none;filter:drop-shadow(0 2px 3px rgba(0,0,0,.9))}</style><div id="line"></div><script>window.setBottom=(px)=>{document.getElementById('line').style.bottom=Math.max(4,Math.round(px))+'px'};window.setKaraoke=(d)=>{const el=document.getElementById('line');el.style.fontSize=d.size+'px';el.style.setProperty('--c',d.color);el.style.color=d.textColor||'#fff';if(d.bgOpacity>0){el.classList.add('pad');el.style.background='rgba(0,0,0,'+(d.bgOpacity/100)+')'}else{el.classList.remove('pad');el.style.background='transparent'}const words=(d.text||'').split(/\\s+/).filter(Boolean);const active=Math.min(words.length,Math.ceil(words.length*d.progress));el.innerHTML=words.map((w,i)=>{if(d.effect==='gradient'){const local=Math.max(0,Math.min(1,d.progress*words.length-i));const pct=Math.round(local*100);return '<span class="w grad" style="background-image:linear-gradient(90deg,'+(d.color||'#159B06')+' 0%,#2ee66b '+Math.max(0,pct-18)+'%,#facc15 '+pct+'%,#fff '+pct+'%,#fff 100%)">'+w.replace(/[&<>]/g,'')+'</span>'}return '<span class="w'+(d.effect!=='none'&&i<active?' on':'')+(d.effect==='pop'&&i===active-1?' pop':'')+'">'+w.replace(/[&<>]/g,'')+'</span>'}).join(' ')};<\/script>`));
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
  const px = Math.round(((videoBounds && videoBounds.controlsH) || 0) + 12);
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
    '--no-osc', '--keep-open=yes', '--ytdl=yes', `--script-opts=ytdl_hook-ytdl_path=${path.join(engineDir(), 'yt-dlp.exe')}`, '--ytdl-format=bestvideo[height<=2160]+bestaudio/best',
    // v1.3.3 [패치1] mpv의 ytdl_hook(yt-dlp) 요청에도 동일 UA 고정
    `--ytdl-raw-options=user-agent=${YT_USER_AGENT}`,
    '--vo=gpu', '--gpu-api=opengl', '--scale=ewa_lanczossharp', '--cscale=ewa_lanczossharp', '--demuxer-max-bytes=512MiB', '--demuxer-max-back-bytes=128MiB', '--cache=yes', '--msg-level=all=v', `--hwdec=${settings.hwdec === 'software' ? 'no' : settings.hwdec === 'hardware' ? 'yes' : 'auto-safe'}`,   /* v1.4.7 [섹션2] auto(폴백 허용)/hw(강제)/sw(강제) 3단 모드 */
    '--ao=wasapi', `--audio-exclusive=${settings.audioMode === 'exclusive' ? 'yes' : 'no'}`,
    `--volume=${settings.volume}`, `--speed=${settings.speed}`
  ];
  if (!settings.hdrOn || settings.hdrMode === 'off') args.push('--target-colorspace-hint=no');   // v1.6.4 HDR 끄기(기본)
  else if (settings.hdrMode === 'passthrough') args.push('--target-colorspace-hint=yes');
  else if (settings.hdrMode === 'tonemap') args.push('--target-colorspace-hint=no', '--tone-mapping=auto');
  else args.push('--target-colorspace-hint=auto');
  if (settings.audioMode === 'passthrough') args.push('--audio-exclusive=yes', '--audio-spdif=ac3,eac3,dts,dts-hd,truehd');
  return args;
}
function startMpv() {
  if (mpvProcess) return true;
  const exe = enginePath();
  if (!exe) { sendEvent({ type: 'engine-missing' }); return false; }
  positionVideoWindow();
  mpvProcess = spawn(exe, mpvArgs(), { windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
  mpvProcess.stderr.on('data', (d) => { sendEvent({ type: 'log', message: String(d).slice(0, 500) }); try{fs.appendFileSync(logFilePath(), String(d));}catch{} });
  mpvProcess.on('exit', (code) => { mpvProcess = null; mpvReady = false; setTray('stopped'); sendEvent({ type: 'engine-exit', code }); });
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
  positionVideoWindow();
  mpvCommand(['loadfile', file, 'replace']);
  // Same-name sidecar subtitle has priority: movie.mkv -> movie.smi/.srt/.ass/.ssa/.vtt
  try {
    const dir = path.dirname(file); const base = path.basename(file, path.extname(file));
    const lrc = path.join(dir, base + '.lrc');
    if (fs.existsSync(lrc)) { const cues = fs.readFileSync(lrc, 'utf8').split(/\r?\n/).map((l) => { const m = l.match(/\[(\d+):(\d+(?:\.\d+)?)\](.*)/); return m ? { start: Number(m[1]) * 60 + Number(m[2]), text: m[3].replace(/<\d+:\d+(?:\.\d+)?>/g, '').trim() } : null; }).filter(Boolean); sendEvent({ type: 'lyrics', cues }); }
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
  mpvCommand(['set_property', 'sub-pos', settings.subtitlePos || 92]);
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
function scanFolder(dir, depth = 0, out = []) {
  if (depth > 2 || out.length >= 500) return out;
  let entries = [];
  try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return out; }
  for (const e of entries) {
    const full = path.join(dir, e.name);
    if (e.isDirectory()) scanFolder(full, depth + 1, out);
    else if (VIDEO_EXTS.has(path.extname(e.name).toLowerCase())) out.push(full);
    if (out.length >= 500) break;
  }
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

if (!app.requestSingleInstanceLock()) { app.quit(); }
app.on('second-instance', () => { if (mainWindow) { if (mainWindow.isMinimized()) mainWindow.restore(); mainWindow.focus(); } });
app.whenReady().then(() => {
  const http = require('http');
  const mime = { '.html':'text/html', '.css':'text/css', '.js':'text/javascript', '.png':'image/png', '.svg':'image/svg+xml' };
  const localServer = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://127.0.0.1');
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
        const q = new URLSearchParams({ api: 'SYNO.FolderSharing.Download', version: '2', method: 'download', mode: '"download"', _sharing_id: JSON.stringify(sess.linkId), path: JSON.stringify([info.path]) });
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
      res.writeHead(500); res.end();
      return;
    }
    if (url.pathname === '/subtitle') {
      const file = url.searchParams.get('file') || '';
      const strackParam = url.searchParams.get('strack');
      if (strackParam != null && strackParam !== '') {
        const relIdx = Math.max(0, Number(strackParam) || 0);
        let replied = false;
        res.on('close', () => { replied = true; });
        extractEmbeddedSubtitle(file, relIdx, (cues) => {
          if (replied) return; replied = true;
          try { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ side: null, cues, embedded: cues.length > 0, embeddedTrack: relIdx })); } catch {}
        });
        return;
      }
      const base = file.replace(/\.[^.]+$/, '');
      const side = ['.smi','.srt','.ass','.ssa','.vtt','.lrc'].map((e) => base + e).find((x) => fs.existsSync(x)) || (fs.existsSync(file) && /\.(smi|srt|ass|ssa|vtt|lrc)$/i.test(file) ? file : null);
      let cues = [];
      if (side) {
        let text = fs.readFileSync(side);
        try { text = new TextDecoder('utf-8', { fatal: true }).decode(text); } catch { text = new TextDecoder('euc-kr').decode(text); }
        if (/\.lrc$/i.test(side)) {
          text.split(/\r?\n/).forEach((l) => { const m = l.match(/\[(\d+):(\d+(?:\.\d+)?)\](.*)/); const txt = m ? m[3].replace(/<\d+:\d+(?:\.\d+)?>/g, '').replace(/\[\d+:\d+(?:\.\d+)?\]/g, '').replace(/^\s*v\d+\s*:\s*/i, '').trim() : '';
            const words = [];
            if (m) { const wre = /<(\d+):(\d+(?:\.\d+)?)>([^<]*)/g; let wm; while ((wm = wre.exec(m[3]))) { const wt = wm[3].replace(/^\s*v\d+\s*:\s*/i, ''); if (wt.trim()) words.push({ t: Number(wm[1]) * 60 + Number(wm[2]), text: wt }); } }
            if (m && txt) { let pos = 0; words.forEach((w) => { const core = w.text.trim(); const idx = txt.indexOf(core, pos); if (idx >= 0) { const sp = /^[ \t]+/.exec(txt.slice(idx + core.length)); w.text = core + (sp ? sp[0] : ''); pos = idx + core.length; } }); cues.push({ start: Number(m[1]) * 60 + Number(m[2]), end: 0, text: txt, words: words.length ? words : undefined }); } });
          cues.sort((a, b) => a.start - b.start);
          cues.forEach((c, i) => { c.end = cues[i + 1] ? cues[i + 1].start : c.start + 5; });
        } else if (/\.(ass|ssa)$/i.test(side)) {
          const tc = (t) => { const m = String(t).trim().match(/(\d+):(\d+):(\d+(?:\.\d+)?)/); return m ? +m[1] * 3600 + +m[2] * 60 + +m[3] : 0; };
          text.split(/\r?\n/).forEach((l) => {
            if (!/^Dialogue:/i.test(l)) return;
            const parts = l.slice(l.indexOf(':') + 1).split(',');
            if (parts.length < 10) return;
            const txt = parts.slice(9).join(',').replace(/\{[^}]*\}/g, '').replace(/\\N/g, ' ').trim();
            if (txt) cues.push({ start: tc(parts[1]), end: tc(parts[2]), text: txt });
          });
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
          const relIdx = subs.findIndex((t) => t.default && !t.bitmap);
          const useIdx = relIdx >= 0 ? relIdx : subs.findIndex((t) => !t.bitmap);
          if (useIdx < 0) { replyJson({ side: null, cues: [] }); return; }
          extractEmbeddedSubtitle(file, useIdx, (embeddedCues) => {
            replyJson({ side: null, cues: embeddedCues, embedded: embeddedCues.length > 0, embeddedTrack: embeddedCues.length ? useIdx : undefined });
          });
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
            const txt = l.replace(/\[\d+:\d+(?:\.\d+)?\]/g, '').replace(/<\d+:\d+(?:\.\d+)?>/g, '').trim();
            if (stamps.length && txt) stamps.forEach((m) => timed.push({ start: Number(m[1]) * 60 + Number(m[2]), end: 0, text: txt }));
          });
          if (timed.length) {
            timed.sort((a, b) => a.start - b.start);
            timed.forEach((c, i) => { c.end = timed[i + 1] ? timed[i + 1].start : (dur > c.start ? Math.min(dur, c.start + 5) : c.start + 5); });   // v1.5.6 마지막 줄은 곡 끝을 넘기지 않게
            return finish(timed);
          }
          const lines = raw.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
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
      const probe = spawn(ff, ['-hide_banner','-i',file], { windowsHide: true }); let pout = '';
      const probeKiller = setTimeout(() => { probeKilled = true; try { probe.kill('SIGKILL'); } catch {} replyErr('PROBE_TIMEOUT', '파일 진단이 6초 안에 끝나지 않아요. 네트워크 드라이브·파일 상태를 확인해 주세요.'); }, 6000);
      const abortProbe = () => { clearTimeout(probeKiller); try { probe.kill('SIGKILL'); } catch {} };
      res.on('close', () => { probeKilled = true; abortProbe(); });   // 탐색 중 클라이언트 이탈 시 프로브 종료 + 이후 스트림 spawn 차단
      probe.stderr.on('data', (d) => pout += d);
      probe.on('error', () => { clearTimeout(probeKiller); replyErr('PROBE_SPAWN_FAILED', 'ffmpeg 엔진을 실행하지 못했어요. (경로: ' + ff + ')'); return; });
      probe.on('close', () => {
        clearTimeout(probeKiller);
        if (probeKilled || probeReplied) return;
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
        const isHdr = !!(vLine && /(bt2020|smpte2084|arib-std-b67|yuv420p10|yuv422p10|yuv444p10)/.test(vLine));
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
        const venc = !hasVideo ? ['-vn'] : isH264 ? ['-c:v','copy'] : (settings.hwdec === 'software' ? ['-c:v','libx264','-preset','ultrafast','-crf','23','-pix_fmt','yuv420p','-g','48'] : ['-c:v','h264_nvenc','-preset','p1','-cq','23','-pix_fmt','yuv420p','-g','48']);
        res.writeHead(200, { 'Content-Type': hasVideo ? 'video/mp4' : 'audio/aac', 'Cache-Control': 'no-store' });
        /* v1.6.0 1초 단위 fMP4 프래그먼트: 키프레임(최대 10초)까지 기다리지 않고
           브라우저가 바로 재생을 시작하게 한다(copy 경로도 로컬 실측 무해). */
        const passCopy = audioMode === 'passthrough' && aLine0 && !isAac && !adelay && BROWSER_AUDIO.has(aCodec);
        const outArgs = hasVideo ? ['-avoid_negative_ts','make_zero','-movflags','frag_keyframe+empty_moov+default_base_moof' + (passCopy ? '+delay_moov' : ''),'-frag_duration','1000000','-f','mp4','pipe:1'] : ['-f','adts','pipe:1'];
        let current = null;
        let clientGone = false;   // v1.4.7 [패치 1-2] 시크·전환 경합 방어: 클라이언트가 이미 떠났으면
                                   // 폴백으로 새로 spawn되는 SW 프로세스도 즉시 정리한다(좀비 누수 차단).
        const SW_V = ['-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '23', '-pix_fmt', 'yuv420p', '-g', '48'];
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
            : (forceSw || settings.hwdec === 'software' || copyPath || !hasVideo ? [] : ['-hwaccel', 'auto']);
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
    createWindows();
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
  Menu.setApplicationMenu(null); migratePortableData(); loadState(); todaLogLine('[start] ToDa Player v1.7.0 userData=' + app.getPath('userData') + ' portableDir=' + (portableDir || '(없음)') + ' hwdec=' + settings.hwdec + ' ffmpeg=' + ffmpegPath());
});
app.on('window-all-closed', () => app.quit());
app.on('before-quit', stopMpv);

/* v1.6.4 스크린샷 즉시 저장: 렌더러 PNG 바이트를 다운로드/ToDaPlayer에 바로 쓴다.
   브라우저 다운로드 매니저를 거치지 않아 2~3초 지연이 사라진다. */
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
ipcMain.handle('state:get', () => ({ settings, recent, engine: enginePath(), version: app.getVersion() }));
ipcMain.handle('recent:clear', () => { recent = []; saveState(); return { ok: true }; });
/* v1.5.6 최근 재생 복구: 렌더러 로컬 재생(/stream 직접)은 메인 playFile(addRecent)을
   거치지 않아 최근 목록이 영영 비어 있었다. 재생 시작 시 렌더러가 이 IPC로 쌓는다. */
ipcMain.handle('recent:add', (_e, file) => { const f = String(file || '').trim(); if (f && !/^(youtube:|nasfolder:)/.test(f)) addRecent(f); return recent; });
ipcMain.handle('settings:save', (_e, next) => {
  const patch = { ...(next || {}) };
  for (const k of ['jackettUrl', 'jackettKey', 'qbitUrl', 'qbitUser', 'qbitPass']) delete patch[k];
  // v1.5.3 Mornye 경로 보존: 렌더러가 옛 state.settings 전체를 보내도
  // 메인에서 기억한 mornyeFolder를 빈 값/누락으로 덮지 않는다.
  if (!String(patch.mornyeFolder || '').trim()) patch.mornyeFolder = readMornyeFolder();
  settings = { ...settings, ...patch }; saveState(); applySettingsToMpv(); return settings;
});
ipcMain.handle('dialog:openFiles', async () => {
  const r = await dialog.showOpenDialog(mainWindow, { properties: ['openFile', 'multiSelections'], filters: [{ name: '동영상·음악', extensions: [...VIDEO_EXTS].map((e) => e.slice(1)) }, { name: '모든 파일', extensions: ['*'] }] });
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
ipcMain.handle('player:play', (_e, file) => playFile(file));
ipcMain.handle('player:command', (_e, command, value, value2) => {
  if (!mpvProcess && command !== 'stop') startMpv();
  const map = {
    toggle: () => mpvCommand(['cycle', 'pause']), pause: () => mpvCommand(['set_property', 'pause', true]),
    play: () => mpvCommand(['set_property', 'pause', false]), stop: () => { mpvCommand(['stop']); setTray('stopped'); },
    seek: () => mpvCommand(['seek', value, 'absolute']), seekBy: () => mpvCommand(['seek', value, 'relative']),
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
  for (const e of entries) {
    if (e.name.startsWith('.')) continue;
    const full = path.join(dir, e.name);
    if (e.isDirectory()) scanAudioFolder(full, depth + 1, out);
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
  const keyScore = (k) => /localLibraryPath/i.test(k) ? 100 : /download/i.test(k) ? 90 : /library/i.test(k) ? 80 : /(path|dir|folder)/i.test(k) ? 50 : 0;
  const harvest = (node, key, file) => {
    if (typeof node === 'string') {
      const sc = keyScore(key || '');
      if (sc > 0) {
        let v = node.trim();
        // flutter shared_preferences는 app_settings 전체가 JSON 문자열로 들어있을 수 있다
        if (v.startsWith('{')) { try { harvest(JSON.parse(v), key, file); return; } catch {} }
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
      const files = scanAudioFolder(remembered).sort((a, b) => a.localeCompare(b, 'ko'));
      todaLogLine('[mornye] 기억된 폴더 ' + remembered + ' 음원 ' + files.length + '곡');
      if (files.length) return { dir: remembered, via: '기억된 Mornye 폴더', score: 200, files };
    } else {
      todaLogLine('[mornye] 기억된 폴더가 없음 ' + remembered);
    }
  }
  const cands = mornyeConfigCandidates();
  const defaults = [
    [path.join(home, 'Downloads', 'Mornye'), '다운로드/Mornye'],
    [path.join(home, 'Music', 'Mornye'), '내 음악/Mornye'],
    [path.join(home, 'Downloads', 'SpotiFLAC'), '다운로드/SpotiFLAC'],
    [path.join(home, 'Music', 'SpotiFLAC'), '내 음악/SpotiFLAC']
  ];
  for (const [d, via] of defaults) {
    try { if (fs.statSync(d).isDirectory()) cands.push({ dir: d, via, score: 10 }); } catch {}
  }
  // 곡이 실제로 가장 많은 폴더를 고른다(설정 폴더가 비어 있으면 기본 후보가 이긴다)
  let best = null;
  const seen = new Set();
  for (const c of cands.sort((a, b) => b.score - a.score)) {
    const key = c.dir.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    const files = scanAudioFolder(c.dir).sort((a, b) => a.localeCompare(b, 'ko'));
    todaLogLine('[mornye] 후보 ' + c.dir + ' (' + c.via + ') 음원 ' + files.length + '곡');
    if (!best || files.length > best.files.length) best = { ...c, files };
    if (best.files.length > 0 && c.score >= 90) break;
  }
  return best;
}
/* v1.5.1 순서 분리: ① mornye:list = 목록만(앱 실행 없음, 파일선택창 없음)
   ② mornye:launch = 렌더러가 목록을 그린 뒤에만 앱 실행 */
ipcMain.handle('mornye:list', async () => {
  const lib = mornyeLibrary();
  if (!lib) { todaLogLine('[mornye] 라이브러리 폴더를 찾지 못함'); return { ok: false, files: [], remembered: !!readMornyeFolder(), lib: readMornyeFolder(), reason: 'Mornye 라이브러리·다운로드 폴더를 찾지 못했어요.' }; }
  todaLogLine('[mornye] 선택 ' + lib.dir + ' (' + lib.via + ') 음원 ' + lib.files.length + '곡');
  if (lib.files.length) rememberMornyeFolder(lib.dir);
  return { ok: lib.files.length > 0, files: lib.files, lib: lib.dir, via: lib.via, remembered: true, reason: lib.files.length ? '' : '라이브러리 폴더(' + lib.dir + ')에 음원이 없어요.' };
});
/* v1.5.2 Mornye 폴더선택 폴백: 자동 탐색으로 곡을 못 찾았을 때만 폴더선택창(openDirectory).
   파일선택창이 아니다. 지정 경로는 settings.mornyeFolder에 저장해 다음부터 자동. */
/* v1.6.9 Mornye 실행: 설치되어 있으면 실행, 없으면 설치 페이지.
   (기존에는 mornye:launch 핸들러 자체가 없어 버튼이 앱을 못 열었다.) */
ipcMain.handle('mornye:launch', async () => {
  const home = app.getPath('home');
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
  const files = scanAudioFolder(dir).sort((a, b) => a.localeCompare(b, 'ko'));
  todaLogLine('[mornye] 폴더 지정 ' + dir + ' 음원 ' + files.length + '곡 (기억함)');
  return { ok: files.length > 0, files, lib: dir, via: '지정한 Mornye 폴더', reason: files.length ? '' : '지정한 폴더(' + dir + ')에 음원이 없어요. 경로는 기억했어요.' };
});
ipcMain.handle('mornye:open', async () => {   // 구버전 호환 경로(렌더러는 list→launch 분리 경로 사용)
  const lib = mornyeLibrary();
  return { ok: !!(lib && lib.files.length), files: lib ? lib.files : [], lib: lib ? lib.dir : null, via: lib ? lib.via : null, reason: lib && lib.files.length ? '' : 'Mornye 라이브러리에서 곡을 찾지 못했어요.' };
});

/* ============ v1.4.8지푸 [수정2] NAS 통합 목록·재생 IPC ============
   QuickConnect/SMB/WebDAV/FTP/FTPS 연결을 받아 원격 파일 리스트를 반환한다.
   렌더러는 이 리스트를 재생목록에 뿌리고, 항목 클릭 시 url로 바로 재생한다.
   SMB는 UNC 경로를 직접, 나머지는 /nasfile 릴레이 URL을 사용한다. */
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
    sess.files.set(it.name, it);   // 릴레이가 이 파일명을 찾아 인증·Range와 함께 내려준다
    return { ...it, url, handle };
  });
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
  const safeName = rawName.replace(/[<>:\"/\\|?*\x00-\x1f]/g, '_').trim() || 'nas-file';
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
      const { httpRequestStream, httpRequest, FtpClient } = require('./nas');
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
        const q = new URLSearchParams({ api: 'SYNO.FolderSharing.Download', version: '2', method: 'download', mode: '"download"', _sharing_id: JSON.stringify(sess.linkId), path: JSON.stringify([info.path]) });
        const freshHeaders = async () => {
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
ipcMain.handle('nas:open', (_e, url) => { settings.nasUrl = url; saveState(); return playFile(url); });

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
ipcMain.on('player:hideVideo', () => { if (videoWindow) videoWindow.hide(); mpvCommand(['set_property', 'pause', true]); });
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
ipcMain.handle('youtube:download', async (_e, url) => {
  if (!/^https?:\/\//.test(url || '')) return { ok: false, error: '링크를 입력하세요.' };
  const exe = ytDlpPath();
  if (!exe) return { ok: false, error: 'yt-dlp 엔진이 없어요.' };
  const outDir = path.join(app.getPath('downloads'), 'ToDaPlayer');
  fs.mkdirSync(outDir, { recursive: true });
  sendEvent({ type: 'youtube', message: '다운로드 시작: ' + outDir });
  const attempts = [
    ['-f', 'bestvideo[height<=2160][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=2160]+bestaudio/best[height<=2160]/best', '--merge-output-format', 'mp4'],
    ['-f', 'best[height<=1080][vcodec!=none][acodec!=none]/best[vcodec!=none][acodec!=none]'],
    ['-f', 'best[vcodec!=none][acodec!=none]/best']
  ];
  const run = (i) => {
    const args = ['--no-playlist', '--newline', '--no-warnings', '--ffmpeg-location', engineDir(),
      '--user-agent', YT_USER_AGENT, '--add-header', 'Accept-Language:' + YT_ACCEPT_LANGUAGE,   // v1.3.3 [패치1] UA 통일
      '-o', path.join(outDir, '%(title)s.%(ext)s'), ...attempts[i], url];
    const proc = spawn(exe, args, { windowsHide: true });
    let errTail = '';
    proc.stdout.on('data', (d) => sendEvent({ type: 'youtube', message: String(d).trim().split('\n').pop().slice(0, 200) }));
    proc.stderr.on('data', (d) => {
      errTail = (errTail + String(d)).slice(-600);
      try { fs.appendFileSync(logFilePath(), '[yt-dlp] ' + String(d)); } catch {}
    });
    proc.on('error', (e) => sendEvent({ type: 'youtube', message: '다운로드 실행 실패: ' + e.message }));
    proc.on('exit', (code) => {
      if (code === 0) sendEvent({ type: 'youtube', message: '다운로드 완료: ' + outDir });
      else if (i + 1 < attempts.length) { sendEvent({ type: 'youtube', message: '다른 형식으로 다시 시도해요…' }); run(i + 1); }
      else sendEvent({ type: 'youtube', message: '다운로드 실패: ' + (errTail.trim().split('\n').pop() || ('코드 ' + code)).slice(0, 220) });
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
   Muse Ember/Spark·GPT·Grok·Perplexity = OpenAI 호환 chat/completions,
   Claude = Anthropic messages, Gemini = generateContent,
   Papago/DeepL = 자막 텍스트만 뽑아 번역 후 타임스탬프 재조립.
   키는 개인 API 키만 쓰고 앱에 포함하지 않는다. 크레딧 서버는 제거. */
const AI_PROVIDERS = {
  'muse-ember': { label: 'Muse Ember 1.1 실시간', kind: 'openai', url: 'https://api.meta.ai/v1/chat/completions', model: 'muse-ember-1.1' },
  'muse-spark': { label: 'Muse Spark 1.3 고품질', kind: 'openai', url: 'https://api.meta.ai/v1/chat/completions', model: 'muse-spark-1.3' },
  'gpt': { label: 'GPT', kind: 'openai', url: 'https://api.openai.com/v1/chat/completions', model: 'gpt-4o-mini' },
  'grok': { label: 'Grok', kind: 'openai', url: 'https://api.x.ai/v1/chat/completions', model: 'grok-3-mini' },
  'perplexity': { label: 'Perplexity', kind: 'openai', url: 'https://api.perplexity.ai/chat/completions', model: 'sonar' },
  'claude': { label: 'Claude', kind: 'claude', url: 'https://api.anthropic.com/v1/messages', model: 'claude-sonnet-4-20250514' },
  'gemini': { label: 'Gemini', kind: 'gemini', model: 'gemini-2.5-flash' },
  'papago': { label: '네이버 Papago', kind: 'papago' },
  'deepl': { label: 'DeepL', kind: 'deepl' }
};
const AI_SYSTEM = 'Translate subtitle cues to natural spoken Korean. Preserve cue numbers, timestamps, line breaks and SRT format exactly. Output only the translated SRT.';
function aiHttpError(label, status, data) {
  const msg = (data && (data.error && (data.error.message || data.error.type) || data.message || data.errorMessage)) || JSON.stringify(data || {}).slice(0, 300);
  if (status === 401 || status === 403) return label + ' API 키가 거부됐어요(' + status + '). 키를 확인해 주세요: ' + msg;
  if (status === 429) return label + ' 사용 한도·요금 제한에 걸렸어요(429): ' + msg;
  return label + ' 번역 실패(' + status + '): ' + msg;
}
async function aiFetchJson(url, opts) {
  const res = await fetch(url, opts);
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
async function aiTranslateChunk(prov, apiKey, chunk) {
  if (prov.kind === 'openai') {
    const { res, data } = await aiFetchJson(prov.url, { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + apiKey },
      body: JSON.stringify({ model: prov.model, messages: [{ role: 'system', content: AI_SYSTEM }, { role: 'user', content: chunk }] }) });
    if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
    return data.choices?.[0]?.message?.content || '';
  }
  if (prov.kind === 'claude') {
    const { res, data } = await aiFetchJson(prov.url, { method: 'POST', headers: { 'Content-Type': 'application/json', 'x-api-key': apiKey, 'anthropic-version': '2023-06-01' },
      body: JSON.stringify({ model: prov.model, max_tokens: 8192, system: AI_SYSTEM, messages: [{ role: 'user', content: chunk }] }) });
    if (!res.ok) throw new Error(aiHttpError(prov.label, res.status, data));
    return (data.content || []).map((c) => c.text || '').join('');
  }
  if (prov.kind === 'gemini') {
    const url = 'https://generativelanguage.googleapis.com/v1beta/models/' + prov.model + ':generateContent';
    const { res, data } = await aiFetchJson(url, { method: 'POST', headers: { 'Content-Type': 'application/json', 'x-goog-api-key': apiKey },
      body: JSON.stringify({ systemInstruction: { parts: [{ text: AI_SYSTEM }] }, contents: [{ parts: [{ text: chunk }] }] }) });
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
  if (prov.kind === 'deepl') {
    const host = /:fx$/i.test(apiKey) ? 'https://api-free.deepl.com' : 'https://api.deepl.com';
    const out = [];
    for (let i = 0; i < texts.length; i += 40) {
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
    for (const t of texts) {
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
ipcMain.handle('ai:translate', async (e, payload) => {
  const { text, model, apiKey, apiKey2 } = payload || {};
  const prov = AI_PROVIDERS[model] || AI_PROVIDERS['muse-ember'];
  if (!text || !String(text).trim()) return { ok: false, error: '번역할 자막 내용이 없어요.' };
  if (!apiKey) return { ok: false, error: prov.label + ' 개인 API 키를 입력해 주세요. 키는 이 PC에만 저장돼요.' };
  if (prov.kind === 'papago' && !apiKey2) return { ok: false, error: 'Papago는 Client ID와 Client Secret이 둘 다 필요해요.' };
  const sendProgress = (percent, message) => { try { e.sender.send('ai:subtitleProgress', { kind: 'ai', percent: Math.max(0, Math.min(100, Math.round(percent))), message }); } catch {} };
  try {
    sendProgress(0, prov.label + ' 번역 준비 중… 0%');
    let out = '';
    if (prov.kind === 'papago' || prov.kind === 'deepl') {
      const cues = parseSrtBlocks(text);
      if (!cues.length) return { ok: false, error: 'SRT 자막 형식을 읽지 못했어요.' };
      const translated = await aiTranslateTexts(prov, apiKey, apiKey2, cues.map((c) => c.text.replace(/\n/g, ' ')), (done, total) => sendProgress(total ? done / total * 95 : 95, prov.label + ' 번역 중… ' + done + '/' + total + '줄 · ' + Math.round(total ? done / total * 95 : 95) + '%'));
      out = cues.map((c, i) => (i + 1) + '\n' + c.start + ' --> ' + c.end + '\n' + (translated[i] || c.text)).join('\n\n');
    } else {
      const chunks = splitSrtChunks(text, 6000);
      const parts = [];
      for (let i = 0; i < chunks.length; i++) {
        sendProgress(i / chunks.length * 95, prov.label + ' 번역 중… ' + (i + 1) + '/' + chunks.length + '구간 · ' + Math.round(i / chunks.length * 95) + '%');
        parts.push((await aiTranslateChunk(prov, apiKey, chunks[i])).trim());
        sendProgress((i + 1) / chunks.length * 95, prov.label + ' 번역 중… ' + (i + 1) + '/' + chunks.length + '구간 완료 · ' + Math.round((i + 1) / chunks.length * 95) + '%');
      }
      out = parts.join('\n\n');
    }
    if (!out.trim()) return { ok: false, error: prov.label + ' 응답이 비어 있어요.' };
    sendProgress(98, '번역 자막 저장 중… 98%');
    const file = path.join(subtitleSaveDir('ai'), 'ai-subtitle-ko.srt');
    fs.writeFileSync(file, out, 'utf8');
    mpvCommand(['sub-add', file, 'select']);
    sendProgress(100, 'AI 한국어 번역 완료 · 100%');
    todaLogLine('[ai] 번역 완료 model=' + model);
    return { ok: true, file, text: out };
  } catch (err) { return { ok: false, error: String(err && err.message || err) }; }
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
  const res = await fetch(url, { headers: { 'User-Agent': 'ToDaPlayer v1.7.0' } });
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
ipcMain.handle('ai:whisperDownload', async (e, force) => {
  const dir = path.join(app.getPath('userData'), 'whisper');
  fs.mkdirSync(dir, { recursive: true });
  const send = (msg) => { try { e.sender.send('ai:whisperProgress', { message: msg }); } catch {} };
  try {
    if (force) { const removed = whisperCleanExisting(dir); send('기존 Whisper 파일 삭제: ' + (removed.length ? removed.join(', ') : '없음')); todaLogLine('[whisper] 강제 다시 받기 삭제=' + removed.join(',')); }
    let st = whisperStatusInfo();
    if (!st.engine) {
      send('Whisper 엔진 받는 중…');
      const relRes = await fetch('https://api.github.com/repos/ggml-org/whisper.cpp/releases?per_page=30', { headers: { 'User-Agent': 'ToDaPlayer v1.7.0', Accept: 'application/vnd.github+json' } });
      if (!relRes.ok) throw new Error('엔진 릴리스 조회 실패(' + relRes.status + ')');
      const releases = await relRes.json();
      let asset = null;
      for (const rel of releases) { asset = (rel.assets || []).find((a) => a.name === 'whisper-bin-x64.zip'); if (asset) break; }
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
  return { 'Api-Key': apiKey, 'User-Agent': 'ToDaPlayer v1.7.0', Accept: 'application/json', 'Content-Type': 'application/json' };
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
    const subRes = await fetch(data.link, { headers: { 'User-Agent': 'ToDaPlayer v1.7.0' } });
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
    const res = await fetch(url, { ...(opts || {}), signal: ctrl.signal, headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) ToDaPlayer v1.7.0', Accept: '*/*', ...((opts && opts.headers) || {}) } });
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
