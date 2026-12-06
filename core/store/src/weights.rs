//! Body weight (at most one entry per day) and the per-day intake the adaptive TDEE needs.

use ct_domain::Day;
use ct_domain::model::WeightEntry;
use rusqlite::params;

use crate::{Error, Result, Store, day_from_sql, day_to_sql};

impl Store {
    /// Saves the weight for a day, replacing any earlier value for that day.
    pub fn set_weight(&self, day: Day, kg: f64) -> Result<()> {
        if !(kg.is_finite() && kg > 0.0 && kg < 700.0) {
            return Err(Error::Invalid("kg"));
        }
        self.conn.execute(
            "INSERT INTO weights (date, kg) VALUES (?1, ?2)
             ON CONFLICT (date) DO UPDATE SET kg = excluded.kg",
            params![day_to_sql(day), kg],
        )?;
        Ok(())
    }

    pub fn delete_weight(&self, day: Day) -> Result<()> {
        self.conn
            .execute("DELETE FROM weights WHERE date = ?1", [day_to_sql(day)])?;
        Ok(())
    }

    /// Weigh-ins from `from` to `to` inclusive, oldest first.
    pub fn weights_between(&self, from: Day, to: Day) -> Result<Vec<WeightEntry>> {
        let mut stmt = self
            .conn
            .prepare("SELECT date, kg FROM weights WHERE date BETWEEN ?1 AND ?2 ORDER BY date")?;
        let rows = stmt.query_map(params![day_to_sql(from), day_to_sql(to)], |r| {
            Ok(WeightEntry {
                day: day_from_sql(0, &r.get::<_, String>(0)?)?,
                kg: r.get(1)?,
            })
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }

    /// All weigh-ins up to `to`, oldest first (the trend needs the whole history to settle).
    pub fn weights_until(&self, to: Day) -> Result<Vec<WeightEntry>> {
        self.weights_between(Day(i32::MIN / 2), to)
    }

    /// Marks a day as not fully logged (`complete = false`) or clears the mark.
    pub fn set_day_complete(&self, day: Day, complete: bool) -> Result<()> {
        if complete {
            self.conn
                .execute("DELETE FROM incomplete_days WHERE date = ?1", [day_to_sql(day)])?;
        } else {
            self.conn.execute(
                "INSERT OR IGNORE INTO incomplete_days (date) VALUES (?1)",
                [day_to_sql(day)],
            )?;
        }
        Ok(())
    }

    /// False only if the user marked the day as not fully logged.
    pub fn day_complete(&self, day: Day) -> Result<bool> {
        let n: i64 = self.conn.query_row(
            "SELECT count(*) FROM incomplete_days WHERE date = ?1",
            [day_to_sql(day)],
            |r| r.get(0),
        )?;
        Ok(n == 0)
    }

    /// Total kcal of every day from `from` to `to` that has at least one entry and isn't marked
    /// incomplete, oldest first. Days without entries are left out (nothing was logged).
    pub fn logged_day_kcal(&self, from: Day, to: Day) -> Result<Vec<(Day, f64)>> {
        let mut stmt = self.conn.prepare(
            "SELECT date, sum(kcal) FROM log_entries
             WHERE date BETWEEN ?1 AND ?2 AND date NOT IN (SELECT date FROM incomplete_days)
             GROUP BY date ORDER BY date",
        )?;
        let rows = stmt.query_map(params![day_to_sql(from), day_to_sql(to)], |r| {
            Ok((day_from_sql(0, &r.get::<_, String>(0)?)?, r.get(1)?))
        })?;
        Ok(rows.collect::<rusqlite::Result<_>>()?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn d(s: &str) -> Day {
        Day::parse_iso(s).unwrap()
    }

    #[test]
    fn one_per_day_and_range_query() {
        let s = Store::open_in_memory().unwrap();
        s.set_weight(d("2026-12-01"), 80.0).unwrap();
        s.set_weight(d("2026-12-03"), 79.6).unwrap();
        s.set_weight(d("2026-12-01"), 80.2).unwrap();
        s.set_weight(d("2026-11-01"), 82.0).unwrap();
        let w = s.weights_between(d("2026-12-01"), d("2026-12-31")).unwrap();
        assert_eq!(
            w,
            vec![
                WeightEntry {
                    day: d("2026-12-01"),
                    kg: 80.2
                },
                WeightEntry {
                    day: d("2026-12-03"),
                    kg: 79.6
                },
            ]
        );
        s.delete_weight(d("2026-12-01")).unwrap();
        assert_eq!(
            s.weights_between(d("2026-12-01"), d("2026-12-31")).unwrap().len(),
            1
        );
    }

    #[test]
    fn logged_days_skip_empty_and_incomplete_days() {
        let s = Store::open_in_memory().unwrap();
        let n = |kcal| ct_domain::Nutrients {
            kcal,
            ..Default::default()
        };
        s.log_quick(d("2026-12-01"), 1, "a", &n(500.0)).unwrap();
        s.log_quick(d("2026-12-01"), 2, "b", &n(700.0)).unwrap();
        s.log_quick(d("2026-12-02"), 1, "c", &n(300.0)).unwrap();
        s.log_quick(d("2026-12-04"), 1, "d", &n(2000.0)).unwrap();
        s.set_day_complete(d("2026-12-02"), false).unwrap();
        assert!(!s.day_complete(d("2026-12-02")).unwrap());
        assert_eq!(
            s.logged_day_kcal(d("2026-12-01"), d("2026-12-03")).unwrap(),
            vec![(d("2026-12-01"), 1200.0)]
        );
        s.set_day_complete(d("2026-12-02"), true).unwrap();
        assert!(s.day_complete(d("2026-12-02")).unwrap());
        assert_eq!(
            s.logged_day_kcal(d("2026-12-01"), d("2026-12-03")).unwrap().len(),
            2
        );
        s.set_weight(d("2020-01-01"), 90.0).unwrap();
        s.set_weight(d("2026-12-01"), 80.0).unwrap();
        assert_eq!(s.weights_until(d("2026-12-01")).unwrap().len(), 2);
    }

    #[test]
    fn rejects_bad_weight() {
        let s = Store::open_in_memory().unwrap();
        assert!(matches!(
            s.set_weight(d("2026-12-01"), 0.0),
            Err(Error::Invalid("kg"))
        ));
        assert!(matches!(
            s.set_weight(d("2026-12-01"), f64::NAN),
            Err(Error::Invalid("kg"))
        ));
    }
}
