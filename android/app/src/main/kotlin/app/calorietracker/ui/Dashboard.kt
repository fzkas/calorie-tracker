package app.calorietracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.calorietracker.AppViewModel
import app.calorietracker.R
import app.calorietracker.SnackbarRequest
import app.calorietracker.core.CoreException
import app.calorietracker.core.DailyTargets
import app.calorietracker.core.DisplayMode
import app.calorietracker.core.DayLog
import app.calorietracker.core.LogEntryView
import app.calorietracker.core.MealLog
import app.calorietracker.core.MealView
import app.calorietracker.core.NutrientValues
import app.calorietracker.core.ServingView
import app.calorietracker.core.TargetMethod
import app.calorietracker.core.nutrientsForGrams
import app.calorietracker.core.planTargets
import app.calorietracker.ui.glass.GlassGroup
import app.calorietracker.ui.glass.GlassGroupIcon
import app.calorietracker.ui.glass.GlassGroupText
import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.GlassMenu
import app.calorietracker.ui.glass.GlassMenuItem
import app.calorietracker.ui.glass.GlassSheet
import app.calorietracker.ui.glass.LocalGlass
import app.calorietracker.ui.glass.MenuAnchor
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import app.calorietracker.ui.glass.menuAnchor
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// The pager has a page per day; the middle page is "today" when the screen opens.
private const val PAGE_COUNT = 20_001
private const val TODAY_PAGE = 10_000

/** What to copy once the user picks a target date. */
private sealed interface CopyRequest {
    val from: LocalDate

    data class Day(
        override val from: LocalDate,
    ) : CopyRequest

    data class Meal(
        override val from: LocalDate,
        val meal: MealView,
    ) : CopyRequest
}

/** Snackbar for a copy: "Copied 3 items" with Undo, or "Nothing to copy". */
private fun copyDone(ids: Any?): SnackbarRequest {
    @Suppress("UNCHECKED_CAST")
    val list = ids as List<Long>
    return if (list.isEmpty()) {
        SnackbarRequest({ it.getString(R.string.nothing_to_copy) })
    } else {
        SnackbarRequest(
            { it.resources.getQuantityString(R.plurals.copied_items, list.size, list.size) },
            undo = { core -> core.deleteEntries(list) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    vm: AppViewModel,
    onAddFood: (LocalDate, Long) -> Unit,
    onChangeTargets: () -> Unit,
) {
    val today = remember { vm.today() }
    val pager = rememberPagerState(initialPage = TODAY_PAGE + vm.dashboardOffset) { PAGE_COUNT }
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { vm.dashboardOffset = it - TODAY_PAGE } }
    val scope = rememberCoroutineScope()
    val shownDay = today.plusDays((pager.currentPage - TODAY_PAGE).toLong())
    var menuOpen by remember { mutableStateOf(false) }
    var copyRequest by remember { mutableStateOf<CopyRequest?>(null) }
    var openEntry by remember { mutableStateOf<Pair<LogEntryView, List<MealView>>?>(null) }
    var shownComplete by remember { mutableStateOf(true) }
    LaunchedEffect(shownDay, vm.revision) {
        shownComplete = runCatching { vm.call { it.dayComplete(shownDay.toString()) } }.getOrDefault(true)
    }

    val menuAnchor = remember { MenuAnchor() }
    TopChrome {
        GlassHeader {
            // Empty space the size of the ⋮ button keeps the day capsule centred.
            Spacer(Modifier.size(LocalGlass.current.tokens.headerButton))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                GlassGroup {
                    GlassGroupIcon(GlassIcons.Back, stringResource(R.string.previous_day), {
                        scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }
                    })
                    GlassGroupText(
                        dayLabel(shownDay, today),
                        onClick = { scope.launch { pager.animateScrollToPage(TODAY_PAGE) } },
                        onClickLabel = stringResource(R.string.go_to_today),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    GlassGroupIcon(GlassIcons.Forward, stringResource(R.string.next_day), {
                        scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                    })
                }
            }
            GlassIconButton(
                GlassIcons.More,
                stringResource(R.string.more_options),
                { menuOpen = true },
                Modifier.menuAnchor(menuAnchor),
            )
        }
    }
    GlassMenu(
        expanded = menuOpen,
        onDismiss = { menuOpen = false },
        anchor = menuAnchor,
        label = stringResource(R.string.more_options),
    ) {
        GlassMenuItem(stringResource(R.string.copy_previous_day_here)) {
            menuOpen = false
            val to = shownDay
            vm.change({ it.copyDay(to.minusDays(1).toString(), to.toString()) }, ::copyDone)
        }
        GlassMenuItem(stringResource(R.string.copy_day_to)) {
            menuOpen = false
            copyRequest = CopyRequest.Day(shownDay)
        }
        GlassMenuItem(stringResource(if (shownComplete) R.string.mark_not_fully_logged else R.string.mark_fully_logged)) {
            menuOpen = false
            val day = shownDay.toString()
            val complete = !shownComplete
            vm.change({ it.setDayComplete(day, complete) })
        }
        GlassMenuItem(stringResource(R.string.change_targets)) {
            menuOpen = false
            onChangeTargets()
        }
    }

    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), beyondViewportPageCount = 1) { page ->
        val day = today.plusDays((page - TODAY_PAGE).toLong())
        DayPage(
            vm = vm,
            day = day,
            onAddFood = { mealId -> onAddFood(day, mealId) },
            onOpenEntry = { entry, meals -> openEntry = entry to meals },
            onCopyMealFromPreviousDay = { meal ->
                vm.change(
                    { it.copyMeal(day.minusDays(1).toString(), meal.id, day.toString(), meal.id) },
                    ::copyDone,
                )
            },
            onCopyMealTo = { meal -> copyRequest = CopyRequest.Meal(day, meal) },
        )
    }

    openEntry?.let { (entry, meals) ->
        EntrySheet(vm, entry, meals, onDismiss = { openEntry = null })
    }

    copyRequest?.let { request ->
        CopyDatePicker(
            initial = request.from.plusDays(1),
            onDismiss = { copyRequest = null },
            onPick = { to ->
                copyRequest = null
                when (request) {
                    is CopyRequest.Day ->
                        vm.change({ it.copyDay(request.from.toString(), to.toString()) }, ::copyDone)
                    is CopyRequest.Meal ->
                        vm.change(
                            { it.copyMeal(request.from.toString(), request.meal.id, to.toString(), request.meal.id) },
                            ::copyDone,
                        )
                }
            },
        )
    }
}

@Composable
private fun DayPage(
    vm: AppViewModel,
    day: LocalDate,
    onAddFood: (Long) -> Unit,
    onOpenEntry: (LogEntryView, List<MealView>) -> Unit,
    onCopyMealFromPreviousDay: (MealView) -> Unit,
    onCopyMealTo: (MealView) -> Unit,
) {
    var log by remember { mutableStateOf<DayLog?>(null) }
    var complete by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<CoreException?>(null) }
    LaunchedEffect(day, vm.revision) {
        try {
            complete = vm.call { it.dayComplete(day.toString()) }
            log = vm.call { it.dayLog(day.toString()) }
            error = null
        } catch (e: CoreException) {
            error = e
        }
    }
    val current = log
    if (current == null) {
        error?.let { Text(it.describe(), Modifier.padding(16.dp)) }
        return
    }
    val activeMeals = current.meals.map { it.meal }.filter { !it.archived }
    val chrome = chromePadding()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        // The list scrolls under the floating header and bar; the padding keeps its ends clear of them.
        contentPadding =
            PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = chrome.calculateTopPadding() + 8.dp,
                bottom = chrome.calculateBottomPadding() + 16.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // A newer version was found by the daily check: offer it, never install by itself.
        val update = vm.update
        if (!vm.updateBannerDismissed &&
            (update is app.calorietracker.UpdateState.Available || update is app.calorietracker.UpdateState.Downloading)
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UpdateStatus(vm, showIdleButton = false)
                        TextButton(onClick = { vm.updateBannerDismissed = true }) { Text(stringResource(R.string.later)) }
                    }
                }
            }
        }
        val mode = vm.displayMode
        if (mode != DisplayMode.JUST_LOG) item { SummaryCard(current.totals, current.targets, mode) }
        if (!complete) item { InfoNote(stringResource(R.string.day_not_fully_logged_note)) }
        items(current.meals, key = { it.meal.id }) { meal ->
            MealCard(
                meal = meal,
                mode = mode,
                onAdd = { onAddFood(meal.meal.id) },
                onOpen = { onOpenEntry(it, activeMeals) },
                onCopyFromPreviousDay = { onCopyMealFromPreviousDay(meal.meal) },
                onCopyTo = { onCopyMealTo(meal.meal) },
            )
        }
        item { Spacer(Modifier.height(72.dp)) } // room above the snackbar
    }
}

/** Eaten vs target. Same calm colour whether under or over: no red, no "over budget". */
@Composable
private fun SummaryCard(
    totals: NutrientValues,
    targets: DailyTargets?,
    mode: DisplayMode,
) {
    var explain by remember { mutableStateOf<ExplainTopic?>(null) }
    val basis = targets?.basis
    val plan = remember(basis) { basis?.let { runCatching { planTargets(it.profile, it.settings) }.getOrNull() } }
    val explainLabel = stringResource(R.string.how_calculated)

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (mode == DisplayMode.FULL) Column(
                Modifier.clickable(enabled = plan != null, onClickLabel = explainLabel) { explain = ExplainTopic.KCAL },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    if (targets != null) {
                        stringResource(R.string.eaten_of_target, fmt(totals.kcal), fmt(targets.kcal))
                    } else {
                        stringResource(R.string.kcal_value, fmt(totals.kcal))
                    },
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (targets != null && targets.kcal > 0) {
                    LinearProgressIndicator(
                        progress = { (totals.kcal / targets.kcal).toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val diff = targets.kcal - totals.kcal
                    Text(
                        if (diff >= 0) {
                            stringResource(R.string.kcal_left, fmt(diff))
                        } else {
                            stringResource(R.string.kcal_above, fmt(-diff))
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Row(
                Modifier.clickable(enabled = plan != null, onClickLabel = explainLabel) { explain = ExplainTopic.MACROS },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MacroColumn(stringResource(R.string.protein), totals.protein, targets?.proteinG, Modifier.weight(1f))
                MacroColumn(stringResource(R.string.carbs), totals.carbs, targets?.carbsG, Modifier.weight(1f))
                MacroColumn(stringResource(R.string.fat), totals.fat, targets?.fatG, Modifier.weight(1f))
            }
            val extras =
                listOfNotNull(
                    totals.fiber?.let { stringResource(R.string.fiber_amount, fmt(it, 1)) },
                    totals.sugar?.let { stringResource(R.string.sugar_amount, fmt(it, 1)) },
                    totals.satFat?.let { stringResource(R.string.sat_fat_amount, fmt(it, 1)) },
                    totals.salt?.let { stringResource(R.string.salt_amount, fmt(it, 1)) },
                )
            if (extras.isNotEmpty()) {
                Text(extras.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    val topic = explain
    val adaptiveBasis = basis?.adaptive
    if (topic == ExplainTopic.KCAL && targets?.method == TargetMethod.ADAPTIVE && adaptiveBasis != null) {
        AdaptiveExplainDialog(null, adaptiveBasis, onDismiss = { explain = null })
    } else if (topic != null && plan != null && basis != null) {
        ExplainDialog(topic, plan, basis.profile, basis.settings, targets.method == TargetMethod.MANUAL) {
            explain = null
        }
    }
}

@Composable
private fun MacroColumn(
    label: String,
    eaten: Double,
    target: Double?,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(
            if (target != null) {
                stringResource(R.string.grams_of, eaten.grams(), target.grams())
            } else {
                stringResource(R.string.grams_value, eaten.grams())
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (target != null && target > 0) {
            LinearProgressIndicator(
                progress = { (eaten / target).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MealCard(
    meal: MealLog,
    mode: DisplayMode,
    onAdd: () -> Unit,
    onOpen: (LogEntryView) -> Unit,
    onCopyFromPreviousDay: () -> Unit,
    onCopyTo: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val anchor = remember { MenuAnchor() }
    val name = meal.meal.name()
    GlassMenu(expanded = menuOpen, onDismiss = { menuOpen = false }, anchor = anchor, label = stringResource(R.string.meal_options, name)) {
        if (!meal.meal.archived) {
            GlassMenuItem(stringResource(R.string.same_as_previous_day)) {
                menuOpen = false
                onCopyFromPreviousDay()
            }
        }
        GlassMenuItem(stringResource(R.string.copy_meal_to)) {
            menuOpen = false
            onCopyTo()
        }
    }
    Card {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                NumbersText(meal.totals, mode)
                Box(Modifier.menuAnchor(anchor)) {
                    GlyphButton("⋮", stringResource(R.string.meal_options, name), { menuOpen = true })
                }
            }
            meal.entries.forEach { e ->
                HorizontalDivider()
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = stringResource(R.string.edit_entry)) { onOpen(e) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(e.label, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            amountText(e.grams, e.servingLabel, e.servingCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    NumbersText(e.nutrients, mode)
                }
            }
            if (!meal.meal.archived) {
                TextButton(onClick = onAdd, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(stringResource(R.string.add_food_to, name))
                }
            }
        }
    }
}

/** kcal, or the macros in macro-only mode, or nothing in just-log mode. */
@Composable
private fun NumbersText(
    n: NutrientValues,
    mode: DisplayMode,
) {
    when (mode) {
        DisplayMode.FULL -> Text(stringResource(R.string.kcal_value, fmt(n.kcal)), style = MaterialTheme.typography.bodyMedium)
        DisplayMode.MACROS_ONLY -> Text(macroShort(n), style = MaterialTheme.typography.bodySmall)
        DisplayMode.JUST_LOG -> {}
    }
}

/** Change the amount, move to another meal, or delete. Every change offers Undo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntrySheet(
    vm: AppViewModel,
    entry: LogEntryView,
    meals: List<MealView>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val oldGrams = entry.grams
    var servings by remember {
        mutableStateOf(if (entry.foodId == null && entry.recipeId == null) emptyList<ServingView>() else null)
    }
    LaunchedEffect(entry.foodId, entry.recipeId) {
        val food = entry.foodId
        val recipe = entry.recipeId
        servings =
            try {
                when {
                    food != null -> vm.call { it.food(food).servings }
                    recipe != null -> vm.call { it.recipe(recipe).servings }
                    else -> return@LaunchedEffect
                }
            } catch (e: CoreException) {
                emptyList()
            }
    }
    fun undoable(messageRes: Int, vararg args: Any): (Any?) -> SnackbarRequest =
        { before ->
            SnackbarRequest(
                { ctx -> ctx.getString(messageRes, *args) },
                undo = { core -> core.restoreEntry(before as LogEntryView) },
            )
        }

    GlassSheet(onDismiss = onDismiss, title = entry.label) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(entry.label, style = MaterialTheme.typography.titleLarge)
            val loaded = servings
            if (oldGrams != null && loaded != null) {
                val amount = remember(loaded) { AmountState(loaded, oldGrams, entry.servingLabel, entry.servingCount) }
                AmountEditor(amount, preview = { g -> nutrientsForGrams(entry.nutrients, g * 100 / oldGrams) })
                Button(
                    enabled = amount.grams != null,
                    onClick = {
                        val g = amount.grams ?: return@Button
                        vm.change(
                            { it.updateEntryAmount(entry.id, g, amount.servingLabel, amount.servingCount) },
                            undoable(R.string.amount_changed),
                        )
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.save_amount)) }
            } else if (oldGrams == null) {
                Text(
                    stringResource(R.string.preview_line, fmt(entry.nutrients.kcal), macroShort(entry.nutrients)),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            val others = meals.filter { it.id != entry.mealId }
            if (others.isNotEmpty()) {
                Section(stringResource(R.string.move_to)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        others.forEach { m ->
                            val mealName = m.name()
                            FilterChip(selected = false, onClick = {
                                vm.change({ it.moveEntry(entry.id, m.id) }, undoable(R.string.moved_to, mealName))
                                onDismiss()
                            }, label = { Text(mealName) })
                        }
                    }
                }
            }

            OutlinedButton(onClick = {
                vm.change({ it.deleteEntry(entry.id) }, undoable(R.string.deleted_entry, entry.label))
                onDismiss()
            }) { Text(stringResource(R.string.delete)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CopyDatePicker(
    initial: LocalDate,
    onDismiss: () -> Unit,
    onPick: (LocalDate) -> Unit,
) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val millis = state.selectedDateMillis ?: return@TextButton
                onPick(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
            }) { Text(stringResource(R.string.copy_here)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        DatePicker(state = state, title = { Text(stringResource(R.string.copy_to_which_day), Modifier.padding(16.dp)) })
    }
}
