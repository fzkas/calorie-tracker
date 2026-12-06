//! Data from outside the app: Open Food Facts (USDA is bundled, see tools/usda-import) and the GitHub
//! release check for in-app updates.
//!
//! The app does the HTTP request (Android has HTTPS built in; Rust would need a TLS library) and hands
//! the response text here. Everything that decides *what* the data means is in Rust and tested.

pub mod github;
pub mod off;
