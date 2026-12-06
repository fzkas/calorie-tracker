//! The food log. Every entry stores a snapshot of its nutrients, so editing or deleting a food
//! never changes past days.

use ct_domain::model::{LogEntry, LogSource};
use ct_domain::{Day, Nutrients};
use rusqlite::{Row, params};

use crate::foods::{nutrients_from_row, validate_nutrients};
use crate::{Error, Result, Store, code_from_sql, day_from_sql, day_to_sql};

const COLS: &str = "id, date, meal_id, kind, food_id, recipe_id, label, grams, serving_label, serving_count, \
    kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt, position";

fn from_row(r: &Row) -> rusqlite::Result<LogEntry> {
    let kind: String = r.get(3)?;
    let source = code_from_sql(3, &kind, |k| match k {
        "food" => Some(LogSource::Food { food_id: None }),
        "recipe" => Some(LogSource::Recipe { recipe_id: None }),
        "quick" => Some(LogSource::QuickAdd),
        _ => None,
    })?;
    let source = match source {
        LogSource::Food { .. } => LogSource::Food { food_id: r.get(4)? },
        LogSource::Recipe { .. } => LogSource::Recipe { recipe_id: r.get(5)? },
        LogSource::QuickAdd => LogSource::QuickAdd,
    };
    let serving_label: Option<String> = r.get(8)?;
    let serving_count: Option<f64> = r.get(9)?;
    Ok(LogEntry {
        id: r.get(0)?,
        day: day_from_sql(1, &r.get::<_, String>(1)?)?,
        meal_id: r.get(2)?,
        source,
        label: r.get(6)?,
        grams: r.get(7)?,
        serving: serving_label.zip(serving_count),
        nutrients: nutrients_from_row(r, 10)?,
        position: r.get(18)?,
    })
}

fn valid_grams(g: f64) -> Result<()> {
    if g.is_finite() && g > 0.0 {
        Ok(())
    } else {
        Err(Error::Invalid("grams"))
    }
}

impl Store {
    /// Logs `grams` of a food. `serving` records how it was entered, e.g. ("1 slice", 2.0).
    pub fn log_food(
        &self,
        day: Day,
        meal_id: i64,
        food_id: i64,
        grams: f64,
        serving: Option<(&str, f64)>,
    ) -> Result<i64> {
        self.log_food_as(day, meal_id, food_id, grams, serving, None)
    }

    /// Like [`Store::log_food`], with the entry's label given (e.g. the food's local name).
    pub fn log_food_as(
        &self,
        day: Day,
        meal_id: i64,
        food_id: i64,
        grams: f64,
        serving: Option<(&str, f64)>,
        label: Option<&str>,
    ) -> Result<i64> {
        valid_grams(grams)?;
        let food = self.food(food_id)?;
        let snapshot = food.data.per_100g.for_grams(grams);
        self.insert_entry(
            None,
            day,
            meal_id,
            LogSource::Food {
                food_id: Some(food_id),
            },
            label.unwrap_or(&food.data.name),
            Some(grams),
            serving,
            &snapshot,
        )
    }

    /// Logs raw kcal/macros without a food.
    pub fn log_quick(&self, day: Day, meal_id: i64, label: &str, nutrients: &Nutrients) -> Result<i64> {
        validate_nutrients(nutrients)?;
        self.insert_entry(
            None,
            day,
            meal_id,
            LogSource::QuickAdd,
            label.trim(),
            None,
            None,
            nutrients,
        )
    }

    /// All entries of a day, in meal order then entry order.
    pub fn entries_for_day(&self, day: Day) -> Result<Vec<LogEntry>> {
        let cols = COLS
            .split(", ")
            .map(|c| format!("e.{c}"))
            .collect::<Vec<_>>()
            .join(", ");
        let mut stmt = self.conn.prepare(&format!(
            "SELECT {cols} FROM log_entries e JOIN meals m ON m.id = e.meal_id
             WHERE e.date = ?1 ORDER BY m.position, m.id, e.position, e.id"
        ))?;
        let rows = stmt.query_map([day_to_sql(day)], from_row)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// Sum of a day's entries.
    pub fn day_totals(&self, day: Day) -> Result<Nutrients> {
        Ok(self.conn.query_row(
            "SELECT coalesce(sum(kcal), 0), coalesce(sum(protein), 0), coalesce(sum(carbs), 0),
                    coalesce(sum(fat), 0), sum(fiber), sum(sugar), sum(sat_fat), sum(salt)
             FROM log_entries WHERE date = ?1",
            [day_to_sql(day)],
            |r| nutrients_from_row(r, 0),
        )?)
    }

    /// Changes the eaten amount. Nutrients are rescaled from the entry's own snapshot, not from
    /// the current food, so a food edited since then doesn't leak into this entry.
    pub fn update_entry_amount(&self, id: i64, grams: f64, serving: Option<(&str, f64)>) -> Result<()> {
        valid_grams(grams)?;
        let e = self.entry(id)?;
        let old = e.grams.ok_or(Error::Invalid("grams"))?;
        let n = e.nutrients.scaled(grams / old);
        self.conn.execute(
            "UPDATE log_entries SET grams = ?2, serving_label = ?3, serving_count = ?4,
                kcal = ?5, protein = ?6, carbs = ?7, fat = ?8, fiber = ?9, sugar = ?10, sat_fat = ?11, salt = ?12
             WHERE id = ?1",
            params![
                id,
                grams,
                serving.map(|s| s.0),
                serving.map(|s| s.1),
                n.kcal,
                n.protein,
                n.carbs,
                n.fat,
                n.fiber,
                n.sugar,
                n.sat_fat,
                n.salt
            ],
        )?;
        Ok(())
    }

    /// Moves an entry to another meal (at the end of it).
    pub fn move_entry(&self, id: i64, meal_id: i64) -> Result<()> {
        let changed = self.conn.execute(
            "UPDATE log_entries SET meal_id = ?2, position = (
                SELECT coalesce(max(position), -1) + 1 FROM log_entries
                WHERE date = (SELECT date FROM log_entries WHERE id = ?1) AND meal_id = ?2)
             WHERE id = ?1",
            params![id, meal_id],
        )?;
        if changed == 0 {
            return Err(Error::NotFound);
        }
        Ok(())
    }

    /// Deletes an entry and returns it, so the UI can offer "Undo" via `restore_entry`.
    pub fn delete_entry(&self, id: i64) -> Result<LogEntry> {
        let e = self.entry(id)?;
        self.conn.execute("DELETE FROM log_entries WHERE id = ?1", [id])?;
        Ok(e)
    }

    /// Puts back an entry returned by `delete_entry`, with the same id and position.
    pub fn restore_entry(&self, e: &LogEntry) -> Result<()> {
        let serving = e.serving.as_ref().map(|(l, c)| (l.as_str(), *c));
        self.insert_entry(
            Some((e.id, e.position)),
            e.day,
            e.meal_id,
            e.source,
            &e.label,
            e.grams,
            serving,
            &e.nutrients,
        )?;
        Ok(())
    }

    /// Puts an entry back exactly as given (same id), replacing its current state. Used to undo
    /// an edit or a move: take the entry before changing it, pass it here to revert.
    pub fn replace_entry(&self, e: &LogEntry) -> Result<()> {
        self.in_transaction(|s| {
            s.conn.execute("DELETE FROM log_entries WHERE id = ?1", [e.id])?;
            s.restore_entry(e)
        })
    }

    /// Copies all entries of one meal on one day into a meal on another day (appended at the end).
    /// The copies keep the original nutrient snapshots. Returns the new entry ids.
    pub fn copy_meal(&self, from: Day, from_meal: i64, to: Day, to_meal: i64) -> Result<Vec<i64>> {
        self.in_transaction(|s| s.copy_meal_inner(from, from_meal, to, to_meal))
    }

    /// Copies a whole day into another day, meal by meal. Returns the new entry ids.
    pub fn copy_day(&self, from: Day, to: Day) -> Result<Vec<i64>> {
        self.in_transaction(|s| {
            let meals: Vec<i64> = {
                let mut stmt = s
                    .conn
                    .prepare("SELECT DISTINCT meal_id FROM log_entries WHERE date = ?1 ORDER BY meal_id")?;
                stmt.query_map([day_to_sql(from)], |r| r.get(0))?
                    .collect::<rusqlite::Result<_>>()?
            };
            let mut ids = Vec::new();
            for meal in meals {
                ids.extend(s.copy_meal_inner(from, meal, to, meal)?);
            }
            Ok(ids)
        })
    }

    fn copy_meal_inner(&self, from: Day, from_meal: i64, to: Day, to_meal: i64) -> Result<Vec<i64>> {
        let entries: Vec<LogEntry> = self
            .entries_for_day(from)?
            .into_iter()
            .filter(|e| e.meal_id == from_meal)
            .collect();
        let mut ids = Vec::with_capacity(entries.len());
        for e in entries {
            let serving = e.serving.as_ref().map(|(l, c)| (l.as_str(), *c));
            ids.push(self.insert_entry(
                None,
                to,
                to_meal,
                e.source,
                &e.label,
                e.grams,
                serving,
                &e.nutrients,
            )?);
        }
        Ok(ids)
    }

    /// One entry by id.
    pub fn entry(&self, id: i64) -> Result<LogEntry> {
        Ok(self.conn.query_row(
            &format!("SELECT {COLS} FROM log_entries WHERE id = ?1"),
            [id],
            from_row,
        )?)
    }

    #[allow(clippy::too_many_arguments)]
    pub(crate) fn insert_entry(
        &self,
        id_and_position: Option<(i64, i64)>,
        day: Day,
        meal_id: i64,
        source: LogSource,
        label: &str,
        grams: Option<f64>,
        serving: Option<(&str, f64)>,
        n: &Nutrients,
    ) -> Result<i64> {
        let (kind, food_id, recipe_id) = match source {
            LogSource::Food { food_id } => ("food", food_id, None),
            LogSource::Recipe { recipe_id } => ("recipe", None, recipe_id),
            LogSource::QuickAdd => ("quick", None, None),
        };
        let date = day_to_sql(day);
        let (id, position) = match id_and_position {
            Some((id, pos)) => (Some(id), pos),
            None => {
                let pos: i64 = self.conn.query_row(
                    "SELECT coalesce(max(position), -1) + 1 FROM log_entries WHERE date = ?1 AND meal_id = ?2",
                    params![date, meal_id],
                    |r| r.get(0),
                )?;
                (None, pos)
            }
        };
        self.conn.execute(
            "INSERT INTO log_entries (id, date, meal_id, kind, food_id, recipe_id, label, grams,
                serving_label, serving_count, kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt, position)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19)",
            params![
                id,
                date,
                meal_id,
                kind,
                food_id,
                recipe_id,
                label,
                grams,
                serving.map(|s| s.0),
                serving.map(|s| s.1),
                n.kcal,
                n.protein,
                n.carbs,
                n.fat,
                n.fiber,
                n.sugar,
                n.sat_fat,
                n.salt,
                position
            ],
        )?;
        Ok(self.conn.last_insert_rowid())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::foods::tests::bread;

    fn day() -> Day {
        Day::parse_iso("2026-12-06").unwrap()
    }

    fn setup() -> (Store, i64, i64, i64) {
        let s = Store::open_in_memory().unwrap();
        let food = s.create_food(&bread()).unwrap();
        let meals = s.meals().unwrap();
        (s, food, meals[0].id, meals[1].id)
    }

    #[test]
    fn logging_snapshots_nutrients() {
        let (s, food, breakfast, _) = setup();
        let id = s
            .log_food(day(), breakfast, food, 60.0, Some(("1 slice", 2.0)))
            .unwrap();
        let e = &s.entries_for_day(day()).unwrap()[0];
        assert_eq!(e.id, id);
        assert_eq!(e.label, "Rozskenyér");
        assert_eq!(e.serving, Some(("1 slice".to_string(), 2.0)));
        assert!((e.nutrients.kcal - 138.0).abs() < 1e-9);

        // Editing the food later does not change the logged entry.
        let mut edited = bread();
        edited.per_100g.kcal = 999.0;
        s.update_food(food, &edited).unwrap();
        assert!((s.entries_for_day(day()).unwrap()[0].nutrients.kcal - 138.0).abs() < 1e-9);

        // Deleting it keeps the entry and drops the link.
        s.delete_food(food).unwrap();
        let e = &s.entries_for_day(day()).unwrap()[0];
        assert_eq!(e.source, LogSource::Food { food_id: None });
        assert!((e.nutrients.kcal - 138.0).abs() < 1e-9);
    }

    #[test]
    fn quick_add_and_totals() {
        let (s, food, breakfast, lunch) = setup();
        s.log_food(day(), breakfast, food, 100.0, None).unwrap();
        let quick = Nutrients {
            kcal: 300.0,
            protein: 20.0,
            carbs: 30.0,
            fat: 10.0,
            ..Nutrients::default()
        };
        s.log_quick(day(), lunch, "Canteen soup", &quick).unwrap();
        let t = s.day_totals(day()).unwrap();
        assert!((t.kcal - 530.0).abs() < 1e-9);
        assert!((t.protein - 28.0).abs() < 1e-9);
        assert_eq!(t.fiber, Some(7.0)); // quick add had no fiber; total is a lower bound
        assert_eq!(t.sat_fat, None);
        assert_eq!(s.day_totals(day().add_days(1)).unwrap(), Nutrients::default());
    }

    #[test]
    fn entries_are_in_meal_then_entry_order() {
        let (s, food, breakfast, lunch) = setup();
        let l = s.log_food(day(), lunch, food, 10.0, None).unwrap();
        let b1 = s.log_food(day(), breakfast, food, 20.0, None).unwrap();
        let b2 = s.log_food(day(), breakfast, food, 30.0, None).unwrap();
        let ids: Vec<i64> = s.entries_for_day(day()).unwrap().iter().map(|e| e.id).collect();
        assert_eq!(ids, vec![b1, b2, l]);
    }

    #[test]
    fn update_amount_rescales_from_snapshot() {
        let (s, food, breakfast, _) = setup();
        let id = s.log_food(day(), breakfast, food, 100.0, None).unwrap();
        let mut edited = bread();
        edited.per_100g.kcal = 999.0;
        s.update_food(food, &edited).unwrap();
        s.update_entry_amount(id, 50.0, Some(("1 slice", 1.0))).unwrap();
        let e = &s.entries_for_day(day()).unwrap()[0];
        assert!((e.nutrients.kcal - 115.0).abs() < 1e-9);
        assert_eq!(e.grams, Some(50.0));
        assert!(matches!(
            s.update_entry_amount(id, 0.0, None),
            Err(Error::Invalid("grams"))
        ));
    }

    #[test]
    fn move_delete_and_undo() {
        let (s, food, breakfast, lunch) = setup();
        let id = s.log_food(day(), breakfast, food, 100.0, None).unwrap();
        s.move_entry(id, lunch).unwrap();
        assert_eq!(s.entries_for_day(day()).unwrap()[0].meal_id, lunch);

        let removed = s.delete_entry(id).unwrap();
        assert!(s.entries_for_day(day()).unwrap().is_empty());
        s.restore_entry(&removed).unwrap();
        assert_eq!(s.entries_for_day(day()).unwrap(), vec![removed]);
        assert!(matches!(s.delete_entry(9999), Err(Error::NotFound)));
    }

    #[test]
    fn undo_an_edit_or_move_with_replace_entry() {
        let (s, food, breakfast, lunch) = setup();
        let id = s.log_food(day(), breakfast, food, 100.0, None).unwrap();
        let before = s.entry(id).unwrap();
        s.update_entry_amount(id, 50.0, None).unwrap();
        s.move_entry(id, lunch).unwrap();
        s.replace_entry(&before).unwrap();
        assert_eq!(s.entry(id).unwrap(), before);
    }

    #[test]
    fn copy_meal_and_day() {
        let (s, food, breakfast, lunch) = setup();
        let tomorrow = day().add_days(1);
        s.log_food(day(), breakfast, food, 30.0, Some(("1 slice", 1.0)))
            .unwrap();
        s.log_food(day(), breakfast, food, 60.0, None).unwrap();
        s.log_quick(
            day(),
            lunch,
            "Soup",
            &Nutrients {
                kcal: 200.0,
                ..Nutrients::default()
            },
        )
        .unwrap();

        // "Log yesterday's breakfast again"
        let ids = s.copy_meal(day(), breakfast, tomorrow, breakfast).unwrap();
        assert_eq!(ids.len(), 2);
        let copied = s.entries_for_day(tomorrow).unwrap();
        assert_eq!(
            copied.iter().map(|e| e.grams).collect::<Vec<_>>(),
            vec![Some(30.0), Some(60.0)]
        );
        assert_eq!(copied[0].serving, Some(("1 slice".into(), 1.0)));
        assert_eq!(copied[0].position, 0);

        // Copying into a meal that already has entries appends.
        s.copy_meal(day(), lunch, tomorrow, breakfast).unwrap();
        let b: Vec<_> = s
            .entries_for_day(tomorrow)
            .unwrap()
            .into_iter()
            .filter(|e| e.meal_id == breakfast)
            .collect();
        assert_eq!(b.last().unwrap().label, "Soup");
        assert_eq!(b.last().unwrap().position, 2);

        let next = day().add_days(7);
        assert_eq!(s.copy_day(day(), next).unwrap().len(), 3);
        assert_eq!(s.day_totals(next).unwrap(), s.day_totals(day()).unwrap());
        assert!(s.copy_day(day().add_days(-1), next).unwrap().is_empty());
    }

    #[test]
    fn logging_needs_positive_grams_and_existing_food() {
        let (s, food, breakfast, _) = setup();
        assert!(matches!(
            s.log_food(day(), breakfast, food, -5.0, None),
            Err(Error::Invalid("grams"))
        ));
        assert!(matches!(
            s.log_food(day(), breakfast, 777, 5.0, None),
            Err(Error::NotFound)
        ));
    }
}
