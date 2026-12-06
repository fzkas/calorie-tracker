//! Foods, the food log and the day view: the records Kotlin sees and the `Core` methods behind them.

use std::collections::BTreeSet;

use ct_domain::model::{Food, FoodData, FoodSource, LogEntry, LogSource, Meal, MealKind, PrepState, Serving};
use ct_domain::plausibility::{self, Issue};
use ct_domain::{Day, Nutrients};

use ct_store::Store;

use crate::{Core, CoreError, DailyTargets, parse_day};

// ---------- records ----------

/// kcal plus nutrients in grams. Per 100 g on foods, absolute amounts on log entries and totals.
#[derive(Debug, Clone, Copy, PartialEq, Default, uniffi::Record)]
pub struct NutrientValues {
    pub kcal: f64,
    pub protein: f64,
    pub carbs: f64,
    pub fat: f64,
    pub fiber: Option<f64>,
    pub sugar: Option<f64>,
    pub sat_fat: Option<f64>,
    pub salt: Option<f64>,
}

impl From<Nutrients> for NutrientValues {
    fn from(n: Nutrients) -> Self {
        NutrientValues {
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

impl From<NutrientValues> for Nutrients {
    fn from(n: NutrientValues) -> Self {
        Nutrients {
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

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Source {
    User,
    Usda,
    OpenFoodFacts,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Prep {
    Raw,
    Cooked,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ServingView {
    pub label: String,
    pub grams: f64,
}

/// A data-quality warning about a food. Shown as a neutral note; never blocks saving.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum FoodIssue {
    EnergyMismatch { stated: f64, computed: f64 },
    MacrosExceed100g { total_g: f64 },
    EnergyTooHigh { kcal: f64 },
    NegativeValue,
    SugarExceedsCarbs,
    SatFatExceedsFat,
    PerServingWithoutSize,
}

impl From<Issue> for FoodIssue {
    fn from(i: Issue) -> Self {
        match i {
            Issue::EnergyMismatch { stated, computed } => FoodIssue::EnergyMismatch { stated, computed },
            Issue::MacrosExceed100g { total_g } => FoodIssue::MacrosExceed100g { total_g },
            Issue::EnergyTooHigh { kcal } => FoodIssue::EnergyTooHigh { kcal },
            Issue::NegativeValue => FoodIssue::NegativeValue,
            Issue::SugarExceedsCarbs => FoodIssue::SugarExceedsCarbs,
            Issue::SatFatExceedsFat => FoodIssue::SatFatExceedsFat,
            Issue::PerServingWithoutSize => FoodIssue::PerServingWithoutSize,
        }
    }
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FoodView {
    pub id: i64,
    pub name: String,
    /// The name in the UI language (the user's own name, or a bundled translation), if there is one.
    /// Show this instead of `name` when present.
    pub local_name: Option<String>,
    pub brand: Option<String>,
    pub barcode: Option<String>,
    pub source: Source,
    pub prep: Option<Prep>,
    pub per_100g: NutrientValues,
    pub servings: Vec<ServingView>,
    pub favorite: bool,
    pub verified: bool,
    pub issues: Vec<FoodIssue>,
}

/// What the food editor sends. Values may be per serving: they're converted to per 100 g.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct FoodInput {
    pub name: String,
    pub brand: Option<String>,
    pub barcode: Option<String>,
    pub prep: Option<Prep>,
    /// The amount the nutrient values refer to: 100 for "per 100 g", or a serving size in grams.
    pub values_per_grams: f64,
    pub nutrients: NutrientValues,
    pub servings: Vec<ServingView>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RecentFoodView {
    pub food: FoodView,
    pub last_grams: f64,
    pub last_serving_label: Option<String>,
    pub last_serving_count: Option<f64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum MealKindView {
    Breakfast,
    Lunch,
    Dinner,
    Snacks,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MealView {
    pub id: i64,
    /// Built-in meal (translated by the UI) or `None` for a user meal.
    pub kind: Option<MealKindView>,
    /// Overrides the translated name when set.
    pub custom_name: Option<String>,
    pub archived: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum EntryKind {
    Food,
    Recipe,
    QuickAdd,
}

/// A log entry. Pass it back unchanged to `restore_entry` to undo a delete, edit or move.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct LogEntryView {
    pub id: i64,
    pub day: String,
    pub meal_id: i64,
    pub kind: EntryKind,
    pub food_id: Option<i64>,
    pub recipe_id: Option<i64>,
    pub label: String,
    pub grams: Option<f64>,
    pub serving_label: Option<String>,
    pub serving_count: Option<f64>,
    pub nutrients: NutrientValues,
    pub position: i64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MealLog {
    pub meal: MealView,
    pub entries: Vec<LogEntryView>,
    pub totals: NutrientValues,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DayLog {
    pub day: String,
    /// Active meals plus any archived meal that has entries on this day, in display order.
    pub meals: Vec<MealLog>,
    pub totals: NutrientValues,
    pub targets: Option<DailyTargets>,
}

// ---------- conversions ----------

/// A food as the UI sees it, with its name in `lang`.
pub(crate) fn food_view_in(store: &Store, lang: &str, f: Food) -> Result<FoodView, CoreError> {
    let local_name = store.local_name(f.id, lang)?;
    Ok(FoodView {
        local_name,
        ..food_view(f)
    })
}

fn food_view(f: Food) -> FoodView {
    let issues = plausibility::check_per_100g(&f.data.per_100g)
        .into_iter()
        .map(Into::into)
        .collect();
    FoodView {
        id: f.id,
        name: f.data.name,
        local_name: None,
        brand: f.data.brand,
        barcode: f.data.barcode,
        source: match f.data.source {
            FoodSource::User => Source::User,
            FoodSource::Usda => Source::Usda,
            FoodSource::OpenFoodFacts => Source::OpenFoodFacts,
        },
        prep: f.data.prep_state.map(|p| match p {
            PrepState::Raw => Prep::Raw,
            PrepState::Cooked => Prep::Cooked,
        }),
        per_100g: f.data.per_100g.into(),
        servings: f
            .data
            .servings
            .into_iter()
            .map(|s| ServingView {
                label: s.label,
                grams: s.grams,
            })
            .collect(),
        favorite: f.favorite,
        verified: f.data.verified,
        issues,
    }
}

fn per_100g(values_per_grams: f64, n: NutrientValues) -> Result<Nutrients, CoreError> {
    if !(values_per_grams.is_finite() && values_per_grams > 0.0) {
        return Err(CoreError::Invalid {
            field: "values_per_grams".into(),
        });
    }
    Ok(Nutrients::from(n).scaled(100.0 / values_per_grams))
}

fn non_blank(s: Option<String>) -> Option<String> {
    s.map(|v| v.trim().to_string()).filter(|v| !v.is_empty())
}

fn food_data(input: FoodInput) -> Result<FoodData, CoreError> {
    Ok(FoodData {
        name: input.name,
        brand: non_blank(input.brand),
        barcode: non_blank(input.barcode),
        source: FoodSource::User,
        source_id: None,
        per_100g: per_100g(input.values_per_grams, input.nutrients)?,
        prep_state: input.prep.map(|p| match p {
            Prep::Raw => PrepState::Raw,
            Prep::Cooked => PrepState::Cooked,
        }),
        servings: input
            .servings
            .into_iter()
            .map(|s| Serving {
                label: s.label,
                grams: s.grams,
            })
            .collect(),
        verified: false,
    })
}

pub(crate) fn meal_view(m: &Meal) -> MealView {
    MealView {
        id: m.id,
        kind: m.kind.map(|k| match k {
            MealKind::Breakfast => MealKindView::Breakfast,
            MealKind::Lunch => MealKindView::Lunch,
            MealKind::Dinner => MealKindView::Dinner,
            MealKind::Snacks => MealKindView::Snacks,
        }),
        custom_name: m.custom_name.clone(),
        archived: m.archived,
    }
}

pub(crate) fn entry_view(e: LogEntry) -> LogEntryView {
    let (kind, food_id, recipe_id) = match e.source {
        LogSource::Food { food_id } => (EntryKind::Food, food_id, None),
        LogSource::Recipe { recipe_id } => (EntryKind::Recipe, None, recipe_id),
        LogSource::QuickAdd => (EntryKind::QuickAdd, None, None),
    };
    let (serving_label, serving_count) = match e.serving {
        Some((l, c)) => (Some(l), Some(c)),
        None => (None, None),
    };
    LogEntryView {
        id: e.id,
        day: e.day.to_iso(),
        meal_id: e.meal_id,
        kind,
        food_id,
        recipe_id,
        label: e.label,
        grams: e.grams,
        serving_label,
        serving_count,
        nutrients: e.nutrients.into(),
        position: e.position,
    }
}

fn entry_from_view(v: &LogEntryView) -> Result<LogEntry, CoreError> {
    Ok(LogEntry {
        id: v.id,
        day: parse_day(&v.day)?,
        meal_id: v.meal_id,
        source: match v.kind {
            EntryKind::Food => LogSource::Food { food_id: v.food_id },
            EntryKind::Recipe => LogSource::Recipe {
                recipe_id: v.recipe_id,
            },
            EntryKind::QuickAdd => LogSource::QuickAdd,
        },
        label: v.label.clone(),
        grams: v.grams,
        serving: v.serving_label.clone().zip(v.serving_count),
        nutrients: v.nutrients.into(),
        position: v.position,
    })
}

pub(crate) fn serving_arg(label: &Option<String>, count: Option<f64>) -> Option<(&str, f64)> {
    label.as_deref().zip(count)
}

// ---------- free functions ----------

/// Nutrients in `grams` of a food, from its per-100 g values (for the live preview when logging).
#[uniffi::export]
pub fn nutrients_for_grams(per_100g: NutrientValues, grams: f64) -> NutrientValues {
    Nutrients::from(per_100g).for_grams(grams).into()
}

/// Data-quality checks for the food editor, on values that refer to `values_per_grams` grams.
#[uniffi::export]
pub fn check_food(values_per_grams: f64, nutrients: NutrientValues) -> Vec<FoodIssue> {
    match per_100g(values_per_grams, nutrients) {
        Ok(n) => plausibility::check_per_100g(&n)
            .into_iter()
            .map(Into::into)
            .collect(),
        Err(_) => vec![FoodIssue::PerServingWithoutSize],
    }
}

// ---------- Core methods ----------

const RESULT_LIMIT: usize = 50;

impl Core {
    /// Updates one food in the search index (if built) after it changed in the store.
    pub(crate) fn reindex(&self, store: &Store, id: i64) -> Result<(), CoreError> {
        let mut index = self.index();
        if let Some(index) = index.as_mut() {
            match store.search_rows(Some(id))?.pop() {
                Some(row) => index.upsert(search_doc(row)),
                None => index.remove(id),
            }
        }
        Ok(())
    }

    fn view(&self, store: &Store, f: Food) -> Result<FoodView, CoreError> {
        food_view_in(store, &self.lang(), f)
    }
}

pub(crate) fn search_doc(r: ct_store::SearchRow) -> ct_search::Doc {
    ct_search::Doc {
        id: r.id,
        name: r.name,
        brand: r.brand,
        aliases: r.aliases,
        favorite: r.favorite,
        user_food: r.user_food,
        uses: r.uses,
    }
}

#[uniffi::export]
impl Core {
    pub fn create_food(&self, input: FoodInput) -> Result<i64, CoreError> {
        let store = self.store();
        let id = store.create_food(&food_data(input)?)?;
        self.reindex(&store, id)?;
        Ok(id)
    }

    /// Replaces a food. Past log entries keep their own nutrient snapshots.
    pub fn update_food(&self, id: i64, input: FoodInput) -> Result<(), CoreError> {
        let store = self.store();
        store.update_food(id, &food_data(input)?)?;
        self.reindex(&store, id)
    }

    pub fn food(&self, id: i64) -> Result<FoodView, CoreError> {
        let store = self.store();
        let f = store.food(id)?;
        self.view(&store, f)
    }

    pub fn delete_food(&self, id: i64) -> Result<(), CoreError> {
        let store = self.store();
        store.delete_food(id)?;
        self.reindex(&store, id)
    }

    pub fn set_favorite(&self, id: i64, favorite: bool) -> Result<(), CoreError> {
        let store = self.store();
        store.set_favorite(id, favorite)?;
        self.reindex(&store, id)
    }

    /// Sets the user's own name for a food in the current UI language (`None` or blank removes it).
    /// It is shown instead of the original name and found by search.
    pub fn set_local_name(&self, id: i64, name: Option<String>) -> Result<(), CoreError> {
        let store = self.store();
        store.set_user_alias(id, &self.lang(), name.as_deref())?;
        self.reindex(&store, id)
    }

    /// Builds the search index now (it is otherwise built by the first search). Call it in the
    /// background after start-up so the first search is instant.
    pub fn warm_up(&self) -> Result<(), CoreError> {
        let store = self.store();
        let mut index = self.index();
        if index.is_none() {
            *index = Some(ct_search::Index::from_docs(
                store.search_rows(None)?.into_iter().map(search_doc),
            ));
        }
        Ok(())
    }

    /// All foods (yours, USDA, ...) matching `query`: words in any order, prefixes, accents and one
    /// typo per word forgiven; translated and your own names count. Best matches first.
    pub fn search_foods(&self, query: String) -> Result<Vec<FoodView>, CoreError> {
        self.warm_up()?;
        let store = self.store();
        let ids = self
            .index()
            .as_ref()
            .map(|i| i.search(&query, RESULT_LIMIT))
            .unwrap_or_default();
        ids.into_iter()
            .map(|id| {
                let f = store.food(id)?;
                self.view(&store, f)
            })
            .collect()
    }

    pub fn favorite_foods(&self) -> Result<Vec<FoodView>, CoreError> {
        let store = self.store();
        store
            .favorite_foods()?
            .into_iter()
            .map(|f| self.view(&store, f))
            .collect()
    }

    pub fn recent_foods(&self, limit: u32) -> Result<Vec<RecentFoodView>, CoreError> {
        let store = self.store();
        store
            .recent_foods(limit as usize)?
            .into_iter()
            .map(|r| {
                let (label, count) = match r.last_serving {
                    Some((l, c)) => (Some(l), Some(c)),
                    None => (None, None),
                };
                Ok(RecentFoodView {
                    food: self.view(&store, r.food)?,
                    last_grams: r.last_grams,
                    last_serving_label: label,
                    last_serving_count: count,
                })
            })
            .collect()
    }

    /// Meals available for logging, in display order.
    pub fn meals(&self) -> Result<Vec<MealView>, CoreError> {
        Ok(self.store().meals()?.iter().map(meal_view).collect())
    }

    /// The visible meal to add to at `hour` (0–23, local time): the built-in meal for that time of day
    /// if it is shown, else the first visible meal. `None` only if no meal is visible.
    pub fn meal_for_hour(&self, hour: u8) -> Result<Option<i64>, CoreError> {
        let meals = self.store().meals()?;
        let wanted = MealKind::for_hour(hour);
        Ok(meals
            .iter()
            .find(|m| m.kind == Some(wanted))
            .or(meals.first())
            .map(|m| m.id))
    }

    pub fn log_food(
        &self,
        day: String,
        meal_id: i64,
        food_id: i64,
        grams: f64,
        serving_label: Option<String>,
        serving_count: Option<f64>,
    ) -> Result<LogEntryView, CoreError> {
        let store = self.store();
        // The entry is labelled with the food's name in the UI language, as the user saw it.
        let label = store.local_name(food_id, &self.lang())?;
        let id = store.log_food_as(
            parse_day(&day)?,
            meal_id,
            food_id,
            grams,
            serving_arg(&serving_label, serving_count),
            label.as_deref(),
        )?;
        self.reindex(&store, food_id)?; // one more use: ranks higher in search
        Ok(entry_view(store.entry(id)?))
    }

    pub fn log_quick(
        &self,
        day: String,
        meal_id: i64,
        label: String,
        nutrients: NutrientValues,
    ) -> Result<LogEntryView, CoreError> {
        let store = self.store();
        let id = store.log_quick(parse_day(&day)?, meal_id, &label, &nutrients.into())?;
        Ok(entry_view(store.entry(id)?))
    }

    /// Changes the amount; returns the entry as it was before (for undo).
    pub fn update_entry_amount(
        &self,
        id: i64,
        grams: f64,
        serving_label: Option<String>,
        serving_count: Option<f64>,
    ) -> Result<LogEntryView, CoreError> {
        let store = self.store();
        let before = store.entry(id)?;
        store.update_entry_amount(id, grams, serving_arg(&serving_label, serving_count))?;
        Ok(entry_view(before))
    }

    /// Moves an entry to another meal; returns the entry as it was before (for undo).
    pub fn move_entry(&self, id: i64, meal_id: i64) -> Result<LogEntryView, CoreError> {
        let store = self.store();
        let before = store.entry(id)?;
        store.move_entry(id, meal_id)?;
        Ok(entry_view(before))
    }

    /// Deletes an entry; returns it (for undo).
    pub fn delete_entry(&self, id: i64) -> Result<LogEntryView, CoreError> {
        Ok(entry_view(self.store().delete_entry(id)?))
    }

    /// Undo: puts the entry back exactly as given (recreating it if it was deleted).
    pub fn restore_entry(&self, entry: LogEntryView) -> Result<(), CoreError> {
        Ok(self.store().replace_entry(&entry_from_view(&entry)?)?)
    }

    /// Removes entries by id (to undo a copy or a quick log). Missing ids are ignored.
    pub fn delete_entries(&self, ids: Vec<i64>) -> Result<(), CoreError> {
        let store = self.store();
        store.in_transaction(|s| {
            for id in &ids {
                match s.delete_entry(*id) {
                    Ok(_) | Err(ct_store::Error::NotFound) => {}
                    Err(e) => return Err(e),
                }
            }
            Ok(())
        })?;
        Ok(())
    }

    /// Copies one meal of `from_day` into `to_meal_id` on `to_day`. Returns the new entry ids.
    pub fn copy_meal(
        &self,
        from_day: String,
        from_meal_id: i64,
        to_day: String,
        to_meal_id: i64,
    ) -> Result<Vec<i64>, CoreError> {
        Ok(self.store().copy_meal(
            parse_day(&from_day)?,
            from_meal_id,
            parse_day(&to_day)?,
            to_meal_id,
        )?)
    }

    /// Copies every entry of `from_day` into `to_day`, keeping meals. Returns the new entry ids.
    pub fn copy_day(&self, from_day: String, to_day: String) -> Result<Vec<i64>, CoreError> {
        Ok(self
            .store()
            .copy_day(parse_day(&from_day)?, parse_day(&to_day)?)?)
    }

    /// Everything the dashboard needs for one day.
    pub fn day_log(&self, day: String) -> Result<DayLog, CoreError> {
        let d: Day = parse_day(&day)?;
        let (entries, meals) = {
            let store = self.store();
            (store.entries_for_day(d)?, store.all_meals()?)
        };
        let used: BTreeSet<i64> = entries.iter().map(|e| e.meal_id).collect();
        let mut meal_logs = Vec::new();
        for m in meals.iter().filter(|m| !m.archived || used.contains(&m.id)) {
            let mine: Vec<&LogEntry> = entries.iter().filter(|e| e.meal_id == m.id).collect();
            let totals = Nutrients::total(mine.iter().map(|e| &e.nutrients));
            meal_logs.push(MealLog {
                meal: meal_view(m),
                entries: mine.into_iter().cloned().map(entry_view).collect(),
                totals: totals.into(),
            });
        }
        let totals = Nutrients::total(entries.iter().map(|e| &e.nutrients));
        Ok(DayLog {
            day: d.to_iso(),
            meals: meal_logs,
            totals: totals.into(),
            targets: self.targets_for(day)?,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::tests::temp_core;

    fn bread_input() -> FoodInput {
        FoodInput {
            name: "Rozskenyér".into(),
            brand: Some("  ".into()),
            barcode: None,
            prep: None,
            values_per_grams: 30.0, // label is per slice
            nutrients: NutrientValues {
                kcal: 69.0,
                protein: 2.4,
                carbs: 12.6,
                fat: 0.6,
                ..Default::default()
            },
            servings: vec![ServingView {
                label: "1 slice".into(),
                grams: 30.0,
            }],
        }
    }

    #[test]
    fn per_serving_label_is_stored_per_100g() {
        let (core, dir) = temp_core("food");
        let id = core.create_food(bread_input()).unwrap();
        let f = core.food(id).unwrap();
        assert!((f.per_100g.kcal - 230.0).abs() < 1e-9);
        assert!((f.per_100g.protein - 8.0).abs() < 1e-9);
        assert_eq!(f.brand, None); // blank brand dropped
        assert_eq!(f.source, Source::User);
        assert!(f.issues.is_empty(), "{:?}", f.issues);
        let mut bad = bread_input();
        bad.values_per_grams = 0.0;
        assert!(matches!(core.create_food(bad), Err(CoreError::Invalid { .. })));
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn check_food_flags_issues_live() {
        let n = NutrientValues {
            kcal: 50.0,
            protein: 7.0,
            carbs: 55.0,
            fat: 30.0,
            ..Default::default()
        };
        assert!(matches!(
            check_food(100.0, n)[0],
            FoodIssue::EnergyMismatch { .. }
        ));
        assert_eq!(check_food(0.0, n), vec![FoodIssue::PerServingWithoutSize]);
    }

    #[test]
    fn day_log_groups_by_meal_with_totals_and_undo() {
        let (core, dir) = temp_core("daylog");
        let food = core.create_food(bread_input()).unwrap();
        let meals = core.meals().unwrap();
        let (breakfast, dinner) = (meals[0].id, meals[2].id);
        let day = "2026-12-06".to_string();
        core.log_food(
            day.clone(),
            breakfast,
            food,
            60.0,
            Some("1 slice".into()),
            Some(2.0),
        )
        .unwrap();
        let soup = core
            .log_quick(
                day.clone(),
                dinner,
                "Soup".into(),
                NutrientValues {
                    kcal: 300.0,
                    ..Default::default()
                },
            )
            .unwrap();

        let log = core.day_log(day.clone()).unwrap();
        assert_eq!(log.meals.len(), 4);
        assert_eq!(log.meals[0].meal.kind, Some(MealKindView::Breakfast));
        assert!((log.meals[0].totals.kcal - 138.0).abs() < 1e-9);
        assert!((log.totals.kcal - 438.0).abs() < 1e-9);
        assert_eq!(log.meals[2].entries[0].kind, EntryKind::QuickAdd);
        assert_eq!(log.targets, None);

        // Delete + undo, move + undo.
        let deleted = core.delete_entry(soup.id).unwrap();
        assert!((core.day_log(day.clone()).unwrap().totals.kcal - 138.0).abs() < 1e-9);
        core.restore_entry(deleted).unwrap();
        let before = core.move_entry(soup.id, breakfast).unwrap();
        assert_eq!(core.day_log(day.clone()).unwrap().meals[0].entries.len(), 2);
        core.restore_entry(before).unwrap();
        assert_eq!(core.day_log(day.clone()).unwrap(), log);

        // Copy the day, then undo the copy.
        let ids = core.copy_day(day.clone(), "2026-12-07".into()).unwrap();
        assert_eq!(ids.len(), 2);
        core.delete_entries(ids).unwrap();
        assert_eq!(core.day_log("2026-12-07".into()).unwrap().totals.kcal, 0.0);

        // Recents remember the serving.
        let r = &core.recent_foods(5).unwrap()[0];
        assert_eq!((r.last_grams, r.last_serving_count), (60.0, Some(2.0)));
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn preview_math() {
        let per100 = NutrientValues {
            kcal: 230.0,
            protein: 8.0,
            carbs: 42.0,
            fat: 2.0,
            ..Default::default()
        };
        assert!((nutrients_for_grams(per100, 30.0).kcal - 69.0).abs() < 1e-9);
    }
}
