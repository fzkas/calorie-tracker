package app.calorietracker.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// A calm blue: no red/green meaning anywhere, so over/under never looks like a warning (principle 3)
// and nothing depends on telling red from green (colour-blind safe).
/** The accent for text/icons on light glass and on dark glass (the light and dark theme primaries). */
val AccentOnLight = Color(0xFF0B6A8A)
val AccentOnDark = Color(0xFF7FD0F5)

private val Light =
    lightColorScheme(
        primary = AccentOnLight,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFC0E8FF),
        onPrimaryContainer = Color(0xFF001E2C),
        secondaryContainer = Color(0xFFDCE4EA),
        onSecondaryContainer = Color(0xFF151D22),
    )

private val Dark =
    darkColorScheme(
        primary = AccentOnDark,
        onPrimary = Color(0xFF003549),
        primaryContainer = Color(0xFF004D68),
        onPrimaryContainer = Color(0xFFC0E8FF),
        secondaryContainer = Color(0xFF3D4850),
        onSecondaryContainer = Color(0xFFDCE4EA),
    )

@Composable
fun CalorieTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
