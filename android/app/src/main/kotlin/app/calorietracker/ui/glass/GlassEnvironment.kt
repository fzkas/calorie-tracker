package app.calorietracker.ui.glass

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * How much glass this phone gets.
 * - [LENS]: Android 13+ (API 33): refraction at the rim, colour fringe, blur, saturation, rim light.
 * - [BLUR]: Android 12 (API 31-32): blur and saturation with a fixed rim light, no refraction.
 * - [SOLID]: older phones, low-RAM phones, phones that drop frames, "Reduce transparency" or high-contrast
 *   text: a nearly opaque tinted surface with a thin light border.
 */
enum class GlassTier { LENS, BLUR, SOLID }

/** Why the tier is what it is (shown in the Glass Lab). */
enum class TierReason { DEVICE, LOW_RAM, SLOW_FRAMES, REDUCE_TRANSPARENCY, HIGH_CONTRAST, FORCED }

/**
 * One per app (held by the view model, so the Glass Lab's tuning survives screen changes).
 * The system flags are re-read every time the activity resumes ([readSystem]).
 */
@Stable
class GlassEnvironment {
    var tokens by mutableStateOf(GlassTokens())

    /** App setting "Reduce transparency" (Android has no system-wide one). */
    var reduceTransparency by mutableStateOf(false)

    /** System "High contrast text" (or, on Android 14+, a raised contrast level). */
    var highContrast by mutableStateOf(false)
        private set

    /** System "Remove animations" (animator duration scale 0): no morphing, no stretch, no tilt. */
    var reduceMotion by mutableStateOf(false)
        private set

    /** What the hardware can do, before preferences and the frame monitor. */
    var deviceTier by mutableStateOf(deviceTierFor(Build.VERSION.SDK_INT, lowRam = false))
        private set
    private var lowRam = false

    /** Set by the frame monitor when scrolling under the glass drops frames. Lasts until the app restarts. */
    var slowTier by mutableStateOf<GlassTier?>(null)
        private set

    /** Glass Lab override. */
    var forcedTier by mutableStateOf<GlassTier?>(null)

    val tier: GlassTier
        get() = tierAndReason().first

    fun tierAndReason(): Pair<GlassTier, TierReason> {
        forcedTier?.let { return it.coerceForDevice() to TierReason.FORCED }
        if (highContrast) return GlassTier.SOLID to TierReason.HIGH_CONTRAST
        if (reduceTransparency) return GlassTier.SOLID to TierReason.REDUCE_TRANSPARENCY
        val slow = slowTier
        if (slow != null && slow > deviceTier) return slow to TierReason.SLOW_FRAMES
        return deviceTier to if (lowRam) TierReason.LOW_RAM else TierReason.DEVICE
    }

    /** The Lab may force a lower tier, never one the API level can't draw. */
    private fun GlassTier.coerceForDevice(): GlassTier {
        val max = deviceTierFor(Build.VERSION.SDK_INT, lowRam = false)
        return if (this < max) max else this
    }

    fun readSystem(context: Context) {
        val resolver = context.contentResolver
        reduceMotion = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        // Not in the public API, but readable and stable since Android 5; the official contrast level
        // exists from Android 14 on.
        val highText = runCatching { Settings.Secure.getInt(resolver, "high_text_contrast_enabled", 0) == 1 }.getOrDefault(false)
        val contrast =
            if (Build.VERSION.SDK_INT >= 34) {
                (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).contrast >= 0.5f
            } else {
                false
            }
        highContrast = highText || contrast
        lowRam = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice
        deviceTier = deviceTierFor(Build.VERSION.SDK_INT, lowRam)
    }

    /** One step down (lens → blur → solid). Called by [FrameMonitor]. */
    fun downgradeForSpeed() {
        val current = slowTier ?: deviceTier
        slowTier =
            when (current) {
                GlassTier.LENS -> GlassTier.BLUR
                else -> GlassTier.SOLID
            }
    }

    fun resetSpeedDowngrade() {
        slowTier = null
    }
}

/** Pure, so it is easy to reason about: API level and low-RAM decide the best tier. */
fun deviceTierFor(sdk: Int, lowRam: Boolean): GlassTier =
    when {
        lowRam -> GlassTier.SOLID
        sdk >= 33 -> GlassTier.LENS
        sdk >= 31 -> GlassTier.BLUR
        else -> GlassTier.SOLID
    }

val LocalGlass = staticCompositionLocalOf { GlassEnvironment() }

/**
 * Watches frame times while content scrolls under the glass or a sheet/menu animates. If more than a quarter
 * of two seconds of such motion is lost to late frames (frames later than 1.5 intervals), the glass steps down
 * a tier. Judged by time, not frame count, so a very slow phone is caught as quickly as a slightly slow one.
 * Only runs during motion, so an idle app never wakes up for it.
 */
class FrameMonitor(
    private val env: GlassEnvironment,
    private val scope: CoroutineScope,
) {
    var frameIntervalNanos = 16_666_667L
    private var job: Job? = null
    private var lastActivity = 0L
    private var sampled = 0L
    private var lost = 0L

    fun onActivity() {
        lastActivity = System.nanoTime()
        if (job?.isActive == true || env.tier == GlassTier.SOLID) return
        job =
            scope.launch {
                var previous = withFrameNanos { it }
                while (System.nanoTime() - lastActivity < 300_000_000L) {
                    val now = withFrameNanos { it }
                    val dt = now - previous
                    previous = now
                    sampled += dt
                    if (dt > frameIntervalNanos * 3 / 2) lost += dt - frameIntervalNanos
                    if (sampled >= 2_000_000_000L) {
                        if (lost * 4 > sampled) env.downgradeForSpeed()
                        sampled = 0
                        lost = 0
                    }
                }
            }
    }
}
