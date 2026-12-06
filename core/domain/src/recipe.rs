//! Recipe nutrition: sum the raw ingredients, then divide by the cooked weight.
//! Cooking changes weight (water loss or gain) but not the nutrients, so per-100 g of the cooked
//! dish = total nutrients / cooked weight.

use crate::Nutrients;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Ingredient {
    pub per_100g: Nutrients,
    pub grams: f64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RecipeNutrition {
    pub total: Nutrients,
    pub ingredients_weight_g: f64,
    /// The weight used for per-100 g: the cooked weight if given, else the ingredients' weight.
    pub final_weight_g: f64,
    pub per_100g: Nutrients,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RecipeError {
    NoIngredients,
    BadIngredientWeight,
    BadCookedWeight,
}

pub fn recipe_nutrition(
    ingredients: &[Ingredient],
    cooked_weight_g: Option<f64>,
) -> Result<RecipeNutrition, RecipeError> {
    if ingredients.is_empty() {
        return Err(RecipeError::NoIngredients);
    }
    if ingredients
        .iter()
        .any(|i| !(i.grams.is_finite() && i.grams > 0.0))
    {
        return Err(RecipeError::BadIngredientWeight);
    }
    if cooked_weight_g.is_some_and(|w| !(w.is_finite() && w > 0.0)) {
        return Err(RecipeError::BadCookedWeight);
    }
    let amounts: Vec<Nutrients> = ingredients
        .iter()
        .map(|i| i.per_100g.for_grams(i.grams))
        .collect();
    let total = Nutrients::total(&amounts);
    let ingredients_weight_g: f64 = ingredients.iter().map(|i| i.grams).sum();
    let final_weight_g = cooked_weight_g.unwrap_or(ingredients_weight_g);
    Ok(RecipeNutrition {
        total,
        ingredients_weight_g,
        final_weight_g,
        per_100g: total.scaled(100.0 / final_weight_g),
    })
}

/// Grams in one of `portions` equal portions.
pub fn portion_grams(final_weight_g: f64, portions: u32) -> Option<f64> {
    (portions > 0).then(|| final_weight_g / f64::from(portions))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn n(kcal: f64, p: f64, c: f64, f: f64) -> Nutrients {
        Nutrients {
            kcal,
            protein: p,
            carbs: c,
            fat: f,
            ..Nutrients::default()
        }
    }

    #[test]
    fn cooked_weight_concentrates_nutrients() {
        // 200 g dry rice (360 kcal/100 g) + 10 g oil (884 kcal/100 g), cooked to 600 g.
        let r = recipe_nutrition(
            &[
                Ingredient {
                    per_100g: n(360.0, 7.0, 79.0, 0.6),
                    grams: 200.0,
                },
                Ingredient {
                    per_100g: n(884.0, 0.0, 0.0, 100.0),
                    grams: 10.0,
                },
            ],
            Some(600.0),
        )
        .unwrap();
        assert!((r.total.kcal - 808.4).abs() < 1e-9);
        assert_eq!(r.ingredients_weight_g, 210.0);
        assert!((r.per_100g.kcal - 808.4 / 6.0).abs() < 1e-9);
    }

    #[test]
    fn without_cooked_weight_uses_ingredient_weight() {
        let r = recipe_nutrition(
            &[Ingredient {
                per_100g: n(100.0, 1.0, 1.0, 1.0),
                grams: 250.0,
            }],
            None,
        )
        .unwrap();
        assert_eq!(r.final_weight_g, 250.0);
        assert!((r.per_100g.kcal - 100.0).abs() < 1e-9);
    }

    #[test]
    fn errors() {
        assert_eq!(recipe_nutrition(&[], None), Err(RecipeError::NoIngredients));
        let bad = [Ingredient {
            per_100g: n(1.0, 0.0, 0.0, 0.0),
            grams: 0.0,
        }];
        assert_eq!(
            recipe_nutrition(&bad, None),
            Err(RecipeError::BadIngredientWeight)
        );
        let ok = [Ingredient {
            per_100g: n(1.0, 0.0, 0.0, 0.0),
            grams: 10.0,
        }];
        assert_eq!(
            recipe_nutrition(&ok, Some(-5.0)),
            Err(RecipeError::BadCookedWeight)
        );
    }

    #[test]
    fn portions() {
        assert_eq!(portion_grams(600.0, 4), Some(150.0));
        assert_eq!(portion_grams(600.0, 0), None);
    }
}
