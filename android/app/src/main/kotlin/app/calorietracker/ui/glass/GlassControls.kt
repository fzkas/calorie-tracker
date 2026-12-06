package app.calorietracker.ui.glass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.calorietracker.ui.AccentOnDark
import app.calorietracker.ui.AccentOnLight
import com.kyant.shapes.Capsule

/** Text/icon colour on a piece of glass: adaptive when it is see-through, the theme's when solid. */
@Composable
fun glassContent(readability: GlassReadability?): Color {
    val env = LocalGlass.current
    return if (readability == null || env.tier == GlassTier.SOLID) {
        MaterialTheme.colorScheme.onSurface
    } else {
        readability.contentColor
    }
}

/** The accent that reads on glass whose text colour is [content]. */
@Composable
fun glassAccent(content: Color): Color {
    val env = LocalGlass.current
    if (env.tier == GlassTier.SOLID) return MaterialTheme.colorScheme.primary
    return if (content.luminance() > 0.5f) AccentOnDark else AccentOnLight
}

@Composable
fun rememberPress(position: (androidx.compose.ui.geometry.Size, androidx.compose.ui.geometry.Offset) -> androidx.compose.ui.geometry.Offset = { _, f -> f }): PressState {
    val env = LocalGlass.current
    val scope = rememberCoroutineScope()
    return remember(scope, env) { PressState(scope, { env.reduceMotion }, { env.tokens.pressGlow }, position) }
}

/** A row of floating header controls, below the status bar and inset from the screen edges. */
@Composable
fun GlassHeader(
    modifier: Modifier = Modifier,
    /** False when the header isn't at the top of the screen (Glass Lab stage). */
    statusBar: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (statusBar) Modifier.statusBarsPadding() else Modifier)
            .padding(horizontal = LocalGlass.current.tokens.edgeInset, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Screen title in the header. It sits over the scroll-edge fade, not on glass. */
@Composable
fun HeaderTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() },
    )
}

/** A round glass button with an icon. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = LocalGlass.current.tokens.headerButton,
) {
    val press = rememberPress()
    val readability = rememberGlassReadability()
    val content = glassContent(readability)
    Box(
        modifier
            .size(size)
            .glass(shape = { Capsule() }, readability = readability, press = press)
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
            .then(press.gestureModifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp)) }
}

/**
 * Several controls sharing one piece of glass (nearby controls merge into one capsule instead of
 * stacking glass on glass). Children read the adaptive colour from [LocalContentColor].
 */
@Composable
fun GlassGroup(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val readability = rememberGlassReadability()
    Row(
        modifier
            .height(LocalGlass.current.tokens.headerButton)
            .glass(shape = { Capsule() }, readability = readability)
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides glassContent(readability)) { content() }
    }
}

/** An icon inside a [GlassGroup]: its own press glow, the group's glass. */
@Composable
fun GlassGroupIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val press = rememberPress()
    Box(
        Modifier
            .size(LocalGlass.current.tokens.headerButton - 4.dp)
            .clip(Capsule())
            .then(press.modifier)
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
            .then(press.gestureModifier)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = LocalContentColor.current, modifier = Modifier.size(22.dp)) }
}

/** A text item inside a [GlassGroup]. */
@Composable
fun RowScope.GlassGroupText(
    text: String,
    onClick: () -> Unit,
    onClickLabel: String? = null,
    modifier: Modifier = Modifier,
) {
    val press = rememberPress()
    Box(
        modifier
            .fillMaxHeight()
            .padding(vertical = 2.dp)
            .clip(Capsule())
            .then(press.modifier)
            .clickable(interactionSource = null, indication = null, onClickLabel = onClickLabel, onClick = onClick)
            .then(press.gestureModifier)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            color = LocalContentColor.current,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** A capsule glass button with a label. [primary] fills it with the accent (white text). */
@Composable
fun GlassTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val press = rememberPress()
    val readability = if (primary) null else rememberGlassReadability()
    val content = if (primary) Color.White else glassContent(readability)
    Box(
        modifier
            .height(40.dp)
            .glass(
                shape = { Capsule() },
                readability = readability,
                accent = { if (primary) 1f else 0f },
                accentColor = AccentOnLight,
                accentAlpha = if (primary) 0.92f else null,
                press = press,
            ).clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick)
            .then(press.gestureModifier)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1) }
}

/** The search capsule. */
@Composable
fun GlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    clearLabel: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
) {
    val readability = rememberGlassReadability()
    val content = glassContent(readability)
    Row(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .glass(shape = { Capsule() }, readability = readability)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(GlassIcons.Search, contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(placeholder, color = content.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = content),
                cursorBrush = SolidColor(glassAccent(content)),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(Capsule())
                    .clickable(onClickLabel = clearLabel) { onValueChange("") }
                    .semantics { contentDescription = clearLabel },
                contentAlignment = Alignment.Center,
            ) { Icon(GlassIcons.Close, contentDescription = null, tint = content, modifier = Modifier.size(18.dp)) }
        }
    }
}

/** Snackbar as a floating glass capsule; the action is accent-coloured text. */
@Composable
fun GlassSnackbar(data: SnackbarData) {
    val readability = rememberGlassReadability()
    val content = glassContent(readability)
    val accent = glassAccent(content)
    val press = rememberPress()
    Row(
        Modifier
            .padding(horizontal = LocalGlass.current.tokens.edgeInset)
            .fillMaxWidth()
            .height(56.dp)
            .glass(shape = { Capsule() }, readability = readability)
            .padding(start = 20.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            data.visuals.message,
            color = content,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        data.visuals.actionLabel?.let { label ->
            Box(
                Modifier
                    .height(44.dp)
                    .clip(Capsule())
                    .then(press.modifier)
                    .clickable(role = Role.Button, interactionSource = null, indication = null) { data.performAction() }
                    .then(press.gestureModifier)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = accent, style = MaterialTheme.typography.labelLarge) }
        }
    }
}
