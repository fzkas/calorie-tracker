package app.calorietracker.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.calorietracker.AppViewModel

/** Release builds have no Glass Lab (it lives in src/debug); the entry is hidden, this just goes back. */
@Composable
fun GlassLabScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    LaunchedEffect(Unit) { onBack() }
}
