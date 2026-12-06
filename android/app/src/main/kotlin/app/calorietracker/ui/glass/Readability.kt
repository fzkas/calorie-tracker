package app.calorietracker.ui.glass

import android.graphics.Bitmap
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.Animatable as FloatAnimatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** WCAG AA for normal text. */
const val AA_CONTRAST = 4.5f

/** Text colour plus the tint under it that keeps that text readable. */
data class GlassTreatment(
    val content: Color,
    val tint: Color,
    val tintAlpha: Float,
    /** Worst contrast ratio over the sampled pixels with this treatment (≥ 4.5 means AA). */
    val worstContrast: Float,
    /** Average relative luminance of what is behind the glass. */
    val luminance: Float,
)

/** A text colour and the tint that goes with it. */
data class Candidate(
    val content: Color,
    val tint: Color,
)

val DarkOnLight = Candidate(content = Color(0xFF111114), tint = Color.White)
val LightOnDark = Candidate(content = Color.White, tint = Color(0xFF1C1C20))

/** WCAG relative luminance of an sRGB colour given as ARGB. */
fun relativeLuminance(argb: Int): Float {
    fun channel(c: Int): Float {
        val s = c / 255f
        return if (s <= 0.03928f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
    }
    return 0.2126f * channel(argb shr 16 and 0xFF) + 0.7152f * channel(argb shr 8 and 0xFF) + 0.0722f * channel(argb and 0xFF)
}

fun contrastRatio(
    l1: Float,
    l2: Float,
): Float = (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)

/** [pixel] with [tint] painted over it at [alpha], blended the way the canvas does it (in sRGB). */
fun composite(
    pixel: Int,
    tint: Int,
    alpha: Float,
): Int {
    fun mix(shift: Int): Int {
        val a = pixel shr shift and 0xFF
        val b = tint shr shift and 0xFF
        return (a + (b - a) * alpha).toInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
}

private fun worstContrast(
    pixels: IntArray,
    candidate: Candidate,
    alpha: Float,
): Float {
    val text = relativeLuminance(candidate.content.toArgb())
    val tint = candidate.tint.toArgb()
    var worst = Float.MAX_VALUE
    for (p in pixels) worst = min(worst, contrastRatio(text, relativeLuminance(composite(p, tint, alpha))))
    return worst
}

/**
 * The lightest tint (between [minTint] and [maxTint]) that gives [candidate]'s text at least AA contrast
 * over every sampled pixel, found by bisection. Returns [maxTint] if even that is not enough.
 */
fun tintNeeded(
    pixels: IntArray,
    candidate: Candidate,
    minTint: Float,
    maxTint: Float,
): Float {
    if (worstContrast(pixels, candidate, minTint) >= AA_CONTRAST) return minTint
    if (worstContrast(pixels, candidate, maxTint) < AA_CONTRAST) return maxTint
    var lo = minTint
    var hi = maxTint
    repeat(10) {
        val mid = (lo + hi) / 2
        if (worstContrast(pixels, candidate, mid) >= AA_CONTRAST) hi = mid else lo = mid
    }
    return hi
}

/**
 * Picks the candidate needing the least tint. [current] wins unless another one is clearly better
 * (hysteresis, so text over a mid-grey background doesn't flicker between black and white).
 */
fun chooseTreatment(
    pixels: IntArray,
    candidates: List<Candidate>,
    minTint: Float,
    maxTint: Float,
    current: Candidate?,
): Pair<Candidate, GlassTreatment> {
    val scored = candidates.map { it to tintNeeded(pixels, it, minTint, maxTint) }
    var best = scored.minBy { it.second }
    val kept = scored.find { it.first == current }
    if (kept != null && kept.second <= best.second + 0.1f) best = kept
    val (candidate, alpha) = best
    val average = if (pixels.isEmpty()) 0.5f else pixels.map { relativeLuminance(it) }.average().toFloat()
    return candidate to GlassTreatment(candidate.content, candidate.tint, alpha, worstContrast(pixels, candidate, alpha), average)
}

/**
 * Looks at what is behind one piece of glass and decides the text colour and tint (adaptive appearance).
 * The glass records its backdrop into [layer] as it draws; a coroutine samples it at most ~5 times a second
 * and only after something was drawn, so an idle screen costs nothing.
 */
@Stable
class GlassReadability(
    val layer: GraphicsLayer,
    internal val candidates: List<Candidate>,
) {
    internal val requests = Channel<Unit>(Channel.CONFLATED)
    internal val content = Animatable(candidates.first().content)
    internal val tint = Animatable(candidates.first().tint)
    internal val tintAlpha = FloatAnimatable(0.45f)
    var worstContrast by mutableFloatStateOf(0f)
        internal set
    var luminance by mutableFloatStateOf(0.5f)
        internal set
    internal var current: Candidate? = null

    val contentColor: Color get() = content.value

    /** Called from the glass's draw: re-record the (already blurred) backdrop and ask for a sample. */
    fun DrawScope.capture(drawBackdrop: DrawScope.() -> Unit) {
        layer.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
            drawBackdrop()
        }
        requests.trySend(Unit)
    }
}

@Composable
fun rememberGlassReadability(
    candidates: List<Candidate> = listOf(DarkOnLight, LightOnDark),
    /** Lowest tint for this glass; sheets and menus start thicker than bars. */
    minTint: (GlassTokens) -> Float = { it.minTint },
): GlassReadability {
    val latestMin = androidx.compose.runtime.rememberUpdatedState(minTint)
    val layer = rememberGraphicsLayer()
    val env = LocalGlass.current
    val r = remember(layer, candidates) { GlassReadability(layer, candidates) }
    LaunchedEffect(r) {
        val buffer = IntArray(8 * 8)
        for (unit in r.requests) {
            delay(180)
            val bitmap = runCatching { r.layer.toImageBitmap() }.getOrNull() ?: continue
            if (bitmap.width <= 1 || bitmap.height <= 1) continue
            val small = Bitmap.createScaledBitmap(bitmap.asAndroidBitmap(), 8, 8, true).copy(Bitmap.Config.ARGB_8888, false)
            small.getPixels(buffer, 0, 8, 0, 0, 8, 8)
            small.recycle()
            val t = env.tokens
            val (candidate, treatment) = chooseTreatment(buffer, r.candidates, latestMin.value(t), t.maxTint.coerceAtLeast(latestMin.value(t)), r.current)
            r.current = candidate
            r.worstContrast = treatment.worstContrast
            r.luminance = treatment.luminance
            val spec = tween<Color>(if (env.reduceMotion) 0 else 280)
            launch { r.content.animateTo(treatment.content, spec) }
            launch { r.tint.animateTo(treatment.tint, spec) }
            launch { r.tintAlpha.animateTo(treatment.tintAlpha, tween(if (env.reduceMotion) 0 else 280)) }
        }
    }
    return r
}
