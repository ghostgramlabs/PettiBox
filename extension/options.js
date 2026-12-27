import * as i18n from './i18n/index.js';
import { BROWSER_NAME } from './browser.js';

const $ = (id) => document.getElementById(id);
const ask = async (type, args = {}) => {
  const res = await chrome.runtime.sendMessage({ type, ...args });
  if (res?.error) throw new Error(res.error);
  return res?.result;
};

function when(ts) {
  return ts ? new Date(ts).toLocaleString(i18n.currentCode()) : i18n.t('never');
}

function renderLanguageSelect(selectedTag) {
  const sel = $('language');
  sel.replaceChildren(...i18n.LANGUAGES.map((l) => {
    const o = document.createElement('option');
    o.value = l.tag;
    o.textContent = l.tag === '' ? i18n.t('language_system') : l.name;
    o.selected = l.tag === selectedTag;
    return o;
  }));
  sel.value = selectedTag;
}

async function refresh() {
  const s = await ask('state');
  i18n.applyTheme(s.theme ?? 'system');
  await i18n.setLanguage(s.lang ?? '');
  i18n.applyDom(document);
  document.title = i18n.t('options_title');
  renderLanguageSelect(s.lang ?? '');
  for (const b of document.querySelectorAll('#theme-choices button')) {
    const active = b.dataset.theme === (s.theme ?? 'system');
    b.classList.toggle('current', active);
    b.setAttribute('aria-checked', String(active));
  }
  $('account').textContent = s.signedIn ? (s.account || i18n.t('signed_in')) : i18n.t('not_signed_in');
  $('signin').hidden = s.signedIn && !s.needs;
  $('signin').textContent = s.signedIn ? i18n.t('reconnect_sync') : i18n.t('signin_btn');
  $('signout').hidden = !s.signedIn;
  $('last').textContent = i18n.t('last_synced', { when: when(s.lastSyncAt) }) + (s.waiting ? ` · ${i18n.t('changes_waiting_upload')}` : '');
  $('error').hidden = !s.lastError;
  $('error').textContent = s.lastError;
  $('interval').replaceChildren(...s.intervals.map((i) => {
    const o = document.createElement('option');
    o.value = i.id;
    o.textContent = i18n.t(`interval_${i.id}`) || i.label;
    o.selected = i.id === s.interval;
    return o;
  }));
  $('name').placeholder = BROWSER_NAME;
  $('name').value = s.deviceName;
  const devices = Object.values(s.devices ?? {});
  $('devices-box').hidden = devices.length === 0;
  $('devices').replaceChildren(...devices.map((d) => {
    const li = document.createElement('li');
    li.textContent = `${d.name || i18n.t('unnamed_device')}${d.seen ? ` ${i18n.t('device_changed', { when: when(d.seen) })}` : ''}`;
    return li;
  }));
}

/** Wraps a handler so any failure is shown on the page, never swallowed. */
function guard(fn) {
  return async (...args) => {
    try {
      await fn(...args);
    } catch (e) {
      $('error').hidden = false;
      $('error').textContent = e?.message ?? String(e);
    }
  };
}

$('language').addEventListener('change', guard(async (e) => {
  const lang = e.target.value;
  await ask('setLang', { lang });
  await refresh();
}));

for (const b of document.querySelectorAll('#theme-choices button')) {
  b.addEventListener('click', guard(async () => {
    const theme = b.dataset.theme;
    await ask('setTheme', { theme });
    await refresh();
  }));
}

$('signin').addEventListener('click', async () => {
  const prevLabel = $('signin').textContent;
  $('signin').disabled = true;
  $('signin').textContent = i18n.t('signing_in');
  try {
    const out = await ask('signIn');
    if (!out?.ok) throw new Error(i18n.t('signin_cancelled'));
    await refresh();
    $('last').textContent = i18n.t('signed_in_syncing');
    await ask('sync');
    await refresh();
  } catch (e) {
    $('error').hidden = false;
    $('error').textContent = e?.message ?? String(e);
    $('signin').textContent = prevLabel;
  } finally {
    $('signin').disabled = false;
  }
});

$('signout').addEventListener('click', () => { $('signout-choice').hidden = false; });
$('signout-keep').addEventListener('click', guard(async () => { await ask('signOut', { wipe: false }); $('signout-choice').hidden = true; await refresh(); }));
$('signout-wipe').addEventListener('click', guard(async () => { await ask('signOut', { wipe: true }); $('signout-choice').hidden = true; await refresh(); }));
$('sync').addEventListener('click', guard(async () => {
  $('sync').disabled = true;
  try { await ask('sync'); } finally { $('sync').disabled = false; }
  await refresh();
}));
$('interval').addEventListener('change', guard(async (e) => { await ask('setInterval', { interval: e.target.value }); }));
$('rename').addEventListener('click', guard(async () => { await ask('setName', { name: $('name').value }); await refresh(); }));

/** The library as a standard bookmarks file (links only, safe http/https URLs). */
const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const safeHttpUrl = (url) => typeof url === 'string' && /^https?:/i.test(url.trim());
function downloadBlob(blob, filename) {
  const a = Object.assign(document.createElement('a'), {
    href: URL.createObjectURL(blob),
    download: filename,
  });
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 10_000);
}

$('download').addEventListener('click', guard(async () => {
  const { items, collections } = await ask('library', { trash: false });
  const byCol = new Map([[null, []], ...collections.map((c) => [c.id, []])]);
  for (const i of items) if (safeHttpUrl(i.url)) (byCol.get(i.cat) ?? byCol.get(null)).push(i);
  const link = (i) => `    <DT><A HREF="${esc(i.url)}" ADD_DATE="${Math.floor(i.created / 1000)}"` +
    (i.tags.length ? ` TAGS="${esc(i.tags.join(','))}"` : '') + `>${esc(i.title)}</A>` +
    (i.notes ? `\n    <DD>${esc(i.notes)}` : '');
  const parts = ['<!DOCTYPE NETSCAPE-Bookmark-file-1>', '<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">',
    '<TITLE>PettiBox</TITLE>', '<H1>PettiBox</H1>', '<DL><p>'];
  for (const c of collections) {
    const list = byCol.get(c.id);
    if (!list.length) continue;
    parts.push(`  <DT><H3>${esc(i18n.collectionDisplayName(c))}</H3>`, '  <DL><p>', ...list.map(link), '  </DL><p>');
  }
  parts.push(...byCol.get(null).map(link), '</DL><p>');
  downloadBlob(new Blob([parts.join('\n')], { type: 'text/html' }), `pettibox-links-${new Date().toISOString().slice(0, 10)}.html`);
}));

$('download-json').addEventListener('click', guard(async () => {
  const { items, collections } = await ask('library', { trash: false });
  const payload = {
    exportedAt: new Date().toISOString(),
    collections,
    items: items.map(({ conflicts: _c, ...rest }) => rest),
  };
  downloadBlob(
    new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' }),
    `pettibox-library-${new Date().toISOString().slice(0, 10)}.json`,
  );
}));

let storageTimer = null;
chrome.storage?.onChanged?.addListener?.((_changes, area) => {
  if (area && area !== 'local') return;
  clearTimeout(storageTimer);
  storageTimer = setTimeout(() => { void refresh().catch(() => {}); }, 150);
});

guard(async () => {
  await i18n.init();
  renderLanguageSelect(i18n.currentTag()); // doesn't wait for the worker's sign-in check
  await refresh();
})();
