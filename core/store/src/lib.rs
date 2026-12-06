//! SQLite storage for the calorie tracker.
//!
//! `Store` owns one connection. Repositories are plain methods on `Store`, split by table into
//! modules. All conversions between domain types and SQL live here.

mod aliases;
mod backup;
mod error;
mod foods;
mod goals;
mod log;
mod meals;
mod migrations;
mod recipes;
mod settings;
mod weights;

use std::path::Path;

use rusqlite::Connection;

pub use aliases::{FoodAlias, SearchRow};
pub use backup::BACKUP_FORMAT;
pub use error::{Error, Result};
pub use foods::RecentFood;
pub use migrations::SCHEMA_VERSION;

pub struct Store {
    conn: Connection,
}

impl Store {
    /// Opens (or creates) the database file and brings the schema up to date.
    pub fn open(path: impl AsRef<Path>) -> Result<Store> {
        Store::init(Connection::open(path)?)
    }

    /// An empty in-memory database, for tests.
    pub fn open_in_memory() -> Result<Store> {
        Store::init(Connection::open_in_memory()?)
    }

    fn init(mut conn: Connection) -> Result<Store> {
        conn.pragma_update(None, "foreign_keys", "ON")?;
        // WAL: readers don't block the writer, and a crash can't corrupt the file mid-write.
        conn.pragma_update(None, "journal_mode", "WAL")?;
        conn.pragma_update(None, "synchronous", "NORMAL")?;
        migrations::migrate(&mut conn)?;
        Ok(Store { conn })
    }

    /// Runs `f` as one all-or-nothing transaction. Inside `f`, don't call store methods that start
    /// their own transaction (`create_food`, `update_food`, `reorder_meals`): SQLite can't nest them.
    pub fn in_transaction<T>(&self, f: impl FnOnce(&Store) -> Result<T>) -> Result<T> {
        let tx = self.conn.unchecked_transaction()?;
        let out = f(self)?; // on error, `tx` is dropped and rolls back
        tx.commit()?;
        Ok(out)
    }

    pub fn schema_version(&self) -> Result<u32> {
        migrations::current_version(&self.conn)
    }

    /// Version of the bundled SQLite library.
    pub fn sqlite_version() -> &'static str {
        rusqlite::version()
    }
}

/// Day ↔ SQL text helpers.
pub(crate) fn day_to_sql(day: ct_domain::Day) -> String {
    day.to_iso()
}

pub(crate) fn day_from_sql(idx: usize, s: &str) -> rusqlite::Result<ct_domain::Day> {
    ct_domain::Day::parse_iso(s).ok_or_else(|| {
        rusqlite::Error::FromSqlConversionFailure(
            idx,
            rusqlite::types::Type::Text,
            format!("bad date {s:?}").into(),
        )
    })
}

/// Maps a text code column with `from_code`, failing the row if the code is unknown.
pub(crate) fn code_from_sql<T>(idx: usize, s: &str, f: impl Fn(&str) -> Option<T>) -> rusqlite::Result<T> {
    f(s).ok_or_else(|| {
        rusqlite::Error::FromSqlConversionFailure(
            idx,
            rusqlite::types::Type::Text,
            format!("unknown code {s:?}").into(),
        )
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opens_and_migrates() {
        let store = Store::open_in_memory().unwrap();
        assert_eq!(store.schema_version().unwrap(), SCHEMA_VERSION);
        assert!(Store::sqlite_version().starts_with('3'));
    }

    #[test]
    fn transactions_commit_or_roll_back_together() {
        let store = Store::open_in_memory().unwrap();
        store
            .in_transaction(|s| {
                s.set_setting("a", "1")?;
                s.set_setting("b", "2")
            })
            .unwrap();
        let failed = store.in_transaction(|s| {
            s.set_setting("a", "changed")?;
            s.set_weight(ct_domain::Day(0), -1.0) // invalid → whole transaction rolls back
        });
        assert!(failed.is_err());
        assert_eq!(store.setting("a").unwrap().as_deref(), Some("1"));
    }

    #[test]
    fn reopening_a_file_keeps_data() {
        let dir = std::env::temp_dir().join(format!("ct-store-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let path = dir.join("db.sqlite");
        let _ = std::fs::remove_file(&path);
        {
            let store = Store::open(&path).unwrap();
            store.set_setting("k", "v").unwrap();
        }
        let store = Store::open(&path).unwrap();
        assert_eq!(store.setting("k").unwrap().as_deref(), Some("v"));
        assert_eq!(store.schema_version().unwrap(), SCHEMA_VERSION);
        std::fs::remove_dir_all(&dir).unwrap();
    }
}
