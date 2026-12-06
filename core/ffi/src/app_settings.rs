//! Settings screen: backup/restore, CSV export, meal management, display mode, plan numbers and the
//! in-app update check.

use ct_providers::github;
use serde::{Deserialize, Serialize};

use crate::targets::PlanSettings;
use crate::{Core, CoreError, MealView, PLAN_SETTINGS_KEY, json_error};

const DISPLAY_MODE_KEY: &str = "display_mode";
const UPDATE_SETTINGS_KEY: &str = "updates";
const APPEARANCE_KEY: &str = "appearance";

/// How the app looks, beyond the system theme.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize, uniffi::Record)]
#[serde(default)]
pub struct Appearance {
    /// Solid surfaces instead of see-through glass for the bars, menus and sheets. Android has no
    /// system-wide "reduce transparency" setting, so the app has its own.
    pub reduce_transparency: bool,
}

/// How much the dashboard shows. The spec's "use the app without calorie numbers".
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum DisplayMode {
    /// kcal and macros with targets.
    Full,
    /// Macros only: no calorie numbers anywhere on the dashboard.
    MacrosOnly,
    /// Just the list of what was eaten: no numbers and no targets.
    JustLog,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct UpdateSettings {
    /// Check GitHub for a new version at most once a day when the app starts.
    pub auto_check: bool,
    /// Unix time (seconds) of the last check, 0 if never.
    pub last_checked: i64,
}

impl Default for UpdateSettings {
    fn default() -> Self {
        UpdateSettings {
            auto_check: true,
            last_checked: 0,
        }
    }
}

/// A newer release on GitHub.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ReleaseView {
    pub version: String,
    pub apk_url: String,
    pub apk_size: u64,
    pub notes: String,
    pub page_url: String,
}

/// The GitHub API URL for `owner/name`'s latest release, or `None` if `repo` isn't of that form.
#[uniffi::export]
pub fn update_check_url(repo: String) -> Option<String> {
    github::latest_release_url(&repo)
}

/// The release in GitHub's answer if it is newer than `current_version` and has an APK.
#[uniffi::export]
pub fn read_latest_release(json: String, current_version: String) -> Result<Option<ReleaseView>, CoreError> {
    let r = github::parse_latest_release(&json, &current_version).map_err(|_| CoreError::Invalid {
        field: "release".into(),
    })?;
    Ok(r.map(|r| ReleaseView {
        version: r.version,
        apk_url: r.apk_url,
        apk_size: r.apk_size,
        notes: r.notes,
        page_url: r.page_url,
    }))
}

fn validate_plan_settings(s: &PlanSettings) -> Result<(), CoreError> {
    let ok = |v: f64, lo: f64, hi: f64| v.is_finite() && (lo..=hi).contains(&v);
    let field = if !ok(s.protein_g_per_kg, 0.5, 4.0) {
        "protein_g_per_kg"
    } else if !ok(s.fat_min_g_per_kg, 0.0, 3.0) {
        "fat_min_g_per_kg"
    } else if !ok(s.fat_share_of_kcal, 0.0, 0.7) {
        "fat_share_of_kcal"
    } else if !ok(s.kcal_per_kg, 3000.0, 10_000.0) {
        "kcal_per_kg"
    } else {
        return Ok(());
    };
    Err(CoreError::Invalid { field: field.into() })
}

#[uniffi::export]
impl Core {
    // ---------- backup ----------

    /// Everything (foods, recipes, log, weights, targets, settings) as one JSON text.
    pub fn export_backup(&self) -> Result<String, CoreError> {
        Ok(self.store().export_backup()?)
    }

    /// Replaces all data with a backup. All or nothing.
    pub fn import_backup(&self, json: String) -> Result<(), CoreError> {
        let store = self.store();
        store.import_backup(&json)?;
        // The search index and cached lookups describe the old data.
        *self.index() = None;
        self.off_cache().clear();
        Ok(())
    }

    pub fn export_log_csv(&self) -> Result<String, CoreError> {
        Ok(self.store().export_log_csv()?)
    }

    pub fn export_weights_csv(&self) -> Result<String, CoreError> {
        Ok(self.store().export_weights_csv()?)
    }

    // ---------- meals ----------

    /// All meals including hidden ones, in display order.
    pub fn all_meals(&self) -> Result<Vec<MealView>, CoreError> {
        Ok(self
            .store()
            .all_meals()?
            .iter()
            .map(crate::food_log::meal_view)
            .collect())
    }

    pub fn add_meal(&self, name: String) -> Result<i64, CoreError> {
        Ok(self.store().add_meal(&name)?)
    }

    /// `None` (or blank) resets a built-in meal to its translated name.
    pub fn rename_meal(&self, id: i64, name: Option<String>) -> Result<(), CoreError> {
        Ok(self.store().rename_meal(id, name.as_deref())?)
    }

    pub fn reorder_meals(&self, ids: Vec<i64>) -> Result<(), CoreError> {
        Ok(self.store().reorder_meals(&ids)?)
    }

    /// Hides or shows a meal. Hidden meals keep their history. The last visible meal can't be hidden
    /// (`Invalid { field: "last_meal" }`).
    pub fn set_meal_hidden(&self, id: i64, hidden: bool) -> Result<(), CoreError> {
        let store = self.store();
        if hidden {
            store.archive_meal(id)?;
        } else {
            store.unarchive_meal(id)?;
        }
        Ok(())
    }

    // ---------- display and plan numbers ----------

    pub fn display_mode(&self) -> Result<DisplayMode, CoreError> {
        Ok(match self.store().setting(DISPLAY_MODE_KEY)? {
            // An unknown value (e.g. from a newer app) falls back to the default.
            Some(j) => serde_json::from_str(&j).unwrap_or(DisplayMode::Full),
            None => DisplayMode::Full,
        })
    }

    pub fn set_display_mode(&self, mode: DisplayMode) -> Result<(), CoreError> {
        let json = serde_json::to_string(&mode).map_err(json_error)?;
        Ok(self.store().set_setting(DISPLAY_MODE_KEY, &json)?)
    }

    /// Saves the numbers behind the targets. Used the next time targets are computed or suggested;
    /// the current targets don't change.
    pub fn set_plan_settings(&self, settings: PlanSettings) -> Result<(), CoreError> {
        validate_plan_settings(&settings)?;
        let json = serde_json::to_string(&settings).map_err(json_error)?;
        Ok(self.store().set_setting(PLAN_SETTINGS_KEY, &json)?)
    }

    // ---------- appearance ----------

    pub fn appearance(&self) -> Result<Appearance, CoreError> {
        Ok(match self.store().setting(APPEARANCE_KEY)? {
            Some(j) => serde_json::from_str(&j).unwrap_or_default(),
            None => Appearance::default(),
        })
    }

    pub fn set_appearance(&self, appearance: Appearance) -> Result<(), CoreError> {
        let json = serde_json::to_string(&appearance).map_err(json_error)?;
        Ok(self.store().set_setting(APPEARANCE_KEY, &json)?)
    }

    // ---------- updates ----------

    pub fn update_settings(&self) -> Result<UpdateSettings, CoreError> {
        Ok(match self.store().setting(UPDATE_SETTINGS_KEY)? {
            Some(j) => serde_json::from_str(&j).unwrap_or_default(),
            None => UpdateSettings::default(),
        })
    }

    pub fn set_update_settings(&self, settings: UpdateSettings) -> Result<(), CoreError> {
        let json = serde_json::to_string(&settings).map_err(json_error)?;
        Ok(self.store().set_setting(UPDATE_SETTINGS_KEY, &json)?)
    }

    /// True if the app should check for an update now: auto-check is on and the last check was at
    /// least a day before `now` (Unix seconds).
    pub fn update_check_due(&self, now: i64) -> Result<bool, CoreError> {
        let s = self.update_settings()?;
        Ok(s.auto_check && now - s.last_checked >= 24 * 60 * 60)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::MealKindView;
    use crate::default_plan_settings;
    use crate::tests::temp_core;

    #[test]
    fn backup_round_trip_through_ffi() {
        let (a, dir_a) = temp_core("backup-a");
        a.log_weight("2026-12-01".into(), 80.0).unwrap();
        a.add_meal("Second breakfast".into()).unwrap();
        a.set_display_mode(DisplayMode::MacrosOnly).unwrap();
        let json = a.export_backup().unwrap();

        let (b, dir_b) = temp_core("backup-b");
        b.warm_up().unwrap();
        b.import_backup(json).unwrap();
        assert_eq!(b.all_meals().unwrap().len(), 5);
        assert_eq!(b.display_mode().unwrap(), DisplayMode::MacrosOnly);
        assert!(b.export_weights_csv().unwrap().contains("2026-12-01,80"));
        assert!(matches!(
            b.import_backup("{}".into()),
            Err(CoreError::Invalid { .. })
        ));
        std::fs::remove_dir_all(dir_a).unwrap();
        std::fs::remove_dir_all(dir_b).unwrap();
    }

    #[test]
    fn meals_can_be_managed() {
        let (core, dir) = temp_core("meals");
        // The quick-add meal follows the time of day and skips hidden meals.
        let lunch = core
            .meals()
            .unwrap()
            .into_iter()
            .find(|m| m.kind == Some(MealKindView::Lunch))
            .unwrap();
        assert_eq!(core.meal_for_hour(12).unwrap(), Some(lunch.id));
        core.set_meal_hidden(lunch.id, true).unwrap();
        assert_eq!(core.meal_for_hour(12).unwrap(), Some(core.meals().unwrap()[0].id));
        core.set_meal_hidden(lunch.id, false).unwrap();
        let id = core.add_meal("Pre-workout".into()).unwrap();
        core.rename_meal(id, Some("Post-workout".into())).unwrap();
        let ids: Vec<i64> = core.all_meals().unwrap().iter().map(|m| m.id).rev().collect();
        core.reorder_meals(ids.clone()).unwrap();
        assert_eq!(
            core.meals().unwrap()[0].custom_name.as_deref(),
            Some("Post-workout")
        );
        core.set_meal_hidden(id, true).unwrap();
        assert_eq!(core.meals().unwrap().len(), 4);
        assert!(core.all_meals().unwrap().iter().any(|m| m.id == id && m.archived));
        core.set_meal_hidden(id, false).unwrap();
        assert_eq!(core.meals().unwrap().len(), 5);
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn settings_round_trip_and_validate() {
        let (core, dir) = temp_core("app-settings");
        assert_eq!(core.display_mode().unwrap(), DisplayMode::Full);
        let mut s = default_plan_settings();
        s.kcal_per_kg = 7000.0;
        core.set_plan_settings(s.clone()).unwrap();
        assert_eq!(core.plan_settings().unwrap(), s);
        s.protein_g_per_kg = 9.0;
        match core.set_plan_settings(s) {
            Err(CoreError::Invalid { field }) => assert_eq!(field, "protein_g_per_kg"),
            other => panic!("{other:?}"),
        }
        assert!(core.update_check_due(100_000).unwrap());
        core.set_update_settings(UpdateSettings {
            auto_check: true,
            last_checked: 100_000,
        })
        .unwrap();
        assert!(!core.update_check_due(100_000 + 3600).unwrap());
        assert!(core.update_check_due(100_000 + 86_400).unwrap());
        core.set_update_settings(UpdateSettings {
            auto_check: false,
            last_checked: 0,
        })
        .unwrap();
        assert!(!core.update_check_due(10_000_000).unwrap());
        assert!(!core.appearance().unwrap().reduce_transparency);
        core.set_appearance(Appearance {
            reduce_transparency: true,
        })
        .unwrap();
        assert!(core.appearance().unwrap().reduce_transparency);
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn release_parsing_is_exposed() {
        assert!(update_check_url("me/app".into()).is_some());
        assert!(read_latest_release("nope".into(), "0.1.0".into()).is_err());
    }
}
