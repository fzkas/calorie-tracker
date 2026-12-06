package app.calorietracker.ui.glass

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.util.lerp
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Where a menu grows from: put [Modifier.menuAnchor] on the button. */
@Stable
class MenuAnchor {
    var bounds by mutableStateOf(Rect.Zero)
        internal set
}

fun Modifier.menuAnchor(anchor: MenuAnchor): Modifier = onGloballyPositioned { anchor.bounds = it.boundsInWindow() }

private val ThemeCandidates
    @Composable get() = listOf(Candidate(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.surface))

/**
 * A menu that grows out of its button like a drop of liquid: the button's capsule stretches into the menu's
 * rounded rectangle (spring), and the items fade in once there is room. Closing shrinks it back.
 */
@Composable
fun GlassMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    anchor: MenuAnchor,
    label: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    GlassOverlay {
        val env = LocalGlass.current
        val t = env.tokens
        val density = LocalDensity.current
        val progress = overlayProgress { GlassMotion.morph(it, 0.001f) }
        val exiting = LocalOverlayEntry.current?.exiting == true
        val readability = rememberGlassReadability(ThemeCandidates) { it.sheetTint }
        var contentHeight by remember { mutableIntStateOf(0) }
        val menuWidth = 248.dp
        val inset = with(density) { t.edgeInset.toPx() }
        val statusTop = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
        if (!exiting) BackHandler(onBack = onDismiss)

        Box(
            Modifier
                .fillMaxSize()
                // A closing menu lets taps through to the screen.
                .then(if (exiting) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } }),
        ) {
            Box(
                Modifier
                    .layout { m, c ->
                        val from = anchor.bounds
                        val w = menuWidth.toPx()
                        val h = contentHeight.toFloat()
                        // Grow from the anchor's corner nearest the screen edge, stay on screen.
                        val alignRight = from.center.x > c.maxWidth / 2
                        val left = (if (alignRight) from.right - w else from.left).coerceIn(inset, c.maxWidth - w - inset)
                        val top = from.top.coerceIn(statusTop, (c.maxHeight - h - inset).coerceAtLeast(statusTop))
                        val p = progress.value
                        val l = lerp(from.left, left, p)
                        val tp = lerp(from.top, top, p)
                        val r = lerp(from.right, left + w, p)
                        val b = lerp(from.bottom, top + h, p)
                        val pl = m.measure(Constraints.fixed((r - l).roundToInt().coerceAtLeast(1), (b - tp).roundToInt().coerceAtLeast(1)))
                        layout(c.maxWidth, c.maxHeight) { pl.place(l.roundToInt(), tp.roundToInt()) }
                    }.glass(
                        shape = {
                            val p = progress.value.coerceIn(0f, 1f)
                            val start = with(density) { (anchor.bounds.height / 2).toDp() }
                            RoundedRectangle(start + (t.menuRadius - start) * p)
                        },
                        kind = GlassKind.SHEET,
                        readability = readability,
                    ).graphicsLayer {
                        clip = true
                        val p = progress.value.coerceIn(0f, 1f)
                        val start = anchor.bounds.height / 2
                        shape = RoundedRectangle(with(density) { (start + (t.menuRadius.toPx() - start) * p).toDp() })
                    }.pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = label },
            ) {
                Column(
                    Modifier
                        .wrapContentSize(Alignment.TopStart, unbounded = true)
                        .width(menuWidth)
                        .onSizeChanged { contentHeight = it.height }
                        .graphicsLayer { alpha = ((progress.value - 0.35f) / 0.65f).coerceIn(0f, 1f) }
                        .padding(vertical = 8.dp),
                ) {
                    CompositionLocalProvider(LocalContentColor provides glassContent(readability)) { content() }
                }
            }
        }
    }
}

@Composable
fun GlassMenuItem(
    text: String,
    onClick: () -> Unit,
) {
    val press = rememberPress()
    Box(
        Modifier
            .fillMaxWidth()
            .then(press.modifier)
            .clickable(role = Role.Button, interactionSource = null, indication = null, onClick = onClick)
            .then(press.gestureModifier)
            .padding(horizontal = 20.dp, vertical = 13.dp),
    ) { Text(text, color = LocalContentColor.current, style = MaterialTheme.typography.bodyLarge) }
}

/**
 * A bottom sheet of glass, drawn in the app's own window (a separate window couldn't see the content to
 * refract). It floats inset from the screen edges with corners concentric with the display's. Drag the
 * handle down, tap outside or press back to close; it springs in and out.
 */
@Composable
fun GlassSheet(
    onDismiss: () -> Unit,
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassOverlay {
        val env = LocalGlass.current
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        val progress = overlayProgress { GlassMotion.sheet(it, 0.001f) }
        val exiting = LocalOverlayEntry.current?.exiting == true
        val readability = rememberGlassReadability(ThemeCandidates) { it.sheetTint }
        val dragOffset = remember { Animatable(0f) }
        val corner = rememberScreenCorner()
        val gap = 8.dp
        val radius = max(28.dp, corner - gap)
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.88f
        if (!exiting) BackHandler(onBack = onDismiss)

        Box(Modifier.fillMaxSize()) {
            // Scrim: a light dim, tap to close.
            Box(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(Color.Black.copy(alpha = 0.28f * progress.value.coerceIn(0f, 1f))) }
                    // A closing sheet lets taps through to the screen.
                    .then(if (exiting) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } }),
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = gap)
                    .padding(bottom = gap)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .graphicsLayer {
                        translationY = (1f - progress.value) * (size.height + gap.toPx() * 2) + dragOffset.value
                    }.glass(shape = { RoundedRectangle(radius) }, kind = GlassKind.SHEET, readability = readability)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .semantics { paneTitle = title },
            ) {
                // Handle: drag down to close.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .draggable(
                            orientation = Orientation.Vertical,
                            state =
                                rememberDraggableState { delta ->
                                    scope.launch { dragOffset.snapTo((dragOffset.value + delta).coerceAtLeast(0f)) }
                                },
                            onDragStopped = { velocity ->
                                if (dragOffset.value > with(density) { 120.dp.toPx() } || velocity > 1800f) {
                                    onDismiss()
                                } else {
                                    dragOffset.animateTo(0f, GlassMotion.sheet(env.reduceMotion, 0.5f))
                                }
                            },
                        ).padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Spacer(
                        Modifier
                            .size(width = 40.dp, height = 5.dp)
                            .drawBehind {
                                drawRoundRect(
                                    glassHandleColor(readability.contentColor),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                                )
                            },
                    )
                }
                CompositionLocalProvider(LocalContentColor provides glassContent(readability)) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

private fun glassHandleColor(content: Color) = content.copy(alpha = 0.35f)
