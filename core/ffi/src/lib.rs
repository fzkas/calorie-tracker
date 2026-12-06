//! UniFFI facade. Keep this thin: it converts types and forwards to the core crates.
//! Everything exported here becomes Kotlin in the package `app.calorietracker.core`.

mod app_settings;
mod food_log;
mod off;
mod recipes;
mod targets;
mod usda;
mod weights;

use std::fmt;
use std::sync::{Arc, Mutex, MutexGuard};

use ct_domain::Day;
use ct_domain::model::{GoalMethod, Goals};
use ct_store::Store;
use serde::{Deserialize, Serialize};

pub use app_settings::*;
pub use food_log::*;
pub use off::*;
pub use recipes::*;
pub use targets::{
    Activity, GoalDirection, PlanSettings, Profile, Sex, TargetPlan, default_plan_settings, macro_kcal,
    plan_targets,
};
pub use weights::*;

uniffi::setup_scaffolding!();

const PROFILE_KEY: &str = "profile";
const PLAN_SETTINGS_KEY: &str = "plan_settings";

/// Version of the Rust core, shown in the app so you can see the Rust side is loaded.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Errors the app can receive. Kotlin sees these as `CoreException`.
#[derive(Debug, uniffi::Error)]
pub enum CoreError {
    Database {
        detail: String,
    },
    /// The database comes from a newer app version; it is left untouched.
    SchemaTooNew {
        found: u32,
        supported: u32,
    },
    NotFound,
    Invalid {
        field: String,
    },
    /// Can't delete it: a recipe still uses this food.
    InUse,
}

impl fmt::Display for CoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CoreError::Database { detail } => write!(f, "database error: {detail}"),
            CoreError::SchemaTooNew { found, supported } => {
                write!(f, "database schema v{found} is newer than supported v{supported}")
            }
            CoreError::NotFound => write!(f, "not found"),
            CoreError::Invalid { field } => write!(f, "invalid value: {field}"),
            CoreError::InUse => write!(f, "still in use"),
        }
    }
}

impl std::error::Error for CoreError {}

impl From<ct_store::Error> for CoreError {
    fn from(e: ct_store::Error) -> Self {
        match e {
            ct_store::Error::SchemaTooNew { found, supported } => {
                CoreError::SchemaTooNew { found, supported }
            }
            ct_store::Error::NotFound => CoreError::NotFound,
            ct_store::Error::InUse => CoreError::InUse,
            ct_store::Error::Invalid(field) => CoreError::Invalid {
                field: field.to_string(),
            },
            e @ ct_store::Error::Sqlite(_) => CoreError::Database {
                detail: e.to_string(),
            },
        }
    }
}

pub(crate) fn parse_day(s: &str) -> Result<Day, CoreError> {
    Day::parse_iso(s).ok_or(CoreError::Invalid { field: "date".into() })
}

fn json_error(e: serde_json::Error) -> CoreError {
    CoreError::Database {
        detail: format!("stored JSON is unreadable: {e}"),
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TargetMethod {
    /// Computed from the profile (Mifflin-St Jeor).
    Formula,
    /// Accepted adaptive TDEE suggestion.
    Adaptive,
    /// Typed in or adjusted by the user.
    Manual,
}

/// Targets to save. Values are what the user confirmed (possibly edited).
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct NewTargets {
    pub kcal: f64,
    pub protein_g: f64,
    pub carbs_g: f64,
    pub fat_g: f64,
    pub method: TargetMethod,
}

/// The inputs a target was computed from, so it can be explained later.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TargetBasis {
    pub profile: Profile,
    pub settings: PlanSettings,
    /// Set when the target came from an accepted adaptive TDEE suggestion.
    #[serde(default)]
    pub adaptive: Option<AdaptiveBasis>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DailyTargets {
    /// `YYYY-MM-DD`: these targets apply from this day on.
    pub effective_from: String,
    pub kcal: f64,
    pub protein_g: f64,
    pub carbs_g: f64,
    pub fat_g: f64,
    pub method: TargetMethod,
    pub basis: Option<TargetBasis>,
}

/// The app's handle to the core. One per process; safe to call from any thread.
#[derive(uniffi::Object)]
pub struct Core {
    store: Mutex<Store>,
    /// The search index, built on first use. Lock order: `store` before `index`.
    index: Mutex<Option<ct_search::Index>>,
    /// UI language ("en", "hu"): picks which alias is a food's local name.
    lang: Mutex<String>,
    /// Open Food Facts products from the last lookups/searches, by barcode, until the user picks one.
    off_cache: Mutex<std::collections::HashMap<String, ct_providers::off::OffProduct>>,
}

#[uniffi::export]
impl Core {
    /// Opens (or creates) the database at `path` and migrates it to the latest schema.
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Arc<Core>, CoreError> {
        Ok(Arc::new(Core {
            store: Mutex::new(Store::open(path)?),
            index: Mutex::new(None),
            lang: Mutex::new("en".into()),
            off_cache: Mutex::new(Default::default()),
        }))
    }

    pub fn schema_version(&self) -> Result<u32, CoreError> {
        Ok(self.store().schema_version()?)
    }

    pub fn sqlite_version(&self) -> String {
        Store::sqlite_version().to_string()
    }

    /// The saved onboarding profile, or `None` before onboarding.
    pub fn profile(&self) -> Result<Option<Profile>, CoreError> {
        let json = self.store().setting(PROFILE_KEY)?;
        json.map(|j| serde_json::from_str(&j).map_err(json_error))
            .transpose()
    }

    /// Saved plan settings, or the defaults.
    pub fn plan_settings(&self) -> Result<PlanSettings, CoreError> {
        match self.store().setting(PLAN_SETTINGS_KEY)? {
            Some(j) => serde_json::from_str(&j).map_err(json_error),
            None => Ok(default_plan_settings()),
        }
    }

    /// Saves the profile, records the weight for `today` and sets the targets from `today` on.
    /// All or nothing.
    pub fn save_targets(
        &self,
        today: String,
        profile: Profile,
        settings: PlanSettings,
        targets: NewTargets,
    ) -> Result<(), CoreError> {
        let day = parse_day(&today)?;
        // Validates the profile and settings the same way the plan does.
        plan_targets(profile.clone(), settings.clone())?;
        let basis = TargetBasis {
            profile,
            settings,
            adaptive: None,
        };
        let goals = Goals {
            effective_from: day,
            kcal: targets.kcal,
            protein_g: targets.protein_g,
            carbs_g: targets.carbs_g,
            fat_g: targets.fat_g,
            method: match targets.method {
                TargetMethod::Formula => GoalMethod::Formula,
                TargetMethod::Adaptive => GoalMethod::Adaptive,
                TargetMethod::Manual => GoalMethod::Manual,
            },
            inputs_json: Some(serde_json::to_string(&basis).map_err(json_error)?),
        };
        let profile_json = serde_json::to_string(&basis.profile).map_err(json_error)?;
        let settings_json = serde_json::to_string(&basis.settings).map_err(json_error)?;
        self.store().in_transaction(|s| {
            s.set_setting(PROFILE_KEY, &profile_json)?;
            s.set_setting(PLAN_SETTINGS_KEY, &settings_json)?;
            s.set_weight(day, basis.profile.weight_kg)?;
            s.set_goals(&goals)
        })?;
        Ok(())
    }

    /// The targets that apply on `day` (`YYYY-MM-DD`), or `None` if none were set by then.
    pub fn targets_for(&self, day: String) -> Result<Option<DailyTargets>, CoreError> {
        let Some(g) = self.store().goals_for(parse_day(&day)?)? else {
            return Ok(None);
        };
        // An unreadable basis only loses the explanation, not the targets.
        let basis = g
            .inputs_json
            .as_deref()
            .and_then(|j| serde_json::from_str(j).ok());
        Ok(Some(DailyTargets {
            effective_from: g.effective_from.to_iso(),
            kcal: g.kcal,
            protein_g: g.protein_g,
            carbs_g: g.carbs_g,
            fat_g: g.fat_g,
            method: match g.method {
                GoalMethod::Formula => TargetMethod::Formula,
                GoalMethod::Adaptive => TargetMethod::Adaptive,
                GoalMethod::Manual => TargetMethod::Manual,
            },
            basis,
        }))
    }
}

impl Core {
    fn store(&self) -> MutexGuard<'_, Store> {
        // A panic while holding the lock can't leave SQLite half-written (transactions roll back),
        // so it is safe to keep using the store.
        self.store.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub(crate) fn index(&self) -> MutexGuard<'_, Option<ct_search::Index>> {
        self.index.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub(crate) fn off_cache(
        &self,
    ) -> MutexGuard<'_, std::collections::HashMap<String, ct_providers::off::OffProduct>> {
        self.off_cache
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub(crate) fn lang(&self) -> String {
        self.lang
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
            .clone()
    }

    pub(crate) fn set_lang(&self, lang: &str) {
        *self.lang.lock().unwrap_or_else(|poisoned| poisoned.into_inner()) = lang.to_string();
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    #[test]
    fn version_matches_cargo() {
        assert_eq!(core_version(), "0.1.0");
    }

    #[test]
    fn opens_a_database_file() {
        let dir = std::env::temp_dir().join(format!("ct-ffi-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let core = Core::open(dir.join("db.sqlite").to_string_lossy().into_owned()).unwrap();
        assert_eq!(core.schema_version().unwrap(), ct_store::SCHEMA_VERSION);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    pub(crate) fn temp_core(name: &str) -> (Arc<Core>, std::path::PathBuf) {
        let dir = std::env::temp_dir().join(format!("ct-ffi-{name}-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let _ = std::fs::remove_file(dir.join("db.sqlite"));
        (
            Core::open(dir.join("db.sqlite").to_string_lossy().into_owned()).unwrap(),
            dir,
        )
    }

    #[test]
    fn onboarding_round_trip() {
        let (core, dir) = temp_core("onboarding");
        assert_eq!(core.profile().unwrap(), None);
        assert_eq!(core.plan_settings().unwrap(), default_plan_settings());
        assert_eq!(core.targets_for("2026-12-06".into()).unwrap(), None);

        let profile = targets::tests::profile();
        let targets = NewTargets {
            kcal: 2210.0,
            protein_g: 144.0,
            carbs_g: 260.0,
            fat_g: 61.0,
            method: TargetMethod::Formula,
        };
        core.save_targets(
            "2026-12-06".into(),
            profile.clone(),
            default_plan_settings(),
            targets,
        )
        .unwrap();

        assert_eq!(core.profile().unwrap(), Some(profile.clone()));
        let t = core.targets_for("2026-12-20".into()).unwrap().unwrap();
        assert_eq!(t.effective_from, "2026-12-06");
        assert_eq!(t.kcal, 2210.0);
        assert_eq!(t.method, TargetMethod::Formula);
        assert_eq!(t.basis.unwrap().profile, profile);
        assert_eq!(core.targets_for("2026-12-05".into()).unwrap(), None);
        // The onboarding weight becomes the first weigh-in.
        let day = Day::parse_iso("2026-12-06").unwrap();
        assert_eq!(core.store().weights_between(day, day).unwrap()[0].kg, 80.0);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn invalid_save_changes_nothing() {
        let (core, dir) = temp_core("invalid");
        let mut profile = targets::tests::profile();
        profile.age_years = 5;
        let targets = NewTargets {
            kcal: 2000.0,
            protein_g: 1.0,
            carbs_g: 1.0,
            fat_g: 1.0,
            method: TargetMethod::Manual,
        };
        assert!(
            core.save_targets(
                "2026-12-06".into(),
                profile,
                default_plan_settings(),
                targets.clone()
            )
            .is_err()
        );
        let bad_kcal = NewTargets {
            kcal: f64::NAN,
            ..targets
        };
        assert!(
            core.save_targets(
                "2026-12-06".into(),
                targets::tests::profile(),
                default_plan_settings(),
                bad_kcal
            )
            .is_err()
        );
        assert_eq!(core.profile().unwrap(), None); // rolled back
        assert!(
            core.save_targets(
                "06/12/2026".into(),
                targets::tests::profile(),
                default_plan_settings(),
                NewTargets {
                    kcal: 1.0,
                    protein_g: 1.0,
                    carbs_g: 1.0,
                    fat_g: 1.0,
                    method: TargetMethod::Manual
                }
            )
            .is_err()
        );
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn bad_path_is_a_database_error() {
        let err = Core::open("/nonexistent-dir/x/db.sqlite".into()).err().unwrap();
        assert!(matches!(err, CoreError::Database { .. }));
    }
}
