//! BMR (Mifflin-St Jeor), TDEE and the daily calorie target, with safety guardrails.

use std::fmt;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Sex {
    Female,
    Male,
}

/// Standard activity multipliers applied to BMR.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ActivityLevel {
    /// Desk job, little exercise.
    Sedentary,
    /// Light exercise 1–3 days a week.
    Light,
    /// Moderate exercise 3–5 days a week.
    Moderate,
    /// Hard exercise 6–7 days a week.
    Active,
    /// Physical job plus hard exercise.
    VeryActive,
}

impl ActivityLevel {
    pub fn multiplier(self) -> f64 {
        match self {
            ActivityLevel::Sedentary => 1.2,
            ActivityLevel::Light => 1.375,
            ActivityLevel::Moderate => 1.55,
            ActivityLevel::Active => 1.725,
            ActivityLevel::VeryActive => 1.9,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Goal {
    Lose,
    Maintain,
    Gain,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct BodyStats {
    pub sex: Sex,
    pub age_years: u32,
    pub height_cm: f64,
    pub weight_kg: f64,
}

/// Default energy content of 1 kg of body-weight change (configurable in settings).
pub const DEFAULT_KCAL_PER_KG: f64 = 7700.0;

/// Loss rate cap: 1 % of body weight per week.
pub const MAX_LOSS_FRACTION_PER_WEEK: f64 = 0.01;

/// Minimum-intake warning thresholds by sex (kcal/day).
pub const FLOOR_FEMALE_KCAL: f64 = 1200.0;
pub const FLOOR_MALE_KCAL: f64 = 1500.0;

/// An input that is outside the range the formulas are meant for.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum InputError {
    Age,
    Height,
    Weight,
    Rate,
    KcalPerKg,
}

impl fmt::Display for InputError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "input out of range: {self:?}")
    }
}

impl std::error::Error for InputError {}

impl BodyStats {
    /// Mifflin-St Jeor is validated for adults; heights/weights are generous sanity bounds.
    pub fn validate(&self) -> Result<(), InputError> {
        if !(18..=100).contains(&self.age_years) {
            return Err(InputError::Age);
        }
        if !(self.height_cm.is_finite() && (120.0..=230.0).contains(&self.height_cm)) {
            return Err(InputError::Height);
        }
        if !(self.weight_kg.is_finite() && (35.0..=300.0).contains(&self.weight_kg)) {
            return Err(InputError::Weight);
        }
        Ok(())
    }
}

/// Mifflin-St Jeor (1990): 10·kg + 6.25·cm − 5·age + 5 (men) or − 161 (women).
pub fn bmr_mifflin_st_jeor(s: &BodyStats) -> f64 {
    let sex_term = match s.sex {
        Sex::Male => 5.0,
        Sex::Female => -161.0,
    };
    10.0 * s.weight_kg + 6.25 * s.height_cm - 5.0 * f64::from(s.age_years) + sex_term
}

pub fn tdee(bmr: f64, activity: ActivityLevel) -> f64 {
    bmr * activity.multiplier()
}

/// The safety floor: the higher of the sex-based threshold and BMR. Used to warn, never to block.
pub fn kcal_floor(sex: Sex, bmr: f64) -> f64 {
    let by_sex = match sex {
        Sex::Female => FLOOR_FEMALE_KCAL,
        Sex::Male => FLOOR_MALE_KCAL,
    };
    by_sex.max(bmr)
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TargetInput {
    pub stats: BodyStats,
    pub activity: ActivityLevel,
    pub goal: Goal,
    /// Desired rate of change in kg per week (always ≥ 0; the goal gives the direction).
    pub rate_kg_per_week: f64,
    pub kcal_per_kg: f64,
}

/// Everything needed to show how the target was computed.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TargetResult {
    pub input: TargetInput,
    pub bmr: f64,
    pub activity_multiplier: f64,
    pub tdee: f64,
    /// Rate actually used (kg/week, ≥ 0), after the loss cap.
    pub rate_used_kg_per_week: f64,
    /// True if the requested loss rate was above the cap and was reduced.
    pub rate_capped: bool,
    pub max_loss_rate_kg_per_week: f64,
    /// Daily surplus (+) or deficit (−) in kcal.
    pub daily_adjustment: f64,
    pub kcal_target: f64,
    pub floor: f64,
    /// True if the target is below the safety floor. The UI warns; the target is not changed.
    pub below_floor: bool,
}

pub fn compute_target(input: &TargetInput) -> Result<TargetResult, InputError> {
    input.stats.validate()?;
    if !(input.rate_kg_per_week.is_finite() && (0.0..=2.0).contains(&input.rate_kg_per_week)) {
        return Err(InputError::Rate);
    }
    if !(input.kcal_per_kg.is_finite() && (3000.0..=10_000.0).contains(&input.kcal_per_kg)) {
        return Err(InputError::KcalPerKg);
    }

    let bmr = bmr_mifflin_st_jeor(&input.stats);
    let multiplier = input.activity.multiplier();
    let tdee = bmr * multiplier;
    let max_loss = input.stats.weight_kg * MAX_LOSS_FRACTION_PER_WEEK;

    let (rate, capped, sign) = match input.goal {
        Goal::Maintain => (0.0, false, 0.0),
        Goal::Lose if input.rate_kg_per_week > max_loss => (max_loss, true, -1.0),
        Goal::Lose => (input.rate_kg_per_week, false, -1.0),
        Goal::Gain => (input.rate_kg_per_week, false, 1.0),
    };
    let daily_adjustment = sign * rate * input.kcal_per_kg / 7.0;
    let kcal_target = tdee + daily_adjustment;
    let floor = kcal_floor(input.stats.sex, bmr);

    Ok(TargetResult {
        input: *input,
        bmr,
        activity_multiplier: multiplier,
        tdee,
        rate_used_kg_per_week: rate,
        rate_capped: capped,
        max_loss_rate_kg_per_week: max_loss,
        daily_adjustment,
        kcal_target,
        floor,
        below_floor: kcal_target < floor,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn man() -> BodyStats {
        BodyStats {
            sex: Sex::Male,
            age_years: 30,
            height_cm: 180.0,
            weight_kg: 80.0,
        }
    }

    fn woman() -> BodyStats {
        BodyStats {
            sex: Sex::Female,
            age_years: 40,
            height_cm: 165.0,
            weight_kg: 60.0,
        }
    }

    fn input(stats: BodyStats, goal: Goal, rate: f64) -> TargetInput {
        TargetInput {
            stats,
            activity: ActivityLevel::Sedentary,
            goal,
            rate_kg_per_week: rate,
            kcal_per_kg: DEFAULT_KCAL_PER_KG,
        }
    }

    #[test]
    fn mifflin_known_values() {
        // 800 + 1125 - 150 + 5
        assert_eq!(bmr_mifflin_st_jeor(&man()), 1780.0);
        // 600 + 1031.25 - 200 - 161
        assert_eq!(bmr_mifflin_st_jeor(&woman()), 1270.25);
    }

    #[test]
    fn tdee_uses_multiplier() {
        assert!((tdee(1780.0, ActivityLevel::Moderate) - 2759.0).abs() < 1e-9);
    }

    #[test]
    fn maintain_equals_tdee() {
        let r = compute_target(&input(man(), Goal::Maintain, 0.5)).unwrap();
        assert_eq!(r.daily_adjustment, 0.0);
        assert!((r.kcal_target - 1780.0 * 1.2).abs() < 1e-9);
    }

    #[test]
    fn half_kg_per_week_is_550_kcal_per_day() {
        let r = compute_target(&input(man(), Goal::Lose, 0.5)).unwrap();
        assert!((r.daily_adjustment + 550.0).abs() < 1e-9);
        let g = compute_target(&input(man(), Goal::Gain, 0.25)).unwrap();
        assert!((g.daily_adjustment - 275.0).abs() < 1e-9);
    }

    #[test]
    fn loss_rate_is_capped_at_one_percent() {
        let r = compute_target(&input(man(), Goal::Lose, 1.5)).unwrap();
        assert!(r.rate_capped);
        assert!((r.rate_used_kg_per_week - 0.8).abs() < 1e-9);
        assert!((r.daily_adjustment + 880.0).abs() < 1e-9);
    }

    #[test]
    fn floor_warns_but_does_not_change_target() {
        // Woman: TDEE 1524.3, minus 0.6 kg/week = 660 → 864.3 kcal, below the 1270 BMR floor.
        let r = compute_target(&input(woman(), Goal::Lose, 0.6)).unwrap();
        assert!(r.below_floor);
        assert_eq!(r.floor, 1270.25);
        assert!((r.kcal_target - (1270.25 * 1.2 - 660.0)).abs() < 1e-9);
    }

    #[test]
    fn floor_is_the_higher_of_sex_floor_and_bmr() {
        assert_eq!(kcal_floor(Sex::Female, 1100.0), 1200.0);
        assert_eq!(kcal_floor(Sex::Male, 1400.0), 1500.0);
        assert_eq!(kcal_floor(Sex::Male, 1800.0), 1800.0);
    }

    #[test]
    fn rejects_out_of_range_inputs() {
        let mut s = man();
        s.age_years = 12;
        assert_eq!(compute_target(&input(s, Goal::Lose, 0.5)), Err(InputError::Age));
        let mut s = man();
        s.weight_kg = f64::NAN;
        assert_eq!(
            compute_target(&input(s, Goal::Lose, 0.5)),
            Err(InputError::Weight)
        );
        assert_eq!(
            compute_target(&input(man(), Goal::Lose, -0.1)),
            Err(InputError::Rate)
        );
    }
}
