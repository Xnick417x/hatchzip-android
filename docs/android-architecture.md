# Hatch architecture

How Hatch for Android is built. Hatch is an independent, unofficial Android file manager, written and maintained in this repository. It extracts archives in place with the engine from [HatchZip](https://github.com/xevrion/hatchzip) by Yash Bavadiya.

Read this before changing the app. The engine itself is explained in [how-it-works.md](how-it-works.md), the archive formats in [formats.md](formats.md), and building the app in [android/Hatch/README.md](../android/Hatch/README.md).

## What belongs to whom

| Part | Where | Origin |
|---|---|---|
| The app | `android/Hatch/` | Hatch |
| Bridge between the app and the engine, and all compressing | `crates/hatch-android` | Hatch |
| Runs one extraction, test or restore for the app | `crates/driver` | Hatch |
| Android's storage rules | `crates/core/src/platform/android.rs` | HatchZip, extended by Hatch |
| The engine | the rest of `crates/core` | HatchZip, with a few Android changes |
| Command line and desktop app | `crates/cli`, `crates/gui`, `crates/shell` | HatchZip, not part of Hatch |
| Storage measuring tool | `android/probe` | HatchZip, not part of Hatch |
| HatchZip's own Android app | `android/app` | HatchZip, not part of Hatch |

Changes to the engine are kept small, so updates from HatchZip merge cleanly.

## Overview

```
Compose screens  ->  ViewModels  ->  repositories  ->  foreground services
                                          |
                                   NativeBridge (JNI, JSON)
                                          |
                            crates/hatch-android  ->  crates/driver  ->  crates/core
```

| Choice | Why |
|---|---|
| All files access (`MANAGE_EXTERNAL_STORAGE`) | Extracting in place makes the archive file itself shorter, which needs real paths |
| Android 11 (API 30) or later | All files access starts there, so there is one way to reach storage instead of several |
| A small JNI layer that passes JSON | Few calls, none of them in a tight loop, and the Rust side can be tested without a phone |
| Jobs run in foreground services, never in a ViewModel | Work survives rotation, leaving the app and the screen turning off |
| One object graph per core module, no injection framework | Plain constructors, easy to replace with fakes in tests |
| Network off until the person turns it on | No ads, analytics or telemetry; see [PRIVACY.md](../PRIVACY.md) |

## Modules

| Module | Holds |
|---|---|
| `:app` | `HatchZipApp`, `MainActivity`, navigation (`Shell.kt`, `Routes.kt`), links from other apps (`UriResolver`), the PDF viewer, the one-tap extract entry, recording extractions in Recents |
| `:core:engine` | `NativeBridge` and the native libraries, `ArchiveRepository`, `TaskRepository`, `ExtractionService`, `TaskNotifier` |
| `:core:filesystem` | Volumes, listing, file operations, trash, clipboard, app storage, network storage, the Wi-Fi FTP server, app bundle installing |
| `:core:data` | Settings, bookmarks, recents and saved servers in DataStore, and password encryption |
| `:core:ui` | Theme, shared components, file icons and thumbnails, the folder picker, the text editor, window size helpers |
| `:feature:home` | Volumes, quick access, bookmarks and recents |
| `:feature:browser` | Folders, search, trash, app storage, network, and the text, media and audio screens |
| `:feature:archive` | Archive contents, the extract panel, password and progress |
| `:feature:tasks` | Extractions and file operations, with their questions and conflicts |
| `:feature:settings` | Settings and the licences screen |
| `:feature:onboarding` | First start and the storage permission |

Screens hold no logic: they show a state from a ViewModel and send events back. ViewModels use repositories, and only repositories touch files, the engine or a service.

## Storage on Android

Shared storage (`/storage/emulated/0`, also seen as `/sdcard`) is not an ordinary Linux folder. Every access goes through Android's own layer (FUSE), and SD cards and USB drives often use exFAT or FAT32. `platform/android.rs` handles what that changes:

| Topic | What happens |
|---|---|
| Freeing space inside the archive | Tried with `fallocate`. If the storage refuses, the space plan asks for more free space instead |
| Writing safely | Every file and folder is flushed on its own, because flushing the whole volume at once does not reliably reach the disk. Skipped when the archive is kept |
| Locking | Shared storage has no file locks, so the lock is a file in Hatch's private folder, named after the archive's device and inode |
| Links | Shared storage refuses symbolic links, so a link becomes a small text file holding its target |
| File names | Names that shared storage cannot hold are refused before anything is touched |
| Upper and lower case | Names that differ only in case count as the same file |
| Engine records | Kept in the app's private `files/engine` folder, set once at start |

The progress file (`.hatchzip`) and the saved end of the archive stay next to the archive. Moving a half-extracted archive away from them is refused.

Known limits:

- A file of 4 GiB or more going to a FAT32 card is not refused in advance; writing it fails.
- Private folders of other apps under `Android/data` and `Android/obb` cannot be opened, even with All files access.

## The bridge

`NativeBridge.kt` is the only place that calls native code. `crates/hatch-android/src/lib.rs` turns Java strings into Rust ones and catches panics. The work is in plain Rust beside it:

| File | Does |
|---|---|
| `bridge.rs` | Opening, listing, searching, the space plan, running tasks, taking out single files or folders |
| `compress.rs` | Creating archives, and unpacking formats the engine does not handle (`.tar.lz4`, single `.gz`, `.xz`, `.zst` and similar) |
| `split.rs` | Writing numbered parts (`.001`, `.002`) |
| `tree.rs` | The archive's contents as folders |

Every answer is `{"ok": ...}` or `{"error": {"kind": ..., "message": ...}}`. Open archives and running tasks are known by number, so an outdated number gives an error instead of a crash.

## Extracting an archive

1. **Open.** The archive is opened read-only. A missing or wrong password is its own error, and the password stays in memory only.
2. **Plan.** The engine works out how much space is needed, in place and with the archive kept. The extract panel shows it in words.
3. **Ask.** If files are in the way, Hatch asks before anything is touched.
4. **Run.** `TaskRepository` queues the task and `ExtractionService` keeps it alive with a wake lock and a notification. Up to three tasks run at once when their paths don't overlap.
5. **Save.** The engine writes extracted files to disk, records them in the progress file, and only then cuts them off the archive. This order is what makes a crash harmless.
6. **Pause, or a crash.** The task can continue from the last save, also after Hatch was killed. Android 15 limits this kind of service per day; when the limit is reached, Hatch pauses every task and says so.
7. **Restore.** A half-extracted archive can be turned back into a normal one with what is left in it. Files already extracted stay where they are.

### When pausing loses work

Most archives save progress as they go. A large solid block that fits in the free space is extracted in one piece, so a pause starts that block over. Hatch warns only then. The size comes from `whole_block` in `crates/driver/src/lib.rs`: compressed tars, a block that is already half done, and a block larger than the free space don't count, since those save progress inside.

## Files

| Area | How it works |
|---|---|
| Places | Internal storage, SD cards and USB drives, and the system root as read-only |
| File operations | Copy, move, delete, trash and compress run in `FileOperationService`, up to three at once when their paths don't overlap. Conflicts ask to replace, skip or keep both |
| Copying | Written to a temporary file first, then renamed, so a stopped copy leaves no half file under the real name |
| Trash | One folder per volume, so moving to the trash is a rename. Kept 30 days by default |
| Folder sizes | Small folders first, then large ones in full. A count that was cut short is never stored |
| Running extractions | Their archive, progress files and output are protected from file operations |
| Compressing | ZIP, 7z, tar and compressed tars, and single compressed files. Passwords for ZIP and 7z, and split parts |
| App bundles | XAPK, APKS and APKM are installed through Android's package installer |
| App storage | Folders other apps share through Android's document picker, such as a terminal's home folder. Off by default |

## Network

Off by default. When on, Hatch connects only to servers the person adds, or shares files over Wi-Fi when they start the FTP server.

- FTP and FTPS use Apache Commons Net, SFTP uses JSch.
- The first connection to an SFTP or FTPS server asks to trust its key or certificate. If it changes later, Hatch stops and says so.
- Saved passwords are encrypted with a key from Android's keystore.
- The Wi-Fi FTP server locks out a device after repeated wrong passwords.

## Links from other apps

`MainActivity` opens archives, split parts, app bundles and folders. `QuickExtractActivity` extracts with one tap. Text, media, audio and PDF files have their own screens.

A link is turned into a real path where possible, because extracting in place needs one. Otherwise the file is copied to Download first. Links into an app's private folders are refused.

## Screens and theme

Window size decides the layout, not the orientation:

| Width | Layout |
|---|---|
| Compact | Bottom bar, one folder |
| Medium | Rail at the side, one folder, or two when turned on |
| Expanded | Rail at the side, two folders by default; an open archive takes the second one's place |

Dual pane mode always shows two folders, with copy and move between them.

Colors follow the system by default, with Hatch's amber palette where Android offers no dynamic color. Pure black and high contrast are settings. Text is in string resources and translated, so nothing the person reads is written in code.

## Builds

| Flavor | RAR | For |
|---|---|---|
| `full` | Yes, with UnRAR | GitHub and Google Play |
| `foss` | No UnRAR code at all | F-Droid and others that need free software only |

`CargoNdkTask` in `android/Hatch/build-logic` builds the engine for `arm64-v8a`, `armeabi-v7a` and `x86_64`. The version follows `Cargo.toml`, and a release of the app alone adds a letter. Debug builds have their own app ID, so they install beside the release.

## Tests

| Test | Covers |
|---|---|
| `android/*/src/test` | ViewModels, repositories and file operations, on a computer with fakes |
| `crates/hatch-android/tests/bridge.rs` | The bridge as the app uses it: open, plan, extract, pause, resume, restore |
| `crates/hatch-android` and `crates/driver` unit tests | Compressing, split parts, and the steps of a run |
| `InPlaceExtractionTest` | Real in-place extraction on a device or emulator, every file compared |
| `crates/core` and `crates/cli/tests` | The engine, from HatchZip |

CI builds both flavors, runs the unit tests, lint and clippy for all three ABIs, checks the 16 KB page alignment, and checks that the `foss` build has no UnRAR code. The device tests are started by hand.

### Testing upstream changes

Every change merged from HatchZip that can affect Android needs a test that proves its function works on Android. That covers the engine and core, and anything the app calls or relies on.

- Go through the merged commits one by one and note which function each changes and which test covers it.
- If a test exists, run it on the merged code. If none does, write one before the merge reaches `android`.
- HatchZip's own tests count when they run on Android. A change that depends on the file system, such as freeing space, flushing, locking, links or file names, is tested on a device's shared storage.
- A change the person sees, such as progress, pausing, restoring or an error message, is also checked in a debug build of the app.
- A change that cannot affect Android, such as the desktop app, the website or packaging, needs no test; say so in the notes for the merge.
