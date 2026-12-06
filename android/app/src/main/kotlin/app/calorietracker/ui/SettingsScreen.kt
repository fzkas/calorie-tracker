package app.calorietracker.ui

import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassToggle
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.calorietracker.AppViewModel
import app.calorietracker.BuildConfig
import app.calorietracker.R
import app.calorietracker.UpdateState
import app.calorietracker.Updater
import app.calorietracker.core.CoreException
import app.calorietracker.core.DisplayMode
import app.calorietracker.core.MealView
import app.calorietracker.core.PlanSettings
import app.calorietracker.core.UpdateSettings
import app.calorietracker.core.coreVersion
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onBack: (() -> Unit)?,
    onChangeTargets: () -> Unit,
    onGlassLab: () -> Unit,
) {
    TopChrome {
        GlassHeader {
            onBack?.let { GlassIconButton(GlassIcons.Back, stringResource(R.string.back), it) }
            HeaderTitle(stringResource(R.string.settings), Modifier.weight(1f))
        }
    }
    val chrome = chromePadding()
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(chrome).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            DisplaySection(vm)
            AppearanceSection(vm)
            MealsSection(vm)
            TargetsSection(vm, onChangeTargets)
            LanguageSection()
            DataSection(vm)
            UpdatesSection(vm)
            AboutSection()
            if (BuildConfig.DEBUG) TextButton(onClick = onGlassLab) { Text(stringResource(R.string.glass_lab)) }
            Spacer(Modifier.height(72.dp))
        }
    }
}

// ---------- appearance ----------

@Composable
private fun AppearanceSection(vm: AppViewModel) {
    Section(stringResource(R.string.appearance)) {
        val on = vm.glass.reduceTransparency
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(value = on, role = Role.Switch) { vm.setReduceTransparency(it) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.reduce_transparency))
                Text(stringResource(R.string.reduce_transparency_hint), style = MaterialTheme.typography.bodySmall)
            }
            GlassToggle(checked = on, onCheckedChange = vm::setReduceTransparency, semantics = false)
        }
    }
}

// ---------- display ----------

@Composable
private fun DisplaySection(vm: AppViewModel) {
    Section(stringResource(R.string.display)) {
        Column(Modifier.selectableGroup()) {
            listOf(
                Triple(DisplayMode.FULL, R.string.display_full, R.string.display_full_hint),
                Triple(DisplayMode.MACROS_ONLY, R.string.display_macros, R.string.display_macros_hint),
                Triple(DisplayMode.JUST_LOG, R.string.display_just_log, R.string.display_just_log_hint),
            ).forEach { (mode, title, hint) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = vm.displayMode == mode, role = Role.RadioButton) {
                            vm.changeDisplayMode(mode)
                        }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = vm.displayMode == mode, onClick = null)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

// ---------- meals ----------

@Composable
private fun MealsSection(vm: AppViewModel) {
    var meals by remember { mutableStateOf<List<MealView>>(emptyList()) }
    var renaming by remember { mutableStateOf<MealView?>(null) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(vm.revision) { meals = runCatching { vm.call { it.allMeals() } }.getOrDefault(emptyList()) }

    fun move(
        index: Int,
        by: Int,
    ) {
        val ids = meals.map { it.id }.toMutableList()
        val to = index + by
        if (to !in ids.indices) return
        ids.add(to, ids.removeAt(index))
        vm.change({ it.reorderMeals(ids) })
    }

    Section(stringResource(R.string.meals)) {
        Text(stringResource(R.string.meals_hint), style = MaterialTheme.typography.bodySmall)
        meals.forEachIndexed { i, meal ->
            val name = meal.name()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyLarge)
                    if (meal.archived) Text(stringResource(R.string.meal_hidden), style = MaterialTheme.typography.bodySmall)
                }
                GlyphButton("↑", stringResource(R.string.move_up, name), { move(i, -1) }, enabled = i > 0)
                GlyphButton("↓", stringResource(R.string.move_down, name), { move(i, 1) }, enabled = i < meals.lastIndex)
                Box {
                    var open by remember { mutableStateOf(false) }
                    GlyphButton("⋮", stringResource(R.string.meal_options, name), { open = true })
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.rename_food)) }, onClick = {
                            open = false
                            renaming = meal
                        })
                        if (meal.kind != null && meal.customName != null) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.reset_name)) }, onClick = {
                                open = false
                                vm.change({ it.renameMeal(meal.id, null) })
                            })
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(if (meal.archived) R.string.show_meal else R.string.hide_meal)) },
                            onClick = {
                                open = false
                                vm.change({ it.setMealHidden(meal.id, !meal.archived) })
                            },
                        )
                    }
                }
            }
        }
        OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.add_meal)) }
    }

    renaming?.let { meal ->
        NameDialog(
            title = stringResource(R.string.rename_meal),
            initial = meal.customName ?: "",
            onDismiss = { renaming = null },
            onSave = { name ->
                renaming = null
                vm.change({ it.renameMeal(meal.id, name) })
            },
        )
    }
    if (adding) {
        NameDialog(
            title = stringResource(R.string.add_meal),
            initial = "",
            onDismiss = { adding = false },
            onSave = { name ->
                adding = false
                vm.change({ it.addMeal(name) })
            },
        )
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.meal_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------- targets and plan numbers ----------

@Composable
private fun TargetsSection(
    vm: AppViewModel,
    onChangeTargets: () -> Unit,
) {
    var loaded by remember { mutableStateOf<PlanSettings?>(null) }
    var protein by remember { mutableStateOf("") }
    var fatMin by remember { mutableStateOf("") }
    var fatShare by remember { mutableStateOf("") }
    var kcalPerKg by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val s = runCatching { vm.call { it.planSettings() } }.getOrNull() ?: return@LaunchedEffect
        loaded = s
        protein = inputText(s.proteinGPerKg)
        fatMin = inputText(s.fatMinGPerKg)
        fatShare = inputText(s.fatShareOfKcal * 100)
        kcalPerKg = inputText(s.kcalPerKg)
    }

    Section(stringResource(R.string.targets_section)) {
        OutlinedButton(onClick = onChangeTargets) { Text(stringResource(R.string.change_targets)) }
        Text(stringResource(R.string.plan_numbers_hint), style = MaterialTheme.typography.bodySmall)
        NumberField(protein, { protein = it }, stringResource(R.string.protein_per_kg), Modifier.fillMaxWidth())
        NumberField(fatMin, { fatMin = it }, stringResource(R.string.fat_min_per_kg), Modifier.fillMaxWidth())
        NumberField(fatShare, { fatShare = it }, stringResource(R.string.fat_share_percent), Modifier.fillMaxWidth())
        NumberField(kcalPerKg, { kcalPerKg = it }, stringResource(R.string.kcal_per_kg_label), Modifier.fillMaxWidth())
        error?.let { InfoNote(it) }
        Button(
            enabled = loaded != null,
            onClick = {
                val values = listOf(protein, fatMin, fatShare, kcalPerKg).map(::parseNumber)
                if (values.any { it == null }) {
                    error = context.getString(R.string.plan_numbers_invalid)
                    return@Button
                }
                val s = PlanSettings(values[0]!!, values[1]!!, values[2]!! / 100, values[3]!!)
                scope.launch {
                    error =
                        try {
                            vm.call { it.setPlanSettings(s) }
                            vm.snackbar =
                                app.calorietracker.SnackbarRequest({ ctx -> ctx.getString(R.string.plan_numbers_saved) })
                            null
                        } catch (e: CoreException) {
                            context.getString(R.string.plan_numbers_invalid)
                        }
                }
            },
        ) { Text(stringResource(R.string.save)) }
    }
}

// ---------- language ----------

@Composable
private fun LanguageSection() {
    val context = LocalContext.current
    Section(stringResource(R.string.language)) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Text(stringResource(R.string.language_hint), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:${context.packageName}")),
                )
            }) { Text(stringResource(R.string.change_language)) }
        } else {
            Text(stringResource(R.string.language_hint_old), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ---------- data ----------

@Composable
private fun DataSection(vm: AppViewModel) {
    var confirmRestore by remember { mutableStateOf<Uri?>(null) }
    val saveBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri?.let(vm::exportBackup)
        }
    val saveCsv =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri?.let(vm::exportCsv)
        }
    val openBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> confirmRestore = uri }
    val today = LocalDate.now()

    Section(stringResource(R.string.data)) {
        Text(stringResource(R.string.data_hint), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { saveBackup.launch("calorie-tracker-backup-$today.json") }) {
            Text(stringResource(R.string.export_backup))
        }
        OutlinedButton(onClick = { saveCsv.launch("calorie-tracker-csv-$today.zip") }) {
            Text(stringResource(R.string.export_csv))
        }
        Text(stringResource(R.string.export_csv_hint), style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        OutlinedButton(onClick = { openBackup.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }) {
            Text(stringResource(R.string.restore_backup))
        }
    }

    confirmRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text(stringResource(R.string.restore_title)) },
            text = { Text(stringResource(R.string.restore_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    vm.importBackup(uri)
                }) { Text(stringResource(R.string.restore_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

// ---------- updates ----------

@Composable
private fun UpdatesSection(vm: AppViewModel) {
    Section(stringResource(R.string.updates)) {
        Text(stringResource(R.string.version_is, Updater.currentVersion))
        if (Updater.checkUrl == null) {
            Text(stringResource(R.string.updates_not_configured), style = MaterialTheme.typography.bodySmall)
            return@Section
        }
        var settings by remember { mutableStateOf<UpdateSettings?>(null) }
        LaunchedEffect(vm.revision) { settings = runCatching { vm.call { it.updateSettings() } }.getOrNull() }
        settings?.let { s ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = s.autoCheck, role = Role.Switch) { on ->
                        vm.change({ it.setUpdateSettings(s.copy(autoCheck = on)) })
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.auto_update_check))
                    Text(
                        stringResource(R.string.auto_update_check_hint, BuildConfig.UPDATE_REPO),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                GlassToggle(
                    checked = s.autoCheck,
                    onCheckedChange = { on -> vm.change({ it.setUpdateSettings(s.copy(autoCheck = on)) }) },
                    semantics = false,
                )
            }
        }
        UpdateStatus(vm, showIdleButton = true)
    }
}

/** The update state with its action. Also used by the dashboard banner. */
@Composable
fun UpdateStatus(
    vm: AppViewModel,
    showIdleButton: Boolean,
) {
    val context = LocalContext.current
    when (val u = vm.update) {
        UpdateState.Idle ->
            if (showIdleButton) {
                OutlinedButton(onClick = { vm.checkForUpdate(manual = true) }) { Text(stringResource(R.string.check_now)) }
            }
        UpdateState.Checking -> Text(stringResource(R.string.checking_updates))
        UpdateState.UpToDate -> {
            Text(stringResource(R.string.up_to_date))
            if (showIdleButton) {
                OutlinedButton(onClick = { vm.checkForUpdate(manual = true) }) { Text(stringResource(R.string.check_now)) }
            }
        }
        is UpdateState.Available -> {
            Text(stringResource(R.string.update_available, u.release.version), style = MaterialTheme.typography.titleMedium)
            if (u.release.notes.isNotBlank()) Text(u.release.notes, style = MaterialTheme.typography.bodySmall)
            if (Updater.canInstall(context)) {
                Button(onClick = { vm.downloadUpdate(u.release) }) {
                    Text(stringResource(R.string.download_and_install, fmt(u.release.apkSize.toDouble() / 1_000_000, 1)))
                }
            } else {
                InfoNote(stringResource(R.string.allow_installs_hint))
                Button(onClick = { Updater.openInstallPermissionSettings(context) }) {
                    Text(stringResource(R.string.allow_installs))
                }
            }
        }
        is UpdateState.Downloading -> {
            Text(stringResource(R.string.downloading_update, u.release.version))
            LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
        }
        is UpdateState.Failed -> {
            InfoNote(stringResource(R.string.update_failed))
            OutlinedButton(onClick = {
                val r = u.release
                if (r != null) vm.downloadUpdate(r) else vm.checkForUpdate(manual = true)
            }) { Text(stringResource(R.string.try_again)) }
        }
    }
}

// ---------- about ----------

@Composable
private fun AboutSection() {
    Section(stringResource(R.string.about)) {
        Text(stringResource(R.string.about_text, Updater.currentVersion, coreVersion()), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.about_privacy), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.about_sources), style = MaterialTheme.typography.bodySmall)
    }
}
