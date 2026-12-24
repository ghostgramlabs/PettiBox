# PettiBox for Chrome

Save the page you're on to PettiBox, and search, edit or delete your saves from the browser.
The extension syncs with the PettiBox Android app through the user's own Google Drive, using
the same "Sync between devices" format as the app, in `My Drive/PettiBox/Sync` (see `../sync-spec/README.md`). The browser is
just another device: it keeps its own merged copy of the library and publishes its own files.

Manifest V3, plain ES modules, no build step.

| File | What it does |
|---|---|
| `sync/model.js` | Merge rules, a port of `SyncModel.kt` |
| `sync/codec.js` | Record and device-file JSON, a port of `SyncCodec.kt` |
| `sync/engine.js` | The browser's library and sync round (storage and Drive passed in) |
| `sync/bytes.js` | gzip and MD5 for device files |
| `browser.js` | Tells Firefox from Chrome and its relatives |
| `drive.js` | Google Drive calls through `chrome.identity` |
| `background.js` | Service worker: schedule, right-click save page/link/selection, file cache, popup requests |
| `popup.*` | Save this tab, quick notes, search & filters, side panel mode, edit, conflict resolution |
| `viewer.*` | On-demand viewer & downloader for photos, PDFs, videos and files shared by phones |
| `options.*` | Language (System + 17 languages), account, interval, this browser's name, HTML & JSON exports |
| `i18n/*` | Runtime localization for all 17 PettiBox languages, RTL support, and localized starter collections |
| `pack.mjs` | Zero-dependency Chrome Web Store ZIP packager (runtime files only) |

## Tests

```
cd extension
node --test test/*.test.js
```

They check the JavaScript engine against every golden case the Kotlin engine generated
(`../sync-spec/vectors/cases.json`), that device files cross both ways between the app and the
extension, and two browsers syncing through a fake Drive. CI runs them on every push.

## Setup (one time, in Google Cloud Console)

The extension signs in with `chrome.identity.getAuthToken`, which needs an OAuth client of type
**Chrome Extension** **in the same Google Cloud project as the Android app**. `drive.file` access
belongs to the project, so that's what lets the extension see the files the app made (tested
2026-09-03). A client in another project would see an empty Drive.

The extension uses its **Chrome Web Store** ID, `dicobjogmfbjcndkgmjgicmjddlocfnd`, everywhere:
`manifest.json` › `key` is the store's public key, so a folder loaded unpacked gets the same ID
as the store build, and one OAuth client serves both.

- OAuth client (Chrome Extension, item ID `dicobjogmfbjcndkgmjgicmjddlocfnd`):
  `785489867134-1slojf27…`, in `manifest.json` › `oauth2.client_id`.
- The scope is `drive.file`, already on the consent screen, so no new verification is needed.
- Check the project: the digits before the first `-` in any client ID must match the Android
  client IDs' digits.

The older development ID (`ejdpmogmafbecaokmpgpfoipoafinpoi`, client `785489867134-pedr…`, key pair
in `%USERPROFILE%\.pettibox-keys\`) is no longer used. A browser that loaded the old unpacked
build keeps that library under the old ID; reload the folder to switch.

## Try it

1. `chrome://extensions` › turn on Developer mode › **Load unpacked** › pick this folder.
2. Click the PettiBox icon › **Sign in with Google**, using the account the phone uses.
3. On the phone: Settings › Sync between devices › Turn on sync.
4. Save a tab in Chrome; tap Sync now on the phone. Edit it on the phone; click ⟳ in the popup.

## Publishing

Store item: `dicobjogmfbjcndkgmjgicmjddlocfnd` (Developer Dashboard). Listing text, permission
justifications and privacy answers: `../store/chrome/CHROME_WEB_STORE_LISTING.md`.

1. Raise `version` in `manifest.json` (the store needs a higher version than the published one).
2. Build the ZIP. The store refuses a `key` in an uploaded manifest and keeps the item's ID on
   its own, so strip it:

   ```
   cd extension
   node pack.mjs --strip-key
   ```

   This writes `dist/pettibox-extension-<version>.zip` with only the runtime files (no `test/`,
   docs or `package.json`). `dist/` is git-ignored.
3. Dashboard › the item › Package › **Upload new package**, then **Submit for review**.

## Firefox

The same files, packed with a different manifest (`firefoxManifest` in `pack.mjs`): Firefox 140 or
newer on a computer.

```
node pack.mjs --firefox        # dist/pettibox-firefox-<version>.zip
```

- **Google sign-in (one time):** in Google Cloud Console, add this to the **Web application**
  client `785489867134-t4tir03p…` › Authorized redirect URIs, exactly, with no slash at the end:
  `http://127.0.0.1/mozoauth2/38d624e5cb2a9b13d569d305a1f6135a6e9116f5`
  Google doesn't accept Firefox's own `extensions.allizom.org` address. The last part is the SHA-1
  of the add-on ID, `pettibox@ghostgramlabs.com`, so the ID must never change.
- **Try it:** `about:debugging#/runtime/this-firefox` › Load Temporary Add-on › pick the ZIP. It's
  gone after Firefox restarts.
- **Publish:** addons.mozilla.org. Texts: `../store/firefox/FIREFOX_LISTING.md`.
- **Differences:** a sidebar instead of the side panel, and Alt+Shift+S saves the page
  (Ctrl+Shift+S takes a screenshot in Firefox).

## What the browser doesn't do (yet)

- Uploading new photos, PDFs and files from Chrome: the browser downloads and views files shared by phones (on demand in `viewer.html`), but uploading binary files originates on phones.
- Locked collections never show here; the browser has no way to unlock them.
- Reminders stay on phones.
- Edge, Brave and other Chromium browsers: `drive.js` falls back to `chrome.identity.launchWebAuthFlow` when `getAuthToken` is unsupported. That flow uses `WEB_AUTH_CLIENT_ID` in `drive.js`, a **Web application** OAuth client in the same Cloud project whose authorized redirect URI is `https://dicobjogmfbjcndkgmjgicmjddlocfnd.chromiumapp.org/`. It can't reuse the manifest's client: a Chrome Extension client holds no redirect URIs, and Google answers `redirect_uri_mismatch` (reported from Edge on 0.2.2).
