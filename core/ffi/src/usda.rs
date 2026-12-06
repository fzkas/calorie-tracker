//! The bundled USDA food database (built by tools/usda-import) and the UI language.

use ct_domain::Nutrients;
use ct_domain::model::{FoodData, FoodSource, PrepState, Serving};
use serde::Deserialize;

use crate::{Core, CoreError};

/// `foods.json` as written by tools/usda-import (keep the two in step).
#[derive(Deserialize)]
struct UsdaFile {
    foods: Vec<UsdaFood>,
}

#[derive(Deserialize)]
struct UsdaFood {
    id: String,
    name: String,
    #[serde(default)]
    prep: Option<String>,
    /// kcal, protein, carbs, fat, fiber, sugar, saturated fat, salt per 100 g.
    n: [Option<f64>; 8],
    #[serde(default)]
    s: Vec<(String, f64)>,
    #[serde(default)]
    hu: Vec<String>,
}

const VERSION_KEY: &str = "usda_version";

impl UsdaFood {
    fn into_data(self) -> Option<(FoodData, Vec<(String, String)>)> {
        let [kcal, protein, carbs, fat, fiber, sugar, sat_fat, salt] = self.n;
        let data = FoodData {
            name: self.name,
            brand: None,
            barcode: None,
            source: FoodSource::Usda,
            source_id: Some(self.id),
            per_100g: Nutrients {
                kcal: kcal?,
                protein: protein?,
                carbs: carbs?,
                fat: fat?,
                fiber,
                sugar,
                sat_fat,
                salt,
            },
            prep_state: self.prep.as_deref().and_then(PrepState::from_code),
            servings: self
                .s
                .into_iter()
                .map(|(label, grams)| Serving { label, grams })
                .collect(),
            verified: true,
        };
        let aliases = self.hu.into_iter().map(|n| ("hu".to_string(), n)).collect();
        Some((data, aliases))
    }
}

#[uniffi::export]
impl Core {
    /// The version of the USDA data imported so far (`None` = never imported).
    pub fn usda_version(&self) -> Result<Option<String>, CoreError> {
        Ok(self.store().setting(VERSION_KEY)?)
    }

    /// Imports (or updates) the bundled USDA foods from `foods.json` in one transaction, then records
    /// `version`. Favorites, the user's own names and the log are kept. Returns the number of foods.
    pub fn import_usda(&self, json: String, version: String) -> Result<u32, CoreError> {
        let file: UsdaFile = serde_json::from_str(&json).map_err(|_| CoreError::Invalid {
            field: "usda_json".into(),
        })?;
        let store = self.store();
        let count = store.in_transaction(|s| {
            let mut count = 0;
            for food in file.foods {
                // A food with a broken record is skipped rather than failing the whole import.
                if let Some((data, aliases)) = food.into_data() {
                    match s.upsert_source_food(&data, &aliases) {
                        Ok(_) => count += 1,
                        Err(ct_store::Error::Invalid(_)) => {}
                        Err(e) => return Err(e),
                    }
                }
            }
            s.set_setting(VERSION_KEY, &version)?;
            Ok(count)
        })?;
        *self.index() = None; // rebuilt on the next search
        Ok(count)
    }

    /// Sets the UI language ("en", "hu", ...): food names are shown and logged in it when known.
    pub fn set_language(&self, lang: String) {
        self.set_lang(&lang);
    }
}

#[cfg(test)]
mod tests {
    use crate::tests::temp_core;

    const SAMPLE: &str = r#"{"source":"test","foods":[
        {"id":"172684","name":"Bread, rye","n":[259,8.5,42.1,3.3,5.8,3.85,0.63,1.65],
         "s":[["1 slice",32]],"hu":["rozskenyér","rozsos kenyér"]},
        {"id":"171287","name":"Egg, whole, raw, fresh","prep":"raw","n":[143,12.56,0.72,9.51,0,0.37,3.13,0.355]},
        {"id":"1","name":"Broken","n":[null,1,1,1,null,null,null,null]}
    ]}"#;

    #[test]
    fn import_search_local_names_and_reimport() {
        let (core, _dir) = temp_core("usda");
        assert_eq!(core.usda_version().unwrap(), None);
        assert_eq!(core.import_usda(SAMPLE.into(), "v1".into()).unwrap(), 2);
        assert_eq!(core.usda_version().unwrap().as_deref(), Some("v1"));

        // English UI: original names; Hungarian names are still searchable.
        let hits = core.search_foods("rozskenyer".into()).unwrap();
        assert_eq!(hits.len(), 1);
        assert_eq!(hits[0].name, "Bread, rye");
        assert_eq!(hits[0].local_name, None);
        assert_eq!(hits[0].servings[0].label, "1 slice");
        assert_eq!(
            core.search_foods("egg raw".into()).unwrap()[0].prep,
            Some(crate::Prep::Raw)
        );

        core.set_language("hu".into());
        let bread = core.search_foods("rye bread".into()).unwrap().remove(0);
        assert_eq!(bread.local_name.as_deref(), Some("rozskenyér"));

        // Logged entries carry the name the user saw.
        let meal = core.meals().unwrap()[0].id;
        let e = core
            .log_food("2026-12-06".into(), meal, bread.id, 64.0, None, None)
            .unwrap();
        assert_eq!(e.label, "rozskenyér");

        // The user's own name wins, is searchable, and survives a re-import.
        core.set_local_name(bread.id, Some("Anyu kenyere".into()))
            .unwrap();
        core.set_favorite(bread.id, true).unwrap();
        assert_eq!(core.search_foods("anyu".into()).unwrap()[0].id, bread.id);
        assert_eq!(core.import_usda(SAMPLE.into(), "v2".into()).unwrap(), 2);
        let again = core.food(bread.id).unwrap();
        assert_eq!(again.local_name.as_deref(), Some("Anyu kenyere"));
        assert!(again.favorite);
        assert_eq!(core.search_foods("anyu".into()).unwrap()[0].id, bread.id);

        assert!(core.import_usda("not json".into(), "v3".into()).is_err());
        assert_eq!(core.usda_version().unwrap().as_deref(), Some("v2"));
    }

    /// The real bundled file imports completely and quickly enough to run at first start.
    #[test]
    fn bundled_file_imports() {
        let dir =
            std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../android/app/src/main/assets/usda");
        let Ok(json) = std::fs::read_to_string(dir.join("foods.json")) else {
            return;
        };
        let (core, _dir) = temp_core("usda-bundled");
        let start = std::time::Instant::now();
        let n = core.import_usda(json, "test".into()).unwrap();
        assert!(n > 7000, "{n}");
        eprintln!("imported {n} foods in {:?}", start.elapsed());
        core.set_language("hu".into());
        let top = core.search_foods("csirkemell".into()).unwrap();
        assert!(top[0].name.starts_with("Chicken"), "{}", top[0].name);
        let start = std::time::Instant::now();
        let hits = core.search_foods("chicken breast".into()).unwrap();
        eprintln!("search with {} results in {:?}", hits.len(), start.elapsed());
        assert!(!hits.is_empty());
        if std::env::var("SHOW_SEARCH").is_ok() {
            for q in [
                "egg", "tojás", "milk", "tej", "csirke", "rice", "banan", "apple", "alma", "kenyér", "bread",
                "turo", "chiken", "paprika", "sajt", "zab",
            ] {
                let names: Vec<String> = core
                    .search_foods(q.into())
                    .unwrap()
                    .into_iter()
                    .take(4)
                    .map(|f| f.local_name.unwrap_or(f.name))
                    .collect();
                eprintln!("{q:8} → {}", names.join(" | "));
            }
        }
    }
}
