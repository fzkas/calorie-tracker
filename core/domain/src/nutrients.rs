//! The core nutrient set. Foods store these per 100 g; log entries store absolute amounts.

/// kcal plus nutrients in grams. Optional fields are `None` when the source doesn't give them.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Nutrients {
    pub kcal: f64,
    pub protein: f64,
    pub carbs: f64,
    pub fat: f64,
    pub fiber: Option<f64>,
    pub sugar: Option<f64>,
    pub sat_fat: Option<f64>,
    pub salt: Option<f64>,
}

impl Nutrients {
    /// Multiplies every value by `factor`.
    pub fn scaled(&self, factor: f64) -> Nutrients {
        let s = |v: Option<f64>| v.map(|x| x * factor);
        Nutrients {
            kcal: self.kcal * factor,
            protein: self.protein * factor,
            carbs: self.carbs * factor,
            fat: self.fat * factor,
            fiber: s(self.fiber),
            sugar: s(self.sugar),
            sat_fat: s(self.sat_fat),
            salt: s(self.salt),
        }
    }

    /// Treating `self` as per-100 g values: the amounts in `grams` of the food.
    pub fn for_grams(&self, grams: f64) -> Nutrients {
        self.scaled(grams / 100.0)
    }

    /// Sum of two amounts. An optional nutrient that is missing on one side counts as 0,
    /// so totals of optional nutrients are lower bounds when some foods lack them.
    pub fn plus(&self, other: &Nutrients) -> Nutrients {
        let add = |a: Option<f64>, b: Option<f64>| match (a, b) {
            (None, None) => None,
            (a, b) => Some(a.unwrap_or(0.0) + b.unwrap_or(0.0)),
        };
        Nutrients {
            kcal: self.kcal + other.kcal,
            protein: self.protein + other.protein,
            carbs: self.carbs + other.carbs,
            fat: self.fat + other.fat,
            fiber: add(self.fiber, other.fiber),
            sugar: add(self.sugar, other.sugar),
            sat_fat: add(self.sat_fat, other.sat_fat),
            salt: add(self.salt, other.salt),
        }
    }

    /// Sodium in grams, derived from salt.
    pub fn sodium(&self) -> Option<f64> {
        self.salt.map(crate::units::salt_to_sodium)
    }

    /// Sums a list of amounts (e.g. a day's log entries).
    pub fn total<'a>(items: impl IntoIterator<Item = &'a Nutrients>) -> Nutrients {
        items.into_iter().fold(Nutrients::default(), |acc, n| acc.plus(n))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bread() -> Nutrients {
        Nutrients {
            kcal: 250.0,
            protein: 9.0,
            carbs: 48.0,
            fat: 3.0,
            fiber: Some(6.0),
            sugar: Some(4.0),
            sat_fat: None,
            salt: Some(1.2),
        }
    }

    #[test]
    fn for_grams_scales_from_100g() {
        let slice = bread().for_grams(30.0);
        assert!((slice.kcal - 75.0).abs() < 1e-9);
        assert!((slice.salt.unwrap() - 0.36).abs() < 1e-9);
        assert_eq!(slice.sat_fat, None);
    }

    #[test]
    fn total_treats_missing_optional_as_zero() {
        let mut other = bread();
        other.fiber = None;
        other.sat_fat = Some(1.0);
        let t = Nutrients::total([&bread(), &other]);
        assert!((t.kcal - 500.0).abs() < 1e-9);
        assert_eq!(t.fiber, Some(6.0));
        assert_eq!(t.sat_fat, Some(1.0));
    }

    #[test]
    fn total_of_nothing_is_zero() {
        assert_eq!(Nutrients::total([]), Nutrients::default());
    }

    #[test]
    fn sodium_from_salt() {
        assert!((bread().sodium().unwrap() - 0.48).abs() < 1e-9);
    }
}
