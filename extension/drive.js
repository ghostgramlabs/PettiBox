// Google Drive for the extension: the same My Drive/PettiBox/Sync folder and files
// as the Android app (DriveSyncClient.kt, DriveFolders.kt), under the same drive.file scope. That
// works across the app and the extension because drive.file access belongs to
// the Google Cloud project, and both OAuth clients live in the one project.

import { isFirefox } from './browser.js';
import { gzip, gunzip, md5 } from './sync/bytes.js';
import { SyncFormatError } from './sync/codec.js';

const API = 'https://www.googleapis.com/drive/v3';
const UPLOAD = 'https://www.googleapis.com/upload/drive/v3';
const ROOT = 'PettiBox';
const SYNC = 'Sync';
const LEGACY_SYNC = 'PettiBox Sync'; // older versions kept it at the top of My Drive
const FOLDER_MIME = 'application/vnd.google-apps.folder';

const HEX_SHA = /^[0-9a-f]{1,64}$/i;
const escapeQuery = (s) => String(s).replace(/\\/g, '\\\\').replace(/'/g, "\\'");

export class DriveError extends Error {
  constructor(status, message, reason = null) {
    super(message);
    this.status = status;
    this.reason = reason;
  }
}

// Fallback OAuth token cache for Chromium forks (Edge, Brave, Arc) that lack
// chrome.identity.getAuthToken and use launchWebAuthFlow instead.
const WEB_AUTH_KEY = 'webAuthToken';

// launchWebAuthFlow needs a "Web application" OAuth client (same Cloud project, so drive.file
// still reaches the app's files) whose authorized redirect URI is
// https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/ . The manifest's client is the
// "Chrome Extension" type, which can't hold a redirect URI: Google answers redirect_uri_mismatch.
export const WEB_AUTH_CLIENT_ID = '785489867134-t4tir03pg9b284172npdjsqq73av5v1q.apps.googleusercontent.com';
let webAuthCache = null; // { token, expiresAt }

async function loadWebAuthToken() {
  if (webAuthCache && webAuthCache.expiresAt > Date.now() + 60_000) return webAuthCache.token;
  const got = await chrome.storage?.session?.get?.([WEB_AUTH_KEY]).catch(() => null);
  const saved = got?.[WEB_AUTH_KEY];
  if (saved?.token && saved.expiresAt > Date.now() + 60_000) {
    webAuthCache = saved;
    return saved.token;
  }
  webAuthCache = null;
  return null;
}

async function clearWebAuthToken() {
  webAuthCache = null;
  await chrome.storage?.session?.remove?.([WEB_AUTH_KEY]).catch(() => {});
}

// The account signed in through launchWebAuthFlow, kept across browser restarts. Its tokens last
// an hour and there is no refresh token, so when one runs out a new one is fetched without any
// window (prompt=none), using Google's own sign-in cookie in this browser. Removed on sign-out.
const WEB_AUTH_ACCOUNT_KEY = 'webAuthAccount';
const SILENT_RETRY_MS = 5 * 60_000; // after a failed silent renewal, don't try again for a while
let silentInFlight = null;
let silentFailedAt = 0;
let webAuthEpoch = 0; // moves on at every sign-in and sign-out

async function webAuthAccount() {
  const got = await chrome.storage?.local?.get?.([WEB_AUTH_ACCOUNT_KEY]).catch(() => null);
  return got?.[WEB_AUTH_ACCOUNT_KEY] ?? null;
}

/**
 * Where Google sends the answer. Google only takes addresses whose domain we own, which rules out
 * Firefox's extensions.allizom.org; Firefox accepts this loopback address in its place and never
 * actually loads it. Both are registered on the Web client.
 */
function redirectUrl() {
  const url = chrome.identity.getRedirectURL();
  const id = /^https:\/\/([0-9a-f]+)\.extensions\.allizom\.org\//.exec(url)?.[1];
  return id ? `http://127.0.0.1/mozoauth2/${id}` : url;
}

function webAuthUrl({ prompt, loginHint, state }) {
  const manifest = chrome.runtime?.getManifest?.();
  const scopes = (manifest?.oauth2?.scopes ?? ['https://www.googleapis.com/auth/drive.file']).join(' ');
  const url = new URL('https://accounts.google.com/o/oauth2/v2/auth');
  url.searchParams.set('client_id', WEB_AUTH_CLIENT_ID);
  url.searchParams.set('redirect_uri', redirectUrl());
  url.searchParams.set('response_type', 'token');
  url.searchParams.set('scope', scopes);
  url.searchParams.set('prompt', prompt);
  if (loginHint) url.searchParams.set('login_hint', loginHint);
  url.searchParams.set('state', state);
  return url.toString();
}

/** What Google's redirect holds: { token, expiresAt }, or null for an error (e.g. interaction_required). */
function readWebAuthRedirect(redirected, state) {
  const hash = new URLSearchParams(new URL(redirected).hash.slice(1));
  if (hash.get('state') !== state) throw new Error('mismatched state');
  const token = hash.get('access_token');
  if (!token) return null;
  const expiresIn = Number(hash.get('expires_in') || 3600);
  return { token, expiresAt: Date.now() + Math.max(60, expiresIn - 60) * 1000 };
}

async function keepWebAuthToken(got) {
  webAuthCache = got;
  await chrome.storage?.session?.set?.({ [WEB_AUTH_KEY]: got }).catch(() => {});
}

/** Forgets the token and the account; a renewal still under way is ignored when it ends. */
async function forgetWebAuth() {
  webAuthEpoch++;
  silentInFlight = null;
  await chrome.storage?.local?.remove?.([WEB_AUTH_ACCOUNT_KEY]).catch(() => {});
  await clearWebAuthToken();
}

/** Any answer at all, even "not signed in", means the connection works. */
async function canReachGoogle() {
  try {
    await fetch(`${API}/about?fields=kind`, { signal: AbortSignal.timeout(8_000) });
    return true;
  } catch {
    return false;
  }
}

/** A new token without any window; null when Google wants the user, throws when it can't be reached. */
async function renewWebAuthSilently() {
  const account = await webAuthAccount();
  if (!account || Date.now() - silentFailedAt < SILENT_RETRY_MS) return null;
  if (silentInFlight) return silentInFlight;
  const epoch = webAuthEpoch;
  const job = (async () => {
    const state = crypto.randomUUID();
    let got = null;
    try {
      const redirected = await chrome.identity.launchWebAuthFlow({
        url: webAuthUrl({ prompt: 'none', loginHint: account.email, state }),
        interactive: false,
        // Google's page may redirect from script after it loads: give it time to.
        // (Firefox refuses options it doesn't know.)
        ...(isFirefox ? {} : { abortOnLoadForNonInteractive: false, timeoutMsForNonInteractive: 15_000 }),
      });
      got = redirected ? readWebAuthRedirect(redirected, state) : null;
    } catch (e) {
      // Offline (Wi-Fi not up yet after a restart, say) isn't signed out.
      // Firefox says "Requires user interaction" for both, so there it's checked.
      if (globalThis.navigator?.onLine === false || /could not be loaded/i.test(String(e?.message ?? ''))
        || (isFirefox && !(await canReachGoogle()))) {
        throw new DriveError(0, 'network error');
      }
    }
    // Signed out, or signed in again, meanwhile: this answer is for the old account.
    if (epoch !== webAuthEpoch) return webAuthCache?.token ?? null;
    if (!got) {
      silentFailedAt = Date.now();
      return null;
    }
    await keepWebAuthToken(got);
    return got.token;
  })();
  silentInFlight = job;
  const done = () => { if (silentInFlight === job) silentInFlight = null; };
  job.then(done, done);
  return job;
}

/**
 * The user pressed Sign in: always Google's own window, never a token already held. They may be
 * here to switch to another account, or to grant Drive access they left out.
 */
async function signInWithWebAuth() {
  if (typeof chrome.identity?.launchWebAuthFlow !== 'function') return null;
  const state = crypto.randomUUID();
  const redirected = await chrome.identity.launchWebAuthFlow({ url: webAuthUrl({ prompt: 'select_account', state }), interactive: true });
  if (!redirected) return null;
  const got = readWebAuthRedirect(redirected, state);
  if (!got) throw new Error('no access token returned');
  await forgetWebAuth();
  silentFailedAt = 0;
  await keepWebAuthToken(got);
  await rememberWebAuthAccount(got.token);
  return got.token;
}

async function rememberWebAuthAccount(token) {
  let email = null;
  try {
    const res = await fetch(`${API}/about?fields=user(emailAddress)`, {
      headers: { Authorization: `Bearer ${token}` },
      signal: AbortSignal.timeout(10_000), // sign-in is waiting
    });
    if (res.ok) email = (await res.json())?.user?.emailAddress ?? null;
  } catch { /* without a hint, silent renewal still works when one Google account is signed in */ }
  await chrome.storage?.local?.set?.({ [WEB_AUTH_ACCOUNT_KEY]: { email } }).catch(() => {});
}

/**
 * True only in Google Chrome, where getAuthToken uses the browser's own Google account.
 * Brave, Edge, Opera, Vivaldi etc. may expose getAuthToken too, but with no Chrome sign-in it
 * opens Google's page with the manifest's "Chrome Extension" client and a custom-scheme
 * redirect, which Google rejects ("Error 400: invalid_request"). They use launchWebAuthFlow.
 */
export function isGoogleChrome(nav = globalThis.navigator) {
  if (nav?.brave) return false;
  const brands = nav?.userAgentData?.brands;
  if (Array.isArray(brands)) return brands.some((b) => b?.brand === 'Google Chrome');
  const ua = String(nav?.userAgent ?? '');
  return /Chrome\//.test(ua) && !/Edg\/|OPR\/|Brave|Vivaldi|YaBrowser|SamsungBrowser/.test(ua);
}

// Vivaldi, Helium and others call themselves "Google Chrome", but have no browser sign-in behind
// getAuthToken: it may never answer. So until it has once given a token here, a silent call that
// stays unanswered means this isn't really Chrome, and the web flow is used instead.
const CHROME_AUTH_KEY = 'chromeAuthWorked';
const CHROME_AUTH_WAIT_MS = 5_000;
let chromeAuthDead = false; // for this worker's lifetime

async function chromeAuthWorked() {
  const got = await chrome.storage?.local?.get?.([CHROME_AUTH_KEY]).catch(() => null);
  return !!got?.[CHROME_AUTH_KEY];
}

/** getAuthToken's token or null. A silent call throws a network DriveError if it gets no answer. */
async function chromeAuthToken(interactive) {
  const asked = chrome.identity.getAuthToken({ interactive });
  let timer;
  const result = interactive ? await asked : await Promise.race([asked, new Promise((_, reject) => {
    timer = setTimeout(() => reject(new DriveError(0, 'network error')), CHROME_AUTH_WAIT_MS);
  })]).finally(() => clearTimeout(timer));
  const token = (typeof result === 'string' ? result : result?.token) || null;
  if (token && !(await chromeAuthWorked())) await chrome.storage?.local?.set?.({ [CHROME_AUTH_KEY]: true }).catch(() => {});
  return token;
}

/** True when getAuthToken doesn't answer. Asked before an interactive call, which can't be timed. */
async function chromeAuthHangs() {
  if (chromeAuthDead) return true;
  if (await chromeAuthWorked()) return false;
  try {
    await chromeAuthToken(false);
  } catch (e) {
    chromeAuthDead = e instanceof DriveError; // any other error is an answer
  }
  return chromeAuthDead;
}

/**
 * An access token, or null when the user has to sign in. Interactive shows Google's sheet.
 * Not interactive, it throws a network DriveError when Google couldn't be reached: that says
 * nothing about being signed out, so callers try again later instead of asking for a sign-in.
 */
export async function getToken(interactive) {
  if (typeof chrome.identity?.getAuthToken !== 'function' || !isGoogleChrome()) return webAuthToken(interactive);
  if (chromeAuthDead || (interactive && await chromeAuthHangs())) return webAuthToken(interactive);
  // Signed in through the web flow: it stays in charge until Chrome's own sign-in replaces it.
  if (!interactive && await webAuthAccount()) return webAuthToken(false);
  try {
    const token = await chromeAuthToken(interactive);
    if (token && interactive) await forgetWebAuth(); // Chrome's own account is in charge now
    return token;
  } catch (e) {
    if (e instanceof DriveError) { // no answer
      if (await chromeAuthWorked()) throw e; // real Chrome on a slow connection
      chromeAuthDead = true;
      return webAuthToken(false);
    }
    // "The user turned off browser signin": Chrome's "Allow Chrome sign-in" is off (often by a
    // work policy), so getAuthToken can never work here. Someone who signed in through the web
    // flow because of that has a remembered account, and stays with it.
    const unavailable = /not supported|unsupported|browser sign-?in/i.test(String(e?.message ?? ''));
    if (unavailable) return webAuthToken(interactive);
    if (interactive) throw new Error(`Google sign-in failed: ${e?.message ?? e}`);
    return null;
  }
}

async function webAuthToken(interactive) {
  if (!interactive) return (await loadWebAuthToken()) ?? renewWebAuthSilently();
  try {
    return await signInWithWebAuth();
  } catch (e) {
    throw new Error(`Google sign-in failed: ${e?.message ?? e}`);
  }
}

export async function signOut() {
  known = null;
  const webToken = await loadWebAuthToken();
  await forgetWebAuth(); // first, so nothing is renewed below
  const token = webToken ?? await getToken(false).catch(() => null);
  if (!token) return;
  await chrome.identity?.removeCachedAuthToken?.({ token }).catch(() => {});
  // Also revoke, so the next sign-in can pick a different account.
  await fetch(`https://oauth2.googleapis.com/revoke?token=${encodeURIComponent(token)}`, { method: 'POST' }).catch(() => {});
}

/** No answer within this long counts as a network failure (bigger for file transfers). */
const TIMEOUT_MS = 30_000;
const TRANSFER_TIMEOUT_MS = 120_000;

/**
 * One Drive request. The time limit covers the whole answer, body included:
 * the reply's json(), text(), arrayBuffer() and blob() still run under it, so
 * a reply that stalls half-way fails (and is retried) instead of holding the
 * sync queue. A body nobody reads is released when the limit passes.
 */
async function call(auth, url, init = {}, retried = false) {
  const token = typeof auth === 'string' ? auth : auth.token;
  const transfer = url.includes('alt=media') || url.startsWith(UPLOAD);
  const controller = new AbortController();
  let timedOut = false;
  let onTimeout = () => {};
  const timer = setTimeout(() => { timedOut = true; controller.abort(); onTimeout(); }, transfer ? TRANSFER_TIMEOUT_MS : TIMEOUT_MS);
  timer.unref?.(); // where timers can keep a process open (tests), a reply nobody reads must not
  const expired = new Promise((_, reject) => {
    onTimeout = () => reject(new DriveError(0, 'Google Drive took too long to answer'));
  });
  expired.catch(() => {});
  let res;
  try {
    res = await Promise.race([fetch(url, {
      ...init,
      signal: controller.signal,
      headers: { ...(init.headers ?? {}), Authorization: `Bearer ${token}` },
    }), expired]);
  } catch (e) {
    clearTimeout(timer);
    if (e instanceof DriveError) throw e;
    throw new DriveError(0, timedOut || controller.signal.aborted ? 'Google Drive took too long to answer' : 'network error');
  }
  if (res.status === 401) {
    // A stale cached token: drop it and silently fetch a fresh one once
    // before asking the user to sign in again.
    await chrome.identity?.removeCachedAuthToken?.({ token }).catch(() => {});
    await clearWebAuthToken();
    if (!retried && typeof auth === 'object') {
      clearTimeout(timer);
      const fresh = await getToken(false);
      if (fresh) {
        auth.token = fresh;
        if (known && known.token === token) known = null;
        return call(auth, url, init, true);
      }
    }
  }
  if (!res.ok) {
    let reason = null;
    try {
      const errBody = await Promise.race([res.json(), expired]);
      reason = errBody?.error?.errors?.[0]?.reason ?? errBody?.error?.status ?? null;
    } catch { /* ignore non-JSON error body */ }
    clearTimeout(timer);
    throw new DriveError(res.status, `Drive request failed (${res.status})`, reason);
  }
  const body = (read) => async () => {
    try {
      return await Promise.race([read(), expired]);
    } catch (e) {
      if (e instanceof DriveError) throw e;
      throw new DriveError(0, timedOut ? 'Google Drive took too long to answer' : 'network error');
    } finally {
      clearTimeout(timer);
    }
  };
  return {
    ok: true,
    status: res.status,
    headers: res.headers,
    json: body(() => res.json()),
    text: body(() => res.text()),
    arrayBuffer: body(() => res.arrayBuffer()),
    blob: body(() => res.blob()),
  };
}

const q = (s) => encodeURIComponent(s);

/** Files and folders matching [query], oldest first: [{ id, parents, name, folder }]. */
async function folders(token, query) {
  const out = [];
  let page = null;
  do {
    const url = `${API}/files?q=${q(query)}&orderBy=createdTime&pageSize=1000&fields=${q('nextPageToken,files(id,parents,name,mimeType,explicitlyTrashed,appProperties)')}` +
      (page ? `&pageToken=${q(page)}` : '');
    const body = await (await call(token, url)).json();
    for (const f of body.files ?? []) {
      out.push({
        id: f.id, parents: f.parents ?? [], name: f.name, folder: f.mimeType === FOLDER_MIME,
        explicitlyTrashed: f.explicitlyTrashed === true, mergedInto: f.appProperties?.pettiboxMergedInto ?? null,
      });
    }
    page = body.nextPageToken ?? null;
  } while (page);
  return out;
}

const named = (name, parent) =>
  `name = '${escapeQuery(name)}' and mimeType = '${FOLDER_MIME}' and trashed = false` + (parent ? ` and '${escapeQuery(parent)}' in parents` : '');

async function move(token, id, { to, from = [], name }) {
  const params = `addParents=${q(to)}` + (from.length ? `&removeParents=${q(from.join(','))}` : '') + '&fields=id';
  await call(token, `${API}/files/${id}?${params}`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json; charset=UTF-8' },
    body: JSON.stringify(name ? { name } : {}),
  });
}

/**
 * Moves everything in [from] into [into]; a sub-folder [into] already has
 * (two "files" folders, say) is merged the same way rather than moved
 * alongside. [from] is never deleted: once a fresh look finds it empty it
 * goes to Drive's trash, so anything a device put there at that very moment
 * can still be recovered, and devices stop using it (see openFolder).
 */
async function mergeInto(token, from, into) {
  const existing = await folders(token, `'${into}' in parents and trashed = false and mimeType = '${FOLDER_MIME}'`);
  for (const f of await folders(token, `'${from}' in parents and trashed = false`)) {
    const same = f.folder ? existing.find((e) => e.name === f.name) : null;
    if (same) await mergeInto(token, f.id, same.id);
    else await move(token, f.id, { to: into, from: f.parents });
  }
  if ((await folders(token, `'${from}' in parents and trashed = false`)).length) return; // more arrived: next time
  // Labelled, so anything a device puts in it from now on is moved out
  // again (see drain) rather than lost with it.
  await call(token, `${API}/files/${from}?fields=id`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json; charset=UTF-8' },
    body: JSON.stringify({ trashed: true, appProperties: { pettiboxMergedInto: into } }),
  }).catch(() => {});
}

/**
 * Brings back into [into] anything put in a folder PettiBox merged into it
 * after it was trashed (a device still using the old folder at that moment).
 * Only folders PettiBox itself retired are drained, never ones a person trashed.
 */
async function drain(token, into, name, parent) {
  const retired = await folders(token, `name = '${name}' and mimeType = '${FOLDER_MIME}' and trashed = true and '${parent}' in parents`);
  for (const r of retired.filter((x) => x.mergedInto === into)) {
    const existing = await folders(token, `'${into}' in parents and trashed = false and mimeType = '${FOLDER_MIME}'`);
    for (const c of await folders(token, `'${r.id}' in parents`)) {
      if (c.explicitlyTrashed) continue;
      const same = c.folder ? existing.find((x) => x.name === c.name) : null;
      if (same) await drain(token, same.id, c.name, r.id).then(() => mergeInto(token, c.id, same.id));
      else await move(token, c.id, { to: into, from: c.parents });
    }
  }
}

/** The oldest of several same-named folders; the rest are folded into it (and late arrivals drained back). */
async function settle(token, found, name, parent) {
  if (!found.length) return null;
  for (const extra of found.slice(1)) await mergeInto(token, extra.id, found[0].id);
  if (name) await drain(token, found[0].id, name, parent);
  return found[0].id;
}

async function createFolder(token, name, parent) {
  await call(token, `${API}/files?fields=id`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json; charset=UTF-8' },
    body: JSON.stringify({ name, mimeType: FOLDER_MIME, parents: [parent] }),
  });
}

async function findOrCreate(token, name, parent) {
  const found = await settle(token, await folders(token, named(name, parent)), name, parent);
  if (found) return found;
  await createFolder(token, name, parent);
  // Another device may have made one at the same moment: settle on the oldest.
  return settle(token, await folders(token, named(name, parent)), name, parent);
}

/** My Drive/PettiBox/Sync, with an older top-level "PettiBox Sync" moved in. */
async function syncFolder(token) {
  const root = await findOrCreate(token, ROOT, 'root');
  const legacy = await folders(token, named(LEGACY_SYNC));
  const current = await settle(token, await folders(token, named(SYNC, root)), SYNC, root);
  if (current) {
    for (const old of legacy) await mergeInto(token, old.id, current);
    return current;
  }
  if (legacy.length) {
    await move(token, legacy[0].id, { to: root, from: legacy[0].parents, name: SYNC });
    for (const old of legacy.slice(1)) await mergeInto(token, old.id, legacy[0].id);
    return legacy[0].id;
  }
  return findOrCreate(token, SYNC, root);
}

async function findFolder(token, name, parent) {
  const found = await folders(token, named(name, parent));
  return found.length ? found[0].id : null;
}

// The folder hardly ever changes; look it up once per worker lifetime and
// account, and check it's still in use (not trashed by a merge) each round.
let known = null; // { token, id }

async function stillInUse(token, id) {
  try {
    const body = await (await call(token, `${API}/files/${id}?fields=${q('trashed')}`)).json();
    return body.trashed !== true;
  } catch (e) {
    if (e?.status === 404) return false;
    throw e;
  }
}

/** The SyncTransport the engine uses. */
export const driveTransport = {
  async open() {
    const initial = await getToken(false);
    if (!initial) return null;
    const token = { token: initial };
    // Found (and duplicates merged) only when first needed, after the
    // engine has checked whose Drive this is.
    let checked = false;
    const folder = async () => {
      if (!checked) {
        if (known?.token !== token.token || !(await stillInUse(token, known.id))) {
          const id = await syncFolder(token);
          known = { token: token.token, id };
        }
        checked = true;
      }
      return known.id;
    };
    return {
      async list() {
        const out = [];
        let page = null;
        do {
          const query = `'${await folder()}' in parents and trashed = false and name contains 'd-'`;
          const url = `${API}/files?q=${q(query)}&pageSize=1000&fields=${q('nextPageToken,files(id,name,md5Checksum,modifiedTime)')}` +
            (page ? `&pageToken=${q(page)}` : '');
          const body = await (await call(token, url)).json();
          for (const f of body.files ?? []) {
            out.push({ id: f.id, name: f.name, md5: f.md5Checksum ?? '', modifiedAt: Date.parse(f.modifiedTime ?? '') || 0 });
          }
          page = body.nextPageToken ?? null;
        } while (page);
        return out;
      },
      async read(file) {
        const bytes = new Uint8Array(await (await call(token, `${API}/files/${file.id}?alt=media`)).arrayBuffer());
        if (file.md5 && md5(bytes) !== file.md5.toLowerCase()) throw new SyncFormatError(`${file.name} arrived damaged`);
        try {
          return await gunzip(bytes);
        } catch {
          throw new SyncFormatError(`${file.name} isn't a valid sync file`);
        }
      },
      async write(name, json, existingId) {
        const body = await gzip(json);
        if (existingId) {
          await call(token, `${UPLOAD}/files/${existingId}?uploadType=media&fields=id`, {
            method: 'PATCH', headers: { 'Content-Type': 'application/gzip' }, body,
          });
          return;
        }
        const boundary = 'pettibox-sync-' + crypto.randomUUID();
        const head = `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n` +
          JSON.stringify({ name, parents: [await folder()] }) +
          `\r\n--${boundary}\r\nContent-Type: application/gzip\r\n\r\n`;
        const tail = `\r\n--${boundary}--\r\n`;
        await call(token, `${UPLOAD}/files?uploadType=multipart&fields=id`, {
          method: 'POST',
          headers: { 'Content-Type': `multipart/related; boundary=${boundary}` },
          body: new Blob([head, body, tail]),
        });
      },
      /** Photos, PDFs and pictures the phones shared: sha -> { id, size, mime }. */
      async storedFiles() {
        // Two devices may each have made a files folder: fold them into one.
        const files = await settle(token, await folders(token, named('files', await folder())), 'files', await folder());
        const out = {};
        if (!files) return out;
        let page = null;
        do {
          const query = `'${files}' in parents and trashed = false`;
          const url = `${API}/files?q=${q(query)}&pageSize=1000&fields=${q('nextPageToken,files(id,name,size,mimeType)')}` +
            (page ? `&pageToken=${q(page)}` : '');
          const body = await (await call(token, url)).json();
          for (const f of body.files ?? []) {
            out[f.name.split('.')[0]] = { id: f.id, size: Number(f.size ?? 0), mime: f.mimeType ?? 'application/octet-stream' };
          }
          page = body.nextPageToken ?? null;
        } while (page);
        return out;
      },
      /**
       * A shared file a phone's clean-up put in Drive's trash although a save
       * needs it: taken back out into the files folder. Null if there's none.
       */
      async restoreFile(sha) {
        if (!HEX_SHA.test(String(sha ?? ''))) return null;
        const cleanSha = String(sha).toLowerCase();
        const lookup = async (query) => {
          const body = await (await call(token, `${API}/files?q=${q(query)}&fields=${q('files(id,name,parents,size,mimeType)')}`)).json();
          return (body.files ?? []).find((x) => x.name.split('.')[0] === cleanSha) ?? null;
        };
        // In files-removed, waiting out its last 30 days; or in Drive's trash (older phones).
        const removed = await findFolder(token, 'files-removed', await folder());
        const f = (removed && await lookup(`name contains '${cleanSha}' and trashed = false and '${removed}' in parents`))
          ?? await lookup(`name contains '${cleanSha}' and trashed = true`);
        if (!f) return null;
        const files = await settle(token, await folders(token, named('files', await folder())), 'files', await folder())
          ?? (await createFolder(token, 'files', await folder()), await findFolder(token, 'files', await folder()));
        const params = `addParents=${q(files)}` + ((f.parents ?? []).length ? `&removeParents=${q(f.parents.join(','))}` : '') + '&fields=id';
        await call(token, `${API}/files/${f.id}?${params}`, {
          method: 'PATCH',
          headers: { 'Content-Type': 'application/json; charset=UTF-8' },
          body: JSON.stringify({ trashed: false }),
        });
        return { id: f.id, size: Number(f.size ?? 0), mime: f.mimeType ?? 'application/octet-stream' };
      },
      async readFile(id) {
        return (await call(token, `${API}/files/${id}?alt=media`)).blob();
      },
      /**
       * The reset marker's content (null if sync was never reset). Two
       * devices resetting at once can leave two markers: every device takes
       * the smallest content, so all agree on the same one.
       */
      async resetMarker() {
        const query = `'${await folder()}' in parents and trashed = false and name = 'pettibox-sync-reset.json'`;
        const body = await (await call(token, `${API}/files?q=${q(query)}&fields=${q('files(id)')}`)).json();
        const found = body.files ?? [];
        if (!found.length) return null;
        const texts = [];
        for (const f of found) texts.push(await (await call(token, `${API}/files/${f.id}?alt=media`)).text());
        return texts.sort()[0];
      },
      /** The signed-in account's email; throws if Drive can't say (sync then waits). */
      async accountEmail() {
        const body = await (await call(token, `${API}/about?fields=${q('user(emailAddress)')}`)).json();
        if (!body.user?.emailAddress) throw new DriveError(503, 'Google Drive didn\'t say which account this is');
        return body.user.emailAddress;
      },
    };
  },
};
