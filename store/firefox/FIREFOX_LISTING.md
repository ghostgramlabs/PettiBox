# PettiBox for Firefox: addons.mozilla.org listing

Upload `extension/dist/pettibox-firefox-<version>.zip` (`node pack.mjs --firefox`) at
https://addons.mozilla.org/developers/ › Submit a New Add-on › On this site.
Platform: **Firefox** only (not Firefox for Android).

| Field | Value |
|---|---|
| Name | PettiBox |
| Summary | Save pages to PettiBox and search your library. Syncs with the PettiBox app through your own Google Drive. |
| Categories | Bookmarks |
| Support email | ghostgramlabs@gmail.com |
| Homepage | https://ghostgramlabs.com/PettiBox/ |
| Privacy policy | https://ghostgramlabs.com/PettiBox/privacy.html (section 10 names Chrome only: add Firefox first) |
| License | Your choice; it should match the repository's LICENSE |
| Source code needed? | No. Nothing is minified or built; the files are the source. |

**Description:**

```
Save any page in one click, and find it again on your phone.

PettiBox for Firefox is the browser companion to the PettiBox app for Android. Everything you save in Firefox shows up in the app, and everything you save on your phone shows up here. Your library syncs through your own Google Drive, so there's no PettiBox account and no PettiBox server.

SAVE WITHOUT BREAKING YOUR FLOW
• Click the toolbar icon, or press Alt+Shift+S (Control+Shift+S on Mac), to save the page you're on.
• Right-click a link to save it without opening it.
• Highlight text and right-click to keep it as a note, with a link back to the page.
• Put a save in a collection, and add tags and notes.

FIND IT AGAIN
• Search titles, links, notes, tags, and the text PettiBox recognized in photos on your phone.
• Open PettiBox in the sidebar to keep your library next to the page you're reading.
• View and download the photos and PDFs you saved on your phone.

PRIVATE BY DESIGN
• Your saves live in your browser and in your own Google Drive. The developer never receives them.
• PettiBox can see only the files it created itself, not the rest of your Drive.

WHAT YOU NEED
• The PettiBox app on an Android phone, with Settings › Sync between devices turned on.
• The same Google account in the app and in Firefox.
```

**Notes for the reviewer:**

```
Sync signs in with Google (identity.launchWebAuthFlow, drive.file scope) and stores data only in the user's own Google Drive. Saving, notes, search and the sidebar can all be tested without signing in. The declared data types cover what is sent to the user's own Drive (saved links, titles, notes) and the account email sent to Google as a sign-in hint. Nothing is sent to the developer. The same code ships to the Chrome Web Store, so Chrome-only calls (getAuthToken, sidePanel) are present but skipped in Firefox.
```
