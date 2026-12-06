package app.calorietracker.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.calorietracker.R
import app.calorietracker.core.Activity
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

/** A sentence for an error from the Rust core. */
@Composable
fun CoreException.describe(): String =
    when (this) {
        is CoreException.Database -> stringResource(R.string.error_database, detail)
        is CoreException.SchemaTooNew -> stringResource(R.string.error_schema_too_new)
        is CoreException.NotFound -> stringResource(R.string.error_not_found)
        is CoreException.Invalid -> stringResource(R.string.error_invalid, field)
    }
