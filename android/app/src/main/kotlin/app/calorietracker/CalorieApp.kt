package app.calorietracker

import android.app.Application
import app.calorietracker.core.Core
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** Process-wide state. Holds the one [Core] (database handle), opened off the main thread. */
class CalorieApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Await this from a coroutine; throws if the database couldn't be opened. */
    val core: Deferred<Core> by lazy {
        scope.async { Core.open(filesDir.resolve("calorie-tracker.db").path) }
    }
}
