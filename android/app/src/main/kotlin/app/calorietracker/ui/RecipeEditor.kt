package app.calorietracker.ui

import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.calorietracker.AppViewModel
import app.calorietracker.R
import app.calorietracker.Screen
import app.calorietracker.core.CoreException
import app.calorietracker.core.FoodView
import app.calorietracker.core.IngredientInput
import app.calorietracker.core.NutrientValues
import app.calorietracker.core.RecipeInput
import app.calorietracker.core.RecipeNutritionView
import app.calorietracker.core.nutrientsForGrams
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Stable
private class IngredientRow(
    val food: FoodView,
    grams: String,
) {
    var grams by mutableStateOf(grams)
}

/** The recipe editor's fields. Numbers stay as text until saved. */
@Stable
private class RecipeForm(
    name: String,
) {
    var name by mutableStateOf(name)
    val ingredients = mutableStateListOf<IngredientRow>()
    var cooked by mutableStateOf("")
    var portions by mutableStateOf("")

    /** For the live preview: rows with a usable weight. */
    fun previewInput(): RecipeInput? {
        val ing = ingredients.mapNotNull { r -> parseNumber(r.grams)?.takeIf { it > 0 }?.let { IngredientInput(r.food.id, it) } }
        if (ing.isEmpty()) return null
        return RecipeInput(
            name = name,
            ingredients = ing,
            cookedGrams = cookedValue(),
            portions = portions.trim().toUIntOrNull()?.takeIf { it > 0u },
        )
    }

    private fun cookedValue(): Double? = parseNumber(cooked)?.takeIf { it > 0 }

    /** Everything valid for saving, or null. */
    fun input(): RecipeInput? {
        if (name.isBlank() || ingredients.isEmpty()) return null
        if (ingredients.any { (parseNumber(it.grams) ?: 0.0) <= 0 }) return null
        if (cooked.isNotBlank() && cookedValue() == null) return null
        if (portions.isNotBlank() && portions.trim().toUIntOrNull()?.takeIf { it > 0u } == null) return null
        return previewInput()?.copy(name = name.trim())
    }
}

@Composable
fun RecipeEditorScreen(
    vm: AppViewModel,
    screen: Screen.EditRecipe,
    onBack: () -> Unit,
    onCreated: (Long) -> Unit,
) {
    val form = remember { RecipeForm(screen.prefillName) }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<CoreException?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val editing = screen.recipeId != null

    LaunchedEffect(screen.recipeId) {
        val id = screen.recipeId ?: return@LaunchedEffect
        try {
            val r = vm.call { it.recipe(id) }
            form.name = r.name
            form.ingredients.clear()
            r.ingredients.forEach { form.ingredients += IngredientRow(it.food, inputText(it.grams)) }
            form.cooked = r.cookedGrams?.let(::inputText) ?: ""
            form.portions = r.portions?.toString() ?: ""
        } catch (e: CoreException) {
            error = e
        }
    }

    // Live nutrition, computed in Rust from the ingredients' current values.
    val previewInput = form.previewInput()
    var preview by remember { mutableStateOf<RecipeNutritionView?>(null) }
    LaunchedEffect(previewInput) {
        if (previewInput == null) {
            preview = null
            return@LaunchedEffect
        }
        delay(100)
        preview = runCatching { vm.call { it.previewRecipe(previewInput) } }.getOrNull()
    }

    if (picking) {
        BackHandler { picking = false }
        IngredientPicker(
            vm = vm,
            onCancel = { picking = false },
            onPick = { food ->
                val grams = food.servings.firstOrNull()?.grams ?: 100.0
                form.ingredients += IngredientRow(food, inputText(grams))
                picking = false
            },
        )
        return
    }

    val input = form.input()
    TopChrome {
        GlassHeader {
            GlassIconButton(GlassIcons.Back, stringResource(R.string.back), onBack)
            HeaderTitle(stringResource(if (editing) R.string.edit_recipe else R.string.new_recipe), Modifier.weight(1f))
        }
    }
    val chrome = chromePadding()
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(chrome)
            .padding(bottom = 24.dp),
    ) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                value = form.name,
                onValueChange = { form.name = it },
                label = { Text(stringResource(R.string.recipe_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Section(stringResource(R.string.ingredients)) {
                form.ingredients.forEachIndexed { i, row ->
                    val g = parseNumber(row.grams)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1.5f)) {
                            Text(row.food.title(), style = MaterialTheme.typography.bodyLarge)
                            if (g != null && g > 0) {
                                Text(
                                    stringResource(R.string.kcal_value, fmt(nutrientsForGrams(row.food.per100g, g).kcal)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        NumberField(row.grams, { row.grams = it }, stringResource(R.string.grams_short), Modifier.weight(1f))
                        GlyphButton("✕", stringResource(R.string.remove_ingredient, row.food.title()), { form.ingredients.removeAt(i) })
                    }
                }
                if (form.ingredients.isEmpty()) Text(stringResource(R.string.no_ingredients_yet))
                OutlinedButton(onClick = { picking = true }) { Text(stringResource(R.string.add_ingredient)) }
                Text(
                    stringResource(R.string.ingredients_raw_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Section(stringResource(R.string.finished_dish)) {
                NumberField(form.cooked, { form.cooked = it }, stringResource(R.string.cooked_weight), Modifier.fillMaxWidth())
                Text(
                    preview?.let { stringResource(R.string.cooked_weight_hint, fmt(it.ingredientsGrams)) }
                        ?: stringResource(R.string.cooked_weight_hint_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = form.portions,
                    onValueChange = { v -> form.portions = v.filter { it.isDigit() }.take(3) },
                    label = { Text(stringResource(R.string.portions_optional)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            preview?.let { RecipeSummary(it) }

            error?.let { Text(it.describe(), color = MaterialTheme.colorScheme.error) }
            Button(
                enabled = input != null && !saving,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val toSave = input ?: return@Button
                    saving = true
                    scope.launch {
                        try {
                            val id = screen.recipeId
                            if (id == null) {
                                onCreated(vm.call { it.createRecipe(toSave) })
                            } else {
                                vm.call { it.updateRecipe(id, toSave) }
                                onBack()
                            }
                        } catch (e: CoreException) {
                            error = e
                            saving = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.save_recipe)) }
            if (input == null) {
                Text(
                    stringResource(R.string.recipe_required_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (editing) {
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.delete_recipe))
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_recipe_title)) },
            text = { Text(stringResource(R.string.delete_recipe_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val id = screen.recipeId ?: return@TextButton
                    scope.launch {
                        try {
                            vm.call { it.deleteRecipe(id) }
                            onBack()
                        } catch (e: CoreException) {
                            error = e
                        }
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Totals, per 100 g and per portion, with how they are computed. */
@Composable
fun RecipeSummary(n: RecipeNutritionView) {
    Section(stringResource(R.string.recipe_nutrition)) {
        @Composable
        fun line(
            label: String,
            v: NutrientValues,
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.preview_line, fmt(v.kcal), macroShort(v)), style = MaterialTheme.typography.bodyLarge)
        }
        n.perPortion?.let { line(stringResource(R.string.per_portion_of, fmt(n.portionGrams ?: 0.0)), it) }
        line(stringResource(R.string.per_100g_cooked), n.per100g)
        line(stringResource(R.string.whole_dish, fmt(n.finalGrams)), n.total)
        Text(
            stringResource(R.string.recipe_explain, fmt(n.total.kcal), fmt(n.finalGrams)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Full-screen food search for adding an ingredient. */
@Composable
private fun IngredientPicker(
    vm: AppViewModel,
    onCancel: () -> Unit,
    onPick: (FoodView) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<FoodView>>(emptyList()) }
    LaunchedEffect(query) {
        if (query.isBlank()) {
            results = runCatching { vm.call { core -> core.recentFoods(20u).map { it.food } } }.getOrDefault(emptyList())
            return@LaunchedEffect
        }
        delay(150)
        results = runCatching { vm.call { it.searchFoods(query) } }.getOrDefault(emptyList())
    }
    TopChrome {
        GlassHeader {
            GlassIconButton(GlassIcons.Back, stringResource(R.string.back), onCancel)
            HeaderTitle(stringResource(R.string.add_ingredient), Modifier.weight(1f))
        }
    }
    val pickerChrome = chromePadding()
    Column(Modifier.fillMaxSize().imePadding().padding(top = pickerChrome.calculateTopPadding())) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_my_foods)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.id }) { f ->
                Column(Modifier.fillMaxWidth().clickable { onPick(f) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(f.title(), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        listOfNotNull(f.brand, stringResource(R.string.kcal_per_100g, fmt(f.per100g.kcal))).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}
