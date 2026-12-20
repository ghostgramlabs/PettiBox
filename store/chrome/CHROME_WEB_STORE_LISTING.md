# PettiBox for Chrome: Chrome Web Store listing

Everything to paste into the Chrome Web Store Developer Dashboard, field by field.
The upload steps are in `extension/README.md` › Publishing.

---

## Package

| Field | Value |
|---|---|
| Name (from manifest) | PettiBox |
| Summary (from manifest, max 132) | Save pages to PettiBox and search your library. Syncs with the PettiBox app through your own Google Drive. |
| Version | 0.2.3 |

## Store listing tab

**Category:** Workflow & Planning (under Productivity)

**Language:** English (the extension itself is in 17 languages)

**Detailed description** (paste as is):

```
Save any page in one click, and find it again on your phone.

PettiBox for Chrome is the browser companion to the PettiBox app for Android. Everything you save in Chrome shows up in the app, and everything you save on your phone shows up here. Your library syncs through your own Google Drive, so there's no PettiBox account and no PettiBox server.

SAVE WITHOUT BREAKING YOUR FLOW
• Click the toolbar icon, or press Ctrl+Shift+S (⌘+Shift+S on Mac), to save the page you're on.
• Right-click a link to save it without opening it.
• Highlight text and right-click to keep it as a note, with a link back to the page.
• Write quick notes straight from the popup.
• Put a save in a collection with one tap, and add tags and notes.

FIND IT AGAIN
• Search titles, links, notes, tags, and the text PettiBox recognized in photos and screenshots on your phone.
• Filter by collection or by type: links, notes, photos, PDFs.
• Open PettiBox in Chrome's side panel to keep your library next to the page you're reading.
• View the photos and PDFs you saved on your phone, and download them.

ONE LIBRARY, EVERY DEVICE
• Edit a save in Chrome and it changes on your phone, and the other way round.
• If the same save was edited on two devices before they synced, PettiBox shows both versions and lets you pick.
• Pin, favorite, archive, move to Recently deleted, and restore, just like in the app.
• Export your links as a bookmarks file any browser can import, or your whole library as JSON.

PRIVATE BY DESIGN
• Your saves live in your browser and in your own Google Drive. The developer never receives them.
• PettiBox uses Google's limited "drive.file" permission: it can see only the files PettiBox itself created, not the rest of your Drive.
• Locked collections from the app never appear in the browser.

IN YOUR LANGUAGE
English, Español, Deutsch, Français, Bahasa Indonesia, Türkçe, 日本語, हिन्दी, العربية, Português (Brasil), Русский, Tiếng Việt, বাংলা, తెలుగు, தமிழ், Ελληνικά and മലയാളം, plus light and dark themes.

WHAT YOU NEED
• The PettiBox app on an Android phone, with Settings › Sync between devices turned on.
• The same Google account in the app and in Chrome.

Photos, PDFs, and files are added from your phone; Chrome shows and downloads them. Reminders stay on your phone.
```

**Graphics** (still to make):
- Screenshots: 1 to 5, at 1280×800 (or 640×400). Suggested shots:
  1. Popup on an article, with the save chips showing.
  2. Side panel open next to a page, library and filters visible.
  3. Right-click menu showing "Save selection as note to PettiBox".
  4. Viewer showing a photo saved from the phone.
  5. Popup in dark theme or another language.
- Small promo tile: 440×280 (required).
- Marquee 1400×560: optional.
- Store icon: `screenshots/pettibox-store-icon-128.png` (128×128: 96×96 artwork with 16 px transparent padding, as the store asks).

**Links:**
- Homepage: https://ghostgramlabs.com/PettiBox/
- Support: ghostgramlabs@gmail.com
- Privacy policy: not on this tab; it goes on the **Privacy** tab (below).

## Privacy practices tab

**Single purpose:**

```
Save web pages, links, and notes to the user's PettiBox library and keep it in sync with the PettiBox Android app through the user's own Google Drive.
```

**Permission justifications:**

| Permission | Justification |
|---|---|
| identity | Signs the user in with their Google account so PettiBox can sync their library through their own Google Drive. |
| storage | Keeps the user's library and sync settings in the browser so it works offline. |
| unlimitedStorage | A library can hold thousands of saves plus cached photos and PDFs, more than the default storage quota allows. |
| alarms | Runs sync in the background at the interval the user picks in Options. |
| contextMenus | Adds "Save page", "Save link" and "Save selection as note" to the right-click menu. |
| activeTab | Reads the URL and title of the current tab only when the user clicks the toolbar icon or presses the save shortcut, so it can be saved. |
| favicon | Shows each saved site's icon in the popup. |
| sidePanel | Lets the user open their library in Chrome's side panel next to the page they're reading. |
| Host: www.googleapis.com | Reads and writes PettiBox's own sync files in the user's Google Drive (Drive API, drive.file scope). |
| Host: oauth2.googleapis.com | Revokes the Google sign-in when the user signs out, so they can pick another account next time. |

**Remote code:** No, I am not using remote code. (All code ships in the package; the extension loads no scripts from the web.)

**Data usage:** tick these, since the extension handles them, even though none of it reaches the developer:
- Personally identifiable information: the Google account email, used to check that Chrome and the phone sync the same Drive.
- Website content: titles, links, and highlighted text the user chooses to save.

Then tick all three certifications:
- I do not sell or transfer user data to third parties, outside of the approved use cases.
- I do not use or transfer user data for purposes that are unrelated to my item's single purpose.
- I do not use or transfer user data to determine creditworthiness or for lending purposes.

**Privacy policy URL** (the last box on the Privacy tab, below the certifications):

```
https://ghostgramlabs.com/PettiBox/privacy.html
```

Section 10 of that policy already covers the extension.

## Distribution tab

- Visibility: **Public** (you're announcing it).
- Regions: all regions.
