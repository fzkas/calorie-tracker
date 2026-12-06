//! The data model shared by the store, providers and the FFI layer. Plain data, no behaviour.

use crate::{Day, Nutrients};

/// Where a food's data came from. Shown on every food.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum FoodSource {
    User,
    Usda,
    OpenFoodFacts,
}

impl FoodSource {
    pub fn code(self) -> &'static str {
        match self {
            FoodSource::User => "user",
            FoodSource::Usda => "usda",
            FoodSource::OpenFoodFacts => "off",
        }
    }

    pub fn from_code(code: &str) -> Option<FoodSource> {
        match code {
            "user" => Some(FoodSource::User),
            "usda" => Some(FoodSource::Usda),
            "off" => Some(FoodSource::OpenFoodFacts),
            _ => None,
        }
    }
}

/// Whether nutrition values refer to the raw or the cooked food.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PrepState {
    Raw,
    Cooked,
}

impl PrepState {
    pub fn code(self) -> &'static str {
        match self {
            PrepState::Raw => "raw",
            PrepState::Cooked => "cooked",
        }
    }

    pub fn from_code(code: &str) -> Option<PrepState> {
        match code {
            "raw" => Some(PrepState::Raw),
            "cooked" => Some(PrepState::Cooked),
            _ => None,
        }
    }
}

/// A named portion, e.g. "1 slice" = 30 g.
#[derive(Debug, Clone, PartialEq)]
pub struct Serving {
    pub label: String,
    pub grams: f64,
}

/// A food as entered or imported. Nutrients are always per 100 g.
#[derive(Debug, Clone, PartialEq)]
pub struct FoodData {
    pub name: String,
    pub brand: Option<String>,
    pub barcode: Option<String>,
    pub source: FoodSource,
    /// The id in the source database (USDA fdc_id, OFF code), if any.
    pub source_id: Option<String>,
    pub per_100g: Nutrients,
    pub prep_state: Option<PrepState>,
    pub servings: Vec<Serving>,
    pub verified: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Food {
    pub id: i64,
    pub data: FoodData,
    pub favorite: bool,
    pub created_at: String,
    pub updated_at: String,
}

/// Built-in meal kinds; the UI translates them. A custom name overrides the translation.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MealKind {
    Breakfast,
    Lunch,
    Dinner,
    Snacks,
}

impl MealKind {
    pub fn code(self) -> &'static str {
        match self {
            MealKind::Breakfast => "breakfast",
            MealKind::Lunch => "lunch",
            MealKind::Dinner => "dinner",
            MealKind::Snacks => "snacks",
        }
    }

    pub fn from_code(code: &str) -> Option<MealKind> {
        match code {
            "breakfast" => Some(MealKind::Breakfast),
            "lunch" => Some(MealKind::Lunch),
            "dinner" => Some(MealKind::Dinner),
            "snacks" => Some(MealKind::Snacks),
            _ => None,
        }
    }

    /// The meal people usually log at `hour` (0–23, local time): breakfast until 10, lunch until 14,
    /// snacks until 17, then dinner. Used to pick a meal for the quick "+" button.
    pub fn for_hour(hour: u8) -> MealKind {
        match hour {
            0..=10 => MealKind::Breakfast,
            11..=14 => MealKind::Lunch,
            15..=16 => MealKind::Snacks,
            _ => MealKind::Dinner,
        }
    }
}

#[cfg(test)]
mod meal_kind_tests {
    use super::MealKind;

    #[test]
    fn meal_for_hour() {
        assert_eq!(MealKind::for_hour(7), MealKind::Breakfast);
        assert_eq!(MealKind::for_hour(10), MealKind::Breakfast);
        assert_eq!(MealKind::for_hour(12), MealKind::Lunch);
        assert_eq!(MealKind::for_hour(16), MealKind::Snacks);
        assert_eq!(MealKind::for_hour(19), MealKind::Dinner);
        assert_eq!(MealKind::for_hour(23), MealKind::Dinner);
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Meal {
    pub id: i64,
    /// `None` for meals the user added.
    pub kind: Option<MealKind>,
    /// `None` means "use the translated name of `kind`".
    pub custom_name: Option<String>,
    pub position: i64,
    /// Hidden from new logging; still shown on days that have entries in it.
    pub archived: bool,
}

/// One ingredient of a recipe: a food and its raw weight in the recipe.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct RecipeIngredient {
    pub food_id: i64,
    pub grams: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RecipeData {
    pub name: String,
    pub ingredients: Vec<RecipeIngredient>,
    /// Weight of the finished dish. `None`: the ingredients' total weight is used.
    pub cooked_grams: Option<f64>,
    /// How many equal portions the dish makes (for logging "1 portion").
    pub portions: Option<u32>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Recipe {
    pub id: i64,
    pub data: RecipeData,
}

/// What a log entry refers to.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum LogSource {
    /// `food_id` is `None` if the food was deleted later; the snapshot keeps the history.
    Food {
        food_id: Option<i64>,
    },
    Recipe {
        recipe_id: Option<i64>,
    },
    QuickAdd,
}

#[derive(Debug, Clone, PartialEq)]
pub struct LogEntry {
    pub id: i64,
    pub day: Day,
    pub meal_id: i64,
    pub source: LogSource,
    /// The food/recipe name at logging time (or the quick-add label).
    pub label: String,
    /// Eaten amount in grams; `None` for quick-adds.
    pub grams: Option<f64>,
    /// Named serving used when logging, e.g. ("1 slice", 2.0).
    pub serving: Option<(String, f64)>,
    /// Absolute nutrients of this entry, frozen at logging time.
    pub nutrients: Nutrients,
    pub position: i64,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WeightEntry {
    pub day: Day,
    pub kg: f64,
}

/// How a goal was set.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum GoalMethod {
    /// Mifflin-St Jeor + activity multiplier.
    Formula,
    /// Accepted suggestion from the adaptive TDEE estimate.
    Adaptive,
    /// Typed in by the user.
    Manual,
}

impl GoalMethod {
    pub fn code(self) -> &'static str {
        match self {
            GoalMethod::Formula => "formula",
            GoalMethod::Adaptive => "adaptive",
            GoalMethod::Manual => "manual",
        }
    }

    pub fn from_code(code: &str) -> Option<GoalMethod> {
        match code {
            "formula" => Some(GoalMethod::Formula),
            "adaptive" => Some(GoalMethod::Adaptive),
            "manual" => Some(GoalMethod::Manual),
            _ => None,
        }
    }
}

/// Daily targets that apply from `effective_from` until the next goal starts.
#[derive(Debug, Clone, PartialEq)]
pub struct Goals {
    pub effective_from: Day,
    pub kcal: f64,
    pub protein_g: f64,
    pub carbs_g: f64,
    pub fat_g: f64,
    pub method: GoalMethod,
    /// The inputs that produced this goal (JSON), so it can be explained later.
    pub inputs_json: Option<String>,
}
