//! UniFFI facade. Keep this thin: it converts types and forwards to the core crates.
//! Everything exported here becomes Kotlin in the package `app.calorietracker.core`.

use std::fmt;
use std::sync::{Arc, Mutex, MutexGuard};

use ct_store::Store;

uniffi::setup_scaffolding!();

/// Version of the Rust core, shown in the app so you can see the Rust side is loaded.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

/// Errors the app can receive. Kotlin sees these as `CoreException`.
#[derive(Debug, uniffi::Error)]
pub enum CoreError {
    Database {
        detail: String,
    },
    /// The database comes from a newer app version; it is left untouched.
    SchemaTooNew {
        found: u32,
        supported: u32,
    },
    NotFound,
    Invalid {
        field: String,
    },
}

impl fmt::Display for CoreError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CoreError::Database { detail } => write!(f, "database error: {detail}"),
            CoreError::SchemaTooNew { found, supported } => {
                write!(f, "database schema v{found} is newer than supported v{supported}")
            }
            CoreError::NotFound => write!(f, "not found"),
            CoreError::Invalid { field } => write!(f, "invalid value: {field}"),
        }
    }
}

impl std::error::Error for CoreError {}

impl From<ct_store::Error> for CoreError {
    fn from(e: ct_store::Error) -> Self {
        match e {
            ct_store::Error::SchemaTooNew { found, supported } => {
                CoreError::SchemaTooNew { found, supported }
            }
            ct_store::Error::NotFound => CoreError::NotFound,
            ct_store::Error::Invalid(field) => CoreError::Invalid {
                field: field.to_string(),
            },
            e @ ct_store::Error::Sqlite(_) => CoreError::Database {
                detail: e.to_string(),
            },
        }
    }
}

/// The app's handle to the core. One per process; safe to call from any thread.
#[derive(uniffi::Object)]
pub struct Core {
    store: Mutex<Store>,
}

#[uniffi::export]
impl Core {
    /// Opens (or creates) the database at `path` and migrates it to the latest schema.
    #[uniffi::constructor]
    pub fn open(path: String) -> Result<Arc<Core>, CoreError> {
        Ok(Arc::new(Core {
            store: Mutex::new(Store::open(path)?),
        }))
    }

    pub fn schema_version(&self) -> Result<u32, CoreError> {
        Ok(self.store().schema_version()?)
    }

    pub fn sqlite_version(&self) -> String {
        Store::sqlite_version().to_string()
    }
}

impl Core {
    fn store(&self) -> MutexGuard<'_, Store> {
        // A panic while holding the lock can't leave SQLite half-written (transactions roll back),
        // so it is safe to keep using the store.
        self.store.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_matches_cargo() {
        assert_eq!(core_version(), "0.1.0");
    }

    #[test]
    fn opens_a_database_file() {
        let dir = std::env::temp_dir().join(format!("ct-ffi-test-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let core = Core::open(dir.join("db.sqlite").to_string_lossy().into_owned()).unwrap();
        assert_eq!(core.schema_version().unwrap(), ct_store::SCHEMA_VERSION);
        std::fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn bad_path_is_a_database_error() {
        let err = Core::open("/nonexistent-dir/x/db.sqlite".into()).err().unwrap();
        assert!(matches!(err, CoreError::Database { .. }));
    }
}
