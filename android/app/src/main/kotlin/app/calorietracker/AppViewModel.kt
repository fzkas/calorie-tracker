package app.calorietracker

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.calorietracker.core.Core
import app.calorietracker.core.CoreException
import app.calorietracker.core.DailyTargets
import app.calorietracker.core.NewTargets
import app.calorietracker.core.PlanSettings
import app.calorietracker.core.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Which screen to show. */
sealed interface AppState {
    data object Loading : AppState

    data class Failed(
        val error: CoreException,
    ) : AppState

    /** Onboarding, or editing targets later ([current] is then the targets being replaced). */
    data class SetTargets(
        val profile: Profile?,
        val settings: PlanSettings,
        val current: DailyTargets?,
        val saving: Boolean = false,
        val saveError: CoreException? = null,
    ) : AppState

    data class Home(
        val targets: DailyTargets,
    ) : AppState
}

class AppViewModel(
    app: Application,
) : AndroidViewModel(app) {
    var state by mutableStateOf<AppState>(AppState.Loading)
        private set

    private suspend fun core(): Core = (getApplication<CalorieApp>()).core.await()

    private fun today(): String = LocalDate.now().toString()

    init {
        reload()
    }

    /** Shows Home if targets exist for today, otherwise onboarding. */
    fun reload() {
        viewModelScope.launch {
            state =
                try {
                    withContext(Dispatchers.IO) {
                        val core = core()
                        val targets = core.targetsFor(today())
                        if (targets != null) {
                            AppState.Home(targets)
                        } else {
                            AppState.SetTargets(core.profile(), core.planSettings(), current = null)
                        }
                    }
                } catch (e: CoreException) {
                    AppState.Failed(e)
                }
        }
    }

    fun editTargets() {
        val home = state as? AppState.Home ?: return
        viewModelScope.launch {
            state =
                try {
                    withContext(Dispatchers.IO) {
                        val core = core()
                        AppState.SetTargets(core.profile(), core.planSettings(), current = home.targets)
                    }
                } catch (e: CoreException) {
                    AppState.Failed(e)
                }
        }
    }

    fun saveTargets(
        profile: Profile,
        settings: PlanSettings,
        targets: NewTargets,
    ) {
        val editing = state as? AppState.SetTargets ?: return
        state = editing.copy(saving = true, saveError = null)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { core().saveTargets(today(), profile, settings, targets) }
                reload()
            } catch (e: CoreException) {
                state = editing.copy(saving = false, saveError = e)
            }
        }
    }
}
