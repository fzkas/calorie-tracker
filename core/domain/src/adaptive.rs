//! Adaptive TDEE: estimate real energy expenditure from what you ate and how your weight changed.
//!
//! Energy balance: expenditure = intake − (change in body energy). Over a window of days:
//!
//! ```text
//! TDEE ≈ average daily intake − (weight change per day × kcal per kg)
//! ```
//!
//! The weight change per day is the slope of a least-squares line through all weigh-ins in the window.
//! This is less sensitive to daily water swings than "last minus first", has no lag (unlike the
//! smoothed trend's endpoints) and gives a standard error, which becomes the confidence of the estimate.
//! Only days the user marked as fully logged count towards the intake average.

use crate::Day;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AdaptiveConfig {
    /// Look back this many days (including the end day).
    pub window_days: u32,
    /// Minimum fully logged days in the window.
    pub min_logged_days: u32,
    /// Minimum weigh-ins in the window.
    pub min_weigh_ins: u32,
    /// First and last weigh-in must be at least this many days apart.
    pub min_weigh_in_span_days: u32,
    pub kcal_per_kg: f64,
}

impl Default for AdaptiveConfig {
    fn default() -> Self {
        AdaptiveConfig {
            window_days: 28,
            min_logged_days: 14,
            min_weigh_ins: 8,
            min_weigh_in_span_days: 14,
            kcal_per_kg: crate::energy::DEFAULT_KCAL_PER_KG,
        }
    }
}

/// Total kcal eaten on a day the user considers fully logged.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DayIntake {
    pub day: Day,
    pub kcal: f64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub enum Confidence {
    Low,
    Medium,
    High,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AdaptiveEstimate {
    pub tdee: f64,
    pub avg_intake: f64,
    /// Weight change in kg per day (negative = losing).
    pub weight_slope_kg_per_day: f64,
    /// The energy that change represents, kcal per day (negative = deficit).
    pub stored_energy_per_day: f64,
    /// Standard error of the estimate in kcal/day (from the weight slope).
    pub std_error_kcal: f64,
    pub confidence: Confidence,
    pub logged_days: u32,
    pub weigh_ins: u32,
    pub window_start: Day,
    pub window_end: Day,
    pub config: AdaptiveConfig,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum AdaptiveOutcome {
    Estimate(AdaptiveEstimate),
    /// Not enough data yet; tells the UI how far along the user is.
    NotEnoughData {
        logged_days: u32,
        weigh_ins: u32,
        weigh_in_span_days: u32,
        config: AdaptiveConfig,
    },
}

pub fn estimate_tdee(
    intake: &[DayIntake],
    weigh_ins: &[(Day, f64)],
    end: Day,
    config: &AdaptiveConfig,
) -> AdaptiveOutcome {
    let start = end.add_days(1 - config.window_days as i32);
    let in_window = |d: Day| d >= start && d <= end;

    let intakes: Vec<f64> = intake
        .iter()
        .filter(|i| in_window(i.day))
        .map(|i| i.kcal)
        .collect();
    let weights: Vec<(f64, f64)> = weigh_ins
        .iter()
        .filter(|(d, _)| in_window(*d))
        .map(|(d, w)| (f64::from(d.days_since(start)), *w))
        .collect();

    let logged_days = intakes.len() as u32;
    let n_weights = weights.len() as u32;
    let span = match (
        weights.iter().map(|w| w.0).reduce(f64::min),
        weights.iter().map(|w| w.0).reduce(f64::max),
    ) {
        (Some(lo), Some(hi)) => (hi - lo) as u32,
        _ => 0,
    };

    if logged_days < config.min_logged_days
        || n_weights < config.min_weigh_ins.max(3)
        || span < config.min_weigh_in_span_days
    {
        return AdaptiveOutcome::NotEnoughData {
            logged_days,
            weigh_ins: n_weights,
            weigh_in_span_days: span,
            config: *config,
        };
    }

    let avg_intake = intakes.iter().sum::<f64>() / intakes.len() as f64;
    let (slope, slope_se) = linear_slope(&weights);
    let stored = slope * config.kcal_per_kg;
    let std_error = slope_se * config.kcal_per_kg;

    let confidence = if std_error <= 100.0 && logged_days >= 21 {
        Confidence::High
    } else if std_error <= 250.0 {
        Confidence::Medium
    } else {
        Confidence::Low
    };

    AdaptiveOutcome::Estimate(AdaptiveEstimate {
        tdee: avg_intake - stored,
        avg_intake,
        weight_slope_kg_per_day: slope,
        stored_energy_per_day: stored,
        std_error_kcal: std_error,
        confidence,
        logged_days,
        weigh_ins: n_weights,
        window_start: start,
        window_end: end,
        config: *config,
    })
}

/// Least-squares slope of y over x, and its standard error. Needs ≥ 3 points with distinct x.
fn linear_slope(points: &[(f64, f64)]) -> (f64, f64) {
    let n = points.len() as f64;
    let mean_x = points.iter().map(|p| p.0).sum::<f64>() / n;
    let mean_y = points.iter().map(|p| p.1).sum::<f64>() / n;
    let sxx: f64 = points.iter().map(|p| (p.0 - mean_x).powi(2)).sum();
    let sxy: f64 = points.iter().map(|p| (p.0 - mean_x) * (p.1 - mean_y)).sum();
    let slope = sxy / sxx;
    let intercept = mean_y - slope * mean_x;
    let sse: f64 = points
        .iter()
        .map(|p| (p.1 - (intercept + slope * p.0)).powi(2))
        .sum();
    let se = (sse / (n - 2.0) / sxx).sqrt();
    (slope, se)
}

#[cfg(test)]
mod tests {
    use super::*;

    const TRUE_TDEE: f64 = 2500.0;
    const INTAKE: f64 = 2000.0;

    /// Deterministic pseudo-random noise in [-amp, amp] (no rand dependency).
    fn noise(seed: &mut u64, amp: f64) -> f64 {
        *seed = seed
            .wrapping_mul(6_364_136_223_846_793_005)
            .wrapping_add(1_442_695_040_888_963_407);
        let unit = ((*seed >> 11) as f64) / ((1u64 << 53) as f64);
        (unit * 2.0 - 1.0) * amp
    }

    /// A person eating `INTAKE` with real expenditure `TRUE_TDEE`, starting at 85 kg.
    fn synthetic(days: i32, weight_noise: f64, intake_noise: f64) -> (Vec<DayIntake>, Vec<(Day, f64)>) {
        let kg_per_day = (INTAKE - TRUE_TDEE) / 7700.0;
        let mut seed = 42;
        let intake = (0..days)
            .map(|d| DayIntake {
                day: Day(d),
                kcal: INTAKE + noise(&mut seed, intake_noise),
            })
            .collect();
        let weights = (0..days)
            .map(|d| {
                (
                    Day(d),
                    85.0 + kg_per_day * f64::from(d) + noise(&mut seed, weight_noise),
                )
            })
            .collect();
        (intake, weights)
    }

    fn estimate(outcome: AdaptiveOutcome) -> AdaptiveEstimate {
        match outcome {
            AdaptiveOutcome::Estimate(e) => e,
            other => panic!("expected an estimate, got {other:?}"),
        }
    }

    #[test]
    fn exact_data_recovers_true_tdee() {
        let (intake, weights) = synthetic(28, 0.0, 0.0);
        let e = estimate(estimate_tdee(
            &intake,
            &weights,
            Day(27),
            &AdaptiveConfig::default(),
        ));
        assert!((e.tdee - TRUE_TDEE).abs() < 1e-6, "{}", e.tdee);
        assert!((e.stored_energy_per_day + 500.0).abs() < 1e-6);
        assert_eq!(e.confidence, Confidence::High);
    }

    #[test]
    fn noisy_data_is_close_with_lower_confidence() {
        // ±1 kg daily water swings and ±300 kcal daily intake variation.
        let (intake, weights) = synthetic(28, 1.0, 300.0);
        let e = estimate(estimate_tdee(
            &intake,
            &weights,
            Day(27),
            &AdaptiveConfig::default(),
        ));
        assert!(
            (e.tdee - TRUE_TDEE).abs() < 2.5 * e.std_error_kcal + 60.0,
            "{e:?}"
        );
        assert!(e.confidence < Confidence::High);
    }

    #[test]
    fn surplus_gives_tdee_below_intake() {
        let intake: Vec<DayIntake> = (0..28)
            .map(|d| DayIntake {
                day: Day(d),
                kcal: 3000.0,
            })
            .collect();
        let weights: Vec<(Day, f64)> = (0..28).map(|d| (Day(d), 70.0 + 0.05 * f64::from(d))).collect();
        let e = estimate(estimate_tdee(
            &intake,
            &weights,
            Day(27),
            &AdaptiveConfig::default(),
        ));
        assert!((e.tdee - (3000.0 - 0.05 * 7700.0)).abs() < 1e-6);
    }

    #[test]
    fn unlogged_days_and_sparse_weigh_ins_still_work() {
        let (intake, weights) = synthetic(28, 0.0, 0.0);
        let intake: Vec<_> = intake.into_iter().filter(|i| i.day.0 % 3 != 0).collect(); // 18 days
        let weights: Vec<_> = weights.into_iter().filter(|w| w.0.0 % 3 == 0).collect(); // 10 weigh-ins
        let e = estimate(estimate_tdee(
            &intake,
            &weights,
            Day(27),
            &AdaptiveConfig::default(),
        ));
        assert!((e.tdee - TRUE_TDEE).abs() < 1e-6);
        assert_eq!(e.logged_days, 18);
    }

    #[test]
    fn only_the_window_counts() {
        let (mut intake, mut weights) = synthetic(28, 0.0, 0.0);
        // Old data before the window that would distort the result.
        intake.push(DayIntake {
            day: Day(-5),
            kcal: 9000.0,
        });
        weights.push((Day(-5), 120.0));
        let e = estimate(estimate_tdee(
            &intake,
            &weights,
            Day(27),
            &AdaptiveConfig::default(),
        ));
        assert!((e.tdee - TRUE_TDEE).abs() < 1e-6);
    }

    #[test]
    fn kcal_per_kg_is_configurable() {
        let (intake, weights) = synthetic(28, 0.0, 0.0);
        let config = AdaptiveConfig {
            kcal_per_kg: 7000.0,
            ..AdaptiveConfig::default()
        };
        let e = estimate(estimate_tdee(&intake, &weights, Day(27), &config));
        // Same weight loss valued at 7000 kcal/kg: 2000 + (500/7700)·7000.
        assert!((e.tdee - (2000.0 + 500.0 / 7700.0 * 7000.0)).abs() < 1e-6);
    }

    #[test]
    fn not_enough_data() {
        let (intake, weights) = synthetic(10, 0.0, 0.0);
        match estimate_tdee(&intake, &weights, Day(9), &AdaptiveConfig::default()) {
            AdaptiveOutcome::NotEnoughData {
                logged_days,
                weigh_ins,
                weigh_in_span_days,
                ..
            } => {
                assert_eq!((logged_days, weigh_ins, weigh_in_span_days), (10, 10, 9));
            }
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn weigh_ins_bunched_together_are_not_enough() {
        let (intake, _) = synthetic(28, 0.0, 0.0);
        let weights: Vec<(Day, f64)> = (20..28).map(|d| (Day(d), 80.0)).collect();
        assert!(matches!(
            estimate_tdee(&intake, &weights, Day(27), &AdaptiveConfig::default()),
            AdaptiveOutcome::NotEnoughData { .. }
        ));
    }
}
