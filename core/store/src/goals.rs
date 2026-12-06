//! Goals are versioned by date: a goal applies from `effective_from` until the next one starts,
//! so past days are always judged against the targets that applied at the time.

use ct_domain::Day;
use ct_domain::model::{GoalMethod, Goals};
use rusqlite::{OptionalExtension, Row, params};

use crate::{Error, Result, Store, code_from_sql, day_from_sql, day_to_sql};

const COLS: &str = "effective_from, kcal, protein_g, carbs_g, fat_g, method, inputs_json";

fn from_row(r: &Row) -> rusqlite::Result<Goals> {
    Ok(Goals {
        effective_from: day_from_sql(0, &r.get::<_, String>(0)?)?,
        kcal: r.get(1)?,
        protein_g: r.get(2)?,
        carbs_g: r.get(3)?,
        fat_g: r.get(4)?,
        method: code_from_sql(5, &r.get::<_, String>(5)?, GoalMethod::from_code)?,
        inputs_json: r.get(6)?,
    })
}

impl Store {
    /// Saves a goal. A goal with the same start day is replaced.
    pub fn set_goals(&self, g: &Goals) -> Result<()> {
        let values = [g.kcal, g.protein_g, g.carbs_g, g.fat_g];
        if values.iter().any(|v| !(v.is_finite() && *v >= 0.0)) {
            return Err(Error::Invalid("goal value"));
        }
        self.conn.execute(
            &format!("INSERT OR REPLACE INTO goals ({COLS}) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)"),
            params![
                day_to_sql(g.effective_from),
                g.kcal,
                g.protein_g,
                g.carbs_g,
                g.fat_g,
                g.method.code(),
                g.inputs_json
            ],
        )?;
        Ok(())
    }

    /// The goal that applied on `day`: the latest one starting on or before it.
    pub fn goals_for(&self, day: Day) -> Result<Option<Goals>> {
        Ok(self
            .conn
            .query_row(
                &format!(
                    "SELECT {COLS} FROM goals WHERE effective_from <= ?1 ORDER BY effective_from DESC LIMIT 1"
                ),
                [day_to_sql(day)],
                from_row,
            )
            .optional()?)
    }

    /// All goals, oldest first (the history of targets).
    pub fn goal_history(&self) -> Result<Vec<Goals>> {
        let mut stmt = self
            .conn
            .prepare(&format!("SELECT {COLS} FROM goals ORDER BY effective_from"))?;
        let rows = stmt.query_map([], from_row)?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn d(s: &str) -> Day {
        Day::parse_iso(s).unwrap()
    }

    fn goal(from: &str, kcal: f64) -> Goals {
        Goals {
            effective_from: d(from),
            kcal,
            protein_g: 140.0,
            carbs_g: 250.0,
            fat_g: 70.0,
            method: GoalMethod::Formula,
            inputs_json: Some(r#"{"weight_kg":80}"#.into()),
        }
    }

    #[test]
    fn past_days_use_the_goal_that_applied_then() {
        let s = Store::open_in_memory().unwrap();
        s.set_goals(&goal("2026-11-01", 2400.0)).unwrap();
        s.set_goals(&goal("2026-12-01", 2200.0)).unwrap();

        assert_eq!(s.goals_for(d("2026-10-31")).unwrap(), None);
        assert_eq!(s.goals_for(d("2026-11-15")).unwrap().unwrap().kcal, 2400.0);
        assert_eq!(s.goals_for(d("2026-12-01")).unwrap().unwrap().kcal, 2200.0);
        assert_eq!(s.goals_for(d("2027-03-01")).unwrap().unwrap().kcal, 2200.0);
        assert_eq!(s.goal_history().unwrap().len(), 2);
    }

    #[test]
    fn same_day_replaces_and_round_trips() {
        let s = Store::open_in_memory().unwrap();
        s.set_goals(&goal("2026-12-01", 2200.0)).unwrap();
        let mut g = goal("2026-12-01", 2100.0);
        g.method = GoalMethod::Manual;
        s.set_goals(&g).unwrap();
        assert_eq!(s.goal_history().unwrap(), vec![g]);
    }
}
