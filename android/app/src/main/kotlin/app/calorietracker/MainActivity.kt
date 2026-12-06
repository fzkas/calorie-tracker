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
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.calorietracker.ui.CalorieTheme
import app.calorietracker.ui.HomeScreen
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
                    when (val s = vm.state) {
                        AppState.Loading ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        is AppState.Failed ->
                            Column(
                                Modifier.fillMaxSize().padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(stringResource(R.string.error_title), style = MaterialTheme.typography.titleLarge)
                                Text(s.error.describe())
                            }
                        is AppState.SetTargets -> {
                            val editing = s.current != null
                            if (editing) BackHandler { vm.reload() }
                            SetTargetsScreen(
                                state = s,
                                onSave = vm::saveTargets,
                                onCancel = if (editing) vm::reload else null,
                            )
                        }
                        is AppState.Home -> HomeScreen(s.targets, onChangeTargets = vm::editTargets)
                    }
                }
            }
        }
    }
}
