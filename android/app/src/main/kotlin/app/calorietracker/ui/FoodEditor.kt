package app.calorietracker.ui

import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import app.calorietracker.AppViewModel
import app.calorietracker.R
import app.calorietracker.Screen
import app.calorietracker.core.CoreException
import app.calorietracker.core.FoodInput
import app.calorietracker.core.FoodView
import app.calorietracker.core.NutrientValues
import app.calorietracker.core.OffFoodView
import app.calorietracker.core.Prep
import app.calorietracker.core.ServingView
import app.calorietracker.core.checkFood
import kotlinx.coroutines.launch

@Stable
private class ServingRow(
    label: String = "",
    grams: String = "",
) {
    var label by mutableStateOf(label)
    var grams by mutableStateOf(grams)
}

/** The food editor's text fields. Numbers stay as text until saved. */
@Stable
private class FoodForm(
    name: String,
) {
    var name by mutableStateOf(name)
    var brand by mutableStateOf("")
    var barcode by mutableStateOf("")
    var prep by mutableStateOf<Prep?>(null)
    var perServing by mutableStateOf(false)
    var perGrams by mutableStateOf("")
    var kcal by mutableStateOf("")
    var fat by mutableStateOf("")
    var satFat by mutableStateOf("")
    var carbs by mutableStateOf("")
    var sugar by mutableStateOf("")
    var fiber by mutableStateOf("")
    var protein by mutableStateOf("")
    var salt by mutableStateOf("")
    val servings = mutableStateListOf<ServingRow>()

    fun load(f: FoodView) {
        name = f.title()
        brand = f.brand ?: ""
        barcode = f.barcode ?: ""
        prep = f.prep
        perServing = false
        val n = f.per100g
        kcal = inputText(n.kcal)
        fat = inputText(n.fat)
        satFat = n.satFat?.let(::inputText) ?: ""
        carbs = inputText(n.carbs)
        sugar = n.sugar?.let(::inputText) ?: ""
        fiber = n.fiber?.let(::inputText) ?: ""
        protein = inputText(n.protein)
        salt = n.salt?.let(::inputText) ?: ""
        servings.clear()
        f.servings.forEach { servings += ServingRow(it.label, inputText(it.grams)) }
    }

    /** Starts from an Open Food Facts product that lacks some values: the user fills in the rest. */
    fun loadDraft(off: OffFoodView) {
        name = off.localName ?: off.name
        brand = off.brand ?: ""
        barcode = off.barcode
        perServing = false
        val n = off.per100g
        kcal = n.kcal?.let(::inputText) ?: ""
        fat = n.fat?.let(::inputText) ?: ""
        satFat = n.satFat?.let(::inputText) ?: ""
        carbs = n.carbs?.let(::inputText) ?: ""
        sugar = n.sugar?.let(::inputText) ?: ""
        fiber = n.fiber?.let(::inputText) ?: ""
        protein = n.protein?.let(::inputText) ?: ""
        salt = n.salt?.let(::inputText) ?: ""
        servings.clear()
        off.serving?.let { servings += ServingRow(it.label, inputText(it.grams)) }
    }

    /** The amount the values refer to: 100 g, or the serving size. */
    fun valuesPerGrams(): Double? = if (perServing) parseNumber(perGrams)?.takeIf { it > 0 } else 100.0

    fun nutrients(): NutrientValues? {
        fun opt(s: String) = if (s.isBlank()) null else parseNumber(s)
        return NutrientValues(
            kcal = parseNumber(kcal) ?: return null,
            protein = parseNumber(protein) ?: return null,
            carbs = parseNumber(carbs) ?: return null,
            fat = parseNumber(fat) ?: return null,
            fiber = opt(fiber),
            sugar = opt(sugar),
            satFat = opt(satFat),
            salt = opt(salt),
        )
    }

    /** Filled serving rows; null if a row is half filled or invalid. */
    fun servingViews(): List<ServingView>? =
        servings
            .filter { it.label.isNotBlank() || it.grams.isNotBlank() }
            .map { row ->
                val g = parseNumber(row.grams)?.takeIf { it > 0 } ?: return null
                if (row.label.isBlank()) return null
                ServingView(row.label.trim(), g)
            }

    fun input(): FoodInput? {
        if (name.isBlank()) return null
        return FoodInput(
            name = name.trim(),
            brand = brand,
            barcode = barcode,
            prep = prep,
            valuesPerGrams = valuesPerGrams() ?: return null,
            nutrients = nutrients() ?: return null,
            servings = servingViews() ?: return null,
        )
    }
}

@Composable
fun FoodEditorScreen(
    vm: AppViewModel,
    screen: Screen.EditFood,
    onBack: () -> Unit,
    onCreated: (Long) -> Unit,
) {
    val form =
        remember {
            FoodForm(screen.prefillName).apply {
                barcode = screen.prefillBarcode
                screen.draft?.let(::loadDraft)
            }
        }
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<CoreException?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val editing = screen.foodId != null

    LaunchedEffect(screen.foodId, screen.copyFromId) {
        val id = screen.foodId ?: screen.copyFromId ?: return@LaunchedEffect
        try {
            form.load(vm.call { it.food(id) })
        } catch (e: CoreException) {
            error = e
        }
    }

    val input = form.input()
    val issues =
        remember(form.nutrients(), form.valuesPerGrams()) {
            val n = form.nutrients()
            val per = form.valuesPerGrams()
            if (n == null || per == null) emptyList() else checkFood(per, n)
        }

    TopChrome {
        GlassHeader {
            GlassIconButton(GlassIcons.Back, stringResource(R.string.back), onBack)
            HeaderTitle(stringResource(if (editing) R.string.edit_food else R.string.new_food), Modifier.weight(1f))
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
            if (screen.draft != null) InfoNote(stringResource(R.string.off_incomplete))
            TextInput(form.name, { form.name = it }, stringResource(R.string.food_name))
            TextInput(form.brand, { form.brand = it }, stringResource(R.string.food_brand_optional))
            TextInput(form.barcode, { form.barcode = it }, stringResource(R.string.food_barcode_optional))

            Section(stringResource(R.string.values_refer_to)) {
                Choice(listOf(false, true), form.perServing, {
                    stringResource(if (it) R.string.per_serving else R.string.per_100g)
                }) { form.perServing = it }
                if (form.perServing) {
                    NumberField(form.perGrams, { form.perGrams = it }, stringResource(R.string.serving_size_g), Modifier.fillMaxWidth())
                }
                Choice(listOf(null, Prep.RAW, Prep.COOKED), form.prep, {
                    stringResource(
                        when (it) {
                            null -> R.string.prep_unspecified
                            Prep.RAW -> R.string.prep_raw
                            Prep.COOKED -> R.string.prep_cooked
                        },
                    )
                }) { form.prep = it }
            }

            // Same order as the EU nutrition label.
            Section(stringResource(R.string.nutrition)) {
                NumberField(form.kcal, { form.kcal = it }, stringResource(R.string.energy_kcal), Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(form.fat, { form.fat = it }, stringResource(R.string.fat_g), Modifier.weight(1f))
                    NumberField(form.satFat, { form.satFat = it }, stringResource(R.string.sat_fat_g), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(form.carbs, { form.carbs = it }, stringResource(R.string.carbs_g), Modifier.weight(1f))
                    NumberField(form.sugar, { form.sugar = it }, stringResource(R.string.sugar_g), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(form.fiber, { form.fiber = it }, stringResource(R.string.fiber_g), Modifier.weight(1f))
                    NumberField(form.protein, { form.protein = it }, stringResource(R.string.protein_g), Modifier.weight(1f))
                }
                NumberField(form.salt, { form.salt = it }, stringResource(R.string.salt_g), Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.optional_fields_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            issues.forEach { InfoNote(it.describe()) }

            Section(stringResource(R.string.servings)) {
                form.servings.forEachIndexed { i, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = row.label,
                            onValueChange = { row.label = it },
                            label = { Text(stringResource(R.string.serving_name)) },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f),
                        )
                        NumberField(row.grams, { row.grams = it }, stringResource(R.string.grams_short), Modifier.weight(1f))
                        GlyphButton("✕", stringResource(R.string.remove_serving), { form.servings.removeAt(i) })
                    }
                }
                TextButton(onClick = { form.servings += ServingRow() }) { Text(stringResource(R.string.add_serving)) }
                if (form.servingViews() == null) InfoNote(stringResource(R.string.serving_incomplete))
            }

            error?.let { Text(it.describe(), color = MaterialTheme.colorScheme.error) }
            Button(
                enabled = input != null && !saving,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val toSave = input ?: return@Button
                    saving = true
                    scope.launch {
                        try {
                            val id = screen.foodId
                            if (id == null) {
                                val created = vm.call { it.createFood(toSave) }
                                onCreated(created)
                            } else {
                                vm.call { it.updateFood(id, toSave) }
                                onBack()
                            }
                        } catch (e: CoreException) {
                            error = e
                            saving = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.save_food)) }
            if (input == null) {
                Text(
                    stringResource(R.string.food_required_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (editing) {
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.delete_food))
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_food_title)) },
            text = { Text(stringResource(R.string.delete_food_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val id = screen.foodId ?: return@TextButton
                    scope.launch {
                        try {
                            vm.call { it.deleteFood(id) }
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

@Composable
private fun TextInput(
    value: String,
    onChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}
