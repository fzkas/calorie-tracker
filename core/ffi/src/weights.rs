//! Body weight, the smoothed trend and the adaptive TDEE with its target suggestion.

use ct_domain::Day;
use ct_domain::adaptive::{self, AdaptiveConfig, AdaptiveOutcome, DayIntake};
use ct_domain::macros::{self, MacroSettings};
use ct_domain::model::{GoalMethod, Goals};
use ct_domain::trend::{self, TrendPoint};
use ct_store::Store;
use serde::{Deserialize, Serialize};

use crate::{
    Core, CoreError, PLAN_SETTINGS_KEY, PROFILE_KEY, PlanSettings, Profile, TargetBasis, json_error,
    parse_day, plan_targets,
};

/// A suggestion is only offered when it differs from the current target by at least this much.
const MIN_SUGGESTION_CHANGE_KCAL: f64 = 50.0;

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct WeightPoint {
    pub day: String,
    pub kg: f64,
    /// Smoothed trend on that day (exponential moving average).
    pub trend_kg: f64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct WeightOverview {
    /// Weigh-ins in the requested period, oldest first, with the trend.
    pub points: Vec<WeightPoint>,
    /// The newest weigh-in overall (may be before the period).
    pub latest: Option<WeightPoint>,
    /// The weight entered for `today`, if any.
    pub today_kg: Option<f64>,
    /// Trend change over the last 7 / 28 days (kg, negative = down), if there is data that old.
    pub trend_change_7d: Option<f64>,
    pub trend_change_28d: Option<f64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum EstimateConfidence {
    Low,
    Medium,
    High,
}

/// One adaptive TDEE estimate with everything needed to explain it.
/// Stored with an accepted target so it stays explainable.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct AdaptiveBasis {
    pub tdee: f64,
    pub avg_intake: f64,
    /// Weight change in kg per week from the weigh-ins (negative = losing).
    pub kg_per_week: f64,
    /// The energy that weight change stands for, kcal per day (negative = deficit).
    pub stored_kcal_per_day: f64,
    /// ± this many kcal/day (one standard error).
    pub std_error_kcal: f64,
    pub confidence: EstimateConfidence,
    pub logged_days: u32,
    pub weigh_ins: u32,
    pub window_start: String,
    pub window_end: String,
    pub kcal_per_kg: f64,
    /// Trend weight at the end of the window: used for the macros.
    pub trend_weight_kg: f64,
}

/// A new target built from the measured TDEE. Never applied without the user confirming.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TargetSuggestion {
    /// Rounded to 10 kcal; the macros are computed from it.
    pub kcal: f64,
    pub protein_g: f64,
    pub carbs_g: f64,
    pub fat_g: f64,
    /// Deficit (−) or surplus (+) for the goal, kcal/day.
    pub daily_adjustment: f64,
    pub rate_used_kg_per_week: f64,
    pub rate_capped: bool,
    pub floor: f64,
    pub below_floor: bool,
    /// The target in effect today, if any.
    pub current_kcal: Option<f64>,
    /// The formula's TDEE for comparison (Mifflin-St Jeor × activity).
    pub formula_tdee: f64,
    /// False when the suggestion is within 50 kcal of the current target (nothing to change).
    pub differs: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct AdaptiveStatus {
    /// `None` until there is enough data.
    pub estimate: Option<AdaptiveBasis>,
    /// Progress towards the requirements, for the "not enough data yet" message.
    pub logged_days: u32,
    pub weigh_ins: u32,
    pub weigh_in_span_days: u32,
    pub min_logged_days: u32,
    pub min_weigh_ins: u32,
    pub min_span_days: u32,
    pub window_days: u32,
    /// Needs an estimate and a saved profile.
    pub suggestion: Option<TargetSuggestion>,
}

fn point(p: &TrendPoint) -> WeightPoint {
    WeightPoint {
        day: p.day.to_iso(),
        kg: p.weight_kg,
        trend_kg: p.trend_kg,
    }
}

fn trend_until(store: &Store, day: Day) -> Result<Vec<TrendPoint>, CoreError> {
    let w: Vec<(Day, f64)> = store
        .weights_until(day)?
        .into_iter()
        .map(|w| (w.day, w.kg))
        .collect();
    Ok(trend::ema_trend(&w, trend::DEFAULT_ALPHA))
}

/// The trend value carried forward to `day` (the last point on or before it).
fn trend_at(points: &[TrendPoint], day: Day) -> Option<f64> {
    points.iter().rev().find(|p| p.day <= day).map(|p| p.trend_kg)
}

fn read_json<T: serde::de::DeserializeOwned>(store: &Store, key: &str) -> Result<Option<T>, CoreError> {
    store
        .setting(key)?
        .map(|j| serde_json::from_str(&j).map_err(json_error))
        .transpose()
}

/// Everything `adaptive_status` and `apply_adaptive_target` share.
struct Computed {
    status: AdaptiveStatus,
    profile: Option<Profile>,
    settings: PlanSettings,
}

fn compute(store: &Store, today: Day) -> Result<Computed, CoreError> {
    let settings: PlanSettings =
        read_json(store, PLAN_SETTINGS_KEY)?.unwrap_or_else(crate::default_plan_settings);
    let profile: Option<Profile> = read_json(store, PROFILE_KEY)?;
    let config = AdaptiveConfig {
        kcal_per_kg: settings.kcal_per_kg,
        ..AdaptiveConfig::default()
    };
    // Today isn't over yet, so the window ends yesterday.
    let end = today.add_days(-1);
    let start = end.add_days(1 - config.window_days as i32);
    let intake: Vec<DayIntake> = store
        .logged_day_kcal(start, end)?
        .into_iter()
        .map(|(day, kcal)| DayIntake { day, kcal })
        .collect();
    let trend = trend_until(store, end)?;
    let weigh_ins: Vec<(Day, f64)> = trend
        .iter()
        .filter(|p| p.day >= start)
        .map(|p| (p.day, p.weight_kg))
        .collect();

    let mut status = AdaptiveStatus {
        estimate: None,
        logged_days: 0,
        weigh_ins: 0,
        weigh_in_span_days: 0,
        min_logged_days: config.min_logged_days,
        min_weigh_ins: config.min_weigh_ins,
        min_span_days: config.min_weigh_in_span_days,
        window_days: config.window_days,
        suggestion: None,
    };
    match adaptive::estimate_tdee(&intake, &weigh_ins, end, &config) {
        AdaptiveOutcome::NotEnoughData {
            logged_days,
            weigh_ins,
            weigh_in_span_days,
            ..
        } => {
            status.logged_days = logged_days;
            status.weigh_ins = weigh_ins;
            status.weigh_in_span_days = weigh_in_span_days;
        }
        AdaptiveOutcome::Estimate(e) => {
            status.logged_days = e.logged_days;
            status.weigh_ins = e.weigh_ins;
            status.weigh_in_span_days = weigh_ins
                .last()
                .zip(weigh_ins.first())
                .map_or(0, |(l, f)| l.0.days_since(f.0) as u32);
            let trend_weight = trend_at(&trend, end).unwrap_or_default();
            let basis = AdaptiveBasis {
                tdee: e.tdee,
                avg_intake: e.avg_intake,
                kg_per_week: e.weight_slope_kg_per_day * 7.0,
                stored_kcal_per_day: e.stored_energy_per_day,
                std_error_kcal: e.std_error_kcal,
                confidence: match e.confidence {
                    adaptive::Confidence::Low => EstimateConfidence::Low,
                    adaptive::Confidence::Medium => EstimateConfidence::Medium,
                    adaptive::Confidence::High => EstimateConfidence::High,
                },
                logged_days: e.logged_days,
                weigh_ins: e.weigh_ins,
                window_start: e.window_start.to_iso(),
                window_end: e.window_end.to_iso(),
                kcal_per_kg: config.kcal_per_kg,
                trend_weight_kg: trend_weight,
            };
            if let Some(p) = &profile {
                let current = store.goals_for(today)?.map(|g| g.kcal);
                status.suggestion = Some(suggest(&basis, p, &settings, current)?);
            }
            status.estimate = Some(basis);
        }
    }
    Ok(Computed {
        status,
        profile,
        settings,
    })
}

/// Measured TDEE + the goal's daily adjustment (with the usual loss cap and floor), macros at the
/// trend weight.
fn suggest(
    basis: &AdaptiveBasis,
    profile: &Profile,
    settings: &PlanSettings,
    current_kcal: Option<f64>,
) -> Result<TargetSuggestion, CoreError> {
    let mut p = profile.clone();
    p.weight_kg = round1(basis.trend_weight_kg);
    let plan = plan_targets(p.clone(), settings.clone())?;
    let kcal_exact = basis.tdee + plan.daily_adjustment;
    let kcal = (kcal_exact / 10.0).round() * 10.0;
    let ms = MacroSettings {
        protein_g_per_kg: settings.protein_g_per_kg,
        fat_min_g_per_kg: settings.fat_min_g_per_kg,
        fat_share_of_kcal: settings.fat_share_of_kcal,
    };
    let m = macros::default_macros(kcal, p.weight_kg, &ms);
    Ok(TargetSuggestion {
        kcal,
        protein_g: m.protein_g,
        carbs_g: m.carbs_g,
        fat_g: m.fat_g,
        daily_adjustment: plan.daily_adjustment,
        rate_used_kg_per_week: plan.rate_used_kg_per_week,
        rate_capped: plan.rate_capped,
        floor: plan.floor,
        below_floor: kcal < plan.floor,
        current_kcal,
        formula_tdee: plan.tdee,
        differs: current_kcal.is_none_or(|c| (kcal - c).abs() >= MIN_SUGGESTION_CHANGE_KCAL),
    })
}

fn round1(v: f64) -> f64 {
    (v * 10.0).round() / 10.0
}

#[uniffi::export]
impl Core {
    /// Saves the weight for `day` (replacing that day's earlier value).
    pub fn log_weight(&self, day: String, kg: f64) -> Result<(), CoreError> {
        Ok(self.store().set_weight(parse_day(&day)?, kg)?)
    }

    pub fn delete_weight(&self, day: String) -> Result<(), CoreError> {
        Ok(self.store().delete_weight(parse_day(&day)?)?)
    }

    /// Weigh-ins of the last `days` days up to `today`, with the trend computed over all history.
    pub fn weight_overview(&self, today: String, days: u32) -> Result<WeightOverview, CoreError> {
        let today = parse_day(&today)?;
        let trend = trend_until(&self.store(), today)?;
        let from = today.add_days(1 - days.max(1) as i32);
        let latest = trend.last();
        let change = |n: i32| {
            let last = latest?;
            let before = trend_at(&trend, last.day.add_days(-n))?;
            Some(last.trend_kg - before)
        };
        Ok(WeightOverview {
            points: trend.iter().filter(|p| p.day >= from).map(point).collect(),
            latest: latest.map(point),
            today_kg: latest.filter(|p| p.day == today).map(|p| p.weight_kg),
            trend_change_7d: change(7),
            trend_change_28d: change(28),
        })
    }

    /// `complete = false` marks a day as not fully logged, so the adaptive TDEE ignores its intake.
    pub fn set_day_complete(&self, day: String, complete: bool) -> Result<(), CoreError> {
        Ok(self.store().set_day_complete(parse_day(&day)?, complete)?)
    }

    pub fn day_complete(&self, day: String) -> Result<bool, CoreError> {
        Ok(self.store().day_complete(parse_day(&day)?)?)
    }

    /// The adaptive TDEE over the 28 days before `today`, and a suggested target if possible.
    pub fn adaptive_status(&self, today: String) -> Result<AdaptiveStatus, CoreError> {
        Ok(compute(&self.store(), parse_day(&today)?)?.status)
    }

    /// Accepts the current suggestion: new targets from `today`, method "adaptive". The profile's
    /// weight becomes the trend weight (it drives the protein and fat minimums). No weigh-in is added.
    pub fn apply_adaptive_target(&self, today: String) -> Result<(), CoreError> {
        let day = parse_day(&today)?;
        let store = self.store();
        let c = compute(&store, day)?;
        let (Some(estimate), Some(s), Some(mut profile)) =
            (c.status.estimate, c.status.suggestion, c.profile)
        else {
            return Err(CoreError::NotFound);
        };
        profile.weight_kg = round1(estimate.trend_weight_kg);
        let basis = TargetBasis {
            profile,
            settings: c.settings,
            adaptive: Some(estimate),
        };
        let goals = Goals {
            effective_from: day,
            kcal: s.kcal,
            protein_g: s.protein_g,
            carbs_g: s.carbs_g,
            fat_g: s.fat_g,
            method: GoalMethod::Adaptive,
            inputs_json: Some(serde_json::to_string(&basis).map_err(json_error)?),
        };
        let profile_json = serde_json::to_string(&basis.profile).map_err(json_error)?;
        store.in_transaction(|s| {
            s.set_setting(PROFILE_KEY, &profile_json)?;
            s.set_goals(&goals)
        })?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tests::temp_core;
    use crate::{NewTargets, TargetMethod, default_plan_settings};

    fn day(offset: i32) -> String {
        Day::parse_iso("2026-12-01").unwrap().add_days(offset).to_iso()
    }

    #[test]
    fn overview_has_trend_and_changes() {
        let (core, dir) = temp_core("weights-overview");
        for i in 0..30 {
            core.log_weight(day(i), 80.0 - 0.05 * f64::from(i)).unwrap();
        }
        let o = core.weight_overview(day(29), 14).unwrap();
        assert_eq!(o.points.len(), 14);
        assert_eq!(o.today_kg, Some(80.0 - 0.05 * 29.0));
        assert!(o.trend_change_7d.unwrap() < 0.0);
        assert!(o.trend_change_28d.unwrap() < o.trend_change_7d.unwrap());
        // Nothing older than 28 days before the newest weigh-in → no 28-day change.
        let short = core.weight_overview(day(10), 30).unwrap();
        assert_eq!(short.trend_change_28d, None);
        std::fs::remove_dir_all(dir).unwrap();
    }

    /// 2000 kcal a day while losing 0.5 kg a week → TDEE ≈ 2000 + 550 = 2550.
    #[test]
    fn adaptive_estimate_and_suggestion() {
        let (core, dir) = temp_core("weights-adaptive");
        let profile = crate::targets::tests::profile(); // lose 0.5 kg/week
        core.save_targets(
            day(0),
            profile,
            default_plan_settings(),
            NewTargets {
                kcal: 2210.0,
                protein_g: 144.0,
                carbs_g: 230.0,
                fat_g: 61.0,
                method: TargetMethod::Formula,
            },
        )
        .unwrap();
        let today = 30;
        let not_yet = core.adaptive_status(day(5)).unwrap();
        assert!(not_yet.estimate.is_none());
        assert_eq!(not_yet.min_logged_days, 14);

        for i in 0..today {
            core.log_quick(
                day(i),
                1,
                "food".into(),
                crate::NutrientValues {
                    kcal: 2000.0,
                    protein: 0.0,
                    carbs: 0.0,
                    fat: 0.0,
                    fiber: None,
                    sugar: None,
                    sat_fat: None,
                    salt: None,
                },
            )
            .unwrap();
            core.log_weight(day(i), 80.0 - 0.5 / 7.0 * f64::from(i)).unwrap();
        }
        let s = core.adaptive_status(day(today)).unwrap();
        let e = s.estimate.expect("estimate");
        assert!((e.tdee - 2550.0).abs() < 1.0, "{}", e.tdee);
        assert!((e.kg_per_week + 0.5).abs() < 1e-6);
        assert_eq!(e.logged_days, 28);
        assert_eq!(e.window_end, day(today - 1));
        let sug = s.suggestion.expect("suggestion");
        // 2550 − 550 = 2000.
        assert_eq!(sug.kcal, 2000.0);
        assert!(sug.differs);
        assert_eq!(sug.current_kcal, Some(2210.0));

        core.apply_adaptive_target(day(today)).unwrap();
        let t = core.targets_for(day(today)).unwrap().unwrap();
        assert_eq!(t.method, TargetMethod::Adaptive);
        assert_eq!(t.kcal, 2000.0);
        let basis = t.basis.unwrap();
        assert!(basis.adaptive.is_some());
        assert!((basis.profile.weight_kg - e.trend_weight_kg).abs() < 0.06);
        // Older days keep the old target.
        assert_eq!(core.targets_for(day(today - 1)).unwrap().unwrap().kcal, 2210.0);
        // Once applied, the same suggestion no longer differs.
        assert!(
            !core
                .adaptive_status(day(today))
                .unwrap()
                .suggestion
                .unwrap()
                .differs
        );

        // An incomplete day's intake is left out.
        core.set_day_complete(day(today - 1), false).unwrap();
        assert!(!core.day_complete(day(today - 1)).unwrap());
        assert_eq!(core.adaptive_status(day(today)).unwrap().logged_days, 27);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
