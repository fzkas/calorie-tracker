# Calorie Tracker: notes for Claude

This is a local-first Android food tracker and an alternative to Yazio and MyFitnessPal. The full product spec,
principles and milestones (M1–M8) are in the first message of the project; the key rules are repeated here.
The user is a **beginner** (Rust, Kotlin and Android), so explain changes plainly. Every milestone ends with
exact manual checks for the phone.

## Architecture
- **Rust core** (`core/*`, Cargo workspace at the repo root) owns everything that isn't UI: the SQLite DB
  and migrations, nutrition math, search, food providers and export/import. It is pure and testable on desktop.
- **`core/ffi` (`ct-ffi`)** is the only API the app sees: a thin UniFFI facade (proc-macros, no UDL).
  Kotlin package: `app.calorietracker.core` (set in `core/ffi/uniffi.toml`).
- **Android app** (`android/`) is a thin Compose UI that calls the generated bindings through JNA.
  Generated code is in `android/app/build/generated/uniffi/kotlin`. The `.so` files go in
  `android/app/src/main/jniLibs`. Both are build outputs and are not committed.
- Planned crates: `domain` (pure functions), `store` (rusqlite + rusqlite_migration), `search`, `providers`
  (`FoodProvider` trait: local/USDA/OFF), `backup`, plus `tools/usda-import`.

## Commands
- Build everything into an APK: `scripts/build-android.sh [debug|release]`.
- Rust: `cargo test`, `cargo clippy --all-targets`, `cargo fmt`. These use rustup's Rust: `. ~/.cargo/env`
  first, because the Arch `rust` package has no Android targets.
- Toolchain: JDK in `~/code/Android/jdk` and SDK in `~/code/Android/Sdk` (shared with the workout-tracker
  project). NDK 30, compileSdk 37.2 (`compileSdk = 37` + `compileSdkMinor = 2`; Compose needs ≥37.1), minSdk 26.
- Emulator: the `wt_phone` AVD (`ANDROID_AVD_HOME=~/code/Android/avd`), x86_64.

## Versions (pinned; change deliberately)
AGP 9.4.1 (built-in Kotlin), Gradle 9.8.2, Kotlin / Compose compiler plugin 2.5.0, Compose BOM 2026.12.00,
UniFFI 0.33, JNA 5.19.1.

## Conventions
- Logic goes in Rust with unit tests. Kotlin only renders and forwards input.
- All user-visible text lives in `res/values/strings.xml` (en) and `res/values-hu/` (hu). Rust never returns
  UI sentences; it returns data and codes.
- No analytics, ads or Play Services. `allowBackup=false`: backups are the app's own export.
- Neutral colours for over/under targets. No guilt UI.
- New dependencies need a stated reason (see the README and this file).
- Each milestone: build, test, commit, then give a short summary to the user.

## Decisions log
- 2026-12-06: License GPL-3.0-or-later (code). Stack A (Rust core + Compose via UniFFI). Barcode: CameraX + zxing-cpp (not ML Kit).
  Remote OFF text search only on an explicit tap (OFF allows ~10 searches/min). Hungarian names for USDA
  foods: bundled alias table + user aliases. Calorie floor = max(sex floor, BMR), warn only.
