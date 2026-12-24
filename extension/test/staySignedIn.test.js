import { test } from 'node:test';
import assert from 'node:assert/strict';
import { getToken, signOut } from '../drive.js';

// Brave/Edge tokens from launchWebAuthFlow last an hour with no refresh token. Once one runs out
// (or the browser restarts and session storage is gone), a new one must come without a window.

Object.defineProperty(globalThis, 'navigator', { value: { userAgentData: { brands: [{ brand: 'Brave' }] }, brave: {} }, configurable: true });

const area = () => {
  let data = {};
  return {
    get: async (keys) => Object.fromEntries(keys.filter((k) => k in data).map((k) => [k, data[k]])),
    set: async (items) => { data = { ...data, ...items }; },
    remove: async (keys) => { for (const k of keys) delete data[k]; },
    clear: () => { data = {}; },
  };
};

const flows = [];
let silentAnswer = 'token';
let silentGate = null; // holds a silent renewal open
const session = area();
const local = area();
let n = 0;
globalThis.chrome = {
  storage: { session, local },
  runtime: { getManifest: () => ({ oauth2: { scopes: ['https://www.googleapis.com/auth/drive.file'] } }) },
  identity: {
    getRedirectURL: () => 'https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/',
    launchWebAuthFlow: async (opts) => {
      flows.push(opts);
      const url = new URL(opts.url);
      const state = url.searchParams.get('state');
      if (!opts.interactive && silentAnswer === 'offline') throw new Error('Authorization page could not be loaded.');
      if (!opts.interactive && silentGate) await silentGate;
      if (!opts.interactive && silentAnswer !== 'token') {
        return `https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/#error=${silentAnswer}&state=${state}`;
      }
      n += 1;
      return `https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/#access_token=tok-${n}&expires_in=3600&state=${state}`;
    },
  },
};
globalThis.fetch = async (url) => {
  if (String(url).includes('/about?')) return new Response(JSON.stringify({ user: { emailAddress: 'me@example.com' } }), { status: 200 });
  return new Response('', { status: 200 }); // revoke
};

/** As after a browser restart, or once the hour is up: no token left in session storage. */
const realNow = Date.now;
let offset = 0;
const expire = async () => {
  session.clear();
  offset += 2 * 3600_000; // also past the in-memory copy, and stays there
  Date.now = () => realNow() + offset;
  return () => {};
};

test('before anyone signs in, nothing is tried silently', async () => {
  assert.equal(await getToken(false), null);
  assert.equal(flows.length, 0);
});

test('after sign-in, an expired token is renewed without a window, for the same account', async () => {
  assert.equal(await getToken(true), 'tok-1');
  assert.equal(new URL(flows[0].url).searchParams.get('prompt'), 'select_account');
  assert.deepEqual((await local.get(['webAuthAccount'])).webAuthAccount, { email: 'me@example.com' });

  const restore = await expire();
  try {
    assert.equal(await getToken(false), 'tok-2');
  } finally { restore(); }
  const silent = flows.at(-1);
  assert.equal(silent.interactive, false);
  const url = new URL(silent.url);
  assert.equal(url.searchParams.get('prompt'), 'none');
  assert.equal(url.searchParams.get('login_hint'), 'me@example.com');
});

test('pressing Sign in always opens the account picker, token held or not', async () => {
  let before = flows.length;
  const first = await getToken(true); // a valid token is held
  assert.equal(flows.length, before + 1);
  assert.equal(flows.at(-1).interactive, true);
  await expire();
  before = flows.length;
  assert.notEqual(await getToken(true), first);
  assert.equal(flows.length, before + 1, 'no silent renewal of the old account first');
  assert.equal(new URL(flows.at(-1).url).searchParams.get('prompt'), 'select_account');
});

test('offline is a network error, not signed out, and is tried again straight away', async () => {
  silentAnswer = 'offline';
  await expire();
  await assert.rejects(getToken(false), (e) => e.status === 0);
  silentAnswer = 'token';
  assert.match(await getToken(false), /^tok-/);
});

test('a renewal that ends after sign-out is thrown away', async () => {
  await expire();
  let release;
  silentGate = new Promise((r) => { release = r; });
  const before = flows.length;
  const pending = getToken(false);
  while (flows.length === before) await new Promise((r) => setTimeout(r, 1));
  await signOut();
  release();
  silentGate = null;
  assert.equal(await pending, null);
  assert.equal(await getToken(false), null);
  await getToken(true); // signed in again for the tests below
});

test('when Google needs the user, silent renewal gives up quietly and backs off', async () => {
  silentAnswer = 'interaction_required';
  const before = flows.length;
  const restore = await expire();
  try {
    assert.equal(await getToken(false), null);
    assert.equal(await getToken(false), null);
  } finally { restore(); }
  assert.equal(flows.length, before + 1, 'one attempt, then a pause');
  silentAnswer = 'token';
});

test('sign-out forgets the account, so nothing renews afterwards', async () => {
  await signOut();
  assert.equal((await local.get(['webAuthAccount'])).webAuthAccount, undefined);
  const before = flows.length;
  const restore = await expire();
  try {
    assert.equal(await getToken(false), null);
  } finally { restore(); }
  assert.equal(flows.length, before);
});
