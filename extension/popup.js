// The toolbar popup: the page you're on (save it in one tap, or see where it's
// saved and move it), then search the library. Every change goes to the
// background worker, which owns the library and sync.

const $ = (id) => document.getElementById(id);
const ask = async (type, args = {}) => {
  const res = await chrome.runtime.sendMessage({ type, ...args });
  if (res?.error) throw new Error(res.error);
  return res?.result;
};

// Localization bridge: popup-boot.js populates globalThis.PettiI18n in Chrome;
// headless unit tests fall back cleanly to English without ES module imports.
const EN_FALLBACK = {
  not_synced_yet: 'not synced yet',
  synced_just_now: 'synced just now',
  synced_min_ago: 'synced {n} min ago',
  synced_h_ago: 'synced {n} h ago',
  synced_d_ago: 'synced {n} d ago',
  signed_in: 'Signed in',
  not_signed_in: 'Not signed in',
  changes_waiting_prefix: 'changes waiting · ',
  review_text: 'Another device wants to remove or archive {n} saves. Nothing has changed here yet.',
  review_several: 'several',
  none: 'None',
  new_collection_option: '+ New collection…',
  all_collections: 'All collections',
  saved_to_line: 'Saved to {col} · {date}',
  saved_line: 'Saved · {date}',
  no_collection: 'No collection',
  save: 'Save',
  attention_showing: 'Showing saves that need your choice · Show all',
  attention_one: '1 save edited on 2 devices needs your choice',
  attention_other: '{n} saves edited on 2 devices need your choice',
  show_more: 'Show more ({n} left)',
  empty_trash: 'Nothing in Recently deleted.',
  empty_arch: 'Nothing archived.',
  empty_match: 'Nothing matched.',
  empty_library: 'Nothing here yet.',
  meta_note: 'note',
  meta_files_one: '1 file',
  meta_files_other: '{n} files',
  row_conflict_flag: 'Edited on 2 devices: tap Edit to pick one',
  copy_link: 'Copy link',
  restore: 'Restore',
  edit: 'Edit',
  edit_save_title: 'Edit save',
  new_note_title: 'New note',
  open_pdf: 'Open PDF',
  open_photo: 'Open photo',
  open_file: 'Open file',
  title: 'Title',
  note: 'Note',
  link: 'Link',
  conflict_field_title: '{field} edited on 2 devices',
  conflict_shown: 'Shown now',
  conflict_other: 'Other',
  conflict_keep: 'Keep',
  conflict_use: 'Use this',
  conflict_empty: '(empty)',
  conflict_checking: 'Checking whether another device already chose…',
  conflict_settled: 'Already chosen on another device. Nothing to pick here.',
  untitled: 'Untitled',
  signing_in: 'Signing in…',
  signin_btn: 'Sign in with Google',
  signin_cancelled: 'Sign-in was cancelled. Please try again.',
  syncing_drive: 'Syncing with Google Drive…',
  note_empty_error: 'Write a title or note first.',
  shortcut_hint: '{shortcut} saves without opening this',
  theme_light: 'Light',
  theme_dark: 'Dark',
};

function t(key, vars = null) {
  const api = globalThis.PettiI18n;
  if (api?.t) return api.t(key, vars);
  let str = EN_FALLBACK[key] ?? key;
  if (vars) for (const [k, v] of Object.entries(vars)) str = str.replaceAll(`{${k}}`, String(v ?? ''));
  return str;
}

function colLabel(col) {
  if (!col) return '';
  return globalThis.PettiI18n?.collectionDisplayName?.(col) ?? col.name;
}

function langCode() {
  return globalThis.PettiI18n?.currentCode?.() || undefined;
}

let library = { items: [], collections: [] };
let colMap = new Map();
let filter = 'all';
let colFilter = '';
let typeFilter = '';
let tab = null;
let saved = null; // the save holding this page, if any
let editing = null;
let creatingNote = false;
let editedFrom = null; // the editor's values when it opened
let pageRender = 0;
const PAGE = 200;
let shown = PAGE; // how many results the list shows; "Show more" adds a page
const isPanel = typeof location !== 'undefined' && new URLSearchParams(location.search).get('mode') === 'panel';
if (isPanel) document.body?.classList?.add('panel');

// ── Helpers ──────────────────────────────────────────────────────────────

function ago(ts) {
  if (!ts) return t('not_synced_yet');
  const s = Math.round((Date.now() - ts) / 1000);
  if (s < 60) return t('synced_just_now');
  if (s < 3600) return t('synced_min_ago', { n: Math.round(s / 60) });
  if (s < 86400) return t('synced_h_ago', { n: Math.round(s / 3600) });
  return t('synced_d_ago', { n: Math.round(s / 86400) });
}
const day = (ts) => new Date(ts).toLocaleDateString(langCode(), { day: 'numeric', month: 'short', year: 'numeric' });
const safeHttpUrl = (url) => typeof url === 'string' && /^https?:/i.test(url.trim());
function host(url) {
  try { return new URL(url).host.replace(/^www\./, ''); } catch { return url ?? ''; }
}
const colOf = (id) => colMap.get(id) ?? library.collections.find((c) => c.id === id);
const tagsOf = (text) => text.split(',').map((t) => t.trim()).filter(Boolean);
function el(tag, props = {}, ...kids) {
  const e = Object.assign(document.createElement(tag), props);
  e.append(...kids);
  return e;
}
/** Firefox, whose sidebar stands in for Chrome's side panel. */
const hasSidebar = typeof chrome.sidebarAction?.open === 'function';
const TYPE_ICON = { IMAGE: '🖼', PDF: '📄', FILE: '📎', NOTE: '📝', LINK: '🔗', VIDEO: '🎬' };

/** A picture to show for a save: its card picture, or the photo itself when small enough. */
function pictureOf(item) {
  if (item.thumb) return { sha: item.thumb, max: 2_000_000 };
  const first = item.files[0];
  if (item.type === 'IMAGE' && first?.kind === 'IMAGE') return { sha: first.sha, max: 3_000_000 };
  return null;
}

const objectUrls = new Map();
async function fileUrl(sha, maxBytes) {
  if (objectUrls.has(sha)) return objectUrls.get(sha);
  const got = await ask('file', { sha, maxBytes }).catch(() => null);
  if (!got?.ok) return null;
  const hit = await (await caches.open('pettibox-files')).match(`https://files.pettibox.invalid/${sha}`);
  if (!hit) return null;
  const url = URL.createObjectURL(await hit.blob());
  objectUrls.set(sha, url);
  return url;
}

// Pictures load only as rows scroll into view.
const lazy = new IntersectionObserver((entries) => {
  for (const e of entries) {
    if (!e.isIntersecting) continue;
    lazy.unobserve(e.target);
    const { sha, max } = e.target.dataset;
    fileUrl(sha, Number(max)).then((url) => {
      if (!url) return;
      e.target.replaceChildren(el('img', { src: url, alt: '' }));
    });
  }
}, { rootMargin: '120px' });

function thumbFor(item) {
  const box = el('div', { className: 'thumb', textContent: TYPE_ICON[item.type] ?? '🔗' });
  const pic = pictureOf(item);
  if (pic) {
    box.dataset.sha = pic.sha;
    box.dataset.max = pic.max;
    lazy.observe(box);
  }
  if (item.files.length > 1) {
    const n = el('span', { className: 'count', textContent: String(item.files.length), title: `${item.files.length} files` });
    return el('div', { className: 'thumb-wrap' }, box, n);
  }
  return box;
}

/** Opens a save's files in the viewer, at file [at]; it pages through all of them. */
function openFiles(item, at = 0) {
  const q = new URLSearchParams({ f: item.files.map((f) => `${f.sha}:${f.kind}`).join(','), i: String(at), title: item.title ?? '' });
  chrome.tabs.create({ url: chrome.runtime.getURL(`viewer.html?${q}`) });
}

// ── State ────────────────────────────────────────────────────────────────

let currentTheme = 'system';

function syncThemeButton() {
  const btn = $('theme-toggle');
  if (!btn) return;
  const effective = globalThis.PettiI18n?.effectiveTheme?.(currentTheme) ?? (currentTheme === 'dark' ? 'dark' : 'light');
  btn.textContent = effective === 'dark' ? '☀' : '☾';
  btn.title = effective === 'dark' ? t('theme_light') : t('theme_dark');
  btn.setAttribute?.('aria-label', btn.title);
}

async function showState() {
  const s = await ask('state');
  currentTheme = s.theme ?? 'system';
  globalThis.PettiI18n?.applyTheme?.(currentTheme);
  syncThemeButton();
  $('signin').hidden = s.signedIn && !s.needs;
  $('app').hidden = false;
  $('account').textContent = s.signedIn ? (s.account || t('signed_in')) : t('not_signed_in');
  const status = $('status');
  status.classList.toggle('err', !!s.lastError);
  status.textContent = s.lastError ? s.lastError : (s.waiting ? t('changes_waiting_prefix') : '') + ago(s.lastSyncAt);
  status.title = status.textContent;
  $('review').hidden = s.needs !== 'review';
  $('review-text').textContent = t('review_text', { n: s.pendingReview || t('review_several') });
  // The review card says it all; don't repeat it as an error.
  $('error').hidden = !s.lastError || s.needs === 'review';
  $('error').textContent = s.lastError || '';
  return s;
}

/**
 * Fills in lists a save may lack, so the popup never breaks on one: for
 * instance while Chrome still runs an older background worker after an
 * update, until the extension is reloaded.
 */
function normalize(item) {
  const n = { ...item, files: item.files ?? [], tags: item.tags ?? [], conflicts: item.conflicts ?? [] };
  const col = colMap.get(n.cat);
  n._hay = [n.title, n.url, n.notes, n.ocr, ...n.tags, col?.name, colLabel(col)].join(' ').toLowerCase();
  return n;
}

const NEW_COL = '__new__';

function populateCollectionSelect(id, desired) {
  const sel = $(id);
  if (!sel) return;
  const keep = desired !== undefined ? desired : (sel.value ?? '');
  const opts = [
    el('option', { value: '', textContent: t('none') }),
    ...library.collections.map((c) => el('option', { value: c.name, textContent: `${c.emoji} ${colLabel(c)}` })),
    el('option', { value: NEW_COL, textContent: t('new_collection_option') }),
  ];
  if (keep && keep !== NEW_COL && !library.collections.some((c) => c.name === keep)) {
    opts.splice(opts.length - 1, 0, el('option', { value: keep, textContent: keep }));
  }
  sel.replaceChildren(...opts);
  sel.value = keep;
}

function setCollectionPicker(prefix, name = '') {
  populateCollectionSelect(`${prefix}-col`, name);
  const input = $(`${prefix}-col-new`);
  if (input) {
    input.value = '';
    input.hidden = true;
  }
}

function selectedCollectionName(prefix) {
  const val = $(`${prefix}-col`)?.value ?? '';
  if (val === NEW_COL) return ($(`${prefix}-col-new`)?.value ?? '').trim();
  return val.trim();
}

async function loadLibrary() {
  library = await ask('library', { trash: filter === 'trash' });
  library.collections ??= [];
  colMap = new Map(library.collections.map((c) => [c.id, c]));
  library.items = (library.items ?? []).map(normalize);
  populateCollectionSelect('save-col');
  populateCollectionSelect('edit-col');
  const colSel = $('filter-col');
  if (colSel) {
    if (colFilter && !colMap.has(colFilter)) colFilter = '';
    colSel.replaceChildren(
      el('option', { value: '', textContent: t('all_collections') }),
      ...library.collections.map((c) => el('option', { value: c.id, textContent: `${c.emoji} ${colLabel(c)}`, selected: c.id === colFilter })),
    );
    colSel.value = colFilter;
  }
  render();
}

/** Collections used most recently first, then the rest, up to [n]. */
function recentCollections(n) {
  const order = [];
  for (const item of [...library.items].sort((a, b) => b.updated - a.updated)) {
    if (item.cat && !order.includes(item.cat)) order.push(item.cat);
  }
  for (const c of library.collections) if (!order.includes(c.id)) order.push(c.id);
  return order.slice(0, n).map(colOf).filter(Boolean);
}

// ── The page you're on ───────────────────────────────────────────────────

async function showPage() {
  const renderId = ++pageRender;
  [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  const url = tab?.url ?? '';
  if (!/^https?:/i.test(url)) { $('page').hidden = true; return; }
  $('page').hidden = false;
  let path = '';
  try { path = new URL(url).pathname.replace(/\/$/, ''); } catch { /* ignore invalid URL */ }
  $('page-url').textContent = host(url) + path;
  $('page-url').title = url;
  // Firefox has no /_favicon/ but hands over the tab's icon itself. Only an inline one is used:
  // loading a web address from here would tell the site.
  const icon = !hasSidebar ? chrome.runtime.getURL(`/_favicon/?pageUrl=${encodeURIComponent(url)}&size=32`)
    : (/^data:image\//i.test(tab.favIconUrl ?? '') ? tab.favIconUrl : null);
  $('page-pic').replaceChildren(icon ? el('img', { id: 'page-favicon', alt: '', src: icon }) : el('span', { textContent: TYPE_ICON.LINK }));
  saved = await ask('savedPage', { url }).catch(() => null);
  if (saved) saved = normalize(saved);
  if (document.activeElement !== $('page-title')) $('page-title').value = saved?.title ?? tab.title ?? url;
  $('page-new').hidden = !!saved;
  $('page-saved').hidden = !saved || saved.trashed;
  $('page-trash').hidden = !saved?.trashed;

  if (saved) {
    const pic = pictureOf(saved);
    if (pic) fileUrl(pic.sha, pic.max).then((src) => { if (src && renderId === pageRender) $('page-pic').replaceChildren(el('img', { src, className: 'cover', alt: '' })); });
    const col = colOf(saved.cat);
    $('saved-line').textContent = col
      ? t('saved_to_line', { col: `${col.emoji} ${colLabel(col)}`, date: day(saved.created) })
      : t('saved_line', { date: day(saved.created) });
    $('move-chips').replaceChildren(
      ...recentCollections(6).map((c) => chip(`${c.emoji} ${colLabel(c)}`, () => move(c.id), c.id === saved.cat ? 'current' : '')),
      ...(saved.cat ? [chip(t('no_collection'), () => move(null))] : []),
    );
  } else {
    $('save-chips').replaceChildren(
      chip(t('save'), () => save({}), 'lead'),
      ...recentCollections(5).map((c) => chip(`${c.emoji} ${colLabel(c)}`, () => save({ cat: c.id }))),
    );
  }
}

function chip(label, onClick, cls = '') {
  const b = el('button', { textContent: label, className: cls });
  b.addEventListener('click', guard(async () => {
    b.disabled = true;
    try { await onClick(); } finally { b.disabled = false; }
  }));
  return b;
}

/** Wraps a handler so any failure is shown, never swallowed. */
function guard(fn) {
  return async (...args) => {
    try {
      await fn(...args);
    } catch (e) {
      showError(e);
    }
  };
}

async function save({ cat = null, colName = '', tags = [], notes = '' }) {
  await ask('save', { url: tab.url, title: $('page-title').value.trim() || tab.title, cat, colName, tags, notes });
  await loadLibrary();
  await showPage();
  await showState();
}

async function move(catId) {
  await ask('update', { id: saved.id, changes: { cat: catId } });
  await loadLibrary();
  await showPage();
}

// ── Library ──────────────────────────────────────────────────────────────

function render() {
  const words = $('search').value.toLowerCase().split(/\s+/).filter(Boolean);
  let items = library.items;
  // The bar at the top: saves edited on two devices, waiting for a choice.
  const waiting = library.items.filter((i) => i.conflicts.length > 0).length;
  $('attention').hidden = waiting === 0 || filter === 'trash';
  $('attention-text').textContent = filter === 'choose'
    ? t('attention_showing')
    : (waiting === 1 ? t('attention_one') : t('attention_other', { n: waiting }));
  if (filter === 'choose') items = items.filter((i) => i.conflicts.length > 0);
  // Like the phone: archived saves only show under Archive.
  if (filter === 'arch') items = items.filter((i) => i.arch);
  else if (filter !== 'trash' && filter !== 'choose') items = items.filter((i) => !i.arch);
  if (filter === 'fav') items = items.filter((i) => i.fav);
  if (colFilter) items = items.filter((i) => i.cat === colFilter);
  if (typeFilter) items = items.filter((i) => i.type === typeFilter);
  if (words.length) {
    items = items.filter((i) => {
      const hay = i._hay ?? [i.title, i.url, i.notes, i.ocr, ...i.tags, colOf(i.cat)?.name, colLabel(colOf(i.cat))].join(' ').toLowerCase();
      return words.every((w) => hay.includes(w));
    });
  }
  const rows = items.slice(0, shown).map(row);
  if (items.length > shown) {
    rows.push(el('li', { className: 'more' },
      chip(t('show_more', { n: items.length - shown }), () => { shown += PAGE; render(); })));
  }
  $('results').replaceChildren(...rows);
  const empty = $('empty');
  empty.hidden = items.length > 0;
  empty.textContent = filter === 'trash' ? t('empty_trash')
    : filter === 'arch' ? t('empty_arch')
    : (words.length || colFilter || typeFilter) ? t('empty_match') : t('empty_library');
}

function openItem(item, background = false) {
  if (safeHttpUrl(item.url)) chrome.tabs.create({ url: item.url, active: !background });
  else if (item.files.length) openFiles(item);
  else openEditor(item);
}

function row(item) {
  const col = colOf(item.cat);
  const filesLabel = item.files.length === 1 ? t('meta_files_one') : t('meta_files_other', { n: item.files.length });
  const meta = [col ? `${col.emoji} ${colLabel(col)}` : null, item.url ? host(item.url) : (item.files.length ? filesLabel : t('meta_note')), ...item.tags.map((t) => '#' + t)]
    .filter(Boolean).join(' · ');
  const prefix = (item.pin ? '📌 ' : '') + (item.fav ? '♥ ' : '');
  const main = el('div', { className: 'main' },
    el('div', { className: 'title', textContent: prefix + item.title }),
    el('div', { className: 'meta', textContent: meta }));
  if (item.conflicts.length) main.append(el('div', { className: 'flag', textContent: t('row_conflict_flag') }));
  main.addEventListener('click', (e) => openItem(item, !!(e?.ctrlKey || e?.metaKey || e?.shiftKey)));
  main.addEventListener('auxclick', (e) => {
    if (e?.button === 1) { e.preventDefault?.(); openItem(item, true); }
  });
  const actions = el('div', { className: 'row-actions' });
  if (safeHttpUrl(item.url) && filter !== 'trash') {
    const copy = el('button', { className: 'copy-btn', textContent: '⧉', title: t('copy_link'), ariaLabel: t('copy_link') });
    copy.addEventListener('click', guard(async (e) => {
      e?.stopPropagation?.();
      await navigator?.clipboard?.writeText?.(item.url);
      copy.textContent = '✓';
      if (typeof setTimeout === 'function') setTimeout(() => { copy.textContent = '⧉'; }, 1200);
    }));
    actions.append(copy);
  }
  actions.append(filter === 'trash'
    ? chip(t('restore'), async () => { await ask('restore', { id: item.id }); await loadLibrary(); })
    : chip(t('edit'), () => openEditor(item)));
  const li = el('li', {}, thumbFor(item), main, actions);
  if (item.conflicts.length) {
    li.classList.add('needs-choice');
    li.prepend(el('span', { className: 'pulse', title: t('row_conflict_flag'), ariaLabel: t('row_conflict_flag') }));
  }
  return li;
}

// ── Editor ───────────────────────────────────────────────────────────────

function openEditor(item) {
  creatingNote = false;
  editing = item;
  $('sheet-title').textContent = t('edit_save_title');
  $('edit-url-field').hidden = false;
  $('edit-checks').hidden = false;
  $('edit-delete').hidden = false;
  $('edit-title').value = item.title;
  $('edit-url').value = item.url ?? '';
  setCollectionPicker('edit', colOf(item.cat)?.name ?? '');
  $('edit-tags').value = item.tags.join(', ');
  $('edit-note').value = item.notes ?? '';
  $('edit-fav').checked = !!item.fav;
  $('edit-pin').checked = !!item.pin;
  $('edit-arch').checked = !!item.arch;
  $('edit-files').replaceChildren(...item.files.map((f, i) => {
    const label = f.kind === 'PDF' ? t('open_pdf') : f.kind === 'IMAGE' ? t('open_photo') : t('open_file');
    return chip(`${TYPE_ICON[f.kind] ?? '📎'} ${label}${item.files.length > 1 ? ` ${i + 1}` : ''}`, () => openFiles(item, i));
  }));
  showConflicts(item);
  if (item.conflicts.length) recheckConflicts(item.id);
  editedFrom = editorValues();
  $('sheet').hidden = false;
  $('edit-title').focus();
}

function openNewNote() {
  creatingNote = true;
  editing = null;
  $('sheet-title').textContent = t('new_note_title');
  $('edit-url-field').hidden = true;
  $('edit-checks').hidden = true;
  $('edit-delete').hidden = true;
  $('conflicts').replaceChildren();
  $('edit-files').replaceChildren();
  $('edit-title').value = '';
  $('edit-url').value = '';
  setCollectionPicker('edit', colFilter ? (colOf(colFilter)?.name ?? '') : '');
  $('edit-tags').value = '';
  $('edit-note').value = '';
  $('edit-fav').checked = false;
  $('edit-pin').checked = false;
  $('edit-arch').checked = false;
  editedFrom = editorValues();
  $('sheet').hidden = false;
  $('edit-note').focus();
}

function closeSheet() {
  $('sheet').hidden = true;
  editing = null;
  creatingNote = false;
}

/**
 * The "edited on 2 devices" choices. A choice made on any one device settles
 * it everywhere, so before asking (and again before applying) this browser
 * syncs: if another device already chose, nothing more is asked.
 */
function showConflicts(item, note = '') {
  const parts = item.conflicts.map((c) => {
    const label = { title: t('title'), notes: t('note'), url: t('link') }[c.field] ?? c.field;
    return el('div', { className: 'conflict' },
      el('b', { textContent: t('conflict_field_title', { field: label }) }),
      version(t('conflict_shown'), c.shown, t('conflict_keep'), () => choose(item.id, c.field, null)),
      ...c.others.map((o) => version(t('conflict_other'), o, t('conflict_use'), () => choose(item.id, c.field, o))));
  });
  if (note) parts.unshift(el('div', { className: 'conflict settled', textContent: note }));
  $('conflicts').replaceChildren(...parts);
}

/** Syncs, then returns the save as it is now (or null). */
async function fresh(id) {
  await ask('sync').catch(() => null);
  await loadLibrary();
  return library.items.find((i) => i.id === id) ?? null;
}

async function recheckConflicts(id) {
  const before = editing;
  $('conflicts').prepend(el('div', { className: 'conflict settled', textContent: t('conflict_checking') }));
  const now = await fresh(id);
  if (editing !== before || !now) return; // editor closed or switched meanwhile
  if (now.conflicts.length === 0) {
    // Untouched form: show the chosen values. Otherwise keep what's typed.
    const untouched = JSON.stringify(editorValues()) === JSON.stringify(editedFrom);
    if (untouched) openEditor(now);
    showConflicts(now, t('conflict_settled'));
  } else {
    editing = now;
    showConflicts(now);
  }
}

/** Keep the shown value ([pick] null) or use [pick], unless it was settled meanwhile. */
async function choose(id, field, pick) {
  const now = await fresh(id);
  const still = now?.conflicts.find((c) => c.field === field);
  if (!still) {
    if (now) showConflicts(now, t('conflict_settled'));
    return;
  }
  if (pick === null) await ask('keepShown', { id, field });
  else await ask('update', { id, changes: { [field]: pick } });
  await done();
}

/** What the editor's fields say now. */
function editorValues() {
  return {
    title: $('edit-title').value.trim() || t('untitled'),
    url: $('edit-url').value.trim(),
    notes: $('edit-note').value,
    fav: !!$('edit-fav').checked,
    pin: !!$('edit-pin').checked,
    arch: !!$('edit-arch').checked,
    tags: tagsOf($('edit-tags').value).join(','),
    col: selectedCollectionName('edit'),
  };
}

function version(label, text, action, onClick) {
  return el('div', { className: 'v' },
    el('span', { textContent: `${label}: ${text ?? t('conflict_empty')}`, title: text ?? '' }),
    chip(action, onClick));
}

async function done() {
  closeSheet();
  await loadLibrary();
  await showPage();
  await showState();
}

// ── Wiring ───────────────────────────────────────────────────────────────

$('signin-btn').addEventListener('click', async () => {
  $('signin-btn').disabled = true;
  $('signin-btn').textContent = t('signing_in');
  try {
    const out = await ask('signIn');
    if (!out?.ok) throw new Error(t('signin_cancelled'));
    await start();
  } catch (e) {
    showError(e);
  } finally {
    $('signin-btn').textContent = t('signin_btn');
    $('signin-btn').disabled = false;
  }
});

function showError(e) {
  $('error').hidden = false;
  $('error').textContent = e?.message ?? String(e);
  $('status').classList.add('err');
  $('status').textContent = e?.message ?? String(e);
  $('status').title = $('status').textContent;
}

async function runSync() {
  $('sync').classList.add('spin');
  $('sync').disabled = true;
  $('status').classList.remove('err');
  $('status').textContent = t('syncing_drive');
  $('error').hidden = true;
  try {
    await ask('sync');
    await loadLibrary();
    await showPage();
    await showState();
  } catch (e) {
    showError(e);
  } finally {
    $('sync').classList.remove('spin');
    $('sync').disabled = false;
  }
}

$('sync').addEventListener('click', runSync);

$('theme-toggle')?.addEventListener('click', guard(async () => {
  const effective = globalThis.PettiI18n?.effectiveTheme?.(currentTheme) ?? (currentTheme === 'dark' ? 'dark' : 'light');
  const next = effective === 'dark' ? 'light' : 'dark';
  currentTheme = next;
  globalThis.PettiI18n?.applyTheme?.(next);
  syncThemeButton();
  await ask('setTheme', { theme: next });
}));

if (!isPanel && hasSidebar) {
  $('open-panel').hidden = false;
  $('open-panel').addEventListener('click', guard(async () => {
    await chrome.sidebarAction.open(); // first: Firefox only allows it straight from the click
    window.close();
  }));
} else if (!isPanel && typeof chrome.sidePanel?.open === 'function') {
  $('open-panel').hidden = false;
  $('open-panel').addEventListener('click', guard(async () => {
    const [active] = await chrome.tabs.query({ active: true, currentWindow: true });
    if (active?.windowId != null) {
      await chrome.sidePanel.open({ windowId: active.windowId });
      if (typeof window !== 'undefined') window.close();
    }
  }));
}

$('page-title').addEventListener('keydown', guard(async (e) => {
  if (e.key !== 'Enter') return;
  e.preventDefault();
  if (saved) {
    const nextTitle = $('page-title').value.trim() || saved.title;
    if (nextTitle !== saved.title) {
      saved.title = nextTitle;
      await ask('update', { id: saved.id, changes: { title: nextTitle } });
      await loadLibrary();
    }
  } else {
    await save({});
  }
}));
$('page-title').addEventListener('blur', guard(async () => {
  const t = $('page-title').value.trim();
  if (saved && t && t !== saved.title) {
    saved.title = t;
    await ask('update', { id: saved.id, changes: { title: t } });
    await loadLibrary();
  }
}));

for (const prefix of ['save', 'edit']) {
  $(`${prefix}-col`).addEventListener('change', () => {
    const input = $(`${prefix}-col-new`);
    const isNew = $(`${prefix}-col`).value === NEW_COL;
    input.hidden = !isNew;
    if (isNew) input.focus();
    else input.value = '';
  });
}

$('save-btn').addEventListener('click', guard(async () => {
  await save({
    colName: selectedCollectionName('save'),
    tags: tagsOf($('save-tags').value),
    notes: $('save-note').value,
  });
  setCollectionPicker('save', '');
  $('save-tags').value = '';
  $('save-note').value = '';
}));
$('saved-edit').addEventListener('click', () => saved && openEditor(saved));
$('restore-btn').addEventListener('click', guard(async () => { await ask('restore', { id: saved.id }); await done(); }));
$('new-note').addEventListener('click', openNewNote);

let searchTimer = null;
$('search').addEventListener('input', () => {
  shown = PAGE;
  if (typeof setTimeout !== 'function' || !$('search').value) {
    if (typeof clearTimeout === 'function') clearTimeout(searchTimer);
    render();
    return;
  }
  clearTimeout(searchTimer);
  searchTimer = setTimeout(render, 80);
});
$('filter-col').addEventListener('change', (e) => { colFilter = e.target.value; shown = PAGE; render(); });
$('filter-type').addEventListener('change', (e) => { typeFilter = e.target.value; shown = PAGE; render(); });
// The attention bar shows just the saves that need a choice, and back.
$('attention').addEventListener('click', guard(async () => {
  filter = filter === 'choose' ? 'all' : 'choose';
  document.querySelectorAll('.filters .chip').forEach((x) => x.classList.toggle('on', x.dataset.filter === filter));
  shown = PAGE;
  render();
}));
for (const c of document.querySelectorAll('.filters .chip')) {
  c.addEventListener('click', guard(async () => {
    document.querySelectorAll('.filters .chip').forEach((x) => x.classList.toggle('on', x === c));
    filter = c.dataset.filter;
    shown = PAGE;
    await loadLibrary();
  }));
}

// "Another device wants to remove N saves": the choice goes to the worker.
for (const [id, keep] of [['review-keep', true], ['review-apply', false]]) {
  $(id).addEventListener('click', guard(async () => {
    $('review').hidden = true;
    await ask('review', { keep });
    await loadLibrary();
    await showPage();
    await showState();
  }));
}

$('edit-cancel').addEventListener('click', closeSheet);
$('sheet').addEventListener('click', (e) => { if (e.target === $('sheet')) closeSheet(); });
// Sends only what was changed in the editor, so a value that synced in from
// another device while it was open isn't overwritten with the old one.
async function saveEditor() {
  if (creatingNote) {
    const title = $('edit-title').value.trim();
    const notes = $('edit-note').value.trim();
    if (!title && !notes) { showError(new Error(t('note_empty_error'))); return; }
    await ask('saveNote', {
      title,
      notes,
      colName: selectedCollectionName('edit'),
      tags: tagsOf($('edit-tags').value),
    });
    await done();
    return;
  }
  if (!editing) return;
  const now = editorValues();
  const changes = {};
  for (const f of ['title', 'url', 'notes', 'fav', 'pin', 'arch']) if (now[f] !== editedFrom[f]) changes[f] = now[f];
  if (now.tags !== editedFrom.tags) changes.tags = tagsOf($('edit-tags').value);
  const msg = { id: editing.id, changes };
  if (now.col !== editedFrom.col) msg.colName = now.col;
  if (Object.keys(changes).length || 'colName' in msg) await ask('update', msg);
  await done();
}
$('edit-save').addEventListener('click', guard(saveEditor));
$('edit-delete').addEventListener('click', guard(async () => {
  if (!editing) return;
  await ask('trash', { id: editing.id });
  await done();
}));
document.addEventListener?.('keydown', guard(async (e) => {
  if ($('sheet').hidden) return;
  if (e.key === 'Escape') { e.preventDefault(); closeSheet(); }
  else if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); await saveEditor(); }
}));
$('options').addEventListener('click', (e) => { e.preventDefault(); chrome.runtime.openOptionsPage(); });
$('where').addEventListener('click', (e) => { e.preventDefault(); chrome.tabs.create({ url: chrome.runtime.getURL('options.html#where') }); });

if (typeof chrome.commands?.getAll === 'function') {
  chrome.commands.getAll().then((cmds) => {
    const sc = cmds?.find((c) => c.name === 'save-page')?.shortcut;
    const hint = $('shortcut-hint');
    if (!hint) return;
    if (sc) hint.textContent = t('shortcut_hint', { shortcut: sc });
    else hint.hidden = true;
  }).catch(() => {});
}

// Refreshes only what changed: a sync writes many shards in a row, so the
// list is rebuilt once after they settle, and settings only redraw the header.
let refreshTimer = null;
let pendingMeta = false;
let pendingLibrary = false;
let pendingLang = false;
chrome.storage?.onChanged?.addListener?.((changes, area) => {
  if (area && area !== 'local') return;
  if (typeof setTimeout !== 'function') return;
  for (const [key, change] of Object.entries(changes ?? {})) {
    if (key === 'meta') {
      pendingMeta = true;
      if ((change?.oldValue?.lang ?? '') !== (change?.newValue?.lang ?? '')) pendingLang = true;
    } else if (key.startsWith('shard:')) {
      pendingLibrary = true; // saves and collections
    }
  }
  if (!pendingMeta && !pendingLibrary) return;
  clearTimeout(refreshTimer);
  refreshTimer = setTimeout(async () => {
    const meta = pendingMeta;
    const lib = pendingLibrary || pendingLang;
    const lang = pendingLang;
    pendingMeta = pendingLibrary = pendingLang = false;
    if (lang) {
      await globalThis.PettiI18n?.init?.().catch(() => {});
      globalThis.PettiI18n?.applyDom?.(document);
    }
    if (meta || lang) void showState().catch(() => {});
    if (lib) {
      await loadLibrary().catch(() => {});
      void showPage().catch(() => {});
    }
  }, 300);
});

if (isPanel) {
  chrome.tabs?.onActivated?.addListener?.(() => { void showPage().catch(() => {}); });
  chrome.tabs?.onUpdated?.addListener?.((_id, info, t) => {
    if (t?.active && (info.url || info.status === 'complete')) void showPage().catch(() => {});
  });
}

if (typeof window !== 'undefined') {
  window.addEventListener('pagehide', () => {
    for (const url of objectUrls.values()) URL.revokeObjectURL(url);
    objectUrls.clear();
  });
}

async function start() {
  try {
    const s = await showState();
    await loadLibrary();
    await showPage();
    if (!s.signedIn || s.needs) return;
    // Opening the popup syncs, so what's shown catches up within a moment.
    void runSync();
  } catch (e) {
    showError(e);
  }
}

start();
