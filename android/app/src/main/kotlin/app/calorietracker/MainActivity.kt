package app.calorietracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.calorietracker.core.Core
import app.calorietracker.core.CoreException
import app.calorietracker.core.coreVersion

/** What the start screen shows about the database. */
private sealed interface DbStatus {
    data class Ready(val schema: UInt, val sqlite: String) : DbStatus

    data class Failed(val message: String) : DbStatus
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // M1: opened on the main thread for simplicity; M2 moves this into an app-wide holder.
        val status =
            try {
                val core = Core.open(filesDir.resolve("calorie-tracker.db").path)
                DbStatus.Ready(core.schemaVersion(), core.sqliteVersion())
            } catch (e: CoreException) {
                DbStatus.Failed(e.toString())
            }
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                StatusScreen(rustVersion = coreVersion(), db = status)
            }
        }
    }
}

@Composable
private fun StatusScreen(
    rustVersion: String,
    db: DbStatus,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.rust_core_loaded, rustVersion), style = MaterialTheme.typography.bodyLarge)
            val dbText =
                when (db) {
                    is DbStatus.Ready -> stringResource(R.string.database_ready, db.schema.toInt(), db.sqlite)
                    is DbStatus.Failed -> stringResource(R.string.database_failed, db.message)
                }
            Text(dbText, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
