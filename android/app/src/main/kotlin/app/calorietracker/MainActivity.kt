package app.calorietracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.lifecycle.viewmodel.compose.viewModel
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CalorieTheme {
                Surface(Modifier.fillMaxSize()) {
                    val vm: AppViewModel = viewModel()
                    vm.setLanguage(resources.configuration.locales[0].language)
                    val snackbarHost = remember { SnackbarHostState() }
                    Box(Modifier.fillMaxSize()) {
                        AppContent(vm)
                        SnackbarHost(
                            snackbarHost,
                            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding(),
                        )
                    }
                    Snackbars(vm, snackbarHost)
                }
            }
        }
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
            BackHandler(enabled = vm.stack.size > 1) { vm.back() }
            when (val screen = vm.stack.last()) {
                Screen.Dashboard ->
                    DashboardScreen(
                        vm = vm,
                        onAddFood = { day, meal -> vm.navigate(Screen.AddFood(day, meal)) },
                        onChangeTargets = vm::editTargets,
                        onWeight = { vm.navigate(Screen.Weight) },
                        onSettings = { vm.navigate(Screen.Settings) },
                    )
                Screen.Settings -> SettingsScreen(vm, onBack = { vm.back() }, onChangeTargets = vm::editTargets)
                Screen.Weight -> WeightScreen(vm, onBack = { vm.back() })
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
