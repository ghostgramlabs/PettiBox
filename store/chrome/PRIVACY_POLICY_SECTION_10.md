# Privacy policy: updated section 10 (PettiBox for Chrome)

Replaces section 10 of https://ghostgramlabs.com/PettiBox/privacy.html, which describes the
first extension (save the current tab only). Matches PettiBox for Chrome 0.2.2. When you publish
it, also update the policy's Effective Date.

---

## 10. PettiBox for Chrome

The optional PettiBox extension for Google Chrome lets you save web pages, links, notes and
highlighted text to your PettiBox library from your computer, and search, organize and edit
what you have saved.

**What it reads.** Only what you choose to save:

- the address, title and icon of the tab you are on, when you click the PettiBox button or
  press its keyboard shortcut;
- the address of a link, or the text you highlight, when you use "Save to PettiBox" in the
  right-click menu;
- notes you type into the extension.

It does not read pages you don't save, your browsing history, or anything else in Chrome.

**Google sign-in.** The extension signs in with your Google account through Chrome and asks
for the limited `drive.file` permission, the same one the app uses: it can see only the files
PettiBox itself created in your Google Drive, never the rest of it. It reads your Google
account's email address to make sure Chrome and your phone sync with the same Drive.

**Where your data is kept.** Your library is kept in Chrome's storage on your computer and in
your own Google Drive, in "My Drive / PettiBox / Sync", where it syncs with your PettiBox apps.
Photos, PDFs and files you saved on your phone are downloaded from your Drive only when you
open them in the extension, checked against their content fingerprint, and kept in Chrome's
storage on your computer; files no save uses any more are removed from it. Your language,
theme, sync interval and the name of this browser are kept in Chrome too.

**Locked collections.** Collections you lock in the app reach the extension through sync like
everything else, but the extension never shows them or the saves in them.

**Exports.** When you ask, the extension creates a bookmarks file or a JSON file of your
library and saves it to your computer. It is not sent anywhere.

**What is not collected.** Nothing is sent to the developer. The extension has no analytics,
no advertising, and no code loaded from the internet. It talks only to Google: Google sign-in
and the Google Drive API.

**Removing it.** You can sign out in the extension's settings and choose whether to keep or
remove the library in this browser. Removing the extension deletes its copy from Chrome. Your
library stays in your Google Drive until you delete it from the app (Settings > Sync between
devices > Delete synced data).
