//! Onboarding and daily targets: the records Kotlin sees, and the pure planning function.

use ct_domain::energy::{self, ActivityLevel, BodyStats, Goal, InputError, TargetInput};
use ct_domain::macros::{self, MacroSettings};
use serde::{Deserialize, Serialize};

use crate::CoreError;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum Sex {
    Female,
    Male,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum Activity {
    Sedentary,
    Light,
    Moderate,
    Active,
    VeryActive,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum GoalDirection {
    Lose,
    Maintain,
    Gain,
}

/// What the user enters during onboarding.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Profile {
    pub sex: Sex,
    pub age_years: u32,
    pub height_cm: f64,
    pub weight_kg: f64,
    pub activity: Activity,
    pub goal: GoalDirection,
    /// kg per week, ≥ 0 (direction comes from `goal`).
    pub rate_kg_per_week: f64,
}

/// Tunable numbers behind the targets. Defaults come from `default_plan_settings()`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct PlanSettings {
    pub protein_g_per_kg: f64,
    pub fat_min_g_per_kg: f64,
    pub fat_share_of_kcal: f64,
    pub kcal_per_kg: f64,
}

/// The computed plan with every intermediate number, for display and explanation.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TargetPlan {
    pub bmr: f64,
    /// The sex-specific constant in Mifflin-St Jeor: +5 (male) or −161 (female).
    pub bmr_sex_constant: f64,
    pub activity_multiplier: f64,
    pub tdee: f64,
    pub rate_used_kg_per_week: f64,
    pub rate_capped: bool,
    pub max_loss_rate_kg_per_week: f64,
    pub daily_adjustment: f64,
    /// Exact result of the formula.
    pub kcal_target: f64,
    /// `kcal_target` rounded to the nearest 10 kcal; the macros are computed from this.
    pub kcal_rounded: f64,
    pub floor: f64,
    pub below_floor: bool,
    pub protein_g: f64,
    pub fat_g: f64,
    /// The two fat candidates; `fat_g` is the larger one.
    pub fat_min_g: f64,
    pub fat_from_share_g: f64,
    /// True if fat came from the g/kg minimum rather than the share of kcal.
    pub fat_from_minimum: bool,
    pub carbs_g: f64,
    pub carbs_clamped: bool,
}

#[uniffi::export]
pub fn default_plan_settings() -> PlanSettings {
    let m = MacroSettings::default();
    PlanSettings {
        protein_g_per_kg: m.protein_g_per_kg,
        fat_min_g_per_kg: m.fat_min_g_per_kg,
        fat_share_of_kcal: m.fat_share_of_kcal,
        kcal_per_kg: energy::DEFAULT_KCAL_PER_KG,
    }
}

/// Computes BMR, TDEE, the kcal target and default macros. Pure: nothing is saved.
#[uniffi::export]
pub fn plan_targets(profile: Profile, settings: PlanSettings) -> Result<TargetPlan, CoreError> {
    let stats = BodyStats {
        sex: match profile.sex {
            Sex::Female => energy::Sex::Female,
            Sex::Male => energy::Sex::Male,
        },
        age_years: profile.age_years,
        height_cm: profile.height_cm,
        weight_kg: profile.weight_kg,
    };
    let input = TargetInput {
        stats,
        activity: match profile.activity {
            Activity::Sedentary => ActivityLevel::Sedentary,
            Activity::Light => ActivityLevel::Light,
            Activity::Moderate => ActivityLevel::Moderate,
            Activity::Active => ActivityLevel::Active,
            Activity::VeryActive => ActivityLevel::VeryActive,
        },
        goal: match profile.goal {
            GoalDirection::Lose => Goal::Lose,
            GoalDirection::Maintain => Goal::Maintain,
            GoalDirection::Gain => Goal::Gain,
        },
        rate_kg_per_week: profile.rate_kg_per_week,
        kcal_per_kg: settings.kcal_per_kg,
    };
    let t = energy::compute_target(&input).map_err(|e| CoreError::Invalid {
        field: match e {
            InputError::Age => "age",
            InputError::Height => "height",
            InputError::Weight => "weight",
            InputError::Rate => "rate",
            InputError::KcalPerKg => "kcal_per_kg",
        }
        .to_string(),
    })?;

    let ms = MacroSettings {
        protein_g_per_kg: settings.protein_g_per_kg,
        fat_min_g_per_kg: settings.fat_min_g_per_kg,
        fat_share_of_kcal: settings.fat_share_of_kcal,
    };
    let valid = |v: f64, hi: f64| v.is_finite() && (0.0..=hi).contains(&v);
    if !valid(ms.protein_g_per_kg, 4.0)
        || !valid(ms.fat_min_g_per_kg, 3.0)
        || !valid(ms.fat_share_of_kcal, 1.0)
    {
        return Err(CoreError::Invalid {
            field: "macro_settings".into(),
        });
    }
    let kcal_rounded = (t.kcal_target / 10.0).round() * 10.0;
    let m = macros::default_macros(kcal_rounded, profile.weight_kg, &ms);
    let fat_min = ms.fat_min_g_per_kg * profile.weight_kg;

    Ok(TargetPlan {
        bmr: t.bmr,
        bmr_sex_constant: match profile.sex {
            Sex::Female => -161.0,
            Sex::Male => 5.0,
        },
        activity_multiplier: t.activity_multiplier,
        tdee: t.tdee,
        rate_used_kg_per_week: t.rate_used_kg_per_week,
        rate_capped: t.rate_capped,
        max_loss_rate_kg_per_week: t.max_loss_rate_kg_per_week,
        daily_adjustment: t.daily_adjustment,
        kcal_target: t.kcal_target,
        kcal_rounded,
        floor: t.floor,
        below_floor: t.below_floor,
        protein_g: m.protein_g,
        fat_g: m.fat_g,
        fat_min_g: fat_min,
        fat_from_share_g: ms.fat_share_of_kcal * kcal_rounded / macros::KCAL_PER_G_FAT,
        fat_from_minimum: m.fat_g <= fat_min,
        carbs_g: m.carbs_g,
        carbs_clamped: m.carbs_clamped,
    })
}

/// kcal from macros using 4/4/9, e.g. to show whether manual macros add up to the kcal target.
#[uniffi::export]
pub fn macro_kcal(protein_g: f64, carbs_g: f64, fat_g: f64) -> f64 {
    protein_g * macros::KCAL_PER_G_PROTEIN
        + carbs_g * macros::KCAL_PER_G_CARBS
        + fat_g * macros::KCAL_PER_G_FAT
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    pub(crate) fn profile() -> Profile {
        Profile {
            sex: Sex::Male,
            age_years: 30,
            height_cm: 180.0,
            weight_kg: 80.0,
            activity: Activity::Moderate,
            goal: GoalDirection::Lose,
            rate_kg_per_week: 0.5,
        }
    }

    #[test]
    fn plan_matches_domain_math() {
        let p = plan_targets(profile(), default_plan_settings()).unwrap();
        assert_eq!(p.bmr, 1780.0);
        assert_eq!(p.bmr_sex_constant, 5.0);
        assert!((p.tdee - 2759.0).abs() < 1e-9);
        assert!((p.kcal_target - 2209.0).abs() < 1e-9);
        assert_eq!(p.kcal_rounded, 2210.0);
        assert!((p.protein_g - 144.0).abs() < 1e-9);
        assert!(!p.fat_from_minimum);
        let kcal = macro_kcal(p.protein_g, p.carbs_g, p.fat_g);
        assert!((kcal - p.kcal_rounded).abs() < 1e-6);
    }

    #[test]
    fn invalid_inputs_name_the_field() {
        let mut bad = profile();
        bad.height_cm = 20.0;
        match plan_targets(bad, default_plan_settings()) {
            Err(CoreError::Invalid { field }) => assert_eq!(field, "height"),
            other => panic!("{other:?}"),
        }
        let mut s = default_plan_settings();
        s.fat_share_of_kcal = 2.0;
        assert!(matches!(
            plan_targets(profile(), s),
            Err(CoreError::Invalid { .. })
        ));
    }

    #[test]
    fn profile_json_is_stable() {
        let json = serde_json::to_string(&profile()).unwrap();
        assert!(json.contains(r#""activity":"moderate""#), "{json}");
        assert_eq!(serde_json::from_str::<Profile>(&json).unwrap(), profile());
    }
}
