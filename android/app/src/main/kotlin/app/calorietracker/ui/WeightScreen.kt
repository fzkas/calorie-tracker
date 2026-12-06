package app.calorietracker.ui

import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.calorietracker.AppViewModel
import app.calorietracker.R
import app.calorietracker.SnackbarRequest
import app.calorietracker.core.AdaptiveBasis
import app.calorietracker.core.AdaptiveStatus
import app.calorietracker.core.CoreException
import app.calorietracker.core.EstimateConfidence
import app.calorietracker.core.TargetSuggestion
import app.calorietracker.core.WeightOverview
import app.calorietracker.core.WeightPoint
import java.time.LocalDate
import kotlin.math.abs

private val RANGES = listOf(30, 90, 365)

@Composable
fun WeightScreen(
    vm: AppViewModel,
    onBack: (() -> Unit)?,
) {
    val today = remember { vm.today() }
    var days by remember { mutableIntStateOf(90) }
    var overview by remember { mutableStateOf<WeightOverview?>(null) }
    var adaptive by remember { mutableStateOf<AdaptiveStatus?>(null) }
    var error by remember { mutableStateOf<CoreException?>(null) }
    var input by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<Int?>(null) }
    var confirmApply by remember { mutableStateOf(false) }
    var explain by remember { mutableStateOf(false) }

    LaunchedEffect(vm.revision, days) {
        try {
            val o = vm.call { it.weightOverview(today.toString(), days.toUInt()) }
            if (overview == null) input = (o.todayKg ?: o.latest?.kg)?.let { inputText(it) } ?: ""
            overview = o
            adaptive = vm.call { it.adaptiveStatus(today.toString()) }
            error = null
        } catch (e: CoreException) {
            error = e
        }
    }

    fun save() {
        val kg = parseNumber(input)
        if (kg == null || kg < 20 || kg > 400) {
            inputError = R.string.weight_invalid
            return
        }
        inputError = null
        vm.change({ it.logWeight(today.toString(), kg) }) {
            SnackbarRequest({ ctx -> ctx.getString(R.string.weight_saved, fmt(kg, 1)) })
        }
    }

    TopChrome {
        GlassHeader {
            onBack?.let { GlassIconButton(GlassIcons.Back, stringResource(R.string.back), it) }
            HeaderTitle(stringResource(R.string.weight_title), Modifier.weight(1f))
        }
    }
    val chrome = chromePadding()
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(chrome).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            error?.let { Text(it.describe(), color = MaterialTheme.colorScheme.error) }

            // Today's weigh-in.
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                NumberField(
                    value = input,
                    onChange = {
                        input = it
                        inputError = null
                    },
                    label = stringResource(R.string.todays_weight),
                    error = inputError,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = ::save) { Text(stringResource(R.string.save)) }
            }

            overview?.let { o -> TrendSummary(o) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RANGES.forEach { r ->
                    FilterChip(
                        selected = days == r,
                        onClick = { days = r },
                        label = { Text(stringResource(R.string.range_days, r)) },
                    )
                }
            }
            overview?.let { o ->
                if (o.points.size >= 2) {
                    WeightChart(o.points)
                } else {
                    Text(stringResource(R.string.weight_chart_empty), style = MaterialTheme.typography.bodyMedium)
                }
            }

            adaptive?.let { a ->
                AdaptiveCard(a, onApply = { confirmApply = true }, onExplain = { explain = true })
            }

            overview?.let { o ->
                if (o.points.isNotEmpty()) {
                    Section(stringResource(R.string.weigh_ins)) {
                        o.points.asReversed().take(14).forEach { p -> WeighInRow(vm, p) }
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
        }
    }

    val suggestion = adaptive?.suggestion
    if (confirmApply && suggestion != null) {
        AlertDialog(
            onDismissRequest = { confirmApply = false },
            title = { Text(stringResource(R.string.apply_suggestion_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.apply_suggestion_text,
                        fmt(suggestion.kcal),
                        suggestion.proteinG.grams(),
                        suggestion.carbsG.grams(),
                        suggestion.fatG.grams(),
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmApply = false
                    vm.change({ it.applyAdaptiveTarget(today.toString()) }) {
                        SnackbarRequest({ ctx -> ctx.getString(R.string.targets_updated) })
                    }
                }) { Text(stringResource(R.string.use_this_target)) }
            },
            dismissButton = { TextButton(onClick = { confirmApply = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val estimate = adaptive?.estimate
    if (explain && adaptive != null) {
        AdaptiveExplainDialog(adaptive!!, estimate, onDismiss = { explain = false })
    }
}

@Composable
private fun TrendSummary(o: WeightOverview) {
    val latest = o.latest ?: return
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.trend_weight, fmt(latest.trendKg, 1)),
                style = MaterialTheme.typography.headlineSmall,
            )
            val changes =
                listOfNotNull(
                    o.trendChange7d?.let { stringResource(R.string.change_in_days, signedKg(it), 7) },
                    o.trendChange28d?.let { stringResource(R.string.change_in_days, signedKg(it), 28) },
                )
            if (changes.isNotEmpty()) Text(changes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.last_weigh_in, fmt(latest.kg, 1), localDate(latest.day)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** "+0.3" / "−0.3" kg with one decimal. */
@Composable
private fun signedKg(kg: Double): String =
    when {
        abs(kg) < 0.05 -> stringResource(R.string.kg_value, fmt(0.0, 1))
        kg > 0 -> "+" + stringResource(R.string.kg_value, fmt(kg, 1))
        else -> "−" + stringResource(R.string.kg_value, fmt(-kg, 1))
    }

/** Daily weigh-ins as dots, the smoothed trend as a line. Neutral colours, no target line. */
@Composable
private fun WeightChart(points: List<WeightPoint>) {
    val first = LocalDate.parse(points.first().day)
    val last = LocalDate.parse(points.last().day)
    val span = (last.toEpochDay() - first.toEpochDay()).coerceAtLeast(1).toFloat()
    val all = points.flatMap { listOf(it.kg, it.trendKg) }
    val lo = all.min() - 0.5
    val hi = all.max() + 0.5
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.outline
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val description =
        stringResource(
            R.string.chart_description,
            localDate(points.first().day),
            fmt(points.first().trendKg, 1),
            localDate(points.last().day),
            fmt(points.last().trendKg, 1),
        )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.kg_value, fmt(hi, 1)), style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = description }) {
            fun x(day: String) = (LocalDate.parse(day).toEpochDay() - first.toEpochDay()) / span * size.width
            fun y(kg: Double) = ((hi - kg) / (hi - lo)).toFloat() * size.height
            listOf(0f, 0.5f, 1f).forEach { f ->
                drawLine(gridColor, Offset(0f, f * size.height), Offset(size.width, f * size.height), 1f)
            }
            points.forEach { p -> drawCircle(dotColor, radius = 3.dp.toPx(), center = Offset(x(p.day), y(p.kg))) }
            val path = Path()
            points.forEachIndexed { i, p ->
                if (i == 0) path.moveTo(x(p.day), y(p.trendKg)) else path.lineTo(x(p.day), y(p.trendKg))
            }
            drawPath(path, lineColor, style = Stroke(width = 3.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.kg_value, fmt(lo, 1)) + " · " + localDate(points.first().day),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.weight(1f),
            )
            Text(localDate(points.last().day), style = MaterialTheme.typography.labelSmall)
        }
        Text(stringResource(R.string.chart_legend), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun WeighInRow(
    vm: AppViewModel,
    p: WeightPoint,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(localDate(p.day), Modifier.weight(1f))
        Text(stringResource(R.string.kg_value, fmt(p.kg, 1)))
        GlyphButton("✕", stringResource(R.string.delete_weigh_in, localDate(p.day)), {
            vm.change({ it.deleteWeight(p.day) }) {
                SnackbarRequest(
                    { ctx -> ctx.getString(R.string.weigh_in_deleted) },
                    undo = { core -> core.logWeight(p.day, p.kg) },
                )
            }
        })
    }
}

@Composable
private fun AdaptiveCard(
    a: AdaptiveStatus,
    onApply: () -> Unit,
    onExplain: () -> Unit,
) {
    Section(stringResource(R.string.adaptive_title)) {
        val e = a.estimate
        if (e == null) {
            Text(stringResource(R.string.adaptive_not_enough, a.windowDays.toInt()))
            Text(
                listOf(
                    stringResource(R.string.adaptive_progress_days, a.loggedDays.toInt(), a.minLoggedDays.toInt()),
                    stringResource(R.string.adaptive_progress_weighins, a.weighIns.toInt(), a.minWeighIns.toInt()),
                    stringResource(R.string.adaptive_progress_span, a.weighInSpanDays.toInt(), a.minSpanDays.toInt()),
                ).joinToString("\n"),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(
                stringResource(R.string.adaptive_tdee, fmt(e.tdee), fmt(e.stdErrorKcal)),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(stringResource(R.string.confidence_is, confidenceLabel(e.confidence)))
            Text(
                stringResource(
                    R.string.adaptive_from,
                    e.loggedDays.toInt(),
                    fmt(e.avgIntake),
                    signedKg(e.kgPerWeek),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (e.confidence == EstimateConfidence.LOW) InfoNote(stringResource(R.string.adaptive_low_confidence))
            a.suggestion?.let { s -> SuggestionBlock(s, onApply) }
        }
        TextButton(onClick = onExplain) { Text(stringResource(R.string.how_calculated)) }
    }
}

@Composable
private fun SuggestionBlock(
    s: TargetSuggestion,
    onApply: () -> Unit,
) {
    Text(
        stringResource(R.string.formula_tdee_compare, fmt(s.formulaTdee)),
        style = MaterialTheme.typography.bodySmall,
    )
    if (!s.differs) {
        InfoNote(stringResource(R.string.suggestion_matches, fmt(s.kcal)))
        return
    }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.suggested_target, fmt(s.kcal)), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.macros_line, s.proteinG.grams(), s.carbsG.grams(), s.fatG.grams()),
                style = MaterialTheme.typography.bodyMedium,
            )
            s.currentKcal?.let {
                Text(stringResource(R.string.current_target, fmt(it)), style = MaterialTheme.typography.bodySmall)
            }
            if (s.rateCapped) InfoNote(stringResource(R.string.note_rate_capped, fmt(s.rateUsedKgPerWeek, 2)))
            if (s.belowFloor) InfoNote(stringResource(R.string.note_below_floor, fmt(s.floor)))
            Button(onClick = onApply) { Text(stringResource(R.string.use_this_target)) }
            Text(stringResource(R.string.suggestion_never_automatic), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun confidenceLabel(c: EstimateConfidence): String =
    stringResource(
        when (c) {
            EstimateConfidence.LOW -> R.string.confidence_low
            EstimateConfidence.MEDIUM -> R.string.confidence_medium
            EstimateConfidence.HIGH -> R.string.confidence_high
        },
    )

/** How the adaptive TDEE works, with this estimate's numbers when there is one. */
@Composable
fun AdaptiveExplainDialog(
    status: AdaptiveStatus?,
    e: AdaptiveBasis?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.adaptive_explain_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.adaptive_explain_idea))
                if (e != null) {
                    Text(
                        stringResource(
                            R.string.adaptive_explain_numbers,
                            localDate(e.windowStart),
                            localDate(e.windowEnd),
                            fmt(e.avgIntake),
                            e.loggedDays.toInt(),
                            signedKg(e.kgPerWeek),
                            e.weighIns.toInt(),
                            fmt(e.kcalPerKg),
                            fmt(e.storedKcalPerDay),
                            fmt(e.tdee),
                        ),
                    )
                    Text(stringResource(R.string.adaptive_explain_confidence, fmt(e.stdErrorKcal)))
                }
                status?.suggestion?.let { s ->
                    Text(
                        stringResource(
                            R.string.adaptive_explain_target,
                            fmt(e?.tdee ?: 0.0),
                            fmt(s.dailyAdjustment),
                            fmt(s.kcal),
                        ),
                    )
                }
                Text(
                    stringResource(
                        R.string.adaptive_explain_rules,
                        (status?.minLoggedDays ?: 14u).toInt(),
                        (status?.minWeighIns ?: 8u).toInt(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
    )
}
