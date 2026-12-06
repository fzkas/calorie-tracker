package app.calorietracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.calorietracker.R
import app.calorietracker.core.NutrientValues
import app.calorietracker.core.ServingView

/**
 * How much was eaten: a quantity in grams, or a count of a named serving ("2 × 1 slice").
 * Grams are the default unit; servings are offered when the food has them.
 */
@Stable
class AmountState(
    val servings: List<ServingView>,
    grams: Double,
    servingLabel: String?,
    servingCount: Double?,
) {
    /** null = grams. */
    var unit by mutableStateOf(servings.find { it.label == servingLabel && servingCount != null })
        private set
    var quantity by mutableStateOf(if (unit != null) inputText(servingCount ?: 1.0) else inputText(grams))

    val grams: Double?
        get() {
            val q = parseNumber(quantity)?.takeIf { it > 0 } ?: return null
            return unit?.let { q * it.grams } ?: q
        }
    val servingLabel: String? get() = unit?.label
    val servingCount: Double? get() = if (unit != null) parseNumber(quantity) else null

    fun select(newUnit: ServingView?) {
        if (newUnit == unit) return
        quantity = if (newUnit == null) inputText(grams ?: 100.0) else "1"
        unit = newUnit
    }

    companion object {
        /** Last used amount if known, else one of the first serving, else 100 g. */
        fun default(
            servings: List<ServingView>,
            lastGrams: Double? = null,
            lastServingLabel: String? = null,
            lastServingCount: Double? = null,
        ): AmountState =
            when {
                lastGrams != null -> AmountState(servings, lastGrams, lastServingLabel, lastServingCount)
                servings.isNotEmpty() -> AmountState(servings, servings[0].grams, servings[0].label, 1.0)
                else -> AmountState(servings, 100.0, null, null)
            }
    }
}

@Composable
fun AmountEditor(
    state: AmountState,
    preview: (Double) -> NutrientValues,
    imeAction: ImeAction = ImeAction.Done,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.servings.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.unit == null,
                    onClick = { state.select(null) },
                    label = { Text(stringResource(R.string.unit_grams)) },
                )
                state.servings.forEach { s ->
                    FilterChip(
                        selected = state.unit == s,
                        onClick = { state.select(s) },
                        label = { Text(stringResource(R.string.serving_chip, servingName(s.label), fmt(s.grams))) },
                    )
                }
            }
        }
        NumberField(
            value = state.quantity,
            onChange = { state.quantity = it },
            label =
                state.unit?.let { stringResource(R.string.quantity_of, servingName(it.label)) }
                    ?: stringResource(R.string.amount_in_grams),
            modifier = Modifier.fillMaxWidth(),
            imeAction = imeAction,
        )
        val grams = state.grams
        if (grams != null) {
            val n = preview(grams)
            Text(
                stringResource(R.string.preview_line, fmt(n.kcal), macroShort(n)) +
                    if (state.unit != null) " · " + stringResource(R.string.amount_grams, fmt(grams)) else "",
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}
