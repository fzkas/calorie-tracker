//! Body weight: at most one entry per day.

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
