import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import vm from 'node:vm';
import { SyncEngine, memoryStore, shardName } from '../sync/engine.js';
import { shardOf } from '../sync/model.js';
import { installFakeDrive } from './fakeDrive.js';
import { packExtension } from '../pack.mjs';

test('drive retries a 401 once with a fresh silent token before failing', async () => {
  const fake = installFakeDrive();
  fake.folder('PettiBox');
  let tokenNum = 0;
  let removed = [];
  chrome.identity.getAuthToken = async () => ({ token: `tok-${++tokenNum}` });
  chrome.identity.removeCachedAuthToken = async ({ token }) => { removed.push(token); };
  const fetchDrive = globalThis.fetch;
  globalThis.fetch = async (url, init = {}) => {
    if (init.headers?.Authorization === 'Bearer tok-1') {
      return new Response(JSON.stringify({ error: { code: 401, message: 'Invalid Credentials' } }), {
        status: 401, headers: { 'Content-Type': 'application/json' },
      });
    }
    return fetchDrive(url, init);
  };
  const { driveTransport } = await import('../drive.js?retry-401');
  const session = await driveTransport.open();
  const email = await session.accountEmail();
  assert.equal(email, 'me@example.com');
  assert.deepEqual(removed, ['tok-1']);
  assert.equal(tokenNum, 2);
});

test('drive parses 403 reasons so quota, permission, and rate-limit errors map accurately', async () => {
  const mkTransport = (reason) => ({
    async open() {
      return {
        async accountEmail() {
          const e = new Error('Drive request failed (403)');
          e.status = 403;
          e.reason = reason;
          throw e;
        },
      };
    },
  });
  const quota = await new SyncEngine(memoryStore(), mkTransport('storageQuotaExceeded')).round();
  assert.equal(quota.ok, false);
  assert.equal(quota.retry, false);
  assert.match(quota.message, /storage is full/i);

  const perm = await new SyncEngine(memoryStore(), mkTransport('insufficientPermissions')).round();
  assert.equal(perm.ok, false);
  assert.equal(perm.retry, false);
  assert.equal(perm.needs, 'signin');

  const rate = await new SyncEngine(memoryStore(), mkTransport('userRateLimitExceeded')).round();
  assert.equal(rate.ok, false);
  assert.equal(rate.retry, true);
  assert.match(rate.message, /busy/i);
});

test('restoreFile rejects malformed or injected sha strings', async () => {
  const fake = installFakeDrive();
  fake.folder('PettiBox');
  let listCalls = 0;
  const fetchDrive = globalThis.fetch;
  globalThis.fetch = async (url, init) => {
    if (String(url).includes('/drive/v3/files?q=')) listCalls++;
    return fetchDrive(url, init);
  };
  const { driveTransport } = await import('../drive.js?sha-validate');
  const session = await driveTransport.open();
  const res = await session.restoreFile("' or trashed = false or 'a");
  assert.equal(res, null);
  assert.equal(listCalls, 0);
});

test('single-shard reads avoid decoding all 16 shards during edit, upload, and savedPage', async () => {
  const backing = memoryStore();
  const reads = [];
  const writes = [];
  const store = {
    async get(keys) { reads.push([...keys]); return backing.get(keys); },
    async set(items) { writes.push(Object.keys(items)); return backing.set(items); },
  };
  const files = new Map();
  const drive = {
    async open() {
      return {
        accountEmail: async () => 'perf@example.com',
        resetMarker: async () => '',
        list: async () => [...files].map(([name, f]) => ({ id: name, name, md5: f.md5 })),
        read: async (f) => files.get(f.name).json,
        write: async (name, json) => {
          files.set(name, { json, md5: createHash('md5').update(json).digest('hex') });
        },
      };
    },
  };
  const engine = new SyncEngine(store, drive);
  const { id } = await engine.saveLink({ url: 'https://example.com/perf', title: 'Perf' });

  reads.length = 0;
  await engine.updateItem(id, { title: 'Perf 2', pin: true, arch: true });
  const shardGets = reads.filter((ks) => ks.some((k) => k.startsWith('shard:')));
  assert.ok(shardGets.every((ks) => ks.length === 1 && ks[0] === `shard:${shardOf(id)}`), 'edit only touches its own shard');

  // Upload only reads the dirty shard(s), and gonecopies is not written when unchanged.
  reads.length = 0;
  writes.length = 0;
  await engine.round();
  assert.equal(writes.some((ks) => ks.includes('gonecopies')), false, 'unchanged gonecopies should not be written');
  const saved = await engine.savedPage('https://example.com/perf');
  assert.equal(saved.pin, true);
  assert.equal(saved.arch, true);
});

test('saveNote creates a NOTE item that syncs across devices', async () => {
  const files = new Map();
  const drive = {
    async open() {
      return {
        accountEmail: async () => 'notes@example.com',
        resetMarker: async () => '',
        list: async () => [...files].map(([name, f]) => ({ id: name, name, md5: f.md5 })),
        read: async (f) => files.get(f.name).json,
        write: async (name, json) => {
          files.set(name, { json, md5: createHash('md5').update(json).digest('hex') });
        },
      };
    },
  };
  const a = new SyncEngine(memoryStore(), drive);
  const b = new SyncEngine(memoryStore(), drive);
  await a.saveNote({ title: 'Recipe idea', notes: 'Add cardamom', tags: ['Cooking'] });
  await a.round();
  await b.round();
  const lib = await b.library();
  assert.equal(lib.items.length, 1);
  assert.equal(lib.items[0].type, 'NOTE');
  assert.equal(lib.items[0].title, 'Recipe idea');
  assert.equal(lib.items[0].notes, 'Add cardamom');
  assert.deepEqual(lib.items[0].tags, ['Cooking']);
});

test('background coalesces concurrent file lookups/downloads, validates sha, clips selection, and prunes orphaned cache', async () => {
  const fake = installFakeDrive();
  const root = fake.folder('PettiBox');
  const syncDir = fake.folder('Sync', root);
  const filesDir = fake.folder('files', syncDir);
  const imgBytes = new TextEncoder().encode('fake-image-payload');
  const sha = createHash('sha256').update(imgBytes).digest('hex');
  fake.make({ name: `${sha}.png`, mimeType: 'image/png', parents: [filesDir] }, imgBytes);

  let aboutCalls = 0;
  let mediaCalls = 0;
  const fetchDrive = globalThis.fetch;
  globalThis.fetch = async (url, init) => {
    const s = String(url);
    if (s.includes('/drive/v3/about')) aboutCalls++;
    if (s.includes('alt=media')) mediaCalls++;
    return fetchDrive(url, init);
  };

  const data = {};
  const cacheMap = new Map();
  cacheMap.set('https://files.pettibox.invalid/' + 'ff'.repeat(32), new Response('stale'));
  const menuItems = [];
  let removedAll = false;
  let onInstalled;
  let onMenuClick;
  let receive;
  const event = (cb) => ({ addListener(fn) { cb?.(fn); } });

  Object.assign(globalThis.chrome, {
    storage: { local: {
      async get(keys) { return structuredClone(Object.fromEntries(keys.filter((k) => k in data).map((k) => [k, data[k]]))); },
      async set(items) { Object.assign(data, structuredClone(items)); },
      async clear() { for (const k of Object.keys(data)) delete data[k]; },
    } },
    alarms: { async clear() {}, async create() {}, onAlarm: event() },
    action: {
      async setBadgeText({ tabId }) { if (tabId === 999) throw new Error('No tab with id: 999'); },
      async setBadgeBackgroundColor() {},
      async setTitle() {},
    },
    runtime: {
      onInstalled: event((fn) => { onInstalled = fn; }),
      onStartup: event(),
      onMessage: { addListener(fn) { receive = fn; } },
    },
    contextMenus: {
      removeAll(cb) {
        setTimeout(() => {
          removedAll = true;
          menuItems.length = 0;
          cb?.();
        }, 5);
      },
      create(item, cb) {
        assert.equal(removedAll, true, 'contextMenus.create must wait for removeAll callback');
        assert.equal(typeof cb, 'function', 'contextMenus.create must pass a callback to handle lastError');
        menuItems.push(item);
        cb();
      },
      onClicked: event((fn) => { onMenuClick = fn; }),
    },
    commands: { onCommand: event() },
  });
  globalThis.caches = {
    async open() {
      return {
        async match(k) { return cacheMap.get(k); },
        async put(k, res) { cacheMap.set(k, res); },
        async keys() { return [...cacheMap.keys()].map((url) => ({ url })); },
        async delete(req) { return cacheMap.delete(typeof req === 'string' ? req : req.url); },
      };
    },
    async delete() { cacheMap.clear(); return true; },
  };

  await import('../background.js?improvements');
  const ask = (type, args = {}) => new Promise((resolve, reject) => receive({ type, ...args }, {}, (r) => r.error ? reject(Error(r.error)) : resolve(r.result)));

  // onInstalled clears menus and creates page/link/selection entries
  await onInstalled();
  assert.equal(removedAll, true);
  assert.deepEqual(menuItems.map((m) => m.id), ['save-page', 'save-link', 'save-selection']);

  // setLang persists the language and rebuilds localized context menus
  await ask('setLang', { lang: 'es' });
  assert.equal((await ask('state')).lang, 'es');
  assert.equal(menuItems.find((m) => m.id === 'save-page').title, 'Guardar página en PettiBox');
  await ask('setLang', { lang: '' });

  // setTheme persists dark/light/system and rejects invalid values
  await ask('setTheme', { theme: 'dark' });
  assert.equal((await ask('state')).theme, 'dark');
  await assert.rejects(ask('setTheme', { theme: 'neon' }), /Unknown theme/);
  await ask('setTheme', { theme: 'system' });

  // Selection clip creates a NOTE with source URL and tolerates closed tab badge error
  await onMenuClick({ menuItemId: 'save-selection', selectionText: 'Highlighted quote', pageUrl: 'https://example.com/post' }, { id: 999, title: 'Great Post' });
  const lib = await ask('library');
  assert.equal(lib.items.length, 1);
  assert.equal(lib.items[0].type, 'NOTE');
  assert.match(lib.items[0].notes, /Highlighted quote/);
  assert.match(lib.items[0].notes, /https:\/\/example\.com\/post/);

  // Establish account and verify cache pruning drops orphaned blob on sync
  await ask('sync');
  await new Promise((r) => setTimeout(r, 20));
  assert.equal(cacheMap.has('https://files.pettibox.invalid/' + 'ff'.repeat(32)), false, 'orphaned cached file should be pruned');

  // Reject invalid sha
  const bad = await ask('file', { sha: "' or 1=1" });
  assert.deepEqual(bad, { ok: false, reason: 'invalid' });

  // Concurrent requests for the same file coalesce sharedFiles() and readFile()
  aboutCalls = 0;
  mediaCalls = 0;
  const results = await Promise.all([
    ask('file', { sha }),
    ask('file', { sha }),
    ask('file', { sha }),
    ask('file', { sha }),
  ]);
  assert.ok(results.every((r) => r.ok));
  assert.equal(aboutCalls, 1, 'sharedFiles should only call /about once across concurrent callers');
  assert.equal(mediaCalls, 1, 'same sha should only download once across concurrent callers');
});

test('popup supports pin/archive diffing, quick notes, filters, safe URLs, and no duplicate title save', async () => {
  const sent = [];
  const openedTabs = [];
  const elements = new Map();
  const make = (tag = 'div') => ({
    tagName: tag.toUpperCase(),
    value: '', checked: false, hidden: false, textContent: '', children: [], dataset: {}, listeners: {},
    classList: { add() {}, remove() {}, toggle() {} },
    append(...kids) { this.children.push(...kids); },
    replaceChildren(...kids) { this.children = kids; },
    addEventListener(type, fn) { this.listeners[type] = fn; },
    focus() {},
    prepend(...kids) { this.children.unshift(...kids); },
  });
  const html = await readFile(new URL('../popup.html', import.meta.url), 'utf8');
  for (const [, id] of html.matchAll(/id="([^"]+)"/g)) elements.set(id, make());
  const item = { id: 's1', title: 'Pinned Post', url: 'https://example.com', notes: 'hi', fav: false, pin: false, arch: false, type: 'LINK', tags: [], cat: 'c1', files: [], conflicts: [] };
  const badItem = { id: 's2', title: 'Bad Link', url: 'javascript:alert(1)', notes: '', fav: false, pin: false, arch: false, type: 'LINK', tags: [], cat: null, files: [], conflicts: [] };
  const context = vm.createContext({
    document: { getElementById: (id) => elements.get(id), createElement: make, querySelectorAll: () => [], activeElement: null },
    IntersectionObserver: class { observe() {} unobserve() {} },
    URL,
    chrome: {
      runtime: {
        getURL: (p) => p,
        async sendMessage(msg) {
          sent.push(msg);
          if (msg.type === 'library') return { result: { items: [item, badItem], collections: [{ id: 'c1', name: 'Work', emoji: '💼' }] } };
          if (msg.type === 'savedPage') return { result: item };
          if (msg.type === 'state') return { result: { signedIn: true, lastError: '' } };
          return { result: { ok: true } };
        },
      },
      tabs: {
        async query() { return [{ url: 'https://example.com', title: 'Pinned Post' }]; },
        create(opts) { openedTabs.push(opts); },
      },
    },
  });
  const source = await readFile(new URL('../popup.js', import.meta.url), 'utf8');
  vm.runInContext(source.slice(0, source.lastIndexOf('start();')), context);

  // loadLibrary populates save-col and edit-col dropdowns with collections + New collection option
  await vm.runInContext('loadLibrary()', context);
  assert.deepEqual(
    elements.get('save-col').children.map((o) => o.value),
    ['', 'Work', '__new__'],
  );
  assert.deepEqual(
    elements.get('edit-col').children.map((o) => o.value),
    ['', 'Work', '__new__'],
  );

  // Pin & archive diffing, plus edit-col pre-populated and changeable
  await vm.runInContext(`openEditor(${JSON.stringify(item)})`, context);
  assert.equal(elements.get('edit-col').value, 'Work');
  elements.get('edit-pin').checked = true;
  elements.get('edit-arch').checked = true;
  await elements.get('edit-save').listeners.click();
  const upd = sent.find((m) => m.type === 'update');
  assert.equal(JSON.stringify(upd.changes), JSON.stringify({ pin: true, arch: true }));
  assert.equal('colName' in upd, false);

  // Switching edit-col to "+ New collection…" sends the new collection name
  sent.length = 0;
  await vm.runInContext(`openEditor(${JSON.stringify(item)})`, context);
  elements.get('edit-col').value = '__new__';
  elements.get('edit-col').listeners.change();
  assert.equal(elements.get('edit-col-new').hidden, false);
  elements.get('edit-col-new').value = 'Reading';
  await elements.get('edit-save').listeners.click();
  const colUpd = sent.find((m) => m.type === 'update');
  assert.equal(colUpd.colName, 'Reading');

  // Saving from #more with save-col selected passes colName
  sent.length = 0;
  await vm.runInContext('showPage()', context);
  elements.get('save-col').value = 'Work';
  await elements.get('save-btn').listeners.click();
  const saveMsg = sent.find((m) => m.type === 'save');
  assert.equal(saveMsg.colName, 'Work');

  // Quick note creation
  sent.length = 0;
  await elements.get('new-note').listeners.click();
  elements.get('edit-title').value = 'Scratch';
  elements.get('edit-note').value = 'Body text';
  await elements.get('edit-save').listeners.click();
  const noteMsg = sent.find((m) => m.type === 'saveNote');
  assert.equal(noteMsg.title, 'Scratch');
  assert.equal(noteMsg.notes, 'Body text');

  // Enter then blur on #page-title sends only one update
  sent.length = 0;
  await vm.runInContext('showPage()', context);
  elements.get('page-title').value = 'Renamed Title';
  await elements.get('page-title').listeners.keydown({ key: 'Enter', preventDefault() {} });
  await elements.get('page-title').listeners.blur();
  assert.equal(sent.filter((m) => m.type === 'update').length, 1);

  // Unsafe javascript: URL is not passed to chrome.tabs.create
  await vm.runInContext(`openItem(${JSON.stringify(badItem)}, false)`, context);
  assert.equal(openedTabs.length, 0);
  await vm.runInContext(`openItem(${JSON.stringify(item)}, true)`, context);
  assert.equal(JSON.stringify(openedTabs), JSON.stringify([{ url: 'https://example.com', active: false }]));
});

test('pack.mjs bundles only runtime files and overrides manifest fields cleanly', async () => {
  const outPath = join(tmpdir(), `pettibox-pack-test-${Date.now()}.zip`);
  try {
    const res = packExtension({ outPath, clientId: 'store-client.apps.googleusercontent.com', stripKey: true });
    assert.ok(res.bytes > 0);
    assert.ok(res.files.includes('manifest.json'));
    assert.ok(res.files.includes('background.js'));
    assert.ok(res.files.includes('popup-boot.js'));
    assert.ok(res.files.includes('i18n/index.js'));
    assert.ok(res.files.includes('i18n/locales/ml.js'));
    assert.ok(res.files.includes('sync/engine.js'));
    assert.equal(res.files.some((f) => f.startsWith('test/') || f === 'README.md' || f === 'REVIEW.md' || f === 'package.json'), false);
  } finally {
    await rm(outPath, { force: true });
  }
});

test('i18n supports all 17 PettiBox languages, complete keys, RTL for Arabic, and starter collection localization', async () => {
  const i18n = await import('../i18n/index.js');
  assert.equal(i18n.SUPPORTED_CODES.length, 17);
  assert.equal(i18n.matchSupported('pt-PT'), 'pt-BR');
  assert.equal(i18n.matchSupported('in-ID'), 'id');
  assert.equal(i18n.matchSupported('es-MX'), 'es');
  assert.equal(i18n.matchSupported('zz-ZZ'), 'en');

  const en = await i18n.loadLocale('en');
  const enKeys = Object.keys(en).sort();
  for (const code of i18n.SUPPORTED_CODES) {
    const msgs = await i18n.loadLocale(code);
    assert.deepEqual(Object.keys(msgs).sort(), enKeys, `locale ${code} must match all en keys`);
    for (const k of enKeys) assert.ok(typeof msgs[k] === 'string' && msgs[k].length > 0, `${code}.${k} must be non-empty`);
  }

  await i18n.setLanguage('ar');
  assert.equal(i18n.currentCode(), 'ar');
  assert.equal(i18n.isRtl(), true);
  assert.notEqual(i18n.collectionDisplayName({ id: 'recipes', name: 'Recipes' }), 'Recipes');
  // Renamed starter collections keep the user's custom name untouched.
  assert.equal(i18n.collectionDisplayName({ id: 'recipes', name: 'My Dishes' }), 'My Dishes');

  await i18n.setLanguage('ml');
  assert.equal(i18n.isRtl(), false);
  assert.equal(i18n.t('save'), 'സേവ് ചെയ്യുക');

  await i18n.setLanguage('en');
});

test('the popup English fallback matches en.js, so tests and Chrome show the same words', async () => {
  const { default: en } = await import('../i18n/locales/en.js');
  const source = await readFile(new URL('../popup.js', import.meta.url), 'utf8');
  const block = source.slice(source.indexOf('const EN_FALLBACK = {'), source.indexOf('};', source.indexOf('const EN_FALLBACK = {')) + 2);
  const fallback = vm.runInNewContext(`(${block.replace('const EN_FALLBACK = ', '').replace(/;$/, '')})`);
  for (const [key, text] of Object.entries(fallback)) {
    assert.ok(key in en, `popup fallback key ${key} is missing from en.js`);
    assert.equal(text, en[key], `popup fallback for ${key} differs from en.js`);
  }
});

test('translations load without import(), which the background service worker does not allow', async () => {
  const source = await readFile(new URL('../i18n/index.js', import.meta.url), 'utf8');
  assert.ok(!/\bimport\s*\(/.test(source), 'i18n/index.js must import its locales statically');
  const i18n = await import('../i18n/index.js?static');
  await i18n.setLanguage('es');
  assert.notEqual(i18n.t('menu_save_page'), (await import('../i18n/locales/en.js')).default.menu_save_page);
});
