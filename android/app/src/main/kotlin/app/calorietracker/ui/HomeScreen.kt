package app.calorietracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.calorietracker.R
import app.calorietracker.core.DailyTargets
import app.calorietracker.core.TargetMethod
import app.calorietracker.core.planTargets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** M2 placeholder for the daily dashboard (M3): today's targets, each tappable for its explanation. */
@Composable
fun HomeScreen(
    targets: DailyTargets,
    onChangeTargets: () -> Unit,
) {
    val basis = targets.basis
    val plan = remember(basis) { basis?.let { runCatching { planTargets(it.profile, it.settings) }.getOrNull() } }
    var explain by remember { mutableStateOf<ExplainTopic?>(null) }
    val explainLabel = stringResource(R.string.how_calculated)
    val canExplain = plan != null

    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.todays_targets),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Card {
                Column(Modifier.fillMaxWidth()) {
                    TargetRow(stringResource(R.string.kcal), stringResource(R.string.kcal_value, fmt(targets.kcal)),
                        canExplain, explainLabel) { explain = ExplainTopic.KCAL }
                    HorizontalDivider()
                    TargetRow(stringResource(R.string.protein), stringResource(R.string.grams_value, targets.proteinG.grams()),
                        canExplain, explainLabel) { explain = ExplainTopic.MACROS }
                    HorizontalDivider()
                    TargetRow(stringResource(R.string.carbs), stringResource(R.string.grams_value, targets.carbsG.grams()),
                        canExplain, explainLabel) { explain = ExplainTopic.MACROS }
                    HorizontalDivider()
                    TargetRow(stringResource(R.string.fat), stringResource(R.string.grams_value, targets.fatG.grams()),
                        canExplain, explainLabel) { explain = ExplainTopic.MACROS }
                }
            }
            Text(
                stringResource(
                    when (targets.method) {
                        TargetMethod.MANUAL -> R.string.targets_source_manual
                        TargetMethod.ADAPTIVE -> R.string.targets_source_adaptive
                        TargetMethod.FORMULA -> R.string.targets_source_formula
                    },
                    localDate(targets.effectiveFrom),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (canExplain) {
                Text(
                    stringResource(R.string.tap_to_explain),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = onChangeTargets) { Text(stringResource(R.string.change_targets)) }
            Text(stringResource(R.string.logging_coming), style = MaterialTheme.typography.bodyMedium)
        }
    }

    val topic = explain
    if (topic != null && plan != null && basis != null) {
        ExplainDialog(
            topic,
            plan,
            basis.profile,
            basis.settings,
            manual = targets.method == TargetMethod.MANUAL,
            onDismiss = { explain = null },
        )
    }
}

@Composable
private fun TargetRow(
    label: String,
    value: String,
    clickable: Boolean,
    clickLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(enabled = clickable, onClickLabel = clickLabel, onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** `YYYY-MM-DD` from the core, shown in the phone's date format (e.g. "Dec 6, 2026" / "2026. dec. 6."). */
private fun localDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrDefault(iso)
