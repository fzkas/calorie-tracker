// Press glow and the damped drag behind the tab indicator and the toggle. Adapted from the Backdrop
// catalog app (github.com/Kyant0/AndroidLiquidGlass, app/.../catalog/utils: InteractiveHighlight,
// DampedDragAnimation, DragGestureInspector), Copyright Kyant0, Apache License 2.0. Changes: reduced-motion
// support, token-driven strength, Android-only APIs, no kotlinx-datetime.
package app.calorietracker.ui.glass

import android.graphics.RuntimeShader
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastFirstOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs

private const val GLOW_AGSL = """
uniform float2 size;
layout(color) uniform half4 color;
uniform float radius;
uniform float2 position;

half4 main(float2 coord) {
    float dist = distance(coord, position);
    float intensity = smoothstep(radius, radius * 0.5, dist);
    return color * intensity;
}"""

/**
 * Press feedback for a piece of glass: [progress] springs to 1 while a finger is down, and [modifier]
 * draws a brightening plus a radial glow centred on the finger (a flat brightening before Android 13).
 * The finger position also lets the glass lean toward the touch ([offset]).
 */
@Stable
class PressState(
    private val scope: CoroutineScope,
    private val reduceMotion: () -> Boolean,
    private val glow: () -> Float,
    /** Where the glow sits; defaults to the finger. */
    val position: (size: Size, finger: Offset) -> Offset = { _, finger -> finger },
) {
    private val progressAnim = Animatable(0f, 0.001f)
    private val positionAnim = Animatable(Offset.Zero, Offset.VectorConverter, Offset.VisibilityThreshold)
    private var start = Offset.Zero

    val progress: Float get() = progressAnim.value
    val offset: Offset get() = positionAnim.value - start

    private val shader = if (Build.VERSION.SDK_INT >= 33) RuntimeShader(GLOW_AGSL) else null

    fun DrawScope.drawGlow() {
        val p = progressAnim.value
        if (p <= 0f) return
        val strength = glow()
        val s = shader
        if (s != null && Build.VERSION.SDK_INT >= 33) {
            drawRect(Color.White.copy(alpha = strength * 0.5f * p), blendMode = BlendMode.Plus)
            val at = position(size, positionAnim.value)
            s.setFloatUniform("size", size.width, size.height)
            s.setColorUniform("color", Color.White.copy(alpha = strength * p).toArgb())
            s.setFloatUniform("radius", size.minDimension * 1.5f)
            s.setFloatUniform("position", at.x.fastCoerceIn(0f, size.width), at.y.fastCoerceIn(0f, size.height))
            drawRect(ShaderBrush(s), blendMode = BlendMode.Plus)
        } else {
            drawRect(Color.White.copy(alpha = strength * 1.4f * p), blendMode = BlendMode.Plus)
        }
    }

    /** Draws the glow over the content (for glass that isn't drawn by [glass]). */
    val modifier: Modifier =
        Modifier.drawWithContent {
            drawContent()
            drawGlow()
        }

    /** Watches touches without consuming them, so a normal clickable still works. */
    val gestureModifier: Modifier =
        Modifier.pointerInput(this) {
            inspectDragGestures(
                onDragStart = { down ->
                    start = down.position
                    scope.launch {
                        launch { progressAnim.animateTo(1f, GlassMotion.press(reduceMotion(), 0.001f)) }
                        launch { positionAnim.snapTo(start) }
                    }
                },
                onDragEnd = { release() },
                onDragCancel = { release() },
            ) { change, _ ->
                scope.launch { positionAnim.snapTo(change.position) }
            }
        }

    private fun release() {
        scope.launch {
            launch { progressAnim.animateTo(0f, GlassMotion.press(reduceMotion(), 0.001f)) }
            launch { positionAnim.animateTo(start, GlassMotion.press(reduceMotion(), Offset.VisibilityThreshold)) }
        }
    }
}

/**
 * A value that follows a drag with a spring, and stretches while it moves fast: the tab indicator and the
 * toggle knob. [pressProgress] is 1 while held; [scaleX]/[scaleY] grow toward [pressedScale] then.
 */
@Stable
class DampedDragAnimation(
    private val scope: CoroutineScope,
    initialValue: Float,
    val valueRange: ClosedRange<Float>,
    private val initialScale: Float,
    private val pressedScale: Float,
    private val reduceMotion: () -> Boolean,
    private val onDragStarted: DampedDragAnimation.(position: Offset) -> Unit = {},
    private val onDragStopped: DampedDragAnimation.() -> Unit,
    /** A parent (e.g. a scrolling list) took the gesture over; defaults to [onDragStopped]. */
    private val onDragCancelled: DampedDragAnimation.() -> Unit = onDragStopped,
    private val onDrag: DampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
) {
    private val valueAnim = Animatable(initialValue, 0.001f)
    private val velocityAnim = Animatable(0f, 5f)
    private val pressAnim = Animatable(0f, 0.001f)
    private val scaleXAnim = Animatable(initialScale, 0.001f)
    private val scaleYAnim = Animatable(initialScale, 0.001f)
    private val mutex = MutatorMutex()
    private val velocityTracker = VelocityTracker()

    val value: Float get() = valueAnim.value
    val targetValue: Float get() = valueAnim.targetValue
    val pressProgress: Float get() = pressAnim.value
    val scaleX: Float get() = scaleXAnim.value
    val scaleY: Float get() = scaleYAnim.value
    val velocity: Float get() = if (reduceMotion()) 0f else velocityAnim.value

    private fun <T> valueSpec(t: T) = if (reduceMotion()) androidx.compose.animation.core.snap() else spring(1f, 1000f, t)

    val modifier: Modifier =
        Modifier.pointerInput(Unit) {
            inspectDragGestures(
                onDragStart = { down ->
                    onDragStarted(down.position)
                    press()
                },
                onDragEnd = { up ->
                    // Consumed, so a clickable parent (e.g. a settings row) doesn't also react.
                    up.consume()
                    onDragStopped()
                    release()
                },
                onDragCancel = {
                    onDragCancelled()
                    release()
                },
            ) { _, dragAmount -> onDrag(size, dragAmount) }
        }

    fun press() {
        velocityTracker.resetTracking()
        if (reduceMotion()) return
        scope.launch {
            launch { pressAnim.animateTo(1f, spring(1f, 1000f, 0.001f)) }
            launch { scaleXAnim.animateTo(pressedScale, spring(0.6f, 250f, 0.001f)) }
            launch { scaleYAnim.animateTo(pressedScale, spring(0.7f, 250f, 0.001f)) }
        }
    }

    fun release() {
        scope.launch {
            awaitFrame()
            if (value != targetValue && !reduceMotion()) {
                val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
                snapshotFlow { valueAnim.value }.filter { abs(it - valueAnim.targetValue) < threshold }.first()
            }
            launch { pressAnim.animateTo(0f, spring(1f, 1000f, 0.001f)) }
            launch { scaleXAnim.animateTo(initialScale, spring(0.6f, 250f, 0.001f)) }
            launch { scaleYAnim.animateTo(initialScale, spring(0.7f, 250f, 0.001f)) }
        }
    }

    fun updateValue(value: Float) {
        val target = value.coerceIn(valueRange)
        scope.launch { valueAnim.animateTo(target, valueSpec(0.001f)) { updateVelocity() } }
    }

    fun animateToValue(value: Float) {
        scope.launch {
            mutex.mutate {
                press()
                val target = value.coerceIn(valueRange)
                launch { valueAnim.animateTo(target, valueSpec(0.001f)) }
                if (velocityAnim.value != 0f) launch { velocityAnim.animateTo(0f, spring(0.5f, 300f, 0.05f)) }
                release()
            }
        }
    }

    private fun updateVelocity() {
        velocityTracker.addPosition(SystemClock.uptimeMillis(), Offset(value, 0f))
        val target = velocityTracker.calculateVelocity().x / (valueRange.endInclusive - valueRange.start)
        scope.launch { velocityAnim.animateTo(target, spring(0.5f, 300f, 0.05f)) }
    }
}

/** Like detectDragGestures, but reports a press immediately and never consumes, so taps still click. */
suspend fun PointerInputScope.inspectDragGestures(
    onDragStart: (down: PointerInputChange) -> Unit = {},
    onDragEnd: (change: PointerInputChange) -> Unit = {},
    onDragCancel: () -> Unit = {},
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
) {
    awaitEachGesture {
        val initialDown = awaitFirstDown(false, PointerEventPass.Initial)
        val down = awaitFirstDown(false)
        onDragStart(down)
        onDrag(initialDown, Offset.Zero)
        val up = drag(initialDown.id) { onDrag(it, it.positionChange()) }
        if (up == null) onDragCancel() else onDragEnd(up)
    }
}

private suspend inline fun AwaitPointerEventScope.drag(
    pointerId: PointerId,
    onDrag: (PointerInputChange) -> Unit,
): PointerInputChange? {
    if (currentEvent.changes.fastFirstOrNull { it.id == pointerId }?.pressed != true) return null
    var pointer = pointerId
    while (true) {
        val change = awaitDragOrUp(pointer) ?: return null
        if (change.isConsumed) return null
        if (change.changedToUpIgnoreConsumed()) return change
        onDrag(change)
        pointer = change.id
    }
}

private suspend inline fun AwaitPointerEventScope.awaitDragOrUp(pointerId: PointerId): PointerInputChange? {
    var pointer = pointerId
    while (true) {
        val event = awaitPointerEvent()
        val dragEvent = event.changes.fastFirstOrNull { it.id == pointer } ?: return null
        if (dragEvent.changedToUpIgnoreConsumed()) {
            val otherDown = event.changes.fastFirstOrNull { it.pressed } ?: return dragEvent
            pointer = otherDown.id
        } else if (dragEvent.previousPosition != dragEvent.position) {
            return dragEvent
        }
    }
}
