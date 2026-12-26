import { test, mock } from 'node:test';
import assert from 'node:assert/strict';

// Vivaldi and Helium report the "Google Chrome" brand, but getAuthToken may never answer there.
Object.defineProperty(globalThis, 'navigator', {
  value: { userAgentData: { brands: [{ brand: 'Google Chrome', version: '143' }] } }, configurable: true, writable: true,
});

async function setup({ local = {}, getAuthToken }) {
  const calls = { chrome: [], web: [] };
  globalThis.fetch = async () => new Response(JSON.stringify({ user: { emailAddress: 'me@example.com' } }));
  globalThis.chrome = {
    storage: { local: {
      get: async ([k]) => (k in local ? { [k]: local[k] } : {}),
      set: async (items) => { Object.assign(local, items); },
      remove: async ([k]) => { delete local[k]; },
    } },
    identity: {
      getAuthToken: ({ interactive }) => { calls.chrome.push(interactive); return getAuthToken({ interactive }); },
      getRedirectURL: () => 'https://x.chromiumapp.org/',
      launchWebAuthFlow: async ({ url }) => {
        const q = new URL(url).searchParams;
        calls.web.push(q.get('prompt'));
        return `https://x.chromiumapp.org/#access_token=web-${calls.web.length}&expires_in=3600&state=${q.get('state')}`;
      },
    },
  };
  // A fresh module each time, like a restarted worker.
  const drive = await import(`../drive.js?${Math.random()}`);
  return { ...drive, calls, local };
}

/** Lets the silent call's time limit pass. */
async function unanswered(promise) {
  promise.catch(() => {});
  for (let i = 0; i < 20; i++) await new Promise((r) => setImmediate(r));
  mock.timers.tick(5_000);
  return promise;
}
const never = () => new Promise(() => {});

test('a browser posing as Chrome says "not signed in", then signs in through the web flow', async () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    const s = await setup({ getAuthToken: never });
    assert.equal(await unanswered(s.getToken(false)), null);
    assert.equal(await s.getToken(true), 'web-1');
    assert.deepEqual(s.calls, { chrome: [false], web: ['select_account'] });

    // After a worker restart the remembered web account is used straight away.
    const again = await setup({ local: s.local, getAuthToken: never });
    assert.equal(await again.getToken(false), 'web-1');
    assert.deepEqual(again.calls, { chrome: [], web: ['none'] });
  } finally { mock.timers.reset(); }
});

test('pressing Sign in first also gets past an unanswered getAuthToken', async () => {
  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    const s = await setup({ getAuthToken: never });
    assert.equal(await unanswered(s.getToken(true)), 'web-1');
    assert.deepEqual(s.calls.chrome, [false]);
  } finally { mock.timers.reset(); }
});

test('real Chrome signs in with its own sheet, and a slow answer later is not "signed out"', async () => {
  let granted = false;
  const s = await setup({ getAuthToken: async ({ interactive }) => {
    if (interactive) granted = true;
    if (!granted) throw new Error('OAuth2 not granted or revoked.');
    return { token: 'chrome-tok' };
  } });
  assert.equal(await s.getToken(false), null);
  assert.equal(await s.getToken(true), 'chrome-tok');
  assert.deepEqual(s.calls.web, []);

  mock.timers.enable({ apis: ['setTimeout'] });
  try {
    const slow = await setup({ local: s.local, getAuthToken: never });
    await assert.rejects(unanswered(slow.getToken(false)), (e) => e.status === 0);
    assert.deepEqual(slow.calls.web, []);
  } finally { mock.timers.reset(); }
});
