# Calorie Tracker

An open-source, local-first food tracker for Android. It is free with no ads, no account and no trackers,
and every number can be explained. The core (database, nutrition math, search) is written in Rust. The UI is
Kotlin/Jetpack Compose.

Status: **M7: weight log with a smoothed trend and the adaptive TDEE (measured energy use and a suggested
target you confirm), on top of recipes, barcode scanning, Open Food Facts, USDA foods and fast search.**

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

## Test

```bash
cargo test
cargo clippy --all-targets
cargo fmt
```

## Privacy and network use

Everything is stored on the phone. The app goes online only to look up a barcode you scanned or typed, or when
you tap "Search Open Food Facts"; those requests go to openfoodfacts.org and contain only the barcode or the
search words. The camera is used only on the scanner screen. No analytics, no ads, no accounts.

## Data sources and licenses

- Open Food Facts: © Open Food Facts contributors, under the
  [ODbL](https://opendatacommons.org/licenses/odbl/1-0/).
- USDA FoodData Central, SR Legacy (April 2018): public domain (CC0). Converted by `tools/usda-import`
  into `android/app/src/main/assets/usda/`; rebuild with `scripts/usda-import.sh` (downloads 6 MB once).
  Carbohydrate is converted to the EU convention (without fiber). Hungarian names for common foods are in
  `data/usda-aliases-hu.tsv`.

## License

The code is licensed under [GPL-3.0-or-later](LICENSE). Food data keeps its own licenses (see above).
