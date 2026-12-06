package app.calorietracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.calorietracker.ui.AddFoodScreen
import app.calorietracker.ui.CalorieTheme
import app.calorietracker.ui.DashboardScreen
import app.calorietracker.ui.FoodEditorScreen
import app.calorietracker.ui.RecipeEditorScreen
import app.calorietracker.ui.SettingsScreen
import app.calorietracker.ui.WeightScreen
import app.calorietracker.ui.ScanScreen
import app.calorietracker.ui.SetTargetsScreen
import app.calorietracker.ui.describe
import app.calorietracker.ui.GlassLabScreen
import app.calorietracker.ui.glass.GlassBottomBar
import app.calorietracker.ui.glass.GlassHost
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.GlassSnackbar
import app.calorietracker.ui.glass.GlassTab

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.glass.readSystem(this)
        setContent {
            CalorieTheme {
                Surface(Modifier.fillMaxSize()) {
                    vm.setLanguage(resources.configuration.locales[0].language)
                    val snackbarHost = remember { SnackbarHostState() }
                    GlassHost(
                        env = vm.glass,
                        chrome = vm.chrome,
                        bottomBar = { BottomBar(vm) },
                        snackbar = { SnackbarHost(snackbarHost) { GlassSnackbar(it) } },
                    ) { AppContent(vm) }
                    Snackbars(vm, snackbarHost)
                }
            }
        }
    }

    // "Remove animations", high-contrast text and the like may have changed while the app was away.
    override fun onResume() {
        super.onResume()
        vm.glass.readSystem(this)
    }
}

/** The tab screens; the bar shows only on them. */
private val Tabs = listOf(Screen.Dashboard, Screen.Weight, Screen.Settings)

@Composable
private fun BottomBar(vm: AppViewModel) {
    val top = vm.stack.lastOrNull()
    val visible = vm.state == AppState.Ready && vm.stack.size == 1 && top in Tabs
    val reduceMotion = vm.glass.reduceMotion
    AnimatedVisibility(
        visible = visible,
        enter = if (reduceMotion) fadeIn(snap()) else slideInVertically(spring(0.8f, 380f)) { it } + fadeIn(),
        exit = if (reduceMotion) fadeOut(snap()) else slideOutVertically(spring(0.9f, 500f)) { it } + fadeOut(),
    ) {
        GlassBottomBar(
            tabs =
                listOf(
                    GlassTab(GlassIcons.Today, stringResource(R.string.tab_diary)),
                    GlassTab(GlassIcons.Trend, stringResource(R.string.weight_title)),
                    GlassTab(GlassIcons.Sliders, stringResource(R.string.settings)),
                ),
            selected = Tabs.indexOf(top).coerceAtLeast(0),
            onSelect = { vm.selectTab(Tabs[it]) },
            actionIcon = GlassIcons.Plus,
            actionLabel = stringResource(R.string.add_food),
            onAction = vm::quickAdd,
            collapsed = vm.chrome.barCollapsed,
            expandLabel = stringResource(R.string.expand_tabs),
            onExpand = { vm.chrome.barCollapsed = false },
        )
    }
}

@Composable
private fun AppContent(vm: AppViewModel) {
    when (val s = vm.state) {
        is AppState.Loading ->
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                if (s.preparingFoods) Text(stringResource(R.string.preparing_foods))
            }
        is AppState.Failed ->
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text(stringResource(R.string.error_title), style = MaterialTheme.typography.titleLarge)
                Text(s.error.describe())
            }
        is AppState.SetTargets -> {
            val editing = s.current != null
            if (editing) BackHandler { vm.reload() }
            SetTargetsScreen(state = s, onSave = vm::saveTargets, onCancel = if (editing) vm::reload else null)
        }
        AppState.Ready -> {
            // Back leaves a pushed screen; on another tab it goes to the diary first.
            BackHandler(enabled = vm.stack.size > 1 || vm.stack.last() != Screen.Dashboard) {
                if (!vm.back()) vm.selectTab(Screen.Dashboard)
            }
            when (val screen = vm.stack.last()) {
                Screen.Dashboard ->
                    DashboardScreen(
                        vm = vm,
                        onAddFood = { day, meal -> vm.navigate(Screen.AddFood(day, meal)) },
                        onChangeTargets = vm::editTargets,
                    )
                Screen.Settings ->
                    SettingsScreen(
                        vm,
                        onBack = if (vm.stack.size > 1) ({ vm.back() }) else null,
                        onChangeTargets = vm::editTargets,
                        onGlassLab = { vm.navigate(Screen.GlassLab) },
                    )
                Screen.Weight -> WeightScreen(vm, onBack = if (vm.stack.size > 1) ({ vm.back() }) else null)
                Screen.GlassLab -> GlassLabScreen(vm, onBack = { vm.back() })
                is Screen.AddFood ->
                    AddFoodScreen(
                        vm = vm,
                        screen = screen,
                        onBack = { vm.back() },
                        onNewFood = { name -> vm.navigate(Screen.EditFood(null, name)) },
                        onEditFood = { id -> vm.navigate(Screen.EditFood(id)) },
                        onCopyFood = { id -> vm.navigate(Screen.EditFood(null, copyFromId = id)) },
                        onScan = { vm.navigate(Screen.Scan(screen.day, screen.mealId)) },
                        onOffDraft = { off -> vm.navigate(Screen.EditFood(null, draft = off)) },
                        onNewRecipe = { name -> vm.navigate(Screen.EditRecipe(null, name)) },
                        onEditRecipe = { id -> vm.navigate(Screen.EditRecipe(id)) },
                    )
                is Screen.EditRecipe ->
                    RecipeEditorScreen(
                        vm = vm,
                        screen = screen,
                        onBack = {
                            vm.back()
                            vm.refresh()
                        },
                        onCreated = vm::recipeCreated,
                    )
                is Screen.Scan ->
                    ScanScreen(
                        vm = vm,
                        onBack = { vm.back() },
                        // Back to the add screen with the food's amount sheet open.
                        onFound = vm::foodCreated,
                        onIncomplete = { off -> vm.replaceTop(Screen.EditFood(null, draft = off)) },
                        onCreate = { code -> vm.replaceTop(Screen.EditFood(null, prefillBarcode = code)) },
                    )
                is Screen.EditFood ->
                    FoodEditorScreen(
                        vm = vm,
                        screen = screen,
                        onBack = {
                            vm.back()
                            vm.refresh()
                        },
                        onCreated = vm::foodCreated,
                    )
            }
        }
    }
}

/** Shows [AppViewModel.snackbar] requests; Undo runs the request's undo action. */
@Composable
private fun Snackbars(
    vm: AppViewModel,
    host: SnackbarHostState,
) {
    val context = LocalContext.current
    val undoLabel = stringResource(R.string.undo)
    val request = vm.snackbar
    LaunchedEffect(request) {
        if (request == null) return@LaunchedEffect
        val result =
            host.showSnackbar(
                message = request.text(context),
                actionLabel = if (request.undo != null) undoLabel else null,
                duration = if (request.undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
        if (result == SnackbarResult.ActionPerformed) vm.undo(request)
        if (vm.snackbar === request) vm.snackbar = null
    }
}
