// The tab bar's sliding glass indicator follows the Backdrop catalog's LiquidBottomTabs
// (github.com/Kyant0/AndroidLiquidGlass), Copyright Kyant0, Apache License 2.0. Changes: tiers, adaptive
// colours, shrink-on-scroll, the separate add button, accessibility semantics.
package app.calorietracker.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import app.calorietracker.ui.AccentOnLight
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlin.math.abs
import kotlin.math.roundToInt

data class GlassTab(
    val icon: ImageVector,
    val label: String,
)

/**
 * The floating bottom bar: a glass capsule of tabs with a glass indicator you can drag between tabs (it
 * magnifies and stretches while held), and a separate round accent button for the main action. Scrolling
 * down shrinks the tabs into a small pill showing the current tab; scrolling up or tapping it expands.
 */
@Composable
fun GlassBottomBar(
    tabs: List<GlassTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    actionIcon: ImageVector,
    actionLabel: String,
    onAction: () -> Unit,
    collapsed: Boolean,
    expandLabel: String,
    onExpand: () -> Unit,
) {
    val t = LocalGlass.current.tokens
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = t.edgeInset)
            .padding(bottom = 8.dp)
            .height(t.barHeight),
    ) {
        val gap = 12.dp
        GlassTabs(
            tabs = tabs,
            selected = selected,
            onSelect = onSelect,
            fullWidth = maxWidth - t.barHeight - gap,
            collapsed = collapsed,
            expandLabel = expandLabel,
            onExpand = onExpand,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        val press = rememberPress()
        Box(
            Modifier
                .align(Alignment.CenterEnd)
                .size(t.barHeight)
                .glass(
                    shape = { Capsule() },
                    accent = { 1f },
                    accentColor = AccentOnLight,
                    accentAlpha = 0.8f,
                    press = press,
                ).clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onAction)
                .then(press.gestureModifier)
                .semantics { contentDescription = actionLabel },
            contentAlignment = Alignment.Center,
        ) { Icon(actionIcon, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp)) }
    }
}

@Composable
private fun GlassTabs(
    tabs: List<GlassTab>,
    selected: Int,
    onSelect: (Int) -> Unit,
    fullWidth: androidx.compose.ui.unit.Dp,
    collapsed: Boolean,
    expandLabel: String,
    onExpand: () -> Unit,
    modifier: Modifier,
) {
    val env = LocalGlass.current
    val t = env.tokens
    val tier = env.tier
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val count = tabs.size
    val inset = 4.dp
    val fullPx = with(density) { fullWidth.toPx() }
    val insetPx = with(density) { inset.toPx() }
    val compactPx = with(density) { (t.barHeight + 12.dp).toPx() }
    val tabWidthPx = (fullPx - insetPx * 2) / count
    val latestSelect by rememberUpdatedState(onSelect)
    val latestSelected by rememberUpdatedState(selected)

    val collapse = remember { Animatable(if (collapsed) 1f else 0f) }
    LaunchedEffect(collapsed) { collapse.animateTo(if (collapsed) 1f else 0f, GlassMotion.morph(env.reduceMotion, 0.001f)) }

    val drag =
        remember(scope, count, tabWidthPx) {
            DampedDragAnimation(
                scope = scope,
                initialValue = latestSelected.toFloat(),
                valueRange = 0f..(count - 1).toFloat(),
                initialScale = 1f,
                pressedScale = 78f / 56f,
                reduceMotion = { env.reduceMotion },
                onDragStopped = {
                    val target = targetValue.roundToInt().coerceIn(0, count - 1)
                    animateToValue(target.toFloat())
                    if (target != latestSelected) latestSelect(target)
                },
                onDrag = { _, amount -> updateValue((targetValue + amount.x / tabWidthPx).fastCoerceIn(0f, (count - 1).toFloat())) },
            )
        }
    LaunchedEffect(selected, drag) {
        if (drag.targetValue != selected.toFloat()) drag.animateToValue(selected.toFloat())
    }

    val readability = rememberGlassReadability()
    val content = glassContent(readability)
    val accent = glassAccent(content)
    val tabsBackdrop = rememberLayerBackdrop()
    val lightGlass = content.luminance() < 0.5f
    val solidIndicator = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)

    // Position (in px, from the bar's left edge) of the selected tab's centre and of the compact pill's.
    fun selectedCenter() = insetPx + (drag.value + 0.5f) * tabWidthPx

    Box(
        modifier.layout { m, c ->
            val w = lerp(fullPx, compactPx, collapse.value).roundToInt().coerceAtLeast(1)
            val p = m.measure(Constraints.fixed(w, c.maxHeight))
            layout(w, c.maxHeight) { p.place(0, 0) }
        },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .then(if (tier != GlassTier.SOLID) Modifier.layerBackdrop(tabsBackdrop) else Modifier)
                .glass(
                    shape = { Capsule() },
                    readability = readability,
                    layerBlock = {
                        if (!env.reduceMotion) {
                            val s = lerp(1f, 1f + 12.dp.toPx() / size.width, drag.pressProgress)
                            scaleX = s
                            scaleY = s
                        }
                    },
                ).clip(Capsule())
                .drawBehind {
                    if (tier == GlassTier.SOLID) {
                        val h = size.height - insetPx * 2
                        drawRoundRect(
                            solidIndicator,
                            topLeft = Offset(selectedCenter() - tabWidthPx / 2, insetPx),
                            size = Size(tabWidthPx, h),
                            cornerRadius = CornerRadius(h / 2),
                            alpha = 1f - collapse.value,
                        )
                    }
                },
        ) {
            Row(
                Modifier
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .width(fullWidth)
                    .fillMaxHeight()
                    .padding(horizontal = inset)
                    .graphicsLayer {
                        // Slide the current tab into the pill as the bar shrinks.
                        translationX = (compactPx / 2 - selectedCenter()) * collapse.value
                    }.selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { i, tab ->
                    val near = (1f - abs(drag.value - i)).fastCoerceIn(0f, 1f)
                    val color = lerp(content, accent, near)
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .graphicsLayer {
                                alpha = if (i == selected) 1f else 1f - collapse.value
                                val s = lerp(1f, 1.12f, drag.pressProgress * near)
                                scaleX = s
                                scaleY = s
                            }.selectable(
                                selected = i == selected,
                                role = Role.Tab,
                                interactionSource = null,
                                indication = null,
                                onClick = { if (i != selected) onSelect(i) },
                            ),
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                        // The label stays in the adaptive text colour (accent text on mid-grey glass can fall
                        // below 4.5:1); the icon carries the accent.
                        Text(tab.label, color = content, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }

        if (tier != GlassTier.SOLID) {
            // The indicator: at rest a faint capsule; held, a lens that magnifies the tab under it.
            Box(
                Modifier
                    .padding(horizontal = inset)
                    .graphicsLayer {
                        translationX = drag.value * tabWidthPx
                        alpha = 1f - collapse.value
                    }.then(drag.modifier)
                    .drawBackdrop(
                        backdrop = rememberCombinedBackdrop(LocalGlassBackdrop.current, tabsBackdrop),
                        shape = { Capsule() },
                        effects = {
                            val p = drag.pressProgress
                            if (tier == GlassTier.LENS) lens(10.dp.toPx() * p, 14.dp.toPx() * p, chromaticAberration = t.dispersion)
                        },
                        highlight = { Highlight.Default.copy(alpha = drag.pressProgress * t.highlightAlpha) },
                        shadow = { Shadow(alpha = drag.pressProgress) },
                        innerShadow = { InnerShadow(radius = 8.dp * drag.pressProgress, alpha = drag.pressProgress) },
                        layerBlock = {
                            scaleX = drag.scaleX
                            scaleY = drag.scaleY
                            // Stretch along the motion, squash across it.
                            val v = drag.velocity / 10f
                            scaleX /= 1f - (v * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                            scaleY *= 1f - (v * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                        },
                        onDrawSurface = {
                            val p = drag.pressProgress
                            drawRect(if (lightGlass) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.14f), alpha = 1f - p)
                            drawRect(Color.Black.copy(alpha = 0.03f * p))
                        },
                    ).height(t.barHeight - inset * 2)
                    .width(with(density) { tabWidthPx.toDp() })
                    .align(Alignment.CenterStart),
            )
        }

        if (collapsed) {
            Box(
                Modifier
                    .matchParentSize()
                    .clickable(onClickLabel = expandLabel, role = Role.Button, onClick = onExpand)
                    .semantics { contentDescription = tabs[selected].label },
            )
        }
    }
}
