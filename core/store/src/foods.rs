//! Foods and their named servings.

use ct_domain::Nutrients;
use ct_domain::model::{Food, FoodData, FoodSource, PrepState, Serving};
use rusqlite::{OptionalExtension, Row, params};

use crate::{Error, Result, Store, code_from_sql};

/// Reads 8 nutrient columns starting at `i` (kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt).
pub(crate) fn nutrients_from_row(r: &Row, i: usize) -> rusqlite::Result<Nutrients> {
    Ok(Nutrients {
        kcal: r.get(i)?,
        protein: r.get(i + 1)?,
        carbs: r.get(i + 2)?,
        fat: r.get(i + 3)?,
        fiber: r.get(i + 4)?,
        sugar: r.get(i + 5)?,
        sat_fat: r.get(i + 6)?,
        salt: r.get(i + 7)?,
    })
}

pub(crate) fn validate_nutrients(n: &Nutrients) -> Result<()> {
    let required = [n.kcal, n.protein, n.carbs, n.fat];
    let optional = [n.fiber, n.sugar, n.sat_fat, n.salt];
    let bad = |v: &f64| !(v.is_finite() && *v >= 0.0);
    if required.iter().any(bad) || optional.iter().flatten().any(bad) {
        return Err(Error::Invalid("nutrients"));
    }
    Ok(())
}

fn validate(f: &FoodData) -> Result<()> {
    if f.name.trim().is_empty() {
        return Err(Error::Invalid("name"));
    }
    validate_nutrients(&f.per_100g)?;
    if f.servings
        .iter()
        .any(|s| s.label.trim().is_empty() || !(s.grams.is_finite() && s.grams > 0.0))
    {
        return Err(Error::Invalid("serving"));
    }
    Ok(())
}

const COLS: &str = "id, name, brand, barcode, source, source_id, \
    kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt, \
    prep_state, verified, favorite, created_at, updated_at";

fn from_row(r: &Row) -> rusqlite::Result<Food> {
    let prep: Option<String> = r.get(14)?;
    Ok(Food {
        id: r.get(0)?,
        data: FoodData {
            name: r.get(1)?,
            brand: r.get(2)?,
            barcode: r.get(3)?,
            source: code_from_sql(4, &r.get::<_, String>(4)?, FoodSource::from_code)?,
            source_id: r.get(5)?,
            per_100g: nutrients_from_row(r, 6)?,
            prep_state: prep
                .map(|p| code_from_sql(14, &p, PrepState::from_code))
                .transpose()?,
            servings: Vec::new(), // filled in by load_servings
            verified: r.get(15)?,
        },
        favorite: r.get(16)?,
        created_at: r.get(17)?,
        updated_at: r.get(18)?,
    })
}

impl Store {
    /// Saves a new food with its servings. Fails if another food has the same barcode.
    pub fn create_food(&self, f: &FoodData) -> Result<i64> {
        validate(f)?;
        let tx = self.conn.unchecked_transaction()?;
        let n = &f.per_100g;
        tx.execute(
            "INSERT INTO foods (name, brand, barcode, source, source_id,
                kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt, prep_state, verified)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15)",
            params![
                f.name.trim(),
                f.brand,
                f.barcode,
                f.source.code(),
                f.source_id,
                n.kcal,
                n.protein,
                n.carbs,
                n.fat,
                n.fiber,
                n.sugar,
                n.sat_fat,
                n.salt,
                f.prep_state.map(PrepState::code),
                f.verified
            ],
        )?;
        let id = tx.last_insert_rowid();
        insert_servings(&tx, id, &f.servings)?;
        tx.commit()?;
        Ok(id)
    }

    /// Replaces a food's data and servings. Past log entries keep their snapshots.
    pub fn update_food(&self, id: i64, f: &FoodData) -> Result<()> {
        validate(f)?;
        let tx = self.conn.unchecked_transaction()?;
        let n = &f.per_100g;
        let changed = tx.execute(
            "UPDATE foods SET name = ?2, brand = ?3, barcode = ?4, source = ?5, source_id = ?6,
                kcal = ?7, protein = ?8, carbs = ?9, fat = ?10, fiber = ?11, sugar = ?12,
                sat_fat = ?13, salt = ?14, prep_state = ?15, verified = ?16,
                updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
             WHERE id = ?1",
            params![
                id,
                f.name.trim(),
                f.brand,
                f.barcode,
                f.source.code(),
                f.source_id,
                n.kcal,
                n.protein,
                n.carbs,
                n.fat,
                n.fiber,
                n.sugar,
                n.sat_fat,
                n.salt,
                f.prep_state.map(PrepState::code),
                f.verified
            ],
        )?;
        if changed == 0 {
            return Err(Error::NotFound);
        }
        tx.execute("DELETE FROM servings WHERE food_id = ?1", [id])?;
        insert_servings(&tx, id, &f.servings)?;
        tx.commit()?;
        Ok(())
    }

    pub fn food(&self, id: i64) -> Result<Food> {
        let mut food =
            self.conn
                .query_row(&format!("SELECT {COLS} FROM foods WHERE id = ?1"), [id], from_row)?;
        food.data.servings = self.servings(id)?;
        Ok(food)
    }

    pub fn food_by_barcode(&self, barcode: &str) -> Result<Option<Food>> {
        let found = self
            .conn
            .query_row(
                &format!("SELECT {COLS} FROM foods WHERE barcode = ?1"),
                [barcode],
                from_row,
            )
            .optional()?;
        match found {
            Some(mut food) => {
                food.data.servings = self.servings(food.id)?;
                Ok(Some(food))
            }
            None => Ok(None),
        }
    }

    pub fn set_favorite(&self, id: i64, favorite: bool) -> Result<()> {
        if self.conn.execute(
            "UPDATE foods SET favorite = ?2 WHERE id = ?1",
            params![id, favorite],
        )? == 0
        {
            return Err(Error::NotFound);
        }
        Ok(())
    }

    /// Deletes a food. Log entries keep their snapshot and lose the link. Fails if a recipe uses it.
    pub fn delete_food(&self, id: i64) -> Result<()> {
        if self.conn.execute("DELETE FROM foods WHERE id = ?1", [id])? == 0 {
            return Err(Error::NotFound);
        }
        Ok(())
    }

    fn servings(&self, food_id: i64) -> Result<Vec<Serving>> {
        let mut stmt = self
            .conn
            .prepare("SELECT label, grams FROM servings WHERE food_id = ?1 ORDER BY position, id")?;
        let rows = stmt.query_map([food_id], |r| {
            Ok(Serving {
                label: r.get(0)?,
                grams: r.get(1)?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }
}

/// A food the user logged recently, with the amount used last time (for one-tap re-logging).
#[derive(Debug, Clone, PartialEq)]
pub struct RecentFood {
    pub food: Food,
    pub last_grams: f64,
    pub last_serving: Option<(String, f64)>,
}

impl Store {
    /// Foods whose name or brand contains every word of `query` (case- and accent-insensitive).
    /// Favorites first, then by name. An empty query returns all foods.
    ///
    /// M3: a simple scan, fine for a few thousand personal foods. M4 replaces it with an index.
    pub fn search_foods(&self, query: &str, limit: usize) -> Result<Vec<Food>> {
        let q = ct_domain::text::fold(query);
        let mut stmt = self.conn.prepare(&format!("SELECT {COLS} FROM foods"))?;
        let rows = stmt.query_map([], from_row)?;
        let mut hits: Vec<(String, Food)> = Vec::new();
        for food in rows {
            let food = food?;
            let text = ct_domain::text::fold(&format!(
                "{} {}",
                food.data.name,
                food.data.brand.as_deref().unwrap_or("")
            ));
            if ct_domain::text::matches_all_words(&text, &q) {
                hits.push((ct_domain::text::fold(&food.data.name), food));
            }
        }
        hits.sort_by(|(an, a), (bn, b)| b.favorite.cmp(&a.favorite).then_with(|| an.cmp(bn)));
        hits.truncate(limit);
        hits.into_iter()
            .map(|(_, mut f)| {
                f.data.servings = self.servings(f.id)?;
                Ok(f)
            })
            .collect()
    }

    pub fn favorite_foods(&self) -> Result<Vec<Food>> {
        let ids: Vec<i64> = {
            let mut stmt = self
                .conn
                .prepare("SELECT id FROM foods WHERE favorite = 1 ORDER BY name")?;
            stmt.query_map([], |r| r.get(0))?
                .collect::<rusqlite::Result<_>>()?
        };
        ids.into_iter().map(|id| self.food(id)).collect()
    }

    /// Most recently logged foods (newest first), each with the amount from its latest entry.
    pub fn recent_foods(&self, limit: usize) -> Result<Vec<RecentFood>> {
        // SQLite returns the other columns from the row that has max(id).
        let mut stmt = self.conn.prepare(
            "SELECT food_id, grams, serving_label, serving_count, max(id) AS last
             FROM log_entries WHERE kind = 'food' AND food_id IS NOT NULL
             GROUP BY food_id ORDER BY last DESC LIMIT ?1",
        )?;
        let rows: Vec<(i64, f64, Option<String>, Option<f64>)> = stmt
            .query_map([limit as i64], |r| {
                Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))
            })?
            .collect::<rusqlite::Result<_>>()?;
        rows.into_iter()
            .map(|(id, grams, label, count)| {
                Ok(RecentFood {
                    food: self.food(id)?,
                    last_grams: grams,
                    last_serving: label.zip(count),
                })
            })
            .collect()
    }
}

fn insert_servings(conn: &rusqlite::Connection, food_id: i64, servings: &[Serving]) -> Result<()> {
    let mut stmt =
        conn.prepare("INSERT INTO servings (food_id, label, grams, position) VALUES (?1, ?2, ?3, ?4)")?;
    for (i, s) in servings.iter().enumerate() {
        stmt.execute(params![food_id, s.label.trim(), s.grams, i as i64])?;
    }
    Ok(())
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    pub(crate) fn bread() -> FoodData {
        FoodData {
            name: "Rozskenyér".into(),
            brand: Some("Pékség".into()),
            barcode: Some("5991234567890".into()),
            source: FoodSource::User,
            source_id: None,
            per_100g: Nutrients {
                kcal: 230.0,
                protein: 8.0,
                carbs: 42.0,
                fat: 2.0,
                fiber: Some(7.0),
                sugar: Some(3.0),
                sat_fat: None,
                salt: Some(1.1),
            },
            prep_state: None,
            servings: vec![Serving {
                label: "1 slice".into(),
                grams: 30.0,
            }],
            verified: false,
        }
    }

    #[test]
    fn create_and_read_back() {
        let s = Store::open_in_memory().unwrap();
        let id = s.create_food(&bread()).unwrap();
        let f = s.food(id).unwrap();
        assert_eq!(f.data, bread());
        assert!(!f.favorite);
        assert_eq!(s.food_by_barcode("5991234567890").unwrap().unwrap().id, id);
        assert_eq!(s.food_by_barcode("000").unwrap(), None);
    }

    #[test]
    fn barcode_is_unique() {
        let s = Store::open_in_memory().unwrap();
        s.create_food(&bread()).unwrap();
        assert!(matches!(s.create_food(&bread()), Err(Error::Sqlite(_))));
        let mut no_code = bread();
        no_code.barcode = None;
        s.create_food(&no_code).unwrap();
        s.create_food(&no_code).unwrap(); // many foods may have no barcode
    }

    #[test]
    fn update_replaces_servings() {
        let s = Store::open_in_memory().unwrap();
        let id = s.create_food(&bread()).unwrap();
        let mut f = bread();
        f.per_100g.kcal = 240.0;
        f.prep_state = Some(PrepState::Cooked);
        f.servings = vec![
            Serving {
                label: "1 roll".into(),
                grams: 60.0,
            },
            Serving {
                label: "½".into(),
                grams: 30.0,
            },
        ];
        s.update_food(id, &f).unwrap();
        assert_eq!(s.food(id).unwrap().data, f);
        assert!(matches!(s.update_food(999, &f), Err(Error::NotFound)));
    }

    #[test]
    fn validation() {
        let s = Store::open_in_memory().unwrap();
        let mut f = bread();
        f.name = "  ".into();
        assert!(matches!(s.create_food(&f), Err(Error::Invalid("name"))));
        let mut f = bread();
        f.per_100g.fat = -1.0;
        assert!(matches!(s.create_food(&f), Err(Error::Invalid("nutrients"))));
        let mut f = bread();
        f.servings[0].grams = 0.0;
        assert!(matches!(s.create_food(&f), Err(Error::Invalid("serving"))));
    }

    #[test]
    fn search_is_accent_insensitive_and_favorites_first() {
        let s = Store::open_in_memory().unwrap();
        let rye = s.create_food(&bread()).unwrap();
        let mut milk = bread();
        milk.name = "Tej 2,8%".into();
        milk.brand = Some("Mizo".into());
        milk.barcode = None;
        let milk = s.create_food(&milk).unwrap();
        let mut toast = bread();
        toast.name = "Toast kenyér".into();
        toast.barcode = None;
        let toast = s.create_food(&toast).unwrap();

        let ids = |q: &str| {
            s.search_foods(q, 10)
                .unwrap()
                .iter()
                .map(|f| f.id)
                .collect::<Vec<_>>()
        };
        assert_eq!(ids("kenyer"), vec![rye, toast]);
        assert_eq!(ids("KENYÉR toast"), vec![toast]);
        assert_eq!(ids("mizo"), vec![milk]); // brand matches too
        assert_eq!(ids("pizza"), Vec::<i64>::new());
        s.set_favorite(toast, true).unwrap();
        assert_eq!(ids("kenyer"), vec![toast, rye]);
        assert_eq!(ids("").len(), 3);
        assert_eq!(s.search_foods("", 2).unwrap().len(), 2);
        assert_eq!(
            s.favorite_foods()
                .unwrap()
                .iter()
                .map(|f| f.id)
                .collect::<Vec<_>>(),
            vec![toast]
        );
        // Servings are loaded for results.
        assert_eq!(s.search_foods("rozs", 1).unwrap()[0].data.servings.len(), 1);
    }

    #[test]
    fn recents_are_newest_first_with_last_amount() {
        let s = Store::open_in_memory().unwrap();
        let rye = s.create_food(&bread()).unwrap();
        let mut other = bread();
        other.barcode = None;
        other.name = "Alma".into();
        let apple = s.create_food(&other).unwrap();
        let meal = s.meals().unwrap()[0].id;
        let day = ct_domain::Day(100);
        s.log_food(day, meal, rye, 30.0, Some(("1 slice", 1.0))).unwrap();
        s.log_food(day, meal, apple, 150.0, None).unwrap();
        s.log_food(day, meal, rye, 60.0, Some(("1 slice", 2.0))).unwrap();
        let r = s.recent_foods(10).unwrap();
        assert_eq!(r.iter().map(|x| x.food.id).collect::<Vec<_>>(), vec![rye, apple]);
        assert_eq!(r[0].last_grams, 60.0);
        assert_eq!(r[0].last_serving, Some(("1 slice".to_string(), 2.0)));
        assert_eq!(r[1].last_serving, None);
        assert_eq!(s.recent_foods(1).unwrap().len(), 1);
    }

    #[test]
    fn favorite_and_delete() {
        let s = Store::open_in_memory().unwrap();
        let id = s.create_food(&bread()).unwrap();
        s.set_favorite(id, true).unwrap();
        assert!(s.food(id).unwrap().favorite);
        s.delete_food(id).unwrap();
        assert!(matches!(s.food(id), Err(Error::NotFound)));
        assert!(matches!(s.delete_food(id), Err(Error::NotFound)));
    }
}
