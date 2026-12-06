package app.calorietracker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.calorietracker.AppViewModel
import app.calorietracker.R
import app.calorietracker.Screen
import app.calorietracker.SnackbarRequest
import app.calorietracker.core.CoreException
import app.calorietracker.core.FoodView
import app.calorietracker.core.LogEntryView
import app.calorietracker.core.MealView
import app.calorietracker.core.NutrientValues
import app.calorietracker.core.Prep
import app.calorietracker.core.RecentFoodView
import app.calorietracker.core.RecipeView
import app.calorietracker.core.OffFoodView
import app.calorietracker.NetException
import app.calorietracker.core.Source
import app.calorietracker.core.nutrientsForGrams
import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.GlassSearchField
import app.calorietracker.ui.glass.GlassSheet
import app.calorietracker.ui.glass.GlassTextButton
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.LocalGlass
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val RECENT_LIMIT = 20u

/** "Added Rye bread to Breakfast" with Undo. */
private fun added(
    label: String,
    meal: String,
): (Any?) -> SnackbarRequest =
    { entry ->
        val id = (entry as LogEntryView).id
        SnackbarRequest({ it.getString(R.string.added_to, label, meal) }, undo = { core -> core.deleteEntries(listOf(id)) })
    }

@Composable
fun AddFoodScreen(
    vm: AppViewModel,
    screen: Screen.AddFood,
    onBack: () -> Unit,
    onNewFood: (String) -> Unit,
    onEditFood: (Long) -> Unit,
    onCopyFood: (Long) -> Unit,
    onScan: () -> Unit,
    onOffDraft: (OffFoodView) -> Unit,
    onNewRecipe: (String) -> Unit,
    onEditRecipe: (Long) -> Unit,
) {
    val day = screen.day.toString()
    var query by remember { mutableStateOf("") }
    var recents by remember { mutableStateOf<List<RecentFoodView>>(emptyList()) }
    var favorites by remember { mutableStateOf<List<FoodView>>(emptyList()) }
    var results by remember { mutableStateOf<List<FoodView>?>(null) }
    var selected by remember { mutableStateOf<Pair<FoodView, RecentFoodView?>?>(null) }
    var quickAdd by remember { mutableStateOf(false) }
    var recipes by remember { mutableStateOf<List<RecipeView>>(emptyList()) }
    var recipeResults by remember { mutableStateOf<List<RecipeView>>(emptyList()) }
    var selectedRecipe by remember { mutableStateOf<RecipeView?>(null) }
    var renaming by remember { mutableStateOf<FoodView?>(null) }
    var error by remember { mutableStateOf<CoreException?>(null) }
    val scope = rememberCoroutineScope()
    // Open Food Facts search: only on an explicit tap, results kept until the query changes.
    var offResults by remember { mutableStateOf<List<OffFoodView>?>(null) }
    var offLoading by remember { mutableStateOf(false) }
    var offMessage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(query) {
        offResults = null
        offMessage = null
    }

    fun searchOff() {
        if (offLoading) return
        if (!vm.offSearchAllowed()) {
            offMessage = R.string.off_rate_limited
            return
        }
        offLoading = true
        offMessage = null
        scope.launch {
            try {
                offResults = vm.searchOff(query)
            } catch (e: NetException) {
                offMessage = if (e.offline) R.string.off_offline else R.string.off_error
            } catch (e: CoreException) {
                offMessage = R.string.off_error
            }
            offLoading = false
        }
    }

    fun pickOff(off: OffFoodView) {
        if (!off.complete) {
            onOffDraft(off)
            return
        }
        scope.launch {
            try {
                val id = vm.saveOff(off)
                selected = vm.call { it.food(id) } to null
            } catch (e: CoreException) {
                error = e
            }
        }
    }

    LaunchedEffect(vm.revision) {
        try {
            recents = vm.call { it.recentFoods(RECENT_LIMIT) }
            favorites = vm.call { it.favoriteFoods() }
            recipes = vm.call { it.recipes() }
        } catch (e: CoreException) {
            error = e
        }
    }
    var meals by remember { mutableStateOf<List<MealView>>(emptyList()) }
    LaunchedEffect(Unit) { meals = runCatching { vm.call { it.meals() } }.getOrDefault(emptyList()) }
    val resolvedMeal = meals.find { it.id == screen.mealId }?.name() ?: ""

    LaunchedEffect(query, vm.revision) {
        if (query.isBlank()) {
            results = null
            return@LaunchedEffect
        }
        delay(150) // debounce typing
        recipeResults = try { vm.call { it.searchRecipes(query) } } catch (e: CoreException) { emptyList() }
        results = try { vm.call { it.searchFoods(query) } } catch (e: CoreException) { emptyList() }
    }
    LaunchedEffect(screen.openRecipeId) {
        val id = screen.openRecipeId ?: return@LaunchedEffect
        selectedRecipe = runCatching { vm.call { it.recipe(id) } }.getOrNull()
        vm.clearOpenFood()
    }
    LaunchedEffect(screen.openFoodId) {
        val id = screen.openFoodId ?: return@LaunchedEffect
        try {
            selected = vm.call { it.food(id) } to null
        } catch (_: CoreException) {
        }
        vm.clearOpenFood()
    }

    fun logRecent(r: RecentFoodView) {
        vm.change(
            { it.logFood(day, screen.mealId, r.food.id, r.lastGrams, r.lastServingLabel, r.lastServingCount) },
            added(r.food.title(), resolvedMeal),
        )
    }

    TopChrome {
        Column {
            GlassHeader {
                GlassIconButton(GlassIcons.Back, stringResource(R.string.back), onBack)
                HeaderTitle(stringResource(R.string.add_to_meal, resolvedMeal), Modifier.weight(1f))
            }
            GlassSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.search_my_foods),
                clearLabel = stringResource(R.string.clear_search),
                modifier = Modifier.padding(horizontal = LocalGlass.current.tokens.edgeInset),
            )
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = LocalGlass.current.tokens.edgeInset, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlassTextButton(stringResource(R.string.scan), onScan, primary = true)
                GlassTextButton(stringResource(R.string.quick_add), { quickAdd = true })
                GlassTextButton(stringResource(R.string.new_food), { onNewFood(query.trim()) })
                GlassTextButton(stringResource(R.string.new_recipe), { onNewRecipe(query.trim()) })
            }
        }
    }

    val chrome = chromePadding()
    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = chrome.calculateTopPadding(), bottom = chrome.calculateBottomPadding()),
        ) {
            error?.let { e -> item { Text(e.describe(), Modifier.padding(16.dp)) } }
            val found = results
            if (found == null) {
                if (recents.isNotEmpty()) {
                    item { ListHeader(stringResource(R.string.recent)) }
                    items(recents, key = { "r" + it.food.id }) { r ->
                        val amount = amountText(r.lastGrams, r.lastServingLabel, r.lastServingCount)
                        val kcal = nutrientsForGrams(r.food.per100g, r.lastGrams).kcal
                        FoodRow(
                            title = r.food.title(),
                            subtitle = stringResource(R.string.recent_line, amount, fmt(kcal)),
                            onClick = { selected = r.food to r },
                            quickAddLabel = stringResource(R.string.add_again, r.food.title(), amount),
                            onQuickAdd = { logRecent(r) },
                        )
                    }
                }
                if (favorites.isNotEmpty()) {
                    item { ListHeader(stringResource(R.string.favorites)) }
                    items(favorites, key = { "f" + it.id }) { f ->
                        FoodRow(f.title(), foodSubtitle(f), onClick = { selected = f to recents.find { it.food.id == f.id } })
                    }
                }
                if (recipes.isNotEmpty()) {
                    item { ListHeader(stringResource(R.string.recipes)) }
                    items(recipes, key = { "c" + it.id }) { r ->
                        FoodRow(r.name, recipeSubtitle(r), onClick = { selectedRecipe = r })
                    }
                }
                if (recents.isEmpty() && favorites.isEmpty() && recipes.isEmpty()) {
                    item { Text(stringResource(R.string.no_foods_yet), Modifier.padding(16.dp)) }
                }
            } else {
                items(recipeResults, key = { "cr" + it.id }) { r ->
                    FoodRow(r.name, recipeSubtitle(r), onClick = { selectedRecipe = r })
                }
                items(found, key = { "s" + it.id }) { f ->
                    FoodRow(f.title(), foodSubtitle(f), onClick = { selected = f to recents.find { it.food.id == f.id } })
                }
                item {
                    Column(Modifier.padding(horizontal = 8.dp)) {
                        if (offResults == null) {
                            TextButton(onClick = ::searchOff, enabled = !offLoading) {
                                Text(stringResource(R.string.search_off, query.trim()))
                            }
                        }
                        if (offLoading) CircularProgressIndicator(Modifier.padding(8.dp))
                        offMessage?.let { InfoNote(stringResource(it)) }
                    }
                }
                offResults?.let { off ->
                    item {
                        ListHeader(stringResource(R.string.off_results))
                        Text(
                            stringResource(if (off.isEmpty()) R.string.off_none else R.string.off_attribution),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    items(off, key = { "o" + it.barcode }) { o ->
                        FoodRow(o.localName ?: o.name, offSubtitle(o), onClick = { pickOff(o) })
                    }
                }
                item {
                    TextButton(onClick = { onNewFood(query.trim()) }, modifier = Modifier.padding(8.dp)) {
                        Text(
                            if (found.isEmpty()) {
                                stringResource(R.string.no_match_create, query.trim())
                            } else {
                                stringResource(R.string.create_named, query.trim())
                            },
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    selected?.let { (food, recent) ->
        AmountSheet(
            food = food,
            recent = recent,
            mealName = resolvedMeal,
            onDismiss = { selected = null },
            onLog = { grams, label, count ->
                vm.change({ it.logFood(day, screen.mealId, food.id, grams, label, count) }, added(food.title(), resolvedMeal))
                selected = null
            },
            onToggleFavorite = {
                vm.change({ it.setFavorite(food.id, !food.favorite) })
                selected = food.copy(favorite = !food.favorite) to recent
            },
            onEdit = {
                selected = null
                onEditFood(food.id)
            },
            onCopy = {
                selected = null
                onCopyFood(food.id)
            },
            onRename = { renaming = food },
        )
    }

    selectedRecipe?.let { recipe ->
        RecipeSheet(
            recipe = recipe,
            mealName = resolvedMeal,
            onDismiss = { selectedRecipe = null },
            onLog = { grams, label, count ->
                vm.change({ it.logRecipe(day, screen.mealId, recipe.id, grams, label, count) }, added(recipe.name, resolvedMeal))
                selectedRecipe = null
            },
            onEdit = {
                selectedRecipe = null
                onEditRecipe(recipe.id)
            },
        )
    }

    renaming?.let { food ->
        RenameDialog(
            food = food,
            onDismiss = { renaming = null },
            onSave = { name ->
                renaming = null
                scope.launch {
                    try {
                        vm.call { it.setLocalName(food.id, name) }
                        val updated = vm.call { it.food(food.id) }
                        selected = selected?.let { (_, r) -> updated to r }
                        vm.refresh()
                    } catch (e: CoreException) {
                        error = e
                    }
                }
            },
        )
    }

    if (quickAdd) {
        QuickAddDialog(
            onDismiss = { quickAdd = false },
            onAdd = { label, n ->
                quickAdd = false
                vm.change({ it.logQuick(day, screen.mealId, label, n) }, added(label, resolvedMeal))
            },
        )
    }
}

@Composable
private fun foodSubtitle(f: FoodView): String {
    val parts = mutableListOf<String>()
    f.brand?.let { parts += it }
    if (f.source != Source.USER) parts += f.source.label()
    parts += stringResource(R.string.kcal_per_100g, fmt(f.per100g.kcal))
    if (f.favorite) parts += stringResource(R.string.favorite_mark)
    return parts.joinToString(" · ")
}

@Composable
private fun recipeSubtitle(r: RecipeView): String {
    val parts = mutableListOf(stringResource(R.string.recipe))
    val n = r.nutrition
    val perPortion = n.perPortion
    parts +=
        if (perPortion != null) {
            stringResource(R.string.kcal_per_portion, fmt(perPortion.kcal))
        } else {
            stringResource(R.string.kcal_per_100g, fmt(n.per100g.kcal))
        }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecipeSheet(
    recipe: RecipeView,
    mealName: String,
    onDismiss: () -> Unit,
    onLog: (Double, String?, Double?) -> Unit,
    onEdit: () -> Unit,
) {
    // One portion by default when the recipe has portions, else 100 g.
    val amount = remember(recipe.id) { AmountState.default(recipe.servings) }
    GlassSheet(onDismiss = onDismiss, title = recipe.name) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(recipe.name, style = MaterialTheme.typography.titleLarge)
            Text(
                listOf(
                    stringResource(R.string.recipe),
                    pluralStringResource(R.plurals.ingredient_count, recipe.ingredients.size, recipe.ingredients.size),
                    stringResource(R.string.kcal_per_100g, fmt(recipe.nutrition.per100g.kcal)),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            AmountEditor(amount, preview = { g -> nutrientsForGrams(recipe.nutrition.per100g, g) })
            Button(
                onClick = { amount.grams?.let { onLog(it, amount.servingLabel, amount.servingCount) } },
                enabled = amount.grams != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.add_to_meal, mealName)) }
            TextButton(onClick = onEdit) { Text(stringResource(R.string.edit_recipe)) }
        }
    }
}

@Composable
private fun offSubtitle(o: OffFoodView): String {
    val parts = mutableListOf<String>()
    o.brand?.let { parts += it }
    o.per100g.kcal?.let { parts += stringResource(R.string.kcal_per_100g, fmt(it)) }
    if (!o.complete) parts += stringResource(R.string.off_values_missing)
    return parts.joinToString(" · ")
}

@Composable
private fun ListHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

@Composable
private fun FoodRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    quickAddLabel: String? = null,
    onQuickAdd: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onQuickAdd != null && quickAddLabel != null) GlyphButton("+", quickAddLabel, onQuickAdd)
    }
    HorizontalDivider()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AmountSheet(
    food: FoodView,
    recent: RecentFoodView?,
    mealName: String,
    onDismiss: () -> Unit,
    onLog: (Double, String?, Double?) -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onRename: () -> Unit,
) {
    val amount =
        remember(food.id) {
            AmountState.default(food.servings, recent?.lastGrams, recent?.lastServingLabel, recent?.lastServingCount)
        }
    GlassSheet(onDismiss = onDismiss, title = food.title()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(food.title(), style = MaterialTheme.typography.titleLarge)
            if (food.localName != null) {
                Text(
                    stringResource(R.string.original_name, food.name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val details =
                listOfNotNull(
                    food.brand,
                    food.source.label(),
                    when (food.prep) {
                        Prep.RAW -> stringResource(R.string.values_raw)
                        Prep.COOKED -> stringResource(R.string.values_cooked)
                        null -> null
                    },
                    stringResource(R.string.kcal_per_100g, fmt(food.per100g.kcal)),
                )
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            food.issues.forEach { InfoNote(it.describe()) }
            AmountEditor(amount, preview = { g -> nutrientsForGrams(food.per100g, g) })
            Button(
                onClick = { amount.grams?.let { onLog(it, amount.servingLabel, amount.servingCount) } },
                enabled = amount.grams != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.add_to_meal, mealName)) }
            FlowRow {
                TextButton(onClick = onToggleFavorite) {
                    Text(stringResource(if (food.favorite) R.string.remove_favorite else R.string.add_favorite))
                }
                if (food.source == Source.USER) {
                    TextButton(onClick = onEdit) { Text(stringResource(R.string.edit_food)) }
                } else {
                    // Database foods aren't edited in place (a re-import would undo it): rename or copy.
                    TextButton(onClick = onRename) { Text(stringResource(R.string.rename_food)) }
                    TextButton(onClick = onCopy) { Text(stringResource(R.string.copy_as_my_food)) }
                }
            }
        }
    }
}

/** The user's own name for a food (in the current language); blank or "original" removes it. */
@Composable
private fun RenameDialog(
    food: FoodView,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var name by remember { mutableStateOf(food.localName ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.rename_hint, food.name), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name.trim().ifEmpty { null }) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.use_original_name)) } },
    )
}

@Composable
private fun QuickAddDialog(
    onDismiss: () -> Unit,
    onAdd: (String, NutrientValues) -> Unit,
) {
    val defaultLabel = stringResource(R.string.quick_add)
    var label by remember { mutableStateOf("") }
    var kcal by remember { mutableStateOf("") }
    var protein by remember { mutableStateOf("") }
    var carbs by remember { mutableStateOf("") }
    var fat by remember { mutableStateOf("") }
    val kcalValue = parseNumber(kcal)?.takeIf { it >= 0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.quick_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text(stringResource(R.string.quick_add_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                NumberField(kcal, { kcal = it }, stringResource(R.string.kcal), Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(protein, { protein = it }, stringResource(R.string.protein_g), Modifier.weight(1f))
                    NumberField(carbs, { carbs = it }, stringResource(R.string.carbs_g), Modifier.weight(1f))
                    NumberField(fat, { fat = it }, stringResource(R.string.fat_g), Modifier.weight(1f), imeAction = ImeAction.Done)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = kcalValue != null, onClick = {
                onAdd(
                    label.trim().ifEmpty { defaultLabel },
                    NutrientValues(
                        kcal = kcalValue ?: 0.0,
                        protein = parseNumber(protein)?.coerceAtLeast(0.0) ?: 0.0,
                        carbs = parseNumber(carbs)?.coerceAtLeast(0.0) ?: 0.0,
                        fat = parseNumber(fat)?.coerceAtLeast(0.0) ?: 0.0,
                        fiber = null,
                        sugar = null,
                        satFat = null,
                        salt = null,
                    ),
                )
            }) { Text(stringResource(R.string.add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
