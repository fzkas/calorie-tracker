# Calorie Tracker: notes for Claude

This is a local-first Android food tracker and an alternative to Yazio and MyFitnessPal. The full product spec,
principles and milestones (M1–M8) are in the first message of the project; the key rules are repeated here.
The user is a **beginner** (Rust, Kotlin and Android), so explain changes plainly. Every milestone ends with
exact manual checks for the phone.

## Architecture
- **Rust core** (`core/*`, Cargo workspace at the repo root) owns everything that isn't UI: the SQLite DB
  and migrations, nutrition math, search, food providers and export/import. It is pure and testable on desktop.
- **`core/domain` (`ct-domain`)**: pure functions with no dependencies: `Day` (local date), units, `Nutrients`,
  energy (BMR/TDEE/target with guardrails), macros, EMA weight trend, adaptive TDEE, plausibility checks,
  recipe math, and the data model (`model.rs`). Results carry their inputs so the UI can explain them.
- **`core/store` (`ct-store`)**: rusqlite (bundled SQLite). One `Store` with repository methods split by
  table (`foods.rs`, `log.rs`, `meals.rs`, `goals.rs`, `weights.rs`, `settings.rs`).
  Migrations (0001 initial, 0002 food aliases, 0003 incomplete days): `core/store/migrations/000N_*.sql`, listed in `migrations.rs`, tracked by `user_version`.
  **Never edit a shipped migration; add a new one.** A DB newer than the app is refused (`SchemaTooNew`).
- **`core/ffi` (`ct-ffi`)** is the only API the app sees: a thin UniFFI facade (proc-macros, no UDL).
  `Core` object (holds `Mutex<Store>`), `CoreError` → Kotlin `CoreException`. Don't name an error field
  `message` (it clashes with `Throwable.message`). Kotlin package `app.calorietracker.core`, read
  automatically from `core/ffi/uniffi.toml`.
- **Android app** (`android/`): `CalorieApp` (Application) opens the one `Core` off the main thread
  (`core: Deferred<Core>`). `AppViewModel` holds `AppState` (Loading / Failed / SetTargets / Ready), a screen
  `stack` (Dashboard / AddFood / EditFood), `revision` (bumped after every change so screens reload), the
  snackbar request (with an optional Undo action) and `dashboardOffset` (the shown day survives other screens).
  It does all core calls on `Dispatchers.IO` (`call`, `change`). Screens in `ui/`: `SetTargetsScreen`
  (onboarding + change targets), `Dashboard.kt` (day pager, summary, meals, entry sheet, copy menus),
  `AddFood.kt` (search, recents with one-tap re-add, favorites, quick add, amount sheet), `FoodEditor.kt`,
  `AmountEditor.kt` (grams or a count of a serving), `Common.kt` (shared widgets), `Explain.kt` (the "how is
  this calculated" dialogs, formatting numbers that come from Rust's `TargetPlan`, never computing them),
  `Theme.kt`, `Numbers.kt` (locale formatting; parsing accepts `,` and `.`), `Labels.kt` (enum → string resource).
  No navigation library: the state decides the screen.
- The Android app is a thin Compose UI that calls the generated bindings through JNA.
  Generated code is in `android/app/build/generated/uniffi/kotlin`. The `.so` files go in
  `android/app/src/main/jniLibs`. Both are build outputs and are not committed.
- **`core/search` (`ct-search`)**: pure in-memory index over all foods (name, aliases, brand as folded words).
  Every query word must match (exact/plural > prefix > inside a compound word > one typo). Ranking adds the
  first-word match, short names, favorites, use count, own foods and foods with aliases (the common ones).
  `Core` builds it lazily (`warm_up`) and updates single foods via `reindex` after each change.
- **USDA data**: `tools/usda-import` (desktop only) converts the SR Legacy CSV into
  `android/app/src/main/assets/usda/{foods.json,version.txt}` (committed, ~1.2 MB); `scripts/usda-import.sh`
  downloads the CSV into `data/usda-raw/` (git-ignored) and runs it. Hungarian names live in
  `data/usda-aliases-hu.tsv`. At start the app imports the file if its version differs (`import_usda`, an upsert
  by `(source, source_id)` that keeps ids, favorites and user names).
- **`core/providers` (`ct-providers`)**: Open Food Facts URLs, User-Agent and JSON → `OffProduct`/`FoodData`
  (numbers as strings, kJ-only energy, sodium → salt, brand prefixes, serving labels cleaned to "bar"/"serving").
  No network code: Kotlin's `Net.kt` (`httpGet`, HttpURLConnection) fetches; the FFI parses
  (`read_off_product`, `read_off_search`), caches the products and saves one on demand (`save_off_food`).
  Barcode validation (EAN-13/8, UPC-A → EAN-13, check digit) is `ct_domain::barcode`.
- **Scanner** (`ui/ScanScreen.kt`): CameraX preview + ImageAnalysis → zxing-cpp (`EAN_UPC`); a code must be read
  twice in a row. Lookup order (`AppViewModel.lookupBarcode`): saved food by barcode → OFF → complete: save and
  open the amount sheet; incomplete: food editor with the OFF draft; unknown/offline: "add from label".
- **Recipes** (`core/store/src/recipes.rs`, `core/ffi/src/recipes.rs`, `ui/RecipeEditor.kt`): ingredients are
  foods + raw grams; nutrition is computed on read (never stored), so editing an ingredient food updates the
  recipe. Add food lists recipes and logs them via `log_recipe` (a snapshot like any entry).
- **Weight and adaptive TDEE** (`core/ffi/src/weights.rs`, `ui/WeightScreen.kt`, opened from the dashboard ⋮
  menu): weigh-ins, EMA trend over all history, a Canvas chart (no chart library), `adaptive_status` (estimate +
  progress + suggestion) and `apply_adaptive_target`. Days marked "not fully logged" live in `incomplete_days`.
- **Settings and data** (`core/ffi/src/app_settings.rs`, `ui/SettingsScreen.kt`, ⋮ → Settings): display mode
  (`full` / `macros_only` / `just_log`, read by the dashboard via `vm.displayMode`), meals (add, rename, reorder,
  hide/show; the last visible meal can't be hidden), plan numbers (`set_plan_settings`), language (Android 13+
  system per-app language page, `res/xml/locales_config.xml`), data, updates, about.
- **Backup** (`core/store/src/backup.rs`): a generic dump of every table (`columns` + `rows`, JSON), so new tables
  are included automatically. Restore is all-or-nothing; an older backup is rebuilt in memory at its own schema
  version and migrated forward; a newer one is refused. CSV export (log, weights) is written by Rust; Kotlin zips
  the two files (`java.util.zip`). Files go through the Storage Access Framework (no storage permission).
- **Liquid glass UI** (`ui/glass/`, uses Backdrop 2.0.2 + Shapes 1.2.1): `GlassTokens` (all numbers) and
  `GlassMotion` (springs; `snap()` with "Remove animations"). `GlassEnvironment` picks a tier: LENS (API 33+),
  BLUR (31–32), SOLID (older, low-RAM, slow frames, "Reduce transparency" (Rust `Appearance`) or high-contrast
  text); `FrameMonitor` steps down when >25 % of motion time is lost to late frames. `GlassHost` puts the screen
  in a `layerBackdrop` and draws chrome above it: screens put their header in `TopChrome {}` and pad content
  with `chromePadding()`; menus/sheets (`GlassMenu`, `GlassSheet`) are portaled via `GlassOverlay` (glass can't
  sample the layer it is drawn in). Readability (`Readability.kt`): samples what is behind each piece of glass
  and picks text colour + the least tint that reaches 4.5:1. Bottom bar (`GlassBottomBar`): Diary / Weight /
  Settings tabs + "+" (`quickAdd` → meal by time of day, Rust `meal_for_hour`); collapses while scrolling.
  Debug-only Glass Lab (`src/debug/.../GlassLab.kt`, Settings → Glass Lab): backgrounds, forced tiers, token sliders.
- **Updates** (`Updater.kt`, `ct_providers::github`): `android/version.properties` holds versionCode,
  versionName and `updateRepo` (empty = no update check at all). The app asks GitHub's latest-release API at
  most once a day (setting `updates`), shows a banner, downloads the APK into `cache/updates/` and opens Android's
  installer through a FileProvider (`REQUEST_INSTALL_PACKAGES`). `scripts/release.sh X.Y.Z` publishes a release.

## Data rules
- Food nutrients are per 100 g. Log entries store a frozen absolute snapshot (editing/deleting a food never
  changes history); changing an entry's grams rescales its own snapshot.
- Goals are versioned by `effective_from`; `goals_for(day)` = latest goal starting on or before that day.
- Dates are `YYYY-MM-DD` local days (`Day`); timestamps are UTC ISO-8601 set by SQLite.
- Built-in meals have a `kind` code the UI translates; `custom_name` overrides it.
- Optional nutrient totals treat missing values as 0 (lower bound).

## Commands
- Build everything into an APK: `scripts/build-android.sh [debug|release]`.
- Publish a release that phones pick up: `scripts/release.sh X.Y.Z ["notes"]` (needs an `origin` GitHub remote).
- Rebuild the bundled USDA file (after editing the alias table): `scripts/usda-import.sh`.
- Rust: `cargo test`, `cargo clippy --all-targets`, `cargo fmt`. These use rustup's Rust: `. ~/.cargo/env`
  first, because the Arch `rust` package has no Android targets.
- Toolchain: JDK in `~/code/Android/jdk` and SDK in `~/code/Android/Sdk` (shared with the workout-tracker
  project). NDK 30, compileSdk 37.2 (`compileSdk = 37` + `compileSdkMinor = 2`; Compose needs ≥37.1), minSdk 26.
- Emulator: the `wt_phone` AVD (`ANDROID_AVD_HOME=~/code/Android/avd`), x86_64.

## Versions (pinned; change deliberately)
AGP 9.4.1 (built-in Kotlin), Gradle 9.8.2, Kotlin / Compose compiler plugin 2.5.0, Compose BOM 2026.12.00,
UniFFI 0.33, JNA 5.19.1, CameraX 1.7.0, zxing-cpp android 3.2.1, Backdrop 2.0.2, Shapes 1.2.1.

## Conventions
- Logic goes in Rust with unit tests. Kotlin only renders and forwards input.
- All user-visible text lives in `res/values/strings.xml` (en) and `res/values-hu/` (hu). Rust never returns
  UI sentences; it returns data and codes.
- No analytics, ads or Play Services. `allowBackup=false`: backups are the app's own export.
- Neutral colours for over/under targets. No guilt UI.
- New dependencies need a stated reason (see the README and this file).
- Each milestone: build, test, commit, then give a short summary to the user.
- Strings without format arguments must not use `%%` (Android shows it literally); use
  `formatted="false"` if the text contains `%`.
- Guardrail notes (rate cap, kcal floor, macro mismatch) use the neutral `InfoNote`, never error colours.
- UI check on the emulator: `scripts/build-android.sh`, boot the `wt_phone` AVD headless, `adb install -r`,
  drive it with `adb shell input` / `uiautomator dump`. Per-app Hungarian:
  `adb shell cmd locale set-app-locales app.calorietracker --locales hu-HU`.

## Decisions log
- 2026-12-06: License GPL-3.0-or-later (code). Stack A (Rust core + Compose via UniFFI). Barcode: CameraX + zxing-cpp (not ML Kit).
  Remote OFF text search only on an explicit tap (OFF allows ~10 searches/min). Hungarian names for USDA
  foods: bundled alias table + user aliases. Calorie floor = max(sex floor, BMR), warn only.
- 2026-12-06 (M1): Own 20-line migration runner instead of rusqlite_migration (one fewer dependency, refuses
  newer schemas). Adaptive TDEE uses the least-squares slope of raw weigh-ins over a 28-day window (needs
  ≥14 fully logged days, ≥8 weigh-ins spanning ≥14 days); its standard error gives the confidence. The EMA
  trend (alpha 0.1, gap-aware) is for display. Macro defaults: protein 1.8 g/kg, fat max(0.6 g/kg, 25 % kcal),
  carbs the rest. Plausibility: 4/4/9 ±15 % (or +2 kcal/g fiber for EU labels), 5 kcal slack.
  Mifflin-St Jeor inputs limited to age 18–100.
- 2026-12-06 (M2): The profile and plan settings are JSON in `settings` (keys `profile`, `plan_settings`);
  each goal stores its basis (profile + settings) in `goals.inputs_json`, so old targets stay explainable.
  Saving targets also records the entered weight as today's weigh-in (one transaction). Formula kcal is
  rounded to 10 in Rust (`kcal_rounded`) and the macros are computed from the rounded value. Manual targets
  are saved as method `manual`; below-floor or mismatched macros only show a neutral note.
  The Kotlin package is read from `core/ffi/uniffi.toml` automatically; the build script only replaces the
  generated bindings when they change (rewriting them broke Gradle's incremental Kotlin compile).
- 2026-12-06 (M3): FFI for foods/logging lives in `core/ffi/src/food_log.rs`. Food search is a plain scan with
  accent folding (`ct_domain::text::fold`, so "rizs" finds "Rízs") until the M4 index. Undo is built from the
  FFI return values: edits/moves return the entry as it was, deletes return the deleted entry, and
  `restore_entry` puts it back with its id and position; undoing an add or copy calls `delete_entries`.
  Copying a meal/day copies the snapshots (not the current food values). The plausibility check runs live in the
  food editor and only shows neutral notes. Meal rename/add/reorder exists in the store but has no UI until M8.
- 2026-12-06 (M4): USDA SR Legacy only (7,448 foods after dropping baby foods and lab samples); Foundation Foods
  can be added later. USDA carbohydrate is "by difference" (includes fiber); it is converted to the EU
  convention (carbs − fiber) so all foods agree with EU labels. Salt = sodium × 2.5. Ounce/pound portions are
  dropped; "1 slice" becomes "slice". Search is an in-memory index (not SQLite FTS): ~3 ms for a query on
  desktop, no extra dependency, typo tolerance. Aliases are a `food_aliases` table (migration 0002); bundled
  ones are replaced on re-import, user ones (one per food and language, `set_local_name`) never. The UI
  language is passed to the core (`set_language`): `FoodView.local_name` and log labels use it. USDA foods are
  not edited in place (a re-import would undo it): the UI offers rename and "copy as my food".
  New dependency: `csv` in the import tool only (USDA quotes fields containing commas); not in the app.
- 2026-12-06 (M5): HTTP stays in Kotlin (Android's HTTPS, no TLS crate in Rust); Rust builds URLs and parses.
  OFF's old `cgi/search.pl` now needs an account, so text search uses `search.openfoodfacts.org/search`
  (search-a-licious); barcode lookup uses `world.openfoodfacts.org/api/v2/product`. Text search only on an
  explicit tap, at most 8 a minute (client-side). OFF products are saved as source `off` with the barcode, so a
  second scan works offline. Non-English/Hungarian names become aliases. Permissions added: INTERNET (OFF only)
  and CAMERA (scanner only, asked on first use). New dependencies: CameraX 1.7.0 (camera2, lifecycle, view)
  and zxing-cpp android 3.2.1, as decided in M0 (no ML Kit / Play Services). Common serving words from the
  databases ("slice", "serving", "cup") are translated in the UI (`servingName`).
- 2026-12-06: Updates. A native app can't hot-swap its code the way the workout tracker's web bundle does, so
  every update is a new APK. M8 adds an in-app update check: the app polls GitHub Releases, downloads the
  APK and hands it to the Android installer (needs INTERNET + REQUEST_INSTALL_PACKAGES). It can be turned off
  in settings and only contacts GitHub. Plus `scripts/release.sh` to build and publish a release in one
  command. Keep signing with `~/.android/debug.keystore` so updates install over the old app and keep the data.
- 2026-12-06 (M6): Recipe per 100 g = sum of the raw ingredients ÷ cooked weight (or the ingredients' total
  weight when no cooked weight is given). Portions (optional) add a "portion" serving = cooked weight ÷ portions.
  Recipe nutrition is computed when read, not stored; log entries keep their snapshot. A food used as an
  ingredient can't be deleted (`CoreError::InUse`, shown as a plain message). No schema change: the recipe
  tables were already in migration 0001.
- 2026-12-06 (M7): A day counts for the adaptive TDEE if it has at least one entry and isn't marked "not fully
  logged" (dashboard ⋮ menu; table `incomplete_days`, migration 0003). Marking every complete day would cost a tap
  a day, so complete is the default. The window is the 28 days before today (today isn't over). Suggestion =
  measured TDEE + the profile goal's daily adjustment (same 1 %/week loss cap and floor note), rounded to 10;
  macros at the trend weight. Offered only when ≥ 50 kcal from the current target; applied only on the user's
  confirmation, from today on, as method `adaptive` with the estimate stored in `TargetBasis.adaptive` (so the
  dashboard can explain it later); the profile weight becomes the trend weight. Chart drawn with Compose
  Canvas: no chart dependency.
- 2026-12-06 (M8): No separate `backup` crate: the dump needs the connection, so it lives in `ct-store`
  (which now uses serde/serde_json, already in the workspace). Backups include the USDA foods (~1.8 MB) so ids,
  favorites and user names stay consistent. Release builds are signed with the debug keystore on purpose (same
  signature for every APK). The update check only runs when `updateRepo` is set (by `release.sh`), only talks
  to GitHub, never installs without the Android installer's confirmation. Display modes cover the day screen;
  other screens (food search, weight/energy) still show kcal. Input fields are formatted without thousands
  separators (`inputText`), because "7,700" would parse back as 7.7.
- 2026-12-06 (Glass): iOS 26-style glass on the navigation/control layer only (bars, header buttons, menus,
  sheets, snackbar); content stays plain. New dependencies Backdrop + Shapes (Apache-2.0, GPL-compatible): a
  lens shader and backdrop capture would otherwise be our own large, untested code. Navigation gained a bottom
  bar (tabs replace the Weight/Settings entries of the ⋮ menu) and a "+" that opens Add food for the meal of the
  current hour. Accent stays the existing blue, used only for the selected tab icon, "+" and primary buttons.
  Below API 31 there is no blur at all on Android, so those phones get the solid style. Not done: true
  "metaball" merging of separate glass shapes, tilt-driven highlights, glass for AlertDialogs/DatePicker and the
  onboarding screen. The emulator (software GPU) auto-downgrades to SOLID; judge looks and speed on a phone.
