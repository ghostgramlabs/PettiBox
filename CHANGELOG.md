# Changelog

User-facing changes to PettiBox, newest first. Version numbers match the Google Play release
(`versionName` in `app/build.gradle.kts`).

## Unreleased (Android: not on Google Play yet)

- A + button inside every collection: add a link, note, picture, file or whatever is on the
  clipboard straight into it, without going back to Home.
- Better collection suggestions when saving. They learn, on the phone, from where you filed earlier
  saves from the same site or with similar titles, including in your own collections, and no longer
  trip over parts of words ("facebook" isn't a book).
  They also read what the page says it is (a recipe, book, film, product...), in any language, and
  know that a collection you named "Cooking" or "Películas" is for recipes or films.
- Browse > Not sorted lists saves without a collection, each with a suggested one to tap.
- Move several saves at once: Select in Browse now has Move, with Undo.
- Inside a collection, a row of its tags filters the list.
- A suggestion that arrives after the page has loaded is now visible; it was hidden above the list.
- When connecting Google Drive fails, the message now ends with Google Play services' error
  code, like "(8)", so a report says what went wrong.
- Settings > Sync between devices names Chrome, Edge, Brave and Firefox, and Send link shares both
  the Chrome Web Store and the Firefox Add-ons link.

## Browser extension 0.2.6 - 2026-12-26

- Signing in works in Helium, Vivaldi and other browsers that identify themselves as Google Chrome.
  It stayed on "Signing in…" and never opened Google's window.
- The language list in settings no longer waits for the sign-in check; in those browsers it stayed
  empty.

## Browser extension 0.2.5 - 2026-12-24

- PettiBox for Firefox (140 or newer), on Firefox Add-ons since 2026-12-27.
- Brave, Edge and other Chromium browsers stay signed in after the browser is closed or an hour
  has passed.
- Signing in works in Chrome with "Allow Chrome sign-in" turned off.
- Sign in always lets you pick the Google account, and being offline no longer looks like being
  signed out.

## 2.0.21 - 2026-12-20

- PettiBox for Chrome 0.2.3: signing in now works in Microsoft Edge, Brave and other
  Chromium browsers. They stopped at Google's "Access blocked: redirect_uri_mismatch" page.
- The Settings tour no longer gets stuck: Next, Skip and Done often ignored taps on a phone.
  It now opens by itself only for new users; everyone can still start it from Help > Take the
  tour.

## 2.0.20 - 2026-12-20

- Settings > Sync between devices now shows PettiBox for Chrome: save pages on your computer
  into the same library, signed in with the same Google account. Send link shares the Chrome
  Web Store link (email, chat) so you can open it on your computer, since Chrome on a phone
  can't install extensions.
- Settings is tidier: sections are grouped (Look & language, Your library, Saving & reading,
  Privacy & help) and fold away until tapped. A short spotlight tour shows where things are the
  first time, and Help > Take the tour replays it. Tapping "Safety copy is off" opens Backup.
- PettiBox for Chrome 0.2.2: saving a link that's in a locked collection now makes a new save
  in the browser, as on the phone, instead of seeming to do nothing.

## 2.0.19 - 2026-12-16

- Fixed: locking a collection, or renaming it or changing its emoji or color, could take every
  save out of it, leaving the collection empty. The saves were never deleted: they stayed in
  the app, unfiled, and Search still finds them.
- New: a "+ New" button in Home (beside Browse) and in Browse (beside Collections) creates a
  collection. When a collection search finds nothing, Create "name" makes it with that name.

## 2.0.18 - 2026-12-01

(2.0.17, build 32, was uploaded to Play but replaced by this build before release. This build
also uses "Paramètres" for Settings in the French Open with hint.)

- Open with: when a saved link can open in an app made for that site, like a Reddit link and
  the Reddit app, PettiBox asks which app to use and remembers it for that website. Links that
  only a browser can open still go to your default browser.
- Opening an attached file in another app remembers your pick for that file type, instead of
  asking every time.
- Long-press Open original to pick a different app. Settings > Open with lists each remembered
  choice, and Forget makes PettiBox ask again. Choices stay on this phone.

## 2.0.16 - 2026-11-22

(2.0.15, build 30, was uploaded to Play but replaced by this build before release.)

- PettiBox is now in 17 languages: English, Spanish, German, French, Indonesian, Turkish,
  Japanese, Hindi, Arabic, Portuguese (Brazil), Russian, Vietnamese, Bengali, Telugu, Tamil,
  Greek and Malayalam, with a language picker in Settings.
- Settings > About links to the privacy policy and terms of use, which open on ghostgramlabs.com.
- Screen titles now shrink a little to fit on small phones and in longer languages, instead of
  being cut off with "…". The Tamil home title is also shorter.

## 2.0.13 and 2.0.14 - 2026-11

- Scanned Russian is read in Cyrillic and in the right order, and a PDF can be read whole.
- Unused photos and files are only removed from Google Drive once every device listed in
  Settings shows it no longer uses them: first moved to a PettiBox "files-removed" folder for
  30 days (moved straight back if anything needs them), then deleted. A phone that was offline
  for months can't come back to a missing photo.
- Saves deleted for good no longer leave their title, note and link in Google Drive once every
  device has the deletion and 30 days have passed. If a device that missed the deletion edits
  the save, it comes back whole.
- Sync hardening from the design audit (audit/SYNC_SYSTEM_DESIGN_AUDIT.md): a library only syncs
  with its own Google account; "Delete synced data" can't be undone by a device that was mid-sync;
  unused photos go to Drive's trash (recoverable) instead of being deleted, and come back if a save
  needs them; duplicate Drive folders are merged without deleting anything; damaged or malformed
  sync files are rejected whole; a device re-sends its own files if they go missing; a pending
  "removal review" no longer holds back your own changes, and is asked again if more removals
  arrive; a newer app version on another device is reported; and no safety copy means no mass
  removal.
- Sync fixes from an architecture review: a save that reaches a device before its collection is
  filed into it when the collection arrives (and is never taken out of it); an edit made while a
  sync is applying changes is no longer overwritten; and a phone set up by copying another one
  (phone-to-phone transfer) gets its own sync identity instead of overwriting the other's files.
- Sync is quicker to show changes: an edit goes out about 3 seconds after you stop (it used to
  wait a minute on the phone and half a minute in Chrome), the app checks for changes every
  30 seconds while it's open, and tapping Sync during a sync runs one more after it.
- Home has a Sync button and a "Synced 2 min ago" line while sync is on.
- Saves list in the same order on every device: "Recently edited" uses the time of the last
  real edit, and saves with the same time are always ordered the same way.
- Tags read the same way in the app and the Chrome extension (a leading # is dropped and
  tags are up to 24 characters), so a tag no longer changes shape on its way between them.
- Big photos, videos and PDFs (5 MB and up) now sync in pieces: after a dropped connection,
  uploads and downloads carry on where they stopped instead of starting over.
- Removing one photo or file from a save now sticks. Before, it was only removed once the
  "Item removed" message was swiped away, and leaving the screen undid it.
- Photos, PDFs and files that no save on any device has used for 30 days are now removed
  from Google Drive, so deleted files stop using your Drive storage.
- Removing one file from a save with several no longer brings it back on other devices
  (it reappeared in the Chrome extension when it was the first file).
- Chrome extension: a save with several photos, PDFs or files now opens as a gallery
  (arrows, ← / → keys and a strip of thumbnails) instead of showing only the first file,
  and its card shows how many files it has.
- A save edited on two devices at once now pulses amber in the app and the Chrome extension
  (with a count on the extension's toolbar icon) until someone picks a version. Choosing on
  any one device is enough: the others stop asking after their next sync.
- PettiBox is now open source under the Apache License 2.0.
- Locked collections: lock a collection from Edit collection and it disappears from Home,
  Browse, search, the widget and nudges until you open Browse › Locked with your fingerprint,
  face or phone PIN. Reminders from it don't show the title. To leave no trace in Browse,
  turn off "Show Locked in Browse" and open them from Settings › Privacy instead.
- Links without a preview image get a screenshot of the page instead, and any link can switch
  to one with "Use a page screenshot as the picture".
- With more than 8 collections, moving a save opens a searchable collection list.
- Sync between devices through your own Google Drive: every phone and tablet keeps the same
  library, on a schedule you choose (30 minutes to weekly, or manual), plus when you open the
  app and shortly after a change. Photos and files sync too (Wi-Fi only by default). Edits made
  on two devices at once are both kept until you pick one; a delete never wipes an edit made
  elsewhere; anything removed by sync waits in Recently deleted; and a large removal from
  another device pauses for your OK, with a backup made first.
- PettiBox for Chrome: save the page you're on in one tap (or Ctrl+Shift+S), see pictures, search,
  edit, and download your library as a bookmarks file. It syncs with the app through your Drive.
- Everything PettiBox keeps in Google Drive is now in one "PettiBox" folder (Backups and Sync
  inside). The old "PettiBox Backups" folder moves in by itself, with every backup.
- Turning sync off never deletes anything on the phone; you can also remove this phone's copy from
  Drive, or delete all synced data from Drive (sync then stops on every device, and each keeps its
  library).

## 2.0.12 - 2026-10-02

Versions 2.0.9 to 2.0.11 were never rolled out; their changes ship in 2.0.12.

- Share several PDFs or files at once, or pick several in the app.
- App lock locks as soon as the screen turns off, and you can choose when it relocks.
- The widget shows your saves while PettiBox is unlocked.
- Restore straight from backups saved on this phone.
- Search finds every match and updates as you save.
- Fixed: Next/Previous in the photo viewer, images saved as PDFs, duplicate links that differ
  only by capital letters, drafts lost when rotating the screen, and empty notes being saved.
- Fixed: files left behind by failed or duplicate restores.

## 2.0.8 - 2026-10-01

- Pinch-zoom for saved images and an in-app PDF reader.
- Keep link articles for offline reading (text only).
- Unread filter, a weekly nudge, Recently deleted, a home-screen widget, app shortcuts and
  App lock.
- New flat app icon.
- Targets Android 16 (API 36).

## 2.0.7 - 2026-07-20

- Switch the connected Google Drive account.

## 2.0.6 - 2026-07-19

- Restoring a backup skips saves you already have, so using PettiBox on two devices no longer
  creates duplicates.
- Rate PettiBox or email support from Settings.
- Text recognition on large photos uses far less memory.

## 2.0.4 - 2026-07-07

- Import bookmarks from Chrome, Firefox, Raindrop, Pocket and other apps (HTML/CSV); folders
  and tags carry over and duplicates are skipped.
- Automatic backup to your own Google Drive, with one-tap restore on a new phone.
- Export your links as a CSV file.
- Starter collections can be renamed, restyled or removed.
- Clearer backup settings and a confirmation before restoring onto a shelf that isn't empty.

## 2.0.3 - 2026-07-06

- Easier deleting of saves and better clipboard handling.

## Earlier versions

Releases 1.0 to 2.0.2 (May 2026) are recorded in the git history.
