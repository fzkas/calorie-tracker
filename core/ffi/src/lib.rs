//! UniFFI facade. Keep this thin: it converts types and forwards to the core crates.
//! Everything exported here becomes Kotlin in the package `app.calorietracker.core`.

uniffi::setup_scaffolding!();

/// Version of the Rust core, shown in the app so you can see the Rust side is loaded.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_matches_cargo() {
        assert_eq!(core_version(), "0.1.0");
    }
}
