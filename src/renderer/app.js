/* ToDa Player v1.0.9 - renderer
   이슈 1: 더보기/화면비율/우클릭 메뉴 → position:fixed 팝업 + 경계 flip + 외부클릭/ESC 닫힘
   이슈 2: 전체화면 IPC 동기화 + dblclick/우클릭/키보드 + 컨트롤바 자동 숨김
   이슈 3: 화면비율 메뉴가 <video> 스타일(object-fit/aspect-ratio)에 즉시 반영
   이슈 4: 자막 레이어 bottom:calc(var(--controls-h)+12px) + 크기(px)/색상/배경 설정 저장
   이슈 5: 하단 컨트롤바 KMPlayer 스타일(전체 폭 + 상단 시크바)
   이슈 6: 종료 버튼(IPC app:quit) + 속도 [-]/[+] (0.25x 단위, 0.5~3.0, 토스트)
   이슈 7: 창 축소 시 요소 이탈 방지 (CSS 참조)
   기존 버그 수정: musicToggle 미존재 TypeError(하단 UI 전체 무반응의 원인),
   toda.command([...]) 배열 호출 무효, 입력 중 단축키 오동작, mpv 모드 ±10초 무반응 등 */
const $ = (id) => document.getElementById(id);
const castState = { active: false, device: '', deviceObj: null, kind: '', playing: false, timer: null, volume: -1, connecting: false, phase: '', pct: -1, gen: 0, internalPlay: false, wasPaused: false };
const state = { settings: {}, recent: [], files: [], current: null, duration: 0, position: 0, paused: true, info: {}, cue: { text: '', start: 0, end: 0 }, fs: false, muted: false, miniPip: false, seekBase: 0, realDuration: 0, srcSwitching: false, audioSync: 0, chapters: [], audioTrack: 0, subtitleTrack: -1, tracks: null };
const fallback = $('fallbackVideo');
let controlsVisible = true, idleTimer = null, boundsTimer = null, toastTimer = null;
let locked = false, night = false, ontop = false, abA = null, abB = null, abFile = null, abCooldownUntil = 0, rot = 0, zoom = 0, trackFlip = false;
let subPanel = null;


/* 제목 마퀴: 칸보다 긴 제목만 오른쪽에서 왼쪽으로 흘러 전부 보이게 */
function setMarqueeText(el, text) {
  if (!el) return;
  el.innerHTML = '';
  const span = document.createElement('span'); span.className = 'mq'; span.textContent = text;
  el.appendChild(span);
  // 유튜브 목록 행처럼 아직 DOM에 붙기 전에 호출되면 clientWidth가 0이라
  // 마퀴 판정이 영영 실패한다. 붙어 너비가 잡힐 때까지 프레임 단위로 재측정한다.
  let tries = 0;
  const measure = () => {
    if (!span.isConnected || !el.clientWidth) {
      if (++tries < 60) requestAnimationFrame(measure);
      return;
    }
    if (span.scrollWidth > el.clientWidth + 2) {
      const w = span.scrollWidth;
      span.textContent = text + '   \u2022   ' + text + '   \u2022   ';
      span.style.animationDuration = Math.max(8, (w + 40) / 28) + 's';
      span.classList.add('scroll');
    }
  };
  requestAnimationFrame(measure);
}

function toast(msg) { const t = $('toast'); t.textContent = msg; t.classList.add('show'); clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.remove('show'), 2200); if (window.toda && typeof mpvMode === 'function' && mpvMode()) window.toda.command('osd', String(msg)).catch(() => {}); }
function baseName(p) { const b = String(p).split(/[\\/]/).pop(); try { return decodeURIComponent(b); } catch { return b; } }
/* v1.5.1 재생 버튼 아이콘: 글리프(▶) 베어링 때문에 중심이 어긋나 SVG로 정중앙 고정 */
function setPlayIcon(paused) {
  const b = $('playBtn'); if (!b) return;
  b.innerHTML = paused
    ? '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5v14l11-7z" fill="currentColor"/></svg>'
    : '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 5h4v14H7zM13 5h4v14h-4z" fill="currentColor"/></svg>';
  b.dataset.state = paused ? 'play' : 'pause';
}
function esc(s) { return String(s).replace(/[&<>]/g, ''); }
function fmt(sec) { if (!isFinite(sec) || sec < 0) sec = 0; const h = Math.floor(sec / 3600), m = Math.floor(sec % 3600 / 60), s = Math.floor(sec % 60); return (h ? String(h).padStart(2, '0') + ':' : '') + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0'); }
// mpv 엔진(URL 재생) 모드: HTML5 폴백 <video>가 보일 때는 페이지 내부 처리
function mpvMode() { return window.toda && fallback.style.display !== 'block'; }

/* ============ 팝업 메뉴 시스템 (이슈 1) ============ */
let activePopup = null;
function closePopup() { if (activePopup) { activePopup.remove(); activePopup = null; } }
function registerPopup(el, owner) { closePopup(); el._owner = owner || null; activePopup = el; }
document.addEventListener('mousedown', (e) => {
  if (!activePopup) return;
  if (activePopup.contains(e.target)) return;
  if (e.target.closest && e.target.closest('#moreBtn,#aspectBtn')) return;
  closePopup();
}, true);
window.addEventListener('resize', closePopup);

function buildMenu(items, title) {
  const m = document.createElement('div');
  m.className = 'popup-menu';
  m.addEventListener('mousedown', (e) => e.stopPropagation());
  m.addEventListener('click', (e) => e.stopPropagation());
  if (title) {
    const head = document.createElement('div'); head.className = 'menu-head';
    const t = document.createElement('span'); t.textContent = title;
    const x = document.createElement('button'); x.textContent = '✕'; x.title = '닫기';
    x.onclick = () => closePopup();
    head.appendChild(t); head.appendChild(x); m.appendChild(head);
  }
  const setAccState = (btn, body, open) => {
    body.hidden = !open;
    const arrow = btn.querySelector(':scope > .arrow');
    if (arrow) arrow.textContent = open ? '▾' : '▸';
    btn.setAttribute('aria-expanded', open ? 'true' : 'false');
    if (!open) body.querySelectorAll(':scope .menu-acc-body').forEach((x) => { x.hidden = true; if (x._accBtn) { const a = x._accBtn.querySelector(':scope > .arrow'); if (a) a.textContent = '▸'; x._accBtn.setAttribute('aria-expanded', 'false'); } });
  };
  const addItem = (it, parent) => {
    if (it.sep) { const sep = document.createElement('div'); sep.className = 'menu-sep'; parent.appendChild(sep); return; }
    if (it.labelOnly) { const lab = document.createElement('div'); lab.className = 'menu-label'; lab.textContent = it.label; parent.appendChild(lab); return; }
    const b = document.createElement('button');
    b.className = 'menu-item' + (it.danger ? ' danger' : '');
    const chk = document.createElement('span'); chk.className = 'chk'; chk.textContent = it.checked ? '✓' : '';
    const lab = document.createElement('span'); lab.textContent = it.label;
    b.appendChild(chk); b.appendChild(lab);
    if (it.children) {
      const arrow = document.createElement('span'); arrow.className = 'arrow'; arrow.textContent = '▸';
      b.appendChild(arrow);
      const body = document.createElement('div'); body.className = 'menu-acc-body'; body.hidden = true;
      body._accBtn = b; b.setAttribute('aria-expanded', 'false');
      it.children.forEach((c) => addItem(c, body));
      b.onclick = () => {
        const willOpen = body.hidden;
        // v1.5.3 같은 부모의 형제 아코디언만 닫는다. 조상(예: 재생)을 닫으면
        // 안에 든 북마크/챕터 목록이 펼쳐져도 보이지 않던 결함과 화살표 어긋남을 함께 막는다.
        parent.querySelectorAll(':scope > .menu-acc-body').forEach((x) => { if (x !== body && x._accBtn) setAccState(x._accBtn, x, false); });
        setAccState(b, body, willOpen);
        if (m._anchor) requestAnimationFrame(() => placePopup(m, m._anchor.x, m._anchor.y, m._anchor.dir));
      };
      parent.appendChild(b); parent.appendChild(body);
      return;
    }
    b.onclick = () => {
      /* v1.5.4 체크 표시: 토글은 같은 곳 다시 누르면 해제, 라디오(EQ·화면비율)는
         다른 곳으로 체크가 이동한다. 기존에는 모든 keepOpen 항목에 무조건 ✓를
         찍어 토글 해제가 표시되지 않았다. */
      if (it.keepOpen) {
        if (it.toggle) chk.textContent = chk.textContent ? '' : '✓';
        else if (it.radio && parent.classList && parent.classList.contains('menu-acc-body')) {
          parent.querySelectorAll(':scope > .menu-item .chk').forEach((c) => { c.textContent = ''; });
          chk.textContent = '✓';
        }
      }
      if (!it.keepOpen) closePopup();
      if (it.action) it.action();
    };
    parent.appendChild(b);
  };
  items.forEach((it) => addItem(it, m));
  return m;
}
// position:fixed + 화면 하단/우측 경계를 넘으면 위/왼쪽으로 flip (이슈 1)
function placePopup(el, ax, ay, dir) {
  el.style.left = '0px'; el.style.top = '0px';
  const w = el.offsetWidth || 200, h = el.offsetHeight || 40;
  let y = dir === 'up' ? ay - h - 8 : ay + 8;
  if (y < 8) y = ay + 8;
  if (y + h > window.innerHeight - 8) y = Math.max(8, window.innerHeight - h - 8);
  let x = ax;
  if (x + w > window.innerWidth - 8) x = window.innerWidth - w - 8;
  if (x < 8) x = 8;
  el.style.left = Math.round(x) + 'px'; el.style.top = Math.round(y) + 'px';
}
function showMenuAt(el, ax, ay, dir, owner) {
  el._anchor = { x: ax, y: ay, dir };
  el.classList.add('measuring');
  document.body.appendChild(el);
  placePopup(el, ax, ay, dir);
  el.classList.remove('measuring');
  registerPopup(el, owner);
}
function openMenu(anchor, items, title) { const r = anchor.getBoundingClientRect(); showMenuAt(buildMenu(items, title), r.left, r.top, 'up', anchor); }
function openMenuAt(x, y, items) { showMenuAt(buildMenu(items), x, y, 'down', null); }

/* ============ 화면비율 (이슈 3) ============ */
/* v1.6.0 화면비율 목록 통일: 설정 select와 메인 우측 상단 메뉴·더보기 영상보정이
   같은 ASPECTS(12개, 같은 순서)를 쓴다. 설정 select는 이 목록으로 다시 채운다. */
const ASPECTS = [
  { id: 'original', label: '원본 비율' }, { id: 'fit', label: '화면 맞춤' },
  { id: 'fill', label: '화면 채우기' }, { id: 'full', label: '꽉 찬 화면' }, { id: 'stretch', label: '늘리기' },
  { id: '16:9', label: '16:9' }, { id: '4:3', label: '4:3' }, { id: '21:9', label: '21:9' },
  { id: '2.35:1', label: '2.35:1' }, { id: '2.39:1', label: '2.39:1' },
  { id: '1.85:1', label: '1.85:1' }, { id: '1:1', label: '1:1' }, { id: '9:16', label: '9:16' }
];
function syncAspectOptions() {
  const sel = $('aspect'); if (!sel) return;
  sel.innerHTML = ASPECTS.map((x) => '<option value="' + x.id + '">' + x.label + '</option>').join('');
  sel.value = state.settings.aspect || 'original';
}
function aspectLabel(a) { const x = ASPECTS.find((v) => v.id === a); return x ? x.label : '원본 비율'; }
function applyAspect() {
  const a = state.settings.aspect || 'original';
  fallback.classList.toggle('ar-box', false);
  if (a === 'fit') { fallback.style.objectFit = 'contain'; fallback.style.aspectRatio = 'auto'; }
  else if (a === 'fill') { fallback.style.objectFit = 'cover'; fallback.style.aspectRatio = 'auto'; }
  else if (a === 'stretch' || a === 'full') { fallback.style.objectFit = 'fill'; fallback.style.aspectRatio = 'auto'; }
  else if (a.includes(':')) { const [w, h] = a.split(':').map(Number); fallback.style.objectFit = 'fill'; fallback.style.aspectRatio = `${w}/${h}`; fallback.classList.toggle('ar-box', true); }
  else { fallback.style.objectFit = 'contain'; fallback.style.aspectRatio = 'auto'; }
  $('aspectVal').textContent = aspectLabel(a);
  $('aspect').value = a;
  if (typeof applyTransform === 'function') applyTransform();
}
function chooseAspect(a) { saveSettings({ aspect: a }); applyAspect(); toast('화면비율 ' + aspectLabel(a)); }
function openAspectMenu(anchor) {
  const cur = state.settings.aspect || 'original';
  openMenu(anchor, ASPECTS.map((x) => ({ label: x.label, checked: cur === x.id, action: () => chooseAspect(x.id) })));
}

/* ============ 자막 설정 (이슈 4) ============ */
const SUB_PREF_KEY = 'toda-subtitle-prefs';
function subSizePx() { return Math.min(64, Math.max(16, Math.round(Number(state.settings.subSize) || 34))); }
function saveSubPrefs() {
  try {
    localStorage.setItem(SUB_PREF_KEY, JSON.stringify({ size: subSizePx(), color: state.settings.subtitleColor || '#159B06', textColor: state.settings.subtitleTextColor || '#ffffff', bgOpacity: state.settings.subtitleBgOpacity || 0, pos: state.settings.subtitlePos ?? 92 }));
  } catch {}
}
function loadSubPrefs() {
  try {
    const p = JSON.parse(localStorage.getItem(SUB_PREF_KEY));
    if (!p) return;
    if (p.size != null) state.settings.subSize = Math.min(64, Math.max(16, Math.round(p.size)));
    if (p.color) state.settings.subtitleColor = p.color;
    if (p.textColor) state.settings.subtitleTextColor = p.textColor;
    if (p.bgOpacity != null) state.settings.subtitleBgOpacity = p.bgOpacity;
    if (p.pos != null) state.settings.subtitlePos = Math.max(50, Math.min(110, Number(p.pos) || 92));
  } catch {}
}
/* v1.8.5 자막 위치 50~110%: 100% 이하는 기존 식 그대로(저장값 호환),
   100% 초과분은 맨 아래(2px)에서 글자가 잘리지 않는 -4px까지만 압축해 내린다.
   줄높이 안쪽 여백 덕에 -4px에서도 글자 자체는 화면 안에 남는다. */
function subPosPct() { return Math.max(50, Math.min(110, Math.round(Number(state.settings.subtitlePos ?? 92) || 92))); }
function applySubtitleVars() {
  const r = document.documentElement.style;
  r.setProperty('--sub-size', subSizePx() + 'px');
  r.setProperty('--sub-color', state.settings.subtitleColor || '#159B06');
  /* v1.6.1 자막 위치 % 동시 적용: 92%면 하단에서 8%, 100%면 맨 아래, 50%면 화면 중간 */
  /* v1.7.1 피드백4: 100%면 하단에 딱 붙고(2px), 위로 갈수록 비례해 올라간다 */
  /* v1.8.5: 101~110%는 2px에서 -4px까지 0.6px씩 더 내린다(마이너스 여백, 글자 잘림 없음) */
  const _pos = subPosPct();
  r.setProperty('--sub-bottom', _pos <= 100
    ? 'calc(' + ((100 - _pos) * 0.9) + '% + 2px)'
    : (2 - (_pos - 100) * 0.6).toFixed(1) + 'px');
  const px = Math.max(0, Math.min(100, Math.round(Number(state.settings.subtitlePosX ?? 50))));
  r.setProperty('--sub-x', ((px - 50) * 0.7) + '%');
  const pxv = $('subtitlePosXVal'); if (pxv) pxv.textContent = px === 50 ? '중앙' : (px < 50 ? '왼쪽 ' + (50 - px) : '오른쪽 ' + (px - 50));
  const pxs = $('subtitlePosX'); if (pxs && Number(pxs.value) !== px) pxs.value = px;
  const sl = $('subLayer');
  sl.style.color = state.settings.subtitleTextColor || '#ffffff';
  const bg = Math.max(0, Math.min(100, Math.round(Number(state.settings.subtitleBgOpacity) || 0)));
  sl.classList.toggle('has-bg', bg > 0);
  sl.style.background = bg > 0 ? 'rgba(0,0,0,' + (bg / 100) + ')' : 'transparent';
  const pv = $('subtitlePosVal'); if (pv) pv.textContent = subPosPct() + '%';
  const bv = $('subtitleBgVal'); if (bv) bv.textContent = bg + '%';
  const ps = $('subtitlePos'); if (ps && Number(ps.value) !== subPosPct()) ps.value = subPosPct();
  const bs = $('subtitleBgOpacity'); if (bs && Number(bs.value) !== bg) bs.value = bg;
}
function setSubPos(v) {
  state.settings.subtitlePos = Math.max(50, Math.min(110, Math.round(Number(v) || 92)));
  if (subPanel) { const q = subPanel.querySelector('#qsPos'); if (q) q.value = state.settings.subtitlePos; const qv = subPanel.querySelector('#qsPosVal'); if (qv) qv.textContent = state.settings.subtitlePos + '%'; }
  saveSettings({ subtitlePos: state.settings.subtitlePos }); saveSubPrefs(); applySubtitleVars(); updateKaraoke();
}

/* v1.7.1 피드백4: 자막을 마우스로 잡아 위아래로 드래그해 위치 조정.
   드래그 중 클릭이 재생 토글로 번지지 않게 막고, 놓으면 저장된다. */
(function initSubDrag() {
  const el = $('subLayer'); const stage = $('stage');
  if (!el || !stage) return;
  el.title = '자막을 드래그해 위치를 옮길 수 있어요';
  let drag = null;
  el.addEventListener('mousedown', (e) => {
    if (el.hidden || !el.textContent.trim()) return;
    e.preventDefault(); e.stopPropagation();
    drag = { y: e.clientY, pos: subPosPct(), h: stage.getBoundingClientRect().height || 1, moved: false };
    el.classList.add('dragging');
  });
  window.addEventListener('mousemove', (e) => {
    if (!drag) return;
    if (Math.abs(e.clientY - drag.y) > 3) drag.moved = true;
    const deltaPct = ((drag.y - e.clientY) / drag.h) * 100 / 0.9;
    setSubPos(drag.pos - deltaPct);
  });
  window.addEventListener('mouseup', () => {
    if (!drag) return;
    el.dataset.dragMoved = drag.moved ? '1' : '';
    drag = null; el.classList.remove('dragging');
    toast('자막 위치 ' + subPosPct() + '%');
  });
  el.addEventListener('click', (e) => { e.stopPropagation(); if (el.dataset.dragMoved) { e.preventDefault(); e.stopImmediatePropagation(); el.dataset.dragMoved = ''; } }, true);
  el.addEventListener('dblclick', (e) => e.stopPropagation());
})();
function setSubPosX(v) { state.settings.subtitlePosX = Math.max(0, Math.min(100, Math.round(Number(v) || 0))); saveSettings({ subtitlePosX: state.settings.subtitlePosX }); applySubtitleVars(); updateKaraoke(); }
function setSubSize(v) { state.settings.subSize = Math.min(64, Math.max(16, Math.round(Number(v) || 34))); $('subSize').value = state.settings.subSize; if (subPanel) { subPanel.querySelector('#qsSize').value = state.settings.subSize; subPanel.querySelector('#qsSizeVal').textContent = state.settings.subSize + 'px'; } saveSettings({ subSize: state.settings.subSize }); saveSubPrefs(); applySubtitleVars(); updateKaraoke(); }
/* v1.6.4 자막 색상 팔레트: 자주 쓰는 색을 먼저 보여주고(선택장애 방지),
   전체 색상 선택기는 아래 '전체 색상에서 고르기'로 내린다.
   고르는 순간 미리보기와 실제 자막에 동시 적용된다. */
const SUB_PALETTE = [
  ['#ffffff', '흰색'], ['#fffff0', '아이보리'], ['#facc15', '노랑'], ['#159B06', '토다 녹색'], ['#2ee66b', '연두'],
  ['#22d3ee', '하늘'], ['#3b82f6', '파랑'], ['#a855f7', '보라'], ['#ec4899', '분홍'],
  ['#ef4444', '빨강'], ['#f97316', '주황'], ['#9ca3af', '회색'], ['#000000', '검정']
];
function buildPalette(el, kind) {
  if (!el || el.dataset.built) return;
  el.dataset.built = '1';
  SUB_PALETTE.forEach(([hex, name]) => {
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'swatch'; b.style.background = hex;
    b.title = name + ' ' + hex; b.dataset.hex = hex; b.setAttribute('aria-label', name);
    b.onclick = () => { if (kind === 'text') setSubTextColor(hex); else setSubColor(hex); };
    el.appendChild(b);
  });
}
function buildPalettes() {
  buildPalette($('subtitleTextPalette'), 'text');
  buildPalette($('subtitlePalette'), 'progress');
  if (subPanel) {
    buildPalette(subPanel.querySelector('#qsTextPalette'), 'text');
    buildPalette(subPanel.querySelector('#qsPalette'), 'progress');
  }
  updatePaletteStates();
}
function updatePaletteStates() {
  const text = String(state.settings.subtitleTextColor || '#ffffff').toLowerCase();
  const prog = String(state.settings.subtitleColor || '#159B06').toLowerCase();
  document.querySelectorAll('.palette .swatch').forEach((b) => {
    const pal = b.parentElement;
    const cur = (pal.id === 'subtitleTextPalette' || pal.id === 'qsTextPalette') ? text : prog;
    b.classList.toggle('active', b.dataset.hex.toLowerCase() === cur);
  });
  document.querySelectorAll('.sub-preview').forEach((pv) => {
    pv.style.color = state.settings.subtitleTextColor || '#ffffff';
    const on = pv.querySelector('.sub-preview-on');
    if (on) on.style.color = state.settings.subtitleColor || '#159B06';
  });
}
function setSubColor(v) { state.settings.subtitleColor = v; $('subtitleColor').value = v; if (subPanel) subPanel.querySelector('#qsColor').value = v; saveSettings({ subtitleColor: v }); saveSubPrefs(); applySubtitleVars(); updatePaletteStates(); updateKaraoke(); }
function setSubTextColor(v) { state.settings.subtitleTextColor = v; $('subtitleTextColor').value = v; if (subPanel) subPanel.querySelector('#qsTextColor').value = v; saveSettings({ subtitleTextColor: v }); saveSubPrefs(); applySubtitleVars(); updatePaletteStates(); updateKaraoke(); }
function setSubBg(v) { state.settings.subtitleBgOpacity = Math.max(0, Math.min(100, Math.round(Number(v) || 0))); $('subtitleBgOpacity').value = state.settings.subtitleBgOpacity; if (subPanel) { subPanel.querySelector('#qsBg').value = state.settings.subtitleBgOpacity; subPanel.querySelector('#qsBgVal').textContent = state.settings.subtitleBgOpacity + '%'; } saveSettings({ subtitleBgOpacity: state.settings.subtitleBgOpacity }); saveSubPrefs(); applySubtitleVars(); updateKaraoke(); }
function subSyncVal() { return Math.round((Number(state.settings.subtitleDelay) || 0) * 10) / 10; }
function updateSubSyncLabel() { const v = subSyncVal(); $('subSyncLabel').textContent = (v > 0 ? '+' : '') + v.toFixed(1) + 's'; $('subtitleDelay').value = v; }
function setSubSync(v, silent) {
  state.settings.subtitleDelay = Math.max(-10, Math.min(10, Math.round((Number(v) || 0) * 10) / 10));
  updateSubSyncLabel(); saveSettings({ subtitleDelay: state.settings.subtitleDelay });
  /* v1.6.1 싱크 실시간: 같은 3줄 창 캐시를 버리고 현재 위치 기준으로 즉시 다시 그린다 */
  renderLyricsWindow._sig = null;
  refreshCue();
  if (!silent) toast('자막 싱크 ' + (state.settings.subtitleDelay > 0 ? '+' : '') + state.settings.subtitleDelay.toFixed(1) + 's');
}
// 자막 싱크 기준: +값이면 자막을 그만큼 늦게 표시 (effectiveTime = position - offset)
function refreshCue() {
  const t = (state.position || 0) - subSyncVal();
  const c = (state.lyrics || []).find((x) => t >= x.start && t <= x.end);
  state.cue = c ? { text: c.text, html: c.html || null, start: c.start, end: c.end } : null;
  updateKaraoke();
}
function buildSubPanel() {
  const p = document.createElement('div');
  p.className = 'sub-panel';
  p.innerHTML = '<h3>자막 설정</h3>'
    + '<div class="row"><span>글자 크기</span><input id="qsSize" type="range" min="16" max="64" step="1"><span class="val" id="qsSizeVal"></span></div>'
    + '<div class="row"><span>글자 색상</span></div><div id="qsTextPalette" class="palette"></div>'
    + '<div class="row"><span>진행 색상</span></div><div id="qsPalette" class="palette"></div>'
    + '<div class="sub-preview">미리보기 자막 <span class="sub-preview-on">진행된 부분</span></div>'
    + '<label class="color-more">전체 색상에서 고르기 · 글자<input id="qsTextColor" type="color"></label>'
    + '<label class="color-more">전체 색상에서 고르기 · 진행<input id="qsColor" type="color"></label>'
    + '<div class="row"><span>자막 위치</span><input id="qsPos" type="range" min="50" max="110" step="1"><span class="val" id="qsPosVal"></span></div>'
    + '<div class="row"><span>배경 투명도</span><input id="qsBg" type="range" min="0" max="100" step="1"><span class="val" id="qsBgVal"></span></div>'
    + '<div class="row"><span>가로 위치</span><input id="qsPosX" type="range" min="0" max="100" step="1"><span class="val" id="qsPosXVal"></span></div>'
    + '<div class="row"><span>ASS 효과 없애기</span><input id="qsAssStrip" type="checkbox"></div>'
    + '<div class="row more-row"><button id="qsMore">설정창에서 더보기</button></div>';
  p.querySelector('#qsSize').oninput = (e) => setSubSize(e.target.value);
  p.querySelector('#qsTextColor').oninput = (e) => setSubTextColor(e.target.value);
  p.querySelector('#qsColor').oninput = (e) => setSubColor(e.target.value);
  p.querySelector('#qsBg').oninput = (e) => setSubBg(e.target.value);
  p.querySelector('#qsPos').oninput = (e) => setSubPos(e.target.value);
  p.querySelector('#qsPosX').oninput = (e) => { setSubPosX(e.target.value); p.querySelector('#qsPosXVal').textContent = e.target.value; };
  p.querySelector('#qsAssStrip').onchange = (e) => setAssStrip(e.target.checked);
  p.querySelector('#qsMore').onclick = () => { closePopup(); $('drawer').hidden = false; };
  return p;
}
function openSubSettings(ax, ay) {
  if (!subPanel) subPanel = buildSubPanel();
  subPanel.querySelector('#qsSize').value = subSizePx(); subPanel.querySelector('#qsSizeVal').textContent = subSizePx() + 'px';
  subPanel.querySelector('#qsTextColor').value = state.settings.subtitleTextColor || '#ffffff';
  subPanel.querySelector('#qsColor').value = state.settings.subtitleColor || '#159B06';
  const bg = state.settings.subtitleBgOpacity || 0;
  subPanel.querySelector('#qsBg').value = bg; subPanel.querySelector('#qsBgVal').textContent = bg + '%';
  subPanel.querySelector('#qsPos').value = subPosPct(); subPanel.querySelector('#qsPosVal').textContent = subPosPct() + '%';
  const _px = Math.max(0, Math.min(100, Math.round(Number(state.settings.subtitlePosX ?? 50)))); subPanel.querySelector('#qsPosX').value = _px; subPanel.querySelector('#qsPosXVal').textContent = _px;
  subPanel.querySelector('#qsAssStrip').checked = state.settings.subtitleAssStrip !== false;
  buildPalettes();
  showMenuAt(subPanel, ax, ay, 'up', $('openSubtitleSide'));
}

/* ============ 자막 렌더링 (이슈 4) ============ */
function hideSubs() { if (window.toda) window.toda.setKaraoke(null); $('subLayer').hidden = true; }
function gradStyle(local) {
  /* v1.6.1 그라데이션 강화: 진행된 만큼 진한 녹색→연두→노랑, 나머지는 흰색.
     현재 단어는 local(0~1) 비율만큼만 색이 차올라 카라오케와 확실히 갈린다. */
  const pct = Math.max(0, Math.min(100, Math.round(local * 100)));
  const c = state.settings.subtitleColor || '#159B06';
  return 'background-image:linear-gradient(90deg,' + c + ' 0%,#2ee66b ' + Math.max(0, pct - 18) + '%,#facc15 ' + pct + '%,#ffffff ' + pct + '%,#ffffff 100%)';
}
function sanitizeAssHtml(html) {
  const tpl = document.createElement('template'); tpl.innerHTML = String(html || '');
  const walk = (node) => {
    [...node.childNodes].forEach((n) => {
      if (n.nodeType === 1) {
        const tag = n.tagName.toLowerCase();
        if (!['b','i','u','br','span'].includes(tag)) { n.replaceWith(document.createTextNode(n.textContent || '')); return; }
        [...n.attributes].forEach((a) => { if (!(tag === 'span' && a.name === 'style' && /^color:#[0-9a-f]{6}$/i.test(a.value.trim()))) n.removeAttribute(a.name); });
        walk(n);
      }
    });
  };
  walk(tpl.content);
  return tpl.innerHTML;
}
function renderSubLayer(p) {
  const el = $('subLayer');
  el.hidden = false;
  if (p.html) { el.innerHTML = sanitizeAssHtml(p.html); return; }
  const words = String(p.text || '').split(/\s+/).filter(Boolean);
  const active = Math.min(words.length, Math.ceil(words.length * p.progress));   // v1.5.7 마지막 단어까지 녹색 완성
  if (p.effect === 'gradient') {
    el.innerHTML = words.map((w, i) => {
      const local = Math.max(0, Math.min(1, p.progress * words.length - i));
      return '<span class="w grad" style="' + gradStyle(local) + '">' + esc(w) + '</span>';
    }).join(' ');
    return;
  }
  el.innerHTML = words.map((w, i) => '<span class="w' + (p.effect !== 'none' && i < active ? ' on' : '') + (p.effect === 'pop' && i === active - 1 ? ' pop' : '') + '">' + esc(w) + '</span>').join(' ');
}
/* 음원 가사: 토렌트다이아 뮤직박스 방식(이전·현재·다음 3줄, 현재 줄 강조) */
function renderLyricsWindow() {
  const el = $('subLayer');
  const cues = state.lyrics || [];
  if (!cues.length) { el.hidden = true; renderLyricsWindow._sig = null; return; }
  const t = (state.position || 0) - subSyncVal();
  let active = -1;
  for (let i = 0; i < cues.length; i++) { if (cues[i].start <= t) active = i; else break; }
  const a = Math.max(0, active);
  const start = Math.max(0, Math.min(a - 1, cues.length - 3));
  const end = Math.min(cues.length, start + 3);
  /* v1.4.8지푸 [수정3] 같은 3줄 창에서는 DOM 재구성 없이 단어 강조(.on)만 토글한다.
     이전에는 timeupdate마다 innerHTML 전체를 다시 써서 가사 줄이 미세하게 깜빡였다. */
  const _grad = (state.settings.subtitleEffect === 'gradient');
  const sig = start + ':' + end + ':' + a + ':' + subSyncVal() + ':' + (state.settings.subtitleEffect || '') + (_grad ? ':' + Math.round(((t - (cues[a] ? cues[a].start : 0)) / Math.max(0.1, ((cues[a] ? cues[a].end : 1) - (cues[a] ? cues[a].start : 0)))) * 20) : '');
  if (renderLyricsWindow._sig === sig) {
    const cue = cues[a]; const w = cue && cue.words;
    if (w && w.length) el.querySelectorAll('.lyr-line.active .w').forEach((sp, i) => { if (w[i]) sp.classList.toggle('on', t >= w[i].t || t >= (cue.end || 0) - 0.15); });   // v1.5.7 마지막 줄까지 완성
    else if (cue) {
      /* v1.5.5 타이밍 없는 내장 가사도 cue 구간 진행률로 녹색이 따라간다 */
      let span = Math.max(0.1, (cue.end || cue.start + 4) - cue.start);
      const _dur = state.realDuration || state.duration || 0;   // v1.5.6 마지막 줄 녹색이 곡 끝까지 닿게
      if (_dur > cue.start && cue === cues[cues.length - 1]) span = Math.min(span, Math.max(0.5, _dur - cue.start));
      const prog = Math.min(1, Math.max(0, (t - cue.start) / span));
      const spans = el.querySelectorAll('.lyr-line.active .w');
      const activeCount = Math.min(spans.length, Math.ceil(spans.length * prog));   // v1.5.7 한 줄 다 녹색
      spans.forEach((sp, i) => sp.classList.toggle('on', i < activeCount));
    }
    return;
  }
  renderLyricsWindow._sig = sig;
  el.hidden = false;
  el.innerHTML = '';
  for (let i = start; i < end; i++) {
    const row = document.createElement('div');
    row.className = 'lyr-line' + (i === active ? ' active' : (i < active ? ' near' : ''));
    if (i === active && cues[i].words && cues[i].words.length) {
      /* v1.3.3 [패치2] 단어 공백 보존 — 원문(cue.text)에서 단어 core를 순서대로 찾아
         단어 사이 원본 공백(0칸·1칸·여러 칸 모두)을 그대로 텍스트 노드로 유지한다.
         원문에서 찾지 못한 토큰 사이만 단일 스페이스로 보장해 공백이 사라지지 않게 한다. */
      const words = cues[i].words;
      const src = String(cues[i].text || '');
      const frag = document.createDocumentFragment();
      let cursor = 0;
      words.forEach((w, k) => {
        const core = String(w.text == null ? '' : String(w.text)).replace(/^\s+/, '').replace(/\s+$/, '');
        if (!core) return;
        const at = src.indexOf(core, cursor);
        if (k > 0) {
          if (at >= 0) { const gap = src.slice(cursor, at); if (gap) frag.appendChild(document.createTextNode(gap)); }  // 원문 공백 그대로(0칸 포함)
          else frag.appendChild(document.createTextNode(' '));                                                          // 원문 매칭 실패 시에만 1칸 보장
        }
        if (at >= 0) cursor = at + core.length;
        const sp = document.createElement('span');
        sp.className = 'w' + ((t >= w.t || t >= (cues[i].end || 0) - 0.15) ? ' on' : '');   // v1.5.7
        sp.textContent = core;
        frag.appendChild(sp);
      });
      row.appendChild(frag);
    } else if (i === active) {
      /* v1.5.5 단어 타이밍이 없어도 현재 줄을 단어 span으로 쪼개 녹색 진행을 입힌다 */
      const cue = cues[i];
      let span = Math.max(0.1, (cue.end || cue.start + 4) - cue.start);
      const _dur = state.realDuration || state.duration || 0;   // v1.5.6 마지막 줄 녹색이 곡 끝까지 닿게
      if (_dur > cue.start && cue === cues[cues.length - 1]) span = Math.min(span, Math.max(0.5, _dur - cue.start));
      const prog = Math.min(1, Math.max(0, (t - cue.start) / span));
      const words = String(cue.text || '').split(/(\s+)/).filter((x) => x !== '');
      const wordCount = words.filter((x) => x.trim()).length;
      const activeCount = Math.min(wordCount, Math.ceil(wordCount * prog));   // v1.5.7 한 줄 다 녹색
      let wi = 0;
      words.forEach((tok) => {
        if (!tok.trim()) { row.appendChild(document.createTextNode(tok)); return; }
        const sp = document.createElement('span');
        if ((state.settings.subtitleEffect || '') === 'gradient') {
          sp.className = 'w grad';
          sp.style.cssText = gradStyle(Math.max(0, Math.min(1, prog * wordCount - wi)));
        } else sp.className = 'w' + (wi < activeCount ? ' on' : '');
        sp.textContent = tok; wi += 1;
        row.appendChild(sp);
      });
    } else row.textContent = cues[i].text || '';
    row.onclick = () => seekTo(cues[i].start);
    el.appendChild(row);
  }
}
function updateKaraoke() {
  if ((state.settings.subtitleMode || 'existing') === 'off' && !document.body.classList.contains('audio-mode')) { hideSubs(); return; }
  if (document.body.classList.contains('audio-mode') && state.lyrics && state.lyrics.length) { renderLyricsWindow(); return; }
  const effect = state.settings.subtitleEffect || 'karaoke';
  if (!state.cue || !state.cue.text) { hideSubs(); return; }
  const span = Math.max(0.1, state.cue.end - state.cue.start);
  const progress = Math.min(1, Math.max(0, (((state.position || 0) - subSyncVal()) - state.cue.start) / span));
  const payload = { text: state.cue.text, html: (!assStripOn() && state.cue.html) ? state.cue.html : null, progress, effect, color: state.settings.subtitleColor || '#159B06', textColor: state.settings.subtitleTextColor || '#ffffff', bgOpacity: state.settings.subtitleBgOpacity || 0, size: subSizePx() };
  if (mpvMode()) { window.toda.setKaraoke(payload); $('subLayer').hidden = true; }
  else renderSubLayer(payload);
}

/* ============ 컨트롤바 높이 / mpv 창 위치 동기화 ============ */
function syncControlsH() {
  const c = $('controls');
  const h = (controlsVisible && c && c.offsetHeight) ? c.offsetHeight : 0;
  document.documentElement.style.setProperty('--controls-h', h + 'px');
}
function sendBounds() {
  if (!window.toda) return;
  const r = $('stage').getBoundingClientRect();
  const controlsH = (controlsVisible && $('controls').offsetHeight) || 0;
  // v1.9.2 재빌드: 메인화면(아무것도 없을 때) 설정 서랍을 열면 mpv 네이티브
  // 영상 창(스테이지 전체 크기, 반투명)이 서랍 위에 겹쳐 오른쪽이 짤리고
  // 흐려 보였다. 서랍이 열려 있으면 네이티브 창을 서랍 왼쪽까지만 클리핑한다.
  let w = r.width;
  const dr = $('drawer');
  if (dr && !dr.hidden) w = Math.max(1, Math.min(r.width, dr.getBoundingClientRect().left - r.x));
  const modalOpen = ['nasModal','nasBrowseModal','mornyeModal','subFolderModal','opensubModal'].some((id) => { const m = $(id); return m && !m.hidden; }) || !!document.querySelector('.popup-menu');
  window.toda.setVideoBounds({ x: r.x, y: r.y, width: w, height: r.height, controlsH, modalOpen });
}
// 설정 서랍 열고 닫을 때마다 네이티브 영상 창 경계를 다시 맞춘다.
(function(){ if (!window.MutationObserver) return;
  const obs = new MutationObserver(() => { scheduleBounds();
    const dr = $('drawer');
    if (dr && !dr.hidden && !state.current && window.toda) window.toda.hideVideo();
  });
  ['drawer','nasModal','nasBrowseModal','mornyeModal','subFolderModal','opensubModal'].forEach((id) => { const el = $(id); if (el) obs.observe(el, { attributes: true, attributeFilter: ['hidden'] }); });
  obs.observe(document.body, { childList: true }); })();
function scheduleBounds() {
  requestAnimationFrame(() => { sendBounds(); syncControlsH(); });
  clearTimeout(boundsTimer);
  boundsTimer = setTimeout(sendBounds, 400);
}

/* ============ 전체화면 (이슈 2) ============ */
async function setFullscreen(v) {
  v = Boolean(v);
  if (v === state.fs) return;
  if (window.toda) await window.toda.setFullscreen(v);
  else if (v) { if ($('stage').requestFullscreen) $('stage').requestFullscreen(); }
  else { if (document.exitFullscreen) document.exitFullscreen(); }
  onFsChange(v);
  scheduleBounds();
}
function onFsChange(v) {
  v = Boolean(v);
  state.fs = v;
  document.body.classList.toggle('fs', v);
  $('fullscreenBtn').title = v ? '전체화면 종료 (F·ESC)' : '영상 전체화면 (F)';
  setControlsVisible(true);
  if (v) armIdle();
}
function setControlsVisible(v) {
  v = Boolean(v);
  if (v === controlsVisible) return;
  controlsVisible = v;
  document.body.classList.toggle('idle', !v);
  syncControlsH();
  scheduleBounds();
}
function armIdle() {
  clearTimeout(idleTimer);
  idleTimer = setTimeout(() => { if (state.fs) setControlsVisible(false); }, 2600);
}
document.addEventListener('mousemove', () => { if (state.fs) { setControlsVisible(true); armIdle(); } });
document.addEventListener('fullscreenchange', () => { if (!window.toda) onFsChange(Boolean(document.fullscreenElement)); });

/* ============ 재생 ============ */
let _saveTimer = null;
window.addEventListener('beforeunload', () => { if (_saveTimer && window.toda && window.toda.saveSettingsSync) window.toda.saveSettingsSync(state.settings); });
async function saveSettings(patch) {
  state.settings = { ...state.settings, ...patch };
  document.body.dataset.theme = state.settings.theme || 'system';
  document.body.dataset.playback = state.settings.theme || 'black';
  applyAspect();
  /* v1.7.1 최적화: 슬라이더 드래그 등 연속 저장을 250ms로 합쳐 IPC·디스크 쓰기 감소 */
  if (_saveTimer) clearTimeout(_saveTimer);
  _saveTimer = setTimeout(() => { _saveTimer = null; if (window.toda) window.toda.saveSettings(state.settings).catch(() => {}); }, 250);
}
function stopFallbackStream() { try { fallback.pause(); fallback.removeAttribute('src'); fallback.load(); } catch {} fallback.style.display = 'none'; }
/* ============ v1.4.7 [패치 4-2] 시간 단일 소스 헬퍼 ============
   /stream(ffmpeg remux·트랜스코드)은 fragmented MP4로 내려오기 때문에 <video>.duration이
   '지금까지 버퍼에 받은 길이'로 계속 자란다. 이 값을 총 길이로 쓰면 본 화면·PiP 시간바가
   실제보다 1~2분대 어긋난다(v1.4.3~v1.4.6 오차의 원인). 스트림 소스는 오직 /duration
   프로브(컨테이너 실제 Duration)만 신뢰하고, 프로브 전에는 '--:--'로 표기한다. */
const STREAM_SRC_RE = /127\.0\.0\.1:47821\/stream/;
const NASFILE_RE = /127\.0\.0\.1:47821\/nasfile\//;
function isNasFile(f) { return NASFILE_RE.test(String(f || '')); }
function isStreamSource() { return STREAM_SRC_RE.test(String(fallback.currentSrc || fallback.src || '')); }
function probeDuration(file) {
  const once = () => fetch('http://127.0.0.1:47821/duration?file=' + encodeURIComponent(file)).then((r) => r.json()).then((d) => d.duration || 0).catch(() => 0);
  once().then((dur) => {
    if (state.current !== file) return;
    if (dur > 0) { state.realDuration = dur; state.duration = dur; updateTime(); }   // 프로브 즉시 반영(시간바가 timeupdate를 기다리지 않게)
    else setTimeout(() => { if (state.current !== file) return; once().then((d2) => { if (state.current === file && d2 > 0) { state.realDuration = d2; state.duration = d2; updateTime(); } }); }, 3000);   // 느린 파일 1회 재시도
  });
}
// 스트림 src 교체를 한 곳에서: 교체 직후 잔여 timeupdate가 이전 스트림 currentTime으로
// 시간바를 튀게 하는 것을 차단한다(srcSwitching → loadedmetadata에서 해제).
/* v1.6.1 설정 변경 시 화면 꺼짐 방지: src를 바꾸면 <video>가 검게 비므로
   마지막 프레임을 캔버스에 떠서 위에 얹고, 새 스트림이 재생되기 시작하면 걷는다.
   CSS 보정(HDR/업스케일)은 캔버스에도 같은 필터를 걸어 바꾸는 즉시 비교가 된다. */
let freezeTimer = null;
function captureFreeze() {
  const c = $('freezeFrame'); if (!c) return false;
  if (!fallback.videoWidth || !fallback.videoHeight || fallback.readyState < 2) return false;
  try {
    c.width = fallback.videoWidth; c.height = fallback.videoHeight;
    c.getContext('2d').drawImage(fallback, 0, 0);
    c.style.filter = fallback.style.filter || '';
    c.style.objectFit = fallback.style.objectFit || 'contain';
    c.style.opacity = '1'; c.hidden = false;
    clearTimeout(freezeTimer);
    freezeTimer = setTimeout(hideFreeze, 9000);   // 새 스트림이 끝내 안 오면 걷어낸다
    return true;
  } catch { return false; }
}
function hideFreeze() {
  const c = $('freezeFrame'); if (!c || c.hidden) return;
  clearTimeout(freezeTimer);
  c.style.opacity = '0';
  setTimeout(() => { c.hidden = true; c.style.opacity = '1'; }, 190);
}
function setStreamSrc(file, ss, adelay, freeze) {
  if (freeze) captureFreeze();
  state.srcSwitching = true;
  state.seekBase = ss || 0;
  const ad = adelay != null ? adelay : (state.audioSync || 0);
  fallback.src = 'http://127.0.0.1:47821/stream?ss=' + (ss || 0) + (ad ? '&adelay=' + ad : '') + (state.audioTrack > 0 ? '&atrack=' + state.audioTrack : '') + '&file=' + encodeURIComponent(file);
  fallback.play().catch(() => {});
}
/* v1.7.1 목록 정렬: 이름순 기본, 날짜순(최신 먼저)·크기순(큰 것 먼저) 선택.
   폴더에서 온 목록(재생 리스트·음원·Mornye·열어둔 파일)에만 적용하고
   최근 재생·즐겨찾기는 원래 순서를 지킨다. 표시 순서=재생 순서. */
const listMeta = new Map();   // 경로/URL -> {size, mtime}
const mornyeMeta = new Map();   // v1.7.1 Mornye 메타데이터: 경로 -> {title,artist,album,duration,lyricsPath,lyricsName,hasEmbeddedLyrics}
function rememberMornyeItems(r) {
  for (const it of ((r && r.items) || [])) {
    if (it && it.path) mornyeMeta.set(it.path, it);
    if (it && it.path && it.size) listMeta.set(it.path, { size: it.size, mtime: it.mtime || 0 });
  }
}
function mornyeDisplayTitle(file) {
  const m = mornyeMeta.get(file);
  if (m && m.title) return m.artist ? m.title + ' — ' + m.artist : m.title;
  return baseName(file);
}
const SORTABLE_TITLES = new Set(['재생 리스트', '음원', 'Mornye 라이브러리', '열어둔 파일', '만화 폴더']);
const listSortMode = () => ['name', 'date', 'size'].includes(state.settings.listSort) ? state.settings.listSort : 'name';
function sortCmpFiles(a, b) {
  const mode = listSortMode();
  const byName = () => mornyeDisplayTitle(a).localeCompare(mornyeDisplayTitle(b), 'ko', { numeric: true, sensitivity: 'base' }) || baseName(a).localeCompare(baseName(b), 'ko', { numeric: true, sensitivity: 'base' }) || String(a).localeCompare(String(b), 'ko', { numeric: true, sensitivity: 'base' }); // v1.8.3 표시 제목 기준 정렬
  if (mode === 'name') return byName();
  const ma = listMeta.get(a) || {}, mb = listMeta.get(b) || {};
  const va = mode === 'date' ? (ma.mtime || 0) : (ma.size || 0);
  const vb = mode === 'date' ? (mb.mtime || 0) : (mb.size || 0);
  return (vb - va) || byName();
}
function ensureListMeta(files, title) {
  if (!window.toda || !window.toda.fileMeta) return;
  const missing = (files || []).filter((f) => f && !/^(https?:|youtube:|nasfolder:)/.test(f) && !listMeta.has(f));
  if (!missing.length) return;
  missing.forEach((f) => listMeta.set(f, {}));   // 중복 요청 방지
  window.toda.fileMeta(missing).then((meta) => {
    Object.entries(meta || {}).forEach(([k, v]) => listMeta.set(k, v));
    if (listSortMode() !== 'name' && $('listTitle').textContent === title && SORTABLE_TITLES.has(title)) renderList(state.files, title);
  }).catch(() => {});
}
function syncSortButtons() {
  document.querySelectorAll('.list-sort button[data-sort]').forEach((b) => b.classList.toggle('on', b.dataset.sort === listSortMode()));
}
document.addEventListener('click', (e) => {
  const b = e.target.closest && e.target.closest('.list-sort button[data-sort]');
  if (!b) return;
  saveSettings({ listSort: b.dataset.sort });
  syncSortButtons();
  const title = $('listTitle').textContent;
  if (SORTABLE_TITLES.has(title) && state.files.length) { ensureListMeta(state.files, title); renderList(state.files, title); }
  if (!$('nasBrowseModal').hidden) { nasPopup.shown = 200; renderNasPopup(); }
  toast('정렬: ' + b.textContent + (b.dataset.sort === 'date' ? ' (최신 먼저)' : b.dataset.sort === 'size' ? ' (큰 것 먼저)' : ''));
});
function renderList(files, title) {
  files = SORTABLE_TITLES.has(title) ? [...(files || [])].sort(sortCmpFiles) : (files || []);
  if (SORTABLE_TITLES.has(title)) ensureListMeta(files, title);
  state.files = files;
  if (state.files.length) { const _same = playlist.length === state.files.length && playlist.every((f, i) => f === state.files[i]); playlist = state.files.slice(); playIndex = playlist.indexOf(state.current); if (!_same) { shuffleBag = []; playHistory = []; shuffleRoundDone = false; } } $('listTitle').textContent = title;
  const list = $('fileList'); list.innerHTML = '';
  if (!state.files.length) { list.innerHTML = '<p class="empty">아직 파일이 없어요.<br>파일이나 폴더를 열어주세요.</p>'; return; }
  state.files.forEach((file) => {
    const b = document.createElement('button'); b.className = 'file-item' + (file === state.current ? ' active' : '');
    const ytFav = /^youtube:([^|]+)\|(.*)$/.exec(file);
    /* v1.4.8지푸 [수정2] NAS 폴더 항목(nasfolder:<base64cfg>) — 클릭하면 해당 폴더로
       다시 목록을 조회한다(QuickConnect/SMB/WebDAV/FTP 하위 폴더 탐색). */
    const nasDir = /^nasfolder:([A-Za-z0-9+/=]+)$/.exec(file);
    const mm = (!nasDir && !ytFav) ? mornyeMeta.get(file) : null;
    if (mm && (mm.title || mm.artist || mm.album || mm.lyricsName || mm.hasEmbeddedLyrics)) {
      // v1.7.1 Mornye 목록 행: 제목 + 아티스트·앨범·길이·가사 파일명(APK와 맞춤)
      const t1 = document.createElement('span'); t1.className = 'fi-title';
      setMarqueeText(t1, mm.title || baseName(file));
      const sub = [mm.artist, mm.album, mm.duration > 0 ? fmt(mm.duration) : '',
        mm.lyricsName ? '가사 ' + mm.lyricsName : (mm.hasEmbeddedLyrics ? '내장 가사' : '')].filter(Boolean).join(' · ');
      b.appendChild(t1);
      if (sub) { const t2 = document.createElement('span'); t2.className = 'fi-sub'; t2.textContent = sub; b.appendChild(t2); }
    } else {
      const t1 = document.createElement('span'); t1.className = 'fi-title';
      setMarqueeText(t1, nasDir ? '📁 ' + nasFolderLabel(nasDir[1]) : ytFav ? '★ ' + ytFav[2] : baseName(file));
      b.appendChild(t1);
    }
    b.title = nasDir ? (nasFolderLabel(nasDir[1]) + ' — 열어서 목록 가져오기') : ytFav ? ytFav[2]
      : (mm && mm.title ? mornyeDisplayTitle(file) + (mm.album ? ' · ' + mm.album : '') + '\n' + file : file);
    b.onclick = () => { if (nasDir) nasBrowse(nasFolderCfg(nasDir[1])); else if (ytFav) embedYoutube(ytFav[1], ytFav[2]); else play(file); };
    b.oncontextmenu = (e) => { e.preventDefault(); if ($('listTitle').textContent === '즐겨찾기') { store.set('favorites', favorites().filter((x) => x !== file)); renderList(favorites(), '즐겨찾기'); toast('즐겨찾기에서 뺐어요.'); } };
    const isAudioItem = !nasDir && !ytFav && /\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(file);
    if (isNasFile(file) || isAudioItem) {
      const row = document.createElement('div'); row.className = 'file-row';
      row.appendChild(b);
      if (isAudioItem) {
        // v1.9.1 뮤직비디오: Mornye·음악 리스트 옆 버튼 → 유튜브에서 아티스트+곡명 검색해 재생
        const mv = document.createElement('button'); mv.className = 'file-download file-mv'; mv.textContent = '▶ 뮤비'; mv.title = '유튜브에서 뮤직비디오 찾아 재생';
        mv.onclick = (e) => { e.stopPropagation(); openMusicVideo(file); };
        row.appendChild(mv);
        const dl = document.createElement('button'); dl.className = 'file-download file-dl'; dl.textContent = '⬇ 다운'; dl.title = '뮤직비디오 유튜브 다운로드';
        dl.onclick = (e) => { e.stopPropagation(); downloadMusicVideo(file); };
        row.appendChild(dl);
      }
      if (isNasFile(file)) {
        const dl = document.createElement('button'); dl.className = 'file-download'; dl.textContent = '⬇'; dl.title = 'NAS 파일 다운로드';
        dl.dataset.downloadUrl = file;
        dl.onclick = (e) => { e.stopPropagation(); downloadNasFile({ url: file, name: baseName(file) }, dl); };
        row.appendChild(dl);
      }
      list.appendChild(row);
    } else list.appendChild(b);
  });
}
/* v1.6.1 자막 방식 전부 적용:
   existing=같은 이름/내장만, off=아예 안 불러오고 숨김,
   ask=없으면 선택창(Whisper/AI/끄기), whisper=없으면 생성 시도(모델 없으면 안내),
   ai=자막이 있으면 번역, 없으면 Whisper 먼저 안내. 음원 가사는 방식과 무관하게 표시. */
function parseSrtCues(text) {
  const cues = [];
  const re = /(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)[^\n]*\n([\s\S]*?)(?=\n\n|$)/g; let m;
  while ((m = re.exec(String(text || '')))) cues.push({ start: +m[1]*3600 + +m[2]*60 + +m[3] + +m[4]/1000, end: +m[5]*3600 + +m[6]*60 + +m[7] + +m[8]/1000, text: m[9].replace(/<[^>]+>/g, '').trim() });
  return cues.filter((c) => c.text);
}
function cuesToSrt(cues) {
  const f = (t) => { const h = Math.floor(t/3600), m = Math.floor(t%3600/60), sec = Math.floor(t%60), ms = Math.round((t%1)*1000); return String(h).padStart(2,'0')+':'+String(m).padStart(2,'0')+':'+String(sec).padStart(2,'0')+','+String(ms).padStart(3,'0'); };
  return cues.map((c, i) => (i+1) + '\n' + f(c.start) + ' --> ' + f(c.end) + '\n' + c.text).join('\n\n');
}
function openAiDrawer(msg) {
  $('drawer').hidden = false;
  const st = $('aiStatus'); if (st) st.textContent = msg;
  toast(msg);
}
/* v1.6.7 자막 없음/생성/번역 창: 토스트만으로 끝내지 않고 가운데 창으로
   상태와 저장 위치를 보여준다(NAS 재생에서도 떠야 한다). */
function showSubWindow(title, bodyHtml, actions) {
  document.querySelectorAll('.sub-ask').forEach((x) => x.remove());
  const box = document.createElement('div'); box.className = 'sub-ask';
  box.innerHTML = '<h3>' + esc(title) + '</h3><p>' + bodyHtml + '</p>' +
    (actions && actions.length ? '<div class="acts">' + actions.map((a) => '<button data-a="' + a.id + '">' + esc(a.label) + '</button>').join('') + '</div>' : '');
  box.querySelectorAll('button').forEach((b) => b.onclick = () => {
    const a = (actions || []).find((x) => x.id === b.dataset.a);
    if (!a || a.close !== false) box.remove();
    if (a && a.run) a.run();
  });
  document.body.appendChild(box);
  return box;
}
const activeSubProgress = {};
function subProgressWindow(title, msg, kind) {
  const win = showSubWindow(title, '<span class="spin"></span><span class="sub-progress-msg">' + esc(msg) + '</span>' +
    '<span class="sub-progress"><span class="sub-progress-bar"></span></span>' +
    '<span class="sub-progress-pct">0%</span>', [{ id: 'close', label: '닫기 (작업은 계속돼요)' }]);
  if (kind) activeSubProgress[kind] = win;
  return win;
}
function updateSubProgress(kind, percent, message) {
  const pct = Math.max(0, Math.min(100, Math.round(Number(percent) || 0)));
  const win = activeSubProgress[kind];
  if (win && win.isConnected) {
    const bar = win.querySelector('.sub-progress-bar'); if (bar) bar.style.width = pct + '%';
    const label = win.querySelector('.sub-progress-pct'); if (label) label.textContent = pct + '%';
    const msg = win.querySelector('.sub-progress-msg'); if (msg && message) msg.textContent = message;
  }
  const status = $(kind === 'whisper' ? 'whisperStatus' : 'aiStatus');
  if (status && message) status.textContent = message;
  if (kind === 'syncfix') { const sf = $('syncFixStatus'); if (sf && message) sf.textContent = message; }
}
if (window.toda && window.toda.onSubtitleProgress) window.toda.onSubtitleProgress((d) => {
  if (d && d.kind) updateSubProgress(d.kind, d.percent, d.message);
});
async function runWhisper(file) {
  if (!window.toda || !window.toda.whisperStatus) return openAiDrawer('Whisper를 쓸 수 없어요.');
  const st = await window.toda.whisperStatus().catch(() => null);
  if (!st || !st.engine || !st.model) {
    openAiDrawer('Whisper ' + (!st || (!st.engine && !st.model) ? '엔진과 모델이' : !st.engine ? '엔진이' : '모델이') + ' 없어요. 아래 Whisper 다운로드 버튼을 눌러주세요.');
    if (typeof refreshWhisperStatus === 'function') refreshWhisperStatus();
    return;
  }
  const win = subProgressWindow('Whisper 자막 생성 중', '음성을 듣고 자막을 만들고 있어요. 영상 길이에 따라 몇 분 걸릴 수 있어요. 0%', 'whisper');
  const ws = $('whisperStatus'); if (ws) ws.textContent = 'Whisper 자막 생성 중이에요…';
  const r = window.toda.whisperGenerate ? await window.toda.whisperGenerate(file).catch((e) => ({ ok: false, error: String(e && e.message || e) })) : { ok: false, error: '생성 기능을 쓸 수 없어요.' };
  if (r && r.ok && r.file) {
    const d = await (await fetch(subtitleUrl(r.file))).json().catch(() => null);
    if (d && d.cues && d.cues.length && state.current === file) {
      state.lyrics = d.cues; renderLyricsWindow._sig = null; refreshCue();
      if (win.isConnected) showSubWindow('Whisper 자막 완성', '자막 ' + d.cues.length + '줄을 연결했어요.<br><span class="save-line">저장 위치: ' + esc(r.file) + '</span>', [{ id: 'ok', label: '확인' }]);
      if (ws) ws.textContent = 'Whisper 자막 ' + d.cues.length + '줄 연결했어요. 저장 위치: ' + r.file;
      toast('Whisper 자막 ' + d.cues.length + '줄 연결했어요.'); return;
    }
    if (win.isConnected) showSubWindow('Whisper 자막 완성', '자막 파일을 만들었어요.<br><span class="save-line">저장 위치: ' + esc(r.file) + '</span>', [{ id: 'ok', label: '확인' }]);
    if (ws) ws.textContent = 'Whisper 자막 저장 위치: ' + r.file;
    return;
  }
  if (win.isConnected) showSubWindow('Whisper 생성 실패', esc((r && r.error) || '원인을 확인해 주세요.'), [{ id: 'ok', label: '확인' }]);
  openAiDrawer('Whisper 생성 실패: ' + ((r && r.error) || '원인을 확인해 주세요.'));
}
/* 자막 싱크 자동수정: 음성 구간(VAD)과 현재 자막 타이밍을 비교해
   전체 오프셋+드리프트를 맞춘다. 수동 싱크(±)가 걸려 있으면 그만큼
   이동한 자막을 기준으로 분석하고, 적용 후 수동 싱크는 0으로 되돌린다. */
let syncFixRunning = false;
function syncFixFail(msg) {
  const sf = $('syncFixStatus'); if (sf) sf.textContent = msg;
  showSubWindow('자막 싱크 자동수정', esc(msg), [{ id: 'ok', label: '확인' }]);
}
async function runSubtitleSyncFix() {
  if (syncFixRunning) { toast('자막 싱크 자동수정이 이미 진행 중이에요.'); return; }
  const file = state.current;
  if (!file) return syncFixFail('재생 중인 영상이 없어요. 먼저 로컬 영상을 재생해 주세요.');
  if (ytMode()) return syncFixFail('유튜브 영상은 자막 싱크 자동수정을 쓸 수 없어요. 로컬 파일로 받아서 재생해 주세요.');
  if (isNasFile(file)) return syncFixFail('NAS 직접 재생에서는 자막 싱크 자동수정을 쓸 수 없어요. NAS에서 다운로드한 뒤 로컬 파일로 재생해 주세요.');
  if (/^https?:\/\//i.test(file)) return syncFixFail('URL 스트림은 자막 싱크 자동수정을 쓸 수 없어요. 로컬 파일로 재생해 주세요.');
  if (!state.lyrics || state.lyrics.length < 8) return syncFixFail('현재 자막이 없거나 너무 적어요(' + ((state.lyrics || []).length) + '줄). 자막을 먼저 연결해 주세요.');
  if (!window.toda || !window.toda.subtitleSyncFix) return syncFixFail('자막 싱크 자동수정을 쓸 수 없어요.');
  const manualDelay = subSyncVal();
  const cues = state.lyrics.map((c) => ({ start: c.start + manualDelay, end: c.end + manualDelay, text: c.text }));
  syncFixRunning = true;
  const win = subProgressWindow('자막 싱크 자동수정 중', '음성 구간을 분석하고 있어요. 영상 길이에 따라 시간이 걸릴 수 있어요. 0%', 'syncfix');
  const sf = $('syncFixStatus'); if (sf) sf.textContent = '자막 싱크 자동수정 중이에요… 0%';
  const r = await window.toda.subtitleSyncFix({
    file, cues, audioTrack: state.tracks ? state.audioTrack : null
  }).catch((e) => ({ ok: false, error: String(e && e.message || e) }));
  syncFixRunning = false;
  const signed = (v) => (v >= 0 ? '+' : '') + Number(v || 0).toFixed(2) + '초';
  if (r && r.ok && r.cues && r.cues.length) {
    const appliedNow = state.current === file;
    if (appliedNow) {
      state.lyrics = r.cues; renderLyricsWindow._sig = null;
      setSubSync(0, true); // 수정 자막에 이미 반영됐으니 수동 싱크 초기화
      refreshCue();
    }
    const driftLine = r.usedDrift
      ? '드리프트: 시간당 ' + signed(r.driftSecPerHour) + ' (영상 전체 ' + signed(r.driftTotalSec) + ')'
      : '드리프트: 없음 (전체 오프셋만 수정)';
    const body = (r.alreadySynced ? '이미 싱크가 잘 맞고 있어요.<br>' : '') +
      '오프셋 시작 ' + signed(r.offsetStart) + ' · 중간 ' + signed(r.offsetMid) + ' · 끝 ' + signed(r.offsetEnd) + '<br>' +
      driftLine + '<br>' +
      '신뢰도 ' + Math.round((r.confidence || 0) * 100) + '% (유사도 ' + Number(r.score || 0).toFixed(2) + ')<br>' +
      (appliedNow ? '현재 재생에 바로 적용했어요.' : '재생 중인 영상이 바뀌어 현재 화면에는 적용하지 않았어요.') +
      '<br><span class="save-line">저장 위치: ' + esc(r.file) + (r.savedToFallback ? ' (영상 폴더에 쓸 수 없어 저장 폴더로 옮겼어요)' : '') + '</span>';
    if (win.isConnected) showSubWindow('자막 싱크 자동수정 완료', body, [{ id: 'ok', label: '확인' }]);
    if (sf) sf.textContent = '완료: 오프셋 ' + signed(r.offsetMid) + ', ' + driftLine + ', 신뢰도 ' + Math.round((r.confidence || 0) * 100) + '%. 저장 위치: ' + r.file;
    toast('자막 싱크 자동수정 완료 (신뢰도 ' + Math.round((r.confidence || 0) * 100) + '%)');
    return;
  }
  if (r && r.needsConfirm && r.cues && r.cues.length) {
    const body = esc(r.error || '') + '<br>후보 오프셋 ' + signed(r.offsetMid) +
      ' · 신뢰도 ' + Math.round((r.confidence || 0) * 100) + '%<br>' +
      '후보 자막은 저장해 뒀어요. 현재 재생에 적용할까요?<br>' +
      '<span class="save-line">저장 위치: ' + esc(r.file) + '</span>';
    if (sf) sf.textContent = '후보 준비: 오프셋 ' + signed(r.offsetMid) + ', 신뢰도 ' + Math.round((r.confidence || 0) * 100) + '%. 적용 여부를 선택해 주세요.';
    showSubWindow('자막 싱크 후보', body, [
      { id: 'apply', label: '적용하기', run: () => {
          if (state.current === file) { state.lyrics = r.cues; renderLyricsWindow._sig = null; setSubSync(0, true); refreshCue(); }
          toast('자막 싱크 후보를 적용했어요.');
          if (sf) sf.textContent = '적용 완료: 오프셋 ' + signed(r.offsetMid) + '. 저장 위치: ' + r.file;
        } },
      { id: 'skip', label: '적용 안 함' }
    ]);
    return;
  }
  const msg = (r && r.error) || '원인을 확인해 주세요.';
  if (win.isConnected) showSubWindow('자막 싱크 자동수정 중단', esc(msg), [{ id: 'ok', label: '확인' }]);
  if (sf) sf.textContent = '중단: ' + msg;
}
let aiTranslateBusy = false; // v1.8.3 중복 실행 가드
async function runAiTranslate(file) {
  if (aiTranslateBusy) { toast('이미 AI 번역이 진행 중이에요. 중단하거나 끝난 뒤 다시 눌러주세요.'); return; }
  const model = normalizeAiModel(state.settings.aiModel);
  if (model === 'whisper') return runWhisper(file);
  if (!state.lyrics || !state.lyrics.length) {
    showSubWindow('AI 번역할 자막이 없어요', '원본 자막이 없어서 바로 번역할 수 없어요. Whisper로 먼저 만들거나 자막 검색에서 받아주세요.', [
      { id: 'whisper', label: 'Whisper 생성', run: () => runWhisper(file) },
      { id: 'search', label: '자막 검색', run: () => { $('drawer').hidden = false; const b = $('opensubSearchBtn'); if (b) b.click(); } },
      { id: 'close', label: '닫기' }
    ]);
    return;
  }
  const meta = AI_MODELS[model];
  const apiKey = aiKeyFor(model); const apiKey2 = aiKeys().papagoSecret || '';
  if (!apiKey) { openAiDrawer(meta.label + ' 개인 API 키가 필요해요. 아래에 입력해 주세요. ' + meta.hint); return; }
  if (meta.key2 && !apiKey2) { openAiDrawer('Papago Client Secret도 입력해 주세요.'); return; }
  const win = subProgressWindow('AI 한국어 번역 중', meta.label + '로 자막을 번역하고 있어요. 0%', 'ai');
  aiTranslateBusy = true; syncAiCancelBtn();
  const r = await window.toda.translateSubtitle({ text: cuesToSrt(state.lyrics), model, apiKey, apiKey2,
    context: collectAiContext(), options: collectAiOptions(), zhipuEndpoint: zhipuEndpointVal(), currentFile: file })
    .catch((e) => ({ ok: false, error: String(e && e.message || e) }));
  aiTranslateBusy = false; syncAiCancelBtn();
  if (r && r.ok && r.text) {
    const cues = parseSrtCues(r.text);
    if (cues.length && state.current === file) {
      state.lyrics = cues; renderLyricsWindow._sig = null; refreshCue();
      if (win.isConnected) showSubWindow('AI 한국어 번역 완성', '자막 ' + cues.length + '줄을 연결했어요.' + (r.warning ? ' ' + esc(r.warning) : '') + (r.file ? '<br><span class="save-line">저장 위치: ' + esc(r.file) + '</span>' : ''), [{ id: 'ok', label: '확인' }]);
      toast('AI 한국어 자막 ' + cues.length + '줄 연결했어요.'); return;
    }
  }
  if (r && r.cancelled) { if (win.isConnected) showSubWindow('AI 번역 중단', esc(r.error), [{ id: 'ok', label: '확인' }]); const st = $('aiStatus'); if (st) st.textContent = r.error; return; }
  if (win.isConnected) showSubWindow('AI 번역 실패', esc((r && r.error) || '응답을 자막으로 읽지 못했어요.'), [{ id: 'ok', label: '확인' }]);
  openAiDrawer('AI 번역 실패: ' + ((r && r.error) || '응답을 자막으로 읽지 못했어요.'));
}
function askSubtitleChoice(file) {
  showSubWindow('자막이 없어요', '같은 이름 자막을 찾지 못했어요. 어떻게 할까요?', [
    { id: 'whisper', label: 'Whisper 생성', run: () => runWhisper(file) },
    { id: 'ai', label: 'AI 번역', run: () => runAiTranslate(file) },
    { id: 'search', label: '자막 검색', run: () => { $('drawer').hidden = false; const b = $('opensubSearchBtn'); if (b) b.click(); } },
    { id: 'off', label: '자막 끄기', run: () => { saveSettings({ subtitleMode: 'off' }); const sel = $('subtitleMode'); if (sel) sel.value = 'off'; state.lyrics = []; state.cue = null; hideSubs(); toast('자막을 껐어요.'); } }
  ]);
}
function assStripOn() { return state.settings.subtitleAssStrip !== false; }
function subtitleUrl(file, extra) { return 'http://127.0.0.1:47821/subtitle?file=' + encodeURIComponent(file) + '&assStrip=' + (assStripOn() ? '1' : '0') + (extra || ''); }
function setAssStrip(on) {
  saveSettings({ subtitleAssStrip: Boolean(on) });
  const chk = $('subtitleAssStripChk'); if (chk) chk.checked = Boolean(on);
  if (subPanel) { const q = subPanel.querySelector('#qsAssStrip'); if (q) q.checked = Boolean(on); }
  toast(on ? 'ASS 효과 없애기 켜짐 — 일반 자막으로 표시해요.' : 'ASS 효과 유지 — 굵기·기울임·색상·줄바꿈을 살려요.');
  if (state.current && !ytMode()) loadSubtitlesFor(state.current, document.body.classList.contains('audio-mode'));
}
async function loadSubtitlesFor(file, isAudio) {
  const mode = state.settings.subtitleMode || 'existing';
  if (mode === 'off' && !isAudio) { state.lyrics = []; state.cue = null; hideSubs(); return; }
  /* v1.7.1 NAS 자막: 같은 이름 자막(짝 연결)을 먼저, 없으면 내장 자막 추출 */
  if (isNasFile(file) && !isAudio) {
    const sideUrl = nasSubtitleByUrl.get(file);
    const target = sideUrl || file;
    const slang = trackLangMemoryOn() ? (state.settings.prefSubtitleLang || '') : '';
    try {
      const d = await (await fetch(subtitleUrl(target, slang ? '&slang=' + encodeURIComponent(slang) : ''))).json();
      if (state.current !== file) return;
      state.lyrics = d.cues || []; renderLyricsWindow._sig = null; refreshCue();
      if (state.lyrics.length) {
        if (d.embeddedTrack != null) { state.subtitleTrack = d.embeddedTrack; updateTrackButtons(); }
        toast(sideUrl ? 'NAS 같은 이름 자막 연동됨' : 'NAS 내장 자막 연동됨');
        return;
      }
    } catch {}
    if (state.current !== file) return;
    if (mode === 'ask') askSubtitleChoice(file);
    else if (mode === 'whisper') toast('NAS 자막이 없어요. 다운로드한 뒤 Whisper 생성을 써주세요.');
    else if (mode === 'ai') toast('NAS 자막이 없어요. 자막 검색에서 받아주세요.');
    return;
  }
  /* v1.7.1 기억한 자막 언어가 내장 트랙에 있으면 그 트랙을 먼저 연결한다. */
  if (!isAudio && trackLangMemoryOn() && (state.settings.prefSubtitleLang || Number.isInteger(state.settings.prefSubtitleIndex)) && !isNasFile(file) && !/^https?:\/\//.test(file)) {
    const tr = state.tracks || await Promise.race([fetchTracks(file), new Promise((r) => setTimeout(() => r(null), 1500))]);
    if (state.current !== file) return;
    if (tr && tr.subtitle && tr.subtitle.length) {
      const idx = pickPreferredTrack(tr.subtitle, state.settings.prefSubtitleLang, state.settings.prefSubtitleIndex, true);
      if (idx >= 0) {
        const t = tr.subtitle[idx];
        try {
          const d = await (await fetch(subtitleUrl(file, '&strack=' + idx + '&scodec=' + encodeURIComponent(t.codec || '')))).json();
          if (state.current !== file) return;
          if (d.cues && d.cues.length) {
            state.lyrics = d.cues; state.subtitleTrack = idx; updateTrackButtons();
            renderLyricsWindow._sig = null; refreshCue();
            toast('기억한 자막 언어 적용 · ' + trackLabel(t, idx, tr.subtitle.length));
            return;
          }
        } catch {}
      }
    }
  }
  /* v1.7.1 Mornye 가사 짝: 목록 단계에서 짝지은 같은 이름 가사파일(.lrc 우선)을
     검색 없이 바로 읽는다(EUC-KR 디코딩은 /subtitle 서버가 처리). */
  const pairedLyrics = isAudio ? ((mornyeMeta.get(file) || {}).lyricsPath || '') : '';
  fetch(subtitleUrl(pairedLyrics || file, (!isAudio && trackLangMemoryOn() && state.settings.prefSubtitleLang) ? '&slang=' + encodeURIComponent(state.settings.prefSubtitleLang) : '')).then((r) => r.json()).then((d) => {
    if (state.current !== file) return;
    state.lyrics = d.cues || []; renderLyricsWindow._sig = null; refreshCue();
    if (d.embeddedTrack != null) { state.subtitleTrack = d.embeddedTrack; updateTrackButtons(); toast('내장 자막 트랙 연동됨'); }
    else if (d.embedded) toast('내장 가사 연동됨');
    else if (pairedLyrics) toast('Mornye 가사 연동됨 · ' + baseName(pairedLyrics));
    else if (d.side) toast(/\.lrc$/i.test(d.side) ? '같은 이름 가사 연동됨' : '같은 이름 자막 연동됨');
    if (isAudio) { if (!state.lyrics.length) autoFindLyrics(file); return; }
    if (!state.lyrics.length) {
      if (mode === 'ask') askSubtitleChoice(file);
      else if (mode === 'whisper') runWhisper(file);
      else if (mode === 'ai') runAiTranslate(file);
    } else if (mode === 'ai') runAiTranslate(file);
  }).catch(() => {});
}
/* HEVC 등 로컬 영상은 mpv 강제 재생, 실패하면 FFmpeg 변환 스트림으로 폴백.
   (기존: 전부 /stream 변환이라 HEVC mp4가 하드웨어 경로에서 죽으면 검은 화면) */
let mpvPending = null; // {file, resumePos, started, seeked, timer}
function ffmpegFallbackPlay(file, resumePos, why) {
  if (state.current !== file) return;
  if (mpvPending && mpvPending.file === file) { clearTimeout(mpvPending.timer); mpvPending = null; }
  if (window.toda) { try { window.toda.command('stop'); } catch {} window.toda.hideVideo(); }
  fallback.style.display = 'block';
  toast('mpv 재생이 안 돼 FFmpeg 변환으로 재생해요' + (why ? ' (' + why + ')' : ''));
  setStreamSrc(file, resumePos || 0);
  probeDuration(file);
}
function mpvMarkStarted() {
  if (!mpvPending || state.current !== mpvPending.file) return;
  mpvPending.started = true;
  if (!mpvPending.seeked && mpvPending.resumePos > 0 && window.toda) {
    mpvPending.seeked = true;
    window.toda.command('seek', mpvPending.resumePos);
    state.position = mpvPending.resumePos; updateTime();
  }
  clearTimeout(mpvPending.timer);
}
async function play(file) {
  if (castState.active && !castState.internalPlay && file && file !== state.current
      && !String(file).startsWith('youtube:')) { castPlayFile(file); return; }
  /* v1.4.7 [패치 4-4] 재생목록의 유튜브 즐겨찾기 키(youtube:ID|제목)는 로컬 파일이 아니라
     임베디드 재생로 연결한다(전체 반복·다음 곡 진행이 즐겨찾기 목록에서 죽던 결함). */
  const ytKey = /^youtube:([^|]+)\|(.*)$/.exec(file);
  if (ytKey) return embedYoutube(ytKey[1], ytKey[2]);
  /* v1.7.1 이북·웹툰·만화: 로컬·NAS 모두 뷰어로 연다 */
  if (window.__todaBook && window.__todaBook.isBookFile(file)) {
    const sibs = (state.files || []).filter((f) => window.__todaBook.isBookFile(f)).map((f) => ({ url: f, name: baseName(f) }));
    return window.__todaBook.openBookViewer(file, baseName(file), sibs);
  }
  /* v1.8.7 NAS 세션 만료 시 저장 서버로 재연결해 같은 파일 재생 */
  if (isNasFile(file) && window.toda && window.toda.nasSessionAlive && !nasReconnecting.has(file)) {
    let alive = true;
    try { const a = await window.toda.nasSessionAlive(file); alive = !!(a && a.alive); } catch { alive = true; }
    if (!alive) {
      nasReconnecting.add(file);
      toast('NAS 연결이 만료돼 다시 연결하는 중이에요…');
      let fresh = null;
      try { fresh = await reconnectNasFile(file); } catch {}
      nasReconnecting.delete(file);
      if (fresh && fresh !== file) {
        state.recent = (state.recent || []).map((f) => (f === file ? fresh : f));
        playlist = playlist.map((f) => (f === file ? fresh : f));
        return play(fresh);
      }
      toast('NAS 파일을 다시 찾지 못했어요. 왼쪽 NAS에서 서버를 다시 연결해 주세요.');
      return;
    }
  }
  closeYoutube(); mvChainFile = null; resetAb(true);
  state.lyrics = []; state.cue = null; updateKaraoke();   // v1.3.3 [패치2] 곡 변경 시 이전 가사 하이라이트 잔상 즉시 초기화
  const _pi = playlist.indexOf(file); if (_pi >= 0) playIndex = _pi;
  state.settings.subtitleDelay = 0; updateSubSyncLabel(); state.audioSync = 0; if (audioDelayNode) audioDelayNode.delayTime.value = 0;
  const isAudio = /\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(file);
  document.body.classList.toggle('audio-mode', isAudio);
  const _ma = $('musicActions'); if (_ma) _ma.hidden = !isAudio;   // v1.9.3 음악 재생화면 뮤비·다운 버튼
  const art = $('albumArt');
  if (isAudio && !/^https?:\/\//.test(file)) { art.hidden = false; art.src = 'http://127.0.0.1:47821/cover?file=' + encodeURIComponent(file); art.onerror = () => { art.hidden = true; }; }
  else art.hidden = true;
  streamResumeCount = 0;   // v1.5.8 새 파일이면 이어재생 횟수 리셋
  state.current = file; $('favBtn').textContent = favorites().includes(file) ? '★' : '☆'; state.seekBase = 0; state.realDuration = 0;
  /* v1.5.6 최근 재생: 재생 시작마다 메인에 쌓고 렌더러 목록도 즉시 갱신(클릭 재생 가능) */
  if (window.toda && window.toda.addRecent && !/^(youtube:|nasfolder:)/.test(file)) {
    state.recent = [file, ...(state.recent || []).filter((f) => f !== file)].slice(0, 50);
    window.toda.addRecent(file).then((r) => { if (Array.isArray(r)) state.recent = r; }).catch(() => {});
  }
  state.chapters = []; state.audioTrack = 0; state.subtitleTrack = -1; state.tracks = null; updateTrackButtons();
  /* v1.7.1 기억한 오디오 언어를 스트림 시작 전에 골라 처음부터 그 음성으로 재생 */
  if (!isAudio && trackLangMemoryOn() && (state.settings.prefAudioLang || Number.isInteger(state.settings.prefAudioIndex)) && !isNasFile(file) && !/^https?:\/\//.test(file)) {
    const tr = await Promise.race([fetchTracks(file), new Promise((r) => setTimeout(() => r(null), 1500))]);
    if (state.current !== file) return;
    if (tr && tr.audio && tr.audio.length) {
      const idx = pickPreferredTrack(tr.audio, state.settings.prefAudioLang, state.settings.prefAudioIndex, false);
      if (idx > 0) { state.audioTrack = idx; updateTrackButtons(); setTimeout(() => { if (state.current === file) toast('기억한 오디오 언어 적용 · ' + trackLabel(tr.audio[idx], idx, tr.audio.length)); }, 600); }
    }
  } else if (!isNasFile(file) && !/^https?:\/\//.test(file)) fetchTracks(file);
  if (!isNasFile(file)) fetch('http://127.0.0.1:47821/chapters?file=' + encodeURIComponent(file)).then((r) => r.json()).then((d) => { if (state.current === file) state.chapters = d.chapters || []; renderChapterDots(); }).catch(() => {});
  // v1.4.4 [패치2] 곡/영상 변경 시 이전 곡의 currentTime/duration 잔상 즉시 초기화
  // (이전 곡 길이가 그대로 남아 본 화면·PiP 시간바가 어긋나 보이는 원인 차단)
  state.position = 0; state.duration = 0; updateTime();
  setMarqueeText($('nowTitle'), isAudio ? mornyeDisplayTitle(file) : baseName(file)); $('emptyState').style.display = 'none';
  if (file && !playlist.includes(file)) { playlist.push(file); store.set('playlist', playlist.slice(-200)); }
  playIndex = playlist.indexOf(file);
  const pos = Number(store.get('resume', {})[file]) || 0;   // v1.9.3 음원도 이어보기 위치 복원
  const resumePos = pos > 10 ? pos : 0;
  renderList(state.files.length ? state.files : [file], $('listTitle').textContent);
  if (isNasFile(file)) {
    /* v1.5.1 NAS 릴레이는 <video>가 Range로 직접 재생한다.
       기존에는 /stream(ffmpeg 프로브+변환)으로 다시 감싸 프로브 타임아웃·동시
       릴레이 요청 경합으로 검은 화면+00:00에서 멈췄다. 길이는 loadedmetadata로 잡는다. */
    if (window.toda) window.toda.hideVideo();
    fallback.style.display = 'block';
    state.srcSwitching = true; state.seekBase = 0;
    fallback.preload = 'auto';   // v1.5.2 NAS 버퍼를 최대한 쌓도록 힌트
    if (fallback.src !== file) fallback.src = file;
    if (resumePos > 0) { const _f = file; const _seek = () => { if (state.current === _f) { try { fallback.currentTime = resumePos; } catch {} state.position = resumePos; updateTime(); } };
      if (fallback.readyState >= 1) _seek(); else fallback.addEventListener('loadedmetadata', _seek, { once: true }); }
    fallback.play().catch((e) => toast('NAS 재생을 시작하지 못했어요: ' + (e && e.message || e)));
    loadSubtitlesFor(file, isAudio);
  } else if (/^https?:\/\//.test(file)) {
    if (window.toda) window.toda.hideVideo();
    fallback.style.display = 'block';
    setStreamSrc(file, resumePos);
    probeDuration(file);
    loadSubtitlesFor(file, isAudio);
  } else if (!isAudio && window.toda && window.toda.play) {
    // 로컬 영상(HEVC 포함): mpv 강제. 6초 안에 재생이 안 잡히면 FFmpeg 변환 폴백.
    stopFallbackStream(); // fallback display none -> mpvMode
    const pend = { file, resumePos, started: false, seeked: false, timer: null };
    mpvPending = pend;
    pend.timer = setTimeout(() => { if (mpvPending === pend && !pend.started) ffmpegFallbackPlay(file, resumePos, 'mpv 무응답'); }, 6000);
    loadSubtitlesFor(file, isAudio);
    window.toda.play(file).then((r) => {
      if (state.current !== file) return;
      if (r && r.fallback) ffmpegFallbackPlay(file, resumePos, 'mpv 엔진 없음');
    }).catch(() => ffmpegFallbackPlay(file, resumePos, 'mpv 실행 실패'));
  } else {
    if (window.toda) window.toda.hideVideo();
    fallback.style.display = 'block';
    setStreamSrc(file, resumePos);
    probeDuration(file);
    loadSubtitlesFor(file, isAudio);
  }
  state.paused = false; setPlayIcon(false); refreshInfoBox(); applyVideoFilter();
  // 이어보기: 처음부터 저장 위치(ss=resumePos)로 스트림을 연다.
  // (기존: 0초로 틀고 0.5초 뒤 교체 -> 시간바만 가 있고 실제 재생은 처음부터였다)
  if (resumePos > 0) { state.position = resumePos; updateTime(); toast('이어보기 ' + fmt(resumePos) + '부터 재생해요.'); }
}
function playFallback(file) {
  fallback.style.display = 'block'; fallback.src = file.startsWith('blob:') ? file : 'file:///' + file.replace(/\\/g, '/');
  fallback.play().catch(() => toast('이 형식은 mpv 엔진이 필요해요.'));
}
function seekTo(t) {
  if (castState.active) { t = Math.max(0, t); state.position = t; updateTime();
    castState.seeking = true;
    window.toda.castControl('seek', t)
      .then((r) => { if (r && r.ok === false) toast('TV 탐색 실패: ' + (r.error || '')); })
      .catch((e) => toast('TV 탐색 실패: ' + (e && e.message || e)))
      .finally(() => { castState.seeking = false; });
    return; }
  if (!state.current) return;
  t = Math.max(0, t);
  if (ytMode()) { ytCmd('seekTo', [t, true]); state.position = t; updateTime(); refreshCue(); return; }   // v1.3.3 [패치2] 시크 시 즉시 재동기화(잔상 제거)
  if (mpvMode()) { if (window.toda) window.toda.command('seek', t); state.position = t; updateTime(); refreshCue(); }
  else if (isNasFile(state.current)) {
    try { fallback.currentTime = t; } catch {}
    state.position = t; updateTime(); refreshCue();
  } else {
    if (!(state.duration > 0) && isStreamSource()) return toast('총 길이를 아직 확인하지 못했어요. 잠시 후 다시 시도해 주세요.');
    setStreamSrc(state.current, t);
    state.position = t; updateTime(); refreshCue();
  }
}
function seekBy(d) { seekTo((state.position || 0) + d); }
/* v1.9.6 볼륨 지각 곡선: 선형이면 저음량에서 한 단계가 배로 커져 블루투스에서
   갑자기 커진다는 피드백 반영. 표시값은 그대로, 실제 출력만 곡선 적용. */
function volumeCurve(v) { const x = Math.max(0, Math.min(150, Number(v) || 0)) / 100; return Math.pow(x, 1.6) * 100; }
function setVolume(v) {
  v = Math.max(0, Math.min(150, Math.round(Number(v) || 0)));
  if (castState.active) {
    state.settings.volume = v; $('volume').value = v;
    const lv = Math.min(1, v / 100); castState.volume = lv;
    if (castState.kind === 'chromecast')
      window.toda.castControl('volume', lv).catch(() => {});
    saveSettings({ volume: v }); return;
  }
  state.settings.volume = v; $('volume').value = v;
  fallback.volume = Math.min(1, volumeCurve(v) / 100);
  if (v > 100 || audioAmpPct() > 100 || (state.settings.audioChannel && state.settings.audioChannel !== 'stereo')) { if (ensureAudioGraph() && ampGain) ampGain.gain.value = (audioAmpPct() / 100) * Math.max(1, v / 100); }
  if (ytMode()) { ytCmd('setVolume', [Math.min(100, Math.round(volumeCurve(v)))]); if (v > 0 && state.muted) setMuted(false); }
  if (mpvMode() && window.toda) window.toda.command('volume', Math.round(volumeCurve(v) * 10) / 10);
  saveSettings({ volume: v });
}
function setMuted(m) {
  if (castState.active && castState.kind === 'chromecast') {
    state.muted = Boolean(m);
    $('muteBtn').textContent = state.muted ? '🔇' : '🔊';
    window.toda.castControl('volume', state.muted ? 0
      : Math.min(1, (state.settings.volume || 80) / 100)).catch(() => {});
    return;
  }
  state.muted = Boolean(m);
  fallback.muted = state.muted;
  $('muteBtn').textContent = state.muted ? '🔇' : '🔊';
  if (ytMode()) ytCmd(state.muted ? 'mute' : 'unMute');
  if (mpvMode() && window.toda) window.toda.command('set', 'mute', state.muted);
}
function clampSpeed(v) { v = Math.round(v * 4) / 4; return Math.min(3, Math.max(0.5, v)); }
function fmtSpeed(v) { return (Number.isInteger(v) ? String(v) : String(v)) + 'x'; }
function setSpeed(v, silent) {
  v = clampSpeed(Number(v) || 1);
  state.settings.speed = v;
  $('speedLabel').textContent = fmtSpeed(v);
  try { fallback.playbackRate = v; } catch {}
  if (ytMode()) ytCmd('setPlaybackRate', [v]);
  if (window.toda) window.toda.command('speed', v);
  saveSettings({ speed: v });
  if (!silent) toast('배속 ' + fmtSpeed(v));
}
function closeYoutube() { $('ytClick').hidden = true; const f = $('ytEmbed'); f.hidden = true; if (f.src !== 'about:blank') f.src = 'about:blank'; }
// 영상 종료: 앱은 끄지 않고 재생·화면·세션만 해제 (앱 종료 quitApp과 분리)
function stopAll() {
  if (castState.active) stopCastUi(false);
  hideFreeze();
  stopFallbackStream(); closeYoutube();
  if (window.toda) { window.toda.command('stop'); window.toda.hideVideo(); window.toda.setKaraoke(null); }
  state.current = null; state.ytCurrent = null; state.position = 0; state.duration = 0; state.paused = true; state.cue = null; state.lyrics = [];
  // v1.4.7 [패치 4-2] 종료 시 시간 상태 초기화(잔여 duration/스위칭 플래그 포함)
  state.seekBase = 0; state.realDuration = 0; state.srcSwitching = false;
  document.body.classList.remove('audio-mode'); $('albumArt').hidden = true;
  setPlayIcon(true); setMarqueeText($('nowTitle'), '동영상을 선택하세요');
  $('emptyState').style.display = ''; $('subLayer').hidden = true;
  $('seek').value = 0; $('timeLabel').textContent = '00:00 / 00:00'; updateTime(); refreshInfoBox(); renderList(state.files, $('listTitle').textContent);
  toast('영상을 종료했어요.');
}
/* ============ v1.4.8지푸 [수정3] 시간바 단일 소스 렌더(깜빡임 제거) ============
   기존: timeupdate(4Hz)·mpv property(수 Hz)·프로브 갱신이 #seek·#timeLabel을 중복 기록하고,
   별도 80ms setInterval이 다른 색상(#22c55e)의 그라데이션을 계속 덮어썼다
   (CSS transition 0.12s와 겹쳐 미세 깜빡임 발생).
   수정: updateTime()을 유일한 기록자로 두고, 표시 값(초 단위 라벨·퍼센트 버킷)이
   실제로 변할 때만 DOM에 쓴다. 드래그 중에는 사용자 미리보기가 우선한다. */
const __timebar = { label: null, val: -1, pct: -1, dragging: false };
function updateTime() { if ((state.chapters||[]).length && state.duration>0 && renderChapterDots._dur !== state.duration) { renderChapterDots._dur = state.duration; renderChapterDots(); }
  if (__timebar.dragging) return;   // 드래그 중 미리보기와의 충돌·점프 방지
  const total = state.duration > 0 ? fmt(state.duration) : (state.current ? '--:--' : '00:00');
  const label = fmt(state.position) + ' / ' + total;
  if (label !== __timebar.label) { $('timeLabel').textContent = label; __timebar.label = label; }
  if (state.duration > 0) {
    const val = Math.min(1000, Math.round(state.position / state.duration * 1000));
    if (val !== __timebar.val) { $('seek').value = val; __timebar.val = val; }
    const pct = val / 10;
    if (pct !== __timebar.pct) { $('seek').style.background = 'linear-gradient(90deg,#2ee66b,#159B06 ' + pct + '%,rgba(255,255,255,.18) ' + pct + '%)'; __timebar.pct = pct; }
  } else if (__timebar.val !== 0) {
    $('seek').value = 0; $('seek').style.background = 'linear-gradient(90deg,#2ee66b,#159B06 0%,rgba(255,255,255,.18) 0%)';
    __timebar.val = 0; __timebar.pct = 0;
  }
}
function updateInfo() { refreshInfoBox(); }
/* v1.6.4 재생 정보: 기존에는 mpv property 이벤트가 올 때만 infoBox를 썼는데
   HTML5 폴백 재생에서는 그 이벤트가 없어 재생 중에도 '아직 재생 정보가 없어요'가
   남았다. 현재 파일·위치·해상도를 직접 쓰고 /probe 결과(코덱·비트레이트)를
   파일별 캐시로 붙인다. 설정 열 때·재생 시작·2초 간격(설정 열려 있을 때) 갱신. */
const _infoProbeCache = {};
function refreshInfoBox() {
  const box = $('infoBox'); if (!box) return;
  if (!state.current) { box.textContent = '아직 재생 정보가 없어요.'; return; }
  const yt = /^youtube:([^|]+)\|?(.*)$/.exec(state.current);
  const lines = [];
  lines.push('제목: ' + ((yt && state.ytCurrent && state.ytCurrent.title) || baseName(state.current)));
  lines.push('출처: ' + (yt ? '유튜브' : isNasFile(state.current) ? 'NAS' : /^https?:\/\//.test(state.current) ? 'URL 스트림' : '로컬 파일'));
  if (!yt && !isNasFile(state.current)) lines.push('경로: ' + state.current);
  if (fallback.videoWidth && fallback.videoHeight) lines.push('해상도: ' + fallback.videoWidth + ' × ' + fallback.videoHeight);
  lines.push('재생시간: ' + fmt(state.realDuration || state.duration || 0));
  lines.push('현재 위치: ' + fmt(state.position || 0) + (state.paused ? ' (일시정지)' : ''));
  const d = _infoProbeCache[state.current];
  if (d) {
    if (d.video && d.video.codec) lines.push('영상 코덱: ' + d.video.codec + (d.video.fps ? ' · ' + d.video.fps + ' fps' : '') + (d.video.bitrate ? ' · ' + d.video.bitrate + ' kb/s' : ''));
    if (d.audio && d.audio.codec) lines.push('오디오 코덱: ' + d.audio.codec + (d.audio.sampleRate ? ' · ' + d.audio.sampleRate + 'Hz' : '') + (d.audio.bitrate ? ' · ' + d.audio.bitrate + ' kb/s' : ''));
    if (d.totalBitrate) lines.push('총합 비트레이트: ' + d.totalBitrate + ' kb/s');
    if (d.size) { const mb = d.size / 1048576; lines.push('파일 크기: ' + (mb >= 1024 ? (mb / 1024).toFixed(2) + ' GB' : mb.toFixed(1) + ' MB')); }
  } else if (!yt && !isNasFile(state.current) && !_infoProbeCache['_' + state.current]) {
    _infoProbeCache['_' + state.current] = 1;
    const f = state.current;
    fetch('http://127.0.0.1:47821/probe?file=' + encodeURIComponent(f)).then((r) => r.json()).then((dd) => { _infoProbeCache[f] = dd; refreshInfoBox(); }).catch(() => {});
  }
  const txt = lines.join('\n');
  if (box.textContent !== txt) box.textContent = txt;
}
setInterval(() => { const dr = $('drawer'); if (dr && !dr.hidden) refreshInfoBox(); }, 2000);
function quitApp() { toast('앱을 종료해요.'); setTimeout(() => { if (window.toda) window.toda.quit(); else window.close(); }, 150); }

/* ============ 부가 기능 (더보기 메뉴) ============ */
function nextChapter() { if (window.toda) window.toda.command('add', 'chapter', 1); toast('다음 챕터'); }
/* EQ·야간모드: WebAudio로 실제 재생 경로에 적용 (mpv 부재 시에도 동작) */
let audioCtx = null, eqFilters = [], eqGain = null, nightComp = null, normComp = null, normGain = null, audioDelayNode = null, normalizeOn = false;
let ampGain = null, chanGains = null, balanceNode = null;   // v1.7.1 증폭·채널·밸런스
function ensureAudioGraph() {
  if (audioCtx) { if (audioCtx.state === 'suspended') audioCtx.resume(); return true; }
  try {
    audioCtx = new (window.AudioContext || window.webkitAudioContext)();
    const src = audioCtx.createMediaElementSource(fallback);
    eqFilters = [80, 1000, 3000, 8000].map((f) => {
      const b = audioCtx.createBiquadFilter();
      b.type = 'peaking'; b.frequency.value = f; b.Q.value = 0.9; b.gain.value = 0;
      return b;
    });
    eqGain = audioCtx.createGain(); eqGain.gain.value = 1;   // v1.5.3 EQ 부스트 클리핑 방지 보상
    nightComp = audioCtx.createDynamicsCompressor();
    nightComp.threshold.value = 0; nightComp.ratio.value = 1;
    // v1.5.2 음량 정규화: 야간모드(강한 압축)와 구분되는 완만한 컴프레서+메이크업 게인
    normComp = audioCtx.createDynamicsCompressor();
    normComp.threshold.value = 0; normComp.ratio.value = 1; normComp.knee.value = 20;
    normGain = audioCtx.createGain(); normGain.gain.value = 1;
    audioDelayNode = audioCtx.createDelay(2.5); audioDelayNode.delayTime.value = 0;
    /* v1.7.1 증폭(최대 300%) → 채널 매트릭스(모노/좌만/우만/좌우교환) → 밸런스 → EQ */
    ampGain = audioCtx.createGain(); ampGain.gain.value = 1;
    const splitter = audioCtx.createChannelSplitter(2);
    const merger = audioCtx.createChannelMerger(2);
    chanGains = { ll: audioCtx.createGain(), lr: audioCtx.createGain(), rl: audioCtx.createGain(), rr: audioCtx.createGain() };
    splitter.connect(chanGains.ll, 0); chanGains.ll.connect(merger, 0, 0);
    splitter.connect(chanGains.rl, 1); chanGains.rl.connect(merger, 0, 0);
    splitter.connect(chanGains.lr, 0); chanGains.lr.connect(merger, 0, 1);
    splitter.connect(chanGains.rr, 1); chanGains.rr.connect(merger, 0, 1);
    balanceNode = audioCtx.createStereoPanner ? audioCtx.createStereoPanner() : audioCtx.createGain();
    src.connect(ampGain); ampGain.connect(splitter); merger.connect(balanceNode);
    let node = balanceNode;
    eqFilters.forEach((b) => { node.connect(b); node = b; });
    node.connect(eqGain); eqGain.connect(audioDelayNode); audioDelayNode.connect(normComp); normComp.connect(normGain);
    normGain.connect(nightComp); nightComp.connect(audioCtx.destination);
    return true;
  } catch { return false; }
}
function audioAmpPct() { return Math.max(100, Math.min(300, Math.round(Number(state.settings.audioAmp ?? 100) / 5) * 5)); }
function applyAudioAmpChannel() {
  const amp = audioAmpPct(), ch = state.settings.audioChannel || 'stereo', bal = Math.max(-100, Math.min(100, Math.round(Number(state.settings.audioBalance ?? 0))));
  const av = $('audioAmpVal'); if (av) av.textContent = amp + '%';
  const as = $('audioAmp'); if (as && Number(as.value) !== amp) as.value = amp;
  const cs = $('audioChannel'); if (cs && cs.value !== ch) cs.value = ch;
  const bv = $('audioBalanceVal'); if (bv) bv.textContent = bal === 0 ? '중앙' : (bal < 0 ? '왼쪽 ' + (-bal) : '오른쪽 ' + bal);
  const bs = $('audioBalance'); if (bs && Number(bs.value) !== bal) bs.value = bal;
  if (amp === 100 && ch === 'stereo' && bal === 0 && !audioCtx) return;   // 기본값이면 그래프를 만들지 않음
  if (!ensureAudioGraph()) return;
  if (ampGain) ampGain.gain.value = (amp / 100) * Math.max(1, (Number(state.settings.volume ?? 80)) / 100);
  if (chanGains) {
    const m = { stereo: [1,0,0,1], mono: [0.5,0.5,0.5,0.5], left: [1,1,0,0], right: [0,0,1,1], swap: [0,1,1,0] }[ch] || [1,0,0,1];
    chanGains.ll.gain.value = m[0]; chanGains.lr.gain.value = m[1]; chanGains.rl.gain.value = m[2]; chanGains.rr.gain.value = m[3];
  }
  if (balanceNode && balanceNode.pan) balanceNode.pan.value = bal / 100;
}
function setAudioAmp(v, silent) { state.settings.audioAmp = Math.max(100, Math.min(300, Math.round(Number(v) / 5) * 5)); saveSettings({ audioAmp: state.settings.audioAmp }); applyAudioAmpChannel(); if (!silent) toast('오디오 증폭 ' + audioAmpPct() + '%'); }
function setAudioChannel(ch) { state.settings.audioChannel = ch; saveSettings({ audioChannel: ch }); applyAudioAmpChannel(); toast('오디오 채널 · ' + ({ stereo:'스테레오', mono:'모노', left:'왼쪽만', right:'오른쪽만', swap:'좌우 바꾸기' }[ch] || ch)); }
function setAudioBalance(v, silent) { state.settings.audioBalance = Math.max(-100, Math.min(100, Math.round(Number(v) / 5) * 5)); saveSettings({ audioBalance: state.settings.audioBalance }); applyAudioAmpChannel(); if (!silent) toast('좌우 밸런스 ' + (state.settings.audioBalance === 0 ? '중앙' : state.settings.audioBalance)); }
function toggleNight() {
  night = !night;
  if (ensureAudioGraph() && nightComp) {
    nightComp.threshold.value = night ? -28 : 0;
    nightComp.ratio.value = night ? 10 : 1;
    nightComp.attack.value = 0.01; nightComp.release.value = 0.25;
  }
  toast(night ? '야간 모드 켜짐' : '야간 모드 꺼짐');
}
function toggleNormalize() {
  normalizeOn = !normalizeOn;
  if (ensureAudioGraph() && normComp && normGain) {
    // 정규화: 큰 소리는 눌러주고 작은 소리는 메이크업 게인으로 올려 편차를 줄인다.
    // 야간모드(threshold -28, ratio 10)보다 완만하게(threshold -18, ratio 3).
    normComp.threshold.value = normalizeOn ? -18 : 0;
    normComp.ratio.value = normalizeOn ? 3 : 1;
    normComp.attack.value = 0.05; normComp.release.value = 0.5;
    normGain.gain.value = normalizeOn ? 1.5 : 1;
  }
  toast(normalizeOn ? '음량 정규화 켜짐' : '음량 정규화 꺼짐');
}
/* v1.5.2 오디오 싱크 ±: 로컬/스트림은 ffmpeg adelay·atrim으로 재시작해 ± 모두 실제 적용.
   NAS 직접 재생은 WebAudio DelayNode로 늦추기(+)만 가능(앞당기기는 인과상 불가). */
function setAudioSync(v) {
  v = Math.max(-2, Math.min(2, Math.round(Number(v || 0) * 10) / 10));
  state.audioSync = v;
  const label = '오디오 싱크 ' + (v > 0 ? '+' : '') + v.toFixed(1) + 's';
  if (!state.current) { toast(label); return; }
  if (isNasFile(state.current)) {
    if (ensureAudioGraph() && audioDelayNode) audioDelayNode.delayTime.value = Math.max(0, v);
    toast(v < 0 ? label + ' (NAS에서는 늦추기만 적용돼요)' : label);
    return;
  }
  if (ytMode()) { toast(label + ' (유튜브에서는 적용 안 돼요)'); return; }
  setStreamSrc(state.current, Math.max(0, state.position || 0), v, true);
  toast(label);
}
/* v1.5.3 EQ 차이 확대: 프리셋 간 게인 폭을 크게 벌려 체감 차이를 키운다.
   부스트로 인한 클리핑은 eqGain 보상(최대 부스트의 약 55%만큼 전체를 낮춤)으로 막는다. */
const eqPresets = [['기본', [0, 0, 0, 0]], ['대사 강조', [-4, 9, 7, -3]], ['베이스', [14, -2, -3, -4]], ['선명', [-5, -2, 5, 13]],
  ['록', [10, -4, 3, 10]], ['팝', [6, 5, 7, 6]], ['재즈', [8, 4, -4, 7]], ['클래식', [7, -2, 2, 10]],
  ['보컬', [-7, 11, 9, -2]], ['저음 강화', [16, 3, -3, -5]], ['고음 선명', [-6, -3, 9, 15]]];
let eqI = 0;
function setEq(i) {
  eqI = i;
  if (ensureAudioGraph()) {
    const gains = eqPresets[eqI][1];
    eqFilters.forEach((b, j) => { b.gain.value = gains[j] || 0; });
    const maxBoost = Math.max(0, ...gains);
    if (eqGain) eqGain.gain.value = Math.max(0.42, Math.pow(10, (-maxBoost * 0.55) / 20));
  }
  toast('EQ ' + eqPresets[eqI][0]);
}
function cycleEq() { setEq((eqI + 1) % eqPresets.length); }
/* v1.9.4 구간반복: 더보기 아코디언 안에서 A/B를 각각 명시적으로 설정한다.
   (기존 한 버튼 토글은 A를 찍었는지 B를 찍었는지 화면에서 알 수 없었다)
   NAS·유튜브·FFmpeg 폴백은 mpv가 아니라 <video> 재생이라 mpv ab-loop 명령이
   닿지 않아 반응이 없었다. 재생 방식과 무관하게 렌더러가 위치를 감시해
   B에 닿으면 A로 되감는다(mpv 네이티브 ab-loop는 쓰지 않는다). */
function resetAb(silent) {
  abA = null; abB = null; abFile = null; abCooldownUntil = 0;
  if (!silent) toast('A-B 반복 해제'); if (typeof syncAbMenuLabels === 'function') syncAbMenuLabels();
}
function setAbA() {
  if (!state.current && !ytMode()) return toast('재생 중인 영상이 없어요.');
  abA = state.position || 0; abB = null; abFile = state.current || 'youtube';
  toast('A 지점 ' + fmt(abA) + ' · B 지점을 설정하세요'); syncAbMenuLabels();
}
function setAbB() {
  const t = state.position || 0;
  if (abA == null || abFile !== (state.current || 'youtube')) { toast('먼저 A 지점을 설정하세요.'); return; }
  if (t <= abA + 0.5) { toast('B 지점은 A 지점보다 뒤여야 해요.'); return; }
  abB = t;
  toast('A-B 구간반복 ' + fmt(abA) + ' ~ ' + fmt(abB)); syncAbMenuLabels();
}
function clearAb() { resetAb(false); }
function syncAbMenuLabels() { document.querySelectorAll('.menu-item').forEach((b) => { const lab = b.querySelector('span:nth-child(2)'); if (!lab) return; if (/^A 지점 설정/.test(lab.textContent)) lab.textContent = 'A 지점 설정 (현재 위치)' + (abA != null ? ' · ' + fmt(abA) : ''); if (/^B 지점 설정/.test(lab.textContent)) lab.textContent = 'B 지점 설정 · A-B 반복 시작' + (abB != null ? ' · ' + fmt(abB) : ''); }); }
setInterval(() => {
  if (abA == null || abB == null || state.paused) return;
  if (abFile !== (state.current || 'youtube')) return;
  if (Date.now() < abCooldownUntil) return;
  if ((state.position || 0) >= abB - 0.05) {
    abCooldownUntil = Date.now() + 2500; // 스트림 재열기 중 중복 시크 방지
    seekTo(abA);
  }
}, 200);
function favorites() { return store.get('favorites', []); }
function toggleFavorite() {
  if (ytMode() && state.ytCurrent) {
    const key = 'youtube:' + state.ytCurrent.id + '|' + (state.ytCurrent.title || state.ytCurrent.id);
    let f = favorites();
    if (f.includes(key)) { f = f.filter((x) => x !== key); toast('즐겨찾기에서 뺐어요.'); }
    else { f.unshift(key); toast('★ 즐겨찾기에 넣었어요. 나중에 즐겨찾기에서 다시 봐요.'); }
    store.set('favorites', f.slice(0, 200));
    return;
  }
  if (!state.current) return toast('재생 중인 파일이 없어요.');
  let f = favorites();
  if (f.includes(state.current)) { f = f.filter((x) => x !== state.current); toast('즐겨찾기에서 뺐어요.'); }
  else { f.unshift(state.current); toast('즐겨찾기에 넣었어요.'); }
  store.set('favorites', f.slice(0, 200));
}
function saveBookmark() { const b = store.get('bookmarks', []); b.push({ file: state.current, time: Math.floor(state.position || 0), at: Date.now() }); store.set('bookmarks', b.slice(-100)); toast('북마크 ' + fmt(state.position || 0)); }
/* v1.6.4 오디오·자막 트랙 전환 실제 구현.
   기존에는 mpv 명령(cycle audio/sub)만 보내 mpv 부재 시 반응이 없었다.
   이제 /tracks(ffprobe)로 트랙 목록을 받고, 오디오는 atrack 파라미터로
   스트림을 다시 열어 실제로 갈리고, 자막은 내장 트랙을 SRT로 추출해 연결한다. */
function trackLabel(t, i, total) {
  const bits = [(i + 1) + '/' + total];
  if (t.language) bits.push(t.language);
  if (t.title) bits.push(t.title);
  if (t.codec) bits.push(t.codec);
  if (t.channelLayout) bits.push(t.channelLayout);
  else if (t.channels) bits.push(t.channels + 'ch');
  return bits.join(' · ');
}
function updateTrackButtons() {
  const a = $('audioTrackBtn'); const b = $('subtitleTrackBtn');
  const tr = state.tracks;
  if (a) a.textContent = '오디오 트랙 전환' + (tr && tr.audio.length ? ' (' + (state.audioTrack + 1) + '/' + tr.audio.length + ')' : '');
  if (b) b.textContent = '자막 트랙 전환' + (tr && tr.subtitle.length ? ' (' + (state.subtitleTrack >= 0 ? (state.subtitleTrack + 1) : '-') + '/' + tr.subtitle.length + ')' : '');
}
/* v1.7.1 자막·오디오 언어 기억: 수동 전환한 언어를 저장해 다음 동영상에서
   같은 언어 트랙을 자동으로 고른다(일본어 음성+한글 자막 등). */
const LANG_NORM = { kor:'ko', ko:'ko', korean:'ko', jpn:'ja', ja:'ja', japanese:'ja', eng:'en', en:'en', english:'en', chi:'zh', zho:'zh', zh:'zh', chinese:'zh', spa:'es', es:'es', fra:'fr', fre:'fr', fr:'fr', deu:'de', ger:'de', de:'de', rus:'ru', ru:'ru', por:'pt', pt:'pt', ita:'it', it:'it', vie:'vi', vi:'vi', tha:'th', th:'th', ind:'id', id:'id', ara:'ar', ar:'ar', hin:'hi', hi:'hi', und:'' };
const LANG_LABEL = { ko:'한국어', ja:'일본어', en:'영어', zh:'중국어', es:'스페인어', fr:'프랑스어', de:'독일어', ru:'러시아어', pt:'포르투갈어', it:'이탈리아어', vi:'베트남어', th:'태국어', id:'인도네시아어', ar:'아랍어', hi:'힌디어' };
function normLang(v) { const k = String(v || '').trim().toLowerCase().split(/[-_]/)[0]; return LANG_NORM[k] ?? k; }
/* v1.7.1 피드백4: 내장 자막은 language가 und/빈값이고 제목에만 '한글/Korean'이
   적힌 경우가 많다. 제목에서도 언어를 읽어야 다음 화에서 자동 선택된다. */
const TITLE_LANG = [[/한글|한국어|korean|\bkor?\b/i,'ko'],[/일본어|japanese|\bjpn?\b/i,'ja'],[/영어|english|\beng?\b/i,'en'],[/중국어|chinese|\bchi|zho\b/i,'zh'],[/스페인어|spanish/i,'es'],[/프랑스어|french/i,'fr'],[/독일어|german/i,'de'],[/러시아어|russian/i,'ru']];
function trackLang(t) {
  const byLang = normLang(t && t.language);
  if (byLang) return byLang;
  const title = String((t && t.title) || '');
  for (const [re, code] of TITLE_LANG) if (re.test(title)) return code;
  return '';
}
function langLabel(v) { const n = normLang(v); return LANG_LABEL[n] || v || ''; }
function trackLangMemoryOn() { return state.settings.trackLangMemory !== false; }
function syncTrackLangLabel() {
  const el = $('trackLangMemoryLabel'); if (!el) return;
  const a = state.settings.prefAudioLang, b = state.settings.prefSubtitleLang;
  el.textContent = '기억한 언어: 오디오 ' + (a ? langLabel(a) : '없음') + ' · 자막 ' + (b ? langLabel(b) : '없음');
}
function rememberTrackLang(kind, track, idx) {
  if (!trackLangMemoryOn()) return;
  const lang = trackLang(track);
  const patch = kind === 'audio'
    ? { prefAudioLang: lang || state.settings.prefAudioLang || '', prefAudioIndex: idx }
    : { prefSubtitleLang: lang || state.settings.prefSubtitleLang || '', prefSubtitleIndex: idx };
  saveSettings(patch); syncTrackLangLabel();
}
function pickPreferredTrack(list, prefLang, prefIndex, isSubtitle) {
  if (!list || !list.length) return -1;
  const usable = (t) => !(isSubtitle && t.bitmap);
  const want = normLang(prefLang);
  if (want) { const i = list.findIndex((t) => usable(t) && trackLang(t) === want); if (i >= 0) return i; }
  if (Number.isInteger(prefIndex) && prefIndex >= 0 && prefIndex < list.length && usable(list[prefIndex])) return prefIndex;
  return -1;
}
async function fetchTracks(file) {
  try {
    const d = await (await fetch('http://127.0.0.1:47821/tracks?file=' + encodeURIComponent(file))).json();
    if (state.current !== file) return null;
    state.tracks = { audio: d.audio || [], subtitle: d.subtitle || [] };
    updateTrackButtons();
    return state.tracks;
  } catch { return null; }
}
async function ensureTracks() {
  if (!state.current) { toast('재생 중인 파일이 없어요.'); return null; }
  if (ytMode()) { toast('유튜브에서는 트랙 전환을 쓸 수 없어요.'); return null; }
  if (isNasFile(state.current)) { toast('NAS 직접 재생에서는 트랙 전환을 쓸 수 없어요. 다운로드 후 재생해 주세요.'); return null; }
  if (state.tracks) return state.tracks;
  toast('트랙 목록 확인 중…');
  const tr = await fetchTracks(state.current);
  if (!tr) toast('트랙 목록을 읽지 못했어요.');
  return tr;
}
async function cycleAudioTrack() {
  const tr = await ensureTracks(); if (!tr) return;
  if (!tr.audio.length) { toast('오디오 트랙이 없어요.'); return; }
  if (tr.audio.length === 1) { toast('오디오 트랙이 1개예요 · ' + trackLabel(tr.audio[0], 0, 1)); return; }
  state.audioTrack = (state.audioTrack + 1) % tr.audio.length;
  rememberTrackLang('audio', tr.audio[state.audioTrack], state.audioTrack);
  updateTrackButtons();
  captureFreeze();
  setStreamSrc(state.current, Math.max(0, state.position || 0), state.audioSync || 0, true);
  toast('오디오 트랙 ' + trackLabel(tr.audio[state.audioTrack], state.audioTrack, tr.audio.length));
}
async function cycleSubtitleTrack() {
  const tr = await ensureTracks(); if (!tr) return;
  if (!tr.subtitle.length) { toast('내장 자막 트랙이 없어요. 같은 이름 자막 파일이 있으면 그걸 써요.'); return; }
  const file = state.current;
  state.subtitleTrack = (state.subtitleTrack + 1) % tr.subtitle.length;
  rememberTrackLang('subtitle', tr.subtitle[state.subtitleTrack], state.subtitleTrack);
  const idx = state.subtitleTrack;
  const t = tr.subtitle[idx];
  updateTrackButtons();
  if ((state.settings.subtitleMode || 'existing') === 'off') {
    saveSettings({ subtitleMode: 'existing' });
    const sel = $('subtitleMode'); if (sel) sel.value = 'existing';
  }
  if (t.bitmap) { state.lyrics = []; state.cue = null; hideSubs(); toast('자막 트랙 ' + trackLabel(t, idx, tr.subtitle.length) + ' — 그림 자막이라 텍스트로 못 바꿔요.'); return; }
  toast('자막 트랙 ' + trackLabel(t, idx, tr.subtitle.length) + ' 불러오는 중…');
  try {
    const d = await (await fetch(subtitleUrl(file, '&strack=' + idx + '&scodec=' + encodeURIComponent(t.codec || '')))).json();
    if (state.current !== file || state.subtitleTrack !== idx) return;
    state.lyrics = d.cues || []; renderLyricsWindow._sig = null; refreshCue();
    toast(state.lyrics.length
      ? '자막 트랙 ' + trackLabel(t, idx, tr.subtitle.length) + ' · ' + state.lyrics.length + '줄'
      : '자막 트랙 ' + trackLabel(t, idx, tr.subtitle.length) + ' — 읽을 자막이 없어요.');
  } catch { toast('자막 트랙을 불러오지 못했어요.'); }
}
function toggleTrack() { trackFlip = !trackFlip; if (trackFlip) cycleAudioTrack(); else cycleSubtitleTrack(); }
function aspectScale(which) { const v = which === 'x' ? state.settings.aspectScaleX : state.settings.aspectScaleY; return Math.max(50, Math.min(150, Math.round(Number(v ?? 100) || 100))); }
function applyTransform() { fallback.style.transform = 'rotate(' + rot + 'deg) scale(' + ((1 + zoom) * aspectScale('x') / 100) + ',' + ((1 + zoom) * aspectScale('y') / 100) + ')'; }
function setAspectScale(which, v, silent) {
  const val = Math.max(50, Math.min(150, Math.round(Number(v) || 100)));
  const key = which === 'x' ? 'aspectScaleX' : 'aspectScaleY';
  state.settings[key] = val; saveSettings({ [key]: val });
  const sl = $(key), lb = $(key + 'Val'); if (sl) sl.value = val; if (lb) lb.textContent = val + '%';
  applyTransform();
  if (!silent) toast('화면 ' + (which === 'x' ? '가로' : '세로') + ' 미세 조정 ' + val + '%');
}
function rotateVideo() { rot = (rot + 90) % 360; applyTransform(); toast('회전 ' + rot + '°'); }
function cycleZoom() {
  setTimeout(() => { document.querySelectorAll('*').forEach((el) => { if (/줌 단계/.test(el.textContent) && el.textContent.trim().length < 20) { const t = '줌 단계' + (zoom ? ' ' + Math.round(zoom / 0.25) + '단계' : ' 원래대로'); if (el.children.length) el.childNodes.forEach((n) => { if (n.nodeType === 3 && /줌/.test(n.textContent)) n.textContent = t; }); else el.textContent = t; } }); }, 0); zoom = zoom >= 1 ? 0 : zoom + 0.25; applyTransform(); toast(zoom === 0 ? '줌 원래대로' : '줌 ' + Math.round(zoom / 0.25) + '단계 (' + Math.round((1 + zoom) * 100) + '%)'); }
function toggleOntop() { ontop = !ontop; if (window.toda) window.toda.command('set', 'ontop', ontop ? 'yes' : 'no'); toast(ontop ? '항상 위 켜짐' : '항상 위 꺼짐'); }
function takeShot() { shotNow(); }
function renderChapterDots() {
  const box = $('chapterDots'); if (!box) return;
  box.innerHTML = '';
  const dur = state.realDuration || state.duration || 0;
  if (!dur || !(state.chapters || []).length) return;
  state.chapters.forEach((c) => { const i = document.createElement('i'); i.style.left = Math.min(100, Math.max(0, c.start / dur * 100)) + '%'; i.title = fmt(c.start) + ' ' + (c.title || ''); box.appendChild(i); });
}
async function captureGif() {
  if (!window.toda || !window.toda.captureGif) return toast('GIF 캡처를 쓸 수 없어요.');
  if (!state.current || ytMode()) return toast('유튜브 재생에서는 GIF 캡처가 안 돼요. 로컬·NAS 영상에서 써 주세요.');
  toast('GIF 캡처 중... 현재 위치부터 3초'); document.querySelectorAll('.menu-item').forEach((b) => { const lab = b.querySelector('span:nth-child(2)'); if (lab && /^캡처 GIF/.test(lab.textContent)) lab.textContent = '캡처 GIF 만드는 중…'; });
  try {
    const r = await window.toda.captureGif(state.current, state.position || 0);
    toast(r && r.ok ? 'GIF 저장했어요 · 다운로드/ToDaPlayer' : ((r && r.error) || 'GIF 캡처 실패')); document.querySelectorAll('.menu-item').forEach((b) => { const lab = b.querySelector('span:nth-child(2)'); if (lab && /^캡처 GIF/.test(lab.textContent)) lab.textContent = r && r.ok ? '캡처 GIF 저장했어요 ✓' : '캡처 GIF (현재 위치부터 3초)'; });
  } catch (e) { toast('GIF 캡처 실패 · ' + (e && e.message || e)); }
}
/* v1.9.4 자막 시간창 실시간 연동: 전체 자막을 시간순으로 보여주고, 재생 위치에
   해당하는 줄을 강조하며 자동으로 따라 스크롤한다. 줄을 누르면 그 구간으로 이동.
   (기존에는 처음 500줄만 정적으로 떠서 현재 구간을 알 수 없었다) */
async function openSubtitleTimeWindow(anchor) {
  if (!(state.lyrics || []).length && state.current && !ytMode()) {
    toast('자막 불러오는 중…');
    try { const d = await (await fetch(subtitleUrl(state.current))).json(); if (d && d.cues && d.cues.length) { state.lyrics = d.cues; renderLyricsWindow._sig = null; refreshCue(); } } catch {}
  }
  if (!(state.lyrics || []).length) return toast('자막이 없어요. 자막을 먼저 연결해 주세요.');
  const panel = document.createElement('div');
  panel.className = 'popup-menu sub-time-window';
  panel.addEventListener('mousedown', (e) => e.stopPropagation());
  panel.addEventListener('click', (e) => e.stopPropagation());
  const head = document.createElement('div'); head.className = 'menu-head';
  const title = document.createElement('span'); title.textContent = '자막 시간창';
  const now = document.createElement('span'); now.className = 'sub-time-now';
  const x = document.createElement('button'); x.textContent = '✕'; x.title = '닫기';
  x.onclick = () => closePopup();
  head.appendChild(title); head.appendChild(now); head.appendChild(x);
  const list = document.createElement('div'); list.className = 'sub-time-list';
  panel.appendChild(head); panel.appendChild(list);
  let renderedCues = null, activeIdx = -2, manualUntil = 0;
  list.addEventListener('wheel', () => { manualUntil = Date.now() + 5000; }, { passive: true });
  list.addEventListener('touchmove', () => { manualUntil = Date.now() + 5000; }, { passive: true });
  const render = () => {
    renderedCues = state.lyrics || [];
    activeIdx = -2;
    const frag = document.createDocumentFragment();
    renderedCues.forEach((c, i) => {
      const b = document.createElement('button');
      b.className = 'sub-time-row'; b.dataset.idx = i;
      const tm = document.createElement('span'); tm.className = 'sub-time-range';
      tm.textContent = fmt(c.start) + ' ~ ' + fmt(c.end);
      const tx = document.createElement('span'); tx.className = 'sub-time-text';
      tx.textContent = String(c.text || '').replace(/<[^>]+>/g, '');
      b.appendChild(tm); b.appendChild(tx);
      b.onclick = () => { manualUntil = 0; seekTo(c.start + subSyncVal()); };
      frag.appendChild(b);
    });
    list.innerHTML = ''; list.appendChild(frag);
  };
  const sync = () => {
    if (!document.contains(panel)) { clearInterval(timer); return; }
    if (renderedCues !== (state.lyrics || [])) render();
    const cues = renderedCues || [];
    const t = (state.position || 0) - subSyncVal();
    now.textContent = fmt(state.position || 0);
    let idx = -1;
    for (let i = 0; i < cues.length; i++) { if (cues[i].start <= t) idx = i; else break; }
    if (idx === activeIdx) return;
    const prev = list.querySelector('.sub-time-row.active');
    if (prev) prev.classList.remove('active');
    activeIdx = idx;
    if (idx < 0) return;
    const row = list.children[idx];
    if (!row) return;
    row.classList.add('active');
    if (Date.now() >= manualUntil) row.scrollIntoView({ block: 'center' });
  };
  render();
  const r = anchor.getBoundingClientRect();
  showMenuAt(panel, r.left, r.top, 'up', anchor);
  sync();
  const timer = setInterval(sync, 250);
}   // v1.5.3 더보기 스크린샷도 하단 버튼과 같은 실제 캡처 경로
function toggleLock() { locked = !locked; document.body.classList.toggle('locked', locked); toast(locked ? '화면 잠금 (더보기 메뉴로 해제)' : '화면 잠금 해제'); }
function showInfo() { openInfoPanel(); }   // v1.5.3 더보기 재생 정보도 ⓘ 영상정보와 같은 패널·데이터
/* v1.5.3 HDR 톤매핑·AI 업스케일링(영상 보정 안, 별도 아코디언 없음)
   HDR: CSS contrast/saturate/brightness 톤매핑 근사(실제 화면에 적용).
   업스케일링: v1.5.2 SVG feConvolveMatrix는 프레임마다 컨볼루션을 걸어 GTX 1050에서
   버벅였다. GPU 합성으로 처리되는 CSS contrast/saturate/brightness 조합으로 교체하고
   강도 기본값을 35로 낮췄다. 진짜 AI 모델 추론은 아니며 선명도 보정이다. */
/* v1.6.0 HDR 모드·업스케일 모델이 실제로 갈리게:
   - HDR: 더보기 토글(hdrOn) + 설정 hdrMode를 함께 반영. tonemap=강한 대비/채도,
     auto=중간, passthrough=CSS 보정 없음(원본 색 그대로). 스트림 변환 필터는 메인에서.
   - 업스케일: 모델별 계수 폭 확대(natural 0.5 / sharp 1.2 / strong 2.2) +
     설정에서 모델·강도를 바꾸면 자동으로 켜져 바로 체감된다. */
function brightnessPct() { return Math.max(50, Math.min(150, Math.round(Number(state.settings.brightness ?? 100) || 100))); }
function setBrightness(v, silent) {
  state.settings.brightness = Math.max(50, Math.min(150, Math.round(Number(v) || 100)));
  const sl = $('brightness'); if (sl) sl.value = state.settings.brightness;
  const lb = $('brightnessVal'); if (lb) lb.textContent = state.settings.brightness + '%';
  saveSettings({ brightness: state.settings.brightness });
  applyVideoFilter();
  if (!silent) toast('밝기 ' + state.settings.brightness + '%');
}
function videoColorVal(key, def, min, max) { return Math.max(min, Math.min(max, Math.round(Number(state.settings[key] ?? def)))); }
function setVideoColor(key, v, silent) {
  const ranges = { contrast: [50,150], saturation: [0,200], hue: [-180,180] };
  const [mn, mx] = ranges[key]; const val = Math.max(mn, Math.min(mx, Math.round(Number(v) || 0)));
  state.settings[key] = val; saveSettings({ [key]: val });
  const sl = $(key), lb = $(key + 'Val'); if (sl) sl.value = val; if (lb) lb.textContent = val + (key === 'hue' ? '°' : '%');
  applyVideoFilter();
  if (!silent) toast({ contrast:'대비 ', saturation:'채도 ', hue:'색상 ' }[key] + val + (key === 'hue' ? '°' : '%'));
}
function applyVideoFilter() {
  const parts = [];
  /* v1.7.1 명도(밝기)·대비·채도·색상(색조) */
  const _ct = videoColorVal('contrast', 100, 50, 150), _st = videoColorVal('saturation', 100, 0, 200), _hu = videoColorVal('hue', 0, -180, 180);
  if (_ct !== 100) parts.push('contrast(' + (_ct / 100).toFixed(2) + ')');
  if (_st !== 100) parts.push('saturate(' + (_st / 100).toFixed(2) + ')');
  if (_hu !== 0) parts.push('hue-rotate(' + _hu + 'deg)');
  /* v1.6.1 밝기: HDR/업스케일 보정과 곱해져 실제로 적용, 설정·더보기 공통 */
  if (brightnessPct() !== 100) parts.push('brightness(' + (brightnessPct() / 100).toFixed(2) + ')');
  if (state.settings.hdrOn && state.settings.hdrMode !== 'off') {
    const m = state.settings.hdrMode || 'auto';
    if (m === 'tonemap') parts.push('contrast(1.38) saturate(1.55) brightness(1.08)');
    /* v1.9.6 HDR 자동 판정: HDR 소스로 보이는 파일에만 보정. SDR에 CSS 필터를 걸면
       화질이 떨어지고 GPU 필터 비용으로 재생까지 느려진다는 피드백 반영. */
    else if (m === 'auto' && /(hdr10|hdr|dolby[ ._-]?vision)/i.test(String(state.current || ''))) parts.push('contrast(1.20) saturate(1.30) brightness(1.04)');
    // passthrough: 보정 없음
  }
  if (state.settings.upscaleOn && state.settings.upscaleModel !== 'off') {
    const strength = Math.max(0, Math.min(100, Number(state.settings.upscaleStrength ?? 35))) / 100;
    const factor = { natural: 0.7, sharp: 1.7, strong: 3.2 }[state.settings.upscaleModel || 'sharp'] || 1.7;
    const k = strength * factor;
    parts.push(`contrast(${(1 + 0.24 * k).toFixed(3)}) saturate(${(1 + 0.18 * k).toFixed(3)}) brightness(${(1 + 0.045 * k).toFixed(3)})`);
  }
  fallback.style.filter = parts.join(' ');
  const _fz = $('freezeFrame'); if (_fz && !_fz.hidden) _fz.style.filter = fallback.style.filter;
}
/* v1.6.4 HDR·업스케일 끄기(기본) + 설정/더보기 양방향 연동.
   한쪽에서 바꾸면 다른 쪽 표시(select·체크)도 같은 setter로 동기화된다. */
const HDR_LABELS = { off: 'HDR 끄기 (기본)', auto: 'HDR 자동 판정', passthrough: 'HDR 패스스루', tonemap: 'HDR SDR 톤매핑' };
const UPSCALE_LABELS = { off: '업스케일링 끄기 (기본)', natural: '업스케일링 자연스럽게', sharp: '업스케일링 선명하게', strong: '업스케일링 강하게' };
function hdrModeNow() { return state.settings.hdrOn ? (state.settings.hdrMode && state.settings.hdrMode !== 'off' ? state.settings.hdrMode : 'auto') : 'off'; }
function upscaleModelNow() { return state.settings.upscaleOn ? (state.settings.upscaleModel && state.settings.upscaleModel !== 'off' ? state.settings.upscaleModel : 'sharp') : 'off'; }
function syncHdrUpscaleControls() {
  const h = $('hdrMode'); if (h) h.value = hdrModeNow();
  const u = $('upscaleModel'); if (u) u.value = upscaleModelNow();
  const st = $('upscaleStrength'); if (st) st.value = state.settings.upscaleStrength ?? 35;
  const sv = $('upscaleStrengthVal'); if (sv) sv.textContent = Math.round(Number(state.settings.upscaleStrength ?? 35)) + '%';
}
function setHdrMode(mode, restart) {
  if (mode === 'off') saveSettings({ hdrOn: false, hdrMode: 'off', hdrLastMode: state.settings.hdrMode && state.settings.hdrMode !== 'off' ? state.settings.hdrMode : (state.settings.hdrLastMode || 'auto') });
  else saveSettings({ hdrOn: true, hdrMode: mode, hdrLastMode: mode });
  syncHdrUpscaleControls();
  if (restart) restartStreamForSettings(HDR_LABELS[mode] || 'HDR');
  else { applyVideoFilter(); toast(HDR_LABELS[mode] || 'HDR'); }
}
function setUpscaleModel(model, restart) {
  if (model === 'off') saveSettings({ upscaleOn: false, upscaleLastModel: state.settings.upscaleModel && state.settings.upscaleModel !== 'off' ? state.settings.upscaleModel : (state.settings.upscaleLastModel || 'sharp') });
  else saveSettings({ upscaleOn: true, upscaleModel: model, upscaleLastModel: model });
  syncHdrUpscaleControls();
  if (restart) restartStreamForSettings(UPSCALE_LABELS[model] || '업스케일링');
  else { applyVideoFilter(); toast(UPSCALE_LABELS[model] || '업스케일링'); }
}
function toggleHdr() { setHdrMode(hdrModeNow() === 'off' ? (state.settings.hdrLastMode || 'auto') : 'off', true); }
function toggleUpscale() { setUpscaleModel(upscaleModelNow() === 'off' ? (state.settings.upscaleLastModel || 'sharp') : 'off', true); }
function nextChapterReal() {
  const chs = state.chapters || [];
  if (!chs.length) { toast('이 파일에는 챕터가 없어요.'); return; }
  const next = chs.find((c) => c.start > (state.position || 0) + 1);
  if (!next) { toast('마지막 챕터예요.'); return; }
  seekTo(next.start); toast(next.title);
}
function openMoreMenu(anchor) {
  const cur = state.settings.aspect || 'original';
  const items = [
    { label: '파일 열기…', action: () => $('openFiles').click() },
    { label: '영상 폴더 열기…', action: () => openFolderDialog() },
    { label: '왼쪽 메뉴 숨기기', checked: Boolean(state.settings.sidebarHidden), toggle: true, keepOpen: true, action: () => setSidebarHidden(!state.settings.sidebarHidden) },
    { sep: true },
    { label: 'EQ', children: eqPresets.map((p, i) => ({ label: p[0], checked: eqI === i, radio: true, keepOpen: true, action: () => setEq(i) })) },
    { label: '자막 세부 설정', children: [
      { label: '자막 파일 열기…', action: () => openSubtitleFile() },
      { label: '글자 크게', keepOpen: true, action: () => setSubSize(subSizePx() + 2) },
      { label: '글자 작게', keepOpen: true, action: () => setSubSize(subSizePx() - 2) },
      { label: '싱크 +0.1s (늦게)', keepOpen: true, action: () => setSubSync(subSyncVal() + 0.1) },
      { label: '싱크 −0.1s (빠르게)', keepOpen: true, action: () => setSubSync(subSyncVal() - 0.1) },
      { label: '싱크 초기화', keepOpen: true, action: () => setSubSync(0) },
      { label: '자막 싱크 자동수정', action: () => runSubtitleSyncFix() },
      { label: '자막 트랙 전환', keepOpen: true, action: () => cycleSubtitleTrack() },
      { label: '자막 위로', keepOpen: true, action: () => setSubPos(subPosPct() - 2) },
      { label: '자막 아래로', keepOpen: true, action: () => setSubPos(subPosPct() + 2) },
      { label: '자막 왼쪽으로', keepOpen: true, action: () => setSubPosX((Number(state.settings.subtitlePosX ?? 50)) - 5) },
      { label: '자막 오른쪽으로', keepOpen: true, action: () => setSubPosX((Number(state.settings.subtitlePosX ?? 50)) + 5) },
      { label: 'ASS 효과 없애기', checked: assStripOn(), toggle: true, keepOpen: true, action: () => setAssStrip(!assStripOn()) },
      { label: '색상·배경 설정…', action: () => { const r = anchor.getBoundingClientRect(); openSubSettings(r.left, r.top); } }
    ] },
    { label: '영상 보정', children: [
      ...ASPECTS.map((x) => ({ label: '화면비율 · ' + x.label, checked: cur === x.id, radio: true, keepOpen: true, action: () => chooseAspect(x.id) })),
      { label: '화면 회전', keepOpen: true, action: rotateVideo },
      { label: '줌 단계' + (zoom ? ' ' + Math.round(zoom/0.25) + '단계' : ' 원래대로'), keepOpen: true, action: cycleZoom },
      { label: '밝기 +10% · 현재 ' + brightnessPct() + '%', keepOpen: true, action: () => setBrightness(brightnessPct() + 10) },
      { label: '밝기 −10%', keepOpen: true, action: () => setBrightness(brightnessPct() - 10) },
      { label: '밝기 초기화 (100%)', keepOpen: true, action: () => setBrightness(100) },
      { label: '대비 +10% · 현재 ' + videoColorVal('contrast',100,50,150) + '%', keepOpen: true, action: () => setVideoColor('contrast', videoColorVal('contrast',100,50,150) + 10) },
      { label: '대비 −10%', keepOpen: true, action: () => setVideoColor('contrast', videoColorVal('contrast',100,50,150) - 10) },
      { label: '채도 +10% · 현재 ' + videoColorVal('saturation',100,0,200) + '%', keepOpen: true, action: () => setVideoColor('saturation', videoColorVal('saturation',100,0,200) + 10) },
      { label: '채도 −10%', keepOpen: true, action: () => setVideoColor('saturation', videoColorVal('saturation',100,0,200) - 10) },
      { label: '색상 +10° · 현재 ' + videoColorVal('hue',0,-180,180) + '°', keepOpen: true, action: () => setVideoColor('hue', videoColorVal('hue',0,-180,180) + 10) },
      { label: '색상 −10°', keepOpen: true, action: () => setVideoColor('hue', videoColorVal('hue',0,-180,180) - 10) },
      { label: '영상 색상 초기화', keepOpen: true, action: () => { setBrightness(100,true); setVideoColor('contrast',100,true); setVideoColor('saturation',100,true); setVideoColor('hue',0,true); toast('영상 색상 초기화'); } },
      { label: '가로 미세 +2% · 현재 ' + aspectScale('x') + '%', keepOpen: true, action: () => setAspectScale('x', aspectScale('x') + 2) },
      { label: '가로 미세 −2%', keepOpen: true, action: () => setAspectScale('x', aspectScale('x') - 2) },
      { label: '세로 미세 +2% · 현재 ' + aspectScale('y') + '%', keepOpen: true, action: () => setAspectScale('y', aspectScale('y') + 2) },
      { label: '세로 미세 −2%', keepOpen: true, action: () => setAspectScale('y', aspectScale('y') - 2) },
      { label: 'HDR · ' + HDR_LABELS[hdrModeNow()].replace('HDR ', ''), children: Object.keys(HDR_LABELS).map((m) => ({ label: HDR_LABELS[m].replace('HDR ', ''), checked: hdrModeNow() === m, radio: true, keepOpen: true, action: () => setHdrMode(m, true) })) },
      { label: 'AI 업스케일링 · ' + UPSCALE_LABELS[upscaleModelNow()].replace('업스케일링 ', ''), children: Object.keys(UPSCALE_LABELS).map((m) => ({ label: UPSCALE_LABELS[m].replace('업스케일링 ', ''), checked: upscaleModelNow() === m, radio: true, keepOpen: true, action: () => setUpscaleModel(m, true) })) }
    ] },
    { label: '오디오', children: [
      { label: '야간 모드', checked: night, toggle: true, keepOpen: true, action: toggleNight },
      { label: '음량 정규화', checked: normalizeOn, toggle: true, keepOpen: true, action: toggleNormalize },
      { label: '오디오 싱크 +0.1s (늦게) · 현재 ' + (state.audioSync > 0 ? '+' : '') + (state.audioSync || 0).toFixed(1) + 's', keepOpen: true, action: () => setAudioSync((state.audioSync || 0) + 0.1) },
      { label: '오디오 싱크 −0.1s (빠르게)', keepOpen: true, action: () => setAudioSync((state.audioSync || 0) - 0.1) },
      { label: '오디오 싱크 초기화', keepOpen: true, action: () => setAudioSync(0) },
      { label: '오디오 트랙 전환', keepOpen: true, action: () => cycleAudioTrack() },
      { label: '증폭 +25% · 현재 ' + audioAmpPct() + '%', keepOpen: true, action: () => setAudioAmp(audioAmpPct() + 25) },
      { label: '증폭 −25%', keepOpen: true, action: () => setAudioAmp(audioAmpPct() - 25) },
      { label: '채널 · 스테레오', checked: (state.settings.audioChannel || 'stereo') === 'stereo', radio: true, keepOpen: true, action: () => setAudioChannel('stereo') },
      { label: '채널 · 모노', checked: state.settings.audioChannel === 'mono', radio: true, keepOpen: true, action: () => setAudioChannel('mono') },
      { label: '채널 · 왼쪽만', checked: state.settings.audioChannel === 'left', radio: true, keepOpen: true, action: () => setAudioChannel('left') },
      { label: '채널 · 오른쪽만', checked: state.settings.audioChannel === 'right', radio: true, keepOpen: true, action: () => setAudioChannel('right') },
      { label: '채널 · 좌우 바꾸기', checked: state.settings.audioChannel === 'swap', radio: true, keepOpen: true, action: () => setAudioChannel('swap') },
      { label: '밸런스 왼쪽', keepOpen: true, action: () => setAudioBalance((Number(state.settings.audioBalance ?? 0)) - 10) },
      { label: '밸런스 오른쪽', keepOpen: true, action: () => setAudioBalance((Number(state.settings.audioBalance ?? 0)) + 10) },
      { label: '밸런스 중앙', keepOpen: true, action: () => setAudioBalance(0) }
    ] },
    { sep: true },
    { label: '재생', children: [
      ...((state.chapters && state.chapters.length) ? [
        { label: '챕터 목록', children: state.chapters.map((c) => ({ label: fmt(c.start) + ' · ' + c.title, keepOpen: true, action: () => { seekTo(c.start); toast(c.title); } })) },
        { label: '챕터 다음', keepOpen: true, action: nextChapterReal }
      ] : []),
      { label: '북마크 저장', keepOpen: true, action: saveBookmark },
      /* v1.5.3 북마크 목록을 재생 아코디언 안에 한 단계로 바로 펼친다.
         (기존 두 단계 중첩은 목록이 안 펼쳐져 저장해도 안 보였다) */
      { label: '북마크 목록', labelOnly: true },
      ...(() => {
        const bms = store.get('bookmarks', []).slice().reverse();
        if (!bms.length) return [{ label: '저장된 북마크가 없어요', keepOpen: true, action: () => toast('저장된 북마크가 없어요.') }];
        return bms.slice(0, 30).map((b) => ({
          label: '🔖 ' + fmt(b.time || 0) + ' · ' + baseName(b.file || ''),
          keepOpen: true,
          action: () => {
            if (!b.file) { toast('북마크 파일 정보가 없어요.'); return; }
            if (b.file === state.current) seekTo(b.time || 0);
            else { play(b.file); setTimeout(() => { if (state.current === b.file) seekTo(b.time || 0); }, 900); }
          }
        }));
      })()
    ] },
    { label: '즐겨찾기 추가/해제', keepOpen: true, action: toggleFavorite },
    { label: '항상 위 (PiP)', checked: ontop, toggle: true, keepOpen: true, action: toggleOntop },
    { label: '스크린샷', keepOpen: true, action: takeShot },
    { label: '캡처 GIF (현재 위치부터 3초)', keepOpen: true, action: captureGif },
    { label: '구간반복', children: [
      { label: 'A 지점 설정 (현재 위치)', keepOpen: true, action: setAbA },
      { label: 'B 지점 설정 · A-B 반복 시작', keepOpen: true, action: setAbB },
      { label: 'A-B 반복 해제', keepOpen: true, action: clearAb }
    ] },
    { label: '자막 시간창', keepOpen: true, action: () => openSubtitleTimeWindow(anchor) },
    { label: '재생 정보', action: showInfo },
    { sep: true },
    { label: '영상 종료', action: stopAll },
    { label: '앱 종료', danger: true, action: quitApp }
  ];
  openMenu(anchor, items, '더보기');
}
function openStageContextMenu(x, y) {
  const cur = state.settings.aspect || 'original';
  const items = [
    { label: '파일 열기…', action: () => $('openFiles').click() },
    { label: '영상 폴더 열기…', action: () => openFolderDialog() },
    { label: '자막 파일 열기…', action: () => openSubtitleFile() },
    { label: '자막 설정…', action: () => openSubSettings(x, y) },
    { sep: true },
    { label: '화면비율 · 원본', checked: cur === 'original' || cur === 'fit', action: () => chooseAspect('original') },
    { label: '화면비율 · 16:9', checked: cur === '16:9', action: () => chooseAspect('16:9') },
    { label: '화면비율 · 4:3', checked: cur === '4:3', action: () => chooseAspect('4:3') },
    { label: '화면비율 · 21:9', checked: cur === '21:9', action: () => chooseAspect('21:9') },
    { label: '화면비율 · 채움', checked: cur === 'fill', action: () => chooseAspect('fill') },
    { sep: true },
    { label: '음소거', checked: state.muted, action: () => setMuted(!state.muted) },
    { label: '전체화면', checked: state.fs, action: () => setFullscreen(!state.fs) },
    { label: '설정', action: () => { $('drawer').hidden = false; } },
    { label: '영상 종료', action: stopAll },
    { sep: true },
    { label: '앱 종료', danger: true, action: quitApp }
  ];
  openMenuAt(x, y, items);
}

/* ============ 재생목록 / 이어보기 / 북마크 (로컬 저장) ============ */
const store = { get(k, d) { try { return JSON.parse(localStorage.getItem('toda-' + k)) ?? d; } catch { return d; } }, set(k, v) { localStorage.setItem('toda-' + k, JSON.stringify(v)); } };
/* v1.8.3 NAS 비밀번호 안전 저장: localStorage에는 safeStorage 암호문(passEnc)만 남긴다.
   읽을 때 평문 pass를 발견하면 암호화→왕복 검증 후에만 평문을 지운다(마이그레이션).
   복호화 실패는 빈 비밀번호로 넘기지 않고 passDecryptFailed로 표시해 재입력을 안내한다. */
function stripUrlUserinfo(u) { return String(u || '').replace(/^([a-z][a-z0-9+.-]*:\/\/)[^/@\s]+@/i, '$1'); }
function nasServersGet() {
  const list = store.get('nasServers', []);
  if (!Array.isArray(list)) return [];
  let migrated = false;
  const out = list.map((sv) => {
    const o = { ...sv };
    if (o.pass) {
      const enc = window.toda && window.toda.vaultEncrypt ? window.toda.vaultEncrypt(o.pass) : null;
      const back = enc && window.toda.vaultDecrypt ? window.toda.vaultDecrypt(enc) : null;
      if (enc && back === o.pass) { o.passEnc = enc; delete o.pass; migrated = true; }
      // 암호화 불가 시 평문을 지우지 않는다(잃어버리면 안 됨) — 저장 시점에 경고한다
    }
    if (o.passEnc && o.pass == null) {
      const dec = window.toda && window.toda.vaultDecrypt ? window.toda.vaultDecrypt(o.passEnc) : null;
      if (dec == null) { o.pass = ''; o.passDecryptFailed = true; }
      else o.pass = dec;
    }
    return o;
  });
  if (migrated) store.set('nasServers', out.map(({ pass, passDecryptFailed, ...rest }) => rest));
  return out;
}
function nasServersSet(list) {
  let plainKept = false;
  const stored = (list || []).map((sv) => {
    const o = { ...sv }; delete o.passDecryptFailed;
    if (o.pass) {
      const enc = window.toda && window.toda.vaultEncrypt ? window.toda.vaultEncrypt(o.pass) : null;
      const back = enc && window.toda.vaultDecrypt ? window.toda.vaultDecrypt(enc) : null;
      if (enc && back === o.pass) { o.passEnc = enc; delete o.pass; }
      else plainKept = true;
    } else if (!o.passEnc) delete o.pass;
    else delete o.pass;
    return o;
  });
  store.set('nasServers', stored);
  if (plainKept) toast('이 PC에서는 안전 저장(safeStorage)을 쓸 수 없어 NAS 비밀번호가 암호화되지 않았어요. 공용 PC라면 저장하지 마세요.');
  return stored;
}
function nasPassGuide(sv) {
  return sv && sv.passDecryptFailed ? '저장된 비밀번호를 복호화하지 못했어요. 서버를 삭제하고 비밀번호를 다시 입력해 주세요.' : '';
}
let playlist = store.get('playlist', []); let playIndex = -1; let shuffle = store.get('shuffle', false) === true, repeatMode = 0;
let shuffleBag = [], playHistory = [], shuffleRoundDone = false;   // v1.6.4 셔플 중복 방지 가방 + 이전 곡 히스토리
setInterval(() => { if (state.current && state.position > 5) { const r = store.get('resume', {}); r[state.current] = Math.floor(state.position); store.set('resume', r); } }, 5000);

/* ============ 초기화 ============ */
function onPlayerEvent(e) {
  if (e.type === 'youtube') {
      const st = $('ytStatus');
      if (st) { st.hidden = false; st.textContent = e.message; clearTimeout(state.ytStatusTimer); if (/완료|실패/.test(e.message)) state.ytStatusTimer = setTimeout(() => { st.hidden = true; }, 4000); }
      if (/완료|실패|시작/.test(e.message)) toast(e.message);
    }
  if (e.type === 'lyrics') state.lyrics = e.cues || [];
  if (e.type === 'engine-ready') sendBounds();
  if (e.type === 'engine-missing') toast('mpv 엔진이 없어 HTML5 폴백으로 재생해요.');
  if (e.type === 'fallback-play') { if (state.current === e.file) ffmpegFallbackPlay(e.file, (mpvPending && mpvPending.resumePos) || 0, 'mpv 엔진 없음'); else playFallback(e.file); }
  if (e.type === 'fullscreen') onFsChange(Boolean(e.value));
  if (e.type === 'subtitle-missing') {
    $('drawer').hidden = false;
    $('aiStatus').textContent = e.mode === 'whisper' ? '같은 이름 자막이 없어요. Whisper 생성을 선택했어요.' : e.mode === 'ai' ? '같은 이름 자막이 없어요. AI 번역을 선택했어요.' : '같은 이름 자막이 없어요. Whisper와 AI 번역 중 선택하세요.';
  }
  if (e.type === 'property') {
    state.info[e.name] = e.value; updateInfo();
    if (e.name === 'time-pos') { state.position = e.value || 0; if (mpvMode()) mpvMarkStarted(); if (state.lyrics && state.lyrics.length) refreshCue(); }
    if (e.name === 'duration') { state.duration = e.value || 0; if (e.value > 0 && mpvMode()) mpvMarkStarted(); }
    if (e.name === 'pause') { state.paused = Boolean(e.value); setPlayIcon(state.paused); }
    if (e.name === 'media-title' && e.value) {
      const v = String(e.value);
      const bad = /index\.m3u8|\.m3u8($|\?)/i.test(v) || v.includes('\ufffd');
      const yt = String(state.current || '').startsWith('youtube:') || (state.ytCurrent && state.ytCurrent.title);
      if (!bad && !yt) setMarqueeText($('nowTitle'), v);
      else if (state.ytCurrent && state.ytCurrent.title) setMarqueeText($('nowTitle'), state.ytCurrent.title);
    }
    if (e.name === 'sub-text') state.cue.text = e.value || '';
    if (e.name === 'sub-start') state.cue.start = e.value || state.position;
    if (e.name === 'sub-end') state.cue.end = e.value || state.position + 2;
    updateKaraoke();
    updateTime();
  }
  /* v1.4.7 [패치 4-4] mpv 엔진도 자연 종료(reason=eof) 시 로컬과 동일하게
     한 곡 반복/재생목록 진행을 적용한다(엔진별 경로 불일치 해소). */
  if (e.type === 'mpv-event' && e.event === 'file-loaded' && mpvMode()) mpvMarkStarted();
  if (e.type === 'mpv-event' && e.event === 'end-file' && e.reason === 'error' && mpvPending && !mpvPending.started && state.current === mpvPending.file) {
    ffmpegFallbackPlay(mpvPending.file, mpvPending.resumePos, 'mpv 오류');
  }
  if (e.type === 'engine-exit' && mpvPending && !mpvPending.started && state.current === mpvPending.file) {
    ffmpegFallbackPlay(mpvPending.file, mpvPending.resumePos, 'mpv 종료');
  }
  if (e.type === 'mpv-event' && e.event === 'end-file' && e.reason === 'eof') {
    if (repeatMode === 2) restartCurrent();
    else if (repeatMode === 1 || isAudioCurrent()) playNext(true);
  }
}
async function init() {
  if (window.toda) {
    const s = await window.toda.getState();
    state.settings = s.settings || {}; state.recent = s.recent || []; state.appVersion = s.version || '';
    window.toda.onPlayerEvent(onPlayerEvent);
    window.toda.onOpenFile((file) => { state._openedViaFile = true; play(file); });
  }
  loadSubPrefs(); applySubtitleVars(); saveSubPrefs();
  // v1.3.3 [패치4] 저장된 반복 모드 복원 — 앱 재시작 후에도 버튼 표시와 실제 동작이 일치
  const savedRepeat = Number(store.get('repeatMode', 0));
  repeatMode = [0, 1, 2].includes(savedRepeat) ? savedRepeat : 0;
  // v1.4.4 [패치4] native loop 제거 — ended 핸들러 단일 경로
  updateRepeatBtn();
  $('shuffleBtn').classList.toggle('active', shuffle); $('shuffleBtn').title = shuffle ? '셔플 켜짐' : '셔플';
  syncAspectOptions();
  ['theme', 'aspect', 'audioMode', 'hdrMode', 'hwdec', 'subtitleEffect', 'subtitleMode', 'aiModel', 'upscaleModel'].forEach((id) => { if (state.settings[id]) $(id).value = state.settings[id]; });
  if (state.settings.upscaleStrength != null) $('upscaleStrength').value = state.settings.upscaleStrength;
  syncHdrUpscaleControls(); buildPalettes();
  $('brightness').value = brightnessPct(); $('brightnessVal').textContent = brightnessPct() + '%';
  applyVideoFilter();
  if (state.settings.subtitleColor) $('subtitleColor').value = state.settings.subtitleColor;
  if (state.settings.subtitleTextColor) $('subtitleTextColor').value = state.settings.subtitleTextColor;
  $('subtitlePos').value = subPosPct(); applySubtitleVars();
  if (state.settings.subtitleBgOpacity != null) $('subtitleBgOpacity').value = state.settings.subtitleBgOpacity;
  if (state.settings.nasUrl) $('nasUrl').value = state.settings.nasUrl;
  state.settings.aiModel = normalizeAiModel(state.settings.aiModel);
  syncAiControls(); refreshWhisperStatus();
  if (state.settings.opensubKey) $('opensubKey').value = state.settings.opensubKey;
  for (const k of ['jackettUrl', 'jackettKey', 'qbitUrl', 'qbitUser', 'qbitPass']) delete state.settings[k];
  $('volume').value = state.settings.volume ?? 80; fallback.volume = Math.min(1,(state.settings.volume ?? 80)/100);
  updateSubSyncLabel();
  $('subSize').value = subSizePx();
  document.body.dataset.theme = state.settings.theme || 'system';
  document.body.dataset.playback = state.settings.theme || 'black';
  setSpeed(state.settings.speed ?? 1, true);
  applyAspect();
  renderList(state.recent, '최근 재생');
  /* v1.7.1 새 설정 컨트롤 동기화 */
  applySidebarHidden(); syncSortButtons(); syncTrackLangLabel();
  setTimeout(() => checkForUpdate(false), 600 ); /* v1.9.2 실행 즉시 백그라운드 확인 (실패해도 조용히) */
  const _rl = $('resumeLastChk'); if (_rl) _rl.checked = state.settings.resumeLastOnStart === true;
  const _tm = $('trackLangMemoryChk'); if (_tm) _tm.checked = trackLangMemoryOn();
  const _as = $('subtitleAssStripChk'); if (_as) _as.checked = assStripOn();
  ['contrast','saturation','hue'].forEach((k) => { const sl = $(k), lb = $(k + 'Val'); const v = videoColorVal(k, k === 'hue' ? 0 : 100, k === 'hue' ? -180 : (k === 'saturation' ? 0 : 50), k === 'hue' ? 180 : (k === 'saturation' ? 200 : 150)); if (sl) sl.value = v; if (lb) lb.textContent = v + (k === 'hue' ? '°' : '%'); });
  ['aspectScaleX','aspectScaleY'].forEach((k) => { const sl = $(k), lb = $(k + 'Val'); const v = aspectScale(k === 'aspectScaleX' ? 'x' : 'y'); if (sl) sl.value = v; if (lb) lb.textContent = v + '%'; });
  applyTransform(); applyAudioAmpChannel();
  syncControlsH(); sendBounds();
  /* v1.7.1 시작하면 전에 재생한 동영상 바로 재생 (파일로 연 경우·음원은 제외, 이어보기 위치 복원) */
  /* v1.9.6 피드백: 재실행 시 자동 재생으로 깜짝 놀란다는 의견 반영.
     기본은 자동 복원 끔. 켠 경우에도 일시정지 상태로만 복원하고 재생은 직접 누른다. */
  if (state.settings.resumeLastOnStart === true && state.recent && state.recent.length) {
    const last = state.recent.find((f) => /\.(mkv|mp4|avi|mov|wmv|ts|m2ts|webm|mpg|mpeg|flv|rmvb|vob|ogv|3gp|mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(f) && !/^https?:\/\//.test(f) && !isNasFile(f));
    if (last) setTimeout(async () => { if (!state.current && !state._openedViaFile) { await play(last); state.paused = true; setPlayIcon(true);
      const _pauseRestore = () => { if (state.current === last && state.paused) { if (mpvMode() && window.toda) window.toda.command('pause'); else try { fallback.pause(); } catch {} } };
      _pauseRestore(); setTimeout(_pauseRestore, 800); toast('전에 재생하던 것을 일시정지 상태로 복원했어요. 재생 버튼을 눌러 주세요.'); } }, 700);
  }
  if (window.toda) saveSettings({ subSize: subSizePx(), subtitleColor: state.settings.subtitleColor || '#159B06', subtitleTextColor: state.settings.subtitleTextColor || '#ffffff', subtitleBgOpacity: state.settings.subtitleBgOpacity || 0 });
}

/* ============ 사이드바 ============ */
/* v1.7.1 왼쪽 메뉴 보이기/숨기기 — 헤더 버튼·설정 체크박스 공통, 상태 저장
   v1.8.6: 숨기면 칩·유튜브 열기 포함 왼쪽 메뉴 전체가 사라진다 (styles.css side-collapsed 규칙) */
function applySidebarHidden() {
  const hidden = Boolean(state.settings.sidebarHidden);
  document.body.classList.toggle('side-collapsed', hidden);
  const b = $('sideToggleBtn'); if (b) { b.textContent = hidden ? '☰ 왼쪽 메뉴 보이기' : '☰ 왼쪽 메뉴 숨기기'; b.title = '왼쪽 메뉴 전체 ' + (hidden ? '보이기' : '숨기기'); }
  const chk = $('sidebarHiddenChk'); if (chk) chk.checked = hidden;
  scheduleBounds();
}
/* ============ v1.8.6 GitHub 업데이트 확인 ============
   ldw0403-netizen/ToDa-Player 최신 릴리스를 조회해 새 버전이면 배너+다운로드 버튼을 보여준다.
   서명 문제로 자동 설치는 하지 않고, 사용자가 눌러 플랫폼에 맞는 자산을 받는다.
   확인 실패(네트워크·API 제한 등)는 앱 사용을 막지 않는다: 자동 확인은 조용히 넘어간다. */
const UPDATE_REPO = 'ldw0403-netizen/ToDa-Player';
let ghUpdateInfo = null;
function versionParts(v) { return String(v || '').replace(/^v/i, '').split(/[^0-9]+/).filter(Boolean).map(Number); }
function isNewerVersion(latest, current) {
  const a = versionParts(latest), b = versionParts(current);
  for (let i = 0; i < Math.max(a.length, b.length); i++) { if ((a[i] || 0) !== (b[i] || 0)) return (a[i] || 0) > (b[i] || 0); }
  return false;
}
function pickUpdateAsset(assets) {
  const list = Array.isArray(assets) ? assets : [];
  const isMac = /Mac/i.test(navigator.platform || navigator.userAgent || '');
  const patterns = isMac ? [/universal.*\.dmg$/i, /\.dmg$/i] : [/Setup.*\.exe$/i, /FullCodec.*\.exe$/i, /\.exe$/i];
  for (const re of patterns) { const hit = list.find((a) => re.test(a.name || '')); if (hit) return hit; }
  return null;
}
function openUpdateUrl(url) { if (!url) return; if (window.toda && window.toda.openExternal) window.toda.openExternal(url); else window.open(url, '_blank'); }
async function checkForUpdate(manual) {
  const status = $('updateStatus');
  const current = state.appVersion || (document.title.match(/[0-9]+\.[0-9]+\.[0-9]+/) || [''])[0];
  if (manual && status) status.textContent = '업데이트 확인 중…';
  try {
    const r = await fetch('https://api.github.com/repos/' + UPDATE_REPO + '/releases/latest', { headers: { Accept: 'application/vnd.github+json' } });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    const rel = await r.json();
    const latest = String(rel.tag_name || '').replace(/^v/i, '');
    if (!latest) throw new Error('릴리스 정보 없음');
    if (isNewerVersion(latest, current)) {
      const asset = pickUpdateAsset(rel.assets);
      ghUpdateInfo = { latest, url: (asset && asset.browser_download_url) || rel.html_url, page: rel.html_url, assetName: asset ? asset.name : '' };
      const banner = $('updateBanner');
      if (banner) { $('updateBannerText').textContent = '새 버전 v' + latest + '이 나왔어요 (현재 v' + current + ')' + (ghUpdateInfo.assetName ? ' · ' + ghUpdateInfo.assetName : ''); banner.hidden = false; }
      if (status) status.textContent = '새 버전 v' + latest + '이 있어요. 배너의 다운로드 버튼으로 받아주세요.';
      toast('새 버전 v' + latest + '이 나왔어요.');
    } else {
      ghUpdateInfo = null;
      if (manual && status) status.textContent = '최신 버전이에요 (현재 v' + current + ' · 최신 릴리스 v' + latest + ').';
      if (manual) toast('최신 버전이에요.');
    }
  } catch (e) {
    if (manual && status) status.textContent = '업데이트를 확인하지 못했어요. 네트워크를 확인하고 다시 눌러주세요.';
    if (manual) toast('업데이트 확인 실패 — 네트워크를 확인해주세요.');
  }
}
if ($('updateCheckBtn')) $('updateCheckBtn').onclick = () => checkForUpdate(true);
if ($('githubBtn')) $('githubBtn').onclick = () => openUpdateUrl('https://github.com/' + UPDATE_REPO);
/* v1.8.9 엔진 일괄 업데이트: 버튼 하나로 yt-dlp·FFmpeg·Whisper 확인·다운로드·설치, 진행 표시 */
let engineUpdatingUi = false;
if (window.toda && window.toda.onEngineUpdateProgress) window.toda.onEngineUpdateProgress((d) => {
  const st = $('engineUpdateStatus'); if (st && d && d.message) st.textContent = d.message;
});
if ($('engineUpdateBtn')) $('engineUpdateBtn').onclick = async () => {
  if (engineUpdatingUi) return;
  const btn = $('engineUpdateBtn'), st = $('engineUpdateStatus');
  if (!window.toda || !window.toda.engineUpdateAll) { toast('엔진 업데이트를 쓸 수 없어요.'); return; }
  engineUpdatingUi = true; btn.disabled = true; btn.textContent = '엔진 업데이트 중…';
  if (st) st.textContent = '엔진 확인 중…';
  try {
    const r = await window.toda.engineUpdateAll();
    if (r && r.ok && Array.isArray(r.results)) {
      if (st) st.textContent = r.results.map((x) => x.name + ': ' + x.status).join(' · ');
      toast('엔진 일괄 업데이트 끝났어요.');
    } else { if (st) st.textContent = '엔진 업데이트 실패: ' + ((r && r.error) || '알 수 없음'); toast('엔진 업데이트 실패'); }
  } catch (err) { if (st) st.textContent = '엔진 업데이트 실패: ' + String(err && err.message || err); }
  engineUpdatingUi = false; btn.disabled = false; btn.textContent = '엔진 일괄 업데이트';
};
let ghUpdateDownloading = false;
if (window.toda && window.toda.onUpdateDownloadProgress) window.toda.onUpdateDownloadProgress((d) => {
  const btn = $('updateDownloadBtn'), txt = $('updateBannerText');
  if (!d.done) {
    if (btn) { btn.disabled = true; btn.textContent = '받는 중 ' + (d.percent != null ? d.percent + '%' : Math.round((d.received || 0) / 1048576) + 'MB'); }
    if (txt && ghUpdateInfo) txt.textContent = '새 버전 v' + ghUpdateInfo.latest + ' 다운로드 중… ' + (d.percent != null ? d.percent + '%' : '');
    return;
  }
  ghUpdateDownloading = false;
  if (btn) { btn.disabled = false; btn.textContent = '다운로드'; }
  if (d.error) { if (txt) txt.textContent = '업데이트 다운로드 실패: ' + d.error; toast('업데이트 다운로드 실패'); }
  else if (txt) txt.textContent = '다운로드 완료 — 설치 파일을 열었어요. 서명이 없어 Windows에서 알 수 없는 게시자 경고가 뜰 수 있어요 (추가 정보 → 실행).';
});
if ($('updateDownloadBtn')) $('updateDownloadBtn').onclick = async () => {
  if (!ghUpdateInfo || ghUpdateDownloading) return;
  if (!window.toda || !window.toda.downloadUpdate) return openUpdateUrl(ghUpdateInfo.url);
  ghUpdateDownloading = true;
  const btn = $('updateDownloadBtn'); if (btn) { btn.disabled = true; btn.textContent = '받는 중 0%'; }
  const r = await window.toda.downloadUpdate({ url: ghUpdateInfo.url, name: ghUpdateInfo.assetName });
  if (r && !r.ok && !ghUpdateDownloading) { /* 진행 이벤트가 이미 안내 */ }
  else if (r && !r.ok) { ghUpdateDownloading = false; if (btn) { btn.disabled = false; btn.textContent = '다운로드'; } toast('업데이트 다운로드 실패: ' + (r.error || '')); }
  else if (r && r.openError) toast('다운로드는 됐지만 파일을 열지 못했어요: ' + r.file);
};
if ($('updatePageBtn')) $('updatePageBtn').onclick = () => { if (ghUpdateInfo) openUpdateUrl(ghUpdateInfo.page); };
if ($('updateBannerClose')) $('updateBannerClose').onclick = () => { $('updateBanner').hidden = true; };
function setSidebarHidden(hidden, silent) { state.settings.sidebarHidden = Boolean(hidden); saveSettings({ sidebarHidden: Boolean(hidden) }); applySidebarHidden(); if (!silent) toast(hidden ? '왼쪽 메뉴를 숨겼어요. 헤더 버튼으로 다시 보여요.' : '왼쪽 메뉴를 보여요.'); }
if ($('sideToggleBtn')) $('sideToggleBtn').onclick = () => setSidebarHidden(!state.settings.sidebarHidden);
/* v1.5.7 목록(Mornye 등)이 이미 있으면 파일선택창을 띄우지 않고 첫 항목을 재생한다 */
$('emptyState').onclick = () => { if (playlist && playlist.length) play(playlist[0]); else $('openFiles').click(); };
$('openSubtitleSide').onclick = () => { closeSidePanels('none'); openSubtitleFile(); };
$('openFiles').onclick = async () => { closeSidePanels('none'); const files = window.toda ? await window.toda.openFiles() : []; if (files.length) { renderList(files, '열어둔 파일'); play(playlist[0]); } };
async function openFolderDialog() { closeSidePanels('none'); const files = window.toda ? await window.toda.openFolder() : []; if (files.length) { renderList(files, '재생 리스트'); } else toast('폴더에서 동영상을 찾지 못했어요.'); }
/* v1.8.6 만화 폴더 칩: 폴더 지정(기억됨) → 이북·만화 목록, 항목 클릭 시 기존 책·만화 뷰어로 연다 */
async function openBookFolder() {
  closeSidePanels('none');
  if (!window.toda || !window.toda.openBookFolder) return toast('만화 폴더를 열 수 없어요.');
  const r = await window.toda.openBookFolder();
  if (!r) return;
  if (r.files && r.files.length) { renderList(r.files, '만화 폴더'); toast('만화 폴더 · ' + r.files.length + '개 — 눌러서 뷰어로 열어요.'); }
  else { renderList([], '만화 폴더'); toast('폴더에서 이북·만화 파일(PDF·EPUB·CBZ·ZIP·이미지 등)을 찾지 못했어요.'); }
}
/* v1.8.6 다운로드 폴더 칩: 유튜브·NAS 다운로드가 실제로 쌓이는 폴더를 탐색기로 연다 */
async function openDownloadFolder() {
  closeSidePanels('none');
  if (!window.toda || !window.toda.openDownloadFolder) return toast('다운로드 폴더를 열 수 없어요.');
  const r = await window.toda.openDownloadFolder();
  if (r && r.ok) toast('다운로드 폴더를 열었어요 · ' + r.dir);
  else toast('다운로드 폴더를 열지 못했어요' + (r && r.error ? ': ' + r.error : '.'));
}
document.querySelectorAll('.nav').forEach((b) => b.onclick = () => {
  $('drawer').hidden = true;
  document.querySelectorAll('.nav').forEach((x) => x.classList.remove('active')); b.classList.add('active');
  if (b.dataset.view === 'recent') renderList(state.recent, '최근 재생');
  else if (b.dataset.view === 'favorite') {
    renderList(favorites(), '즐겨찾기');
    if (!favorites().length) toast('재생 중에 더보기에서 즐겨찾기에 넣을 수 있어요.');
  } else if (b.dataset.view === 'nas') {
    const url = (state.settings.nasUrl || '').trim();
    renderList(url ? [url] : [], 'NAS');
    $('nasModal').hidden = false;
  } else if (b.dataset.view === 'subfolder') openSubtitleFolder();
  else if (b.dataset.view === 'bookfolder') openBookFolder();
  else if (b.dataset.view === 'downloadfolder') openDownloadFolder();
  else openFolderDialog();
});
$('settingsBtn').onclick = () => { $('drawer').hidden = false; refreshInfoBox(); renderNasServers(); syncAiControls(); refreshWhisperStatus(); const ml = $('mornyeFolderLabel'); if (ml) ml.textContent = state.settings.mornyeFolder || '아직 지정 안 됨'; };
/* v1.5.6 Mornye 폴더 변경은 설정에서만 */
if ($('mornyeFolderBtn')) $('mornyeFolderBtn').onclick = async () => {
  if (!window.toda || !window.toda.pickMornyeFolder) return toast('Mornye 폴더를 바꿀 수 없어요.');
  const r = await window.toda.pickMornyeFolder();
  if (r && r.lib) { state.settings.mornyeFolder = r.lib; const ml = $('mornyeFolderLabel'); if (ml) ml.textContent = r.lib; }
  if (r && r.files && r.files.length) { rememberMornyeItems(r); playlist = r.files.slice(); store.set('playlist', playlist.slice(-500)); renderList(playlist, 'Mornye 라이브러리'); toast('Mornye 폴더 변경 · ' + r.files.length + '곡' + (r.lyricsCount ? ' · 가사 ' + r.lyricsCount + '곡' : '')); }
  else if (r && r.canceled) toast('Mornye 폴더 변경을 취소했어요.');
  else toast('Mornye: ' + ((r && r.reason) || '곡을 찾지 못했어요.'));
};
$('resetBtn').onclick = () => {
  stopAll();
  $('ytPanel').hidden = true; $('ytToggle').textContent = '유튜브 열기';
  $('ytUrl').value = ''; $('ytResults').innerHTML = '';
  state.recent = []; store.set('recent', []); playlist = []; playIndex = -1;
  /* v1.5.4 초기화 시 NAS도 초기화: 아코디언 닫기, 목록·다운로드 상태 비우기(즐겨찾기 유지) */
  nasAccordionItems = [];
  if (typeof setNasPanelOpen === 'function') setNasPanelOpen(false);
  if (typeof renderNasAccordion === 'function') renderNasAccordion();
  const _nds = $('nasDownloadStatus'); if (_nds) { _nds.hidden = true; _nds.textContent = ''; }
  const _nm = $('nasModal'); if (_nm) _nm.hidden = true;
  if (window.toda && window.toda.clearRecent) window.toda.clearRecent();
  document.querySelectorAll('.nav').forEach((x) => x.classList.toggle('active', x.dataset.view === 'recent'));
  renderList([], '최근 재생');
  setSubSync(0, true); setSpeed(1, true);
  toast('완전 초기화했어요. 최근 재생도 비웠어요.');
};
$('settingsSave').onclick = async () => { if (window.toda) await window.toda.saveSettings(state.settings); $('drawer').hidden = true; toast('설정을 저장했어요.'); };
if ($('drawerClose')) $('drawerClose').onclick = () => $('drawer').hidden = true;
$('drawerClose2').onclick = () => $('drawer').hidden = true;

/* ============ 유튜브 ============ */
const ytPlayBtn = $('ytPlayBtn'), ytDownBtn = $('ytDownBtn');
function ytId(u) { const m = String(u).match(/(?:v=|youtu\.be\/|shorts\/)([\w-]{6,})/); return m ? m[1] : null; }
function ytMode() { return String(state.current || '').startsWith('youtube:'); }
function ytCmd(func, args) {
  const f = $('ytEmbed');
  if (!f || !f.contentWindow) return;
  f.contentWindow.postMessage(JSON.stringify({ event: 'command', func, args: args || [] }), '*');
}
window.addEventListener('message', (e) => {
  if (!ytMode()) return;
  let d; try { d = typeof e.data === 'string' ? JSON.parse(e.data) : e.data; } catch { return; }
  if (!d || d.event !== 'infoDelivery' || !d.info) return;
  const i = d.info;
  if (typeof i.currentTime === 'number') state.position = i.currentTime;
  if (typeof i.duration === 'number' && i.duration > 0) state.duration = i.duration;
  if (typeof i.playerState === 'number') {
    state.paused = i.playerState !== 1; setPlayIcon(state.paused);
    // v1.3.3 [패치4] 유튜브 임베디드 종료(playerState 0)도 로컬과 동일하게 한 곡 반복/재생목록 진행 적용
    if (i.playerState === 0) { if (repeatMode === 2) restartCurrent(); else if (!nextMusicVideo() && repeatMode === 1) playNext(true); }
  }
  updateTime();
});
function embedYoutube(id, title) { stopFallbackStream(); if (window.toda) window.toda.hideVideo(); state.lyrics = []; state.cue = null; hideSubs();   // v1.3.3 [패치2] 유튜브 전환 시 이전 가사 잔상 초기화
  // v1.4.7 [패치 4-4] 임베디드 진입 시에도 재생목록 인덱스를 맞춘다(즐겨찾기 목록에서
  // 전체 반복 진행이 playIndex=-1 때문에 같은 곡을 반복해 찾던 오차 수정).
  const _ypi = playlist.indexOf('youtube:' + id + '|' + (title || '')); if (_ypi >= 0) playIndex = _ypi;
  state.current = 'youtube:' + id; state.ytCurrent = { id, title: title || '', url: 'https://www.youtube.com/watch?v=' + id }; $('favBtn').textContent = favorites().some((x) => x.startsWith('youtube:' + id + '|')) ? '★' : '☆'; state.paused = false; setPlayIcon(false); document.body.classList.remove('audio-mode'); const f = $('ytEmbed'); f.hidden = false; $('ytClick').hidden = false; f.src = 'https://www.youtube.com/embed/' + encodeURIComponent(id) + '?autoplay=1&playsinline=1&rel=0&modestbranding=1&enablejsapi=1&origin=http%3A%2F%2F127.0.0.1%3A47821&widget_referrer=https%3A%2F%2Fappassets.androidplatform.net%2F'; $('emptyState').style.display = 'none'; setMarqueeText($('nowTitle'), title || 'YouTube');
  state.position = 0; state.duration = 0; updateTime();
  f.onload = () => {
    const listen = () => { try { f.contentWindow.postMessage(JSON.stringify({ event: 'listening', id: 'ytEmbed' }), '*'); } catch {} };
    listen(); setTimeout(listen, 800); setTimeout(listen, 2000);
    setTimeout(() => { ytCmd('setVolume', [Math.min(100, state.settings.volume ?? 80)]); if (state.muted) ytCmd('mute'); ytCmd('setPlaybackRate', [state.settings.speed || 1]); }, 1200);
  };
}
async function playLink(u) {
  const dm = u.match(/drive\.google\.com\/(?:file\/d\/|open\?id=)([\w-]+)/) || u.match(/[?&]id=([\w-]+)/);
  if (u.includes('drive.google.com') && dm) { toast('구글드라이브 링크에서 재생 주소를 찾는 중...'); const rr = window.toda && window.toda.resolveLink ? await window.toda.resolveLink(u) : { ok: false }; if (rr.ok) { toast('구글드라이브 링크 실시간 재생'); return play(rr.url); } return play('https://drive.usercontent.google.com/download?id=' + dm[1] + '&export=download&confirm=t'); }
  if (/\.(mp4|mkv|webm|mov|avi|mp3|flac|m4a|opus|ogg|wav)(\?|$)/i.test(u)) { toast('링크 실시간 재생'); return play(u); }
  toast('링크에서 재생 주소를 찾는 중...');
  const rr = window.toda && window.toda.resolveLink ? await window.toda.resolveLink(u) : { ok: false };
  if (rr.ok) { toast('링크 실시간 재생'); return play(rr.url); }
  toast('직접 재생 주소로 시도해요.');
  return play(u);
}
/* v1.5.6 왼쪽 패널 배타 열림: 유튜브/NAS 하나를 열면 나머지는 자동으로 닫힌다 */
function closeSidePanels(except) {
  if (except !== 'yt' && !$('ytPanel').hidden) { $('ytPanel').hidden = true; $('ytToggle').textContent = '유튜브 열기'; }
  if (except !== 'nas' && typeof setNasPanelOpen === 'function') setNasPanelOpen(false);
}
$('ytToggle').onclick = () => { const open = $('ytPanel').hidden; if (open) closeSidePanels('yt'); $('ytPanel').hidden = !open; $('ytToggle').textContent = open ? '유튜브 닫기' : '유튜브 열기'; if (open) $('ytUrl').focus(); else if (String(state.current || '').startsWith('youtube:')) stopAll(); };
/* ============ v1.3.3 [패치1] 유튜브 조회 — 토렌트다이아 구조 ============
   · 첫 배치 즉시 렌더링 + 스크롤 하단 도달 시 점진 수집(기존 리스트 뒤 병합, 중복 videoId 제거)
   · 실패/타임아웃/봇 감지 시 '조회 중...'에 머무르지 않고 원인 + 재시도 버튼 표시
   · ↻ 새로고침 버튼: 캐시를 우회해 새로 조회 */
let ytSession = null, ytSeenIds = new Set(), ytMoreBusy = false, ytMoreDone = false, ytSentinel = null, ytScrollHandler = null;
function ytSetStatus(msg) { const st = $('ytStatus'); if (!st) return; if (!msg) { st.hidden = true; st.innerHTML = ''; st.textContent = ''; } else { st.hidden = false; st.textContent = msg; } }
function ytShowError(msg, q) {
  const st = $('ytStatus'); if (!st) return;
  st.hidden = false; st.textContent = '';
  const span = document.createElement('span'); span.textContent = msg + ' ';
  const retry = document.createElement('button'); retry.textContent = '다시 시도'; retry.className = 'primary';
  retry.style.cssText = 'margin-left:8px;padding:4px 12px;font-size:12px;font-weight:800';
  retry.onclick = () => ytRunSearch(q, true);        // 재시도는 캐시 우회
  st.appendChild(span); st.appendChild(retry);
}
function ytAppend(it) {                              // 중복 videoId 제거하며 리스트 뒤에 병합
  if (!it || !it.id || ytSeenIds.has(it.id)) return false;
  const box = $('ytResults'); if (!box) return false;
  ytSeenIds.add(it.id);
  const b = document.createElement('button'); b.className = 'yt-item';
  b.innerHTML = '<img loading="lazy" src="' + it.thumb + '"><span><strong></strong><small></small></span>';
  setMarqueeText(b.querySelector('strong'), it.title || '');
  b.querySelector('small').textContent = (it.channel || '') + (it.duration ? ' · ' + it.duration : '');
  b.onclick = () => { if (window.__mvAutoClick) window.__mvAutoClick = false; else mvChainFile = null; embedYoutube(it.id, it.title); };
  b.oncontextmenu = (e) => { e.preventDefault(); $('ytUrl').value = it.url; toast('링크를 넣었어요. 다운로드 버튼을 누르세요.'); };
  box.insertBefore(b, ytSentinel || null);
  state.ytStreamed = (state.ytStreamed || 0) + 1;
  return true;
}
function ytSetupMore(sessionId) {                    // 스크롤 하단 도달 시 다음 페이지 점진 수집
  const box = $('ytResults'); if (!box) return;
  if (!ytSentinel) { ytSentinel = document.createElement('div'); ytSentinel.className = 'yt-sentinel'; }
  ytSentinel.textContent = '아래로 스크롤하면 더 가져와요';
  box.appendChild(ytSentinel);
  // v1.3.3 [패치1] IntersectionObserver(root=스크롤 컨테이너)는 rootMargin 안쪽에서
  // 초기부터 '교차' 상태로 고정되어 스크롤 후 재발생하지 않는다 → scroll 이벤트 방식으로 교체.
  if (ytScrollHandler) box.removeEventListener('scroll', ytScrollHandler);
  ytMoreDone = false;
  ytScrollHandler = async () => {
    if (!sessionId || ytMoreBusy || ytMoreDone) return;
    if (box.scrollTop + box.clientHeight < box.scrollHeight - 60) return;   // 하단 60px 도달 판정
    ytMoreBusy = true; ytSentinel.textContent = '더 불러오는 중...';
    try {
      const r = await window.toda.searchYoutubeMore(sessionId);
      if (r && r.ok) {
        let added = 0; (r.items || []).forEach((it) => { if (ytAppend(it)) added++; });
        ytMoreDone = !!r.done;
        ytSentinel.textContent = ytMoreDone ? '결과를 모두 가져왔어요' : (added + '개 더 가져왔어요');
        if (!ytMoreDone) setTimeout(() => { if (ytSentinel && !ytMoreBusy) ytSentinel.textContent = '아래로 스크롤하면 더 가져와요'; }, 1500);
      } else { ytMoreDone = true; ytSentinel.textContent = (r && r.error) || '추가 결과가 없어요.'; }
    } catch { ytSentinel.textContent = '추가 수집에 실패했어요. ↻ 새로고침으로 다시 시도해 주세요.'; }
    finally { ytMoreBusy = false; }
  };
  box.addEventListener('scroll', ytScrollHandler, { passive: true });
  // 리스트가 짧아 스크롤바 자체가 없는 경우: 1회만 자동 채움(무분별한 연속 요청 방지)
  if (box.scrollHeight <= box.clientHeight + 8) ytScrollHandler();
}
async function ytRunSearch(q, refresh) {
  ytSetStatus('조회 중...');
  const box = $('ytResults'); if (box) box.innerHTML = '';
  ytSeenIds = new Set(); ytSession = null; ytMoreDone = false; ytSentinel = null; state.ytStreamed = 0;
  if (ytScrollHandler) { const b = $('ytResults'); if (b) b.removeEventListener('scroll', ytScrollHandler); ytScrollHandler = null; }
  try {
    if (!window.toda || !window.toda.searchYoutube) throw new Error('조회 기능을 쓸 수 없어요.');
    const r = await window.toda.searchYoutube(q, { refresh: !!refresh });
    if (!r || !r.ok) throw new Error((r && r.error) || '조회 실패');
    let shown = 0; (r.items || []).forEach((it) => { if (ytAppend(it)) shown++; });
    if (!shown) throw new Error('검색 결과가 없어요.');
    ytSession = r.sessionId || null;
    if (ytSession) ytSetupMore(ytSession); else ytMoreDone = true;
    ytSetStatus(null);
    toast(shown + '개 찾았어요' + (r.cached ? ' (캐시)' : '') + '. 누르면 임베디드 재생, 우클릭하면 링크 선택.');
    return shown;
  } catch (e) {
    ytShowError((e && e.message) ? e.message : String(e), q);
    toast('조회 실패: ' + ((e && e.message) || e));
    return 0;
  }
}
/* v1.9.1 뮤직비디오 연동: Mornye 메타(아티스트·곡명) 우선, 없으면 파일명에서
   확장자·트랙번호를 떼어 검색어를 만들고, 유튜브 첫 결과를 바로 재생한다. */
function musicVideoQuery(file) {
  const mm = mornyeMeta.get(file);
  let q = '';
  if (mm && (mm.title || mm.artist)) q = [mm.artist, mm.title].filter(Boolean).join(' ');
  if (!q) q = baseName(file).replace(/\.[^.]+$/, '').replace(/^\s*\d{1,3}[\s._-]+/, '').replace(/[_]+/g, ' ').trim();
  return (q + ' 뮤직비디오').trim();
}
let mvChainFile = null;   // v1.9.3 뮤직비디오 연속재생: 지금 뮤비의 원곡 파일
async function openMusicVideo(file) {
  const q = musicVideoQuery(file);
  if (!q || q === '뮤직비디오') return toast('곡 정보를 찾지 못했어요.');
  mvChainFile = file;
  const _ma = $('musicActions'); if (_ma) _ma.hidden = true;
  closeSidePanels('yt');
  $('ytPanel').hidden = false; $('ytToggle').textContent = '유튜브 닫기';
  $('ytUrl').value = q; state.ytQuery = q;
  toast('뮤직비디오 찾는 중: ' + q);
  const shown = await ytRunSearch(q, false);
  if (!shown) { mvChainFile = null; return; }
  const first = document.querySelector('#ytResults .yt-item');
  if (first) { window.__mvAutoClick = true; first.click(); }
}
/* v1.9.3 재빌드: 다운로드 진행 상단 바 — 시작·진행률·완료·실패를 플레이어 위에 바로 보여준다 */
let dlBarTimer = null;
function showDlBar(d) {
  const bar = $('dlBar'), txt = $('dlBarText'), fill = $('dlBarFill');
  if (!bar || !txt || !fill) return;
  clearTimeout(dlBarTimer);
  bar.hidden = false;
  bar.classList.toggle('done', !!d.done);
  bar.classList.toggle('error', !!d.error);
  if (d.error) { txt.textContent = '⚠ ' + d.error; fill.style.width = '100%'; }
  else if (d.done) { txt.textContent = '✅ ' + (d.message || '다운로드 완료') + ' (눌러서 폴더 열기)'; fill.style.width = '100%'; }
  else if (d.percent != null) {
    fill.style.width = d.percent + '%';
    txt.textContent = '⬇ ' + (d.name || '다운로드 중') + '  ' + Math.floor(d.percent) + '%'
      + (d.size ? ' / ' + d.size : '') + (d.speed ? ' · ' + d.speed : '') + (d.eta ? ' · 남은 ' + d.eta : '');
  } else { txt.textContent = '⬇ ' + (d.message || '다운로드 준비 중…'); fill.style.width = '4%'; }
  if (d.done || d.error) dlBarTimer = setTimeout(() => { bar.hidden = true; }, d.done ? 8000 : 12000);
}
if ($('dlBar')) $('dlBar').onclick = () => { if (window.toda && window.toda.openDownloadFolder) window.toda.openDownloadFolder(); };
if (window.toda && window.toda.onYoutubeDownloadProgress) window.toda.onYoutubeDownloadProgress((d) => {
  showDlBar(d);
  if (d.done) toast('다운로드 완료: ' + (d.name || d.outDir || ''));
  if (d.error) toast(d.error);
});
/* v1.9.3 뮤직비디오 다운로드: 검색 첫 결과를 바로 다운로드(재생 안 함) */
async function downloadMusicVideo(file) {
  const q = musicVideoQuery(file);
  if (!q || q === '뮤직비디오') return toast('곡 정보를 찾지 못했어요.');
  toast('뮤직비디오 찾는 중: ' + q); showDlBar({ percent: null, message: '뮤직비디오 찾는 중: ' + q });
  try {
    const r = await window.toda.searchYoutube(q, {});
    const it = r && r.ok && r.items && r.items[0];
    if (!it) { showDlBar({ error: '뮤직비디오를 찾지 못했어요.' }); return toast('뮤직비디오를 찾지 못했어요.'); }
    toast('다운로드 준비 중: ' + (it.title || q));
    const d = await window.toda.downloadYoutube(it.url || ('https://www.youtube.com/watch?v=' + it.id));
    toast(d && d.ok ? '다운로드 시작: ' + d.outDir : ((d && d.error) || '다운로드에 실패했어요.'));
  } catch (e) { toast('다운로드 실패: ' + ((e && e.message) || e)); }
}
/* v1.9.3 뮤직비디오 연속재생: 뮤비가 끝나면 재생 리스트 다음 음원의 뮤비로 이어진다.
   셔플이면 셔플 순서, 전체 반복이면 처음 곡으로. 다음 곡이 없으면 멈춘다. */
function nextMusicVideo() {
  if (!mvChainFile) return false;
  const audio = playlist.filter((f) => /\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(f));
  if (!audio.length) { mvChainFile = null; return false; }
  let idx = audio.indexOf(mvChainFile);
  let next = null;
  if (shuffle && audio.length > 1) { do { next = audio[Math.floor(Math.random() * audio.length)]; } while (next === mvChainFile); }
  else if (idx >= 0 && idx + 1 < audio.length) next = audio[idx + 1];
  else if (repeatMode === 1 && audio.length) next = audio[0];
  if (!next) { mvChainFile = null; toast('뮤직비디오 리스트가 끝났어요.'); return false; }
  playIndex = playlist.indexOf(next);
  openMusicVideo(next);
  return true;
}
/* v1.9.3 가사 자동 찾기: 같은 이름·내장 가사가 없을 때 LRCLIB에서 찾아 표시.
   못 찾은 곡은 기억해 매번 다시 묻지 않는다. */
async function autoFindLyrics(file) {
  if (!window.toda || !window.toda.findLyrics) return;
  const mm = mornyeMeta.get(file) || {};
  let artist = mm.artist || '', title = mm.title || '';
  if (!title) {
    const base = baseName(file).replace(/\.[^.]+$/, '').replace(/^\s*\d{1,3}[\s._-]+/, '').replace(/[_]+/g, ' ').trim();
    const parts = base.split(/\s+-\s+/);
    if (parts.length >= 2 && !artist) { artist = parts[0].trim(); title = parts.slice(1).join(' - ').trim(); }
    else title = base;
  }
  if (!title) return;
  const missKey = 'lyricsMiss2:' + (artist + '|' + title).toLowerCase();
  const missAt = Number(store.get(missKey, 0)) || 0;
  if (missAt && Date.now() - missAt < 7 * 24 * 3600 * 1000) return; // 못 찾은 곡도 일주일 뒤 다시 찾는다
  try {
    const r = await window.toda.findLyrics({ artist, title, duration: state.realDuration || state.duration || 0 });
    if (state.current !== file) return;
    if (r && r.ok && r.cues && r.cues.length && !state.lyrics.length) {
      state.lyrics = r.cues; renderLyricsWindow._sig = null; refreshCue();
      toast('가사를 자동으로 찾았어요' + (r.synced ? ' (싱크 가사)' : ''));
    } else store.set(missKey, Date.now());
  } catch {}
}
/* v1.9.3 음악 재생화면 뮤직비디오·다운로드 버튼 */
if ($('musicMvBtn')) $('musicMvBtn').onclick = () => { if (state.current) openMusicVideo(state.current); };
if ($('musicDlBtn')) $('musicDlBtn').onclick = () => { if (state.current) downloadMusicVideo(state.current); };
if (ytPlayBtn) ytPlayBtn.onclick = async () => {
  const u = $('ytUrl').value.trim(); if (!u) return toast('검색어 또는 링크를 입력하세요.');
  const id = ytId(u);
  if (id) return embedYoutube(id);
  if (/^https?:\/\//.test(u)) return playLink(u);
  state.ytQuery = u;                                 // ↻ 새로고침 버튼이 마지막 검색어를 우회 재조회
  return ytRunSearch(u, false);
};
// v1.3.3 [패치1] 수동 새로고침(캐시 우회) 버튼
const ytRefreshBtn = $('ytRefreshBtn');
if (ytRefreshBtn) ytRefreshBtn.onclick = () => {
  const q = String(state.ytQuery || $('ytUrl').value || '').trim();
  if (!q) return toast('먼저 검색어를 입력하세요.');
  if (/^https?:\/\//.test(q) || ytId(q)) return toast('링크 재생은 조회·재생 버튼을 눌러주세요.');
  ytRunSearch(q, true);
};
if (ytDownBtn) ytDownBtn.onclick = async () => {
  const u = $('ytUrl').value.trim(); const id = ytId(u);
  // 입력칸이 검색어면 지금 임베디드로 재생 중인 영상을 다운로드한다
  const url = id ? 'https://www.youtube.com/watch?v=' + id
    : (/^https?:\/\//.test(u) ? u : (state.ytCurrent && state.ytCurrent.url) || '');
  if (!/^https?:\/\//.test(url)) return toast('먼저 영상을 재생하거나 링크를 넣어주세요.');
  toast('다운로드 준비 중...');
  const r = await window.toda.downloadYoutube(url);
  toast(r.ok ? '다운로드 시작: ' + r.outDir : r.error);
};
$('ytUrl') && $('ytUrl').addEventListener('keydown', (e) => { if (e.key === 'Enter') ytPlayBtn.click(); });

/* ============ Mornye 열기 ============
   벅스·멜론·지니 메타데이터는 Mornye(K-Music 익스텐션)의 영역이다.
   토다 안에서 흉내 낸 조회 리스트는 의미가 없어, Mornye 앱을 여는 버튼으로 연동한다. */
$('audioOpen').onclick = async () => {
  closeSidePanels('none');   // v1.5.7 음원 열기 시 NAS·유튜브 패널 닫힘
  const files = window.toda && window.toda.openAudio ? await window.toda.openAudio() : [];
  if (files.length) { renderList(files, '음원'); play(playlist[0]); }
};
$('audioMerge').onclick = async () => {
  closeSidePanels('none');   // v1.5.7 음원 폴더 시 NAS·유튜브 패널 닫힘
  const files = window.toda && window.toda.openFolder ? await window.toda.openFolder() : [];
  const audio = (files || []).filter((f) => /\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(f));
  if (!audio.length) return toast('그 폴더에 음원이 없어요.');
  playlist = audio.slice(); store.set('playlist', playlist.slice(-500));
  renderList(audio, '재생 리스트');
  // v1.4.4 [패치1] 폴더 자동재생 제거 — 첫 곡을 강제로 재생하지 않고 목록만 채운다.
  // 사용자가 목록에서 항목을 직접 클릭할 때만 play(file) 경로가 실행된다.
  toast('음원 폴더 ' + audio.length + '곡 — 목록에서 눌러 재생');
};
/* v1.7.1 Mornye 연동(APK와 맞춤): 라이브러리를 재생 리스트로 열고
   메타데이터·가사를 가져온다. 메뉴 4개 — 재생 리스트로 열기/목록 보기/
   앱 실행·설치/지정 폴더 변경. */
async function loadMornyeLibrary() {
  if (!window.toda || !window.toda.listMornye) { toast('Mornye를 열 수 없어요.'); return null; }
  toast('Mornye 라이브러리를 찾는 중이에요…');
  let r = await window.toda.listMornye();
  /* 폴더가 한 번 기억된 뒤에는 선택창을 다시 띄우지 않는다(변경은 메뉴·설정에서만).
     기억된 경로가 아예 없을 때만 최초 1회 폴더선택을 받는다. */
  const mornyeRemembered = !!(state.settings.mornyeFolder || (r && (r.remembered || r.lib)));
  if (!(r && r.files && r.files.length) && window.toda.pickMornyeFolder) {
    toast('Mornye 폴더를 찾지 못했어요. 다운로드·라이브러리 폴더를 지정해 주세요.');
    r = await window.toda.pickMornyeFolder();
  }
  if (r && r.lib) state.settings.mornyeFolder = r.lib;
  if (r && r.files && r.files.length) {
    rememberMornyeItems(r);
    playlist = r.files.slice(); store.set('playlist', playlist.slice(-500));
    renderList(playlist, 'Mornye 라이브러리');
    return r;
  }
  if (r && r.canceled) toast('Mornye 폴더 지정을 취소했어요. 목록은 그대로예요.');
  else toast('Mornye: ' + ((r && r.reason) || '라이브러리에서 곡을 찾지 못했어요.'));
  return null;
}
/* v1.8.8 Mornye 팝업: 왼쪽 작은 메뉴 대신 NAS처럼 중앙 팝업 카드.
   기존 기능 4개(재생 리스트로 열기/목록 보기/앱 실행·설치/지정 폴더 변경) 유지. */
function closeMornyeModal() { const m = $('mornyeModal'); if (m) m.hidden = true; }
$('musicToggle').onclick = () => {
  if (typeof closeSidePanels === 'function') closeSidePanels('mornye');
  const m = $('mornyeModal'); if (m) m.hidden = false;
};
if ($('mornyeClose')) $('mornyeClose').onclick = closeMornyeModal;
if ($('mornyeModal')) $('mornyeModal').addEventListener('click', (e) => { if (e.target === $('mornyeModal')) closeMornyeModal(); });
if ($('mornyePlayBtn')) $('mornyePlayBtn').onclick = async () => {
  closeMornyeModal();
  const r = await loadMornyeLibrary();
  if (!r) return;
  toast('Mornye 라이브러리 ' + r.files.length + '곡' + (r.lyricsCount ? ' · 가사 ' + r.lyricsCount + '곡' : '') + ' — 재생 리스트로 열었어요.');
  if (playlist.length) play(playlist[0]);
};
if ($('mornyeListBtn')) $('mornyeListBtn').onclick = async () => {
  closeMornyeModal();
  const r = await loadMornyeLibrary();
  if (r) toast('Mornye 라이브러리 ' + r.files.length + '곡 · ' + (r.via || r.lib || '') + ' — 목록에서 눌러 재생');
};
if ($('mornyeLaunchBtn')) $('mornyeLaunchBtn').onclick = async () => {
  closeMornyeModal();
  const launched = window.toda && window.toda.launchMornye ? await window.toda.launchMornye() : null;
  if (launched && !launched.ok && launched.reason) toast(launched.reason);
  else if (launched && launched.ok) toast('Mornye 앱을 열었어요.');
};
if ($('mornyeFolderBtn2')) $('mornyeFolderBtn2').onclick = async () => {
  closeMornyeModal();
  if (!window.toda || !window.toda.pickMornyeFolder) return toast('Mornye 폴더를 바꿀 수 없어요.');
  const r = await window.toda.pickMornyeFolder();
  if (r && r.lib) state.settings.mornyeFolder = r.lib;
  if (r && r.files && r.files.length) {
    rememberMornyeItems(r);
    playlist = r.files.slice(); store.set('playlist', playlist.slice(-500));
    renderList(playlist, 'Mornye 라이브러리');
    toast('Mornye 폴더 변경 · ' + r.files.length + '곡' + (r.lyricsCount ? ' · 가사 ' + r.lyricsCount + '곡' : ''));
  } else if (r && r.canceled) toast('Mornye 폴더 변경을 취소했어요.');
  else toast('Mornye: ' + ((r && r.reason) || '곡을 찾지 못했어요.'));
};

// v1.3.3 [패치1] 기존 yt-search-item 이벤트 스트리밍 경로 제거 — 조회·추가수집 모두 IPC 응답으로 단일화


/* ============ 네트워크 전송 (크롬캐스트/DLNA TV 캐스트) ============ */
/* castState는 파일 상단에서 선언(play() 가드가 참조) */
function castPayload() {
  return {
    file: state.current || '',
    title: ($('nowTitle').textContent || baseName(state.current || '')).trim(),
    position: state.position || 0,
    duration: state.duration || 0,
    cues: (state.lyrics || []).map((c) => ({
      start: Math.round((c.start || 0) * 1000),
      end: Math.round((c.end || 0) * 1000), text: c.text || '' })),
  };
}
function updateCastUi() {
  const btn = $('castBtn'); const stage = $('castStage');
  if (!btn) return;
  if (castState.active) {
    btn.classList.add('active');
    btn.textContent = castState.connecting
      ? '📺 ' + (castState.phase || '연결 중')
        + (castState.pct >= 0 ? ' ' + castState.pct + '%' : '…') + ' · 중지'
      : '📺 전송 중 · 중지';
    btn.title = castState.device + ' 전송 중 — 누르면 중지하고 PC에서 이어 재생';
    if (stage) {
      stage.hidden = false;
      $('castStageDevice').textContent = '📺 ' + castState.device
        + (castState.connecting
          ? ' ' + (castState.phase || '연결 중')
            + (castState.pct >= 0 ? ' ' + castState.pct + '%' : '…')
          : ' 전송 중')
        + (castState.kind === 'chromecast' ? ' · 크롬캐스트' : ' · DLNA');
      $('castStageTitle').textContent =
        ($('nowTitle').textContent || '').trim() || baseName(state.current || '');
    }
  } else {
    btn.classList.remove('active');
    btn.textContent = '📺 전송';
    btn.title = 'TV로 전송 (크롬캐스트/DLNA)';
    if (stage) stage.hidden = true;
  }
}
function pauseLocalForCast() {
  castState.wasPaused = !!state.paused;
  if (window.toda) {
    window.toda.command('pause').catch(() => {});
    if (window.toda.hideVideo) window.toda.hideVideo(); // 네이티브 창이 스테이지 표시를 덮지 않게
  }
  try { fallback.pause(); } catch {}
}
function restoreLocalAfterCast(resume) {
  if (window.toda && window.toda.showVideo) window.toda.showVideo();
  if (!state.current) return;
  const pos = state.position || 0;
  if (resume) {
    state.paused = false; setPlayIcon(false);
    if (mpvMode() && window.toda) {
      window.toda.command('seek', pos);
      window.toda.command('play').catch(() => {});
    } else {
      try { fallback.currentTime = pos; fallback.play().catch(() => {}); } catch {}
    }
  } else { state.paused = true; setPlayIcon(true); }
}
function castConnectPoll(gen) {
  const t = setInterval(async () => {
    if (gen !== castState.gen || !castState.connecting) { clearInterval(t); return; }
    const st = await window.toda.castStatus().catch(() => null);
    if (st && st.connecting) {
      castState.phase = st.phase || ''; castState.pct = st.pct;
      updateCastUi();
    }
  }, 700);
}
async function openCastMenu(anchor) {
  if (!window.toda || !window.toda.castDiscover) { toast('전송 기능을 쓸 수 없어요.'); return; }
  if (castState.active) { stopCastUi(true); return; } // 헤더 버튼이 곧 중지 버튼
  if (!state.current || String(state.current).startsWith('youtube:')) {
    toast(state.current ? '유튜브 영상은 전송할 수 없어요. 로컬·NAS 영상을 재생해 주세요.'
      : '먼저 영상을 재생한 뒤 전송을 눌러 주세요.');
    return;
  }
  openMenu(anchor, [{ labelOnly: true, label: '같은 Wi-Fi에서 TV를 찾는 중…' }], '전송 대상');
  const r = await window.toda.castDiscover().catch(() => null);
  const devices = (r && r.devices) || [];
  if (!devices.length) {
    openMenu(anchor, [
      { labelOnly: true, label: '찾은 기기가 없어요. TV 전원과 같은 Wi-Fi인지 확인해 주세요.' },
      { label: '다시 찾기', action: () => openCastMenu(anchor) },
    ], '전송 대상');
    return;
  }
  openMenu(anchor, devices.map((d) => ({
    label: '📺 ' + d.name + (d.kind === 'chromecast' ? '  · 크롬캐스트' : '  · DLNA'),
    action: async () => {
      const gen = ++castState.gen;
      castState.active = true; castState.connecting = true;
      castState.device = d.name; castState.deviceObj = d;
      castState.kind = d.kind || ''; castState.playing = false;
      hideCastError();
      pauseLocalForCast();           // PC 로컬 재생 즉시 일시정지
      updateCastUi();                // 스테이지 전송 표시 + 헤더 중지 버튼
      toast(d.name + '로 전송을 시작해요…');
      castState.phase = '연결 중'; castState.pct = -1; castConnectPoll(gen);
      const payload = castPayload();
      const res = await window.toda.castStart(d, payload)
        .catch((e) => ({ ok: false, error: String(e && e.message || e) }));
      if (gen !== castState.gen) {   // 연결 중 사용자가 중지함
        if (res && res.ok) window.toda.castControl('stop').catch(() => {});
        return;
      }
      castState.connecting = false;
      if (!res || !res.ok) {
        castState.active = false; castState.deviceObj = null;
        updateCastUi();
        restoreLocalAfterCast(!castState.wasPaused);
        showCastError((res && res.error) || '알 수 없는 오류', !!(res && res.firewall));
        return;
      }
      castState.device = res.device; castState.playing = true;
      state.paused = false; setPlayIcon(false);
      updateCastUi();
      toast(res.device + '에서 재생 중이에요.' + (res.hasSubtitle ? ' 자막도 함께 보냈어요.' : ''));
      castPollStart();
    },
  })), '전송 대상');
}
function showCastError(msg, firewall) {
  const b = $('castErrorBanner'); if (!b) { toast(msg); return; }
  $('castErrorText').textContent = '전송 실패: ' + msg
    + (firewall ? ' 아래 버튼으로 허용한 뒤 다시 전송해 주세요. 공용 네트워크여도 허용돼요. 집 네트워크면 윈도우 설정에서 개인 네트워크로 바꾸는 게 더 안전해요.' : '');
  $('castFirewallBtn').hidden = !firewall;
  $('castFirewallSettingsBtn').hidden = !firewall;
  b.hidden = false;
}
function hideCastError() { const b = $('castErrorBanner'); if (b) b.hidden = true; }
if ($('castErrorClose')) $('castErrorClose').onclick = hideCastError;
if ($('castFirewallBtn')) $('castFirewallBtn').onclick = async () => {
  toast('관리자 승인 창이 뜨면 예를 눌러 주세요.');
  const r = await window.toda.castFirewallAllow().catch(() => null);
  if (r && r.ok) { hideCastError(); toast('방화벽을 허용했어요. 다시 전송해 주세요.'); }
  else toast((r && r.error) || '방화벽 허용에 실패했어요.');
};
if ($('castFirewallSettingsBtn')) $('castFirewallSettingsBtn').onclick = () => {
  if (window.toda.castOpenFirewallSettings) window.toda.castOpenFirewallSettings();
};
function castVolume(delta) {
  if (castState.kind !== 'chromecast') {
    toast('DLNA 전송은 TV 리모컨으로 볼륨을 조절해 주세요.'); return;
  }
  const cur = castState.volume >= 0 ? castState.volume : 0.5;
  const next = Math.max(0, Math.min(1, cur + delta));
  castState.volume = next;
  window.toda.castControl('volume', next).catch(() => {});
  toast('TV 볼륨 ' + Math.round(next * 100) + '%');
}
function castPlayFile(file) {
  castState.internalPlay = true;
  const p = play(file);
  castState.internalPlay = false;
  Promise.resolve(p).catch(() => {});
  setTimeout(async () => {
    if (!castState.active || !castState.deviceObj) return;
    const gen = ++castState.gen;
    pauseLocalForCast();
    state.position = 0; castState.connecting = true;
    castState.phase = '연결 중'; castState.pct = -1; castConnectPoll(gen);
    updateCastUi();
    const res = await window.toda.castStart(castState.deviceObj,
      Object.assign(castPayload(), { position: 0 }))
      .catch((e) => ({ ok: false, error: String(e && e.message || e) }));
    if (gen !== castState.gen) {
      if (res && res.ok) window.toda.castControl('stop').catch(() => {});
      return;
    }
    castState.connecting = false;
    if (res && res.ok) {
      castState.playing = true; state.paused = false; setPlayIcon(false);
      updateCastUi();
      toast(castState.device + '에서 재생 중이에요.');
      castPollStart();
    } else {
      castState.active = false; updateCastUi();
      restoreLocalAfterCast(true);
      showCastError((res && res.error) || '알 수 없는 오류', !!(res && res.firewall));
    }
  }, 1400);
}
function castSkip(dir) {
  if (!playlist || !playlist.length) { toast('재생 대기열이 비어 있어요.'); return; }
  let cur = playlist.indexOf(state.current);
  if (cur < 0) cur = playIndex;
  const next = cur + dir;
  if (next < 0 || next >= playlist.length) {
    toast(dir < 0 ? '이전 항목이 없어요.' : '다음 항목이 없어요.'); return;
  }
  castPlayFile(playlist[next]);
}
function openCastQueue(anchor) {
  if (!playlist || !playlist.length) { toast('재생 대기열이 비어 있어요.'); return; }
  openMenu(anchor, playlist.map((f) => ({
    label: (f === state.current ? '▶ ' : '') + baseName(f),
    action: () => castPlayFile(f),
  })), '재생 대기열');
}
function castToggle() {
  const toPlay = !castState.playing;
  castState.playing = toPlay; state.paused = !toPlay; setPlayIcon(!toPlay);
  window.toda.castControl(toPlay ? 'play' : 'pause').catch(() => {});
}
function castPollStart() {
  clearInterval(castState.timer);
  castState.timer = setInterval(async () => {
    if (!castState.active) { clearInterval(castState.timer); return; }
    const st = await window.toda.castStatus().catch(() => null);
    if (!st || !st.active) return;
    if (st.open === false || (st.state === 'IDLE' && st.idleReason === 'ERROR')) {
      castState.active = false; castState.playing = false; castState.connecting = false;
      clearInterval(castState.timer);
      updateCastUi();
      restoreLocalAfterCast(false);
      showCastError(st.state === 'IDLE'
        ? 'TV가 재생을 거부했어요. (IDLE/ERROR) 이 파일 코덱을 TV가 못 받는 것으로 보여요. 다른 파일로도 확인해 주세요.'
        : '전송이 종료됐어요. ' + (st.closeReason || st.lastError || ''), false);
      return;
    }
    if (st.position >= 0 && !castState.seeking) state.position = st.position;
    if (st.duration > 0) state.duration = st.duration;
    castState.playing = !!st.playing; state.paused = !st.playing;
    if (typeof st.volume === 'number' && st.volume >= 0) castState.volume = st.volume;
    setPlayIcon(state.paused); updateTime(); refreshCue(); updateCastUi();
  }, 2000);
}
async function stopCastUi(resumeLocal) {
  castState.gen++;                    // 진행 중인 연결 시도를 무효화
  const wasActive = castState.active;
  castState.active = false; castState.playing = false; castState.connecting = false;
  clearInterval(castState.timer);
  updateCastUi();
  if (window.toda) await window.toda.castControl('stop').catch(() => {});
  if (wasActive) restoreLocalAfterCast(!!resumeLocal);
  if (resumeLocal && wasActive) toast('전송을 중지했어요. PC에서 이어 재생해요.');
}
$('castBtn').onclick = (e) => openCastMenu(e.currentTarget);

/* ============ 컨트롤바 ============ */
$('playBtn').onclick = async () => {
  if (castState.active) { castToggle(); return; }
  if (!state.current) { if (playlist && playlist.length) play(playlist[0]); else $('openFiles').click(); return; }   // v1.5.7 Mornye 목록만 불러온 상태에서 재생 눌러도 파일창 금지
  if (ytMode()) { ytCmd(state.paused ? 'playVideo' : 'pauseVideo'); state.paused = !state.paused; setPlayIcon(state.paused); return; }
  if (!mpvMode()) {
    if (fallback.paused) {
      // v1.5.1 오류·무데이터 상태에서는 같은 src로 play()만으론 안 살아나므로 재로드 재생
      if (fallback.error || fallback.readyState === 0) { play(state.current); return; }
      fallback.play().catch((e) => { toast('재생을 시작하지 못했어요. 다시 불러올게요.'); play(state.current); });
    } else fallback.pause();
  }
  else if (window.toda) await window.toda.command('toggle');
};
/* ============ v1.3.3 [패치4] 반복 — 상태(off→전체→한 곡)와 실재생 1:1 동기화 ============
   · native loop 속성은 완전 제거하고 ended 핸들러 단일 경로로 통일(이중 재시작·소리 끊김 방지)
   · 한 곡 반복: 유튜브 임베디드/로컬 음원/로컬 영상 모두 종료 시 처음부터 즉시 재시작
   · repeatMode는 localStorage에 저장돼 앱 재시작 후에도 버튼 표시와 실제 동작이 일치 */
function restartCurrent() {                    // 현재 곡을 처음으로 되돌려 즉시 재생(세 경로 공용)
  if (!state.current) return;
  if (ytMode()) {                              // 유튜브 임베디드
    ytCmd('seekTo', [0, true]); ytCmd('playVideo');
    state.position = 0; state.paused = false; setPlayIcon(false); updateTime(); refreshCue();
    return;
  }
  if (mpvMode() && window.toda) {              // mpv 엔진 모드
    window.toda.command('seek', 0); window.toda.command('play');
    state.position = 0; updateTime(); refreshCue();
    return;
  }
  // HTML5 폴백: 트랜스코드 스트림(/stream)이면 ss=0 재시작, file:///·blob: 이면 currentTime 0
  const src = String(fallback.currentSrc || fallback.src || '');
  state.position = 0; state.seekBase = 0; state.paused = false; setPlayIcon(false);
  if (STREAM_SRC_RE.test(src)) {
    // v1.4.7 [패치 4-4] ss=0 단일 경로(이중 부착 방지) + 교체 직후 잔여 timeupdate 차단
    const cur = state.current;
    setStreamSrc(cur, 0);
    fallback.play().catch(() => { try { play(cur); } catch {} });   // v1.4.4 [패치4] 재시작 실패 시 전체 play 경로로 복구
  } else {
    try { fallback.currentTime = 0; } catch {}
    fallback.play().catch(() => play(state.current));
  }
  updateTime(); refreshCue();
}
function updateRepeatBtn() {
  const b = $('repeatBtn');
  b.classList.toggle('active', repeatMode > 0);
  b.textContent = repeatMode === 2 ? '↻¹' : '↻';
  b.title = ['반복 (현재 꺼짐)', '반복: 전체 재생목록', '반복: 한 곡만'][repeatMode];
}
function setRepeatMode(m) {
  repeatMode = ((Number(m) % 3) + 3) % 3;
  // v1.4.4 [패치4] native loop 속성은 완전히 사용하지 않는다(ended 핸들러 단일 경로).
  // loop=true면 'ended' 이벤트 자체가 발생하지 않아 ended→재시작 경로가 죽고,
  // 네이티브 루프는 버퍼된 범위만 되감아 긴 영상에서 불완전하게 반복됐다.
  store.set('repeatMode', repeatMode);         // 재시작 후에도 표시·동작 일치
  updateRepeatBtn();
  toast(['반복 꺼짐', '전체 반복', '한 곡 반복'][repeatMode]);
}
function isAudioCurrent() {
  return document.body.classList.contains('audio-mode')
    || /\.(mp3|flac|wav|m4a|aac|ogg|opus|wma|ape|alac|aiff|dsf|dff|mka)$/i.test(String(state.current || ''));
}
/* v1.6.4 셔플·반복 실제 적용:
   - 셔플: 남은 곡 가방(shuffleBag)에서 뽑아 한 바퀴 동안 중복 없음.
     가방이 비면 전체 반복/수동 다음일 때만 새로 섞고, 반복 꺼짐 자동
     진행에서는 목록 끝에서 멈춘다.
   - 이전 곡: 실제로 들었던 순서(playHistory)로 돌아간다.
   - 반복: 한 곡(2)=재시작, 전체(1)=끝에서 처음으로, 꺼짐(0)=음원은
     목록 끝까지 자동 다음 곡 후 멈춤, 영상은 종료 후 멈춤. */
function refillShuffleBag() {
  shuffleBag = playlist.map((_, i) => i).filter((i) => i !== playIndex);
  for (let i = shuffleBag.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [shuffleBag[i], shuffleBag[j]] = [shuffleBag[j], shuffleBag[i]]; }
}
function playNext(auto) {
  if (!playlist.length) return;
  if (playIndex < 0 || playlist[playIndex] !== state.current) playIndex = playlist.indexOf(state.current);
  let i;
  if (shuffle && playlist.length > 1) {
    shuffleBag = shuffleBag.filter((x) => x < playlist.length && x !== playIndex);
    if (!shuffleBag.length) {
      if (auto && repeatMode !== 1 && shuffleRoundDone) { state.paused = true; setPlayIcon(true); return; }
      refillShuffleBag(); shuffleRoundDone = true;
    }
    i = shuffleBag.shift();
  } else {
    i = playIndex + 1;
    if (i >= playlist.length) {
      if (repeatMode === 1) i = 0;
      else { if (!auto) toast('다음 항목이 없어요.'); else { state.paused = true; setPlayIcon(true); } return; }
    }
  }
  if (playIndex >= 0) playHistory.push(playIndex);
  play(playlist[i]);
}
function playPrev() {
  if (!playlist.length) return;
  while (playHistory.length) {
    const i = playHistory.pop();
    if (i !== playIndex && playlist[i]) { play(playlist[i]); return; }
  }
  if (playIndex > 0) play(playlist[playIndex - 1]);
  else if (repeatMode === 1 && playlist.length > 1) play(playlist[playlist.length - 1]);
  else toast('이전 항목이 없어요.');
}
$('prevBtn').onclick = () => { if (castState.active) castSkip(-1); else playPrev(); };
$('nextBtn').onclick = () => { if (castState.active) castSkip(1); else playNext(false); };
$('favBtn').onclick = () => { toggleFavorite(); $('favBtn').textContent = (favorites().includes(state.current) || (state.ytCurrent && favorites().some((x) => x.startsWith('youtube:' + state.ytCurrent.id + '|')))) ? '★' : '☆'; };
$('shuffleBtn').onclick = () => { shuffle = !shuffle; shuffleBag = []; shuffleRoundDone = false; store.set('shuffle', shuffle); $('shuffleBtn').classList.toggle('active', shuffle); $('shuffleBtn').title = shuffle ? '셔플 켜짐' : '셔플'; toast(shuffle ? '셔플 켜짐' : '셔플 꺼짐'); };
$('repeatBtn').onclick = () => setRepeatMode(repeatMode === 0 ? 2 : repeatMode === 2 ? 1 : 0);   // v1.4.4 [패치4] 끔→한 곡→전체→끔: 첫 클릭부터 현재 곡 반복
/* v1.4.4 [패치4] ended 단일 경로 — 최상단에서 '한 곡 반복'을 먼저 체크해 playNext를 차단하고
   currentTime=0(스트림 ss=0 재시작) 후 재생한다. native loop 속성은 제거되어 이중 재시작이 없다.
   '전체 반복'은 playNext(auto)로 목록을 순환하고, 끔이면 기존처럼 멈춤 상태를 유지한다. */
let streamResumeCount = 0;   // v1.5.8 변환 스트림 조기 종료 이어재생 횟수(파일 바뀌면 리셋)
fallback.onended = () => {
  /* v1.5.8 AV1 증상(재생하다 멈췄다 시간바가 끝으로): 변환 스트림이 조기 종료돼
     <video>가 ended로 처리하는 패턴. 실제 길이보다 한참 앞에서 ended면
     그 위치부터 스트림을 다시 열어 이어 재생한다(최대 3회, 무한 루프 방지). */
  const pos = (state.seekBase || 0) + (fallback.currentTime || 0);
  if (repeatMode === 0 && state.current && isStreamSource() && state.realDuration > 0
      && pos < state.realDuration - 3 && streamResumeCount < 3) {
    streamResumeCount += 1;
    toast('변환 스트림이 끊겨 ' + fmt(pos) + '부터 이어 재생해요. (' + streamResumeCount + '/3)');
    setStreamSrc(state.current, Math.max(0, pos - 0.5));
    return;
  }
  if (repeatMode === 2) restartCurrent();
  /* v1.6.4 Mornye/음원 자동 다음 곡: 반복이 꺼져 있어도 음원은 목록 끝까지
     다음 곡으로 넘어간다(기존에는 전체 반복일 때만 넘어가 한 곡에서 멈췄다).
     영상은 기존 규칙대로 반복 꺼짐이면 종료 상태에서 멈춘다. */
  else if (repeatMode === 1 || isAudioCurrent()) playNext(true);
  else { state.paused = true; setPlayIcon(true); }
};
$('backBtn').onclick = () => seekBy(-10);
$('forwardBtn').onclick = () => seekBy(10);
$('seek').oninput = (e) => { const t = state.duration * e.target.value / 1000; $('timeLabel').textContent = fmt(t) + ' / ' + (state.duration > 0 ? fmt(state.duration) : '--:--'); }; $('seek').onchange = (e) => seekTo(state.duration * e.target.value / 1000);
$('volume').oninput = (e) => setVolume(Number(e.target.value));
$('muteBtn').onclick = () => setMuted(!state.muted);
$('speedDown').onclick = () => setSpeed((state.settings.speed || 1) - 0.25);
$('speedUp').onclick = () => setSpeed((state.settings.speed || 1) + 0.25);
$('stopBtn').onclick = stopAll;
$('subSyncDown').onclick = () => setSubSync(subSyncVal() - 0.1);
$('subSyncUp').onclick = () => setSubSync(subSyncVal() + 0.1);
$('subSyncLabel').onclick = () => setSubSync(0);
$('fullPageBtn').onclick = async () => {
  if (state.fs) await setFullscreen(false);
  if (window.toda && window.toda.setFullPage) {
    state.fullPage = await window.toda.setFullPage(!state.fullPage);
    $('fullPageBtn').classList.toggle('active', Boolean(state.fullPage));
    toast(state.fullPage ? '적응형 풀페이지 (작업표시줄 위)' : '일반 창으로 돌아왔어요.');
    scheduleBounds();
  }
};
async function applySubtitlePath(f) {
  try { const d = await (await fetch(subtitleUrl(f))).json();
    if (d.cues && d.cues.length) { state.lyrics = d.cues; refreshCue(); toast('자막 ' + d.cues.length + '줄 불러왔어요.'); return true; }
  } catch {}
  toast('자막을 읽지 못했어요.'); return false;
}
async function openSubtitleFolder() {
  closeSidePanels('none');
  if (!window.toda || !window.toda.openSubtitleFolder) return toast('자막 폴더를 열 수 없어요.');
  const r = await window.toda.openSubtitleFolder();
  if (!r) return;
  const modal = $('subFolderModal'), list = $('subFolderList');
  $('subFolderTitle').textContent = '자막 폴더 (' + r.items.length + '개 · 짝 ' + r.pairedCount + '개)';
  $('subFolderPath').textContent = r.dir;
  list.innerHTML = '';
  if (!r.items.length) $('subFolderStatus').textContent = '폴더에서 자막 파일(smi·srt·ass·vtt·lrc)을 찾지 못했어요.';
  else $('subFolderStatus').textContent = '자막을 누르면 짝 영상 재생·현재 재생 적용·미리보기를 고를 수 있어요.';
  for (const it of r.items) {
    const row = document.createElement('div'); row.className = 'subfolder-row';
    row.innerHTML = '<span class="subfolder-icon">💬</span><span class="subfolder-texts"><strong></strong><small></small></span><span class="subfolder-badge ' + (it.paired ? 'ok' : 'none') + '">' + (it.paired ? '✓ 짝 있음' : '짝 없음') + '</span>';
    row.querySelector('strong').textContent = it.name;
    row.querySelector('small').textContent = (it.paired ? it.videoName : '같은 이름 영상 없음') + ' · ' + it.ext;
    row.onclick = async () => {
      const actions = [];
      if (it.paired) actions.push({ label: '짝 영상 재생 (자막 함께)', action: async () => { modal.hidden = true; await play(it.videoPath); setTimeout(() => applySubtitlePath(it.path), 600); } });
      if (state.current) actions.push({ label: '현재 재생에 자막 적용', action: async () => { modal.hidden = true; await applySubtitlePath(it.path); } });
      actions.push({ label: '미리보기', action: async () => {
        const lines = window.toda.subtitlePreview ? await window.toda.subtitlePreview(it.path) : [];
        $('subFolderStatus').textContent = lines.length ? lines.join(' / ') : '미리볼 자막 줄을 찾지 못했어요.';
      } });
      const rect = row.getBoundingClientRect();
      openMenuAt(rect.left, rect.bottom, actions);
    };
    list.appendChild(row);
  }
  modal.hidden = false;
}
$('subFolderClose').onclick = () => { $('subFolderModal').hidden = true; };
async function openSubtitleFile() { if (window.toda) { const f = await window.toda.openSubtitle(); if (f) { try { const d = await (await fetch(subtitleUrl(f))).json(); if (d.cues && d.cues.length) { state.lyrics = d.cues; refreshCue(); toast('자막 ' + d.cues.length + '줄 불러왔어요.'); } else toast('자막을 읽지 못했어요.'); } catch { toast('자막을 읽지 못했어요.'); } } } }
$('aspectBtn').onclick = () => { if (activePopup && activePopup._owner === $('aspectBtn')) return closePopup(); openAspectMenu($('aspectBtn')); };
$('moreBtn').onclick = () => { if (activePopup && activePopup._owner === $('moreBtn')) return closePopup(); openMoreMenu($('moreBtn')); };
$('fullscreenBtn').onclick = () => setFullscreen(!state.fs);
$('ytClick').onclick = () => { if (ytMode()) $('playBtn').click(); };
$('ytClick').ondblclick = () => setFullscreen(!state.fs);
$('quitBtn').onclick = quitApp;

/* ============ 스테이지: 더블클릭 전체화면 / 우클릭 메뉴 (이슈 2) ============ */
$('stage').ondblclick = (e) => { if (e.target.closest && e.target.closest('#ytEmbed')) return; setFullscreen(!state.fs); };
$('stage').oncontextmenu = (e) => { e.preventDefault(); if (e.target.closest && e.target.closest('#ytEmbed')) return; openStageContextMenu(e.clientX, e.clientY); };

/* ============ 폴백 <video> ============ */
fallback.onerror = () => {
  hideFreeze();
  state.srcSwitching = false;   // v1.4.7 [패치 4-2] 실패 시 플래그 해제(시간바 경직 방지)
  if (!state.current) return;
  // v1.4.7 [패치 1-2] 손상·미지원 파일: 무한 스피너 없이 즉시 원인 안내(섹션1 '미지원/손상 파일 방어 규칙')
  if (isNasFile(state.current)) toast('NAS 재생에 실패했어요. 연결이 만료됐으면 왼쪽 NAS에서 다시 연결해 주세요.');
  else if (isStreamSource()) toast('이 파일을 열 수 없어요. 코덱·파일 상태를 확인해 주세요.');
  else if (/^https?:\/\//.test(state.current)) toast('링크 재생에 실패했어요. 만료됐거나 권한이 필요한 링크일 수 있어요.');
};
fallback.ontimeupdate = () => {
  if (state.srcSwitching) return;   // v1.4.7 [패치 4-2] src 교체 직후 잔여 이벤트 무시
  state.position = (state.seekBase || 0) + fallback.currentTime;
  /* v1.4.7 [패치 4-2] 단일 소스 원칙: /stream 소스는 ffmpeg 프로브 값(realDuration)만 총 길이로
     쓰고 <video>.duration(버퍼 창 길이)은 쓰지 않는다. 네이티브(file·blob) 소스만 video.duration 허용. */
  if (state.realDuration > 0) state.duration = state.realDuration;
  else if (!isStreamSource() && isFinite(fallback.duration) && fallback.duration > 0) state.duration = fallback.duration;
  else if (!isStreamSource()) state.duration = 0;
  updateTime();
  refreshCue();
};
fallback.onloadedmetadata = () => { state.srcSwitching = false; if (isNasFile(state.current) && isFinite(fallback.duration) && fallback.duration > 0) { state.realDuration = fallback.duration; state.duration = fallback.duration; updateTime(); } };   // v1.4.7 [패치 4-2] 새 스트림 메타데이터 도착 = 교체 완료
fallback.onplay = () => { state.paused = false; setPlayIcon(false); refreshCue(); if (window.toda && window.toda.powerBlock) window.toda.powerBlock(true); };
fallback.onpause = () => { if (window.toda && window.toda.powerBlock) window.toda.powerBlock(false); };
fallback.onplaying = () => { hideFreeze(); };   // v1.3.3 [패치2] 재생 전환 시 하이라이트 즉시 재동기화
fallback.onpause = () => { state.paused = true; setPlayIcon(true); refreshCue(); };   // v1.3.3 [패치2] 일시정지 시 잔상 없이 현재 위치로 재동기화

/* ============ 설정 드로어 ============ */
/* v1.6.0 엔진 설정(오디오/HDR/디코딩)은 저장만 하지 않고 현재 스트림을
   같은 위치에서 다시 열어 즉시 적용한다. 로그 [stream-route]에 반영값이 남는다. */
function restartStreamForSettings(label) {
  applyVideoFilter();   // CSS 보정은 즉시(비교 가능), 스트림 재시작은 프레임 유지한 채
  if (state.current && !ytMode() && !isNasFile(state.current)) {
    captureFreeze();
    setStreamSrc(state.current, Math.max(0, state.position || 0), state.audioSync || 0, true);
    toast(label + ' 적용 중 — 화면은 그대로 유지해요.');
  } else toast(label + ' 저장 — 다음 재생부터 적용돼요.');
}
['theme', 'aspect', 'audioMode', 'hdrMode', 'hwdec', 'subtitleEffect', 'subtitleMode', 'aiModel'].forEach((id) => $(id).onchange = (e) => {
  if (id !== 'hdrMode') saveSettings({ [id]: e.target.value });   // hdrMode는 setHdrMode가 hdrOn·복원 모드까지 함께 저장
  if (id === 'aspect') applyAspect();
  if (id === 'audioMode') restartStreamForSettings({ shared: '공유 출력', exclusive: 'WASAPI 독점(다이렉트·고음질)', passthrough: '패스스루(가능 코덱 원본·AC3/DTS는 소리 나게 변환)' }[e.target.value] || '오디오 출력');
  if (id === 'subtitleMode') {
    document.querySelectorAll('.sub-ask').forEach((x) => x.remove());
    if (e.target.value === 'off') { state.lyrics = []; state.cue = null; hideSubs(); toast('자막 끄기 적용'); }
    else if (state.current && !ytMode()) { toast('자막 방식 적용 중…'); loadSubtitlesFor(state.current, document.body.classList.contains('audio-mode')); }
    else toast('자막 방식 저장 — 다음 재생부터 적용돼요.');
  }
  if (id === 'subtitleEffect') { renderLyricsWindow._sig = null; refreshCue(); toast('자막 효과 적용'); }
  if (id === 'aiModel') syncAiControls();
  if (id === 'hdrMode') setHdrMode(e.target.value, true);
  if (id === 'hwdec') restartStreamForSettings({ auto: '하드웨어 우선', hardware: '하드웨어 강제', software: '소프트웨어 강제' }[e.target.value] || '디코딩');
});
$('brightness').oninput = (e) => setBrightness(e.target.value, true);
$('brightness').onchange = (e) => setBrightness(e.target.value);
['contrast','saturation','hue'].forEach((k) => { const el = $(k); if (el) { el.oninput = (e) => setVideoColor(k, e.target.value, true); el.onchange = (e) => setVideoColor(k, e.target.value); } });
if ($('colorResetBtn')) $('colorResetBtn').onclick = () => { setBrightness(100, true); setVideoColor('contrast', 100, true); setVideoColor('saturation', 100, true); setVideoColor('hue', 0, true); toast('영상 색상을 초기화했어요.'); };
['aspectScaleX','aspectScaleY'].forEach((k) => { const el = $(k); if (el) { el.oninput = (e) => setAspectScale(k === 'aspectScaleX' ? 'x' : 'y', e.target.value, true); el.onchange = (e) => setAspectScale(k === 'aspectScaleX' ? 'x' : 'y', e.target.value); } });
if ($('aspectScaleResetBtn')) $('aspectScaleResetBtn').onclick = () => { setAspectScale('x', 100, true); setAspectScale('y', 100, true); toast('비율 미세 조정을 초기화했어요.'); };
if ($('sidebarHiddenChk')) $('sidebarHiddenChk').onchange = (e) => setSidebarHidden(e.target.checked);
if ($('resumeLastChk')) $('resumeLastChk').onchange = (e) => { saveSettings({ resumeLastOnStart: e.target.checked }); toast(e.target.checked ? '시작하면 전에 재생한 것을 일시정지 상태로 복원해요.' : '시작 시 복원을 껐어요.'); };
if ($('trackLangMemoryChk')) $('trackLangMemoryChk').onchange = (e) => { saveSettings({ trackLangMemory: e.target.checked }); toast(e.target.checked ? '자막·오디오 언어를 기억해요.' : '언어 기억을 껐어요.'); };
if ($('trackLangResetBtn')) $('trackLangResetBtn').onclick = () => { saveSettings({ prefAudioLang: '', prefSubtitleLang: '', prefAudioIndex: null, prefSubtitleIndex: null }); syncTrackLangLabel(); toast('기억한 언어를 초기화했어요.'); };
if ($('audioAmp')) { $('audioAmp').oninput = (e) => setAudioAmp(e.target.value, true); $('audioAmp').onchange = (e) => setAudioAmp(e.target.value); }
if ($('audioChannel')) $('audioChannel').onchange = (e) => setAudioChannel(e.target.value);
if ($('audioBalance')) { $('audioBalance').oninput = (e) => setAudioBalance(e.target.value, true); $('audioBalance').onchange = (e) => setAudioBalance(e.target.value); }
if ($('subtitlePosX')) $('subtitlePosX').oninput = (e) => setSubPosX(e.target.value);
if ($('subtitleAssStripChk')) $('subtitleAssStripChk').onchange = (e) => setAssStrip(e.target.checked);
$('upscaleModel').onchange = (e) => setUpscaleModel(e.target.value, true);
$('upscaleStrength').oninput = (e) => { const patch = { upscaleStrength: Number(e.target.value) }; if (!state.settings.upscaleOn) { patch.upscaleOn = true; patch.upscaleModel = state.settings.upscaleLastModel || state.settings.upscaleModel || 'sharp'; } saveSettings(patch); syncHdrUpscaleControls(); applyVideoFilter(); };
$('upscaleStrength').onchange = () => restartStreamForSettings('업스케일링 강도 ' + $('upscaleStrength').value);
$('subtitleDelay').oninput = (e) => setSubSync(Number(e.target.value), true);
$('subtitleDelay').onchange = (e) => setSubSync(Number(e.target.value));
$('subSize').onchange = (e) => setSubSize(e.target.value);
$('subtitleColor').oninput = (e) => setSubColor(e.target.value);
$('subtitleTextColor').oninput = (e) => setSubTextColor(e.target.value);
$('subtitlePos').oninput = (e) => setSubPos(e.target.value);
$('subtitleBgOpacity').oninput = (e) => setSubBg(e.target.value);
$('audioTrackBtn').onclick = () => cycleAudioTrack();
$('subtitleTrackBtn').onclick = () => cycleSubtitleTrack();
$('rotateBtn').onclick = rotateVideo;
$('shotBtn').onclick = takeShot;

/* ============ NAS / AI ============ */
/* ============ v1.4.8지푸 [수정2] NAS 통합 목록·재생(QuickConnect·SMB·WebDAV·FTP·FTPS) ============
   연결 → 원격 파일 리스트를 재생목록에 출력 → 항목 클릭 시 바로 재생.
   폴더 항목(📁)은 클릭 시 해당 하위 폴더를 다시 조회한다. */
const nasB64 = {
  enc: (obj) => btoa(unescape(encodeURIComponent(JSON.stringify(obj)))),
  dec: (s) => JSON.parse(decodeURIComponent(escape(atob(s))))
};
function nasFolderCfg(b64) { try { return nasB64.dec(b64); } catch { return null; } }
/* v1.5.3 NAS 아코디언: 유튜브·Mornye 아래 왼쪽 바에서 펼친다.
   저장 서버 연결, 파일 목록(클릭 재생), 파일별 다운로드(진행률)를 한곳에서 한다. */
function setNasPanelOpen(open) {
  const panel = $('nasPanel'); if (!panel) return;
  panel.hidden = !open;
  const t = $('nasToggle'); if (t) { t.textContent = open ? 'NAS 닫기' : 'NAS 열기'; t.setAttribute('aria-expanded', open ? 'true' : 'false'); }
}
function renderNasAccordion() {
  const srvEl = $('nasAccordionServers');
  if (!srvEl) return;
  const servers = nasServersGet();
  srvEl.innerHTML = '';
  if (!servers.length) {
    const p = document.createElement('p'); p.className = 'nas-acc-empty'; p.textContent = '저장된 NAS 서버가 없어요. 아래에서 연결해 주세요.'; srvEl.appendChild(p);
  } else servers.forEach((sv, i) => {
    const row = document.createElement('div'); row.className = 'nas-acc-row';
    const b = document.createElement('button'); b.className = 'nas-acc-server';
    b.textContent = '🔌 ' + (sv.name || sv.host) + ' · ' + String(sv.proto || '').toUpperCase();
    b.title = sv.host + (sv.path || '');
    b.onclick = async () => { await nasBrowse({ proto: sv.proto, host: sv.host, port: sv.port, user: sv.user, pass: sv.pass, passDecryptFailed: sv.passDecryptFailed, path: sv.path }); };
    const del = document.createElement('button'); del.className = 'nas-acc-del'; del.textContent = '✕'; del.title = '저장 서버 삭제';
    del.onclick = () => { const l = nasServersGet(); l.splice(i, 1); nasServersSet(l); renderNasAccordion(); renderNasServers(); };
    row.appendChild(b); row.appendChild(del); srvEl.appendChild(row);
  });
}
async function downloadNasFile(item, btn) {
  if (!window.toda || !window.toda.downloadNas) return toast('NAS 다운로드를 쓸 수 없어요.');
  const status = $('nasDownloadStatus');
  setNasPanelOpen(true);
  if (btn) { btn.disabled = true; btn.textContent = '0%'; }
  if (status) { status.hidden = false; status.textContent = '다운로드 중: ' + (item.name || baseName(item.url)) + ' 0% (눌러서 취소)'; status.onclick = () => { if (window.toda.cancelNasDownload) window.toda.cancelNasDownload(item.url); }; }
  toast('NAS 다운로드 시작: ' + (item.name || baseName(item.url)));
  const r = await window.toda.downloadNas({ url: item.url, name: item.name || baseName(item.url), size: item.size || 0 });
  if (btn) { btn.disabled = false; btn.textContent = '⬇'; }
  if (r && r.ok) {
    nasPopupStatus('다운로드 완료: ' + (item.name || '') + ' → 다운로드/ToDaPlayer');
    if (status) status.textContent = '다운로드 완료: ' + (item.name || '') + ' → 다운로드/ToDaPlayer';
    toast('NAS 다운로드 완료: ' + (item.name || baseName(item.url)));
  } else {
    if (status) status.textContent = '다운로드 실패: ' + ((r && r.error) || '원인을 확인해 주세요.');
    toast('NAS 다운로드 실패: ' + ((r && r.error) || ''));
  }
}
if (window.toda && window.toda.onNasDownloadProgress) window.toda.onNasDownloadProgress((d) => {
  if (!d.done) showDlBar({ percent: d.percent, name: d.name, speed: d.speedBps ? (d.speedBps / 1048576).toFixed(1) + 'MB/s' : '', eta: d.etaSec != null ? (d.etaSec >= 60 ? Math.floor(d.etaSec / 60) + '분 ' + (d.etaSec % 60) + '초' : d.etaSec + '초') : '' });
  else if (d.error) showDlBar({ error: 'NAS 다운로드 실패: ' + d.error });
  else showDlBar({ done: true, name: d.name, message: '다운로드 완료: ' + (d.name || '') });
  const status = $('nasDownloadStatus');
  if (status && !d.done) { status.hidden = false; const spd = d.speedBps ? ' · ' + (d.speedBps / 1048576).toFixed(1) + 'MB/s' : ''; const eta = d.etaSec != null ? ' · 남은 ' + (d.etaSec >= 60 ? Math.floor(d.etaSec / 60) + '분 ' + (d.etaSec % 60) + '초' : d.etaSec + '초') : ''; status.textContent = '다운로드 중: ' + d.name + (d.percent != null ? ' ' + d.percent + '%' : ' ' + Math.round((d.received || 0) / 1048576) + 'MB') + spd + eta + ' (눌러서 취소)'; }
  document.querySelectorAll('[data-download-url]').forEach((b) => { if (b.dataset.downloadUrl === d.url && !d.done) b.textContent = d.percent != null ? d.percent + '%' : '⬇'; });
});
function nasFolderLabel(b64) { const c = nasFolderCfg(b64); return c && c.__name ? c.__name : '폴더'; }
/* v1.6.4 NAS 팝업 탐색: 저장 서버 클릭 → 화면 중간 팝업에서 현재 폴더만
   불러와 탐색한다(폴더가 많아도 왼쪽 바·재생 화면을 막지 않음).
   목록은 200개씩 나눠 그리고(더 보기), 검색은 현재 폴더 안에서만 거른다.
   파일 클릭 → 현재 폴더 파일들로 재생 리스트를 잡고 팝업을 닫으며 재생.
   다운로드 버튼은 팝업을 닫지 않고 진행 상태를 팝업 하단에 보여준다. */
let nasPopup = { cfg: null, items: [], history: [], label: '', shown: 200, filter: '' };
const nasSubtitleByUrl = new Map();   // v1.7.1 NAS 미디어 url → 같은 이름 자막 url
/* v1.8.7 NAS 최근 재생 재연결: 릴레이 URL의 세션 핸들은 앱 재시작·30분 만료로 죽는다.
   탐색 때 파일 메타(이름·폴더·서버)를 기억해 두고, 죽은 URL을 누르면 저장된 서버로
   다시 연결해 같은 파일을 찾아 새 URL로 재생한다. 메타가 없는 옛 최근 재생은
   저장 서버들을 폴더 깊이 2까지 훑어 같은 이름 파일을 찾는다. */
const nasReconnecting = new Set();
function nasMetaAll() { try { return store.get('nasRecentMeta', {}); } catch { return {}; } }
function nasMetaSave(url, meta) {
  const all = nasMetaAll(); all[url] = meta; all['name:' + meta.name] = meta;
  const keys = Object.keys(all); if (keys.length > 200) keys.slice(0, keys.length - 200).forEach((k) => delete all[k]);
  store.set('nasRecentMeta', all);
}
async function nasFindInFolder(cfg, name, depth) {
  const r = await window.toda.nasConnect(cfg);
  if (!r || !r.ok) return null;
  const items = r.items || [];
  const hit = items.find((it) => !it.isDir && it.url && it.name === name);
  if (hit) {
    if (hit.subtitleUrl) nasSubtitleByUrl.set(hit.url, hit.subtitleUrl);
    nasMetaSave(hit.url, { name: hit.name, dir: cfg.path || '', host: cfg.host, user: cfg.user || '', proto: cfg.proto });
    return hit.url;
  }
  if (depth > 0) {
    for (const d of items.filter((it) => it.isDir).slice(0, 24)) {
      const found = await nasFindInFolder({ ...cfg, path: d.path }, name, depth - 1);
      if (found) return found;
    }
  }
  return null;
}
async function reconnectNasFile(file) {
  if (!window.toda || !window.toda.nasConnect) return null;
  const name = baseName(file);
  const all = nasMetaAll();
  const meta = all[file] || all['name:' + name] || null;
  const servers = nasServersGet();
  if (meta) {
    const sv = servers.find((s) => s.host === meta.host && (s.user || '') === (meta.user || '')) || servers[0];
    if (sv && !sv.passDecryptFailed) {
      const found = await nasFindInFolder({ ...sv, path: meta.dir || sv.path || '' }, meta.name, 0);
      if (found) return found;
    }
  }
  for (const sv of servers) {
    if (sv.passDecryptFailed) continue;
    const found = await nasFindInFolder({ ...sv }, name, 2);
    if (found) return found;
  }
  return null;
}

function nasNameCmp(a, b) { return String(a.name || '').localeCompare(String(b.name || ''), 'ko', { numeric: true, sensitivity: 'base' }); }
/* v1.6.5 뒤로가기: 왼쪽 바 목록으로 들어와 history가 비어도 현재 경로에서
   부모 폴더를 계산해 돌아간다(기존에는 버튼이 비활성이라 못 돌아갔다). */
function nasParentCfg(cfg) {
  if (!cfg || !cfg.path) return null;
  const raw = String(cfg.path).replace(/\\/g, '/');
  const segs = raw.split('/').filter(Boolean);
  if (!segs.length) return null;
  if (cfg.proto === 'smb' && segs.length <= 2) return null;   // \\호스트\공유 위로는 안 감
  const parentSegs = segs.slice(0, -1);
  let parentPath;
  if (cfg.proto === 'smb') parentPath = '\\\\' + parentSegs.join('\\');
  else if (cfg.proto === 'ftp' || cfg.proto === 'ftps' || cfg.proto === 'sftp') parentPath = '/' + parentSegs.join('/');
  else parentPath = '/' + parentSegs.join('/');
  if (parentPath === raw) return null;
  return { ...cfg, path: parentPath, __name: parentSegs.length ? parentSegs[parentSegs.length - 1] : (cfg.host || 'NAS') };
}
function closeNasBrowse() { const m = $('nasBrowseModal'); if (m) m.hidden = true; }
function nasSortCmp(a, b) {
  const mode = listSortMode();
  if (mode === 'date') return ((Number(b.mtime) || 0) - (Number(a.mtime) || 0)) || nasNameCmp(a, b);
  if (mode === 'size') return ((Number(b.size) || 0) - (Number(a.size) || 0)) || nasNameCmp(a, b);
  return nasNameCmp(a, b);
}
function nasMetaText(it) {
  const parts = [];
  if (!it.isDir && Number(it.size) > 0) { const s = Number(it.size); parts.push(s >= 1073741824 ? (s / 1073741824).toFixed(1) + 'GB' : s >= 1048576 ? Math.round(s / 1048576) + 'MB' : Math.max(1, Math.round(s / 1024)) + 'KB'); }
  if (Number(it.mtime) > 0) { const d = new Date(Number(it.mtime)); parts.push(d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0')); }
  return parts.join(' · ');
}
function nasPopupStatus(t) { const el = $('nasBrowseStatus'); if (el) el.textContent = t || ''; }
function renderNasPopup() {
  const listEl = $('nasBrowseList'); if (!listEl) return;
  const q = nasPopup.filter.trim().toLowerCase();
  const items = (q ? nasPopup.items.filter((it) => it.name.toLowerCase().includes(q)) : [...nasPopup.items]).sort((a, b) => (Number(Boolean(b.isDir)) - Number(Boolean(a.isDir))) || nasSortCmp(a, b));
  $('nasBrowseTitle').textContent = nasPopup.label || 'NAS 탐색';
  $('nasBrowsePath').textContent = (nasPopup.cfg && nasPopup.cfg.path) || '/';
  $('nasBrowseBack').disabled = !nasPopup.history.length && !nasParentCfg(nasPopup.cfg);
  listEl.innerHTML = '';
  if (!items.length) {
    const p = document.createElement('p'); p.className = 'nas-browse-empty';
    p.textContent = q ? '찾는 항목이 없어요.' : '이 폴더에 폴더·재생 가능한 미디어가 없어요.';
    listEl.appendChild(p);
  }
  items.slice(0, nasPopup.shown).forEach((it) => {
    const row = document.createElement('div'); row.className = 'nas-browse-row';
    const b = document.createElement('button'); b.className = 'nas-browse-item' + (it.url && it.url === state.current ? ' active' : '');
    b.textContent = (it.isDir ? '📁 ' : it.isSubtitle ? '💬 ' : it.isBook ? '📖 ' : '▶ ') + it.name; b.title = it.name + (nasMetaText(it) ? ' · ' + nasMetaText(it) : '');
    b.onclick = () => {
      if (it.isDir) { nasPopup.history.push(nasPopup.cfg); nasBrowse(it.cfg, true); return; }
      if (it.isBook && window.__todaBook) {
        const sibs = nasPopup.items.filter((x) => x.isBook && x.url).map((x) => ({ url: x.url, name: x.name }));
        closeNasBrowse();
        window.__todaBook.openBookViewer(it.url, it.name, sibs);
        return;
      }
      if (it.isSubtitle) {
        const media = nasPopup.items.find((x) => !x.isDir && !x.isSubtitle && x.subtitleName === it.name);
        if (!media) { toast('짝 영상이 없는 자막 파일이에요. 다운로드 버튼으로 받을 수 있어요.'); return; }
        const files2 = nasPopup.items.filter((x) => !x.isDir && !x.isSubtitle && !x.isBook && x.url).sort(nasSortCmp).map((x) => x.url);
        renderList(files2.length ? files2 : [media.url], '재생 리스트');
        closeNasBrowse(); const dr2 = $('drawer'); if (dr2) dr2.hidden = true;
        play(media.url); return;
      }
      const files = nasPopup.items.filter((x) => !x.isDir && !x.isSubtitle && !x.isBook && x.url).sort(nasSortCmp).map((x) => x.url);
      renderList(files.length ? files : [it.url], '재생 리스트');
      closeNasBrowse();
      const dr = $('drawer'); if (dr) dr.hidden = true;
      play(it.url);
    };
    row.appendChild(b);
    if (it.isDir && nasMetaText(it)) {
      const fb = document.createElement('span');
      fb.className = 'nas-sub-badge'; fb.textContent = nasMetaText(it); fb.title = fb.textContent;
      row.appendChild(fb);
    }
    if (!it.isDir) {
      const badge = document.createElement('span');
      badge.className = 'nas-sub-badge' + (it.isSubtitle ? ' sidecar' : it.subtitleName ? ' sidecar' : it.embeddedLabel ? ' embedded' : ' none');
      badge.dataset.badgeUrl = it.url || '';
      badge.textContent = it.isBook ? ('이북·만화 · ' + (it.name.match(/\.(\w+)$/) || [])[1]?.toUpperCase()) : it.isSubtitle
        ? ('자막 파일' + (it.pairedName ? ' · 짝: ' + it.pairedName : ' · 짝 영상 없음'))
        : it.subtitleName ? ('같은 이름 자막 · ' + it.subtitleName)
        : (it.embeddedLabel || '자막 파일 없음 · 내장 확인 중');
      if (nasMetaText(it)) badge.textContent += ' · ' + nasMetaText(it);
      badge.title = badge.textContent;
      row.appendChild(badge);
    }
    if (!it.isDir && it.url) {
      const dl = document.createElement('button'); dl.className = 'file-download'; dl.textContent = '⬇'; dl.title = '다운로드';
      dl.dataset.downloadUrl = it.url;
      dl.onclick = (e) => { e.stopPropagation(); nasPopupStatus('다운로드 중: ' + it.name); downloadNasFile(it, dl); };
      row.appendChild(dl);
    }
    listEl.appendChild(row);
  });
  const more = $('nasBrowseMore');
  if (more) {
    more.hidden = items.length <= nasPopup.shown;
    more.textContent = '더 보기 (' + Math.min(nasPopup.shown, items.length) + ' / ' + items.length + ')';
  }
  const dirs = nasPopup.items.filter((x) => x.isDir).length;
  const files = nasPopup.items.length - dirs;
  const subCount = nasPopup.items.filter((x) => x.isSubtitle).length;
  nasPopupStatus('폴더 ' + dirs + '개 · 파일 ' + (files - subCount) + '개 · 자막 파일 ' + subCount + '개 — 파일을 누르면 재생 리스트를 잡고 재생해요');
}

/* v1.7.1 NAS 내장 자막 판별: 같은 이름 자막이 없는 영상만 ffprobe로 확인해
   배지를 '내장 자막 있음(언어)' / '자막 없음'으로 바꾼다. 동시 3개, 최대 60개. */
const nasEmbeddedCache = new Map();
async function probeNasEmbeddedSubs(files) {
  const targets = (files || []).filter((f) => !f.subtitleName && f.url && /\.(mkv|mp4|avi|mov|webm|ts|m2ts|wmv|m4v|mpg|mpeg|vob|ogv|divx|mts)$/i.test(f.name)).slice(0, 60);
  let i = 0;
  const worker = async () => {
    while (i < targets.length) {
      const f = targets[i++];
      let label = nasEmbeddedCache.get(f.url);
      if (!label) {
        try {
          const d = await (await fetch('http://127.0.0.1:47821/tracks?file=' + encodeURIComponent(f.url))).json();
          const subs = (d && d.subtitle) || [];
          if (subs.length) {
            const langs = [...new Set(subs.map((t) => langLabel(trackLang(t))).filter(Boolean))];
            label = '내장 자막 있음' + (langs.length ? ' · ' + langs.join('/') : ' · ' + subs.length + '개');
          } else label = '자막 없음';
        } catch { label = '자막 파일 없음 · 내장 확인 실패'; }
        nasEmbeddedCache.set(f.url, label);
      }
      f.embeddedLabel = label;
      const item = nasPopup.items.find((x) => x.url === f.url);
      if (item) item.embeddedLabel = label;
      document.querySelectorAll('[data-badge-url]').forEach((el) => {
        if (el.dataset.badgeUrl === f.url) { el.textContent = label; el.title = label; el.className = 'nas-sub-badge ' + (label.startsWith('내장') ? 'embedded' : 'none'); }
      });
    }
  };
  await Promise.all([worker(), worker(), worker()]);
}
async function nasBrowse(cfg, keepHistory) {
  if (!window.toda || !window.toda.nasConnect) return toast('NAS 연결을 쓸 수 없어요.');
  if (cfg && cfg.passDecryptFailed) return toast(nasPassGuide(cfg));
  if (!cfg) return;
  if (!keepHistory) nasPopup.history = [];
  nasPopup.cfg = cfg; nasPopup.shown = 200; nasPopup.filter = '';
  const modal = $('nasBrowseModal'); if (modal) modal.hidden = false;
  syncSortButtons();
  const search = $('nasBrowseSearch'); if (search) search.value = '';
  $('nasBrowseList').innerHTML = '<p class="nas-browse-empty">목록을 가져오는 중이에요…</p>';
  $('nasBrowseTitle').textContent = cfg.__name || cfg.host || 'NAS 탐색';
  $('nasBrowsePath').textContent = cfg.path || '/';
  nasPopupStatus('연결 중…');
  const r = await window.toda.nasConnect(cfg);
  if (!r || !r.ok) {
    $('nasBrowseList').innerHTML = '';
    nasPopupStatus('연결 실패: ' + ((r && r.error) || '원인을 확인해 주세요.'));
    toast('NAS 연결 실패: ' + ((r && r.error) || '원인을 확인해 주세요.'));
    return;
  }
  /* 자동 탐색으로 붙은 proto/port를 저장 서버에 반영해 다음부터 바로 붙는다 */
  if (r.usedProto && (r.usedProto !== cfg.proto || String(r.usedPort || '') !== String(cfg.port || ''))) {
    cfg = { ...cfg, proto: r.usedProto, port: r.usedPort || '' };
    nasPopup.cfg = cfg;
    const svs = nasServersGet();
    let changed = false;
    svs.forEach((sv) => { if (sv.host === cfg.host && (sv.user || '') === (cfg.user || '')) { sv.proto = cfg.proto; sv.port = cfg.port; changed = true; } });
    if (changed) { nasServersSet(svs); renderNasServers(); renderNasAccordion(); }
    toast('NAS 연결됨 · ' + cfg.proto.toUpperCase() + (cfg.port ? ' 포트 ' + cfg.port : ''));
  }
  const folders = [], files = [], subs = [];
  (r.items || []).forEach((it) => {
    if (it.isSubtitle) { subs.push(it); return; }   // v1.7.1 자막 파일도 목록에 표시
    (it.isDir ? folders : files).push(it);
    if (!it.isDir && it.url && it.subtitleUrl) nasSubtitleByUrl.set(it.url, it.subtitleUrl);
    if (!it.isDir && it.url) listMeta.set(it.url, { size: it.size || 0, mtime: it.mtime || 0 });
    if (!it.isDir && it.url) nasMetaSave(it.url, { name: it.name, dir: cfg.path || '', host: cfg.host, user: cfg.user || '', proto: cfg.proto });
  });
  folders.sort(nasNameCmp); files.sort(nasNameCmp); subs.sort(nasNameCmp);   // v1.7.1 이름순 정렬
  /* 자막 파일 ↔ 짝 영상 연결 표시용 */
  const pairedMedia = new Map();
  files.forEach((f) => { if (f.subtitleName) pairedMedia.set(f.subtitleName, f.name); });
  subs.forEach((x) => { x.pairedName = pairedMedia.get(x.name) || ''; });
  nasPopup.label = cfg.__name || r.label || 'NAS 탐색';
  nasPopup.items = [
    ...folders.map((f) => ({ ...f, isDir: true, cfg: { ...cfg, handle: r.handle, path: f.path, __name: f.name } })),
    ...files.map((f) => ({ ...f, isDir: false })),
    ...subs.map((x) => ({ ...x, isDir: false }))
  ];
  probeNasEmbeddedSubs(files);
  renderNasPopup();
  $('nasModal').hidden = true;
}
function nasFormCfg() {
  const proto = $('nasProto').value, host = $('nasHost').value.trim(), port = $('nasPort').value.trim();
  const user = $('nasUser').value.trim(), pass = $('nasPass').value, path = $('nasPath').value.trim();
  return { proto, host, port, user, pass, path };
}
$('nasConnect').onclick = async () => {
  const cfg = nasFormCfg();
  if (!cfg.host) return toast('NAS 서버 주소를 입력하세요.');
  const svs = nasServersGet(); svs.push({ name: cfg.host, proto: cfg.proto, host: cfg.host, port: cfg.port, user: cfg.user, pass: cfg.pass, path: cfg.path }); nasServersSet(svs); renderNasServers();
  await saveSettings({ nasUrl: nasCfgToUrl(cfg) });
  await nasBrowse(cfg);
};
function nasCfgToUrl(cfg) {
  // v1.8.3 설정(nasUrl)에 아이디·비밀번호를 복제해 저장하지 않는다
  if (cfg.proto === 'quickconnect') return stripUrlUserinfo(cfg.host);
  return cfg.proto + '://' + cfg.host + (cfg.port ? ':' + cfg.port : '') + (cfg.path ? (cfg.path.startsWith('/') ? cfg.path : '/' + cfg.path) : '');
}
/* v1.6.4 설정 NAS 파일 열기: 주소 종류를 해석해 실제 탐색/재생으로 연결한다.
   QuickConnect 공유 링크·SMB·WebDAV·FTP 주소는 팝업 탐색, 미디어 파일
   주소는 바로 재생. (기존에는 openNas로 넘겨 목록이 안 떴다) */
function parseNasAddress(url) {
  const u = String(url || '').trim();
  /* v1.8.2 QuickConnect(시놀로지 전용) 기본 주소·공유 링크 모두 판별:
     https://아이디.quickconnect.to/ , .../sharing/코드, quickconnect.to/아이디[/코드].
     주소에 아이디:비밀번호@가 있으면 DSM 로그인 정보로 넘긴다. */
  if (/^quickconnect:\/\//i.test(u) || /(^|[\/@.])quickconnect\.(to|cn)([/:?#]|$)/i.test(u)) {
    let user = '', pass = '';
    try {
      const parsed = new URL(/^quickconnect:\/\//i.test(u) ? 'https://' + u.replace(/^quickconnect:\/\//i, '') : (/^https?:\/\//i.test(u) ? u : 'https://' + u));
      user = decodeURIComponent(parsed.username || ''); pass = decodeURIComponent(parsed.password || '');
    } catch {}
    return { proto: 'quickconnect', host: u, port: '', user, pass, path: '' };
  }
  const m = /^(smb|ftp|ftps|sftp|https?):\/\/(?:([^:@/]+)(?::([^@/]*))?@)?([^/:]+)(?::(\d+))?(\/.*)?$/i.exec(u);
  if (!m) return null;
  let proto = m[1].toLowerCase();
  let path = m[6] || '/';
  try { path = decodeURIComponent(path); } catch {}
  if (proto === 'smb') return { proto, host: m[4], port: '', user: decodeURIComponent(m[2] || ''), pass: decodeURIComponent(m[3] || ''), path };
  return { proto, host: m[4], port: m[5] || '', user: decodeURIComponent(m[2] || ''), pass: decodeURIComponent(m[3] || ''), path };
}
$('nasOpenBtn').onclick = async () => {
  const url = $('nasUrl').value.trim();
  if (!url) return toast('NAS 주소를 입력하세요.');
  await saveSettings({ nasUrl: stripUrlUserinfo(url) });
  const cfg = parseNasAddress(url);
  if (!cfg) return toast('주소 형식을 확인해 주세요. (smb:// · https:// · ftp:// · sftp:// · QuickConnect 링크)');
  if (cfg.proto !== 'quickconnect' && /\.(mkv|mp4|avi|mov|wmv|ts|m4v|webm|mp3|flac|wav|m4a|aac|ogg|opus)$/i.test(cfg.path)) {
    if (cfg.proto === 'smb') { play('\\\\' + cfg.host + cfg.path.replace(/\//g, '\\')); return; }
    play(url); return;
  }
  await nasBrowse(cfg);
};
$('nasExampleBtn').onclick = () => { $('nasUrl').value = 'smb://192.168.0.10/video/movie.mkv'; toast('SMB/WebDAV/FTP/SFTP 주소나 QuickConnect 링크를 넣어주세요.'); };
/* v1.6.5 번역 모델 10종: 모델별 개인 API 키를 따로 저장한다.
   Whisper만 무료(모델 다운로드), 나머지는 유료 개인 키. Papago는 ID+Secret. */
const AI_MODELS = {
  'muse-ember': { label: 'Muse Ember 1.1 실시간', keyLabel: '개인 Meta Model API 키', hint: '유료예요. Meta 개발자 사이트에서 발급받은 개인 키를 넣으면 즉시 적용돼요.' },
  'muse-spark': { label: 'Muse Spark 1.3 고품질', keyLabel: '개인 Meta Model API 키', hint: '유료예요. Ember와 같은 Meta Model API 키를 써요.' },
  'whisper': { label: 'Whisper', free: true, hint: '무료예요. 아래 Whisper 다운로드로 엔진+모델을 받으면 현재 영상의 음성으로 자막을 만들어요.' },
  'papago': { label: '네이버 Papago', keyLabel: 'Papago Client ID', key2: true, hint: '유료예요. 네이버 클라우드 Papago API의 Client ID와 Client Secret이 둘 다 필요해요.' },
  'deepl': { label: 'DeepL', keyLabel: 'DeepL API 키', hint: '유료예요. DeepL 계정의 인증 키를 넣어주세요. 무료 플랜 키(:fx)도 돼요.' },
  'gpt': { label: 'GPT', keyLabel: 'OpenAI API 키', hint: '유료예요. OpenAI 개인 API 키를 넣어주세요.' },
  'claude': { label: 'Claude', keyLabel: 'Anthropic API 키', hint: '유료예요. Anthropic 개인 API 키를 넣어주세요.' },
  'gemini': { label: 'Gemini', keyLabel: 'Google AI API 키', hint: '유료예요. Google AI Studio에서 발급받은 키를 넣어주세요.' },
  'grok': { label: 'Grok', keyLabel: 'xAI API 키', hint: '유료예요. xAI 개인 API 키를 넣어주세요.' },
  'zhipu': { label: 'Zhipu (GLM)', keyLabel: 'Zhipu API 키', hint: 'Zhipu 개인 API 키를 넣어주세요. GLM-4-Flash 모델로 번역해요.' }
};
function normalizeAiModel(v) {
  if (v === 'muse-ember-1.1') return 'muse-ember';
  if (v === 'muse-spark-1.3') return 'muse-spark';
  return AI_MODELS[v] ? v : 'muse-ember';
}
function aiModelId() { return normalizeAiModel(($('aiModel') && $('aiModel').value) || state.settings.aiModel); }
function aiKeys() { return (state.settings && state.settings.apiKeys) || {}; }
function aiKeyFor(model) {
  const keys = aiKeys();
  if (keys[model]) return keys[model];
  if ((model === 'muse-ember' || model === 'muse-spark') && state.settings.apiKey) return state.settings.apiKey;
  if (model === 'muse-spark' && keys['muse-ember']) return keys['muse-ember'];
  if (model === 'muse-ember' && keys['muse-spark']) return keys['muse-spark'];
  return '';
}
function syncAiControls() {
  const sel = $('aiModel'); if (!sel) return;
  const model = normalizeAiModel(state.settings.aiModel || sel.value);
  sel.value = model;
  const meta = AI_MODELS[model];
  $('apiKeyLabel').hidden = !!meta.free;
  $('apiKeyLabel').firstChild.textContent = meta.keyLabel || '개인 API 키';
  $('apiKey').value = aiKeyFor(model);
  $('apiKey2Label').hidden = !meta.key2;
  $('apiKey2').value = aiKeys().papagoSecret || '';
  $('aiKeyHint').textContent = meta.hint || '';
  $('aiTranslateBtn').textContent = meta.free ? 'Whisper 자막 생성' : 'AI 한국어 번역';
  loadAiContext(); syncAiContextControls();
}
function saveAiKeys(patch) {
  const keys = { ...aiKeys(), ...patch };
  const extra = { apiKeys: keys };
  if (patch['muse-ember'] != null || patch['muse-spark'] != null) extra.apiKey = patch['muse-ember'] ?? patch['muse-spark'];
  return saveSettings(extra);
}
$('apiKey').onchange = (e) => { const m = aiModelId(); if (!AI_MODELS[m].free) saveAiKeys({ [m]: e.target.value.trim() }); };
$('apiKey2').onchange = (e) => saveAiKeys({ papagoSecret: e.target.value.trim() });
/* v1.8.3 맥락 번역: 작품 정보는 재생 파일 경로 키잉으로 저장한다(전역 설정에 본문 저장 금지).
   LLM 계열만 맥락 적용, Papago·DeepL은 칸 비활성+안내(제외 규칙은 메인에서 적용). */
function isLlmModelId(m) { return ['muse-ember', 'muse-spark', 'gpt', 'claude', 'gemini', 'grok', 'zhipu'].includes(m); }
function zhipuEndpointVal() { return state.settings.zhipuEndpoint === 'intl' ? 'intl' : 'cn'; }
function aiContextKey() { return state.current ? 'aiContext:' + state.current : ''; }
const AI_CTX_FIELDS = [['aiCtxTitle', 'title'], ['aiCtxGenre', 'genre'], ['aiCtxSynopsis', 'synopsis'], ['aiCtxCharacters', 'characters'], ['aiCtxGlossary', 'glossary'], ['aiCtxRules', 'rules']];
function collectAiContext() {
  const c = {};
  for (const [id, key] of AI_CTX_FIELDS) { const el = $(id); if (el && el.value.trim()) c[key] = el.value.trim(); }
  return c;
}
function collectAiOptions() { const el = $('aiTranslateLyricsChk'); return { translateLyrics: !el || el.checked }; }
function saveAiContext() {
  const key = aiContextKey(); if (!key) return;
  const c = collectAiContext();
  if (Object.keys(c).length) store.set(key, c); else { try { localStorage.removeItem('toda-' + key); } catch {} }
}
function loadAiContext() {
  const key = aiContextKey();
  const c = key ? (store.get(key, {}) || {}) : {};
  for (const [id, k] of AI_CTX_FIELDS) { const el = $(id); if (el) el.value = c[k] || ''; }
}
function syncAiContextControls() {
  const model = aiModelId(); const llm = isLlmModelId(model);
  const det = $('aiContextDetails'); if (!det) return;
  det.querySelectorAll('input, textarea, button').forEach((el) => { el.disabled = !llm; });
  const hint = $('aiContextHint');
  if (hint) hint.textContent = llm
    ? '장르·줄거리·등장인물·용어를 알려주면 LLM 번역이 맥락에 맞게 번역해요. 작품 정보는 재생 파일별로 저장돼요.'
    : '작품 정보(맥락)는 LLM 모델(Muse·GPT·Claude·Gemini·Grok·Zhipu)에서만 적용돼요. 지금 모델은 효과음·한국어 줄 제외 규칙만 적용해요.';
  const ze = $('zhipuEndpointLabel'); if (ze) ze.hidden = model !== 'zhipu';
  const zs = $('zhipuEndpoint'); if (zs) zs.value = zhipuEndpointVal();
  const tk = $('tmdbKey'); if (tk && document.activeElement !== tk) tk.value = state.settings.tmdbKey || '';
  const lc = $('aiTranslateLyricsChk'); if (lc) lc.checked = state.settings.aiTranslateLyrics !== false;
}
function syncAiCancelBtn() { const b = $('aiTranslateCancelBtn'); if (b) b.hidden = !aiTranslateBusy; }
for (const [id] of AI_CTX_FIELDS) { const el = $(id); if (el) el.onchange = saveAiContext; }
if ($('zhipuEndpoint')) $('zhipuEndpoint').onchange = (e) => saveSettings({ zhipuEndpoint: e.target.value === 'intl' ? 'intl' : 'cn' });
if ($('tmdbKey')) $('tmdbKey').onchange = (e) => saveSettings({ tmdbKey: e.target.value.trim() });
if ($('aiTranslateLyricsChk')) $('aiTranslateLyricsChk').onchange = (e) => saveSettings({ aiTranslateLyrics: !!e.target.checked });
if ($('aiTranslateCancelBtn')) $('aiTranslateCancelBtn').onclick = async () => {
  if (window.toda && window.toda.cancelTranslate) await window.toda.cancelTranslate().catch(() => {});
  const st = $('aiStatus'); if (st) st.textContent = '번역 중단 중…';
};
if ($('tmdbFillBtn')) $('tmdbFillBtn').onclick = async () => {
  const st = $('tmdbStatus');
  const fileName = state.current ? baseName(state.current) : '';
  if (!fileName) { if (st) st.textContent = '먼저 영상을 재생하면 파일명으로 작품을 찾아 채워요. 직접 입력해도 돼요.'; return; }
  const key = ($('tmdbKey').value || '').trim() || state.settings.tmdbKey || '';
  if (!key) { if (st) st.textContent = 'TMDB 개인 키를 입력하면 자동으로 채울 수 있어요. 키 없이 직접 입력해도 돼요.'; return; }
  saveSettings({ tmdbKey: key });
  if (st) st.textContent = 'TMDB에서 작품 정보를 찾는 중…';
  const r = window.toda && window.toda.tmdbFill ? await window.toda.tmdbFill({ tmdbKey: key, fileName }).catch((e) => ({ ok: false, error: String(e && e.message || e) })) : { ok: false, error: '자동 채움을 쓸 수 없어요.' };
  if (!r || !r.ok) { if (st) st.textContent = (r && r.error) || '자동 채움에 실패했어요. 직접 입력해 주세요.'; return; }
  const set = (id, v) => { const el = $(id); if (el && v) el.value = v; };
  set('aiCtxTitle', r.title); set('aiCtxGenre', r.genre); set('aiCtxSynopsis', r.synopsis); set('aiCtxCharacters', r.characters);
  saveAiContext();
  if (st) st.textContent = '채웠어요: ' + r.title + (r.year ? ' (' + r.year + ')' : '') + ' — 맞는지 확인하고 필요하면 고치세요.';
};

/* v1.6.7 저장 위치 개별 설정: Whisper/AI/OpenSubtitles 각자 폴더 선택·기본 위치 */
function renderSaveDirs(saveDirs, st) {
  const dirs = saveDirs || (st && st.saveDirs) || {};
  const fallback = (st && st.userData) || '';
  const wp = $('whisperSavePath');
  if (wp) wp.textContent = '생성 자막 저장 위치: ' + ((st && st.subtitleFile) || ((dirs.whisper || fallback) + '\\whisper-subtitle.srt')) + ' · 엔진·모델 폴더: ' + ((st && st.dir) || '');
  const ap = $('aiSavePath');
  if (ap) ap.textContent = 'AI 번역 자막 저장 위치: ' + (dirs.ai || fallback || '확인 중…');
  const op = $('opensubSavePath');
  if (op) op.textContent = 'OpenSubtitles 자막 저장 위치: ' + (dirs.opensub || fallback || '확인 중…');
}
const SAVE_DIR_SETTING = { whisper: 'whisperSaveDir', ai: 'aiSaveDir', opensub: 'opensubSaveDir' };
document.querySelectorAll('[data-save-kind]').forEach((btn) => {
  btn.onclick = async () => {
    const kind = btn.dataset.saveKind;
    if (!window.toda || !window.toda.pickSaveFolder) return toast('저장 폴더를 바꿀 수 없어요.');
    const r = await window.toda.pickSaveFolder(kind).catch((e) => ({ ok: false, error: String(e && e.message || e) }));
    if (r && r.ok) {
      state.settings[SAVE_DIR_SETTING[kind]] = r.dir;
      renderSaveDirs(r.saveDirs); refreshWhisperStatus();
      toast('저장 위치를 바꿨어요: ' + r.dir);
    } else if (r && r.canceled) toast('저장 폴더 선택을 취소했어요.');
    else toast('저장 위치 변경 실패: ' + ((r && r.error) || '원인을 확인해 주세요.'));
  };
});
document.querySelectorAll('[data-save-reset]').forEach((btn) => {
  btn.onclick = async () => {
    const kind = btn.dataset.saveReset;
    if (!window.toda || !window.toda.resetSaveFolder) return toast('저장 위치를 되돌릴 수 없어요.');
    const r = await window.toda.resetSaveFolder(kind).catch((e) => ({ ok: false, error: String(e && e.message || e) }));
    if (r && r.ok) {
      state.settings[SAVE_DIR_SETTING[kind]] = '';
      renderSaveDirs(r.saveDirs); refreshWhisperStatus();
      toast('기본 저장 위치로 되돌렸어요: ' + r.dir);
    } else toast('저장 위치 변경 실패: ' + ((r && r.error) || '원인을 확인해 주세요.'));
  };
});
async function refreshWhisperStatus() {
  if (!window.toda || !window.toda.whisperStatus) return null;
  const st = await window.toda.whisperStatus().catch(() => null);
  if (!st) return null;
  $('whisperEngineStatus').textContent = st.engine ? '엔진: 준비됨' : '엔진: 없음 — 다운로드해 주세요';
  $('whisperEngineStatus').title = st.engine || '';
  $('whisperModelStatus').textContent = st.model ? '모델: ' + st.modelName + ' 준비됨 (' + Math.round((st.modelSize || 0) / 1048576) + 'MB)' : '모델: 없음 — 다운로드해 주세요';
  $('whisperModelStatus').title = st.model || '';
  renderSaveDirs(st.saveDirs, st);
  return st;
}
if (window.toda && window.toda.onWhisperProgress) window.toda.onWhisperProgress((d) => { if (d && d.message) $('whisperStatus').textContent = d.message; });
async function whisperDownloadRun(force) {
  const btns = [$('whisperDownloadBtn'), $('whisperForceBtn')]; btns.forEach((b) => { if (b) b.disabled = true; });
  $('whisperStatus').textContent = force ? '기존 Whisper 엔진·모델을 지우고 강제 다시 받는 중…' : 'Whisper 다운로드 시작…';
  const r = window.toda && window.toda.whisperDownload ? await window.toda.whisperDownload(force).catch((e) => ({ ok: false, error: String(e && e.message || e) })) : { ok: false, error: '다운로드를 쓸 수 없어요.' };
  btns.forEach((b) => { if (b) b.disabled = false; });
  await refreshWhisperStatus();
  $('whisperStatus').textContent = r && r.ok ? 'Whisper 엔진과 모델이 준비됐어요. 영상을 재생하고 Whisper 상태·생성을 누르세요.' : '다운로드 실패: ' + ((r && r.error) || '원인을 확인해 주세요.');
  toast($('whisperStatus').textContent);
}
$('whisperDownloadBtn').onclick = () => whisperDownloadRun(false);
$('whisperForceBtn').onclick = () => whisperDownloadRun(true);
$('aiTranslateBtn').onclick = async () => {
  if (aiTranslateBusy) { $('aiStatus').textContent = '이미 번역이 진행 중이에요. 중단하거나 끝난 뒤 다시 눌러주세요.'; return; }
  const model = aiModelId(); const meta = AI_MODELS[model];
  if (meta.free) {
    if (!state.current) { $('aiStatus').textContent = 'Whisper는 재생 중인 영상의 음성으로 자막을 만들어요. 먼저 영상을 재생해 주세요.'; return; }
    runWhisper(state.current); return;
  }
  const apiKey = $('apiKey').value.trim() || aiKeyFor(model);
  const apiKey2 = $('apiKey2').value.trim() || aiKeys().papagoSecret || '';
  if (!apiKey) { $('aiStatus').textContent = meta.label + ' 개인 API 키를 입력해 주세요. ' + meta.hint; toast(meta.label + ' API 키가 필요해요.'); return; }
  if (meta.key2 && !apiKey2) { $('aiStatus').textContent = 'Papago Client Secret도 입력해 주세요.'; return; }
  const f = $('aiSubtitleFile').files[0];
  let text = '';
  if (f) text = await f.text();
  else if (state.lyrics && state.lyrics.length) text = cuesToSrt(state.lyrics);
  else { $('aiStatus').textContent = '번역할 자막 파일을 선택하거나, 자막이 있는 영상을 재생해 주세요.'; return; }
  $('aiStatus').textContent = meta.label + ' 번역 중이에요… 0%';
  const win = subProgressWindow('AI 한국어 번역 중', meta.label + '로 자막을 번역하고 있어요. 0%', 'ai');
  aiTranslateBusy = true; syncAiCancelBtn();
  const r = await window.toda.translateSubtitle({ text, model, apiKey, apiKey2,
    context: collectAiContext(), options: collectAiOptions(), zhipuEndpoint: zhipuEndpointVal(), currentFile: state.current || '' })
    .catch((e) => ({ ok: false, error: String(e && e.message || e) }));
  aiTranslateBusy = false; syncAiCancelBtn();
  if (r && r.ok && r.text) {
    const cues = parseSrtCues(r.text);
    if (cues.length && state.current) { state.lyrics = cues; renderLyricsWindow._sig = null; refreshCue(); }
    $('aiStatus').textContent = '한국어 자막 ' + cues.length + '줄을 만들어 현재 영상에 연결했어요. 100%' + (r.warning ? ' ' + r.warning : '') + (r.file ? ' 저장 위치: ' + r.file : '');
    if (win.isConnected) showSubWindow('AI 한국어 번역 완성', '자막 ' + cues.length + '줄을 연결했어요. 100%' + (r.warning ? ' ' + esc(r.warning) : '') + (r.file ? '<br><span class="save-line">저장 위치: ' + esc(r.file) + '</span>' : ''), [{ id: 'ok', label: '확인' }]);
  } else if (r && r.cancelled) {
    $('aiStatus').textContent = r.error;
    if (win.isConnected) showSubWindow('AI 번역 중단', esc(r.error), [{ id: 'ok', label: '확인' }]);
  } else {
    $('aiStatus').textContent = '실패: ' + ((r && r.error) || '응답을 자막으로 읽지 못했어요.');
    if (win.isConnected) showSubWindow('AI 번역 실패', esc((r && r.error) || '응답을 자막으로 읽지 못했어요.'), [{ id: 'ok', label: '확인' }]);
  }
};
$('syncFixBtn').onclick = () => runSubtitleSyncFix();
$('whisperBtn').onclick = async () => {
  const st = await refreshWhisperStatus();
  if (!st) { $('whisperStatus').textContent = 'Whisper 상태를 확인할 수 없어요.'; return; }
  if (st.engine && st.model && state.current) { $('whisperStatus').textContent = 'Whisper 자막 생성 중이에요…'; runWhisper(state.current); }
  else if (st.engine && st.model) $('whisperStatus').textContent = 'Whisper 엔진과 모델이 준비됐어요. 영상을 재생하면 생성해요.';
  else $('whisperStatus').textContent = 'Whisper ' + (!st.engine && !st.model ? '엔진과 모델이' : !st.engine ? '엔진이' : '모델이') + ' 없어요. 위 다운로드 버튼을 눌러주세요.';
};
/* v1.6.5 OpenSubtitles: 검색어+조회 → 가운데 팝업 목록 → 이름 확인 후
   누르면 다운로드해서 현재 영상 자막으로 적용한다. */
function closeOpensub() { const m = $('opensubModal'); if (m) m.hidden = true; }
function opensubStatus(t) { const el = $('opensubStatus'); if (el) el.textContent = t || ''; }
$('opensubKey').onchange = (e) => saveSettings({ opensubKey: e.target.value.trim() });
$('opensubSearchBtn').onclick = async () => {
  let q = $('searchQuery').value.trim();
  if (!q && state.current) {
    q = baseName(state.current).replace(/\.[^.]+$/, '').replace(/[._]+/g, ' ').trim();
    $('searchQuery').value = q;
  }
  const apiKey = $('opensubKey').value.trim() || state.settings.opensubKey || '';
  const modal = $('opensubModal'); modal.hidden = false; setSearchTab('subtitle');
  $('opensubModalQuery').textContent = q ? '"' + q + '" 검색 결과' : '';
  $('opensubList').innerHTML = '<p class="nas-browse-empty">조회 중이에요…</p>';
  opensubStatus('');
  if (!apiKey) {
    $('opensubList').innerHTML = '<p class="nas-browse-empty">OpenSubtitles API 키가 필요해요.<br>opensubtitles.com/consumers에서 무료로 발급받아 설정에 입력해 주세요.</p>';
    return;
  }
  const r = window.toda && window.toda.opensubSearch ? await window.toda.opensubSearch({ query: q, apiKey }).catch((e) => ({ ok: false, error: String(e && e.message || e) })) : { ok: false, error: '조회를 쓸 수 없어요.' };
  const list = $('opensubList'); list.innerHTML = '';
  if (!r || !r.ok) { list.innerHTML = '<p class="nas-browse-empty">조회 실패: ' + esc((r && r.error) || '원인을 확인해 주세요.') + '</p>'; return; }
  if (!r.items.length) { list.innerHTML = '<p class="nas-browse-empty">검색 결과가 없어요. 제목을 바꿔 조회해 보세요.</p>'; return; }
  r.items.slice(0, 50).forEach((it) => {
    const row = document.createElement('div'); row.className = 'nas-browse-row';
    const b = document.createElement('button'); b.className = 'nas-browse-item opensub-item';
    const lang = it.language === 'ko' ? '한국어' : it.language === 'en' ? '영어' : (it.language || '');
    b.innerHTML = '<span class="opensub-name">' + esc(it.fileName) + '</span><span class="opensub-meta">' + esc([lang, it.feature, it.downloads ? '다운로드 ' + it.downloads : ''].filter(Boolean).join(' · ')) + '</span>';
    b.title = it.fileName + ' — 눌러서 다운로드·적용';
    b.onclick = async () => {
      b.disabled = true; opensubStatus('다운로드 중: ' + it.fileName);
      const d = await window.toda.opensubDownload({ fileId: it.fileId, apiKey, fileName: it.fileName }).catch((e) => ({ ok: false, error: String(e && e.message || e) }));
      b.disabled = false;
      if (!d || !d.ok) { opensubStatus('다운로드 실패: ' + ((d && d.error) || '원인을 확인해 주세요.')); return; }
      const cues = parseSrtCues(d.text);
      if (cues.length && state.current) {
        state.lyrics = cues; renderLyricsWindow._sig = null; refreshCue();
        toast('자막 ' + cues.length + '줄 적용: ' + d.fileName);
      } else toast('자막 다운로드 완료: ' + d.fileName + (state.current ? '' : ' (영상을 재생하면 적용돼요)'));
      $('opensubHint').textContent = '받았어요: ' + d.fileName + (d.remaining != null ? ' · 오늘 남은 다운로드 ' + d.remaining + '회' : '');
      const op2 = $('opensubSavePath'); if (op2 && d.file) op2.textContent = 'OpenSubtitles 자막 저장 위치: ' + d.file;
      opensubStatus('받았어요 — 저장 위치: ' + (d.file || d.fileName));
      closeOpensub();
    };
    row.appendChild(b); list.appendChild(row);
  });
  opensubStatus(r.items.length + '개 찾았어요 — 이름을 확인하고 누르면 받아서 현재 영상에 적용해요');
};
if ($('opensubClose')) $('opensubClose').onclick = closeOpensub;
if ($('opensubModal')) $('opensubModal').addEventListener('click', (e) => { if (e.target === $('opensubModal')) closeOpensub(); });
/* 토렌트 서치 탭: OpenSubtitles 팝업 안에 자막/토렌트 탭.
   결과 클릭=마그넷 기본 앱으로 열기, 마그넷 복사=PikPak 붙여넣기용. */
function setSearchTab(tab) {
  const isTorrent = tab === 'torrent';
  $('tabSubtitle').classList.toggle('active', !isTorrent);
  $('tabTorrent').classList.toggle('active', isTorrent);
  $('torrentSearchRow').hidden = !isTorrent;
  $('opensubModalTitle').textContent = isTorrent ? '토렌트 서치' : 'OpenSubtitles 자막 검색';
}
$('tabSubtitle').onclick = () => { setSearchTab('subtitle'); $('opensubSearchBtn').click(); };
$('tabTorrent').onclick = () => {
  setSearchTab('torrent');
  if (!$('torrentQuery').value.trim()) $('torrentQuery').value = $('searchQuery').value.trim();
  runTorrentSearch();
};
async function runTorrentSearch() {
  let q = $('torrentQuery').value.trim();
  if (!q && state.current) { q = baseName(state.current).replace(/\.[^.]+$/, '').replace(/[._]+/g, ' ').trim(); $('torrentQuery').value = q; }
  const modal = $('opensubModal'); modal.hidden = false; setSearchTab('torrent');
  $('opensubModalQuery').textContent = q ? '"' + q + '" 토렌트 검색 결과' : '';
  const list = $('opensubList');
  list.innerHTML = '<p class="nas-browse-empty">토렌트 조회 중이에요… (인덱서 여러 곳을 동시에 봐요)</p>';
  opensubStatus('');
  const r = window.toda && window.toda.torrentSearch
    ? await window.toda.torrentSearch({ query: q }).catch((e) => ({ ok: false, error: String(e && e.message || e) }))
    : { ok: false, error: '토렌트 조회를 쓸 수 없어요.' };
  list.innerHTML = '';
  if (!r || !r.ok) { list.innerHTML = '<p class="nas-browse-empty">조회 실패: ' + esc((r && r.error) || '원인을 확인해 주세요.') + '</p>'; return; }
  if (!r.items.length) { list.innerHTML = '<p class="nas-browse-empty">검색 결과가 없어요. 제목을 바꿔 조회해 보세요.</p>'; }
  r.items.forEach((it) => {
    const row = document.createElement('div'); row.className = 'nas-browse-row';
    const b = document.createElement('button'); b.className = 'nas-browse-item opensub-item';
    b.innerHTML = '<span class="opensub-name">' + esc(it.name) + '</span><span class="opensub-meta">' +
      esc([it.site, it.size, it.seeds ? '시드 ' + it.seeds : '', it.peers ? '피어 ' + it.peers : '', it.date].filter(Boolean).join(' · ')) + '</span>';
    b.title = it.name + ' — 클릭하면 마그넷 기본 앱으로 열어요';
    b.onclick = async () => {
      b.disabled = true; opensubStatus('마그넷 기본 앱으로 여는 중: ' + it.name);
      const d = await window.toda.openMagnet({ magnet: it.magnet || it.torrent || '' })
        .catch((e) => ({ ok: false, error: String(e && e.message || e) }));
      b.disabled = false;
      if (d && d.ok) { opensubStatus('마그넷을 기본 앱으로 열었어요: ' + it.name); toast('마그넷을 열었어요'); }
      else opensubStatus('마그넷 열기 실패: ' + ((d && d.error) || '원인을 확인해 주세요.'));
    };
    const cp = document.createElement('button'); cp.className = 'file-download magnet-copy'; cp.textContent = it.magnet ? '마그넷 복사' : '링크 복사';
    cp.title = it.magnet ? '마그넷 복사 — PikPak에 붙여넣기' : '토렌트 링크 복사';
    cp.onclick = async (e) => {
      e.stopPropagation();
      try { await navigator.clipboard.writeText(it.magnet || it.torrent || ''); } catch {}
      opensubStatus(it.magnet ? '마그넷 복사했어요 — PikPak 클라우드 다운로드에 붙여넣으세요' : '토렌트 링크를 복사했어요');
      toast(it.magnet ? '마그넷 복사 완료 · PikPak에 붙여넣기' : '링크 복사 완료');
    };
    row.appendChild(b); row.appendChild(cp); list.appendChild(row);
  });
  opensubStatus(r.items.length + '개 찾았어요 (인덱서 ' + (r.indexerCount || 36) + '곳 조회) — 클릭=마그넷 기본 앱 · 마그넷 복사=PikPak' + (r.failed && r.failed.length ? ' · 응답 없는 인덱서: ' + r.failed.join(', ') : ''));
}
$('torrentSearchBtn').onclick = runTorrentSearch;
$('torrentQuery').addEventListener('keydown', (e) => { if (e.key === 'Enter') runTorrentSearch(); });
$('torrentSearchSideBtn').onclick = () => { $('torrentQuery').value = $('searchQuery').value.trim(); runTorrentSearch(); };

$('logExportBtn').onclick = async () => {
  const r = window.toda && window.toda.exportLog ? await window.toda.exportLog().catch((e) => ({ ok: false, error: String(e && e.message || e) })) : { ok: false, error: '내보내기를 쓸 수 없어요.' };
  if (r && r.ok) { $('logExportStatus').textContent = '로그를 내보냈어요: ' + r.file; toast('로그 내보내기 완료'); }
  else if (r && r.canceled) $('logExportStatus').textContent = '로그 내보내기를 취소했어요.';
  else $('logExportStatus').textContent = '로그 내보내기 실패: ' + ((r && r.error) || '원인을 확인해 주세요.');
};
$('inviteBtn').onclick = async () => { try { if (navigator.clipboard) await navigator.clipboard.writeText('9URTOM'); } catch {} toast('Muse 초대코드 9URTOM을 복사했어요. 가입 후 48시간 안에 설정에서 등록하세요.'); };

/* ============ 휠 볼륨 / 드래그&드롭 / 키보드 (이슈 2) ============ */
document.addEventListener('wheel', (e) => { if (locked) return; if (e.target.closest && e.target.closest('#stage')) setVolume((state.settings.volume ?? 80) + (e.deltaY < 0 ? 2 : -2)); }, { passive: true });
window.addEventListener('resize', scheduleBounds);
document.addEventListener('dragover', (e) => e.preventDefault());
/* v1.4.7 [패치 4-1] 드래그&드롭 — 폴더 드롭은 목록만 채우고 자동 재생하지 않는다.
   목록 항목을 직접 클릭할 때만 재생이 시작된다(폴더 열기 대화상자·음원 폴더와 동일 규칙).
   파일 드롭은 사용자의 명시적 재생 요청이므로 목록을 채우고 첫 항목을 재생한다. */
document.addEventListener('drop', async (e) => {
  e.preventDefault();
  const files = Array.from(e.dataTransfer.files || []);
  if (!files.length) return;
  const paths = files.map((f) => (window.toda && window.toda.pathForFile ? window.toda.pathForFile(f) : '') || f.path || '').filter(Boolean);
  if (!paths.length) return;
  let hasDir = false; const dirs = [], plain = [];
  for (const p of paths) {
    const isDir = window.toda && window.toda.isDir ? await window.toda.isDir(p) : false;
    if (isDir) { hasDir = true; dirs.push(p); } else plain.push(p);
  }
  if (hasDir) {
    let scanned = [];
    for (const d of dirs) { if (window.toda && window.toda.scanFolder) scanned = scanned.concat(await window.toda.scanFolder(d)); }
    const list = scanned.concat(plain);
    if (!list.length) return toast('드롭한 폴더에 음원·영상이 없어요.');
    renderList(list, '재생 리스트');
    toast('폴더 항목 ' + list.length + '개 — 목록에서 눌러 재생');
    return;
  }
  renderList(paths, '열어둔 파일');
  play(playlist[0]);
});
document.addEventListener('keydown', (e) => {
  if (e.target.closest && e.target.closest('input,select,textarea,[contenteditable]')) return;
  if (e.key === 'Escape') {
    if ($('opensubModal') && !$('opensubModal').hidden) { closeOpensub(); e.preventDefault(); return; }
    if ($('mornyeModal') && !$('mornyeModal').hidden) { closeMornyeModal(); e.preventDefault(); return; }
    if ($('nasBrowseModal') && !$('nasBrowseModal').hidden) { closeNasBrowse(); e.preventDefault(); return; }
    if (activePopup) { closePopup(); e.preventDefault(); return; }
    if (!$('drawer').hidden) { $('drawer').hidden = true; e.preventDefault(); return; }
    if (state.fs) { setFullscreen(false); e.preventDefault(); }
    return;
  }
  switch (e.code) {
    case 'Space': e.preventDefault(); $('playBtn').click(); break;
    case 'ArrowLeft': e.preventDefault(); seekBy(-10); break;
    case 'ArrowRight': e.preventDefault(); seekBy(10); break;
    case 'KeyM': setMuted(!state.muted); break;
    case 'ArrowUp': e.preventDefault(); setVolume((state.settings.volume ?? 80) + 2); toast('볼륨 ' + state.settings.volume + '%'); break;
    case 'ArrowDown': e.preventDefault(); setVolume((state.settings.volume ?? 80) - 2); toast('볼륨 ' + state.settings.volume + '%'); break;
    case 'KeyF': case 'F11': e.preventDefault(); setFullscreen(!state.fs); break;
    case 'BracketLeft': setSpeed((state.settings.speed || 1) * 0.9); break;
    case 'BracketRight': setSpeed((state.settings.speed || 1) * 1.1); break;
    case 'KeyZ': if (window.toda) window.toda.command('add', 'audio-delay', -0.1); toast('오디오 싱크 -0.1초'); break;
    case 'KeyX': if (window.toda) window.toda.command('add', 'audio-delay', 0.1); toast('오디오 싱크 +0.1초'); break;
  }
});

init();

$('nasCancel').onclick = () => { $('nasModal').hidden = true; };
if ($('nasBrowseClose')) $('nasBrowseClose').onclick = closeNasBrowse;
if ($('nasBrowseBack')) $('nasBrowseBack').onclick = () => { const prev = nasPopup.history.pop() || nasParentCfg(nasPopup.cfg); if (prev) nasBrowse(prev, true); };
if ($('nasBrowseMore')) $('nasBrowseMore').onclick = () => { nasPopup.shown += 200; renderNasPopup(); };
if ($('nasBrowseSearch')) $('nasBrowseSearch').oninput = (e) => { nasPopup.filter = e.target.value; nasPopup.shown = 200; renderNasPopup(); };
if ($('nasBrowseModal')) $('nasBrowseModal').addEventListener('click', (e) => { if (e.target === $('nasBrowseModal')) closeNasBrowse(); });
// v1.4.8지푸 [수정2] nasConnect 본체는 상단 NAS 섹션의 nasBrowse 경로로 교체됨(중복 바인딩 제거)

function renderNasServers() {
  const _list = nasServersGet();
  const _el = $('nasServersSettings');
  if (_el) {
    _el.innerHTML = _list.length ? _list.map((sv, i) => '<details><summary>' + esc(sv.name || sv.host) + ' · ' + esc(String(sv.proto || '').toUpperCase()) + '</summary><div>' + esc(sv.host) + (sv.port ? ':' + esc(sv.port) : '') + esc(sv.path || '') + '</div><div class="nas-item-actions"><button data-nas-settings-connect="' + i + '">연결·탐색</button><button data-nas-settings-del="' + i + '">삭제</button></div></details>').join('') : '<p>저장된 NAS 서버가 없어요.</p>';
    _el.querySelectorAll('[data-nas-settings-connect]').forEach((b) => b.onclick = async () => {
      const sv = nasServersGet()[Number(b.dataset.nasSettingsConnect)];
      if (sv) await nasBrowse({ proto: sv.proto, host: sv.host, port: sv.port, user: sv.user, pass: sv.pass, passDecryptFailed: sv.passDecryptFailed, path: sv.path });
    });
    _el.querySelectorAll('[data-nas-settings-del]').forEach((b) => b.onclick = () => {
      const l = nasServersGet(); l.splice(Number(b.dataset.nasSettingsDel), 1); nasServersSet(l); renderNasServers(); renderNasAccordion();
    });
  }
  const list = nasServersGet();
  $('nasServers').innerHTML = list.length ? list.map((sv, i) =>
    '<details><summary>' + esc(sv.name || sv.host) + ' · ' + esc(sv.proto.toUpperCase()) + '</summary>' +
    '<div>' + esc(sv.host) + (sv.port ? ':' + esc(sv.port) : '') + esc(sv.path || '') + '</div>' +
    '<div class="nas-item-actions"><button data-nas-connect="' + i + '">연결</button><button data-nas-del="' + i + '">삭제</button></div></details>').join('')
    : '<p>저장된 NAS 서버가 없어요.</p>';
  document.querySelectorAll('[data-nas-connect]').forEach((b) => b.onclick = async () => {
    const sv = nasServersGet()[Number(b.dataset.nasConnect)];
    if (!sv) return;
    /* v1.4.8지푸 [수정2] 저장된 NAS 서버 '연결'도 신규(파일 1개 URL 직접 재생)이 아니라
       목록→항목 클릭 재생 경로로 통일한다. */
    await nasBrowse({ proto: sv.proto, host: sv.host, port: sv.port, user: sv.user, pass: sv.pass, passDecryptFailed: sv.passDecryptFailed, path: sv.path });
  });
  document.querySelectorAll('[data-nas-del]').forEach((b) => b.onclick = () => {
    const list2 = nasServersGet(); list2.splice(Number(b.dataset.nasDel), 1); nasServersSet(list2); renderNasServers(); renderNasAccordion();
  });
}
const _nasNav = document.querySelector('[data-view="nas"]');
if (_nasNav) _nasNav.addEventListener('click', renderNasServers);

$('nasManageBtn').onclick = () => { renderNasServers(); $('nasModal').hidden = false; };
const _nasToggle = $('nasToggle');
if (_nasToggle) _nasToggle.onclick = () => { const open = $('nasPanel').hidden; if (open) { if (typeof closeSidePanels === 'function') closeSidePanels('nas'); renderNasAccordion(); } setNasPanelOpen(open); };
const _nasAddBtn = $('nasAddBtn');
if (_nasAddBtn) _nasAddBtn.onclick = () => { renderNasServers(); $('nasModal').hidden = false; };
renderNasAccordion();

(function(){ const d=$('drawer'); if(!d) return; const foot=d.querySelector('.drawer-foot'); const wrap=document.createElement('div'); wrap.className='drawer-scroll';
[...d.childNodes].forEach((n)=>{ if(n!==foot) wrap.appendChild(n); }); d.insertBefore(wrap, foot); })();

const THEMES=[['system','시스템'],['black','시네마 네이비'],['oled','OLED'],['cinema-light','시네마 라이트'],['cinema','시네마 다크'],['contrast','고대비']];
function syncThemeBtn(){ const cur=state.settings.theme||'system'; const f=THEMES.find((x)=>x[0]===cur); $('themeVal').textContent=f?f[1]:cur; }
$('themeBtn').onclick=async()=>{ const cur=state.settings.theme||'system'; const i=THEMES.findIndex((x)=>x[0]===cur); const next=THEMES[(i+1)%THEMES.length]; await saveSettings({theme:next[0]}); document.body.dataset.theme=next[0]; if($('theme')) $('theme').value=next[0]; syncThemeBtn(); toast('테마 '+next[1]); };
syncThemeBtn();

/* v1.4.8지푸 [수정3] 시크 드래그 중에는 렌더러 갱신을 잠그고 사용자 미리보기를
   우선한다(드래그 중 timeupdate가 값을 되돌리는 점프·깜빡임 원인 제거).
   이전의 80ms 그라데이션 setInterval은 삭제했다 — updateTime 단일 소스가
   실제 값 변화가 있을 때만 그라데이션을 갱신한다(영상·음원 공통). */
(function () {
  const s = $('seek');
  s.addEventListener('pointerdown', () => { __timebar.dragging = true; });
  const dragEnd = () => { if (!__timebar.dragging) return; __timebar.dragging = false; updateTime(); };
  window.addEventListener('pointerup', dragEnd);
  s.addEventListener('pointercancel', dragEnd);
})();

/* ============ v1.4.4 [패치3] 영상정보(ⓘ) 패널 ============
   기존 ⓘ 버튼은 해상도 문자열을 2.2초 토스트로만 띄웠고(음원이면 '재생 중인 파일이 없어요'로 잘못 안내)
   정보창이 아예 없어 무반응처럼 보였다. 재생/미재생 모두 안내가 나오는 정보 패널로 교체.
   외부 클릭·ESC·재클릭은 기존 팝업 시스템(registerPopup/closePopup)을 그대로 재사용한다. */
function infoAddRow(p, k, v) {
  const r = document.createElement('div'); r.className = 'kv';
  const key = document.createElement('span'); key.className = 'k'; key.textContent = k;
  const val = document.createElement('span'); val.className = 'v'; val.textContent = (v == null || v === '') ? '—' : String(v);
  r.appendChild(key); r.appendChild(val); p.appendChild(r);
  return val;
}
function openInfoPanel() {
  const p = document.createElement('div'); p.className = 'info-panel sub-panel';
  const head = document.createElement('div'); head.className = 'menu-head';
  const t = document.createElement('span'); t.textContent = '영상 정보';
  const x = document.createElement('button'); x.textContent = '✕'; x.title = '닫기 (ESC)';
  x.onclick = () => closePopup();
  head.appendChild(t); head.appendChild(x); p.appendChild(head);
  if (!state.current) {
    const msg = document.createElement('div'); msg.className = 'info-empty'; msg.textContent = '현재 재생 중인 파일이 없습니다';
    const hint = document.createElement('div'); hint.className = 'info-hint'; hint.textContent = '목록이나 파일 열기로 먼저 재생을 시작하세요.';
    p.appendChild(msg); p.appendChild(hint);
  } else {
    const yt = /^youtube:([^|]+)\|?(.*)$/.exec(state.current);
    const isHttp = /^https?:\/\//.test(state.current);
    infoAddRow(p, '제목', (yt && state.ytCurrent && state.ytCurrent.title) || baseName(state.current));
    infoAddRow(p, '출처', yt ? '유튜브 (임베디드 스트림)' : isHttp ? 'URL 스트림' : '로컬 파일');
    if (yt) {
      infoAddRow(p, '영상 ID', yt[1]);
      infoAddRow(p, 'URL', (state.ytCurrent && state.ytCurrent.url) || 'https://www.youtube.com/watch?v=' + yt[1]);
    } else if (isHttp) infoAddRow(p, '주소', state.current);
    else infoAddRow(p, '경로', state.current);
    if (!yt) infoAddRow(p, '해상도', (fallback.videoWidth && fallback.videoHeight) ? fallback.videoWidth + ' × ' + fallback.videoHeight : null);
    infoAddRow(p, '재생시간', fmt(state.realDuration || state.duration || 0));
    infoAddRow(p, '현재 위치', fmt(state.position || 0));
    if (!yt) {
      const vCod = infoAddRow(p, '영상 코덱', '확인 중…');
      const aCod = infoAddRow(p, '오디오 코덱', '확인 중…');
      const fpsEl = infoAddRow(p, '프레임레이트', '확인 중…');
      /* v1.4.8지푸 [수정4] 비트레이트 3종(영상/오디오/총합) 표기 — ffprobe JSON 진단 기준,
         값이 비면 서버가 (총합−반대값)·(크기×8÷길이)로 보충해 빈칸이 남지 않는다. */
      const vbrEl = infoAddRow(p, '영상 비트레이트', '확인 중…');
      const abrEl = infoAddRow(p, '오디오 비트레이트', '확인 중…');
      const tbrEl = infoAddRow(p, '총합 비트레이트', '확인 중…');
      const szEl = infoAddRow(p, '파일 크기', '확인 중…');
      fetch('http://127.0.0.1:47821/probe?file=' + encodeURIComponent(state.current)).then((r) => r.json()).then((d) => {
        if (!p.isConnected) return;                       // 패널이 이미 닫혔으면 갱신하지 않음
        vCod.textContent = (d.video && d.video.codec) ? d.video.codec : '—';
        aCod.textContent = (d.audio && d.audio.codec) ? d.audio.codec + (d.audio.sampleRate ? ' · ' + d.audio.sampleRate + 'Hz' : '') : '—';
        fpsEl.textContent = (d.video && d.video.fps) ? d.video.fps + ' fps' : '—';
        const kb = (v) => v ? v + ' kb/s' : '—';
        vbrEl.textContent = d.video ? kb(d.video.bitrate) : '—';
        abrEl.textContent = d.audio ? kb(d.audio.bitrate) : '—';
        tbrEl.textContent = kb(d.totalBitrate);
        if (d.size) { const mb = d.size / 1048576; szEl.textContent = mb >= 1024 ? (mb / 1024).toFixed(2) + ' GB' : mb.toFixed(1) + ' MB'; }
        else szEl.textContent = '—';
      }).catch(() => { if (p.isConnected) { vCod.textContent = aCod.textContent = fpsEl.textContent = vbrEl.textContent = abrEl.textContent = tbrEl.textContent = szEl.textContent = '—'; } });
    }
  }
  const r = $('infoBtn').getBoundingClientRect();
  showMenuAt(p, r.left, r.top, 'up', $('infoBtn'));
}
$('infoBtn').onclick = () => { if (activePopup && activePopup._owner === $('infoBtn')) return closePopup(); openInfoPanel(); };
/* v1.6.4 스크린샷 즉시: 토스트를 먼저 띄우고 다음 프레임에 캡처한 뒤,
   브라우저 다운로드(2~3초 지연의 원인)를 거치지 않고 메인 프로세스가
   다운로드/ToDaPlayer 폴더에 바로 저장한다. 저장 완료도 토스트로 알린다. */
function shotNow() {
  try {
    if (!fallback.videoWidth || !fallback.videoHeight) { toast('스크린샷할 영상이 없어요.'); return; }
    const at = fmt(state.position || 0);
    toast('스크린샷 찍었어요 · ' + at);
    requestAnimationFrame(() => {
      try {
        const c = document.createElement('canvas');
        c.width = fallback.videoWidth; c.height = fallback.videoHeight;
        c.getContext('2d').drawImage(fallback, 0, 0);
        c.toBlob(async (blob) => {
          if (!blob) { toast('스크린샷 실패'); return; }
          const name = 'toda-shot-' + new Date().toISOString().replace(/[:.]/g, '-') + '.png';
          if (window.toda && window.toda.saveScreenshot) {
            try {
              const buf = await blob.arrayBuffer();
              const r = await window.toda.saveScreenshot(name, new Uint8Array(buf));
              toast(r && r.ok ? '스크린샷 저장했어요 · 다운로드/ToDaPlayer/' + name : '스크린샷 저장 실패');
              return;
            } catch { /* 아래 다운로드 폴백 */ }
          }
          const a = document.createElement('a');
          a.href = URL.createObjectURL(blob); a.download = name; a.click();
          setTimeout(() => URL.revokeObjectURL(a.href), 4000);
        }, 'image/png');
      } catch { toast('스크린샷 실패'); }
    });
  } catch { toast('스크린샷 실패'); }
}
$('shotBtn').onclick=shotNow;
/* v1.4.7 [패치 3-정비] 드로어 쪽 스크린샷 버튼은 컨트롤바 버튼과 id가 중복되어
   바인딩이 죽어 있었다(index.html에서 id를 shotBtn2로 분리) — 동일 동작으로 복구. */
const _shotBtn2 = $('shotBtn2'); if (_shotBtn2) _shotBtn2.onclick = () => shotNow();

$('pipBtn').onclick = async () => {
  /* v1.4.4 [패치2] PiP 시간바 1:1 동기화 — 네이티브 PiP 창의 시간바는 <video> 요소 자체의
     타임라인(버퍼된 끝까지를 총 길이로, ss= 이후 0부터 흐르는 재생 위치)을 그대로 표시해
     본 플레이어(state.position/state.realDuration 기반)와 1~2분대로 어긋났다.
     같은 창·같은 시크바·같은 시간 상태를 쓰는 항상 위 미니 플레이어로 교체해
     단일 소스(single source of truth) 구조로 시간표기를 통일한다. */
  if (activePopup) closePopup();
  if (window.toda && window.toda.setMiniPip) {
    try {
      const on = await window.toda.setMiniPip(!state.miniPip);
      state.miniPip = Boolean(on);
      document.body.classList.toggle('minipip', state.miniPip);
      $('pipBtn').title = state.miniPip ? 'PiP 종료 (미니 플레이어)' : 'PiP';
      toast(state.miniPip ? 'PiP: 미니 플레이어 (본 화면과 같은 시간바)' : 'PiP를 종료했어요.');
      scheduleBounds();
    } catch { toast('PiP를 쓸 수 없어요.'); }
  } else toast('PiP를 쓸 수 없어요.');
};

document.getElementById('stage').addEventListener('click',()=>{if(state.miniPip)$('pipBtn').click();});

document.getElementById('stage').addEventListener('wheel',e=>{if(!state.miniPip)return;e.preventDefault();fallback.volume=Math.max(0,Math.min(1,fallback.volume+(e.deltaY<0?0.05:-0.05)));toast('볼륨 '+Math.round(fallback.volume*100)+'%');},{passive:false});
