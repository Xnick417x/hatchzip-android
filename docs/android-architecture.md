# Android app architecture

The design of the HatchZip Android app: a file manager that extracts archives in place, built with Kotlin and Jetpack Compose on top of the existing Rust engine. The code is in `android/` and `crates/android`; each phase at the end names what must run for real before it counts as done.

## Summary of decisions

| Question | Decision | Why |
|---|---|---|
| Engine | The existing `hatchzip-core`, compiled for Android with `cargo-ndk`, with a new `platform/android.rs` | The engine is the product. Rewriting it in Kotlin would mean redoing the journal, the crash tests and every format |
| Bridge | A small hand-written JNI layer in `crates/android`, passing JSON | UniFFI was the first choice, but it is MPL-2.0, which `deny.toml` does not allow, and its Kotlin runtime adds JNA. The bridge has about fifteen functions, none on a hot path, so JSON costs nothing measurable and keeps the Rust side testable on the desktop |
| Shared front-end logic | `crates/gui/src/work.rs` moves to a new `crates/driver` crate used by the desktop app and Android | The open, check, plan, extract, pause, restore state machine is already front end independent. Two copies would drift |
| Storage access | `MANAGE_EXTERNAL_STORAGE` ("All files access"), with a reduced mode when it is refused | In-place extraction needs `ftruncate`, `fallocate` and `syncfs` on the archive and the output folder, which only real paths give. Google Play allows the permission for file managers, which is what the app is |
| Minimum Android | API 30 (Android 11) | The permission exists from API 30, scoped storage rules are uniform from there, and `syncfs` is in bionic from API 28. One storage code path instead of three |
| UI | Compose, Material 3, `material3-adaptive`, Navigation Compose with type-safe routes, single activity | Adaptive layouts for portrait, landscape and tablets come from one component set |
| Architecture | MVVM with unidirectional data flow, repository interfaces, one object graph per core module, no DI framework | Standard and testable without annotation processing: no Hilt, no Room, no KSP. Every long-running job lives in a foreground service rather than a ViewModel |
| Theme | System, light and dark, dynamic color on API 31 and later, a brand palette below that, optional pure black | Matches the desktop app, which follows the system theme |
| Network | Only for FTP, FTPS and SFTP servers the person adds, and the Wi-Fi FTP server they start. No ads, analytics or telemetry | Nothing is collected or sent to the developer, so the Data safety form stays trivial |

## What carries over from the repository

- `crates/core`: everything. `platform/` gains `android.rs`. Android is `cfg(unix)`, so `unix.rs` is shared unchanged.
- `crates/gui/src/work.rs`: `Request`, `Update`, `Counters`, `Failure`, `Ask`, `Confirm` and `run()`. This is the whole extraction flow a front end needs, and it moves to `crates/driver`. `runner.rs`, `task.rs` and `text.rs` stay in the GUI: they format text for Slint, and Android formats its own strings from resources with plurals.
- `assets/icon/hatchzip.svg`: the adaptive icon's foreground layer, with new background and monochrome layers.
- `docs/how-it-works.md` and the crash tests: the proof the Android build must pass on a device, not on the desktop.
- `LICENSE-UNRAR`: shown in the app's licences screen when the `rar` feature is on.

## The engine on Android

### Repository layout

```
crates/
  core/src/platform/android.rs   same items as linux.rs, see below
  driver/                        hatchzip-driver: work.rs moved out of the GUI
  android/                       hatchzip-android: JNI cdylib over driver
android/                         the Gradle project
  settings.gradle.kts
  build-logic/                   convention plugins, and the cargo-ndk task
  app/
  core/engine/                   generated Kotlin bindings plus the .so files
  core/filesystem/
  core/data/
  core/ui/
  feature/browser/
  feature/archive/
  feature/tasks/
  feature/settings/
  feature/onboarding/
```

### platform/android.rs

Provides every item `linux.rs` provides. Most of it is the Linux code, the differences are all about `/storage/emulated/0`, which is a FUSE mount in front of ext4 or f2fs on Android 11 and later, and about SD cards and USB drives, which are usually exFAT or FAT32.

| Item | Android behaviour |
|---|---|
| `punch_hole`, `punch_granule` | Same `fallocate` call. Whether FUSE passes it through is a property of the device, so nothing is assumed: `fsutil::can_punch` already probes with a real file and the space plan already falls back to the largest unit when punching is refused |
| `sync_batch`, `SYNC_EACH_FILE`, `stage_file`, `stage_dir` | `SYNC_EACH_FILE = true`, as on macOS and Windows, and `DEFER_FILE_SYNC = false`, so `stage_file` and `stage_dir` flush each file and folder as it is finished. A `syncfs` on the FUSE mount only reaches the lower file system on kernels with `FUSE_SYNCFS` and reports success either way, while an `fsync` of each file and folder reaches the media provider on every kernel. When the archive is kept, nothing is cut from it, so the app skips these flushes |
| `open_exclusive` | `flock` on the archive. Shared storage has no locks (`ENOSYS`), so there the lock is taken on `locks/<device>-<inode>` in the state folder instead, held with the archive by `platform::Exclusive`. It stops two runs that share a state folder; the app and a Termux command line keep separate ones |
| `SYMLINKS`, `create_symlink`, `symlink_is_ours`, `LINKS_COME_BACK` | Shared storage refuses symbolic links, so a link is written as a small text file holding its target, and `LINKS_COME_BACK = false`. `SYMLINKS` stays true, so archives with links still extract instead of being refused |
| `name_problem` | Android's own check for names shared storage cannot hold, run before anything is touched |
| `case_sensitive` | Shared storage is case insensitive, SD cards too, and `FS_IOC_GETFLAGS` is refused through FUSE. Probe by creating two files that differ only in case in the destination and checking whether they are one |
| `MAX_PATH_LEN`, `NORMALIZES_NAMES` | As Linux |
| `RarName` | A wide string, as on macOS |
| `state_dir` | `None`: an app has no home folder. The app names one once at start with `session::set_state_dir` (`EngineGraph.kt`: `filesDir/engine`, so records sit in `filesDir/engine/outputs` and locks in `filesDir/engine/locks`); the command line in Termux names `~/.local/state/hatchzip`. Without one, extraction in place and pack refuse to start, since they could not be resumed |

Android-specific checks before the archive is touched, in `session` or the driver:

- A FAT32 destination cannot hold a file of 4 GiB or more. Refuse with the entry's name rather than fail mid-run.
- `Android/data` and `Android/obb` of other apps are unreadable even with All files access. Refuse them as a destination with a plain message.
- The archive and the destination on different volumes (internal storage and an SD card) is already handled: `reclaims` is false and the plan asks for the full output.

### Permissions and storage modes

Full mode, with `MANAGE_EXTERNAL_STORAGE` granted:

- Everything is a real path under `/storage/emulated/0` and `/storage/<uuid>`. The engine runs as it does on Linux. The journal and the saved tail sit next to the archive as on the desktop.
- Granting it is a trip to a system settings page (`ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`), so the onboarding screen explains why before sending the person there, and the home screen shows the reduced state until it is granted.
- Google Play requires a declaration in the Play Console with a video of the app using the permission for its core feature. Browsing and extracting is that feature. The policy is checked at every submission, so the listing describes the app as a file manager first.

Reduced mode, when it is refused:

- Browsing is limited to the app's own folders and to folders the person picks with `ACTION_OPEN_DOCUMENT_TREE`.
- Opening an archive handed over as a `content://` URI: the app resolves ExternalStorageProvider and MediaStore URIs to a path and asks for the permission; for anything else it reads through the file descriptor (`/proc/self/fd/N`) and extracts while keeping the archive into a folder of its own. In-place extraction is not offered, and the screen says why.
- This mode exists so the app is useful to someone who declines, and so the review of the permission has a clear "without it" story. It is not a path to in-place extraction.

### Keeping the extraction alive

- Extraction, test and restore run in a foreground service of type `dataSync`, with a partial wake lock and a progress notification with pause and stop actions. On API 34 and later the type is declared in the manifest with `FOREGROUND_SERVICE_DATA_SYNC`.
- Android 15 stops a `dataSync` service after about six hours of use in a day and calls `onTimeout`. The engine is built for this: the service stops the run at the next commit, the journal keeps the progress, and the notification becomes "Paused by the system. Tap to continue". Nothing is lost; a 180 GB archive on a slow SD card finishes over two sessions.
- Process death at any other moment is the crash case the journal already covers. The home screen lists half-extracted archives found in recent folders and offers to continue or restore them.
- The service holds the `Counters` and the driver thread. The UI binds to it through a repository singleton, so rotation and process recreation never lose the connection or restart the job.

## The bridge

### crates/driver

`hatchzip-driver` is `work.rs` as it stands, with `anyhow` errors turned into one error enum where the UI needs to tell cases apart (password needed, wrong password, no space, refused before touching, failed with progress kept, failed without progress). The GUI depends on it and loses the file. Tests in `work.rs` move with it.

### crates/android

A `cdylib` named `libhatchzip_android.so` over `hatchzip-driver`, with JNI functions behind `io.github.xnick417x.hatch.engine.NativeBridge`. `src/bridge.rs` holds all the logic in plain Rust and returns JSON, `{"ok": ...}` or `{"error": {"kind": ..., "message": ...}}`; `src/lib.rs` only converts strings and catches panics, since unwinding into the JVM is undefined behaviour. Archives, read counters and tasks are kept in tables under ids, so a stale id from the app is an error, never a dangling pointer.

| Function | Does |
|---|---|
| `init(stateDir)` | Sets the folder for the record of started extractions, which a resume trusts |
| `locate`, `progressOf` | First volume and journal, and what a half-extracted archive's journal says, without opening it |
| `open(path, password, reads)` | Opens for looking only; a needed or wrong password is its own error kind |
| `list`, `search` | The archive's contents as folders, built once as a tree |
| `plan(handle, output, keepArchive, keepFree)` | The space plan, plus the files already in the way |
| `start(request, listener)` | Runs a driver request on its own thread, attached to the JVM; the listener hears updates and may be asked for a password or about files in the way |
| `progress`, `stop`, `free` | Polled counters, a stop at the next safe point, and clean up |

`tests/bridge.rs` drives it as the app does: open, list, plan, extract in place and compare byte for byte, passwords, files in the way, pause and resume, restore.

Build: `CargoNdkTask` in `build-logic` runs `cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -P 30 build --release -p hatchzip-android`, with `--features rar --link-libcxx-shared` where RAR is built, and feeds the libraries to `:core:engine` as generated native sources. UnRAR's build script picks its sources by the host system, so RAR builds only cross compile from Linux and macOS; a Windows machine builds without it, and says so.

## The Android app

### Module graph

```
:app ---------------------> :feature:* ---------> :core:ui
  |                              |                 :core:data
  |                              +---------------> :core:filesystem
  +------------------------------------------------> :core:engine
```

| Module | Holds |
|---|---|
| `:app` | `HatchZipApp`, `MainActivity`, the navigation shell, intent filters and resolving shared links to paths |
| `:core:engine` | `NativeBridge`, the `.so` files, `ArchiveRepository`, `TaskRepository` (one task at a time, prompts, interrupted runs remembered), `ExtractionService`, `TaskNotifier` |
| `:core:filesystem` | `StorageVolumes` (internal, SD cards, USB, with usage from `StatFs` and mount events), `FileRepository` (listing, sorting, metadata), `FileOperations` (copy, move, delete, rename, create) as cancellable jobs with progress, `FileOperationService`, `Clipboard` (items plus copy or cut), conflict policy |
| `:core:data` | `SettingsRepository` on DataStore: theme mode, dynamic color, pure black, keep free, verify first, keep archive, view mode, sort, show hidden. Bookmarks and recents in `PlacesRepository`, also on DataStore |
| `:core:ui` | `HatchZipTheme`, color schemes, typography, shapes, shared components (file row, breadcrumbs, selection bar, progress card, size formatting), window size helpers, preview annotations |
| `:feature:onboarding` | Permission explanation and the reduced-mode explanation |
| `:feature:browser` | The file manager screens |
| `:feature:archive` | Archive contents, space plan, replace prompt, password prompt, extraction progress, restore |
| `:feature:tasks` | Every running or paused job from both services in one list, with a badge in the top bar |
| `:feature:settings` | Settings and the licences screen |

### Layers inside a feature

```
Screen (Compose)  <--state--  ViewModel  <--flows--  Repository  <--  Service / Engine / Files
                  --events->             --calls-->
```

- Each screen has one `UiState` data class exposed as `StateFlow` and one sealed `UiEvent` the screen sends. No business logic in composables.
- ViewModels never hold a job. They observe the repository that owns the service binding, so the state survives rotation, backgrounding and process recreation.
- Repositories are the only code that touches `java.io.File`, `StatFs`, the engine or a service. Everything above them is testable on the JVM with fakes.
- All file system work is on `Dispatchers.IO`. Listing a folder with 50,000 entries streams in chunks of a few hundred so the first screen draws in under a frame.

### Navigation and intents

Type-safe routes in one graph:

| Route | Screen |
|---|---|
| `Home` | Volumes with usage bars, bookmarks, recents, half-extracted archives, running tasks |
| `Browse(path, paneId)` | Folder listing |
| `Archive(path)` | Contents and the extract sheet |
| `Task(id)` | Progress and controls for one job |
| `Tasks` | All jobs |
| `Settings`, `Licences`, `Onboarding` | |

Intent filters on `MainActivity`:

- `ACTION_VIEW` for `application/zip`, `application/x-7z-compressed`, `application/x-tar`, `application/gzip`, `application/x-xz`, `application/vnd.rar`, `application/x-rar-compressed`, and the `.001` split extension by path pattern, so "Open with HatchZip" works from Files, Chrome and Downloads. Opens `Archive`.
- `ACTION_SEND` with the same types.
- `ACTION_VIEW` for folders (`vnd.android.document/directory`, `vnd.android.document/root`, `resource/folder`, `inode/directory`, `x-directory/normal`) on `content:` and `file:` links, and `ACTION_VIEW_DOWNLOADS`. Opens the browser at that folder.
- Android has no default file manager role to request. A default is set per kind of file when the person taps Always in the chooser. The first time another app opens HatchZip without it being the default, a dialog explains that, once. Whether it is the default is asked of `PackageManager.resolveActivity`, which only weighs apps HatchZip can see, so the manifest's `<queries>` lists the same folder and archive requests.
- Predictive back enabled (`android:enableOnBackInvokedCallback="true"`), and every screen uses `BackHandler` only for selection mode and modal sheets.

### Portrait, landscape and tablets

Window size classes decide the layout, never orientation flags, so a phone in landscape and a small tablet get the same treatment and a foldable changes layout when it opens.

| Width class | Layout |
|---|---|
| Compact (phones in portrait) | One browser pane. Top bar with breadcrumbs that scroll horizontally. Volumes and bookmarks in a modal drawer. Selection actions in a bottom bar. Paste as a floating button when the clipboard is full |
| Medium (phones in landscape, small tablets) | Navigation rail with volumes and bookmarks. One browser pane, or two when the person turns on dual pane |
| Expanded (tablets in landscape, desktop mode) | Permanent drawer. Two browser panes side by side by default, each with its own path, selection and history. The archive and task screens open as the right pane of a `ListDetailPaneScaffold` instead of replacing the browser |

- `NavigationSuiteScaffold` picks drawer, rail or bottom bar from the size class.
- Each pane is a `BrowserPaneState` kept in the ViewModel and keyed by `paneId`, so rotating from one pane to two keeps the first pane where it was.
- Copy and move in dual pane default to the other pane as the destination. Long press and drag between panes comes after the button flow works.
- Scroll positions, selection and the clipboard survive rotation through the ViewModel; `rememberSaveable` covers transient UI such as an expanded breadcrumb.
- Every composable has `@PreviewLightDark` and `@PreviewScreenSizes` previews, and the Compose UI tests run each screen at compact and expanded widths.

### Theme

```kotlin
@Composable
fun HatchZipTheme(
    mode: ThemeMode,            // System, Light, Dark
    dynamicColor: Boolean,      // API 31 and later only
    pureBlack: Boolean,         // dark surfaces to #000000 for OLED screens
    content: @Composable () -> Unit,
)
```

- Dark follows `isSystemInDarkTheme()` in `System` mode.
- Dynamic color uses `dynamicDarkColorScheme` and `dynamicLightColorScheme` where available. Otherwise a brand scheme generated from the icon's seed color with Material Theme Builder, with standard, medium contrast and high contrast variants selected from the system contrast setting on API 34 and later.
- Edge to edge through `enableEdgeToEdge()`, which API 35 enforces anyway; system bar icons flip with the scheme.
- Adaptive icon with a monochrome layer so themed icons work on API 33 and later.
- Typography and shapes are Material defaults; the file list uses tabular figures for sizes.
- No hard-coded colors outside `:core:ui`. A lint rule (`ComposeColorLiteral`) fails the build on one.

## The file manager

What "fully featured" means for the first release, in the order a person meets it:

| Area | Behaviour |
|---|---|
| Roots | Internal storage, every mounted SD card and USB drive (`StorageManager.storageVolumes`, directories through `StorageVolume.getDirectory()`), with free and used space. The device root (`/`) is browsable read-only for people who want to look at `/proc` or `/system`. `Android/data` and `Android/obb` of other apps are shown greyed with the reason |
| Listing | Name, size, modified date, type icon, thumbnails for images and videos through Coil with a disk cache in `cacheDir`. List and grid. Sort by name, size, date, type, folders first, ascending or descending. Hidden files toggle. Pull to refresh; `FileObserver` where the kernel delivers events, which FUSE does not always |
| Selection | Long press enters selection mode; tap adds; drag across rows selects a range; select all. The bar shows copy, cut, delete, rename (single), share, open with, properties, and extract when every selected file is an archive |
| Clipboard | Items plus copy or cut mode, kept in a singleton so it survives navigation and rotation. Paste shows a floating button in any folder. Cut followed by paste in the same volume is a `rename`; across volumes it is copy then delete, and the delete runs only after every copy verified its length |
| Operations | Copy, move, delete, rename, new folder, new file. Each is a job in `FileOperationService` with a notification, progress by bytes, cancel, and a summary on failure that names the file that failed and what is left. Copies use `FileChannel.transferTo` in 8 MiB steps and preserve modification times. Conflicts ask once per operation: skip, replace, keep both, with "apply to all". Delete asks for confirmation and says how many files and how much space. A recycle bin is a later phase |
| Open and share | `ACTION_VIEW` and `ACTION_SEND` through a `FileProvider` so other apps never receive a raw path |
| Properties | Path, size, allocated size for sparse files, dates, permissions, for a folder the total counted in the background, SHA-256 on request |
| Search | Within the current folder tree, streaming results, by name; content search is out of scope |
| Bookmarks and recents | Bookmarked files and folders on the home screen. Recents merges files opened in Hatch, archives viewed or compressed, an extraction's top folder (or its destination when the archive has several top items), and new files MediaStore lists in the standard folders; copies and moves add nothing. `RecentsRecorder` in `:app` records extractions, keeping the destination's snapshot in `RunSnapshots` so a continued run still finds its top folder. Go to location opens the parent folder, scrolls to the item and highlights it |
| Half-extracted archives | A `.hatchzip` journal next to an archive shows a badge on the row with "Continue" and "Restore", the same two choices the desktop app offers |
| Media | After an operation finishes, `MediaScannerConnection.scanFile` on the touched paths so galleries see them |

## The archive flow

The desktop app's flow, with Android's prompts:

1. Open: `Engine.inspect` on IO, with "Reading archive, N%" from `Reads` for compressed tar.
2. Password: a dialog driven by the listener; a wrong password re-asks, cancel aborts. Never persisted.
3. Contents: a paged entry list with sizes; a folder tree view is a later phase here as on the desktop.
4. Plan: a bottom sheet with the `SpacePlan` in words: fits or not, needed, free after, "keep archive" switch where `either` is true, and the reason when it does not fit (`solid_block_bound`, `archive_kept_whole`, another volume). "Extract here" and "Extract to" (folder picker inside the app, not SAF).
5. Replace: when files are in the way, the same skip, replace, keep both choices as `replace::Choices`, before anything is touched.
6. Run: `ExtractionService` starts the driver; the task screen shows bytes done, archive remaining, speed, time left, pause and stop. Pause stops at the next commit and keeps the journal.
7. Done: output folder opens in the browser. Failed: the message, and whether running again continues.
8. Restore: from a paused or failed task, turning the archive back into a normal one.

The archive screen is a detail pane on expanded widths, so a tablet shows the folder on the left and the archive on the right.

## Google Play readiness

| Item | Plan |
|---|---|
| Application ID | `io.github.xnick417x.hatch` |
| Target API | The level Play requires at submission time (36 at the time of writing; the requirement rises every August) |
| Packaging | Android App Bundle, Play App Signing with an upload key kept out of the repository, R8 with keep rules for the JNI entry points, `isMinifyEnabled` and resource shrinking |
| 16 KB pages | Required for apps targeting Android 15 and later. NDK r28 or later aligns `.so` files by default; AGP 8.5.1 or later packages them uncompressed. Checked in CI with `zipalign -c -P 16` |
| ABIs | `arm64-v8a`, `armeabi-v7a`, `x86_64`. The bundle serves one per device |
| Permission declaration | All files access declaration with a demo video; the listing's first sentence describes a file manager |
| Data safety | No data collected or shared; the listing states what the `INTERNET` permission is for |
| Privacy policy | `PRIVACY.md` in this repository: nothing is collected, settings and saved servers stay on the device, and the network is used only for servers the person sets up. Play requires the URL |
| Content rating | IARC questionnaire, utility |
| Store listing | Icon 512, feature graphic, phone screenshots in portrait and landscape, 7 inch and 10 inch tablet screenshots, short and full description without competitor names |
| Licences | A screen listing dependencies with their licences, and the UnRAR licence text in full. Required by that licence and by the Play policy on open source |
| Testing tracks | Internal, then closed. A personal developer account must run a closed test with at least 12 testers for 14 continuous days before production is unlocked, so the testers are recruited when Phase 1 starts, not at the end |
| Versioning | `versionName` from the workspace version in `Cargo.toml`, `versionCode` derived from it so every store build maps to a tag |
| Accessibility | Content descriptions on every icon button, 48 dp touch targets, TalkBack pass on the browser and the task screen, text scales to 200 percent without clipping |
| Backup | `android:allowBackup` with rules that include settings and bookmarks and exclude the thumbnail cache |
| F-Droid | Optional second channel later. Its build runs without the `rar` feature, as the source packages do |

## Build, CI and tests

- Rust toolchain from `rust-toolchain.toml`, targets `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`, `cargo-ndk`, NDK pinned by version in `build-logic`.
- A new CI job builds the three `.so` files, runs `cargo clippy` for `aarch64-linux-android`, assembles the debug APK and runs the JVM tests. `cargo deny` gains the Android crates.
- Core tests on a device: a job runs the `hatchzip-core` test binary built with `cargo ndk` on an emulator through `adb push` and `adb shell`, with `TMPDIR` on `/sdcard` so the tests hit FUSE, and once more on an exFAT image mounted as a virtual SD card. This is how `syncfs`, hole punching and case sensitivity on Android are measured instead of guessed, and the result goes into the `platform/android.rs` comments.
- An instrumented test builds a real ZIP, 7z and tar on `/sdcard`, extracts each in place through the app's service, compares every file byte for byte, and kills the process at the commit points the crash tests use, then resumes. It runs on the emulator in CI on every pull request and once on a real phone before each release.
- Compose UI tests cover the browser at compact and expanded widths, selection, paste, the space plan sheet and the password dialog, with a fake engine.
- Release: the release workflow gains an `android` job that builds the signed bundle, uploads it to the internal track with the Play Developer API, and attaches the universal APK to the GitHub release for people who do not use Play.

## Status

Phases 0 to 2 are built, and Phase 3's documents and checks are in place; the store submission itself is not done. What ran for real, on the Android 16 emulator (x86_64) and a Pixel Tablet emulator, unless said otherwise:

| Check | Result |
|---|---|
| Core, driver and bridge Rust suites on the emulator, `TMPDIR` on internal storage | All pass |
| The same with `TMPDIR` on FUSE shared storage | All pass but two tests whose own setup makes a symbolic link, which shared storage refuses |
| Core suite with RAR, built from Linux, on the emulator | 75 of 76 pass; the other reads a fixture by the build machine's path |
| Instrumented in-place extraction through the bridge and task queue, on FUSE and internal storage, keep archive, pause and resume | 5 of 5 pass, every file compared byte for byte |
| Through the app: ZIP, 403 MB ZIP, `.tar.gz`, `.tar.xz`, split `.tar.xz`, 7z, AES-encrypted ZIP | Extracted in place, archives gone, output compared byte for byte for the ZIP and the 4 GB test archive |
| Through the app: pause, force-stop, reopen, continue; and force-stop mid-run, reopen, continue | Finished with all files identical; half-written files of the killed batch cleaned up |
| Replace prompt (keep both, replace), copy conflict (keep both), trash and undo, moving a half-extracted archive (refused) | As designed |
| Release build (R8) signed with a debug key: open, replace prompt over JNI, extract | Works |
| JVM unit tests, Android lint, Rust clippy for all three Android ABIs with RAR | 267 tests pass; lint and clippy clean |

Not verified yet: a real phone, an SD card or USB drive, TalkBack by ear, a power cut during a run (the durability of `fsync` through FUSE), Android 15's six-hour service limit, the 16 KB page size image, and a signed upload to Play. Error messages from file operations are still English literals in `core/filesystem`; they should become typed errors the UI words.

## Phases

Each phase ends when its gate has run for real, in the sense of AGENTS.md.

### Phase 0: the engine runs on Android

- `platform/android.rs`, the state folder named through `session::set_state_dir`, `crates/driver`, `crates/android`, the Gradle `:core:engine` module with the cargo task.
- Gate: the core test suite passes on an emulator with `TMPDIR` on `/sdcard`, the crash tests included; a 2 GB ZIP extracts in place on a real phone's internal storage with the space measured before and after; the `syncfs` question is answered and written down.

### Phase 1: a working app

- Theme, navigation, onboarding, read-only browser with volumes, archive screen, space plan, extraction service with notification, pause, resume, restore, tasks screen, settings.
- Gate: an archive opened from the Files app extracts in place through the service, survives the app being swiped away and the phone being rotated, and resumes after a forced stop. Internal testing track live; closed test recruitment begins.

### Phase 2: the file manager

- Copy, cut, paste, delete, rename, new folder and file, share, open with, properties, search, sort, grid, hidden files, bookmarks, recents, dual pane, conflict prompts, the operation service.
- Gate: every operation tested across internal storage and an SD card, including cancel mid-copy and a conflict in each policy; TalkBack pass.

### Phase 3: Play Store

- Listing, policy forms, permission video, privacy page, licences screen, 16 KB and R8 checks in CI, signed bundle in the release workflow, closed test for 14 days, then production.

### Later

- Reduced mode extraction through SAF trees for people who refuse All files access.
- Folder tree view of archive contents, nested archives, drag and drop between panes, compression in place once the engine has it.
- Typed errors from file operations, worded by the UI in the person's language.

## Risks and open questions

| Risk | Handling |
|---|---|
| `fsync` through FUSE does not make a file durable | Each file and folder is synced on its own, which the media provider passes to the lower file system; a power cut test on a real phone is still to do |
| FUSE refuses `fallocate` punch on some devices | Already handled: the probe fails and the plan asks for the largest unit. The space plan says so |
| Google Play rejects the All files access declaration | The app is a file manager in substance, not in name only: Phase 2 ships before the production submission, and the video shows browsing and operations before extraction |
| Six-hour foreground service limit on Android 15 | The service pauses every task on `onTimeout` and says so; resuming continues from the journal. Not yet run against the real limit |
| UnRAR C++ under the NDK | Its build script only cross compiles from Linux and macOS; release builds come from CI on Linux |
| Thermal throttling on long runs | The speed is shown so the person sees it. Limiting decoding to the big cores is still to do |
| Files over 4 GiB on a FAT32 card | Not refused up front yet. The write should fail before that file's batch is committed, leaving the journal intact so the archive can be restored; this is from reading the engine, not tested. A check before anything is touched is still to do |
| Moving a half-extracted archive away from its progress files | The app refuses it, and the engine refuses to clean up a missing archive whose final commit is not journaled |
