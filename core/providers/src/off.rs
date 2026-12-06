//! Open Food Facts (<https://openfoodfacts.org>): a crowd-sourced database of packaged foods, under the ODbL.
//!
//! - Barcode lookup: `GET` [`product_url`], parse with [`parse_product`].
//! - Text search (only when the user asks; OFF allows ~10 searches a minute): `GET` [`search_url`],
//!   parse with [`parse_search`].
//!
//! Every request must send [`USER_AGENT`] (OFF asks apps to identify themselves).

use ct_domain::Nutrients;
use ct_domain::model::{FoodData, FoodSource, Serving};
use serde_json::Value;

pub const USER_AGENT: &str = "CalorieTracker/0.1 (open-source Android app, local-first)";

/// Only the fields the app uses, to keep responses small.
const FIELDS: &str = "code,product_name,product_name_hu,product_name_en,generic_name,brands,nutriments,\
    serving_size,serving_quantity";

pub fn product_url(barcode: &str) -> String {
    format!(
        "https://world.openfoodfacts.org/api/v2/product/{}.json?fields={FIELDS}",
        encode(barcode)
    )
}

pub fn search_url(query: &str) -> String {
    format!(
        "https://search.openfoodfacts.org/search?q={}&page_size=20&fields={FIELDS}",
        encode(query.trim())
    )
}

/// Nutrients per 100 g; any of them may be missing in OFF.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct PartialNutrients {
    pub kcal: Option<f64>,
    pub protein: Option<f64>,
    pub carbs: Option<f64>,
    pub fat: Option<f64>,
    pub fiber: Option<f64>,
    pub sugar: Option<f64>,
    pub sat_fat: Option<f64>,
    pub salt: Option<f64>,
}

impl PartialNutrients {
    /// All four required values present and none negative.
    pub fn complete(&self) -> Option<Nutrients> {
        let n = Nutrients {
            kcal: self.kcal?,
            protein: self.protein?,
            carbs: self.carbs?,
            fat: self.fat?,
            fiber: self.fiber,
            sugar: self.sugar,
            sat_fat: self.sat_fat,
            salt: self.salt,
        };
        let ok = |v: f64| v.is_finite() && v >= 0.0;
        let all = [n.kcal, n.protein, n.carbs, n.fat];
        let opt = [n.fiber, n.sugar, n.sat_fat, n.salt];
        (all.into_iter().all(ok) && opt.into_iter().flatten().all(ok)).then_some(n)
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct OffProduct {
    pub code: String,
    /// The product's main name (may be empty when OFF has none).
    pub name: String,
    /// Names in other languages that differ from `name`: (language, name).
    pub names: Vec<(String, String)>,
    pub brand: Option<String>,
    pub serving: Option<Serving>,
    pub per_100g: PartialNutrients,
}

impl OffProduct {
    /// The product as a food, if it has a name and the four required nutrients.
    pub fn food_data(&self) -> Option<FoodData> {
        if self.name.trim().is_empty() {
            return None;
        }
        Some(FoodData {
            name: self.name.trim().to_string(),
            brand: self.brand.clone(),
            barcode: Some(self.code.clone()),
            source: FoodSource::OpenFoodFacts,
            source_id: Some(self.code.clone()),
            per_100g: self.per_100g.complete()?,
            prep_state: None,
            servings: self.serving.iter().cloned().collect(),
            verified: false,
        })
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParseError;

/// A barcode lookup response. `Ok(None)`: OFF doesn't know the product.
pub fn parse_product(json: &str) -> Result<Option<OffProduct>, ParseError> {
    let v: Value = serde_json::from_str(json).map_err(|_| ParseError)?;
    if v.get("status").and_then(number) != Some(1.0) {
        return Ok(None);
    }
    Ok(v.get("product").and_then(product))
}

/// A search response: products with a name, in OFF's order (best match first).
pub fn parse_search(json: &str) -> Result<Vec<OffProduct>, ParseError> {
    let v: Value = serde_json::from_str(json).map_err(|_| ParseError)?;
    let hits = v.get("hits").and_then(Value::as_array).ok_or(ParseError)?;
    Ok(hits
        .iter()
        .filter_map(product)
        .filter(|p| !p.name.is_empty())
        .collect())
}

fn product(p: &Value) -> Option<OffProduct> {
    let code = ct_domain::barcode::normalize(&text(p.get("code"))?)?;
    let n = p.get("nutriments");
    let get = |k: &str| n.and_then(|n| n.get(k)).and_then(number);
    let kcal = get("energy-kcal_100g").or_else(|| get("energy-kj_100g").map(|kj| kj / 4.184));
    let salt = get("salt_100g").or_else(|| get("sodium_100g").map(|na| na * 2.5));

    let main = text(p.get("product_name"));
    let en = text(p.get("product_name_en"));
    let hu = text(p.get("product_name_hu"));
    let name = main
        .clone()
        .or_else(|| en.clone())
        .or_else(|| hu.clone())
        .or_else(|| text(p.get("generic_name")))
        .unwrap_or_default();
    let mut names = Vec::new();
    for (lang, n) in [("hu", hu), ("en", en)] {
        if let Some(n) = n.filter(|n| *n != name) {
            names.push((lang.to_string(), n));
        }
    }

    let serving = match (
        text(p.get("serving_size")),
        p.get("serving_quantity").and_then(number),
    ) {
        (Some(label), Some(grams)) if grams > 0.0 && grams.is_finite() => Some(Serving {
            label: serving_label(&label),
            grams,
        }),
        _ => None,
    };
    Some(OffProduct {
        code,
        name,
        names,
        brand: brand(p.get("brands")),
        serving,
        per_100g: PartialNutrients {
            kcal,
            protein: get("proteins_100g"),
            carbs: get("carbohydrates_100g"),
            fat: get("fat_100g"),
            fiber: get("fiber_100g"),
            sugar: get("sugars_100g"),
            sat_fat: get("saturated-fat_100g"),
            salt,
        },
    })
}

/// "1 bar (35 g)" → "bar"; "2 biscuits (25g)" → "2 biscuits"; "30 g" → "serving". The app shows the
/// grams next to the label itself, and translates common words like "serving".
fn serving_label(raw: &str) -> String {
    let is_weight = |s: &str| {
        let s = s.trim().to_lowercase().replace(' ', "");
        let unit = s.trim_start_matches(|c: char| c.is_ascii_digit() || c == '.' || c == ',');
        unit.len() < s.len() && matches!(unit, "g" | "gr" | "ml" | "cl" | "l" | "kg" | "oz")
    };
    // Drop parenthesised weights: "1 bar (35 g)".
    let mut out = String::new();
    let mut rest = raw;
    while let Some(open) = rest.find('(') {
        let Some(close) = rest[open..].find(')') else {
            break;
        };
        let inner = &rest[open + 1..open + close];
        out.push_str(&rest[..open]);
        if !is_weight(inner) {
            out.push_str(&rest[open..=open + close]);
        }
        rest = &rest[open + close + 1..];
    }
    out.push_str(rest);
    let mut label = out.split_whitespace().collect::<Vec<_>>().join(" ");
    if let Some(one) = label.strip_prefix("1 ") {
        label = one.to_string();
    }
    if label.is_empty() || is_weight(&label) {
        "serving".to_string()
    } else {
        label
    }
}

/// Numbers come as JSON numbers or as strings ("12,5" too).
fn number(v: &Value) -> Option<f64> {
    match v {
        Value::Number(n) => n.as_f64(),
        Value::String(s) => s.trim().replace(',', ".").parse().ok(),
        _ => None,
    }
    .filter(|x: &f64| x.is_finite())
}

/// Non-empty trimmed text.
fn text(v: Option<&Value>) -> Option<String> {
    let s = match v? {
        Value::String(s) => s.trim().to_string(),
        Value::Number(n) => n.to_string(),
        _ => return None,
    };
    (!s.is_empty()).then_some(s)
}

/// The first brand: "A, B" (product API) or ["xx:A", "B"] (search API, with language prefixes).
fn brand(v: Option<&Value>) -> Option<String> {
    let first = match v? {
        Value::String(s) => s.split(',').next()?.trim().to_string(),
        Value::Array(a) => text(a.first())?,
        _ => return None,
    };
    let b = match first.split_once(':') {
        Some((prefix, rest)) if prefix.len() == 2 && prefix.chars().all(|c| c.is_ascii_lowercase()) => rest,
        _ => &first,
    };
    let b = b.trim();
    (!b.is_empty()).then(|| b.to_string())
}

/// Percent-encodes a URL query value (UTF-8; letters, digits and `-_.~` stay as they are).
fn encode(s: &str) -> String {
    let mut out = String::new();
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || b"-_.~".contains(&b) {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const PRODUCT: &str = include_str!("../tests/fixtures/off_product.json");
    const SEARCH: &str = include_str!("../tests/fixtures/off_search.json");

    #[test]
    fn product_lookup() {
        let p = parse_product(PRODUCT).unwrap().unwrap();
        assert_eq!(p.code, "5998200750151");
        assert_eq!(p.name, "Túró Rudi");
        assert_eq!(p.names, vec![("en".to_string(), "Turo rudi".to_string())]);
        assert_eq!(p.brand.as_deref(), Some("Zero cukor"));
        assert_eq!(
            p.serving,
            Some(Serving {
                label: "bar".into(),
                grams: 35.0
            })
        );
        let f = p.food_data().unwrap();
        assert_eq!(f.per_100g.kcal, 295.0);
        assert_eq!(f.per_100g.fiber, Some(4.5));
        assert_eq!(f.per_100g.salt, Some(0.1375));
        assert_eq!(f.barcode.as_deref(), Some("5998200750151"));
        assert_eq!(f.source, FoodSource::OpenFoodFacts);
        assert!(!f.verified);
    }

    #[test]
    fn not_found_and_garbage() {
        assert_eq!(
            parse_product(r#"{"code":"5998200401019","status":0,"status_verbose":"product not found"}"#),
            Ok(None)
        );
        assert_eq!(parse_product("<!DOCTYPE html>"), Err(ParseError));
        assert_eq!(parse_search(r#"{"hits":[],"count":0}"#), Ok(vec![]));
        assert_eq!(parse_search(r#"{"error":"x"}"#), Err(ParseError));
    }

    #[test]
    fn search_results_brands_and_missing_values() {
        let hits = parse_search(SEARCH).unwrap();
        assert_eq!(hits.len(), 2); // the third hit has no name
        assert_eq!(hits[0].brand.as_deref(), Some("Zero cukor")); // "xx:" prefix removed
        assert_eq!(hits[1].brand.as_deref(), Some("pottyos"));
        assert!(hits[1].serving.is_none());
        // kJ only, as a string with a decimal comma; sodium instead of salt.
        assert!((hits[1].per_100g.kcal.unwrap() - 1473.0 / 4.184).abs() < 0.01);
        assert_eq!(hits[1].per_100g.salt, Some(0.055 * 2.5));
        assert_eq!(hits[1].per_100g.protein, None);
        assert!(hits[1].food_data().is_none()); // incomplete: the user fills in the rest
    }

    #[test]
    fn serving_labels() {
        assert_eq!(serving_label("1 bar (35 g)"), "bar");
        assert_eq!(serving_label("2 biscuits (25g)"), "2 biscuits");
        assert_eq!(serving_label("30 g"), "serving");
        assert_eq!(serving_label("250ml"), "serving");
        assert_eq!(serving_label("1 slice (approx. 25 g)"), "slice (approx. 25 g)");
        assert_eq!(serving_label("1 portion"), "portion");
    }

    #[test]
    fn urls() {
        assert!(
            product_url("5998200750151").starts_with(
                "https://world.openfoodfacts.org/api/v2/product/5998200750151.json?fields=code,"
            )
        );
        assert!(
            search_url(" túró rudi ")
                .starts_with("https://search.openfoodfacts.org/search?q=t%C3%BAr%C3%B3%20rudi&")
        );
    }
}
