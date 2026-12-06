package app.calorietracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calorietracker.R
import app.calorietracker.core.NutrientValues
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun Section(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        content()
    }
}

@Composable
fun NumberField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: Int? = null,
    decimal: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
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
                imeAction = imeAction,
            ),
        modifier = modifier,
    )
}

/** Neutral information, never red: guardrails and data-quality notes inform, they don't scold. */
@Composable
fun InfoNote(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
    }
}

/** A text-glyph icon button (no icon library), with a spoken label for screen readers. */
@Composable
fun GlyphButton(
    glyph: String,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = description }) {
        Text(glyph, fontSize = 22.sp)
    }
}

/** "2 × 1 slice (60 g)" or "150 g". */
@Composable
fun amountText(
    grams: Double?,
    servingLabel: String?,
    servingCount: Double?,
): String =
    when {
        grams == null -> stringResource(R.string.quick_add)
        servingLabel != null && servingCount != null ->
            stringResource(R.string.amount_serving, fmt(servingCount, 2), servingName(servingLabel), fmt(grams))
        else -> stringResource(R.string.amount_grams, fmt(grams))
    }

/** "P 12 g · C 30 g · F 5 g" */
@Composable
fun macroShort(n: NutrientValues): String =
    stringResource(R.string.macro_short, fmt(n.protein, 1), fmt(n.carbs, 1), fmt(n.fat, 1))

/** "Today", "Yesterday", "Tomorrow" or "Mon, Dec 7, 2026" in the phone's language. */
@Composable
fun dayLabel(
    day: LocalDate,
    today: LocalDate,
): String =
    when (day) {
        today -> stringResource(R.string.today)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        today.plusDays(1) -> stringResource(R.string.tomorrow)
        else -> {
            val locale = Locale.getDefault()
            day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) + ", " +
                day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        }
    }

/** `YYYY-MM-DD` from the core, in the phone's date format. */
fun localDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }
        .getOrDefault(iso)
