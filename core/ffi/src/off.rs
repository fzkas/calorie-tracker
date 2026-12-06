//! Barcodes and Open Food Facts. The app makes the HTTP requests (URLs and User-Agent come from here)
//! and passes the response text in; parsing and saving happen here.

use ct_providers::off::{self, OffProduct, PartialNutrients};

use crate::food_log::{FoodView, ServingView, food_view_in, search_doc};
use crate::{Core, CoreError};

/// Nutrients per 100 g from OFF; any may be missing.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PartialValues {
    pub kcal: Option<f64>,
    pub protein: Option<f64>,
    pub carbs: Option<f64>,
    pub fat: Option<f64>,
    pub fiber: Option<f64>,
    pub sugar: Option<f64>,
    pub sat_fat: Option<f64>,
    pub salt: Option<f64>,
}

impl From<&PartialNutrients> for PartialValues {
    fn from(n: &PartialNutrients) -> Self {
        Self {
            kcal: n.kcal,
            protein: n.protein,
            carbs: n.carbs,
            fat: n.fat,
            fiber: n.fiber,
            sugar: n.sugar,
            sat_fat: n.sat_fat,
            salt: n.salt,
        }
    }
}

/// An Open Food Facts product, not saved yet.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct OffFoodView {
    pub barcode: String,
    pub name: String,
    /// The name in the UI language, if OFF has a different one.
    pub local_name: Option<String>,
    pub brand: Option<String>,
    pub serving: Option<ServingView>,
    pub per_100g: PartialValues,
    /// Has a name, energy, protein, carbs and fat: can be saved and logged directly. Otherwise the user
    /// completes it in the food editor.
    pub complete: bool,
}

fn off_view(p: &OffProduct, lang: &str) -> OffFoodView {
    OffFoodView {
        barcode: p.code.clone(),
        name: p.name.clone(),
        local_name: p.names.iter().find(|(l, _)| l == lang).map(|(_, n)| n.clone()),
        brand: p.brand.clone(),
        serving: p.serving.as_ref().map(|s| ServingView {
            label: s.label.clone(),
            grams: s.grams,
        }),
        per_100g: (&p.per_100g).into(),
        complete: p.food_data().is_some(),
    }
}

fn bad_response() -> CoreError {
    CoreError::Invalid {
        field: "off_response".into(),
    }
}

/// A valid retail barcode from scanned or typed text (EAN-13/8, UPC-A as EAN-13), or `None`.
#[uniffi::export]
pub fn normalize_barcode(text: String) -> Option<String> {
    ct_domain::barcode::normalize(&text)
}

#[uniffi::export]
pub fn off_product_url(barcode: String) -> String {
    off::product_url(&barcode)
}

#[uniffi::export]
pub fn off_search_url(query: String) -> String {
    off::search_url(&query)
}

/// The User-Agent header Open Food Facts asks every app to send.
#[uniffi::export]
pub fn off_user_agent() -> String {
    off::USER_AGENT.to_string()
}

#[uniffi::export]
impl Core {
    /// A saved food with this barcode (yours or an earlier OFF lookup), if any.
    pub fn food_by_barcode(&self, barcode: String) -> Result<Option<FoodView>, CoreError> {
        let store = self.store();
        match store.food_by_barcode(&barcode)? {
            Some(f) => Ok(Some(food_view_in(&store, &self.lang(), f)?)),
            None => Ok(None),
        }
    }

    /// Reads an OFF barcode-lookup response. `None`: OFF doesn't know the product.
    pub fn read_off_product(&self, json: String) -> Result<Option<OffFoodView>, CoreError> {
        let Some(p) = off::parse_product(&json).map_err(|_| bad_response())? else {
            return Ok(None);
        };
        let view = off_view(&p, &self.lang());
        self.off_cache().insert(p.code.clone(), p);
        Ok(Some(view))
    }

    /// Reads an OFF search response.
    pub fn read_off_search(&self, json: String) -> Result<Vec<OffFoodView>, CoreError> {
        let found = off::parse_search(&json).map_err(|_| bad_response())?;
        let lang = self.lang();
        let mut cache = self.off_cache();
        Ok(found
            .into_iter()
            .map(|p| {
                let view = off_view(&p, &lang);
                cache.insert(p.code.clone(), p);
                view
            })
            .collect())
    }

    /// Saves a complete OFF product read earlier, so it can be logged and works offline from now on.
    /// If a food with this barcode already exists, that one is returned. Returns the food's id.
    pub fn save_off_food(&self, barcode: String) -> Result<i64, CoreError> {
        let p = self
            .off_cache()
            .get(&barcode)
            .cloned()
            .ok_or(CoreError::NotFound)?;
        let data = p.food_data().ok_or(CoreError::Invalid {
            field: "incomplete".into(),
        })?;
        let store = self.store();
        if let Some(existing) = store.food_by_barcode(&barcode)? {
            return Ok(existing.id);
        }
        let id = store.in_transaction(|s| s.upsert_source_food(&data, &p.names))?;
        if let Some(index) = self.index().as_mut()
            && let Some(row) = store.search_rows(Some(id))?.pop()
        {
            index.upsert(search_doc(row));
        }
        Ok(id)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tests::temp_core;

    const PRODUCT: &str = include_str!("../../providers/tests/fixtures/off_product.json");
    const SEARCH: &str = include_str!("../../providers/tests/fixtures/off_search.json");

    #[test]
    fn lookup_save_and_find_again() {
        let (core, _dir) = temp_core("off");
        assert_eq!(
            normalize_barcode("5998200750151".into()).as_deref(),
            Some("5998200750151")
        );
        assert_eq!(normalize_barcode("123".into()), None);
        assert!(core.food_by_barcode("5998200750151".into()).unwrap().is_none());

        core.set_language("en".into());
        let off = core.read_off_product(PRODUCT.into()).unwrap().unwrap();
        assert!(off.complete);
        assert_eq!(off.local_name.as_deref(), Some("Turo rudi"));
        assert_eq!(off.serving.as_ref().unwrap().grams, 35.0);

        let id = core.save_off_food(off.barcode.clone()).unwrap();
        let saved = core.food_by_barcode("5998200750151".into()).unwrap().unwrap();
        assert_eq!(saved.id, id);
        assert_eq!(saved.source, crate::Source::OpenFoodFacts);
        assert_eq!(saved.local_name.as_deref(), Some("Turo rudi"));
        assert_eq!(core.save_off_food(off.barcode).unwrap(), id); // no duplicate
        assert_eq!(core.search_foods("turo rudi".into()).unwrap()[0].id, id);
    }

    #[test]
    fn incomplete_and_unknown() {
        let (core, _dir) = temp_core("off-incomplete");
        let hits = core.read_off_search(SEARCH.into()).unwrap();
        assert_eq!(hits.len(), 2);
        assert!(!hits[1].complete);
        assert!(hits[1].per_100g.kcal.is_some() && hits[1].per_100g.protein.is_none());
        assert!(matches!(
            core.save_off_food(hits[1].barcode.clone()),
            Err(CoreError::Invalid { .. })
        ));
        assert!(matches!(
            core.save_off_food("96385074".into()),
            Err(CoreError::NotFound)
        ));
        assert_eq!(core.read_off_product(r#"{"status":0}"#.into()).unwrap(), None);
        assert!(core.read_off_product("<html>".into()).is_err());
    }
}
