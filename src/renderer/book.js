/* ToDa Player v1.7.1 이북·웹툰·만화 뷰어
   PDF · EPUB · CBZ/ZIP(이미지) · TXT/MD/HTML/FB2/DOCX · 이미지(JPG/PNG/GIF/WEBP/BMP/AVIF/SVG)
   로컬 파일과 NAS 릴레이 URL 모두 같은 경로로 연다. */
'use strict';
const BOOK_EXT_RE = /\.(pdf|epub|cbz|zip|txt|md|html?|fb2|docx|jpg|jpeg|png|gif|webp|bmp|avif|svg)$/i;
const IMAGE_EXT_RE = /\.(jpg|jpeg|png|gif|webp|bmp|avif|svg)$/i;
let bookState = { pages: [], idx: 0, title: '', key: '', zoom: 1, mode: 'page', blobs: [] };

function bookNameOf(file, name) {
  if (name) return name;
  const b = String(file || '').split(/[\\/]/).pop() || '';
  try { return decodeURIComponent(b); } catch { return b; }
}
function isBookFile(file, name) { return BOOK_EXT_RE.test(bookNameOf(file, name)); }
function bookFetchUrl(file) {
  if (/^https?:\/\//i.test(file)) return file;
  return 'http://127.0.0.1:47821/localfile?file=' + encodeURIComponent(file);
}
async function bookBytes(file) {
  const r = await fetch(bookFetchUrl(file));
  if (!r.ok) throw new Error('파일을 읽지 못했어요 (HTTP ' + r.status + ')');
  return new Uint8Array(await r.arrayBuffer());
}
function bookBlobUrl(bytes, type) {
  const url = URL.createObjectURL(new Blob([bytes], { type: type || 'application/octet-stream' }));
  bookState.blobs.push(url);
  return url;
}
const IMG_MIME = { jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', gif: 'image/gif', webp: 'image/webp', bmp: 'image/bmp', avif: 'image/avif', svg: 'image/svg+xml' };
function imgMime(name) { return IMG_MIME[(String(name).match(/\.(\w+)$/) || [])[1]?.toLowerCase()] || 'image/jpeg'; }
const nameCmpBook = (a, b) => String(a).localeCompare(String(b), 'ko', { numeric: true, sensitivity: 'base' });

/* --- ZIP(CBZ·EPUB·DOCX 공용) --- */
async function unzipEntries(bytes) {
  const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let eocd = -1;
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 65557); i--) {
    if (dv.getUint32(i, true) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('ZIP 형식을 읽지 못했어요.');
  const count = dv.getUint16(eocd + 10, true);
  let off = dv.getUint32(eocd + 16, true);
  const entries = [];
  const dec = new TextDecoder('utf-8');
  for (let n = 0; n < count && off + 46 <= bytes.length; n++) {
    if (dv.getUint32(off, true) !== 0x02014b50) break;
    const method = dv.getUint16(off + 10, true);
    const compSize = dv.getUint32(off + 20, true);
    const nameLen = dv.getUint16(off + 28, true);
    const extraLen = dv.getUint16(off + 30, true);
    const commentLen = dv.getUint16(off + 32, true);
    const localOff = dv.getUint32(off + 42, true);
    const name = dec.decode(bytes.slice(off + 46, off + 46 + nameLen));
    entries.push({ name, method, compSize, localOff });
    off += 46 + nameLen + extraLen + commentLen;
  }
  for (const e of entries) {
    e.read = async () => {
      const lo = e.localOff;
      if (dv.getUint32(lo, true) !== 0x04034b50) throw new Error('ZIP 항목을 읽지 못했어요: ' + e.name);
      const nl = dv.getUint16(lo + 26, true), xl = dv.getUint16(lo + 28, true);
      const start = lo + 30 + nl + xl;
      const comp = bytes.slice(start, start + e.compSize);
      if (e.method === 0) return comp;
      if (e.method === 8) {
        const stream = new Blob([comp]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
        return new Uint8Array(await new Response(stream).arrayBuffer());
      }
      throw new Error('지원하지 않는 ZIP 압축 방식이에요: ' + e.name);
    };
  }
  return entries;
}
function decodeText(bytes) {
  try { return new TextDecoder('utf-8', { fatal: true }).decode(bytes); }
  catch { return new TextDecoder('euc-kr').decode(bytes); }
}
function textPages(text) {
  const clean = String(text || '').replace(/\r\n/g, '\n');
  const pages = [];
  let rest = clean;
  while (rest.length > 3500) {
    let cut = rest.lastIndexOf('\n\n', 3500);
    if (cut < 1200) cut = rest.lastIndexOf('\n', 3500);
    if (cut < 1200) cut = 3500;
    pages.push({ kind: 'text', text: rest.slice(0, cut) });
    rest = rest.slice(cut).replace(/^\n+/, '');
  }
  if (rest.trim() || !pages.length) pages.push({ kind: 'text', text: rest });
  return pages;
}
async function epubPages(bytes) {
  const entries = await unzipEntries(bytes);
  const byName = new Map(entries.map((e) => [e.name.replace(/^\.\//, ''), e]));
  const container = byName.get('META-INF/container.xml');
  let opfPath = '';
  if (container) {
    const xml = decodeText(await container.read());
    opfPath = (xml.match(/full-path="([^"]+)"/) || [])[1] || '';
  }
  if (!opfPath) { const f = entries.find((e) => /\.opf$/i.test(e.name)); opfPath = f ? f.name : ''; }
  if (!opfPath) throw new Error('EPUB 목차를 찾지 못했어요.');
  const opfDir = opfPath.includes('/') ? opfPath.slice(0, opfPath.lastIndexOf('/') + 1) : '';
  const opf = decodeText(await byName.get(opfPath).read());
  const manifest = new Map();
  for (const m of opf.matchAll(/<item\s+[^>]*>/gi)) {
    const tag = m[0];
    const id = (tag.match(/\bid="([^"]+)"/) || [])[1];
    const href = (tag.match(/\bhref="([^"]+)"/) || [])[1];
    if (id && href) manifest.set(id, decodeURIComponent(href));
  }
  const spine = [...opf.matchAll(/<itemref\s+[^>]*idref="([^"]+)"/gi)].map((m) => manifest.get(m[1])).filter(Boolean);
  const resolve = (href) => {
    const parts = (opfDir + href).split('/');
    const out = [];
    for (const p of parts) { if (p === '..') out.pop(); else if (p && p !== '.') out.push(p); }
    return out.join('/');
  };
  const imgUrls = new Map();
  for (const e of entries) {
    if (IMAGE_EXT_RE.test(e.name)) imgUrls.set(e.name, null);
  }
  const pages = [];
  for (const href of spine) {
    const entry = byName.get(resolve(href));
    if (!entry) continue;
    let html = decodeText(await entry.read());
    const chapterDir = resolve(href).includes('/') ? resolve(href).slice(0, resolve(href).lastIndexOf('/') + 1) : '';
    const srcs = [...html.matchAll(/(?:src|href)="([^"]+\.(?:jpg|jpeg|png|gif|webp|svg))"/gi)].map((m) => m[1]);
    for (const src of srcs) {
      const key = resolve(chapterDir.replace(opfDir, '') + src) ;
      const cand = [key, resolve(src), chapterDir + src, opfDir + src].find((k) => byName.has(k));
      if (cand) {
        if (!imgUrls.get(cand)) imgUrls.set(cand, bookBlobUrl(await byName.get(cand).read(), imgMime(cand)));
        html = html.split(src).join(imgUrls.get(cand));
      }
    }
    const body = (html.match(/<body[^>]*>([\s\S]*?)<\/body>/i) || [])[1] || html;
    pages.push({ kind: 'html', html: body });
  }
  if (!pages.length) throw new Error('EPUB 본문을 읽지 못했어요.');
  return pages;
}
async function bookPages(file, name, siblings) {
  const ext = (name.match(/\.(\w+)$/) || [])[1]?.toLowerCase() || '';
  if (IMAGE_EXT_RE.test(name)) {
    const imgs = (siblings && siblings.length ? siblings : [{ url: file, name }])
      .filter((x) => IMAGE_EXT_RE.test(x.name || bookNameOf(x.url || x.file || x)));
    const list = imgs.length ? imgs : [{ url: file, name }];
    return {
      pages: list.map((x) => ({ kind: 'image', src: bookFetchUrl(x.url || x.file || x), name: x.name || bookNameOf(x.url || x) })),
      start: Math.max(0, list.findIndex((x) => (x.url || x.file || x) === file))
    };
  }
  const bytes = await bookBytes(file);
  if (ext === 'pdf') return { pages: [{ kind: 'pdf', src: bookBlobUrl(bytes, 'application/pdf') }], start: 0 };
  if (ext === 'epub') return { pages: await epubPages(bytes), start: 0 };
  if (ext === 'cbz' || ext === 'zip') {
    const entries = (await unzipEntries(bytes)).filter((e) => IMAGE_EXT_RE.test(e.name) && !e.name.endsWith('/'))
      .sort((a, b) => nameCmpBook(a.name, b.name));
    if (!entries.length) throw new Error('ZIP 안에 이미지가 없어요. 만화·웹툰 ZIP(CBZ)만 열 수 있어요.');
    const pages = [];
    for (const e of entries) pages.push({ kind: 'image', src: bookBlobUrl(await e.read(), imgMime(e.name)), name: e.name });
    return { pages, start: 0 };
  }
  if (ext === 'docx') {
    const entries = await unzipEntries(bytes);
    const doc = entries.find((e) => e.name === 'word/document.xml');
    if (!doc) throw new Error('DOCX 본문을 찾지 못했어요.');
    const xml = decodeText(await doc.read());
    const text = xml.replace(/<w:p[ >][\s\S]*?<\/w:p>/g, (p) => [...p.matchAll(/<w:t[^>]*>([^<]*)<\/w:t>/g)].map((m) => m[1]).join('') + '\n\n');
    return { pages: textPages(text), start: 0 };
  }
  if (ext === 'fb2') {
    const xml = decodeText(bytes);
    const body = (xml.match(/<body[^>]*>([\s\S]*?)<\/body>/i) || [])[1] || xml;
    const text = body.replace(/<p[^>]*>/gi, '\n\n').replace(/<[^>]+>/g, '');
    return { pages: textPages(text), start: 0 };
  }
  if (ext === 'html' || ext === 'htm') return { pages: [{ kind: 'html', html: decodeText(bytes) }], start: 0 };
  return { pages: textPages(decodeText(bytes)), start: 0 };
}

function bookEl() { return document.getElementById('bookViewer'); }
function renderBookPage() {
  const el = bookEl(); if (!el) return;
  const body = el.querySelector('.book-body');
  const page = bookState.pages[bookState.idx];
  el.querySelector('.book-title').textContent = bookState.title;
  el.querySelector('.book-page-label').textContent = (bookState.idx + 1) + ' / ' + bookState.pages.length;
  el.querySelector('.book-mode').textContent = bookState.mode === 'scroll' ? '한 장씩' : '세로 스크롤';
  try { localStorage.setItem('toda-book-pos:' + bookState.key, String(bookState.idx)); } catch {}
  body.innerHTML = '';
  body.scrollTop = 0;
  const make = (p) => {
    if (p.kind === 'image') {
      const img = document.createElement('img');
      img.className = 'book-img'; img.src = p.src; img.alt = p.name || '';
      img.style.width = (bookState.zoom * 100) + '%';
      return img;
    }
    if (p.kind === 'pdf') {
      const f = document.createElement('iframe');
      f.className = 'book-pdf'; f.src = p.src;
      return f;
    }
    const div = document.createElement('div');
    div.className = 'book-text';
    div.style.fontSize = Math.round(18 * bookState.zoom) + 'px';
    if (p.kind === 'html') div.innerHTML = p.html;
    else div.textContent = p.text;
    return div;
  };
  if (bookState.mode === 'scroll' && page && page.kind === 'image') {
    bookState.pages.forEach((p, i) => {
      const node = make(p);
      node.dataset.pageIdx = i;
      body.appendChild(node);
    });
    const target = body.children[bookState.idx];
    if (target) target.scrollIntoView();
  } else if (page) body.appendChild(make(page));
}
function bookMove(delta) {
  bookState.idx = Math.max(0, Math.min(bookState.pages.length - 1, bookState.idx + delta));
  renderBookPage();
}
async function openBookViewer(file, name, siblings) {
  const title = bookNameOf(file, name);
  const el = bookEl();
  if (!el) return false;
  bookState.blobs.forEach((u) => { try { URL.revokeObjectURL(u); } catch {} });
  bookState = { pages: [], idx: 0, title, key: String(file), zoom: 1, mode: 'page', blobs: [] };
  // v1.9.2 mpv 영상 창(네이티브 레이어)이 만화 뷰어 위에 흰 창으로 남지 않게 숨긴다.
  if (window.toda && window.toda.hideVideo) window.toda.hideVideo();
  el.hidden = false;
  el.querySelector('.book-body').innerHTML = '<p class="book-loading">불러오는 중이에요…</p>';
  el.querySelector('.book-title').textContent = title;
  try {
    const { pages, start } = await bookPages(file, title, siblings);
    bookState.pages = pages;
    let saved = 0;
    try { saved = Number(localStorage.getItem('toda-book-pos:' + bookState.key)) || 0; } catch {}
    bookState.idx = IMAGE_EXT_RE.test(title) ? start : Math.min(saved, pages.length - 1);
    if (pages.length > 1 && pages[0].kind === 'image') bookState.mode = 'scroll';
    renderBookPage();
  } catch (e) {
    el.querySelector('.book-body').innerHTML = '<p class="book-loading">열지 못했어요: ' + String(e && e.message || e).replace(/</g, '&lt;') + '</p>';
  }
  return true;
}
function closeBookViewer() {
  const el = bookEl(); if (el) el.hidden = true;
  bookState.blobs.forEach((u) => { try { URL.revokeObjectURL(u); } catch {} });
  bookState.blobs = [];
}
document.addEventListener('DOMContentLoaded', () => {
  const el = bookEl(); if (!el) return;
  el.querySelector('.book-close').onclick = closeBookViewer;
  el.querySelector('.book-prev').onclick = () => bookMove(-1);
  el.querySelector('.book-next').onclick = () => bookMove(1);
  el.querySelector('.book-mode').onclick = () => { bookState.mode = bookState.mode === 'scroll' ? 'page' : 'scroll'; renderBookPage(); };
  el.querySelector('.book-zoom-out').onclick = () => { bookState.zoom = Math.max(0.5, bookState.zoom - 0.1); renderBookPage(); };
  el.querySelector('.book-zoom-in').onclick = () => { bookState.zoom = Math.min(3, bookState.zoom + 0.1); renderBookPage(); };
  el.querySelector('.book-body').addEventListener('click', (e) => {
    if (bookState.mode === 'scroll') return;
    const r = e.currentTarget.getBoundingClientRect();
    if (e.clientX < r.left + r.width * 0.3) bookMove(-1);
    else if (e.clientX > r.left + r.width * 0.7) bookMove(1);
  });
});
document.addEventListener('keydown', (e) => {
  const el = bookEl();
  if (!el || el.hidden) return;
  if (e.key === 'Escape') closeBookViewer();
  else if (e.key === 'ArrowRight' || e.key === 'PageDown' || e.key === ' ') { e.preventDefault(); bookMove(1); }
  else if (e.key === 'ArrowLeft' || e.key === 'PageUp') { e.preventDefault(); bookMove(-1); }
});
window.__todaBook = { isBookFile, openBookViewer };
