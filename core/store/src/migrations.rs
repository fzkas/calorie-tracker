//! Versioned migrations. The schema version is SQLite's `user_version`.
//! To change the schema: add `migrations/000N_name.sql` and append it to `MIGRATIONS`.
//! Never edit or reorder a migration that has shipped.

use rusqlite::Connection;

use crate::{Error, Result};

pub(crate) const MIGRATIONS: &[&str] = &[
    include_str!("../migrations/0001_initial.sql"),
    include_str!("../migrations/0002_food_aliases.sql"),
    include_str!("../migrations/0003_incomplete_days.sql"),
];

pub const SCHEMA_VERSION: u32 = MIGRATIONS.len() as u32;

pub(crate) fn current_version(conn: &Connection) -> Result<u32> {
    Ok(conn.pragma_query_value(None, "user_version", |r| r.get(0))?)
}

pub(crate) fn migrate(conn: &mut Connection) -> Result<()> {
    migrate_with(conn, MIGRATIONS)
}

pub(crate) fn migrate_with(conn: &mut Connection, migrations: &[&str]) -> Result<()> {
    let found = current_version(conn)?;
    let supported = migrations.len() as u32;
    if found > supported {
        return Err(Error::SchemaTooNew { found, supported });
    }
    for (i, sql) in migrations.iter().enumerate().skip(found as usize) {
        // Each step is all-or-nothing: a failed migration leaves the previous version intact.
        let tx = conn.transaction()?;
        tx.execute_batch(sql)?;
        tx.pragma_update(None, "user_version", i as u32 + 1)?;
        tx.commit()?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fresh_database_gets_latest_schema() {
        let mut conn = Connection::open_in_memory().unwrap();
        migrate(&mut conn).unwrap();
        assert_eq!(current_version(&conn).unwrap(), SCHEMA_VERSION);
        let meals: i64 = conn
            .query_row("SELECT count(*) FROM meals", [], |r| r.get(0))
            .unwrap();
        assert_eq!(meals, 4);
    }

    #[test]
    fn migrating_twice_is_a_no_op() {
        let mut conn = Connection::open_in_memory().unwrap();
        migrate(&mut conn).unwrap();
        migrate(&mut conn).unwrap();
        assert_eq!(current_version(&conn).unwrap(), SCHEMA_VERSION);
    }

    #[test]
    fn newer_schema_is_refused() {
        let mut conn = Connection::open_in_memory().unwrap();
        conn.pragma_update(None, "user_version", SCHEMA_VERSION + 1)
            .unwrap();
        assert!(matches!(migrate(&mut conn), Err(Error::SchemaTooNew { .. })));
    }

    #[test]
    fn later_migrations_apply_on_top_and_failures_roll_back() {
        let mut conn = Connection::open_in_memory().unwrap();
        migrate_with(&mut conn, &["CREATE TABLE a (x);"]).unwrap();
        migrate_with(&mut conn, &["CREATE TABLE a (x);", "CREATE TABLE b (y);"]).unwrap();
        assert_eq!(current_version(&conn).unwrap(), 2);

        let bad = [
            "CREATE TABLE a (x);",
            "CREATE TABLE b (y);",
            "CREATE TABLE c (z); SELECT nonsense(",
        ];
        assert!(migrate_with(&mut conn, &bad).is_err());
        assert_eq!(current_version(&conn).unwrap(), 2);
        let c_exists: i64 = conn
            .query_row("SELECT count(*) FROM sqlite_master WHERE name = 'c'", [], |r| {
                r.get(0)
            })
            .unwrap();
        assert_eq!(c_exists, 0);
    }
}
