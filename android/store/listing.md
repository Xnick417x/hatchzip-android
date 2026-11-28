# Google Play listing

Text for the Play Console, kept here so it changes with the app. Limits are Play's: title 30 characters, short description 80, full description 4000.

## Title

HatchZip: Files and Unzip

## Short description

File manager that extracts huge ZIP, 7z and RAR files without double the space.

## Full description

HatchZip is a file manager that extracts archives in place. The archive shrinks as your files come out, so you only need free space for the extracted files, not for the archive and the files at the same time.

A 30 GB game download that unpacks to 35 GB needs 65 GB free with other unzip apps. HatchZip needs a little over 35 GB.

Extracting
- ZIP, 7z, tar, .tar.gz, .tar.xz, RAR and split archives (.001, .part1.rar, .r00)
- Checks that everything fits before it changes anything, and keeps a safety margin of free space the whole way
- Pause at any time, or let Android stop it: it continues where it left off, even after a restart
- Turns a half-extracted archive back into a normal one that any app can open
- Password-protected ZIP, 7z and RAR archives
- Prefer the usual way? Turn on "Keep archives" and HatchZip extracts like any other app
- Test an archive without extracting it

Managing files
- Internal storage, SD cards and USB drives, with how much space each has left
- Copy, cut, paste, move, rename, delete and share, with progress and cancel
- Trash, so a delete can be undone
- Compress files and folders to ZIP
- Search by name, sort, list or grid, thumbnails, hidden files
- Bookmarks and recent folders and archives
- Two folders side by side on tablets and foldables, and the archive next to the folder it is in

Made for every screen
- Phones and tablets, portrait and landscape
- Light and dark theme following the system, colors from your wallpaper, a pure black option for OLED screens, and high contrast

Private by design
HatchZip has no internet access. It collects nothing and sends nothing. It asks for All files access because it has to shorten the archive file itself while extracting, and because it is a file manager.

Free and open source: https://github.com/xevrion/hatchzip

## Category and tags

Category: Tools. Tags: File manager, Utilities.

## Contact and policies

- Website: https://hatchzip.dev
- Privacy policy: https://hatchzip.dev/android-privacy.html

## Data safety form

- Does the app collect or share any of the required user data types? No.
- Is all of the user data collected by the app encrypted in transit? Not applicable: nothing is collected.
- Do you provide a way for users to request that their data is deleted? Not applicable.

## All files access declaration

- Core feature: file management, and extracting archives in place, which shortens the archive file while it is extracted.
- Why scoped storage is not enough: the Storage Access Framework gives streams, not files that can be truncated in place, and a file manager must reach every folder.
- Video: open the app, browse internal storage and an SD card, copy and delete a file, open an archive, extract it in place, show the archive shrinking in the task list.

## Foreground service declaration

- Type: data sync, for processing files on the device; nothing is sent anywhere.
- ExtractionService runs an extraction in place, a test or a restore. FileOperationService runs a copy, move, delete, trash or compress.
- Both start only when the person starts that work, show an ongoing notification with progress and Pause or Cancel, and stop when it ends. When Android ends them (the daily limit on Android 15 and later), the work pauses and continues later from where it stopped.
- Video: start an extraction and a copy, turn the screen off and on, and show both still running in their notifications.

## Screenshots to take

Phone portrait and landscape, 7 inch and 10 inch tablet, light and dark:

1. Home with storage and a running extraction
2. Browser with selection and the paste button
3. Archive contents with the space plan
4. Task list with an extraction in place, archive shrinking
5. Two panes on a tablet
6. Settings, dark theme
