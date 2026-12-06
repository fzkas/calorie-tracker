//! Unit conversions. The app is metric: grams, kilograms, centimetres, kcal.

/// 1 kcal = 4.184 kJ (thermochemical calorie, used on EU labels).
pub const KJ_PER_KCAL: f64 = 4.184;

/// EU labels give salt; salt = sodium × 2.5 (Regulation (EU) 1169/2011, Annex I).
pub const SALT_PER_SODIUM: f64 = 2.5;

pub fn kj_to_kcal(kj: f64) -> f64 {
    kj / KJ_PER_KCAL
}

pub fn kcal_to_kj(kcal: f64) -> f64 {
    kcal * KJ_PER_KCAL
}

pub fn sodium_to_salt(sodium_g: f64) -> f64 {
    sodium_g * SALT_PER_SODIUM
}

pub fn salt_to_sodium(salt_g: f64) -> f64 {
    salt_g / SALT_PER_SODIUM
}

/// Amount in a portion of `grams`, given the amount per 100 g.
pub fn per_100g_to_amount(per_100g: f64, grams: f64) -> f64 {
    per_100g * grams / 100.0
}

/// Amount per 100 g, given the amount in a portion of `grams` (e.g. a label that is per serving).
pub fn amount_to_per_100g(amount: f64, grams: f64) -> f64 {
    amount * 100.0 / grams
}

#[cfg(test)]
mod tests {
    use super::*;

    fn close(a: f64, b: f64) -> bool {
        (a - b).abs() < 1e-9
    }

    #[test]
    fn energy() {
        assert!(close(kj_to_kcal(418.4), 100.0));
        assert!(close(kcal_to_kj(kj_to_kcal(1234.0)), 1234.0));
    }

    #[test]
    fn salt_and_sodium() {
        assert!(close(sodium_to_salt(0.4), 1.0));
        assert!(close(salt_to_sodium(1.0), 0.4));
    }

    #[test]
    fn portions() {
        assert!(close(per_100g_to_amount(250.0, 30.0), 75.0));
        assert!(close(amount_to_per_100g(75.0, 30.0), 250.0));
    }
}
