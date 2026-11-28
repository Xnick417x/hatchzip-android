# HatchZip for Android

The Android app: a file manager that extracts archives in place, in Kotlin and Jetpack Compose over the Rust engine in `../crates`. The design is in [docs/android-architecture.md](../docs/android-architecture.md).

## Building

Needs Android Studio's JDK (21 or later), the Android SDK with platform 36, NDK 29.0.14206865 (Gradle installs it if missing), Rust from `rust-toolchain.toml` with the Android targets, and cargo-ndk:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --version 4.1.2 --locked
```

Then, in this folder:

```sh
./gradlew assembleFullDebug -Phatchzip.rar=true
./gradlew assembleFossRelease -Phatchzip.rar=false
```

The build runs cargo-ndk for the engine first. Gradle properties change what it builds:

| Property | Default | Does |
|---|---|---|
| `hatchzip.abis` | `arm64-v8a,armeabi-v7a,x86_64` | ABIs to build; `x86_64` alone is enough for an emulator |
| `hatchzip.rar` | `auto` | RAR support. `auto` is on, except when building from Windows: UnRAR's build script only cross compiles from Linux and macOS |
| `hatchzip.buildRust` | `true` | `false` builds the Kotlin side alone |

## Tests

```sh
./gradlew testFullDebugUnitTest -Phatchzip.rar=true
./gradlew connectedFullDebugAndroidTest -Phatchzip.abis=x86_64 -Phatchzip.rar=true
```

The connected tests extract real archives in place on an emulator or phone, on shared storage (FUSE) and internal storage, and compare every byte. The engine's own Rust suites also run on a device; see the `device` job in `.github/workflows/android.yml`.

## Releasing

`./gradlew bundleFullRelease -Phatchzip.rar=true` makes the Google Play bundle and `./gradlew assembleFossRelease -Phatchzip.rar=false` makes the pure-FOSS F-Droid APK. Signing comes from `keystore.properties` in this folder (not in git):

```properties
storeFile=/path/to/upload.jks
storePassword=...
keyAlias=upload
keyPassword=...
```

or the `HATCHZIP_KEYSTORE_FILE`, `HATCHZIP_KEYSTORE_PASSWORD`, `HATCHZIP_KEY_ALIAS` and `HATCHZIP_KEY_PASSWORD` environment variables. Play App Signing holds the app signing key; this is the upload key. The version name and code come from the workspace version in `../Cargo.toml`. The store listing text is in [store/listing.md](store/listing.md).
