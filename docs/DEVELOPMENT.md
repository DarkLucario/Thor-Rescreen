# Development

## Setup

- Android SDK with build-tools, a platform and an NDK (found through `ANDROID_HOME`, or `%LOCALAPPDATA%\Android\Sdk`)
- A JDK, 11 or newer
- Python 3
- Rust, with the Android target:

```powershell
rustup target add aarch64-linux-android
```

There is no Gradle project and there are no third-party libraries: `tools/build_apk.ps1` calls the SDK tools directly. New Java files, icons and assets are picked up on their own.

## Build

```powershell
powershell -ExecutionPolicy Bypass -File tools/build_apk.ps1
```

The result is `out/ThorRescreen.apk`. To install it over the current app and keep its settings:

```powershell
adb install -r out/ThorRescreen.apk
```

**Signing:** the script signs with `android/debug.keystore`, which is not in git, and makes one if it is missing. Android refuses to update an app signed with a different key, so back that file up. Without it, everyone has to uninstall first and loses their settings.

## Test

```powershell
powershell -ExecutionPolicy Bypass -File tools/test.ps1
```

This runs everything on the PC in a few seconds:

- **Rust** (`native/src/tests.rs`, `dtbo.rs`): curves, packets, profile parsing, DTBO patching, point-to-gray labels.
- **App** (`android/test/`): scripts against AYN's limits, sliders, edits, Undo, saving and loading, the generated root scripts, and what the bridge accepts. No JUnit: `AppTests` runs every method whose name starts with `test` in `CurveTests`, `SoftwareTests`, `CalibrationTests` and `ScriptTests`.
- **Desktop tuner** (`desktop/test_live_tuner.py`): the same slider curves as the app.

The screen itself has no automated tests. After changing it, check on a device or emulator:

- Drag a curve, move a slider, tap Stock, then Undo each step. Sliders and lines must move together.
- Restart the app: curves and sliders are as you left them.
- For each of the five curves: save a profile, change the curve and load it again. The others must not change.
- Look at `ThorRescreen_Start.sh` in `Android/data/com.thor.fix120hz/files/scripts/`, and at `bridge/saved.txt` next to it.

An emulator has no Thor panels, so it can check the UI and the generated scripts but not the result on screen.

**On a Thor:** don't flash a DTBO to test. Bake builds the image without writing it.

## Command-line tool

`native/src/main.rs` is a small version of the app for a root shell (120 Hz, 60 Hz, tune, bake). It needs the NDK's linker in `CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER`:

```powershell
cargo build --manifest-path native/Cargo.toml --release --target aarch64-linux-android
```

## Release

1. Raise `versionCode` and `versionName` in `android/AndroidManifest.xml`, `version` in `native/Cargo.toml`, and the badge in `README.md`.
2. Build the APK.
3. Update "What's new" in `release/README.md`, and `docs/TEST_RESULTS.md`.
4. Collect the release in `out/release/`, and copy the APK to `release/`:

```powershell
powershell -ExecutionPolicy Bypass -File tools/make_release.ps1
```

Everything in `out/release/` is a copy, ready to attach on GitHub. Edit the originals.
