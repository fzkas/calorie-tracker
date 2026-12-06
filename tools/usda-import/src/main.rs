//! Converts USDA FoodData Central "SR Legacy" CSV files into `android/app/src/main/assets/usda/`.
//!
//! Usage: `cargo run -p usda-import -- <folder with food.csv etc.> [aliases.tsv] [out dir]`
//! (`scripts/usda-import.sh` downloads the data and runs this with the right paths.)
//!
//! What it does:
//! - keeps energy, protein, fat, carbohydrate, fiber, sugars, saturated fat and sodium (→ salt = Na × 2.5);
//! - converts carbohydrate to the EU convention: USDA's "by difference" includes fiber, EU labels don't,
//!   so carbs = by-difference − fiber;
//! - turns portions into servings ("1 slice" = 25 g), skipping ounce/pound portions (grams are better);
//! - marks foods raw/cooked from their description;
//! - adds Hungarian names from the alias file (`fdc_id<TAB>name|other name<TAB># English description`).
//!
//! The output is `foods.json` plus `version.txt` (a hash of the content, so the app re-imports only when
//! the data changed).

use std::collections::{BTreeMap, HashMap, HashSet};
use std::error::Error;
use std::fs;
use std::path::{Path, PathBuf};

use serde::Serialize;

type Res<T> = Result<T, Box<dyn Error>>;

/// Must match `UsdaFood` in core/ffi/src/usda.rs.
#[derive(Serialize)]
struct OutFood {
    id: String,
    name: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    prep: Option<&'static str>,
    /// kcal, protein, carbs, fat, fiber, sugar, saturated fat, salt (per 100 g).
    n: [Option<f64>; 8],
    #[serde(skip_serializing_if = "Vec::is_empty")]
    s: Vec<(String, f64)>,
    #[serde(skip_serializing_if = "Vec::is_empty")]
    hu: Vec<String>,
}

#[derive(Serialize)]
struct OutFile {
    source: &'static str,
    foods: Vec<OutFood>,
}

const ENERGY: &str = "1008";
const PROTEIN: &str = "1003";
const FAT: &str = "1004";
const CARBS: &str = "1005";
const FIBER: &str = "1079";
const SUGAR: &str = "2000";
const SAT_FAT: &str = "1258";
const SODIUM: &str = "1093";
const WANTED: [&str; 8] = [ENERGY, PROTEIN, FAT, CARBS, FIBER, SUGAR, SAT_FAT, SODIUM];

/// Baby foods and lab reference materials are not useful in a personal tracker.
const SKIP_CATEGORIES: [&str; 2] = ["3", "27"];

fn reader(dir: &Path, file: &str) -> Res<csv::Reader<fs::File>> {
    let path = dir.join(file);
    Ok(csv::Reader::from_path(&path).map_err(|e| format!("{}: {e}", path.display()))?)
}

fn round(v: f64, places: i32) -> f64 {
    let f = 10f64.powi(places);
    (v * f).round() / f
}

fn prep_of(description: &str) -> Option<&'static str> {
    let words: Vec<String> = description
        .to_lowercase()
        .split(|c: char| !c.is_alphanumeric())
        .map(String::from)
        .collect();
    let has = |w: &str| words.iter().any(|x| x == w);
    const COOKED: [&str; 14] = [
        "cooked",
        "boiled",
        "baked",
        "roasted",
        "fried",
        "grilled",
        "broiled",
        "braised",
        "steamed",
        "stewed",
        "simmered",
        "microwaved",
        "toasted",
        "poached",
    ];
    if has("raw") {
        Some("raw")
    } else if COOKED.iter().any(|w| has(w)) {
        Some("cooked")
    } else {
        None
    }
}

fn portion_label(amount: &str, modifier: &str) -> Option<String> {
    let m = modifier.trim();
    let lower = m.to_lowercase();
    if m.is_empty()
        || lower.contains("yield from")
        || lower.split(|c: char| !c.is_alphanumeric()).any(|w| w == "lb")
    {
        return None;
    }
    let first = lower.split([' ', ',', '(']).next().unwrap_or("");
    if matches!(first, "oz" | "fl" | "lb" | "ounce" | "ounces" | "pound") {
        return None;
    }
    let amount: f64 = amount.parse().ok()?;
    if amount == 1.0 {
        return Some(m.to_string()); // "slice", so the app shows "2 × slice" rather than "2 × 1 slice"
    }
    let amount = if amount.fract() == 0.0 {
        format!("{amount:.0}")
    } else {
        format!("{}", round(amount, 2))
    };
    Some(format!("{amount} {m}"))
}

fn read_aliases(path: &Path) -> Res<HashMap<String, Vec<String>>> {
    let mut out: HashMap<String, Vec<String>> = HashMap::new();
    for (no, line) in fs::read_to_string(path)?.lines().enumerate() {
        let line = line.trim_end();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let mut parts = line.split('\t');
        let (Some(id), Some(names)) = (parts.next(), parts.next()) else {
            return Err(format!("{}:{}: expected fdc_id<TAB>names", path.display(), no + 1).into());
        };
        let names = names
            .split('|')
            .map(|n| n.trim().to_string())
            .filter(|n| !n.is_empty());
        out.entry(id.trim().to_string()).or_default().extend(names);
    }
    Ok(out)
}

fn fnv1a(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325, |h, b| {
        (h ^ u64::from(*b)).wrapping_mul(0x100000001b3)
    })
}

fn main() -> Res<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let Some(dir) = args.first().map(PathBuf::from) else {
        return Err("usage: usda-import <sr legacy csv folder> [aliases.tsv] [out dir]".into());
    };
    let aliases = match args.get(1) {
        Some(p) => read_aliases(Path::new(p))?,
        None => HashMap::new(),
    };
    let out_dir = PathBuf::from(
        args.get(2)
            .map_or("android/app/src/main/assets/usda", String::as_str),
    );

    // food.csv: fdc_id, data_type, description, food_category_id, publication_date
    let mut foods: BTreeMap<u64, (String, String)> = BTreeMap::new();
    for rec in reader(&dir, "food.csv")?.records() {
        let r = rec?;
        if SKIP_CATEGORIES.contains(&&r[3]) {
            continue;
        }
        // A note about a US school-food program, not part of the food's name.
        let name = r[2].replace(" (Includes foods for USDA's Food Distribution Program)", "");
        foods.insert(r[0].parse()?, (r[0].to_string(), name.trim().to_string()));
    }

    // food_nutrient.csv: id, fdc_id, nutrient_id, amount, ...
    let mut nutrients: HashMap<u64, HashMap<&'static str, f64>> = HashMap::new();
    for rec in reader(&dir, "food_nutrient.csv")?.records() {
        let r = rec?;
        let Some(&key) = WANTED.iter().find(|k| **k == &r[2]) else {
            continue;
        };
        let id: u64 = r[1].parse()?;
        if let Ok(v) = r[3].parse::<f64>() {
            nutrients.entry(id).or_default().insert(key, v);
        }
    }

    // food_portion.csv: id, fdc_id, seq_num, amount, measure_unit_id, portion_description, modifier,
    // gram_weight, ...
    let mut portions: HashMap<u64, Vec<(u32, String, f64)>> = HashMap::new();
    for rec in reader(&dir, "food_portion.csv")?.records() {
        let r = rec?;
        let Ok(grams) = r[7].parse::<f64>() else { continue };
        if grams <= 0.0 {
            continue;
        }
        if let Some(label) = portion_label(&r[3], &r[6]) {
            let seq = r[2].parse().unwrap_or(0);
            portions
                .entry(r[1].parse()?)
                .or_default()
                .push((seq, label, round(grams, 1)));
        }
    }

    let (mut skipped, mut alias_count) = (0, 0);
    let mut used_aliases = HashSet::new();
    let mut out = Vec::new();
    for (id, (fdc, name)) in &foods {
        let n = nutrients.get(id);
        let get = |k: &str| n.and_then(|m| m.get(k)).copied();
        let (Some(kcal), Some(protein), Some(fat)) = (get(ENERGY), get(PROTEIN), get(FAT)) else {
            skipped += 1;
            continue;
        };
        let fiber = get(FIBER);
        let carbs = (get(CARBS).unwrap_or(0.0) - fiber.unwrap_or(0.0)).max(0.0);
        let salt = get(SODIUM).map(|mg| mg * 2.5 / 1000.0);
        let mut servings = portions.remove(id).unwrap_or_default();
        servings.sort_by_key(|p| p.0);
        let mut seen = HashSet::new();
        servings.retain(|p| seen.insert(p.1.clone()));
        let hu = aliases.get(fdc).cloned().unwrap_or_default();
        if !hu.is_empty() {
            used_aliases.insert(fdc.clone());
            alias_count += hu.len();
        }
        out.push(OutFood {
            id: fdc.clone(),
            name: name.clone(),
            prep: prep_of(name),
            n: [
                Some(round(kcal, 1)),
                Some(round(protein, 2)),
                Some(round(carbs, 2)),
                Some(round(fat, 2)),
                fiber.map(|v| round(v, 2)),
                get(SUGAR).map(|v| round(v, 2)),
                get(SAT_FAT).map(|v| round(v, 2)),
                salt.map(|v| round(v, 3)),
            ],
            s: servings.into_iter().map(|(_, l, g)| (l, g)).collect(),
            hu,
        });
    }
    for id in aliases.keys().filter(|id| !used_aliases.contains(*id)) {
        eprintln!("warning: alias for unknown or skipped food {id}");
    }

    let json = serde_json::to_string(&OutFile {
        source: "USDA FoodData Central, SR Legacy (April 2018), public domain",
        foods: out,
    })?;
    fs::create_dir_all(&out_dir)?;
    fs::write(out_dir.join("foods.json"), &json)?;
    let version = format!("sr-legacy-2018-04-{:016x}", fnv1a(json.as_bytes()));
    fs::write(out_dir.join("version.txt"), &version)?;
    println!(
        "{} foods ({} skipped: no energy/protein/fat), {} Hungarian names, {} KB → {} ({version})",
        foods.len() - skipped,
        skipped,
        alias_count,
        json.len() / 1024,
        out_dir.display()
    );
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prep_and_portions() {
        assert_eq!(prep_of("Bread, rye"), None);
        assert_eq!(prep_of("Egg, whole, raw, fresh"), Some("raw"));
        assert_eq!(
            prep_of("Rice, white, long-grain, regular, cooked"),
            Some("cooked")
        );
        assert_eq!(
            prep_of("Chicken, broilers or fryers, breast, meat only, roasted"),
            Some("cooked")
        );
        assert_eq!(portion_label("1", "slice"), Some("slice".into()));
        assert_eq!(portion_label("2", "slices"), Some("2 slices".into()));
        assert_eq!(
            portion_label("0.5", "cup, chopped"),
            Some("0.5 cup, chopped".into())
        );
        assert_eq!(portion_label("1", "oz"), None);
        assert_eq!(portion_label("1", "fl oz"), None);
        assert_eq!(
            portion_label("3", "piece, cooked (yield from 1 lb raw meat)"),
            None
        );
        assert_eq!(portion_label("1", ""), None);
        assert_eq!(portion_label("1", "bulb"), Some("bulb".into()));
    }
}
