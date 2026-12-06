//! Default macro targets: protein from g/kg, fat with a g/kg minimum, carbs fill the rest.

/// Energy per gram (Atwater general factors).
pub const KCAL_PER_G_PROTEIN: f64 = 4.0;
pub const KCAL_PER_G_CARBS: f64 = 4.0;
pub const KCAL_PER_G_FAT: f64 = 9.0;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct MacroSettings {
    /// Protein per kg body weight (1.6–2.0 is typical for active people).
    pub protein_g_per_kg: f64,
    /// Fat never goes below this (g per kg body weight).
    pub fat_min_g_per_kg: f64,
    /// Preferred share of kcal from fat, used when it gives more than the minimum.
    pub fat_share_of_kcal: f64,
}

impl Default for MacroSettings {
    fn default() -> Self {
        MacroSettings {
            protein_g_per_kg: 1.8,
            fat_min_g_per_kg: 0.6,
            fat_share_of_kcal: 0.25,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct MacroTargets {
    pub settings: MacroSettings,
    pub kcal: f64,
    pub weight_kg: f64,
    pub protein_g: f64,
    pub fat_g: f64,
    pub carbs_g: f64,
    /// True if protein + fat already used up all the kcal and carbs were set to 0.
    pub carbs_clamped: bool,
}

pub fn default_macros(kcal: f64, weight_kg: f64, settings: &MacroSettings) -> MacroTargets {
    let protein_g = settings.protein_g_per_kg * weight_kg;
    let fat_g =
        (settings.fat_min_g_per_kg * weight_kg).max(settings.fat_share_of_kcal * kcal / KCAL_PER_G_FAT);
    let carbs_kcal = kcal - protein_g * KCAL_PER_G_PROTEIN - fat_g * KCAL_PER_G_FAT;
    MacroTargets {
        settings: *settings,
        kcal,
        weight_kg,
        protein_g,
        fat_g,
        carbs_g: (carbs_kcal / KCAL_PER_G_CARBS).max(0.0),
        carbs_clamped: carbs_kcal < 0.0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn typical_split() {
        let m = default_macros(2400.0, 80.0, &MacroSettings::default());
        assert!((m.protein_g - 144.0).abs() < 1e-9);
        // 25 % of 2400 / 9 = 66.7 g > 0.6 × 80 = 48 g
        assert!((m.fat_g - 2400.0 * 0.25 / 9.0).abs() < 1e-9);
        // (2400 − 576 − 600) / 4 = 306
        assert!((m.carbs_g - 306.0).abs() < 1e-9);
        assert!(!m.carbs_clamped);
    }

    #[test]
    fn fat_minimum_wins_on_low_kcal() {
        let m = default_macros(1400.0, 90.0, &MacroSettings::default());
        assert!((m.fat_g - 54.0).abs() < 1e-9);
    }

    #[test]
    fn macros_add_up_to_kcal() {
        let m = default_macros(2100.0, 70.0, &MacroSettings::default());
        let kcal = m.protein_g * 4.0 + m.carbs_g * 4.0 + m.fat_g * 9.0;
        assert!((kcal - 2100.0).abs() < 1e-6);
    }

    #[test]
    fn carbs_clamp_at_zero() {
        let s = MacroSettings {
            protein_g_per_kg: 2.5,
            ..MacroSettings::default()
        };
        let m = default_macros(1200.0, 120.0, &s);
        assert_eq!(m.carbs_g, 0.0);
        assert!(m.carbs_clamped);
    }
}
