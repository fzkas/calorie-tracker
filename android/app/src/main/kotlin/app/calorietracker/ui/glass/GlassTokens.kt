package app.calorietracker.ui.glass

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Every number that shapes the glass, in one place. The debug-only Glass Lab edits a copy of these live
 * ([GlassEnvironment.tokens]), so they can be tuned on a phone.
 *
 * Words used below:
 * - lens: the content behind bends near the rim, like looking through the edge of a glass drop.
 *   [lensHeight] is how far in from the rim the bending reaches, [lensAmount] how far pixels move.
 * - dispersion: a faint colour fringe at the rim (red and blue bend by different amounts).
 * - tint: a thin light or dark wash over the glass so text on it stays readable.
 */
@Immutable
data class GlassTokens(
    // Bars and buttons (the navigation layer).
    val blur: Dp = 4.dp,
    val lensHeight: Dp = 18.dp,
    val lensAmount: Dp = 26.dp,
    val dispersion: Boolean = true,
    val saturation: Float = 1.6f,
    /** Lowest tint alpha; it is raised automatically when the content below needs it (WCAG AA). */
    val minTint: Float = 0.18f,
    /** Highest tint alpha the readability rule may use before it gives up on transparency. */
    val maxTint: Float = 0.82f,
    val highlightAlpha: Float = 0.6f,
    val highlightWidth: Dp = 0.75.dp,
    /** Direction of the light on the rim, in degrees (0 = from the left, 90 = from above). */
    val highlightAngle: Float = 60f,
    val shadowAlpha: Float = 0.10f,
    /** How strongly the accent colour tints selected/primary glass. */
    val accentTint: Float = 0.55f,
    // Sheets and menus: bigger surfaces, more blur, a thicker tint (iOS sheets are fairly opaque too).
    val sheetBlur: Dp = 18.dp,
    val sheetLensHeight: Dp = 24.dp,
    val sheetLensAmount: Dp = 32.dp,
    val sheetTint: Float = 0.62f,
    // Interaction.
    /** Scale while pressed (about +6 %). */
    val pressScale: Float = 1.06f,
    val pressGlow: Float = 0.16f,
    // Geometry.
    val barHeight: Dp = 64.dp,
    /** Gap between floating bars and the screen edges. */
    val edgeInset: Dp = 14.dp,
    val headerButton: Dp = 48.dp,
    val menuRadius: Dp = 26.dp,
    /** Scroll-edge fade under the bars: alpha at the screen edge. */
    val edgeFade: Float = 0.8f,
    /** Solid fallback: alpha of the surface colour. */
    val solidAlpha: Float = 0.94f,
)

/** The springs. Liquid shapes overshoot a little and settle; nothing moves linearly. */
object GlassMotion {
    /** Shapes changing size or position (menu from a button, bar shrinking). */
    fun <T> morph(reduceMotion: Boolean, visibilityThreshold: T? = null): AnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.72f, stiffness = 420f, visibilityThreshold = visibilityThreshold)

    /** Sheets sliding in: less bounce, since they are big. */
    fun <T> sheet(reduceMotion: Boolean, visibilityThreshold: T? = null): AnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = visibilityThreshold)

    /** Press in / out. */
    fun <T> press(reduceMotion: Boolean, visibilityThreshold: T? = null): AnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = 0.5f, stiffness = 300f, visibilityThreshold = visibilityThreshold)
}
