package app.calorietracker.ui.glass

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.cos
import kotlin.math.sin

/** The layer the screen content is drawn into; glass samples it. Set by [GlassHost]. */
val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop> { emptyBackdrop() }

/** Bars and buttons, or the bigger, thicker surfaces (sheets, menus). */
enum class GlassKind { BAR, SHEET }

/**
 * Draws a piece of glass behind this element's content, in the current [GlassTier]:
 * lens + blur + saturation + rim light (API 33+), blur + saturation + static rim (31-32), or a nearly
 * opaque surface with a light border (older, slow, "Reduce transparency", high contrast).
 *
 * @param shape read while drawing, so it can be animated without recomposing.
 * @param readability adapts tint and text colour to what is behind (see [GlassReadability]).
 * @param accent 0..1, how much of the accent colour tints this glass (selected / primary only).
 * @param press press state: scale up, brighten, radial glow from the finger.
 */
@Composable
fun Modifier.glass(
    shape: () -> Shape,
    kind: GlassKind = GlassKind.BAR,
    readability: GlassReadability? = null,
    accent: () -> Float = { 0f },
    accentColor: Color = MaterialTheme.colorScheme.primary,
    /** Alpha of the accent wash at accent = 1; the token by default. Filled primary buttons use more. */
    accentAlpha: Float? = null,
    press: PressState? = null,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    backdrop: Backdrop = LocalGlassBackdrop.current,
): Modifier {
    val env = LocalGlass.current
    val t = env.tokens
    val tier = env.tier
    val themeSurface = MaterialTheme.colorScheme.surface

    val pressBlock: GraphicsLayerScope.() -> Unit = {
        if (press != null && !env.reduceMotion) {
            val p = press.progress
            val scale = lerp(1f, t.pressScale, p)
            scaleX = scale
            scaleY = scale
            // Lean a little toward the finger, like a drop being pulled.
            val max = size.minDimension * 0.08f
            translationX = (press.offset.x * 0.05f).coerceIn(-max, max)
            translationY = (press.offset.y * 0.05f).coerceIn(-max, max)
        }
        layerBlock?.invoke(this)
    }

    if (tier == GlassTier.SOLID) {
        val solid = MaterialTheme.colorScheme.surfaceContainerHigh
        val outline = MaterialTheme.colorScheme.outline
        val strong = env.highContrast
        return this
            .graphicsLayer(pressBlock)
            .drawBehind {
                val o = shape().createOutline(size, layoutDirection, this)
                drawOutline(o, solid.copy(alpha = if (strong) 1f else t.solidAlpha))
                val a = accent()
                if (a > 0f) drawOutline(o, accentColor.copy(alpha = (accentAlpha ?: 0.22f) * a))
                // Highlight border: light from above, fading toward the bottom.
                val border =
                    if (strong) {
                        Brush.verticalGradient(listOf(outline, outline))
                    } else {
                        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f), Color.White.copy(alpha = 0.12f)))
                    }
                drawOutline(o, border, style = Stroke(width = (if (strong) 1.5f else 1f).dp.toPx()))
            }.drawWithContent {
                drawContent()
                press?.run { drawGlow() }
            }
    }

    val sheet = kind == GlassKind.SHEET
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = shape,
        effects = {
            colorControls(saturation = t.saturation)
            blur((if (sheet) t.sheetBlur else t.blur).toPx())
            if (tier == GlassTier.LENS) {
                lens(
                    refractionHeight = (if (sheet) t.sheetLensHeight else t.lensHeight).toPx(),
                    refractionAmount = (if (sheet) t.sheetLensAmount else t.lensAmount).toPx(),
                    depthEffect = true,
                    chromaticAberration = t.dispersion,
                )
            }
        },
        highlight = {
            val p = press?.progress ?: 0f
            Highlight(
                width = t.highlightWidth,
                blurRadius = t.highlightWidth / 2,
                alpha = (t.highlightAlpha * (1f + 0.6f * p)).coerceAtMost(1f),
                style = HighlightStyle.Default(angle = t.highlightAngle),
            )
        },
        shadow = { Shadow(radius = if (sheet) 32.dp else 18.dp, color = Color.Black.copy(alpha = t.shadowAlpha)) },
        innerShadow = {
            val p = press?.progress ?: 0f
            InnerShadow(radius = 10.dp, color = Color.Black.copy(alpha = 0.04f + 0.06f * p))
        },
        layerBlock = pressBlock,
        onDrawBackdrop = { drawBackdrop ->
            drawBackdrop()
            if (readability != null) with(readability) { capture(drawBackdrop) }
        },
        onDrawSurface = {
            if (readability != null) {
                drawRect(readability.tint.value.copy(alpha = readability.tintAlpha.value))
            } else {
                drawRect(themeSurface.copy(alpha = if (sheet) t.sheetTint else t.minTint))
            }
            val a = accent()
            if (a > 0f) {
                drawRect(accentColor, blendMode = BlendMode.Hue, alpha = a)
                drawRect(accentColor.copy(alpha = (accentAlpha ?: t.accentTint) * a))
            }
            // A faint gradient along the light direction: the body of the glass catches light too.
            val rad = Math.toRadians(t.highlightAngle.toDouble())
            val dir = Offset(cos(rad).toFloat(), -sin(rad).toFloat())
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.maxDimension / 2
            drawRect(
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                    start = c + dir * r,
                    end = c - dir * r,
                ),
            )
        },
        onDrawFront = { press?.run { drawGlow() } },
    )
}
