//! Meals: the four built-in ones (translated by the UI) plus any the user adds.

use ct_domain::model::{Meal, MealKind};
use rusqlite::{Row, params};

use crate::{Error, Result, Store, code_from_sql};

fn from_row(r: &Row) -> rusqlite::Result<Meal> {
    let kind: Option<String> = r.get(1)?;
    Ok(Meal {
        id: r.get(0)?,
        kind: kind
            .map(|k| code_from_sql(1, &k, MealKind::from_code))
            .transpose()?,
        custom_name: r.get(2)?,
        position: r.get(3)?,
        archived: r.get(4)?,
    })
}

impl Store {
    /// Active meals in display order.
    pub fn meals(&self) -> Result<Vec<Meal>> {
        let mut stmt = self.conn.prepare(
            "SELECT id, kind, custom_name, position, archived FROM meals WHERE archived = 0 ORDER BY position, id",
        )?;
        let rows = stmt.query_map([], from_row)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// All meals including archived ones, in display order (for showing past days).
    pub fn all_meals(&self) -> Result<Vec<Meal>> {
        let mut stmt = self
            .conn
            .prepare("SELECT id, kind, custom_name, position, archived FROM meals ORDER BY position, id")?;
        let rows = stmt.query_map([], from_row)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Adds a user meal at the end.
    pub fn add_meal(&self, name: &str) -> Result<i64> {
        if name.trim().is_empty() {
            return Err(Error::Invalid("name"));
        }
        self.conn.execute(
            "INSERT INTO meals (custom_name, position)
             VALUES (?1, (SELECT coalesce(max(position), -1) + 1 FROM meals))",
            [name.trim()],
        )?;
        Ok(self.conn.last_insert_rowid())
    }

    /// Renames a meal. `None` goes back to the built-in (translated) name; only built-in meals allow it.
    pub fn rename_meal(&self, id: i64, name: Option<&str>) -> Result<()> {
        let name = name.map(str::trim).filter(|n| !n.is_empty());
        let changed = self.conn.execute(
            "UPDATE meals SET custom_name = ?2 WHERE id = ?1 AND (?2 IS NOT NULL OR kind IS NOT NULL)",
            params![id, name],
        )?;
        if changed == 0 {
            return Err(if name.is_none() {
                Error::Invalid("name")
            } else {
                Error::NotFound
            });
        }
        Ok(())
    }

    /// Sets the display order: `ids` in the order they should appear.
    pub fn reorder_meals(&self, ids: &[i64]) -> Result<()> {
        let tx = self.conn.unchecked_transaction()?;
        for (pos, id) in ids.iter().enumerate() {
            tx.execute(
                "UPDATE meals SET position = ?2 WHERE id = ?1",
                params![id, pos as i64],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    /// Hides a meal. Its past log entries stay (they still show in history).
    /// The last visible meal can't be hidden (`Invalid("last_meal")`).
    pub fn archive_meal(&self, id: i64) -> Result<()> {
        let active: i64 = self.conn.query_row(
            "SELECT count(*) FROM meals WHERE archived = 0 AND id != ?1",
            [id],
            |r| r.get(0),
        )?;
        if active == 0 {
            return Err(Error::Invalid("last_meal"));
        }
        if self
            .conn
            .execute("UPDATE meals SET archived = 1 WHERE id = ?1", [id])?
            == 0
        {
            return Err(Error::NotFound);
        }
        Ok(())
    }

    /// Shows a hidden meal again, at the end of the list.
    pub fn unarchive_meal(&self, id: i64) -> Result<()> {
        let changed = self.conn.execute(
            "UPDATE meals SET archived = 0, position = (SELECT coalesce(max(position), -1) + 1 FROM meals)
             WHERE id = ?1",
            [id],
        )?;
        if changed == 0 {
            return Err(Error::NotFound);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn last_meal_stays_and_unarchive_appends() {
        let s = Store::open_in_memory().unwrap();
        let ids: Vec<i64> = s.meals().unwrap().iter().map(|m| m.id).collect();
        for id in &ids[..3] {
            s.archive_meal(*id).unwrap();
        }
        assert!(matches!(s.archive_meal(ids[3]), Err(Error::Invalid("last_meal"))));
        s.unarchive_meal(ids[0]).unwrap();
        let visible: Vec<i64> = s.meals().unwrap().iter().map(|m| m.id).collect();
        assert_eq!(visible, vec![ids[3], ids[0]]);
    }

    #[test]
    fn defaults_are_the_four_built_in_meals() {
        let s = Store::open_in_memory().unwrap();
        let kinds: Vec<_> = s.meals().unwrap().iter().map(|m| m.kind).collect();
        assert_eq!(
            kinds,
            vec![
                Some(MealKind::Breakfast),
                Some(MealKind::Lunch),
                Some(MealKind::Dinner),
                Some(MealKind::Snacks)
            ]
        );
    }

    #[test]
    fn add_rename_reorder_archive() {
        let s = Store::open_in_memory().unwrap();
        let pre = s.add_meal("Pre-workout").unwrap();
        let meals = s.meals().unwrap();
        assert_eq!(meals.last().unwrap().custom_name.as_deref(), Some("Pre-workout"));

        let breakfast = meals[0].id;
        s.rename_meal(breakfast, Some("Reggeli")).unwrap();
        assert_eq!(s.meals().unwrap()[0].custom_name.as_deref(), Some("Reggeli"));
        s.rename_meal(breakfast, None).unwrap();
        assert_eq!(s.meals().unwrap()[0].custom_name, None);
        // A user meal has no built-in name to fall back to.
        assert!(matches!(s.rename_meal(pre, None), Err(Error::Invalid("name"))));

        s.reorder_meals(&[pre, breakfast]).unwrap();
        assert_eq!(s.meals().unwrap()[0].id, pre);

        s.archive_meal(pre).unwrap();
        assert_eq!(s.meals().unwrap().len(), 4);
        let all = s.all_meals().unwrap();
        assert_eq!(all.len(), 5);
        assert!(all.iter().find(|m| m.id == pre).unwrap().archived);
    }
}
