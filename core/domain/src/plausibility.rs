//! Data-quality checks for food entries. They flag, they never block: the UI shows a warning badge.

use crate::Nutrients;
use crate::macros::{KCAL_PER_G_CARBS, KCAL_PER_G_FAT, KCAL_PER_G_PROTEIN};

/// Allowed difference between stated kcal and kcal computed from macros.
pub const ENERGY_TOLERANCE: f64 = 0.15;
/// Absolute slack so near-zero foods (diet drinks, spices) don't get flagged for 1 kcal.
pub const ENERGY_SLACK_KCAL: f64 = 5.0;
/// EU labels count fiber at 2 kcal/g (Regulation (EU) 1169/2011, Annex XIV).
pub const KCAL_PER_G_FIBER: f64 = 2.0;
/// Pure fat is 900 kcal/100 g, nothing ordinary is higher.
pub const MAX_KCAL_PER_100G: f64 = 900.0;

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Issue {
    /// Stated kcal differ from 4/4/9 kcal by more than the tolerance.
    EnergyMismatch {
        stated: f64,
        computed: f64,
    },
    /// More than 100 g of protein + carbs + fat (+ fiber) in 100 g of food.
    MacrosExceed100g {
        total_g: f64,
    },
    EnergyTooHigh {
        kcal: f64,
    },
    NegativeValue,
    SugarExceedsCarbs,
    SatFatExceedsFat,
    /// Values are per serving, but the serving size is missing, so per-100 g can't be computed.
    PerServingWithoutSize,
}

/// Checks per-100 g values. Returns an empty list if nothing looks wrong.
pub fn check_per_100g(n: &Nutrients) -> Vec<Issue> {
    let mut issues = Vec::new();
    let opt = [n.fiber, n.sugar, n.sat_fat, n.salt];
    let any_negative = [n.kcal, n.protein, n.carbs, n.fat].iter().any(|v| *v < 0.0)
        || opt.iter().flatten().any(|v| *v < 0.0);
    if any_negative {
        issues.push(Issue::NegativeValue);
    }

    if n.kcal > MAX_KCAL_PER_100G {
        issues.push(Issue::EnergyTooHigh { kcal: n.kcal });
    }

    // Fiber is left out: in US data carbs already include it, so adding it could double count.
    let total_g = n.protein + n.carbs + n.fat;
    if total_g > 100.5 {
        issues.push(Issue::MacrosExceed100g { total_g });
    }

    // Carbs may or may not include fiber (EU: excluded, US: included), so accept both readings.
    let fiber = n.fiber.unwrap_or(0.0);
    let base = n.protein * KCAL_PER_G_PROTEIN + n.carbs * KCAL_PER_G_CARBS + n.fat * KCAL_PER_G_FAT;
    let with_fiber = base + fiber * KCAL_PER_G_FIBER;
    let ok = |computed: f64| (n.kcal - computed).abs() <= (ENERGY_TOLERANCE * n.kcal).max(ENERGY_SLACK_KCAL);
    if !ok(base) && !ok(with_fiber) {
        issues.push(Issue::EnergyMismatch {
            stated: n.kcal,
            computed: base,
        });
    }

    if n.sugar.is_some_and(|s| s > n.carbs + 0.5) {
        issues.push(Issue::SugarExceedsCarbs);
    }
    if n.sat_fat.is_some_and(|s| s > n.fat + 0.5) {
        issues.push(Issue::SatFatExceedsFat);
    }
    issues
}

/// For imported data: per-serving values are only usable with a serving size.
pub fn check_serving_basis(values_per_serving: bool, serving_grams: Option<f64>) -> Option<Issue> {
    let has_size = serving_grams.is_some_and(|g| g.is_finite() && g > 0.0);
    (values_per_serving && !has_size).then_some(Issue::PerServingWithoutSize)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn food(kcal: f64, p: f64, c: f64, f: f64) -> Nutrients {
        Nutrients {
            kcal,
            protein: p,
            carbs: c,
            fat: f,
            ..Nutrients::default()
        }
    }

    #[test]
    fn consistent_food_passes() {
        // Chicken breast: 23 g protein, 1.2 g fat → 102.8 kcal computed.
        assert!(check_per_100g(&food(110.0, 23.0, 0.0, 1.2)).is_empty());
    }

    #[test]
    fn eu_fiber_energy_is_accepted() {
        // High-fiber EU label: carbs exclude fiber, and fiber adds 2 kcal/g.
        // 4/4/9 alone gives 197.5 kcal (19 % off); with fiber 225.5 kcal (8 % off) → accepted.
        let mut n = food(245.0, 6.0, 40.0, 1.5);
        n.fiber = Some(14.0);
        assert!(check_per_100g(&n).is_empty(), "{:?}", check_per_100g(&n));
    }

    #[test]
    fn energy_mismatch_is_flagged() {
        // Typo: 50 kcal instead of 500 for chocolate.
        let issues = check_per_100g(&food(50.0, 7.0, 55.0, 30.0));
        assert!(matches!(issues[0], Issue::EnergyMismatch { .. }), "{issues:?}");
    }

    #[test]
    fn tiny_values_use_absolute_slack() {
        // Diet cola: 0.4 kcal stated, 0.1 g carbs.
        assert!(check_per_100g(&food(0.4, 0.0, 0.1, 0.0)).is_empty());
    }

    #[test]
    fn impossible_values() {
        let issues = check_per_100g(&food(1200.0, 60.0, 30.0, 90.0));
        assert!(issues.contains(&Issue::EnergyTooHigh { kcal: 1200.0 }));
        assert!(issues.contains(&Issue::MacrosExceed100g { total_g: 180.0 }));
        assert!(check_per_100g(&food(-1.0, 0.0, 0.0, 0.0)).contains(&Issue::NegativeValue));
    }

    #[test]
    fn sub_nutrients_cannot_exceed_parent() {
        let mut n = food(400.0, 0.0, 100.0, 0.0);
        n.sugar = Some(102.0);
        assert!(check_per_100g(&n).contains(&Issue::SugarExceedsCarbs));
        let mut n = food(900.0, 0.0, 0.0, 100.0);
        n.sat_fat = Some(101.0);
        assert!(check_per_100g(&n).contains(&Issue::SatFatExceedsFat));
    }

    #[test]
    fn serving_basis() {
        assert_eq!(
            check_serving_basis(true, None),
            Some(Issue::PerServingWithoutSize)
        );
        assert_eq!(
            check_serving_basis(true, Some(0.0)),
            Some(Issue::PerServingWithoutSize)
        );
        assert_eq!(check_serving_basis(true, Some(30.0)), None);
        assert_eq!(check_serving_basis(false, None), None);
    }
}
