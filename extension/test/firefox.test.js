import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';

// drive.js as Firefox runs it. Its own file: which browser this is, is decided on import.
const SUB = createHash('sha1').update('pettibox@ghostgramlabs.com').digest('hex');
const LOOPBACK = `http://127.0.0.1/mozoauth2/${SUB}`;
const flows = [];
let silent = 'token';
let online = true;
const local = {};
let session = {};
const area = (data) => ({
  get: async ([k]) => (k in data() ? { [k]: data()[k] } : {}),
  set: async (items) => { Object.assign(data(), items); },
  remove: async ([k]) => { delete data()[k]; },
});
Object.defineProperty(globalThis, 'navigator', { value: { userAgent: 'Mozilla/5.0 Gecko/20100101 Firefox/146.0', onLine: true }, configurable: true });
globalThis.chrome = {
  storage: { local: area(() => local), session: area(() => session) },
  runtime: { getManifest: () => ({}), getBrowserInfo: async () => ({ name: 'Firefox' }) },
  identity: {
    getRedirectURL: () => `https://${SUB}.extensions.allizom.org/`,
    launchWebAuthFlow: async (details) => {
      // Firefox validates arguments strictly.
      for (const k of Object.keys(details)) if (k !== 'url' && k !== 'interactive') throw new Error(`Unexpected property "${k}"`);
      flows.push(details);
      const q = new URL(details.url).searchParams;
      assert.equal(q.get('redirect_uri'), LOOPBACK);
      if (!details.interactive && silent !== 'token') throw new Error('Requires user interaction');
      return `${LOOPBACK}#access_token=fx-${flows.length}&expires_in=3600&state=${q.get('state')}`;
    },
  },
};
globalThis.browser = globalThis.chrome;
globalThis.fetch = async () => {
  if (!online) throw new TypeError('NetworkError when attempting to fetch resource.');
  return new Response(JSON.stringify({ user: { emailAddress: 'me@example.com' } }));
};
const { getToken } = await import('../drive.js');
const realNow = Date.now;
let offset = 0;
const expire = () => { session = {}; offset += 2 * 3600_000; Date.now = () => realNow() + offset; };

test('Firefox signs in through the loopback address and renews without a window', async () => {
  assert.equal(await getToken(true), 'fx-1');
  expire();
  assert.equal(await getToken(false), 'fx-2');
  assert.equal(flows[1].interactive, false);
});

test('Firefox: offline is told apart from needing the user, though it reports both alike', async () => {
  silent = 'refused';
  online = false;
  expire();
  await assert.rejects(getToken(false), (e) => e.status === 0);
  online = true;
  assert.equal(await getToken(false), null);
});

test('the Firefox manifest has what Firefox needs and nothing it does not know', async () => {
  const { firefoxManifest } = await import('../pack.mjs');
  const chromeManifest = JSON.parse(await readFile(new URL('../manifest.json', import.meta.url), 'utf8'));
  const m = firefoxManifest(chromeManifest);
  for (const k of ['key', 'oauth2', 'minimum_chrome_version', 'side_panel', 'options_page']) assert.equal(k in m, false, k);
  assert.deepEqual(m.background, { scripts: ['background.js'], type: 'module' });
  assert.equal(m.permissions.includes('favicon') || m.permissions.includes('sidePanel'), false);
  assert.equal(m.browser_specific_settings.gecko.id, 'pettibox@ghostgramlabs.com');
  assert.equal(m.version, chromeManifest.version);
  assert.ok(chromeManifest.key, 'the Chrome manifest is left alone');
});

test('Firefox copy says Firefox', async () => {
  const { t } = await import('../i18n/index.js');
  assert.match(t('where_pc'), /inside Firefox/);
});
