import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isGoogleChrome, getToken, WEB_AUTH_CLIENT_ID } from '../drive.js';

const setNavigator = (value) => Object.defineProperty(globalThis, 'navigator', { value, configurable: true, writable: true });
const brands = (...names) => ({ userAgentData: { brands: names.map((brand) => ({ brand, version: '131' })) } });

test('only Google Chrome counts as Chrome', () => {
  assert.equal(isGoogleChrome(brands('Chromium', 'Google Chrome', 'Not_A Brand')), true);
  assert.equal(isGoogleChrome(brands('Chromium', 'Brave', 'Not_A Brand')), false);
  assert.equal(isGoogleChrome(brands('Chromium', 'Microsoft Edge')), false);
  assert.equal(isGoogleChrome({ ...brands('Chromium', 'Google Chrome'), brave: {} }), false);
  assert.equal(isGoogleChrome(brands('Chromium', 'Not_A Brand')), false);
  assert.equal(isGoogleChrome({ userAgent: 'Mozilla/5.0 Chrome/131.0 Safari/537.36' }), true);
  assert.equal(isGoogleChrome({ userAgent: 'Mozilla/5.0 Chrome/131.0 Safari/537.36 Edg/131.0' }), false);
});

test('Brave signs in with the Web client even though it has getAuthToken', async () => {
  setNavigator({ ...brands('Chromium', 'Brave'), brave: {} });
  let usedGetAuthToken = false;
  let authUrl;
  globalThis.chrome = {
    identity: {
      getAuthToken: async () => { usedGetAuthToken = true; return { token: 'wrong' }; },
      getRedirectURL: () => 'https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/',
      launchWebAuthFlow: async ({ url }) => {
        authUrl = new URL(url);
        const state = authUrl.searchParams.get('state');
        return `https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/#access_token=web-tok&expires_in=3600&state=${state}`;
      },
    },
    runtime: { getManifest: () => ({ oauth2: { scopes: ['https://www.googleapis.com/auth/drive.file'] } }) },
  };
  assert.equal(await getToken(true), 'web-tok');
  assert.equal(usedGetAuthToken, false);
  assert.equal(authUrl.searchParams.get('client_id'), WEB_AUTH_CLIENT_ID);
  assert.equal(authUrl.searchParams.get('redirect_uri'), 'https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/');
});
