//! Pure domain logic for the calorie tracker. No I/O, no database, no clock.
//!
//! Every calculation returns a result struct that carries its inputs and intermediate
//! values, so the UI can show *how* a number was calculated (product principle 4).
//! Functions never return user-facing sentences: the UI owns all text (i18n).

pub mod adaptive;
pub mod barcode;
pub mod day;
pub mod energy;
pub mod macros;
pub mod model;
pub mod nutrients;
pub mod plausibility;
pub mod recipe;
pub mod text;
pub mod trend;
pub mod units;

pub use day::Day;
pub use nutrients::Nutrients;
