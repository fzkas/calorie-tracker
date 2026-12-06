# Calorie Tracker

An open-source, local-first food tracker for Android. It is free with no ads, no account and no trackers,
and every number can be explained. The core (database, nutrition math, search) is written in Rust. The UI is
Kotlin/Jetpack Compose.

Status: **M8, the full MVP.** Logging (search, barcodes, recipes, quick add, copy), daily targets with
explanations, weight trend and adaptive TDEE, settings (meals, display modes, plan numbers), JSON backup and
restore, CSV export, and an in-app update check.

## Setup (once)

You need:
- **Rust via rustup**, plus the Android targets and cargo-ndk:
  ```bash
  curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --no-modify-path
  . ~/.cargo/env
  rustup target add aarch64-linux-android x86_64-linux-android
  cargo install cargo-ndk --locked
  ```
- **JDK 17+ and the Android SDK** with `platforms;android-37.2` and an NDK
  (`sdkmanager --install "platforms;android-37.2" "ndk;30.0.16248370"`).
  By default the build script expects them in `~/code/Android/jdk` and `~/code/Android/Sdk`.
  If yours are elsewhere, set `JAVA_HOME` and `ANDROID_HOME`.

## Build

```bash
scripts/build-android.sh
```

This builds the Rust core for Android, generates the Kotlin bindings and builds the APK. The APK is written to
`android/app/build/outputs/apk/debug/app-debug.apk`, with a copy at `~/calorie-tracker-debug.apk`.
To install it, copy the APK to your phone, open it and allow "install unknown apps".

## Release (update the app on your phone)

Once the code is on GitHub (an `origin` remote and `gh auth login`), one command publishes a new version:

```bash
scripts/release.sh 0.2.0 "What changed"
```

It runs the tests, builds the release APK, commits the new version number (`android/version.properties`),
tags it, pushes and creates a GitHub release with the APK. The app checks GitHub once a day (Settings →
Updates) and offers the update; Android asks you to confirm the install. Every APK is signed with
`~/.android/debug.keystore`, so updates install over the app and keep your data. **Keep a copy of that file**:
without it, a new APK can't update the installed app (you'd have to uninstall, after making a backup).

## Backups

Settings → Your data: "Save a full backup" writes one JSON file with everything (restore it with "Restore from a
backup", on this or another phone); "Export as CSV" writes a zip with `log.csv` and `weights.csv`. Android's own
cloud backup is turned off (`allowBackup=false`), so uninstalling the app deletes its data unless you have a
backup.

## Test

```bash
cargo test
cargo clippy --all-targets
cargo fmt
```

## Privacy and network use

Everything is stored on the phone. The app goes online only to look up a barcode you scanned or typed, or when
you tap "Search Open Food Facts"; those requests go to openfoodfacts.org and contain only the barcode or the
search words. Builds made with `scripts/release.sh` also ask api.github.com once a day whether there is a newer
version (turn it off in Settings → Updates); nothing about you is sent. The camera is used only on the scanner screen. No analytics, no ads, no accounts.

## Data sources and licenses

- Open Food Facts: © Open Food Facts contributors, under the
  [ODbL](https://opendatacommons.org/licenses/odbl/1-0/).
- USDA FoodData Central, SR Legacy (April 2018): public domain (CC0). Converted by `tools/usda-import`
  into `android/app/src/main/assets/usda/`; rebuild with `scripts/usda-import.sh` (downloads 6 MB once).
  Carbohydrate is converted to the EU convention (without fiber). Hungarian names for common foods are in
  `data/usda-aliases-hu.tsv`.

## Libraries with a special role

- [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass) 2.0.2 and Shapes 1.2.1 by Kyant (Apache-2.0): the
  "liquid glass" effect (refraction, blur, rim light) of the bars, menus and sheets, and the smooth (G2) corners.
  Writing a lens shader and backdrop capture ourselves would be thousands of lines. A few interaction helpers in
  `ui/glass/` are adapted from its sample app and say so in their comments.

## License

The code is licensed under [GPL-3.0-or-later](LICENSE). Food data keeps its own licenses (see above).
