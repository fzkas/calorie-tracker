package app.calorietracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.calorietracker.R
import app.calorietracker.core.GoalDirection
import app.calorietracker.core.PlanSettings
import app.calorietracker.core.Profile
import app.calorietracker.core.TargetPlan

/** Which number the user tapped. */
enum class ExplainTopic { KCAL, MACROS }

/**
 * "How is this calculated?" (product principle 4): every step with the user's own numbers filled in.
 * All arithmetic comes from [TargetPlan] (computed in Rust); this only formats it.
 */
@Composable
fun ExplainDialog(
    topic: ExplainTopic,
    plan: TargetPlan,
    profile: Profile,
    settings: PlanSettings,
    /** True when the saved targets were set by hand; the calculation is then shown for reference. */
    manual: Boolean,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = {
            Text(
                stringResource(
                    if (topic == ExplainTopic.KCAL) R.string.explain_kcal_title else R.string.explain_macros_title,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (manual) Note(stringResource(R.string.explain_manual_note))
                when (topic) {
                    ExplainTopic.KCAL -> KcalSteps(plan, profile, settings)
                    ExplainTopic.MACROS -> MacroSteps(plan, profile, settings)
                }
            }
        },
    )
}

@Composable
private fun KcalSteps(
    plan: TargetPlan,
    profile: Profile,
    settings: PlanSettings,
) {
    val sexTerm = if (plan.bmrSexConstant >= 0) "+ ${fmt(plan.bmrSexConstant)}" else "− ${fmt(-plan.bmrSexConstant)}"
    Step(
        stringResource(R.string.explain_bmr_title),
        stringResource(
            R.string.explain_bmr_formula,
            fmt(profile.weightKg, 1),
            fmt(profile.heightCm, 1),
            profile.ageYears.toInt(),
            sexTerm,
            fmt(plan.bmr),
        ),
    )
    Step(
        stringResource(R.string.explain_tdee_title),
        stringResource(
            R.string.explain_tdee_formula,
            fmt(plan.bmr),
            fmt(plan.activityMultiplier, 3),
            profile.activity.label(),
            fmt(plan.tdee),
        ),
    )
    val adjustment = fmt(kotlin.math.abs(plan.dailyAdjustment))
    Step(
        stringResource(R.string.explain_goal_title),
        when (profile.goal) {
            GoalDirection.MAINTAIN -> stringResource(R.string.explain_goal_maintain)
            GoalDirection.LOSE ->
                stringResource(
                    R.string.explain_goal_lose,
                    fmt(plan.rateUsedKgPerWeek, 2),
                    fmt(settings.kcalPerKg),
                    adjustment,
                )
            GoalDirection.GAIN ->
                stringResource(
                    R.string.explain_goal_gain,
                    fmt(plan.rateUsedKgPerWeek, 2),
                    fmt(settings.kcalPerKg),
                    adjustment,
                )
        },
    )
    Step(
        stringResource(R.string.explain_target_title),
        when (profile.goal) {
            GoalDirection.MAINTAIN ->
                stringResource(R.string.explain_target_maintain, fmt(plan.kcalTarget), fmt(plan.kcalRounded))
            else ->
                stringResource(
                    R.string.explain_target_formula,
                    fmt(plan.tdee),
                    if (plan.dailyAdjustment < 0) "−" else "+",
                    adjustment,
                    fmt(plan.kcalTarget),
                    fmt(plan.kcalRounded),
                )
        },
    )
    if (plan.rateCapped) Note(stringResource(R.string.note_rate_capped, fmt(plan.maxLossRateKgPerWeek, 2)))
    if (plan.belowFloor) Note(stringResource(R.string.note_below_floor, fmt(plan.floor)))
    Note(stringResource(R.string.explain_kcal_about))
}

@Composable
private fun MacroSteps(
    plan: TargetPlan,
    profile: Profile,
    settings: PlanSettings,
) {
    Step(
        stringResource(R.string.protein),
        stringResource(
            R.string.explain_protein_formula,
            fmt(settings.proteinGPerKg, 2),
            fmt(profile.weightKg, 1),
            fmt(plan.proteinG, 1),
        ),
    )
    Step(
        stringResource(R.string.fat),
        stringResource(
            R.string.explain_fat_formula,
            fmt(settings.fatMinGPerKg, 2),
            fmt(profile.weightKg, 1),
            fmt(plan.fatMinG, 1),
            fmt(settings.fatShareOfKcal * 100),
            fmt(plan.kcalRounded),
            fmt(plan.fatFromShareG, 1),
            fmt(plan.fatG, 1),
        ),
    )
    Step(
        stringResource(R.string.carbs),
        stringResource(
            R.string.explain_carbs_formula,
            fmt(plan.kcalRounded),
            fmt(plan.proteinG, 1),
            fmt(plan.fatG, 1),
            fmt(plan.carbsG, 1),
        ),
    )
    if (plan.carbsClamped) Note(stringResource(R.string.note_carbs_clamped))
    Note(stringResource(R.string.explain_macros_about))
}

@Composable
private fun Step(
    title: String,
    formula: String,
) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(formula, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
