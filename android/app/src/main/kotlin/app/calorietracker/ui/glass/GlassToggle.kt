// Adapted from the Backdrop catalog's LiquidToggle (github.com/Kyant0/AndroidLiquidGlass),
// Copyright Kyant0, Apache License 2.0. Changes: app colours, tiers, reduced motion, accessibility.
package app.calorietracker.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule

/**
 * A switch whose knob turns into a lens while you hold or drag it (it magnifies the track under it), then
 * settles back to a white knob. It lives in normal content, so the knob only samples its own track (never
 * the screen layer it is drawn into). Solid tier: a plain knob.
 */
@Composable
fun GlassToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** False when a parent row is already the switch for TalkBack (Row.toggleable). */
    semantics: Boolean = true,
) {
    val env = LocalGlass.current
    val tier = env.tier
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val density = LocalDensity.current
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val dragWidth = with(density) { 20.dp.toPx() }
    val scope = rememberCoroutineScope()
    val latestChange by rememberUpdatedState(onCheckedChange)
    val latestChecked by rememberUpdatedState(checked)
    var didDrag by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }
    val drag =
        remember(scope) {
            DampedDragAnimation(
                scope = scope,
                initialValue = fraction,
                valueRange = 0f..1f,
                initialScale = 1f,
                pressedScale = 1.5f,
                reduceMotion = { env.reduceMotion },
                onDragStopped = {
                    if (didDrag) {
                        fraction = if (targetValue >= 0.5f) 1f else 0f
                        didDrag = false
                    } else {
                        fraction = if (latestChecked) 0f else 1f
                    }
                    if ((fraction == 1f) != latestChecked) latestChange(fraction == 1f)
                    updateValue(fraction)
                },
                onDragCancelled = {
                    // The list scrolled instead: put the knob back where the value says.
                    didDrag = false
                    fraction = if (latestChecked) 1f else 0f
                    updateValue(fraction)
                },
                onDrag = { _, amount ->
                    if (!didDrag) didDrag = amount.x != 0f
                    val delta = amount.x / dragWidth
                    fraction = (if (ltr) fraction + delta else fraction - delta).fastCoerceIn(0f, 1f)
                    updateValue(fraction)
                },
            )
        }
    LaunchedEffect(checked) {
        val target = if (checked) 1f else 0f
        if (target != fraction) {
            fraction = target
            drag.animateToValue(target)
        }
    }

    val trackBackdrop = rememberLayerBackdrop()
    Box(
        modifier
            .size(64.dp, 28.dp)
            // Taps and drags anywhere on the switch go through the drag animation (a tap without movement
            // flips it); TalkBack gets a normal switch.
            .then(drag.modifier)
            .semantics(mergeDescendants = false) {
                if (!semantics) return@semantics
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                onClick {
                    latestChange(!latestChecked)
                    true
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .then(if (tier != GlassTier.SOLID) Modifier.layerBackdrop(trackBackdrop) else Modifier)
                .clip(Capsule())
                .drawBehind { drawRect(lerp(track, accent, drag.value)) }
                .size(64.dp, 28.dp),
        )
        val knobPosition =
            Modifier.graphicsLayer {
                val pad = 2.dp.toPx()
                translationX = if (ltr) lerp(pad, pad + dragWidth, drag.value) else lerp(-pad, -(pad + dragWidth), drag.value)
            }
        if (tier == GlassTier.SOLID) {
            Box(
                knobPosition
                    .size(40.dp, 24.dp)
                    .drawBehind { drawRoundRect(Color.White, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)) },
            )
        } else {
            Box(
                knobPosition
                    .drawBackdrop(
                        backdrop =
                            rememberBackdrop(trackBackdrop) { drawBackdrop ->
                                val p = drag.pressProgress
                                scale(lerp(2f / 3f, 0.75f, p), lerp(0f, 0.75f, p)) { drawBackdrop() }
                            },
                        shape = { Capsule() },
                        effects = {
                            val p = drag.pressProgress
                            blur(8.dp.toPx() * (1f - p))
                            if (tier == GlassTier.LENS) lens(5.dp.toPx() * p, 10.dp.toPx() * p, chromaticAberration = env.tokens.dispersion)
                        },
                        highlight = {
                            val p = drag.pressProgress
                            Highlight.Ambient.copy(width = Highlight.Ambient.width / 1.5f, blurRadius = Highlight.Ambient.blurRadius / 1.5f, alpha = p)
                        },
                        shadow = { Shadow(radius = 4.dp, color = Color.Black.copy(alpha = 0.08f)) },
                        innerShadow = { InnerShadow(radius = 4.dp * drag.pressProgress, alpha = drag.pressProgress) },
                        layerBlock = {
                            scaleX = drag.scaleX
                            scaleY = drag.scaleY
                            val v = drag.velocity / 50f
                            scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                            scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                        },
                        onDrawSurface = { drawRect(Color.White.copy(alpha = 1f - drag.pressProgress)) },
                    ).size(40.dp, 24.dp),
            )
        }
    }
}
