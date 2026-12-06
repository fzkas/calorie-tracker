package app.calorietracker.ui

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.calorietracker.AppViewModel
import app.calorietracker.ui.glass.AA_CONTRAST
import app.calorietracker.ui.glass.GlassBottomBar
import app.calorietracker.ui.glass.GlassGroup
import app.calorietracker.ui.glass.GlassGroupIcon
import app.calorietracker.ui.glass.GlassGroupText
import app.calorietracker.ui.glass.GlassHeader
import app.calorietracker.ui.glass.GlassIconButton
import app.calorietracker.ui.glass.GlassIcons
import app.calorietracker.ui.glass.GlassMenu
import app.calorietracker.ui.glass.GlassMenuItem
import app.calorietracker.ui.glass.LocalGlass
import app.calorietracker.ui.glass.GlassSearchField
import app.calorietracker.ui.glass.GlassSheet
import app.calorietracker.ui.glass.GlassTab
import app.calorietracker.ui.glass.GlassTextButton
import app.calorietracker.ui.glass.GlassTier
import app.calorietracker.ui.glass.GlassToggle
import app.calorietracker.ui.glass.GlassTokens
import app.calorietracker.ui.glass.HeaderTitle
import app.calorietracker.ui.glass.LocalGlassBackdrop
import app.calorietracker.ui.glass.MenuAnchor
import app.calorietracker.ui.glass.TopChrome
import app.calorietracker.ui.glass.chromePadding
import app.calorietracker.ui.glass.glass
import app.calorietracker.ui.glass.glassContent
import app.calorietracker.ui.glass.menuAnchor
import app.calorietracker.ui.glass.rememberGlassReadability
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.shapes.Capsule
import java.util.Locale
import kotlin.random.Random

// Debug-only tool (src/debug): not translated, not in release builds.

private enum class Stage(val label: String) { LIGHT("White"), DARK("Black"), BUSY("Busy"), LIST("List") }

@Composable
fun GlassLabScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val env = vm.glass
    var stage by remember { mutableStateOf(Stage.BUSY) }
    var menuOpen by remember { mutableStateOf(false) }
    var sheetOpen by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var toggle by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    val anchor = remember { MenuAnchor() }

    TopChrome {
        GlassHeader {
            GlassIconButton(GlassIcons.Back, "Back", onBack)
            HeaderTitle("Glass Lab", Modifier.weight(1f))
            GlassIconButton(GlassIcons.More, "Menu", { menuOpen = true }, Modifier.menuAnchor(anchor))
        }
    }
    GlassMenu(menuOpen, { menuOpen = false }, anchor, "Lab menu") {
        GlassMenuItem("Open sheet") {
            menuOpen = false
            sheetOpen = true
        }
        GlassMenuItem("Reset tokens") {
            menuOpen = false
            env.tokens = GlassTokens()
        }
        GlassMenuItem("Close") { menuOpen = false }
    }
    if (sheetOpen) {
        GlassSheet(onDismiss = { sheetOpen = false }, title = "Sheet") {
            Text("Glass sheet", style = MaterialTheme.typography.titleLarge)
            Text("Drag the handle down, tap outside or press back. Text here keeps AA contrast over anything.")
            Button(onClick = { sheetOpen = false }) { Text("Done") }
        }
    }

    val chrome = chromePadding()
    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(chrome)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stage.entries.forEach { s -> FilterChip(selected = stage == s, onClick = { stage = s }, label = { Text(s.label) }) }
        }

        // The stage: its own backdrop layer, so the demo glass can sit inside this scrolling page.
        val stageBackdrop = rememberLayerBackdrop()
        var shift by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxWidth().height(460.dp).clipToBounds()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .layerBackdrop(stageBackdrop)
                    .pointerInput(stage) { if (stage != Stage.LIST) detectDragGestures { _, d -> shift += d } },
            ) { StageBackground(stage, shift) }
            CompositionLocalProvider(LocalGlassBackdrop provides stageBackdrop) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassHeader(statusBar = false) {
                        GlassIconButton(GlassIcons.Back, "Back", {})
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            GlassGroup {
                                GlassGroupIcon(GlassIcons.Back, "Previous", {})
                                GlassGroupText("Today", {})
                                GlassGroupIcon(GlassIcons.Forward, "Next", {})
                            }
                        }
                        GlassIconButton(GlassIcons.More, "More", {})
                    }
                    GlassSearchField(query, { query = it }, "Search my foods", "Clear", Modifier.padding(horizontal = 14.dp))
                    Row(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassTextButton("Scan", {}, primary = true)
                        GlassTextButton("Quick add", {})
                        Probe()
                    }
                    Box(Modifier.weight(1f))
                    GlassBottomBar(
                        tabs =
                            listOf(
                                GlassTab(GlassIcons.Today, "Diary"),
                                GlassTab(GlassIcons.Trend, "Weight"),
                                GlassTab(GlassIcons.Sliders, "Settings"),
                            ),
                        selected = tab,
                        onSelect = { tab = it },
                        actionIcon = GlassIcons.Plus,
                        actionLabel = "Add",
                        onAction = {},
                        collapsed = collapsed,
                        expandLabel = "Expand",
                        onExpand = { collapsed = false },
                    )
                }
            }
        }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Toggle", Modifier.weight(1f))
                GlassToggle(toggle, { toggle = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(collapsed, { collapsed = it })
                Text("Collapse the demo tab bar")
            }

            val (tier, reason) = env.tierAndReason()
            Text("Tier: $tier ($reason) · device ${env.deviceTier} · API ${Build.VERSION.SDK_INT}", fontWeight = FontWeight.Bold)
            Text("Reduce motion ${env.reduceMotion} · high contrast ${env.highContrast} · slow-frame tier ${env.slowTier}")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(env.forcedTier == null, { env.forcedTier = null }, { Text("Auto") })
                GlassTier.entries.forEach { t -> FilterChip(env.forcedTier == t, { env.forcedTier = t }, { Text(t.name) }) }
                OutlinedButton(onClick = env::resetSpeedDowngrade) { Text("Reset slow-frame downgrade") }
            }

            val t = env.tokens
            fun set(change: GlassTokens.() -> GlassTokens) {
                env.tokens = t.change()
            }
            DpSlider("Blur", t.blur, 0f, 24f) { set { copy(blur = it) } }
            DpSlider("Lens height", t.lensHeight, 0f, 40f) { set { copy(lensHeight = it) } }
            DpSlider("Lens amount", t.lensAmount, 0f, 60f) { set { copy(lensAmount = it) } }
            FloatSlider("Saturation", t.saturation, 1f, 2.5f) { set { copy(saturation = it) } }
            FloatSlider("Min tint", t.minTint, 0f, 0.8f) { set { copy(minTint = it) } }
            FloatSlider("Max tint", t.maxTint, 0.3f, 1f) { set { copy(maxTint = it) } }
            FloatSlider("Highlight", t.highlightAlpha, 0f, 1f) { set { copy(highlightAlpha = it) } }
            FloatSlider("Light angle", t.highlightAngle, 0f, 180f) { set { copy(highlightAngle = it) } }
            FloatSlider("Accent tint", t.accentTint, 0f, 1f) { set { copy(accentTint = it) } }
            FloatSlider("Press scale", t.pressScale, 1f, 1.15f) { set { copy(pressScale = it) } }
            FloatSlider("Press glow", t.pressGlow, 0f, 0.4f) { set { copy(pressGlow = it) } }
            DpSlider("Sheet blur", t.sheetBlur, 0f, 40f) { set { copy(sheetBlur = it) } }
            FloatSlider("Sheet tint", t.sheetTint, 0f, 1f) { set { copy(sheetTint = it) } }
            FloatSlider("Edge fade", t.edgeFade, 0f, 1f) { set { copy(edgeFade = it) } }
            FloatSlider("Solid alpha", t.solidAlpha, 0.5f, 1f) { set { copy(solidAlpha = it) } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(t.dispersion, { on -> set { copy(dispersion = on) } })
                Text("Colour dispersion at the rim")
            }
        }
    }
}

/** A glass capsule that reports the worst contrast of its own text over what is behind it. */
@Composable
private fun Probe() {
    val r = rememberGlassReadability()
    val solid = LocalGlass.current.tier == GlassTier.SOLID
    val ok = r.worstContrast >= AA_CONTRAST
    Box(
        Modifier.height(40.dp).glass(shape = { Capsule() }, readability = r).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (solid) {
                "solid: theme colours"
            } else {
                String.format(Locale.ROOT, "%s %.1f:1 · L %.2f", if (ok) "AA" else "low", r.worstContrast, r.luminance)
            },
            color = glassContent(r),
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun StageBackground(
    stage: Stage,
    shift: Offset,
) {
    when (stage) {
        Stage.LIGHT -> Box(Modifier.fillMaxSize().background(Color.White))
        Stage.DARK -> Box(Modifier.fillMaxSize().background(Color.Black))
        Stage.BUSY ->
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize()) {
                    val rnd = Random(7)
                    drawRect(Color(0xFF2A2140))
                    repeat(60) {
                        val c = Color(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))
                        val x = rnd.nextFloat() * size.width + shift.x
                        val y = rnd.nextFloat() * size.height + shift.y
                        if (it % 3 == 0) {
                            drawCircle(c, radius = 20f + rnd.nextFloat() * 120f, center = Offset(x, y))
                        } else {
                            drawRect(c, topLeft = Offset(x, y), size = Size(30f + rnd.nextFloat() * 300f, 8f + rnd.nextFloat() * 60f))
                        }
                    }
                }
                Column(Modifier.padding(top = 70.dp).padding(16.dp)) {
                    repeat(10) { i ->
                        Text(
                            "Black and white text over colour $i",
                            color = if (i % 2 == 0) Color.Black else Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        Stage.LIST ->
            LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                items(200) { i ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("Food item $i", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text("${(i * 37) % 600} kcal", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
    }
}

@Composable
private fun FloatSlider(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    onChange: (Float) -> Unit,
) {
    Column {
        Text(String.format(Locale.ROOT, "%s: %.2f", label, value), style = MaterialTheme.typography.bodySmall)
        Slider(value = value, onValueChange = onChange, valueRange = min..max)
    }
}

@Composable
private fun DpSlider(
    label: String,
    value: Dp,
    min: Float,
    max: Float,
    onChange: (Dp) -> Unit,
) = FloatSlider(label, value.value, min, max) { onChange(it.dp) }
