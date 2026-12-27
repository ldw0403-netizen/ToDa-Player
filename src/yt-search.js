'use strict';
// YouTube in-app search (0.4.8): collects as many video results as possible.
// - understands both the classic videoRenderer and the newer lockupViewModel result items
// - follows "continuation" tokens (what the page requests while scrolling) with visitorData, retries and a time budget
// - asks for "videos only" (sp filter) so shorts / channels / playlists do not take up result slots
//
// v1.3.3 [패치1] 토렌트다이아 구조 — UA/헤더 통일 + 세션형 점진 수집 API
//   1) YT_USER_AGENT: 실제 데스크톱 Chrome 최신 규격(런타임 Chromium 156와 동일 버전)로 모든 유튜브 요청이 하나의 UA를 쓴다.
//   2) searchFirstPage / fetchNextPage: 첫 배치를 즉시 반환하고, 스크롤 하단 도달 시 continuation을
//      1페이지씩 점진 수집해 기존 리스트 뒤에 병합한다(중복 videoId 제거는 호출자 책임).
//   3) 봇 감지/타임아웃/빈 응답을 구분된 메시지로 던져 '조회 중...' 영구 멈춤이 없게 한다.

const MAX_RESULTS = 400;
const MAX_PAGES = 2; /* v328: continuation 순회 6→2 — 후속 갱신 재조회 최소화(첫페이지는 onPage 즉시 표시) */
const TIME_BUDGET_MS = 3000; /* v328: 8s→3s — 첫 페이지 즉시 표시, 후속 순회 예산 단축(5초 반복 대기 제거) */
const VIDEOS_ONLY_SP = 'EgIQAQ%253D%253D';

/* v1.3.3 [패치1] 유튜브 요청 공용 UA/헤더 — yt-dlp·임베디드 세션도 이 값 하나로 통일한다 */
const YT_USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/156.0.8078.159 Safari/537.36';
const YT_ACCEPT_LANGUAGE = 'ko-KR,ko;q=0.9,en;q=0.7';
function ytRequestHeaders(ua) {
  return { 'User-Agent': ua || YT_USER_AGENT, 'Accept-Language': YT_ACCEPT_LANGUAGE, 'Cookie': 'CONSENT=YES+1; SOCS=CAI' };
}

function ytText(t) {
  if (!t) return '';
  if (typeof t === 'string') return t;
  if (t.simpleText) return String(t.simpleText);
  if (Array.isArray(t.runs)) return t.runs.map(r => r && r.text || '').join('');
  if (t.content) return String(t.content);
  return '';
}

function parseYtInitialData(html) {
  const s = String(html || '');
  const i = s.search(/ytInitialData\s*=\s*\{/);
  if (i < 0) return null;
  const start = s.indexOf('{', i);
  // brace matching that respects strings (the lazy regex used before could cut the JSON early)
  let depth = 0, inStr = false, esc = false;
  for (let p = start; p < s.length; p++) {
    const c = s[p];
    if (inStr) { if (esc) esc = false; else if (c === '\\') esc = true; else if (c === '"') inStr = false; continue; }
    if (c === '"') inStr = true;
    else if (c === '{') depth++;
    else if (c === '}') { depth--; if (depth === 0) { try { return JSON.parse(s.slice(start, p + 1)); } catch { return null; } } }
  }
  return null;
}

function collectVideos(data, out, seen, cap) {
  const before = out.length;
  (function walk(n) {
    if (!n || out.length >= cap) return;
    if (Array.isArray(n)) { for (const x of n) walk(x); return; }
    if (typeof n !== 'object') return;
    const v = n.videoRenderer;
    if (v && v.videoId && !seen.has(v.videoId)) {
      seen.add(v.videoId);
      out.push({ videoId: String(v.videoId), title: ytText(v.title) || 'YouTube 영상' });
    }
    const l = n.lockupViewModel;
    if (l && l.contentId && /VIDEO/i.test(String(l.contentType || '')) && !/PLAYLIST|CHANNEL|SHORT/i.test(String(l.contentType || '')) && !seen.has(l.contentId)) {
      seen.add(l.contentId);
      const meta = l.metadata && l.metadata.lockupMetadataViewModel;
      out.push({ videoId: String(l.contentId), title: ytText(meta && meta.title) || 'YouTube 영상' });
    }
    for (const k of Object.keys(n)) { if (k !== 'videoRenderer' && k !== 'lockupViewModel') walk(n[k]); }
  })(data);
  return out.length - before;
}

function findContinuation(data) {
  let strict = '', loose = '';
  (function walk(n) {
    if (strict || !n || typeof n !== 'object') return;
    if (Array.isArray(n)) { for (const x of n) walk(x); return; }
    const c = n.continuationItemRenderer;
    if (c) {
      const t = c.continuationEndpoint && c.continuationEndpoint.continuationCommand && c.continuationEndpoint.continuationCommand.token;
      if (typeof t === 'string' && t) { strict = t; return; }
    }
    if (!loose && n.continuationCommand && typeof n.continuationCommand.token === 'string') loose = n.continuationCommand.token;
    for (const k of Object.keys(n)) { if (strict) return; walk(n[k]); }
  })(data);
  return strict || loose;
}

async function withRetry(fn, tries) {
  let last;
  for (let i = 0; i < tries; i++) { try { return await fn(); } catch (e) { last = e; } }
  throw last;
}

// opts: { fetch, userAgent, onPage(items), signal }
// v330: signal(외부 AbortController) 지원 — 새 검색 시작 시 진행 중 fetch를
// OS 레벨에서 즉시 취소한다. 각 요청의 타임아웃과 외부 signal을 병합한다.
async function searchYouTubeVideos(query, opts) {
  const f = (opts && opts.fetch) || fetch;
  const ua = (opts && opts.userAgent) || YT_USER_AGENT; /* v1.3.3: Chrome/130 → 공용 UA 통일 */
  const extSignal = (opts && opts.signal) || null;   // v330: 외부 취소 신호
  const headers = { 'User-Agent': ua, 'Accept-Language': YT_ACCEPT_LANGUAGE, 'Cookie': 'CONSENT=YES+1; SOCS=CAI' };
  const q = String(query || '').trim();
  const out = [], seen = new Set();
  const t0 = Date.now();
  const left = () => TIME_BUDGET_MS - (Date.now() - t0);
  // v330: 타임아웃 + 외부 signal 병합 — 외부가 abort되면 즉시 AbortError로 전파
  const sig = (ms) => {
    if (!extSignal) return AbortSignal.timeout(ms);
    const ac = new AbortController();
    const t = setTimeout(() => { try { ac.abort(new Error('timeout')); } catch {} }, ms);
    const onExt = () => { clearTimeout(t); try { ac.abort(new Error('aborted')); } catch {} };
    if (extSignal.aborted) { onExt(); return ac.signal; }
    extSignal.addEventListener('abort', onExt, { once: true });
    ac.signal.addEventListener('abort', () => { clearTimeout(t); extSignal.removeEventListener('abort', onExt); }, { once: true });
    return ac.signal;
  };
  const aborted = () => !!(extSignal && extSignal.aborted);   // v330: 외부 취소 즉시 탈출

  async function firstPage(sp) {
    if (aborted()) throw new Error('aborted');       // v330
    const url = 'https://www.youtube.com/results?hl=ko&gl=KR&search_query=' + encodeURIComponent(q) + (sp ? '&sp=' + sp : '');
    const r = await f(url, { headers, signal: sig(2000) /* v331: 첫 fetch 2.5s→2s + 헤지 병렬 */ });
    if (!r.ok) throw new Error('HTTP ' + r.status);
    const html = await r.text();
    return { html, data: parseYtInitialData(html) };
  }

  /* v331 [항목7] 첫 페이지 헤지: 필터 검색이 900ms 안에 결과를 못 내면 무필터 검색을
     병렬 투입해 먼저 비어있지 않은 결과를 채택한다. 기존 순차 폴백(2.5s+2.5s)의
     첫 화면 최대 5초 대기를 제거한다. 취소 신호는 양쪽 모두에 전달된다. */
  const tryPage = async (sp) => {
    const pg = await firstPage(sp).catch(() => null);
    if (!pg || !pg.data) return null;
    const tmp = [], tmpSeen = new Set();
    collectVideos(pg.data, tmp, tmpSeen, MAX_RESULTS);
    return tmp.length ? { page: pg, items: tmp } : null;
  };
  let winner = null, plainP = null;
  const startPlain = () => {
    if (!plainP) plainP = (winner || aborted()) ? Promise.resolve(null)
      : tryPage('').then(r => { if (r && !winner) winner = r; return r; });
    return plainP;
  };
  const filteredP = tryPage(VIDEOS_ONLY_SP).then(r => {
    if (r && !winner) winner = r;
    if (!r) startPlain(); /* 필터가 빈 결과면 헤지 타이머를 기다리지 않고 즉시 폴백 */
    return r;
  });
  const hedgeP = new Promise(resolve => setTimeout(() => resolve(startPlain()), 900));
  await Promise.race([filteredP, hedgeP]);
  if (!winner) { await Promise.allSettled([filteredP, hedgeP, startPlain()]); }
  let page = winner ? winner.page : null;
  if (winner) { for (const it of winner.items) { if (!seen.has(it.videoId)) { seen.add(it.videoId); out.push(it); } } }
  if (!out.length) throw new Error('no results');
  if (opts && opts.onPage) { try { opts.onPage(out.slice()); } catch {} }

  const html = page.html;
  const key = (/"INNERTUBE_API_KEY":"([^"]+)"/.exec(html) || [])[1];
  const ver = (/"INNERTUBE_CONTEXT_CLIENT_VERSION":"([^"]+)"/.exec(html) || /"clientVersion":"([0-9.]+)"/.exec(html) || [])[1];
  const visitor = (/"visitorData":"([^"]+)"/.exec(html) || [])[1] || '';
  let token = findContinuation(page.data);
  let empty = 0;
  for (let n = 0; n < MAX_PAGES && token && key && ver && out.length < MAX_RESULTS && left() > 2500 && !aborted(); n++) {  /* v330: 외부 취소 시 루프 즉시 중단 */
    let j;
    try {
      j = await withRetry(async () => {
        const res = await f('https://www.youtube.com/youtubei/v1/search?prettyPrint=false&key=' + encodeURIComponent(key), {
          method: 'POST',
          headers: Object.assign({
            'Content-Type': 'application/json', 'Origin': 'https://www.youtube.com', 'Referer': 'https://www.youtube.com/results',
            'X-Youtube-Client-Name': '1', 'X-Youtube-Client-Version': ver, 'X-Goog-Visitor-Id': visitor
          }, headers),
          body: JSON.stringify({ context: { client: { clientName: 'WEB', clientVersion: ver, hl: 'ko', gl: 'KR', visitorData: visitor } }, continuation: token }),
          signal: sig(Math.min(2500, Math.max(1200, left()))) /* v328: continuation 요청 8s→2.5s — v330: 외부 signal 병합 */
        });
        if (!res.ok) throw new Error('HTTP ' + res.status);
        return res.json();
      }, 2);
    } catch { break; }
    const added = collectVideos(j, out, seen, MAX_RESULTS);
    token = findContinuation(j);
    if (!added) { if (++empty >= 2) break; } else empty = 0;   // a page of only shorts/ads should not end the search
  }
  return out;
}

module.exports = { searchYouTubeVideos, searchFirstPage, fetchNextPage, YT_USER_AGENT, YT_ACCEPT_LANGUAGE, ytRequestHeaders, parseYtInitialData, collectVideos, findContinuation, ytText };

/* ============ v1.3.3 [패치1] 세션형 점진 수집 (토렌트다이아 구조) ============
   첫 배치를 즉시 렌더링하고, 스크롤 하단 도달 시 fetchNextPage로 다음 페이지를
   1페이지씩 점진 수집한다. 기존 searchYouTubeVideos(일괄 수집)는 그대로 유지한다. */

// searchFirstPage(query, opts) → { items, context }
//   items  : 첫 배치 결과(videoRenderer/lockupViewModel 공통 파싱)
//   context: 다음 페이지 수집용 continuation 컨텍스트(null이면 더 불러올 페이지 없음)
//   봇 감지/빈 응답/네트워크 오류를 구분된 메시지로 throw한다.
async function searchFirstPage(query, opts) {
  const f = (opts && opts.fetch) || fetch;
  const headers = ytRequestHeaders(opts && opts.userAgent);
  const q = String(query || '').trim();
  if (!q) throw new Error('검색어를 입력하세요.');
  async function grab(sp) {
    const url = 'https://www.youtube.com/results?hl=ko&gl=KR&search_query=' + encodeURIComponent(q) + (sp ? '&sp=' + sp : '');
    const r = await f(url, { headers, signal: AbortSignal.timeout(2500) });
    if (r.status === 429) throw new Error('요청이 많아 잠시 차단됐어요(429). 잠시 후 새로고침해 주세요.');
    if (!r.ok) throw new Error('HTTP ' + r.status);
    const html = await r.text();
    const data = parseYtInitialData(html);
    if (!data) throw new Error('유튜브가 봇으로 판단했어요. 새로고침으로 다시 시도해 주세요.');
    return { html, data };
  }
  const trySp = async (sp) => {
    try { const pg = await grab(sp); const tmp = [], s = new Set(); collectVideos(pg.data, tmp, s, MAX_RESULTS); return tmp.length ? { pg, items: tmp } : null; }
    catch (e) { if (sp === '') throw e; return null; }   // 무필터 재시도까지 실패한 경우에만 원인 전파
  };
  let winner = await trySp(VIDEOS_ONLY_SP);
  if (!winner) winner = await trySp('');
  const html = winner.pg.html;
  const key = (/"INNERTUBE_API_KEY":"([^"]+)"/.exec(html) || [])[1];
  const ver = (/"INNERTUBE_CONTEXT_CLIENT_VERSION":"([^"]+)"/.exec(html) || /"clientVersion":"([0-9.]+)"/.exec(html) || [])[1];
  const visitor = (/"visitorData":"([^"]+)"/.exec(html) || [])[1] || '';
  const token = findContinuation(winner.pg.data);
  return { items: winner.items.slice(), context: (token && key && ver) ? { key, ver, visitor, token, q } : null };
}

// fetchNextPage(context, opts) → { items, context, done }
//   한 번 호출에 continuation 1페이지만 수집한다(스크롤 하단 도달 시마다 1회 호출).
//   context는 갱신된 토큰으로 반환되며(null이면 끝), done=true면 더 이상 페이지가 없다.
async function fetchNextPage(ctxIn, opts) {
  const f = (opts && opts.fetch) || fetch;
  if (!ctxIn || !ctxIn.token || !ctxIn.key || !ctxIn.ver) return { items: [], context: null, done: true };
  const headers = ytRequestHeaders(opts && opts.userAgent);
  let j = null;
  try {
    j = await withRetry(async () => {
      const res = await f('https://www.youtube.com/youtubei/v1/search?prettyPrint=false&key=' + encodeURIComponent(ctxIn.key), {
        method: 'POST',
        headers: Object.assign({
          'Content-Type': 'application/json', 'Origin': 'https://www.youtube.com', 'Referer': 'https://www.youtube.com/results',
          'X-Youtube-Client-Name': '1', 'X-Youtube-Client-Version': ctxIn.ver, 'X-Goog-Visitor-Id': ctxIn.visitor || ''
        }, headers),
        body: JSON.stringify({ context: { client: { clientName: 'WEB', clientVersion: ctxIn.ver, hl: 'ko', gl: 'KR', visitorData: ctxIn.visitor || '' } }, continuation: ctxIn.token }),
        signal: AbortSignal.timeout(4000)
      });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }, 2);
  } catch (e) { throw new Error('추가 페이지 수집 실패: ' + ((e && e.message) || e)); }
  const items = [];
  const seen = new Set();
  collectVideos(j, items, seen, MAX_RESULTS);
  const token = findContinuation(j);
  return { items, context: token ? Object.assign({}, ctxIn, { token }) : null, done: !token };
}
