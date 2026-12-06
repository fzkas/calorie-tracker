package app.calorietracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.calorietracker.AppState
import app.calorietracker.R
import app.calorietracker.core.Activity
import app.calorietracker.core.CoreException
import app.calorietracker.core.DailyTargets
import app.calorietracker.core.GoalDirection
import app.calorietracker.core.NewTargets
import app.calorietracker.core.PlanSettings
import app.calorietracker.core.Profile
import app.calorietracker.core.Sex
import app.calorietracker.core.TargetMethod
import app.calorietracker.core.TargetPlan
import app.calorietracker.core.macroKcal
import app.calorietracker.core.planTargets
import kotlin.math.abs
import kotlin.math.roundToInt

private val LOSS_RATES = listOf(0.25, 0.5, 0.75, 1.0)
private val GAIN_RATES = listOf(0.1, 0.25, 0.5)

/** Everything the user is typing. Text fields keep raw text so half-typed numbers aren't lost. */
@Stable
private class TargetsForm(
    profile: Profile?,
    current: DailyTargets?,
) {
    var sex by mutableStateOf(profile?.sex)
    var age by mutableStateOf(profile?.ageYears?.toString() ?: "")
    var height by mutableStateOf(profile?.heightCm?.let(::inputText) ?: "")
    var weight by mutableStateOf(profile?.weightKg?.let(::inputText) ?: "")
    var activity by mutableStateOf(profile?.activity)
    var goal by mutableStateOf(profile?.goal)
    var rate by mutableStateOf(profile?.rateKgPerWeek?.takeIf { it > 0 } ?: 0.5)

    // Manual override, pre-filled with the saved targets if they were set by hand.
    var adjusting by mutableStateOf(current?.method == TargetMethod.MANUAL)
    var kcal by mutableStateOf(current?.kcal?.roundToInt()?.toString() ?: "")
    var protein by mutableStateOf(current?.proteinG?.roundToInt()?.toString() ?: "")
    var carbs by mutableStateOf(current?.carbsG?.roundToInt()?.toString() ?: "")
    var fat by mutableStateOf(current?.fatG?.roundToInt()?.toString() ?: "")

    fun profileOrNull(): Profile? {
        val goal = goal ?: return null
        return Profile(
            sex = sex ?: return null,
            ageYears = age.trim().toUIntOrNull() ?: return null,
            heightCm = parseNumber(height) ?: return null,
            weightKg = parseNumber(weight) ?: return null,
            activity = activity ?: return null,
            goal = goal,
            rateKgPerWeek = if (goal == GoalDirection.MAINTAIN) 0.0 else rate,
        )
    }

    fun selectGoal(g: GoalDirection) {
        if (goal == g) return
        goal = g
        rate = if (g == GoalDirection.GAIN) 0.25 else 0.5
    }

    fun fillFrom(plan: TargetPlan) {
        kcal = plan.kcalRounded.roundToInt().toString()
        protein = plan.proteinG.roundToInt().toString()
        carbs = plan.carbsG.roundToInt().toString()
        fat = plan.fatG.roundToInt().toString()
    }

    fun manualTargets(): NewTargets? =
        NewTargets(
            kcal = parseNumber(kcal)?.takeIf { it >= 0 } ?: return null,
            proteinG = parseNumber(protein)?.takeIf { it >= 0 } ?: return null,
            carbsG = parseNumber(carbs)?.takeIf { it >= 0 } ?: return null,
            fatG = parseNumber(fat)?.takeIf { it >= 0 } ?: return null,
            method = TargetMethod.MANUAL,
        )
}

private fun TargetPlan.asTargets() =
    NewTargets(
        kcal = kcalRounded,
        proteinG = proteinG.roundToInt().toDouble(),
        carbsG = carbsG.roundToInt().toDouble(),
        fatG = fatG.roundToInt().toDouble(),
        method = TargetMethod.FORMULA,
    )

/** Onboarding, and later "Change targets". One scrolling page, so it takes well under a minute. */
@Composable
fun SetTargetsScreen(
    state: AppState.SetTargets,
    onSave: (Profile, PlanSettings, NewTargets) -> Unit,
    onCancel: (() -> Unit)?,
) {
    val form = remember { TargetsForm(state.profile, state.current) }
    val profile = form.profileOrNull()
    val planResult = remember(profile, state.settings) { profile?.let { runCatching { planTargets(it, state.settings) } } }
    val plan = planResult?.getOrNull()
    val invalidField = (planResult?.exceptionOrNull() as? CoreException.Invalid)?.field
    var explain by remember { mutableStateOf<ExplainTopic?>(null) }

    val targets = if (form.adjusting) form.manualTargets() else plan?.asTargets()
    val canSave = profile != null && plan != null && targets != null && !state.saving

    Scaffold { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(if (onCancel == null) R.string.onboarding_title else R.string.change_targets),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                if (onCancel == null) {
                    Text(stringResource(R.string.onboarding_subtitle), style = MaterialTheme.typography.bodyMedium)
                }
            }

            Section(stringResource(R.string.sex_label)) {
                Choice(Sex.entries, form.sex, { it.label() }) { form.sex = it }
                Text(
                    stringResource(R.string.sex_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(form.age, { form.age = it }, stringResource(R.string.age_label), Modifier.weight(1f),
                    error = (invalidField == "age").then(R.string.error_age), decimal = false)
                NumberField(form.height, { form.height = it }, stringResource(R.string.height_label), Modifier.weight(1f),
                    error = (invalidField == "height").then(R.string.error_height))
                NumberField(form.weight, { form.weight = it }, stringResource(R.string.weight_label), Modifier.weight(1f),
                    error = (invalidField == "weight").then(R.string.error_weight))
            }

            Section(stringResource(R.string.activity_label)) {
                Column(Modifier.selectableGroup()) {
                    Activity.entries.forEach { a ->
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(selected = form.activity == a, role = Role.RadioButton) { form.activity = a }
                                    .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = form.activity == a, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(a.label(), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    a.description(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            Section(stringResource(R.string.goal_label)) {
                Choice(GoalDirection.entries, form.goal, { it.label() }) { form.selectGoal(it) }
                val rates =
                    when (form.goal) {
                        GoalDirection.LOSE -> LOSS_RATES
                        GoalDirection.GAIN -> GAIN_RATES
                        else -> emptyList()
                    }
                if (rates.isNotEmpty()) {
                    Text(stringResource(R.string.rate_label), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rates.forEach { r ->
                            FilterChip(
                                selected = form.rate == r,
                                onClick = { form.rate = r },
                                label = { Text(stringResource(R.string.rate_value, fmt(r, 2))) },
                            )
                        }
                    }
                }
            }

            if (plan != null && profile != null) {
                ResultCard(plan, onExplain = { explain = it })
                AdjustSection(form, plan)
            } else {
                Text(
                    stringResource(R.string.fill_in_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            state.saveError?.let { Text(it.describe(), color = MaterialTheme.colorScheme.error) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onCancel != null) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.cancel))
                    }
                }
                Button(
                    onClick = { if (profile != null && targets != null) onSave(profile, state.settings, targets) },
                    enabled = canSave,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.save_targets)) }
            }
        }
    }

    val topic = explain
    if (topic != null && plan != null && profile != null) {
        ExplainDialog(topic, plan, profile, state.settings, manual = false, onDismiss = { explain = null })
    }
}

@Composable
private fun ResultCard(
    plan: TargetPlan,
    onExplain: (ExplainTopic) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.your_daily_target), style = MaterialTheme.typography.labelLarge)
            Text(
                stringResource(R.string.kcal_value, fmt(plan.kcalRounded)),
                style = MaterialTheme.typography.displaySmall,
            )
            Text(
                stringResource(R.string.macros_line, plan.proteinG.grams(), plan.carbsG.grams(), plan.fatG.grams()),
                style = MaterialTheme.typography.bodyLarge,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onExplain(ExplainTopic.KCAL) }) { Text(stringResource(R.string.how_kcal)) }
                TextButton(onClick = { onExplain(ExplainTopic.MACROS) }) { Text(stringResource(R.string.how_macros)) }
            }
            if (plan.rateCapped) InfoNote(stringResource(R.string.note_rate_capped, fmt(plan.maxLossRateKgPerWeek, 2)))
            if (plan.belowFloor) InfoNote(stringResource(R.string.note_below_floor, fmt(plan.floor)))
        }
    }
}

@Composable
private fun AdjustSection(
    form: TargetsForm,
    plan: TargetPlan,
) {
    if (!form.adjusting) {
        TextButton(onClick = {
            if (form.kcal.isBlank()) form.fillFrom(plan)
            form.adjusting = true
        }) { Text(stringResource(R.string.adjust_targets)) }
        return
    }
    Section(stringResource(R.string.adjust_targets)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(form.kcal, { form.kcal = it }, stringResource(R.string.kcal), Modifier.weight(1f), decimal = false)
            NumberField(form.protein, { form.protein = it }, stringResource(R.string.protein_g), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(form.carbs, { form.carbs = it }, stringResource(R.string.carbs_g), Modifier.weight(1f))
            NumberField(form.fat, { form.fat = it }, stringResource(R.string.fat_g), Modifier.weight(1f))
        }
        form.manualTargets()?.let { t ->
            val fromMacros = macroKcal(t.proteinG, t.carbsG, t.fatG)
            if (abs(fromMacros - t.kcal) > 25) {
                InfoNote(stringResource(R.string.note_macros_sum, fmt(fromMacros), fmt(t.kcal)))
            }
            if (t.kcal < plan.floor) InfoNote(stringResource(R.string.note_below_floor, fmt(plan.floor)))
        }
        Row {
            TextButton(onClick = { form.fillFrom(plan) }) { Text(stringResource(R.string.use_calculated)) }
            TextButton(onClick = { form.adjusting = false }) { Text(stringResource(R.string.stop_adjusting)) }
        }
    }
}

@Composable
private fun Section(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
private fun <T> Choice(
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label(option)) }
        }
    }
}

@Composable
private fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: Int? = null,
    decimal: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { Text(stringResource(it)) } },
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Next,
            ),
        modifier = modifier,
    )
}

/** Neutral information, never red: guardrails inform, they don't scold (principle 3). */
@Composable
private fun InfoNote(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
    }
}

private fun Boolean.then(res: Int): Int? = if (this) res else null
