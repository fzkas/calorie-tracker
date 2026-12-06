//! Recipes: build from ingredients, see nutrition live, log by grams or portions.

use ct_domain::model::{RecipeData, RecipeIngredient};
use ct_domain::recipe::{RecipeNutrition, portion_grams};
use ct_store::Store;

use crate::food_log::{
    FoodView, LogEntryView, NutrientValues, ServingView, entry_view, food_view_in, serving_arg,
};
use crate::{Core, CoreError, parse_day};

/// The serving label of one portion; the app translates it ("adag").
const PORTION: &str = "portion";

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct IngredientInput {
    pub food_id: i64,
    /// Raw weight used in the recipe.
    pub grams: f64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RecipeInput {
    pub name: String,
    pub ingredients: Vec<IngredientInput>,
    /// Weight of the finished dish; `None` = the ingredients' total.
    pub cooked_grams: Option<f64>,
    pub portions: Option<u32>,
}

/// How the recipe's numbers come about, for the editor and the "how is this calculated" text.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RecipeNutritionView {
    /// Sum of all ingredients.
    pub total: NutrientValues,
    pub ingredients_grams: f64,
    /// The weight `per_100g` is based on: the cooked weight if given, else `ingredients_grams`.
    pub final_grams: f64,
    pub per_100g: NutrientValues,
    pub portion_grams: Option<f64>,
    pub per_portion: Option<NutrientValues>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct IngredientView {
    pub food: FoodView,
    pub grams: f64,
    pub nutrients: NutrientValues,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RecipeView {
    pub id: i64,
    pub name: String,
    pub ingredients: Vec<IngredientView>,
    pub cooked_grams: Option<f64>,
    pub portions: Option<u32>,
    pub nutrition: RecipeNutritionView,
    /// "portion" when portions are set: for the amount editor.
    pub servings: Vec<ServingView>,
}

fn data(input: RecipeInput) -> RecipeData {
    RecipeData {
        name: input.name.trim().to_string(),
        ingredients: input
            .ingredients
            .into_iter()
            .map(|i| RecipeIngredient {
                food_id: i.food_id,
                grams: i.grams,
            })
            .collect(),
        cooked_grams: input.cooked_grams,
        portions: input.portions,
    }
}

fn nutrition_view(n: &RecipeNutrition, portions: Option<u32>) -> RecipeNutritionView {
    let portion = portions.and_then(|p| portion_grams(n.final_weight_g, p));
    RecipeNutritionView {
        total: n.total.into(),
        ingredients_grams: n.ingredients_weight_g,
        final_grams: n.final_weight_g,
        per_100g: n.per_100g.into(),
        portion_grams: portion,
        per_portion: portion.map(|g| n.per_100g.for_grams(g).into()),
    }
}

impl Core {
    fn recipe_view(&self, store: &Store, id: i64) -> Result<RecipeView, CoreError> {
        let r = store.recipe(id)?;
        let lang = self.lang();
        let n = store.recipe_nutrition(&r.data)?;
        let ingredients = r
            .data
            .ingredients
            .iter()
            .map(|i| {
                let food = store.food(i.food_id)?;
                let nutrients = food.data.per_100g.for_grams(i.grams).into();
                Ok(IngredientView {
                    food: food_view_in(store, &lang, food)?,
                    grams: i.grams,
                    nutrients,
                })
            })
            .collect::<Result<Vec<_>, CoreError>>()?;
        let nutrition = nutrition_view(&n, r.data.portions);
        Ok(RecipeView {
            id,
            name: r.data.name,
            ingredients,
            cooked_grams: r.data.cooked_grams,
            portions: r.data.portions,
            servings: nutrition
                .portion_grams
                .map(|g| ServingView {
                    label: PORTION.into(),
                    grams: g,
                })
                .into_iter()
                .collect(),
            nutrition,
        })
    }
}

#[uniffi::export]
impl Core {
    pub fn create_recipe(&self, input: RecipeInput) -> Result<i64, CoreError> {
        Ok(self.store().create_recipe(&data(input))?)
    }

    pub fn update_recipe(&self, id: i64, input: RecipeInput) -> Result<(), CoreError> {
        Ok(self.store().update_recipe(id, &data(input))?)
    }

    pub fn recipe(&self, id: i64) -> Result<RecipeView, CoreError> {
        let store = self.store();
        self.recipe_view(&store, id)
    }

    pub fn delete_recipe(&self, id: i64) -> Result<(), CoreError> {
        Ok(self.store().delete_recipe(id)?)
    }

    /// All recipes, by name.
    pub fn recipes(&self) -> Result<Vec<RecipeView>, CoreError> {
        let store = self.store();
        let ids: Vec<i64> = store.recipes()?.into_iter().map(|r| r.id).collect();
        ids.into_iter().map(|id| self.recipe_view(&store, id)).collect()
    }

    pub fn search_recipes(&self, query: String) -> Result<Vec<RecipeView>, CoreError> {
        let store = self.store();
        let ids: Vec<i64> = store.search_recipes(&query)?.into_iter().map(|r| r.id).collect();
        ids.into_iter().map(|id| self.recipe_view(&store, id)).collect()
    }

    /// Live nutrition while editing. `None` until there is at least one valid ingredient and the
    /// weights make sense.
    pub fn preview_recipe(&self, input: RecipeInput) -> Result<Option<RecipeNutritionView>, CoreError> {
        let portions = input.portions;
        let d = data(input);
        match self.store().recipe_nutrition(&d) {
            Ok(n) => Ok(Some(nutrition_view(&n, portions.filter(|p| *p > 0)))),
            Err(ct_store::Error::Invalid(_)) => Ok(None),
            Err(e) => Err(e.into()),
        }
    }

    pub fn log_recipe(
        &self,
        day: String,
        meal_id: i64,
        recipe_id: i64,
        grams: f64,
        serving_label: Option<String>,
        serving_count: Option<f64>,
    ) -> Result<LogEntryView, CoreError> {
        let store = self.store();
        let id = store.log_recipe(
            parse_day(&day)?,
            meal_id,
            recipe_id,
            grams,
            serving_arg(&serving_label, serving_count),
        )?;
        Ok(entry_view(store.entry(id)?))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tests::temp_core;
    use crate::{FoodInput, Prep};

    fn food(core: &Core, name: &str, kcal: f64, p: f64, c: f64, f: f64) -> i64 {
        core.create_food(FoodInput {
            name: name.into(),
            brand: None,
            barcode: None,
            prep: Some(Prep::Raw),
            values_per_grams: 100.0,
            nutrients: NutrientValues {
                kcal,
                protein: p,
                carbs: c,
                fat: f,
                fiber: None,
                sugar: None,
                sat_fat: None,
                salt: None,
            },
            servings: vec![],
        })
        .unwrap()
    }

    #[test]
    fn build_preview_log_by_portion() {
        let (core, _dir) = temp_core("recipes");
        let rice = food(&core, "Rice", 360.0, 7.0, 79.0, 1.0);
        let oil = food(&core, "Oil", 900.0, 0.0, 0.0, 100.0);
        let input = RecipeInput {
            name: " Rizs ".into(),
            ingredients: vec![
                IngredientInput {
                    food_id: rice,
                    grams: 200.0,
                },
                IngredientInput {
                    food_id: oil,
                    grams: 10.0,
                },
            ],
            cooked_grams: Some(600.0),
            portions: Some(3),
        };
        let p = core.preview_recipe(input.clone()).unwrap().unwrap();
        assert_eq!(p.total.kcal, 810.0);
        assert_eq!(p.ingredients_grams, 210.0);
        assert_eq!(p.final_grams, 600.0);
        assert_eq!(p.portion_grams, Some(200.0));
        assert!((p.per_portion.unwrap().kcal - 270.0).abs() < 1e-9);
        assert!(
            core.preview_recipe(RecipeInput {
                ingredients: vec![],
                ..input.clone()
            })
            .unwrap()
            .is_none()
        );

        let id = core.create_recipe(input).unwrap();
        let r = core.recipe(id).unwrap();
        assert_eq!(r.name, "Rizs");
        assert_eq!(r.ingredients[0].food.name, "Rice");
        assert_eq!(r.ingredients[0].nutrients.kcal, 720.0);
        assert_eq!(
            r.servings,
            vec![ServingView {
                label: "portion".into(),
                grams: 200.0
            }]
        );

        let meal = core.meals().unwrap()[0].id;
        let e = core
            .log_recipe(
                "2026-12-06".into(),
                meal,
                id,
                300.0,
                Some("portion".into()),
                Some(1.5),
            )
            .unwrap();
        assert_eq!(e.recipe_id, Some(id));
        assert!((e.nutrients.kcal - 405.0).abs() < 1e-9);
        assert_eq!(core.search_recipes("rizs".into()).unwrap().len(), 1);
        assert!(matches!(core.delete_food(oil), Err(CoreError::InUse)));
    }
}
