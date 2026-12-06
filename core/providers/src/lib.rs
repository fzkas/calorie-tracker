//! Food data sources outside the app. Only Open Food Facts for now (USDA is bundled, see tools/usda-import).
//!
//! The app does the HTTP request (Android has HTTPS built in; Rust would need a TLS library) and hands
//! the response text here. Everything that decides *what* the data means is in Rust and tested.

pub mod off;
