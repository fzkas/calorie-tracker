package app.calorietracker.ui.glass

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.abs

/**
 * The floating layer above the content. Screens put their header here with [TopChrome] and their menus
 * and sheets with [GlassOverlay]; [GlassHost] draws them above the content layer they sample. (Glass can't
 * sample a layer it is itself drawn into, so glass never lives inside the scrolling content.)
 */
@Stable
class ChromeState {
    internal var top by mutableStateOf<(@Composable () -> Unit)?>(null)
    internal val overlays = mutableStateListOf<OverlayEntry>()

    /** Height of the header, status bar included. Kept when a screen without a header shows (no jump). */
    var topHeight by mutableStateOf(0.dp)
        internal set

    /** Height of the bottom bar, navigation bar included; 0 when there is none. */
    var bottomHeight by mutableStateOf(0.dp)
        internal set

    /** True after scrolling down: the tab bar shrinks to the current tab. Scrolling up expands it. */
    var barCollapsed by mutableStateOf(false)
}

/** One menu or sheet. When its owner leaves, [exiting] turns true; it animates out, then calls [finish]. */
@Stable
class OverlayEntry internal constructor(
    internal val content: State<@Composable () -> Unit>,
    private val chrome: ChromeState,
) {
    var exiting by mutableStateOf(false)
        internal set

    fun finish() {
        chrome.overlays.remove(this)
    }
}

val LocalChrome = staticCompositionLocalOf { ChromeState() }
val LocalOverlayEntry = compositionLocalOf<OverlayEntry?> { null }

/** Puts [content] in the header slot while the calling screen is shown. */
@Composable
fun TopChrome(content: @Composable () -> Unit) {
    val chrome = LocalChrome.current
    val latest = rememberUpdatedState(content)
    DisposableEffect(chrome) {
        val slot: @Composable () -> Unit = { latest.value() }
        chrome.top = slot
        onDispose { if (chrome.top === slot) chrome.top = null }
    }
}

/** Shows [content] above everything while the caller is composed, then lets it animate out. */
@Composable
fun GlassOverlay(content: @Composable () -> Unit) {
    val chrome = LocalChrome.current
    val latest = rememberUpdatedState(content)
    DisposableEffect(chrome) {
        val entry = OverlayEntry(latest, chrome)
        chrome.overlays.add(entry)
        onDispose { entry.exiting = true }
    }
}

/**
 * 0 → 1 while an overlay enters, back to 0 when it leaves (then the entry is removed). Must be called inside
 * a [GlassOverlay].
 */
@Composable
fun overlayProgress(spec: (reduceMotion: Boolean) -> AnimationSpec<Float>): Animatable<Float, *> {
    val entry = LocalOverlayEntry.current
    val env = LocalGlass.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(entry?.exiting) {
        if (entry?.exiting == true) {
            progress.animateTo(0f, spec(env.reduceMotion))
            entry.finish()
        } else {
            progress.animateTo(1f, spec(env.reduceMotion))
        }
    }
    return progress
}

/** Padding that keeps content clear of the floating header and bar (content still scrolls under them). */
@Composable
fun chromePadding(): PaddingValues {
    val chrome = LocalChrome.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(top = max(chrome.topHeight, status), bottom = max(chrome.bottomHeight, nav))
}

/** The display's corner radius (Android 12+), so floating glass can be concentric with it. */
@Composable
fun rememberScreenCorner(): Dp {
    val view = LocalView.current
    val density = LocalDensity.current
    var corner by remember { mutableStateOf(0.dp) }
    LaunchedEffect(view) {
        if (Build.VERSION.SDK_INT >= 31) {
            val px = view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius ?: 0
            corner = with(density) { px.toDp() }
        }
    }
    return corner
}

/**
 * Root of the glass UI: content goes into the layer the glass samples; the header, [bottomBar], [snackbar]
 * and overlays float above it. Scrolling collapses the bar and feeds the [FrameMonitor].
 */
@Composable
fun GlassHost(
    env: GlassEnvironment,
    chrome: ChromeState,
    bottomBar: @Composable () -> Unit,
    snackbar: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val backdrop = rememberLayerBackdrop()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val monitor =
        remember(env) {
            FrameMonitor(env, scope).apply {
                val hz = view.display?.refreshRate ?: 60f
                frameIntervalNanos = (1_000_000_000f / hz).toLong()
            }
        }
    val collapseDistance = with(density) { 56.dp.toPx() }
    val scrollWatcher =
        remember(chrome, monitor) {
            object : NestedScrollConnection {
                var travelled = 0f

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (consumed.x != 0f || consumed.y != 0f) monitor.onActivity()
                    val dy = consumed.y
                    if (dy != 0f) {
                        if (travelled != 0f && (dy < 0) != (travelled < 0)) travelled = 0f
                        travelled += dy
                        if (abs(travelled) > collapseDistance) {
                            chrome.barCollapsed = travelled < 0
                            travelled = 0f
                        }
                    }
                    return Offset.Zero
                }
            }
        }

    // Sheets and menus animating in are watched too.
    LaunchedEffect(chrome.overlays.size) { if (chrome.overlays.isNotEmpty()) monitor.onActivity() }

    CompositionLocalProvider(
        LocalGlass provides env,
        LocalChrome provides chrome,
        LocalGlassBackdrop provides backdrop,
    ) {
        val background = MaterialTheme.colorScheme.background
        val fade = env.tokens.edgeFade
        Box(Modifier.fillMaxSize().nestedScroll(scrollWatcher)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (env.tier != GlassTier.SOLID) Modifier.layerBackdrop(backdrop) else Modifier)
                    .background(background)
                    .drawWithContent {
                        drawContent()
                        // Scroll-edge fade: content fades out under the bars so text never collides with
                        // the controls. Drawn into the sampled layer, so the glass sees the faded content.
                        val top = chrome.topHeight.toPx()
                        if (chrome.top != null && top > 0f) {
                            drawRect(
                                Brush.verticalGradient(
                                    0f to background.copy(alpha = fade),
                                    0.55f to background.copy(alpha = fade * 0.6f),
                                    1f to Color.Transparent,
                                    endY = top + 12.dp.toPx(),
                                ),
                            )
                        }
                        val bottom = chrome.bottomHeight.toPx()
                        if (bottom > 0f) {
                            drawRect(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to background.copy(alpha = fade * 0.75f),
                                    startY = size.height - bottom - 8.dp.toPx(),
                                    endY = size.height,
                                ),
                            )
                        }
                    },
            ) { content() }

            chrome.top?.let { top ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .onSizeChanged { chrome.topHeight = with(density) { it.height.toDp() } },
                ) { top() }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { chrome.bottomHeight = with(density) { it.height.toDp() } },
            ) { bottomBar() }
            chrome.overlays.forEach { entry ->
                key(entry) {
                    CompositionLocalProvider(LocalOverlayEntry provides entry) { entry.content.value() }
                }
            }
            // Above the overlays: a snackbar often appears while a sheet is still closing, and its Undo must
            // be tappable at once.
            val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = max(chrome.bottomHeight, nav) + 8.dp)
                    .imePadding(),
            ) { snackbar() }
        }
    }
}
