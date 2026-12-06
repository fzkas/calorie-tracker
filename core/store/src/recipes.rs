//! Recipes: a list of ingredient foods with raw weights, plus the cooked weight and portion count.
//! Nutrition is computed from the ingredients' current values (`ct_domain::recipe`); log entries keep
//! their own snapshot, so editing a recipe never changes past days.

use ct_domain::model::{LogSource, Recipe, RecipeData, RecipeIngredient};
use ct_domain::recipe::{Ingredient, RecipeNutrition, recipe_nutrition};
use ct_domain::{Day, text};
use rusqlite::params;

use crate::{Error, Result, Store};

fn validate(r: &RecipeData) -> Result<()> {
    if r.name.trim().is_empty() {
        return Err(Error::Invalid("name"));
    }
    if r.ingredients.is_empty() {
        return Err(Error::Invalid("ingredients"));
    }
    if r.ingredients
        .iter()
        .any(|i| !(i.grams.is_finite() && i.grams > 0.0))
    {
        return Err(Error::Invalid("ingredient_grams"));
    }
    if r.cooked_grams.is_some_and(|g| !(g.is_finite() && g > 0.0)) {
        return Err(Error::Invalid("cooked_grams"));
    }
    if r.portions == Some(0) {
        return Err(Error::Invalid("portions"));
    }
    Ok(())
}

impl Store {
    pub fn create_recipe(&self, r: &RecipeData) -> Result<i64> {
        validate(r)?;
        self.in_transaction(|s| {
            s.conn.execute(
                "INSERT INTO recipes (name, total_cooked_grams, portions) VALUES (?1, ?2, ?3)",
                params![r.name.trim(), r.cooked_grams, r.portions],
            )?;
            let id = s.conn.last_insert_rowid();
            s.insert_ingredients(id, &r.ingredients)?;
            Ok(id)
        })
    }

    pub fn update_recipe(&self, id: i64, r: &RecipeData) -> Result<()> {
        validate(r)?;
        self.in_transaction(|s| {
            let changed = s.conn.execute(
                "UPDATE recipes SET name = ?2, total_cooked_grams = ?3, portions = ?4,
                    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now') WHERE id = ?1",
                params![id, r.name.trim(), r.cooked_grams, r.portions],
            )?;
            if changed == 0 {
                return Err(Error::NotFound);
            }
            s.conn
                .execute("DELETE FROM recipe_ingredients WHERE recipe_id = ?1", [id])?;
            s.insert_ingredients(id, &r.ingredients)
        })
    }

    fn insert_ingredients(&self, recipe_id: i64, ingredients: &[RecipeIngredient]) -> Result<()> {
        let mut stmt = self.conn.prepare(
            "INSERT INTO recipe_ingredients (recipe_id, position, food_id, grams) VALUES (?1, ?2, ?3, ?4)",
        )?;
        for (i, ing) in ingredients.iter().enumerate() {
            stmt.execute(params![recipe_id, i as i64, ing.food_id, ing.grams])
                .map_err(|e| match e {
                    // The food doesn't exist.
                    rusqlite::Error::SqliteFailure(f, _)
                        if f.code == rusqlite::ErrorCode::ConstraintViolation =>
                    {
                        Error::NotFound
                    }
                    e => e.into(),
                })?;
        }
        Ok(())
    }

    pub fn recipe(&self, id: i64) -> Result<Recipe> {
        let (name, cooked_grams, portions) = self.conn.query_row(
            "SELECT name, total_cooked_grams, portions FROM recipes WHERE id = ?1",
            [id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)),
        )?;
        let mut stmt = self.conn.prepare_cached(
            "SELECT food_id, grams FROM recipe_ingredients WHERE recipe_id = ?1 ORDER BY position",
        )?;
        let ingredients = stmt
            .query_map([id], |r| {
                Ok(RecipeIngredient {
                    food_id: r.get(0)?,
                    grams: r.get(1)?,
                })
            })?
            .collect::<rusqlite::Result<_>>()?;
        Ok(Recipe {
            id,
            data: RecipeData {
                name,
                ingredients,
                cooked_grams,
                portions,
            },
        })
    }

    /// All recipes, by name.
    pub fn recipes(&self) -> Result<Vec<Recipe>> {
        let ids: Vec<i64> = {
            let mut stmt = self
                .conn
                .prepare("SELECT id FROM recipes ORDER BY name COLLATE NOCASE")?;
            stmt.query_map([], |r| r.get(0))?
                .collect::<rusqlite::Result<_>>()?
        };
        ids.into_iter().map(|id| self.recipe(id)).collect()
    }

    /// Recipes whose name contains every word of `query` (case and accents ignored).
    pub fn search_recipes(&self, query: &str) -> Result<Vec<Recipe>> {
        let q = text::fold(query);
        if q.is_empty() {
            return Ok(Vec::new());
        }
        Ok(self
            .recipes()?
            .into_iter()
            .filter(|r| text::matches_all_words(&text::fold(&r.data.name), &q))
            .collect())
    }

    /// Deletes a recipe. Log entries keep their snapshot and lose the link.
    pub fn delete_recipe(&self, id: i64) -> Result<()> {
        if self.conn.execute("DELETE FROM recipes WHERE id = ?1", [id])? == 0 {
            return Err(Error::NotFound);
        }
        Ok(())
    }

    /// Nutrition of recipe data with the ingredients' current values.
    pub fn recipe_nutrition(&self, r: &RecipeData) -> Result<RecipeNutrition> {
        let ingredients = r
            .ingredients
            .iter()
            .map(|i| {
                Ok(Ingredient {
                    per_100g: self.food(i.food_id)?.data.per_100g,
                    grams: i.grams,
                })
            })
            .collect::<Result<Vec<_>>>()?;
        recipe_nutrition(&ingredients, r.cooked_grams).map_err(|_| Error::Invalid("recipe"))
    }

    /// Logs `grams` of the finished dish. The entry stores a snapshot computed now.
    pub fn log_recipe(
        &self,
        day: Day,
        meal_id: i64,
        recipe_id: i64,
        grams: f64,
        serving: Option<(&str, f64)>,
    ) -> Result<i64> {
        if !(grams.is_finite() && grams > 0.0) {
            return Err(Error::Invalid("grams"));
        }
        let recipe = self.recipe(recipe_id)?;
        let n = self.recipe_nutrition(&recipe.data)?;
        self.insert_entry(
            None,
            day,
            meal_id,
            LogSource::Recipe {
                recipe_id: Some(recipe_id),
            },
            &recipe.data.name,
            Some(grams),
            serving,
            &n.per_100g.for_grams(grams),
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::foods::tests::bread;
    use ct_domain::Nutrients;
    use ct_domain::model::FoodData;

    fn food(s: &Store, name: &str, kcal: f64, p: f64, c: f64, f: f64) -> i64 {
        s.create_food(&FoodData {
            name: name.into(),
            barcode: None,
            servings: vec![],
            per_100g: Nutrients {
                kcal,
                protein: p,
                carbs: c,
                fat: f,
                ..Nutrients::default()
            },
            ..bread()
        })
        .unwrap()
    }

    fn day() -> Day {
        Day::parse_iso("2026-12-06").unwrap()
    }

    #[test]
    fn create_compute_log_and_edit_without_changing_history() {
        let s = Store::open_in_memory().unwrap();
        let rice = food(&s, "Rice", 360.0, 7.0, 79.0, 1.0);
        let oil = food(&s, "Oil", 900.0, 0.0, 0.0, 100.0);
        let data = RecipeData {
            name: "Rizs".into(),
            ingredients: vec![
                RecipeIngredient {
                    food_id: rice,
                    grams: 200.0,
                },
                RecipeIngredient {
                    food_id: oil,
                    grams: 10.0,
                },
            ],
            cooked_grams: Some(600.0),
            portions: Some(3),
        };
        let id = s.create_recipe(&data).unwrap();
        assert_eq!(s.recipe(id).unwrap().data, data);

        let n = s.recipe_nutrition(&data).unwrap();
        assert_eq!(n.total.kcal, 720.0 + 90.0);
        assert_eq!(n.per_100g.kcal, 810.0 / 6.0);

        let e = s.log_recipe(day(), 1, id, 200.0, Some(("portion", 1.0))).unwrap();
        let entry = s.entry(e).unwrap();
        assert_eq!(entry.source, LogSource::Recipe { recipe_id: Some(id) });
        assert_eq!(entry.label, "Rizs");
        assert!((entry.nutrients.kcal - 270.0).abs() < 1e-9);

        // Editing the recipe doesn't touch the logged entry.
        let mut more_oil = data.clone();
        more_oil.ingredients[1].grams = 30.0;
        s.update_recipe(id, &more_oil).unwrap();
        assert!((s.entry(e).unwrap().nutrients.kcal - 270.0).abs() < 1e-9);

        // An ingredient can't be deleted while a recipe uses it.
        assert!(matches!(s.delete_food(oil), Err(Error::InUse)));
        s.delete_recipe(id).unwrap();
        s.delete_food(oil).unwrap();
        assert_eq!(s.entry(e).unwrap().source, LogSource::Recipe { recipe_id: None });
    }

    #[test]
    fn validation_and_search() {
        let s = Store::open_in_memory().unwrap();
        let rice = food(&s, "Rice", 360.0, 7.0, 79.0, 1.0);
        let ok = RecipeData {
            name: "Rakott krumpli".into(),
            ingredients: vec![RecipeIngredient {
                food_id: rice,
                grams: 100.0,
            }],
            cooked_grams: None,
            portions: None,
        };
        let bad = |f: fn(&mut RecipeData)| {
            let mut r = ok.clone();
            f(&mut r);
            s.create_recipe(&r).unwrap_err()
        };
        assert!(matches!(bad(|r| r.name = " ".into()), Error::Invalid("name")));
        assert!(matches!(
            bad(|r| r.ingredients.clear()),
            Error::Invalid("ingredients")
        ));
        assert!(matches!(
            bad(|r| r.ingredients[0].grams = 0.0),
            Error::Invalid("ingredient_grams")
        ));
        assert!(matches!(
            bad(|r| r.cooked_grams = Some(-1.0)),
            Error::Invalid("cooked_grams")
        ));
        assert!(matches!(
            bad(|r| r.portions = Some(0)),
            Error::Invalid("portions")
        ));
        assert!(matches!(bad(|r| r.ingredients[0].food_id = 999), Error::NotFound));
        assert!(matches!(s.update_recipe(42, &ok), Err(Error::NotFound)));

        let id = s.create_recipe(&ok).unwrap();
        assert_eq!(s.search_recipes("rakott").unwrap()[0].id, id);
        assert_eq!(s.search_recipes("KRUMPLI rak").unwrap().len(), 1);
        assert!(s.search_recipes("leves").unwrap().is_empty());
        assert!(s.search_recipes("").unwrap().is_empty());
        assert_eq!(s.recipes().unwrap().len(), 1);
    }
}
