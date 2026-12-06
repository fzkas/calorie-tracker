use std::fmt;

#[derive(Debug)]
pub enum Error {
    Sqlite(rusqlite::Error),
    /// The database was written by a newer app version. We refuse to touch it so no data is lost.
    SchemaTooNew {
        found: u32,
        supported: u32,
    },
    NotFound,
    /// A value the store refuses to save (e.g. grams ≤ 0). The string names the field.
    Invalid(&'static str),
    /// Can't delete: something still uses it (e.g. a food that is a recipe ingredient).
    InUse,
}

pub type Result<T> = std::result::Result<T, Error>;

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Sqlite(e) => write!(f, "database error: {e}"),
            Error::SchemaTooNew { found, supported } => {
                write!(
                    f,
                    "database schema v{found} is newer than this app supports (v{supported})"
                )
            }
            Error::NotFound => write!(f, "not found"),
            Error::Invalid(field) => write!(f, "invalid value: {field}"),
            Error::InUse => write!(f, "still in use"),
        }
    }
}

impl std::error::Error for Error {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Error::Sqlite(e) => Some(e),
            _ => None,
        }
    }
}

impl From<rusqlite::Error> for Error {
    fn from(e: rusqlite::Error) -> Self {
        match e {
            rusqlite::Error::QueryReturnedNoRows => Error::NotFound,
            e => Error::Sqlite(e),
        }
    }
}
