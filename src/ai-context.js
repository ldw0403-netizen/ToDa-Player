'use strict';
/* v1.8.3 맥락 번역·가사 짝짓기 공용 순수 로직 (메인 프로세스 + 단위 테스트).
   렌더러/APK는 같은 규칙을 각자 구현한다. */
const LLM_MODELS = new Set(['muse-ember', 'muse-spark', 'gpt', 'claude', 'gemini', 'grok', 'zhipu']);
function isLlmModel(model) { return LLM_MODELS.has(String(model || '')); }
function zhipuUrl(endpoint) {
  return endpoint === 'intl'
    ? 'https://api.z.ai/api/paas/v4/chat/completions'
    : 'https://open.bigmodel.cn/api/paas/v4/chat/completions';
}
function stripUrlUserinfo(url) {
  const u = String(url || '');
  return u.replace(/^([a-z][a-z0-9+.-]*:\/\/)[^/@\s]+@/i, '$1');
}
const RELEASE_TOKENS = new Set(('2160p 1080p 720p 480p 360p 4k 8k uhd fhd hd sd hdr hdr10 hdr10+ dolby vision dv ' +
  'bluray blu-ray bdrip brrip webrip web-dl webdl hdtv dvdrip hdrip cam ts tc scr ' +
  'x264 x265 h264 h265 hevc avc av1 vp9 xvid divx 10bit 8bit ' +
  'aac ac3 dts dtshd dts-hd truehd atmos flac mp3 opus 5.1 7.1 2.0 ' +
  'multi dual subbed subs korean english kor eng jap jpn chi ' +
  'proper repack internal limited extended unrated remastered directors cut ' +
  'amzn nf dsnp hmax atvp pmtp max hulu itunes').split(/\s+/));
function parseMediaFilename(name) {
  let base = String(name || '').split(/[\\/]/).pop() || '';
  try { base = decodeURIComponent(base); } catch {}
  base = base.replace(/\.[a-z0-9]{2,5}$/i, '');
  // 자막 언어 접미사 제거
  base = base.replace(/\.(ko|kor|korean|en|eng|english|ja|jpn|zh|chi)$/i, '');
  let season = null, episode = null;
  const se = /\bS(\d{1,2})[ ._-]?E(\d{1,3})\b/i.exec(base) || /\b(\d{1,2})x(\d{1,3})\b/.exec(base);
  if (se) { season = Number(se[1]); episode = Number(se[2]); }
  let year = null;
  const ym = /\b(19\d{2}|20\d{2})\b/.exec(base);
  if (ym) year = Number(ym[1]);
  let s = base.replace(/[._]+/g, ' ').replace(/[\[\](){}]/g, ' ');
  if (se) s = s.slice(0, s.toLowerCase().indexOf(se[0].replace(/[._]/g, ' ').toLowerCase().split(' ')[0])) || s;
  // 연도 이후는 릴리스 정보로 보고 자른다 (제목에 연도가 들어간 경우 첫 연도 기준)
  if (year) {
    const idx = s.indexOf(String(year));
    if (idx > 0) s = s.slice(0, idx);
  }
  const tokens = s.split(/[\s-]+/).filter(Boolean);
  const kept = [];
  for (const t of tokens) {
    const low = t.toLowerCase();
    if (RELEASE_TOKENS.has(low)) break;
    if (/^s\d{1,2}e\d{1,3}$/i.test(t)) break;
    if (/^(19|20)\d{2}$/.test(t)) break;
    kept.push(t);
  }
  const title = kept.join(' ').replace(/\s+/g, ' ').trim();
  return { title: title || base.replace(/[._]+/g, ' ').trim(), year, season, episode };
}
function hangulRatio(text) {
  const letters = String(text || '').replace(/<[^>]+>/g, '').replace(/[^A-Za-z\uAC00-\uD7A3\u1100-\u11FF\u3130-\u318F]/g, '');
  if (!letters.length) return 0;
  const hangul = (letters.match(/[\uAC00-\uD7A3\u1100-\u11FF\u3130-\u318F]/g) || []).length;
  return hangul / letters.length;
}
function isSoundEffectLine(line) {
  const t = String(line || '').trim().replace(/<[^>]+>/g, '').trim();
  if (!t) return true;
  // 괄호/대괄호/중괄호로만 이뤄진 줄 = 효과음·상황 표기
  if (/^[\[\(【<][^\]\)】>]*[\]\)】>]$/.test(t)) return true;
  if (/^[-–—\s]*[\[\(][^\]\)]*[\]\)][\s]*$/.test(t)) return true;
  return false;
}
function isLyricLine(text) {
  return /[♪♫♬🎵🎶]/.test(String(text || '')) || /^\s*\(?\s*(singing|song|music|노래|음악)\s*\)?\s*[:：]/i.test(String(text || ''));
}
/* 큐 분류: keep = 원본 유지(효과음/이미 한국어/가사 토글 끔), translate = 번역 대상 */
function classifyCue(text, options) {
  const opts = options || {};
  const lines = String(text || '').split(/\n/).map((l) => l.trim()).filter(Boolean);
  if (!lines.length) return 'keep';
  if (lines.every(isSoundEffectLine)) return 'keep';
  if (isLyricLine(text) && opts.translateLyrics === false) return 'keep';
  if (hangulRatio(text) >= 0.6) return 'keep';
  return 'translate';
}
function buildSystemPrompt(context) {
  let sys = 'Translate subtitle cues to natural spoken Korean. Preserve cue numbers, timestamps, line breaks and SRT format exactly. Output only the translated SRT. ' +
    'Keep every cue number and timestamp exactly as given; do not add, drop, merge or reorder cues. ' +
    'Use consistent names and terms for the same character or concept throughout.';
  const c = context || {};
  const parts = [];
  if (c.title) parts.push('Work title: ' + c.title);
  if (c.genre) parts.push('Genre: ' + c.genre);
  if (c.synopsis) parts.push('Synopsis / background: ' + c.synopsis);
  if (c.characters) parts.push('Characters (keep name spellings consistent; reflect each character\'s speech style and relationships): ' + c.characters);
  if (c.glossary) parts.push('Glossary / terms to use exactly: ' + c.glossary);
  if (c.rules) parts.push('Dialogue rules (honorifics, tone, catchphrases): ' + c.rules);
  if (parts.length) sys += '\n\nWork context for this translation:\n' + parts.join('\n');
  return sys;
}
/* 가사 파일 순위: 언어 접미사(.ko 등)를 확장자보다 먼저 평가.
   .ko.lrc < .ko.srt < .ko.smi < .lrc < .srt < .smi */
function lyricsRank(fileName) {
  const m = /^(.*)\.(lrc|srt|smi)$/i.exec(String(fileName || ''));
  if (!m) return null;
  const extRank = { lrc: 0, srt: 1, smi: 2 }[m[2].toLowerCase()];
  const lang = /\.(ko|kor|korean)$/i.test(m[1]);
  return (lang ? 0 : 10) + extRank;
}
function lyricsBaseKey(name) {
  let b = String(name || '').replace(/\.(lrc|srt|smi)$/i, '');
  b = b.replace(/\.(ko|kor|korean)$/i, '');
  return b.toLowerCase();
}
/* 2차 매칭 키: NFC 정규화, 트랙번호 접두사 제거, 공백·구두점 제거 */
function normalizeMatchKey(name) {
  let b = String(name || '').normalize('NFC');
  b = b.replace(/\.[a-z0-9]{2,5}$/i, '');
  b = b.replace(/\.(ko|kor|korean)$/i, '');
  b = b.replace(/^\s*(?:\d{1,3}|track\s*\d{1,3})\s*[-._)\]]\s*/i, '');
  b = b.replace(/^\s*\d{1,3}\s+/, '');
  return b.toLowerCase().replace(/[\s\-_.,'’"()[\]{}!?:;·…~]+/g, '');
}
module.exports = { isLlmModel, zhipuUrl, stripUrlUserinfo, parseMediaFilename, hangulRatio, isSoundEffectLine, isLyricLine, classifyCue, buildSystemPrompt, lyricsRank, lyricsBaseKey, normalizeMatchKey };
