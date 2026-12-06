//! Full backup and restore as JSON, plus CSV exports.
//!
//! The backup is a generic dump of every table (`columns` + `rows`), so a table added by a later
//! migration is included without code changes. Restoring an older backup first rebuilds it at its own
//! schema version in memory and migrates it forward, so old backups keep working.

use rusqlite::Connection;
use rusqlite::types::{Value as SqlValue, ValueRef};
use serde::{Deserialize, Serialize};
use serde_json::{Number, Value};

use crate::migrations::{MIGRATIONS, migrate_with};
use crate::{Error, Result, SCHEMA_VERSION, Store};

pub const BACKUP_FORMAT: &str = "calorie-tracker-backup";

#[derive(Debug, Serialize, Deserialize)]
pub struct Backup {
    pub format: String,
    pub schema_version: u32,
    /// UTC timestamp from SQLite, informational.
    pub exported_at: String,
    pub tables: Vec<TableDump>,
}

#[derive(Debug, Serialize, Deserialize)]
pub struct TableDump {
    pub name: String,
    pub columns: Vec<String>,
    pub rows: Vec<Vec<Value>>,
}

/// User tables in creation order (so foreign keys point to tables that come earlier).
fn table_names(conn: &Connection) -> Result<Vec<String>> {
    let mut stmt = conn.prepare(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY rowid",
    )?;
    let rows = stmt.query_map([], |r| r.get(0))?;
    Ok(rows.collect::<rusqlite::Result<_>>()?)
}

fn quote(ident: &str) -> String {
    format!("\"{}\"", ident.replace('"', "\"\""))
}

fn dump(conn: &Connection) -> Result<Vec<TableDump>> {
    let mut out = Vec::new();
    for name in table_names(conn)? {
        let mut stmt = conn.prepare(&format!("SELECT * FROM {} ORDER BY rowid", quote(&name)))?;
        let columns: Vec<String> = stmt.column_names().map(str::to_string).collect();
        let n = columns.len();
        let rows = stmt.query_map([], |r| {
            (0..n)
                .map(|i| {
                    Ok(match r.get_ref(i)? {
                        ValueRef::Null => Value::Null,
                        ValueRef::Integer(v) => Value::from(v),
                        ValueRef::Real(v) => Number::from_f64(v).map_or(Value::Null, Value::Number),
                        ValueRef::Text(t) => Value::String(String::from_utf8_lossy(t).into_owned()),
                        ValueRef::Blob(_) => {
                            return Err(rusqlite::Error::InvalidColumnType(
                                i,
                                "blob".into(),
                                rusqlite::types::Type::Blob,
                            ));
                        }
                    })
                })
                .collect::<rusqlite::Result<Vec<Value>>>()
        })?;
        out.push(TableDump {
            name,
            columns,
            rows: rows.collect::<rusqlite::Result<_>>()?,
        });
    }
    Ok(out)
}

fn to_sql(v: &Value) -> Result<SqlValue> {
    Ok(match v {
        Value::Null => SqlValue::Null,
        Value::Bool(b) => SqlValue::Integer(i64::from(*b)),
        Value::Number(n) => match n.as_i64() {
            Some(i) => SqlValue::Integer(i),
            None => SqlValue::Real(n.as_f64().ok_or(Error::Invalid("backup"))?),
        },
        Value::String(s) => SqlValue::Text(s.clone()),
        Value::Array(_) | Value::Object(_) => return Err(Error::Invalid("backup")),
    })
}

/// Deletes every row of every user table, then inserts the dump. Call inside a transaction.
fn load(conn: &Connection, tables: &[TableDump]) -> Result<()> {
    let names = table_names(conn)?;
    for name in names.iter().rev() {
        conn.execute(&format!("DELETE FROM {}", quote(name)), [])?;
    }
    for t in tables {
        if !names.contains(&t.name) {
            return Err(Error::Invalid("backup"));
        }
        if t.columns.is_empty() {
            continue;
        }
        let cols: Vec<String> = t.columns.iter().map(|c| quote(c)).collect();
        let marks = vec!["?"; cols.len()].join(", ");
        let mut stmt = conn.prepare(&format!(
            "INSERT INTO {} ({}) VALUES ({marks})",
            quote(&t.name),
            cols.join(", ")
        ))?;
        for row in &t.rows {
            if row.len() != cols.len() {
                return Err(Error::Invalid("backup"));
            }
            let values = row.iter().map(to_sql).collect::<Result<Vec<_>>>()?;
            stmt.execute(rusqlite::params_from_iter(values))?;
        }
    }
    Ok(())
}

impl Store {
    /// The whole database as a JSON backup.
    pub fn export_backup(&self) -> Result<String> {
        let exported_at: String =
            self.conn
                .query_row("SELECT strftime('%Y-%m-%dT%H:%M:%SZ', 'now')", [], |r| r.get(0))?;
        let backup = Backup {
            format: BACKUP_FORMAT.into(),
            schema_version: self.schema_version()?,
            exported_at,
            tables: dump(&self.conn)?,
        };
        serde_json::to_string(&backup).map_err(|_| Error::Invalid("backup"))
    }

    /// Replaces all data with the backup. All or nothing: on any error the database is unchanged.
    /// A backup from a newer app is refused (`SchemaTooNew`).
    pub fn import_backup(&self, json: &str) -> Result<()> {
        let backup: Backup = serde_json::from_str(json).map_err(|_| Error::Invalid("backup"))?;
        if backup.format != BACKUP_FORMAT {
            return Err(Error::Invalid("backup"));
        }
        if backup.schema_version > SCHEMA_VERSION {
            return Err(Error::SchemaTooNew {
                found: backup.schema_version,
                supported: SCHEMA_VERSION,
            });
        }
        let mut tables = backup.tables;
        if backup.schema_version < SCHEMA_VERSION {
            // Rebuild the old schema in memory, load, migrate forward, dump again.
            let mut mem = Connection::open_in_memory()?;
            migrate_with(&mut mem, &MIGRATIONS[..backup.schema_version as usize])?;
            {
                let tx = mem.transaction()?;
                load(&tx, &tables)?;
                tx.commit()?;
            }
            migrate_with(&mut mem, MIGRATIONS)?;
            tables = dump(&mem)?;
        }
        let tx = self.conn.unchecked_transaction()?;
        load(&tx, &tables)?;
        let broken: i64 = tx.query_row("SELECT count(*) FROM pragma_foreign_key_check", [], |r| r.get(0))?;
        if broken > 0 {
            return Err(Error::Invalid("backup"));
        }
        tx.commit()?;
        Ok(())
    }

    /// Every log entry as CSV (comma-separated, `.` decimals, UTF-8), oldest first.
    /// The meal column is the custom name, or the built-in meal's code (breakfast, lunch, …).
    pub fn export_log_csv(&self) -> Result<String> {
        let mut out = String::from(
            "date,meal,food,grams,serving,servings,kcal,protein_g,carbs_g,fat_g,fiber_g,sugar_g,sat_fat_g,salt_g\n",
        );
        let mut stmt = self.conn.prepare(
            "SELECT e.date, coalesce(m.custom_name, m.kind), e.label, e.grams, e.serving_label, e.serving_count,
                    e.kcal, e.protein, e.carbs, e.fat, e.fiber, e.sugar, e.sat_fat, e.salt
             FROM log_entries e JOIN meals m ON m.id = e.meal_id
             ORDER BY e.date, m.position, e.position, e.id",
        )?;
        let mut rows = stmt.query([])?;
        while let Some(r) = rows.next()? {
            let cells: Vec<String> = (0..14)
                .map(|i| cell(r.get_ref(i).unwrap_or(ValueRef::Null)))
                .collect();
            out.push_str(&cells.join(","));
            out.push('\n');
        }
        Ok(out)
    }

    /// Every weigh-in as CSV, oldest first.
    pub fn export_weights_csv(&self) -> Result<String> {
        let mut out = String::from("date,kg\n");
        let mut stmt = self.conn.prepare("SELECT date, kg FROM weights ORDER BY date")?;
        let mut rows = stmt.query([])?;
        while let Some(r) = rows.next()? {
            out.push_str(&format!("{},{}\n", cell(r.get_ref(0)?), cell(r.get_ref(1)?)));
        }
        Ok(out)
    }
}

/// One CSV cell: numbers rounded to 2 decimals, text quoted when needed.
fn cell(v: ValueRef) -> String {
    match v {
        ValueRef::Null | ValueRef::Blob(_) => String::new(),
        ValueRef::Integer(i) => i.to_string(),
        ValueRef::Real(f) => {
            let s = format!("{:.2}", f);
            s.trim_end_matches('0').trim_end_matches('.').to_string()
        }
        ValueRef::Text(t) => {
            let s = String::from_utf8_lossy(t);
            if s.contains([',', '"', '\n', '\r']) {
                format!("\"{}\"", s.replace('"', "\"\""))
            } else {
                s.into_owned()
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use ct_domain::model::{GoalMethod, Goals};
    use ct_domain::{Day, Nutrients};

    fn d(s: &str) -> Day {
        Day::parse_iso(s).unwrap()
    }

    fn sample() -> Store {
        let s = Store::open_in_memory().unwrap();
        let mut bread = crate::foods::tests::bread();
        bread.name = "Bread, \"rye\"".into();
        let food = s.create_food(&bread).unwrap();
        s.set_favorite(food, true).unwrap();
        s.log_food(d("2026-12-01"), 1, food, 70.0, Some(("slice", 2.0)))
            .unwrap();
        s.log_quick(
            d("2026-12-01"),
            2,
            "Coffee, black",
            &Nutrients {
                kcal: 2.5,
                ..Default::default()
            },
        )
        .unwrap();
        s.set_weight(d("2026-12-01"), 80.25).unwrap();
        s.set_day_complete(d("2026-12-02"), false).unwrap();
        s.set_goals(&Goals {
            effective_from: d("2026-12-01"),
            kcal: 2000.0,
            protein_g: 150.0,
            carbs_g: 200.0,
            fat_g: 60.0,
            method: GoalMethod::Manual,
            inputs_json: None,
        })
        .unwrap();
        s.set_setting("profile", "{\"x\":1}").unwrap();
        s
    }

    #[test]
    fn round_trip_restores_everything() {
        let a = sample();
        let json = a.export_backup().unwrap();
        let b = Store::open_in_memory().unwrap();
        b.log_quick(d("2020-01-01"), 1, "old data", &Nutrients::default())
            .unwrap();
        b.import_backup(&json).unwrap();
        // Same data → same dump (apart from the timestamp).
        assert_eq!(
            serde_json::to_string(&dump(&a.conn).unwrap()).unwrap(),
            serde_json::to_string(&dump(&b.conn).unwrap()).unwrap()
        );
        assert!(b.entries_for_day(d("2020-01-01")).unwrap().is_empty());
        assert_eq!(b.favorite_foods().unwrap().len(), 1);
        assert!(!b.day_complete(d("2026-12-02")).unwrap());
        // Reals and integers survive JSON.
        assert_eq!(
            b.weights_between(d("2026-12-01"), d("2026-12-01")).unwrap()[0].kg,
            80.25
        );
    }

    #[test]
    fn bad_backups_change_nothing() {
        let s = sample();
        let before = serde_json::to_string(&dump(&s.conn).unwrap()).unwrap();
        assert!(matches!(
            s.import_backup("not json"),
            Err(Error::Invalid("backup"))
        ));
        let mut b: Backup = serde_json::from_str(&s.export_backup().unwrap()).unwrap();
        b.schema_version = SCHEMA_VERSION + 1;
        assert!(matches!(
            s.import_backup(&serde_json::to_string(&b).unwrap()),
            Err(Error::SchemaTooNew { .. })
        ));
        // A log entry pointing at a meal that doesn't exist: refused, rolled back.
        let mut b: Backup = serde_json::from_str(&s.export_backup().unwrap()).unwrap();
        let log = b.tables.iter_mut().find(|t| t.name == "log_entries").unwrap();
        let meal_col = log.columns.iter().position(|c| c == "meal_id").unwrap();
        log.rows[0][meal_col] = Value::from(999);
        assert!(s.import_backup(&serde_json::to_string(&b).unwrap()).is_err());
        assert_eq!(serde_json::to_string(&dump(&s.conn).unwrap()).unwrap(), before);
    }

    #[test]
    fn older_backup_is_migrated() {
        // A backup made at schema 1 (before food aliases and incomplete days).
        let mut old = Connection::open_in_memory().unwrap();
        migrate_with(&mut old, &MIGRATIONS[..1]).unwrap();
        old.execute("INSERT INTO weights (date, kg) VALUES ('2026-01-01', 90.5)", [])
            .unwrap();
        let json = serde_json::to_string(&Backup {
            format: BACKUP_FORMAT.into(),
            schema_version: 1,
            exported_at: String::new(),
            tables: dump(&old).unwrap(),
        })
        .unwrap();
        let s = Store::open_in_memory().unwrap();
        s.import_backup(&json).unwrap();
        assert_eq!(s.weights_until(d("2026-12-31")).unwrap()[0].kg, 90.5);
        assert_eq!(s.meals().unwrap().len(), 4);
    }

    #[test]
    fn csv_quotes_and_rounds() {
        let s = sample();
        let log = s.export_log_csv().unwrap();
        let lines: Vec<&str> = log.lines().collect();
        assert_eq!(lines.len(), 3, "{log}");
        assert!(
            lines[1].starts_with("2026-12-01,breakfast,\"Bread, \"\"rye\"\"\",70,slice,2,"),
            "{}",
            lines[1]
        );
        assert!(
            lines[2].starts_with("2026-12-01,lunch,\"Coffee, black\",,,,2.5,0,0,0,"),
            "{}",
            lines[2]
        );
        assert_eq!(s.export_weights_csv().unwrap(), "date,kg\n2026-12-01,80.25\n");
    }
}
