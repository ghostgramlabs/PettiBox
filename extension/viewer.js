// Shows the photos, PDFs and files a phone shared for one save, fetched from
// Drive by the background worker (checked against their content hash) and
// cached. A save with several files opens as a gallery: arrows, ← / → keys
// and a strip of thumbnails to move between them.
import * as i18n from './i18n/index.js';

const HEX_SHA = /^[0-9a-f]{1,64}$/i;
const params = new URLSearchParams(location.search);
// f=sha:KIND,sha:KIND… (older links pass a single sha and kind).
const files = (params.get('f') ?? `${params.get('sha') ?? ''}:${params.get('kind') ?? 'FILE'}`)
  .split(',').filter(Boolean)
  .map((part) => { const [sha, kind = 'FILE'] = part.split(':'); return { sha: sha.toLowerCase(), kind }; })
  .filter((f) => HEX_SHA.test(f.sha));
let at = Math.min(Math.max(Number(params.get('i')) || 0, 0), Math.max(files.length - 1, 0));
const title = params.get('title') || 'PettiBox';
document.title = title;

const $ = (id) => document.getElementById(id);
const ICON = { IMAGE: '🖼', PDF: '📄', VIDEO: '🎬' };
const NAME_KEY = { IMAGE: 'viewer_photo', PDF: 'viewer_pdf', VIDEO: 'viewer_video' };
const MIME_EXT = {
  'image/jpeg': 'jpg', 'image/png': 'png', 'image/webp': 'webp', 'image/gif': 'gif',
  'application/pdf': 'pdf', 'video/mp4': 'mp4', 'video/webm': 'webm', 'text/plain': 'txt',
};

function reasonText(code) {
  const key = {
    missing: 'viewer_missing',
    signin: 'viewer_signin',
    damaged: 'viewer_damaged',
    invalid: 'viewer_invalid',
  }[code];
  return i18n.t(key ?? 'viewer_failed');
}

function downloadName(mime, index) {
  const base = title.replace(/[\\/:*?"<>|]+/g, '').trim().slice(0, 60) || 'pettibox-file';
  const suffix = files.length > 1 ? `-${index + 1}` : '';
  const ext = MIME_EXT[mime] ?? (mime?.split('/')[1]?.replace(/[^a-z0-9]/gi, '').slice(0, 8) || 'bin');
  return `${base}${suffix}.${ext}`;
}

/** sha → Promise<{ url, type } | { reason }>, so each file is fetched once. */
const loaded = new Map();
const blobUrls = new Set();
function load(sha) {
  if (!loaded.has(sha)) {
    loaded.set(sha, (async () => {
      try {
        const res = await chrome.runtime.sendMessage({ type: 'file', sha });
        if (res?.error) throw new Error(res.error);
        if (!res?.result?.ok) return { reason: reasonText(res?.result?.reason) };
        const hit = await (await caches.open('pettibox-files')).match(`https://files.pettibox.invalid/${sha}`);
        if (!hit) return { reason: i18n.t('viewer_failed') };
        const blob = await hit.blob();
        const url = URL.createObjectURL(blob);
        blobUrls.add(url);
        return { url, type: blob.type };
      } catch {
        loaded.delete(sha); // try again next time it's shown
        return { reason: i18n.t('viewer_offline') };
      }
    })());
  }
  return loaded.get(sha);
}

const make = (tag, props = {}, ...kids) => {
  const e = Object.assign(document.createElement(tag), props);
  e.append(...kids);
  return e;
};

async function show() {
  const f = files[at];
  $('count').textContent = files.length > 1 ? i18n.t('viewer_count', { at: at + 1, total: files.length }) : '';
  $('prev').hidden = $('next').hidden = files.length < 2;
  $('prev').disabled = at === 0;
  $('next').disabled = at === files.length - 1;
  for (const [i, t] of [...$('strip').children].entries()) t.classList.toggle('on', i === at);
  $('strip').children[at]?.scrollIntoView({ block: 'nearest', inline: 'center' });
  if (!f) { $('box').replaceChildren(make('p', { textContent: i18n.t('viewer_no_files') })); return; }

  $('box').replaceChildren(make('p', { textContent: i18n.t('loading') }));
  const shownFor = at;
  const got = await load(f.sha);
  if (shownFor !== at) return; // moved on meanwhile
  if (got.reason) {
    const retry = make('button', { textContent: i18n.t('try_again') });
    retry.addEventListener('click', () => { loaded.delete(f.sha); show(); });
    $('box').replaceChildren(make('p', { textContent: got.reason }), retry);
    return;
  }
  const actions = make('div', { className: 'file-actions' },
    make('a', { href: got.url, target: '_blank', rel: 'noopener', className: 'open', textContent: i18n.t('viewer_open_tab') }),
    make('a', { href: got.url, download: downloadName(got.type, at), className: 'open', textContent: i18n.t('viewer_download') }),
  );
  if (f.kind === 'IMAGE' || got.type.startsWith('image/')) {
    $('box').replaceChildren(make('img', { src: got.url, alt: `${title}, ${i18n.t('viewer_photo')} ${at + 1}` }), actions);
  } else if (f.kind === 'PDF' || got.type === 'application/pdf') {
    $('box').replaceChildren(make('iframe', { src: got.url, title: `${title}, ${i18n.t('viewer_pdf')}` }), actions);
  } else if (f.kind === 'VIDEO' || got.type.startsWith('video/')) {
    $('box').replaceChildren(make('video', { src: got.url, controls: true }), actions);
  } else {
    $('box').replaceChildren(make('p', { textContent: i18n.t('viewer_cant_show') }), actions);
  }
}

function go(i) {
  if (i < 0 || i >= files.length || i === at) return;
  at = i;
  show();
}

// Thumbnail strip: photos load lazily as they scroll into view.
const lazyTile = new IntersectionObserver((entries) => {
  for (const e of entries) {
    if (!e.isIntersecting) continue;
    lazyTile.unobserve(e.target);
    const sha = e.target.dataset.sha;
    load(sha).then((got) => { if (got.url) e.target.replaceChildren(make('img', { src: got.url, alt: '' })); });
  }
}, { root: $('strip'), rootMargin: '160px' });

// Back to the library: the side panel opens beside this tab, so the file stays
// in view. Chrome only opens it straight from a click, so the window is
// looked up beforehand and the call isn't delayed by an await.
let windowId = null;
chrome.tabs?.getCurrent?.().then((t) => { windowId = t?.windowId ?? null; }).catch(() => {});

function openLibrary() {
  const fallback = () => chrome.action?.openPopup?.()
    ?? Promise.reject(new Error('no popup'));
  const inTab = () => chrome.tabs.create({ url: chrome.runtime.getURL('popup.html?mode=panel') });
  const panel = typeof chrome.sidebarAction?.open === 'function' ? chrome.sidebarAction.open() // Firefox
    : windowId != null && typeof chrome.sidePanel?.open === 'function'
    ? chrome.sidePanel.open({ windowId })
    : Promise.reject(new Error('no side panel'));
  panel.catch(() => Promise.resolve(fallback()).catch(inTab)).catch(() => {});
}

async function boot() {
  $('home').addEventListener('click', openLibrary);
  await i18n.init();
  if (files.length > 1) {
    $('strip').hidden = false;
    $('strip').replaceChildren(...files.map((f, i) => {
      const label = i18n.t(NAME_KEY[f.kind] ?? 'viewer_file');
      const b = make('button', { className: 'tile', title: `${label} ${i + 1}`, textContent: ICON[f.kind] ?? '📎' });
      b.addEventListener('click', () => go(i));
      if (f.kind === 'IMAGE') {
        b.dataset.sha = f.sha;
        lazyTile.observe(b);
      }
      return b;
    }));
  }
  $('title').textContent = title;
  $('prev').addEventListener('click', () => go(at - 1));
  $('next').addEventListener('click', () => go(at + 1));
  document.addEventListener('keydown', (e) => {
    const rtl = i18n.isRtl();
    if (e.key === 'ArrowLeft') go(at + (rtl ? 1 : -1));
    if (e.key === 'ArrowRight') go(at + (rtl ? -1 : 1));
  });
  window.addEventListener('pagehide', () => {
    for (const url of blobUrls) URL.revokeObjectURL(url);
    blobUrls.clear();
  });
  show();
}

boot();
