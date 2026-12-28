'use strict';
/* ToDa Player 자막 싱크 자동수정 코어 (Windows).
   참고 자료(SubtitleSync portable)의 "음성 구간을 뽑아 자막 타이밍과 맞춘다"는
   구조만 참고해 새로 구현했다. 코드·자산은 복사하지 않았다.
   - VAD: ffmpeg 16kHz mono PCM → 50ms 프레임 RMS 에너지 + 적응형 임계값.
     Whisper 모델이 없어도 동작한다(모델 타임스탬프에 의존하지 않음).
   - 오프셋: 자막 구간 마스크와 음성 구간 마스크의 코사인 유사도(겹침)로
     -60~+60초 탐색(0.25초 거친 탐색 → 0.05초 정밀 탐색).
   - 드리프트: 시간 창별 오프셋을 robust 선형 회귀해 기울기(초/초)를 추정.
   - 신뢰도: 최종 유사도 + 차순위 피크와의 간격 + 음성 비율로 계산하고,
     낮으면 적용하지 않는다. */

const FRAME_SEC = 0.05;          // VAD 프레임 길이(초)
const MAX_OFFSET_SEC = 60;       // 오프셋 탐색 범위 ±초
const MAX_SLOPE = 0.06;          // 허용 드리프트 상한(6%, 23.976↔25fps 변환 4.27% 포함)
const MIN_CONFIDENCE = 0.42;     // 이 아래면 적용하지 않음

function clamp(v, lo, hi) { return Math.max(lo, Math.min(hi, v)); }

/* ---------- PCM(s16le) → 프레임 RMS 수집기 (스트리밍) ---------- */
function createRmsCollector(sampleRate, frameSec) {
  const sr = sampleRate || 16000;
  const frameSamples = Math.max(1, Math.round(sr * (frameSec || FRAME_SEC)));
  let frames = [];
  let sumSq = 0;
  let count = 0;
  let carry = null; // 청크 경계에서 잘린 홀수 바이트
  let totalSamples = 0;
  return {
    push(buf) {
      let b = buf;
      if (carry) { b = Buffer.concat([carry, buf]); carry = null; }
      if (b.length % 2) { carry = b.subarray(b.length - 1); b = b.subarray(0, b.length - 1); }
      for (let i = 0; i + 1 < b.length; i += 2) {
        const s = b.readInt16LE(i) / 32768;
        sumSq += s * s;
        count++;
        totalSamples++;
        if (count >= frameSamples) {
          frames.push(Math.sqrt(sumSq / count));
          sumSq = 0; count = 0;
        }
      }
    },
    finish() {
      if (count > 0) frames.push(Math.sqrt(sumSq / count));
      const out = Float32Array.from(frames);
      frames = [];
      return { rms: out, duration: totalSamples / sr, frameSec: frameSec || FRAME_SEC };
    }
  };
}

function percentile(sorted, p) {
  if (!sorted.length) return 0;
  const idx = clamp(Math.floor(p * sorted.length), 0, sorted.length - 1);
  return sorted[idx];
}

/* ---------- 에너지 VAD: RMS 프레임 → 음성 마스크/구간 ---------- */
function buildSpeechMask(rms, frameSec) {
  const hop = frameSec || FRAME_SEC;
  const n = rms ? rms.length : 0;
  const mask = new Uint8Array(n);
  if (!n) return { mask, frameSec: hop, duration: 0, segments: [], speechRatio: 0, threshold: 0, noiseFloor: 0, peak: 0 };
  // 로그 에너지 + 150ms 이동평균 스무딩
  const logE = new Float32Array(n);
  for (let i = 0; i < n; i++) logE[i] = Math.log10((rms[i] || 0) + 1e-7);
  const smooth = new Float32Array(n);
  for (let i = 0; i < n; i++) {
    const a = logE[Math.max(0, i - 1)], b = logE[i], c = logE[Math.min(n - 1, i + 1)];
    smooth[i] = (a + b * 2 + c) / 4;
  }
  const sorted = Float32Array.from(smooth).sort();
  const noiseLog = percentile(sorted, 0.20);
  const peakLog = percentile(sorted, 0.95);
  const range = Math.max(0.001, peakLog - noiseLog);
  // 히스테리시스: 켜짐 임계값이 꺼짐보다 높다(짧은 끊김 방지)
  const onThr = noiseLog + range * 0.42;
  const offThr = noiseLog + range * 0.28;
  const peak = Math.pow(10, peakLog);
  let on = false;
  if (peak >= 0.0015) { // 전체가 사실상 무음이면 음성 없음으로 둔다
    for (let i = 0; i < n; i++) {
      if (!on && smooth[i] >= onThr) on = true;
      else if (on && smooth[i] < offThr) on = false;
      mask[i] = on ? 1 : 0;
    }
  }
  // 0.25초 이하 간격 병합 → 0.12초 미만 조각 제거
  const mergeGap = Math.round(0.25 / hop);
  let gapStart = -1;
  for (let i = 0; i <= n; i++) {
    if (i < n && !mask[i]) { if (gapStart < 0) gapStart = i; }
    else {
      if (gapStart > 0 && i < n && i - gapStart <= mergeGap) {
        for (let j = gapStart; j < i; j++) mask[j] = 1;
      }
      gapStart = -1;
    }
  }
  const minLen = Math.max(1, Math.round(0.12 / hop));
  const segments = [];
  let segStart = -1;
  let speechFrames = 0;
  for (let i = 0; i <= n; i++) {
    if (i < n && mask[i]) { if (segStart < 0) segStart = i; }
    else if (segStart >= 0) {
      if (i - segStart >= minLen) {
        segments.push({ start: segStart * hop, end: i * hop });
        speechFrames += i - segStart;
      } else {
        for (let j = segStart; j < i; j++) mask[j] = 0;
      }
      segStart = -1;
    }
  }
  return {
    mask, frameSec: hop, duration: n * hop, segments,
    speechRatio: n ? speechFrames / n : 0,
    threshold: Math.pow(10, onThr),
    noiseFloor: Math.pow(10, noiseLog),
    peak
  };
}

/* ---------- 겹침 점수 ---------- */
function makeScorer(speech) {
  const hop = speech.frameSec || FRAME_SEC;
  const mask = speech.mask;
  const prefix = new Float64Array(mask.length + 1);
  for (let i = 0; i < mask.length; i++) prefix[i + 1] = prefix[i] + mask[i];
  // 삼각 커널로 부드럽게 만든 음성 마스크: 구간 경계 근처에서 점수가
  // 완만하게 변해 "평평한 최대 구간"의 첫 지점을 고르는 편향을 없앤다.
  const R = Math.max(1, Math.round(0.35 / hop));
  const kernel = [];
  let kSum = 0;
  for (let k = -R; k <= R; k++) { const w = 1 - Math.abs(k) / (R + 1); kernel.push(w); kSum += w; }
  const smoothPrefix = new Float64Array(mask.length + 1);
  for (let i = 0; i < mask.length; i++) {
    let v = 0;
    for (let k = -R; k <= R; k++) {
      const j = i + k;
      if (j >= 0 && j < mask.length && mask[j]) v += kernel[k + R];
    }
    smoothPrefix[i + 1] = smoothPrefix[i] + v / kSum;
  }
  const between = (pref, t0, t1) => {
    const a = clamp(Math.round(t0 / hop), 0, mask.length);
    const b = clamp(Math.round(t1 / hop), 0, mask.length);
    return b > a ? (pref[b] - pref[a]) * hop : 0;
  };
  const speechSecBetween = (t0, t1) => between(prefix, t0, t1);
  // 음성 구간 시작점 목록(자막 시작 정렬 보너스용)
  let segStarts = (speech.segments || []).map((x) => x.start);
  if (!segStarts.length) {
    for (let i = 0; i < mask.length; i++) if (mask[i] && (i === 0 || !mask[i - 1])) segStarts.push(i * hop);
  }
  const onsetScore = (cueStart) => {
    // 자막은 보통 음성 시작보다 약 0.1초 먼저 뜬다
    let lo = 0, hi = segStarts.length - 1, best = Infinity;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      const d = cueStart - segStarts[mid];
      if (Math.abs(d + 0.1) < Math.abs(best + 0.1)) best = d;
      if (d < -0.1) hi = mid - 1; else lo = mid + 1;
    }
    if (!isFinite(best)) return 0;
    const z = (best + 0.1) / 0.35;
    return Math.exp(-z * z);
  };
  // intervals: [{start,end}] (이미 이동·변환된 자막 구간)
  const scoreIntervals = (intervals) => {
    let cueDur = 0, overlap = 0, smoothOverlap = 0, onset = 0, lo = Infinity, hi = -Infinity;
    for (const iv of intervals) {
      if (!(iv.end > iv.start)) continue;
      cueDur += iv.end - iv.start;
      overlap += speechSecBetween(iv.start, iv.end);
      smoothOverlap += between(smoothPrefix, iv.start, iv.end);
      onset += onsetScore(iv.start);
      if (iv.start < lo) lo = iv.start;
      if (iv.end > hi) hi = iv.end;
    }
    if (cueDur <= 0 || !isFinite(lo)) return { score: 0, precision: 0, recall: 0, overlap: 0, cueDur: 0, speechDur: 0 };
    const speechDur = speechSecBetween(lo, hi);
    const cosine = speechDur > 0 ? clamp(smoothOverlap / Math.sqrt(cueDur * speechDur), 0, 1) : 0;
    const onsetAvg = intervals.length ? onset / intervals.length : 0;
    return {
      score: clamp(0.72 * cosine + 0.28 * onsetAvg, 0, 1),
      cosine, onset: onsetAvg,
      precision: clamp(overlap / cueDur, 0, 1),
      recall: speechDur > 0 ? clamp(overlap / speechDur, 0, 1) : 0,
      overlap, cueDur, speechDur
    };
  };
  // RANSAC 후보 대량 평가용 무할당 빠른 점수(부드러운 코사인만)
  const scoreModelFast = (cues, a, b) => {
    let cueDur = 0, smoothOverlap = 0;
    for (const c of cues) {
      const s0 = c.start + a + b * c.start;
      const s1 = c.end + a + b * c.end;
      if (s1 > s0) { cueDur += s1 - s0; smoothOverlap += between(smoothPrefix, s0, s1); }
    }
    if (cueDur <= 0 || !cues.length) return 0;
    const lo = cues[0].start + a + b * cues[0].start;
    const hi = cues[cues.length - 1].end + a + b * cues[cues.length - 1].end;
    const speechDur = speechSecBetween(lo, hi);
    return speechDur > 0 ? clamp(smoothOverlap / Math.sqrt(cueDur * speechDur), 0, 1) : 0;
  };
  return { scoreIntervals, speechSecBetween, scoreModelFast, segStarts, hop };
}

function searchOffset(scorer, cues, center, range) {
  const evalAt = (offset) => scorer.scoreIntervals(
    cues.map((c) => ({ start: c.start + offset, end: c.end + offset }))).score;
  let best = { offset: center, score: -1 };
  const coarseStep = 0.25;
  const results = [];
  for (let o = center - range; o <= center + range + 1e-9; o += coarseStep) {
    const s = evalAt(o);
    results.push({ offset: o, score: s });
    if (s > best.score) best = { offset: o, score: s };
  }
  // 차순위 피크(최적에서 2초 이상 떨어진 곳) — 신뢰도 간격 계산용
  let second = 0;
  for (const r of results) if (Math.abs(r.offset - best.offset) > 2 && r.score > second) second = r.score;
  // 0.05초 정밀 탐색
  for (let o = best.offset - coarseStep; o <= best.offset + coarseStep + 1e-9; o += FRAME_SEC) {
    const s = evalAt(o);
    if (s > best.score) best = { offset: Math.round(o * 100) / 100, score: s };
  }
  return { offset: best.offset, score: best.score, secondScore: second, margin: best.score - second };
}

/* ---------- 창별 오프셋 robust 선형 회귀 ---------- */
function fitLinear(points, refTime) {
  // points: [{x(창 중심 시각), y(오프셋), w(가중치)}]
  const usable = points.filter((p) => p.w > 0);
  if (usable.length < 2) return null;
  const xs = usable.map((p) => p.x);
  if (Math.max(...xs) - Math.min(...xs) < 120) return null;
  let weights = usable.map((p) => p.w);
  let fit = null;
  for (let iter = 0; iter < 4; iter++) {
    let sw = 0, sx = 0, sy = 0, sxx = 0, sxy = 0;
    usable.forEach((p, i) => {
      const x = p.x - refTime, w = weights[i];
      sw += w; sx += w * x; sy += w * p.y; sxx += w * x * x; sxy += w * x * p.y;
    });
    const det = sw * sxx - sx * sx;
    if (Math.abs(det) < 1e-9) return null;
    const b = (sw * sxy - sx * sy) / det;
    const aRef = (sy - b * sx) / sw;
    fit = { aRef, b, refTime };
    const residuals = usable.map((p) => p.y - (aRef + b * (p.x - refTime)));
    const absSorted = residuals.map(Math.abs).sort((x, y) => x - y);
    const mad = absSorted[Math.floor(absSorted.length / 2)] || 0;
    const sigma = Math.max(0.35, mad * 1.4826);
    weights = usable.map((p, i) => p.w / (1 + Math.pow(residuals[i] / (2.5 * sigma), 2)));
    fit.residualRms = Math.sqrt(residuals.reduce((s, r) => s + r * r, 0) / residuals.length);
  }
  if (!fit || Math.abs(fit.b) > MAX_SLOPE) return null;
  fit.a = fit.aRef - fit.b * refTime; // offset(t) = a + b*t
  return fit;
}

function modelScore(scorer, cues, model) {
  return scorer.scoreIntervals(cues.map((c) => ({
    start: c.start + model.a + model.b * c.start,
    end: c.end + model.a + model.b * c.end
  })));
}

/* ---------- 본체: 오프셋+드리프트+신뢰도 추정 ---------- */
function estimateSync(rawCues, speech) {
  const cuesAll = (rawCues || [])
    .filter((c) => c && isFinite(c.start) && isFinite(c.end) && c.end > c.start && String(c.text || '').trim())
    .map((c) => ({ start: Math.max(0, c.start), end: Math.max(0, c.end), text: String(c.text) }))
    .sort((x, y) => x.start - y.start);
  // 분석용: 비정상적으로 긴 자막(간판 등 15초 초과)은 제외하되 변환은 전체에 적용
  const cues = cuesAll.filter((c) => c.end - c.start <= 15);
  const fail = (reason, extra) => Object.assign({ ok: false, reason, cueCount: cuesAll.length }, extra || {});
  if (cues.length < 8) return fail('분석할 자막 줄이 너무 적어요(' + cues.length + '줄). 자막이 있는 영상에서 다시 시도해 주세요.');
  if (!speech || !speech.mask || !speech.mask.length) return fail('음성 구간을 찾지 못했어요. 오디오 트랙이 있는지 확인해 주세요.');
  if (speech.speechRatio < 0.015) return fail('음성 구간이 거의 없어요(무음이거나 소리가 너무 작아요). 싱크를 맞출 근거가 부족해 적용하지 않았어요.');
  if (speech.speechRatio > 0.88) return fail('음성 구간이 영상 전체를 덮고 있어요(음악·효과음이 계속 이어지는 영상). 자막 위치를 가릴 수 없어 적용하지 않았어요.');

  const scorer = makeScorer(speech);
  const firstStart = cues[0].start;
  const lastEnd = cues[cues.length - 1].end;
  const span = Math.max(1, lastEnd - firstStart);
  const refTime = firstStart + span / 2;

  // 1) 전체 오프셋 탐색
  const global = searchOffset(scorer, cues, 0, MAX_OFFSET_SEC);
  const constModel = { a: global.offset, b: 0 };
  const constScore = modelScore(scorer, cues, constModel);

  // 2) 창별 오프셋 → 드리프트 후보 2종
  let nWin = span >= 240 ? clamp(Math.round(span / 600), 2, 8) : 1;
  nWin = Math.min(nWin, Math.floor(cues.length / 20));
  const windows = [];
  if (nWin >= 2) {
    for (let i = 0; i < nWin; i++) {
      const t0 = firstStart + span * i / nWin;
      const t1 = firstStart + span * (i + 1) / nWin;
      const subset = cues.filter((c) => {
        const mid = (c.start + c.end) / 2;
        return mid >= t0 && (i === nWin - 1 ? mid <= t1 : mid < t1);
      });
      if (subset.length >= 8) {
        const center = subset.reduce((s, c) => s + (c.start + c.end) / 2, 0) / subset.length;
        windows.push({ subset, center });
      }
    }
  }
  const linearCandidates = [];
  if (windows.length >= 2) {
    const nearRange = clamp(Math.max(8, span * 0.02), 8, 30);
    // 전체 오프셋 근처 창 탐색(큰 드리프트는 아래 RANSAC 후보가 맡는다)
    const strategies = [
      () => windows.map((w) => searchOffset(scorer, w.subset, global.offset, nearRange))
    ];
    for (const strategy of strategies) {
      let found = strategy();
      for (let round = 0; round < 2; round++) {
        const points = windows.map((w, i) => ({
          x: w.center, y: found[i].offset,
          w: found[i].score >= 0.22 ? Math.pow(found[i].score, 2) * Math.min(60, w.subset.length) : 0
        }));
        const fit = fitLinear(points, refTime);
        if (!fit) break;
        if (round === 1) {
          linearCandidates.push({ model: { a: fit.a, b: fit.b }, fit, windowOffsets: found.map((f) => f.offset) });
          break;
        }
        // 예측 오프셋 ±3초로 창 재탐색해 정밀화
        found = windows.map((w) => searchOffset(scorer, w.subset, fit.a + fit.b * w.center, 3));
      }
    }
  }
  // 2b) RANSAC 선형 후보: 드리프트가 크면 창 안에서도 오프셋이 몇 초씩
  // 변해 창별 상수 탐색이 뭉개진다. 앞/뒤 자막 시작점과 음성 구간 시작점의
  // 대응 쌍으로 직선을 뽑아 대량 평가하고, 상위 후보만 창 탐색으로 정밀화한다.
  if (windows.length >= 2 && scorer.segStarts.length >= 10 && span >= 240) {
    const refineLinear = (initial) => {
      let model = initial;
      for (let round = 0; round < 2; round++) {
        const found = windows.map((w) => searchOffset(scorer, w.subset, model.a + model.b * w.center, 3));
        const points = windows.map((w, i) => ({
          x: w.center, y: found[i].offset,
          w: found[i].score >= 0.22 ? Math.pow(found[i].score, 2) * Math.min(60, w.subset.length) : 0
        }));
        const fit = fitLinear(points, refTime);
        if (!fit) return null;
        model = { a: fit.a, b: fit.b };
        if (round === 1) return { model, fit, windowOffsets: found.map((f) => f.offset) };
      }
      return null;
    };
    let rngState = (0x9e3779b9 ^ (cues.length * 2654435761)) >>> 0;
    const rng = () => {
      rngState = (rngState + 0x6d2b79f5) >>> 0;
      let z = rngState;
      z = Math.imul(z ^ (z >>> 15), z | 1);
      z ^= z + Math.imul(z ^ (z >>> 7), z | 61);
      return ((z ^ (z >>> 14)) >>> 0) / 4294967296;
    };
    const segStarts = scorer.segStarts;
    const lowerBound = (v) => {
      let lo = 0, hi = segStarts.length;
      while (lo < hi) { const mid = (lo + hi) >> 1; if (segStarts[mid] < v) lo = mid + 1; else hi = mid; }
      return lo;
    };
    const pickSegmentStart = (cueStart) => {
      const lo = lowerBound(cueStart - MAX_OFFSET_SEC);
      const hi = lowerBound(cueStart + MAX_OFFSET_SEC);
      if (hi <= lo) return null;
      return segStarts[lo + Math.floor(rng() * (hi - lo))];
    };
    const stride = Math.max(1, Math.floor(cues.length / 160));
    const subCues = cues.filter((_, i) => i % stride === 0);
    const early = cues.slice(0, Math.max(4, Math.floor(cues.length * 0.35)));
    const late = cues.slice(Math.min(cues.length - 4, Math.ceil(cues.length * 0.65)));
    const top = [];
    for (let iter = 0; iter < 4000; iter++) {
      const c1 = early[Math.floor(rng() * early.length)];
      const c2 = late[Math.floor(rng() * late.length)];
      if (!c1 || !c2 || c2.start - c1.start < span * 0.3) continue;
      const s1 = pickSegmentStart(c1.start);
      const s2 = pickSegmentStart(c2.start);
      if (s1 == null || s2 == null) continue;
      const o1 = s1 - 0.1 - c1.start;
      const o2 = s2 - 0.1 - c2.start;
      const b = (o2 - o1) / (c2.start - c1.start);
      if (Math.abs(b) > MAX_SLOPE) continue;
      const a = o1 - b * c1.start;
      const score = scorer.scoreModelFast(subCues, a, b);
      if (top.length < 6 || score > top[top.length - 1].score) {
        top.push({ model: { a, b }, score });
        top.sort((x, y) => y.score - x.score);
        if (top.length > 6) top.pop();
      }
    }
    const seen = new Set();
    for (const cand of top.slice(0, 4)) {
      const key = Math.round(cand.model.a * 2) + ':' + Math.round(cand.model.b * 2000);
      if (seen.has(key)) continue;
      seen.add(key);
      linearCandidates.push({ model: cand.model, fit: null, windowOffsets: null });
      const refined = refineLinear(cand.model);
      if (refined) linearCandidates.push(refined);
    }
  }
  let bestLinear = null;
  for (const cand of linearCandidates) {
    cand.scored = modelScore(scorer, cues, cand.model);
    if (!bestLinear || cand.scored.score > bestLinear.scored.score) bestLinear = cand;
  }

  // 3) 모델 선택: 선형이 상수보다 확실히 나을 때만 드리프트 적용
  let model = constModel;
  let scored = constScore;
  let usedDrift = false;
  if (bestLinear && Math.abs(bestLinear.model.b) >= 0.0002 &&
      bestLinear.scored.score >= constScore.score + 0.008) {
    model = bestLinear.model;
    scored = bestLinear.scored;
    usedDrift = true;
  }

  const offsetAt = (t) => model.a + model.b * t;
  const offsetStart = offsetAt(firstStart);
  const offsetMid = offsetAt(refTime);
  const offsetEnd = offsetAt(lastEnd);

  // 4) 신뢰도
  const margin = usedDrift
    ? clamp(0.06 - ((bestLinear.fit && bestLinear.fit.residualRms) || 0) * 0.02, 0, 0.06)
    : global.margin;
  let confidence = clamp((scored.score - 0.18) / (0.75 - 0.18), 0, 1);
  confidence *= 0.55 + 0.45 * clamp(margin / 0.06, 0, 1);
  confidence = clamp(confidence, 0, 1);

  const detail = {
    offset: offsetMid, offsetStart, offsetMid, offsetEnd,
    driftPerSec: model.b,
    driftTotalSec: offsetEnd - offsetStart,
    driftSecPerHour: model.b * 3600,
    score: scored.score, precision: scored.precision, recall: scored.recall,
    margin, confidence, usedDrift,
    speechRatio: speech.speechRatio,
    speechSegments: speech.segments ? speech.segments.length : 0,
    cueCount: cuesAll.length, analyzedCues: cues.length,
    spanSec: span,
    windowOffsets: bestLinear ? bestLinear.windowOffsets : null,
    model: { a: model.a, b: model.b }
  };
  if (Math.abs(offsetMid) > MAX_OFFSET_SEC + 0.5 || Math.abs(offsetStart) > MAX_OFFSET_SEC + 15 || Math.abs(offsetEnd) > MAX_OFFSET_SEC + 15) {
    return fail('찾은 오프셋이 탐색 범위(±' + MAX_OFFSET_SEC + '초) 끝에 걸렸어요. 자막이 이 영상과 다른 판본일 수 있어 적용하지 않았어요.', detail);
  }
  if (confidence < MIN_CONFIDENCE) {
    // 기준 근처(35~42%)는 버리지 않고 후보를 돌려준다. 적용 여부는
    // 사용자가 창에서 정한다. 무작정 기준을 낮춰 엉뚱하게 맞추지 않는다.
    if (confidence >= 0.35) {
      return Object.assign({ ok: false, needsConfirm: true,
        reason: '신뢰도가 기준에 조금 못 미쳐요(' + Math.round(confidence * 100) + '% · 유사도 ' + scored.score.toFixed(2) + ').' }, detail);
    }
    return fail('신뢰도가 낮아요(' + Math.round(confidence * 100) + '% · 유사도 ' + scored.score.toFixed(2) +
      '). 음악·효과음이 많거나 자막이 다른 판본일 수 있어 적용하지 않았어요.', detail);
  }
  return Object.assign({ ok: true }, detail);
}

function applySync(rawCues, model) {
  const out = [];
  for (const c of rawCues || []) {
    if (!c || !isFinite(c.start) || !isFinite(c.end) || !String(c.text || '').trim()) continue;
    const start = c.start + model.a + model.b * c.start;
    const end = c.end + model.a + model.b * c.end;
    if (end <= 0) continue;
    const s = Math.max(0, start);
    out.push({ start: s, end: Math.max(s + 0.05, end), text: String(c.text) });
  }
  return out.sort((x, y) => x.start - y.start);
}

function srtTime(t) {
  const ms = Math.max(0, Math.round(t * 1000));
  const pad = (v, l) => String(v).padStart(l || 2, '0');
  return pad(Math.floor(ms / 3600000)) + ':' + pad(Math.floor(ms / 60000) % 60) + ':' +
    pad(Math.floor(ms / 1000) % 60) + ',' + pad(ms % 1000, 3);
}
function cuesToSrt(cues) {
  return (cues || []).map((c, i) =>
    (i + 1) + '\n' + srtTime(c.start) + ' --> ' + srtTime(c.end) + '\n' + String(c.text).trim()
  ).join('\n\n') + '\n';
}

module.exports = {
  _internals: { makeScorer, searchOffset, fitLinear, modelScore },
  FRAME_SEC, MAX_OFFSET_SEC, MIN_CONFIDENCE,
  createRmsCollector, buildSpeechMask, estimateSync, applySync, cuesToSrt, srtTime
};
