//! Extra names for foods (translations, the user's own names) and bulk import of source databases.

use ct_domain::model::{FoodData, PrepState};
use rusqlite::{OptionalExtension, params};

use crate::{Error, Result, Store, foods::insert_servings, foods::validate_food};

/// One extra name of a food.
#[derive(Debug, Clone, PartialEq)]
pub struct FoodAlias {
    pub lang: String,
    pub name: String,
    /// true = the user's own name (one per language); false = bundled with the food database.
    pub user: bool,
}

/// What the search index needs to know about one food.
#[derive(Debug, Clone, PartialEq)]
pub struct SearchRow {
    pub id: i64,
    pub name: String,
    pub brand: Option<String>,
    pub aliases: Vec<String>,
    pub favorite: bool,
    pub user_food: bool,
    /// How many times the food was logged.
    pub uses: u32,
}

impl Store {
    pub fn aliases(&self, food_id: i64) -> Result<Vec<FoodAlias>> {
        let mut stmt = self
            .conn
            .prepare("SELECT lang, name, user FROM food_aliases WHERE food_id = ?1 ORDER BY user DESC, id")?;
        let rows = stmt.query_map([food_id], |r| {
            Ok(FoodAlias {
                lang: r.get(0)?,
                name: r.get(1)?,
                user: r.get(2)?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// The name to show in `lang`: the user's own name, else the first bundled one.
    pub fn local_name(&self, food_id: i64, lang: &str) -> Result<Option<String>> {
        Ok(self
            .conn
            .prepare_cached(
                "SELECT name FROM food_aliases WHERE food_id = ?1 AND lang = ?2
                 ORDER BY user DESC, id LIMIT 1",
            )?
            .query_row(params![food_id, lang], |r| r.get(0))
            .optional()?)
    }

    /// Sets (or with `None`, removes) the user's own name for a food in `lang`.
    pub fn set_user_alias(&self, food_id: i64, lang: &str, name: Option<&str>) -> Result<()> {
        let exists: bool =
            self.conn
                .query_row("SELECT count(*) FROM foods WHERE id = ?1", [food_id], |r| {
                    r.get(0)
                })?;
        if !exists {
            return Err(Error::NotFound);
        }
        self.conn.execute(
            "DELETE FROM food_aliases WHERE food_id = ?1 AND lang = ?2 AND user = 1",
            params![food_id, lang],
        )?;
        if let Some(name) = name.map(str::trim).filter(|n| !n.is_empty()) {
            self.conn.execute(
                "INSERT INTO food_aliases (food_id, lang, name, user) VALUES (?1, ?2, ?3, 1)",
                params![food_id, lang, name],
            )?;
        }
        Ok(())
    }

    /// Inserts or updates a food from a source database, matched by (source, source_id).
    /// Keeps the food's id, favorite flag and the user's own names; replaces nutrients, servings and
    /// bundled aliases. Call inside [`Store::in_transaction`] when importing many foods.
    pub fn upsert_source_food(&self, f: &FoodData, aliases: &[(String, String)]) -> Result<i64> {
        validate_food(f)?;
        let source_id = f.source_id.as_deref().ok_or(Error::Invalid("source_id"))?;
        let n = &f.per_100g;
        let id: i64 = self.conn.query_row(
            "INSERT INTO foods (name, brand, barcode, source, source_id,
                kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt, prep_state, verified)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15)
             ON CONFLICT (source, source_id) WHERE source_id IS NOT NULL DO UPDATE SET
                name = excluded.name, brand = excluded.brand, kcal = excluded.kcal,
                protein = excluded.protein, carbs = excluded.carbs, fat = excluded.fat,
                fiber = excluded.fiber, sugar = excluded.sugar, sat_fat = excluded.sat_fat,
                salt = excluded.salt, prep_state = excluded.prep_state, verified = excluded.verified,
                updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
             RETURNING id",
            params![
                f.name.trim(),
                f.brand,
                f.barcode,
                f.source.code(),
                source_id,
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
            |r| r.get(0),
        )?;
        self.conn
            .execute("DELETE FROM servings WHERE food_id = ?1", [id])?;
        insert_servings(&self.conn, id, &f.servings)?;
        self.conn
            .execute("DELETE FROM food_aliases WHERE food_id = ?1 AND user = 0", [id])?;
        let mut stmt = self
            .conn
            .prepare_cached("INSERT INTO food_aliases (food_id, lang, name, user) VALUES (?1, ?2, ?3, 0)")?;
        for (lang, name) in aliases {
            if !name.trim().is_empty() {
                stmt.execute(params![id, lang, name.trim()])?;
            }
        }
        Ok(id)
    }

    /// Search data for all foods (`id = None`) or one food.
    pub fn search_rows(&self, id: Option<i64>) -> Result<Vec<SearchRow>> {
        let filter = if id.is_some() {
            "WHERE f.id = ?1"
        } else {
            "WHERE ?1 IS NULL"
        };
        let mut rows: Vec<SearchRow> = {
            let mut stmt = self.conn.prepare(&format!(
                "SELECT f.id, f.name, f.brand, f.favorite, f.source = 'user',
                    (SELECT count(*) FROM log_entries l WHERE l.food_id = f.id)
                 FROM foods f {filter} ORDER BY f.id"
            ))?;
            stmt.query_map([id], |r| {
                Ok(SearchRow {
                    id: r.get(0)?,
                    name: r.get(1)?,
                    brand: r.get(2)?,
                    aliases: Vec::new(),
                    favorite: r.get(3)?,
                    user_food: r.get(4)?,
                    uses: r.get(5)?,
                })
            })?
            .collect::<rusqlite::Result<_>>()?
        };
        let alias_filter = if id.is_some() {
            "WHERE food_id = ?1"
        } else {
            "WHERE ?1 IS NULL"
        };
        let mut stmt = self.conn.prepare(&format!(
            "SELECT food_id, name FROM food_aliases {alias_filter} ORDER BY food_id, user DESC, id"
        ))?;
        let aliases = stmt.query_map([id], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))?;
        // Both lists are sorted by food id, so one pass matches them up.
        let mut i = 0;
        for alias in aliases {
            let (food_id, name) = alias?;
            while i < rows.len() && rows[i].id < food_id {
                i += 1;
            }
            if i < rows.len() && rows[i].id == food_id {
                rows[i].aliases.push(name);
            }
        }
        Ok(rows)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::foods::tests::bread;
    use ct_domain::model::FoodSource;

    fn usda(id: &str, name: &str) -> FoodData {
        FoodData {
            name: name.into(),
            source: FoodSource::Usda,
            source_id: Some(id.into()),
            barcode: None,
            ..bread()
        }
    }

    #[test]
    fn upsert_keeps_id_favorite_and_user_names() {
        let s = Store::open_in_memory().unwrap();
        let hu = |n: &str| vec![("hu".to_string(), n.to_string())];
        let id = s
            .upsert_source_food(&usda("1", "Bread, rye"), &hu("rozskenyér"))
            .unwrap();
        s.set_favorite(id, true).unwrap();
        s.set_user_alias(id, "hu", Some("Rozsi")).unwrap();
        assert_eq!(s.local_name(id, "hu").unwrap().as_deref(), Some("Rozsi"));

        let mut changed = usda("1", "Bread, rye (new)");
        changed.per_100g.kcal = 250.0;
        let again = s
            .in_transaction(|s| s.upsert_source_food(&changed, &hu("rozskenyér 2")))
            .unwrap();
        assert_eq!(again, id);
        let f = s.food(id).unwrap();
        assert_eq!(f.data.name, "Bread, rye (new)");
        assert_eq!(f.data.per_100g.kcal, 250.0);
        assert!(f.favorite);
        let names: Vec<_> = s
            .aliases(id)
            .unwrap()
            .into_iter()
            .map(|a| (a.name, a.user))
            .collect();
        assert_eq!(
            names,
            vec![("Rozsi".into(), true), ("rozskenyér 2".into(), false)]
        );

        s.set_user_alias(id, "hu", None).unwrap();
        assert_eq!(s.local_name(id, "hu").unwrap().as_deref(), Some("rozskenyér 2"));
        assert_eq!(s.local_name(id, "de").unwrap(), None);
        assert!(matches!(
            s.set_user_alias(999, "hu", Some("x")),
            Err(Error::NotFound)
        ));
    }

    #[test]
    fn search_rows_collect_aliases_and_uses() {
        let s = Store::open_in_memory().unwrap();
        let a = s.create_food(&bread()).unwrap();
        let b = s
            .upsert_source_food(
                &usda("2", "Milk"),
                &[("hu".into(), "tej".into()), ("hu".into(), "tehéntej".into())],
            )
            .unwrap();
        let day = ct_domain::Day::parse_iso("2026-12-06").unwrap();
        s.log_food(day, 1, b, 200.0, None).unwrap();
        s.log_food(day, 1, b, 100.0, None).unwrap();
        let rows = s.search_rows(None).unwrap();
        assert_eq!(rows.len(), 2);
        assert_eq!((rows[0].id, rows[0].user_food, rows[0].uses), (a, true, 0));
        assert_eq!((rows[1].id, rows[1].user_food, rows[1].uses), (b, false, 2));
        assert_eq!(rows[1].aliases, vec!["tej", "tehéntej"]);
        assert_eq!(s.search_rows(Some(b)).unwrap(), vec![rows[1].clone()]);
    }
}
