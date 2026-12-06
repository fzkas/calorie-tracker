package app.calorietracker.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.calorietracker.R
import androidx.compose.ui.platform.LocalContext
import app.calorietracker.core.Activity
import app.calorietracker.core.FoodIssue
import app.calorietracker.core.FoodView
import app.calorietracker.core.MealKindView
import app.calorietracker.core.MealView
import app.calorietracker.core.Source
import app.calorietracker.core.CoreException
import app.calorietracker.core.GoalDirection
import app.calorietracker.core.Sex

@Composable
fun Sex.label(): String =
    stringResource(
        when (this) {
            Sex.FEMALE -> R.string.sex_female
            Sex.MALE -> R.string.sex_male
        },
    )

@Composable
fun Activity.label(): String =
    stringResource(
        when (this) {
            Activity.SEDENTARY -> R.string.activity_sedentary
            Activity.LIGHT -> R.string.activity_light
            Activity.MODERATE -> R.string.activity_moderate
            Activity.ACTIVE -> R.string.activity_active
            Activity.VERY_ACTIVE -> R.string.activity_very_active
        },
    )

@Composable
fun Activity.description(): String =
    stringResource(
        when (this) {
            Activity.SEDENTARY -> R.string.activity_sedentary_desc
            Activity.LIGHT -> R.string.activity_light_desc
            Activity.MODERATE -> R.string.activity_moderate_desc
            Activity.ACTIVE -> R.string.activity_active_desc
            Activity.VERY_ACTIVE -> R.string.activity_very_active_desc
        },
    )

@Composable
fun GoalDirection.label(): String =
    stringResource(
        when (this) {
            GoalDirection.LOSE -> R.string.goal_lose
            GoalDirection.MAINTAIN -> R.string.goal_maintain
            GoalDirection.GAIN -> R.string.goal_gain
        },
    )

/** Fields with their own sentence. */
private fun invalidText(field: String): Int? =
    when (field) {
        "last_meal" -> R.string.error_last_meal
        "backup" -> R.string.error_backup_invalid
        else -> null
    }

/** A sentence for an error from the Rust core. */
@Composable
fun CoreException.describe(): String =
    when (this) {
        is CoreException.Database -> stringResource(R.string.error_database, detail)
        is CoreException.SchemaTooNew -> stringResource(R.string.error_schema_too_new)
        is CoreException.NotFound -> stringResource(R.string.error_not_found)
        is CoreException.Invalid -> invalidText(field)?.let { stringResource(it) } ?: stringResource(R.string.error_invalid, field)
        is CoreException.InUse -> stringResource(R.string.error_in_use)
    }

/** Same as [describe], for use outside composition (e.g. snackbars). */
fun CoreException.describe(context: android.content.Context): String =
    when (this) {
        is CoreException.Database -> context.getString(R.string.error_database, detail)
        is CoreException.SchemaTooNew -> context.getString(R.string.error_schema_too_new)
        is CoreException.NotFound -> context.getString(R.string.error_not_found)
        is CoreException.Invalid -> invalidText(field)?.let { context.getString(it) } ?: context.getString(R.string.error_invalid, field)
        is CoreException.InUse -> context.getString(R.string.error_in_use)
    }

/** The meal's own name, or the translated built-in name. */
@Composable
fun MealView.name(): String = mealName(LocalContext.current)

fun MealView.mealName(context: android.content.Context): String =
    customName ?: context.getString(
        when (kind) {
            MealKindView.BREAKFAST -> R.string.meal_breakfast
            MealKindView.LUNCH -> R.string.meal_lunch
            MealKindView.DINNER -> R.string.meal_dinner
            MealKindView.SNACKS, null -> R.string.meal_snacks
        },
    )

/** The name to show: the user's own or translated name if there is one, else the original. */
fun FoodView.title(): String = localName ?: name

@Composable
fun Source.label(): String =
    stringResource(
        when (this) {
            Source.USER -> R.string.source_user
            Source.USDA -> R.string.source_usda
            Source.OPEN_FOOD_FACTS -> R.string.source_off
        },
    )

@Composable
fun FoodIssue.describe(): String =
    when (this) {
        is FoodIssue.EnergyMismatch -> stringResource(R.string.issue_energy_mismatch, fmt(stated), fmt(computed))
        is FoodIssue.MacrosExceed100g -> stringResource(R.string.issue_macros_exceed, fmt(totalG, 1))
        is FoodIssue.EnergyTooHigh -> stringResource(R.string.issue_energy_too_high, fmt(kcal))
        FoodIssue.NegativeValue -> stringResource(R.string.issue_negative)
        FoodIssue.SugarExceedsCarbs -> stringResource(R.string.issue_sugar_exceeds_carbs)
        FoodIssue.SatFatExceedsFat -> stringResource(R.string.issue_satfat_exceeds_fat)
        FoodIssue.PerServingWithoutSize -> stringResource(R.string.issue_serving_size_missing)
    }

/** A serving name from a food database ("slice", "cup"), translated when it is a common word. */
@Composable
fun servingName(label: String): String =
    when (label.trim().lowercase()) {
        "serving" -> stringResource(R.string.serving_word_serving)
        "piece" -> stringResource(R.string.serving_word_piece)
        "slice" -> stringResource(R.string.serving_word_slice)
        "cup" -> stringResource(R.string.serving_word_cup)
        "tbsp" -> stringResource(R.string.serving_word_tbsp)
        "tablespoon" -> stringResource(R.string.serving_word_tablespoon)
        "tsp" -> stringResource(R.string.serving_word_tsp)
        "teaspoon" -> stringResource(R.string.serving_word_teaspoon)
        "medium" -> stringResource(R.string.serving_word_medium)
        "large" -> stringResource(R.string.serving_word_large)
        "small" -> stringResource(R.string.serving_word_small)
        "extra large" -> stringResource(R.string.serving_word_extra_large)
        "package" -> stringResource(R.string.serving_word_package)
        "bar" -> stringResource(R.string.serving_word_bar)
        "can" -> stringResource(R.string.serving_word_can)
        "bottle" -> stringResource(R.string.serving_word_bottle)
        "container" -> stringResource(R.string.serving_word_container)
        "portion" -> stringResource(R.string.serving_word_portion)
        "fillet" -> stringResource(R.string.serving_word_fillet)
        "clove" -> stringResource(R.string.serving_word_clove)
        "leaf" -> stringResource(R.string.serving_word_leaf)
        "stalk" -> stringResource(R.string.serving_word_stalk)
        "cookie" -> stringResource(R.string.serving_word_cookie)
        "egg" -> stringResource(R.string.serving_word_egg)
        "glass" -> stringResource(R.string.serving_word_glass)
        "pat" -> stringResource(R.string.serving_word_pat)
        else -> label
    }
