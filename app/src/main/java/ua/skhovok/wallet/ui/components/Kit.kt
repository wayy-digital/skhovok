package ua.skhovok.wallet.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.Asset
import ua.skhovok.wallet.data.Net
import ua.skhovok.wallet.ui.Fmt
import ua.skhovok.wallet.ui.theme.down
import ua.skhovok.wallet.ui.theme.up
import ua.skhovok.wallet.ui.tr

@Composable
fun HIcon(@DrawableRes id: Int, label: String? = null, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = LocalContentColor.current) =
    Icon(painterResource(id), label, modifier.size(size), tint)

val pad = 16.dp

/** One line that shrinks instead of being cut when the label is long or the user's font is large. */
@Composable
fun FitText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified, min: androidx.compose.ui.unit.TextUnit = 10.sp) =
    Text(text, modifier, style = style, color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(min, style.fontSize, 0.5.sp))

/** True on small phones or with large text, where rows drop what is only decoration. */
@Composable
fun cramped(): Boolean { val c = androidx.compose.ui.platform.LocalConfiguration.current; return c.screenWidthDp / c.fontScale < 340 }

// ---------------------------------------------------------------- screens

/** Common frame: a collapsing title, scrolling content, and an optional action pinned to the bottom. */
@Composable
fun Screen(
    title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable ColumnScope.() -> Unit)? = null, state: LazyListState = rememberLazyListState(), large: Boolean = true, /** Space between the parts. */ gap: Dp = 12.dp, content: LazyListScope.() -> Unit,
) {
    val behavior = if (large) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier.nestedScroll(behavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            val colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer)
            val nav: @Composable () -> Unit = { if (onBack != null) BackButton(onBack) }
            if (large) MediumFlexibleTopAppBar({ FitText(title, LocalTextStyle.current, min = 15.sp) }, subtitle = subtitle?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } }, navigationIcon = nav, actions = actions, colors = colors, scrollBehavior = behavior)
            else TopAppBar({ FitText(title, LocalTextStyle.current, min = 15.sp) }, navigationIcon = nav, actions = actions, colors = colors, scrollBehavior = behavior)
        },
        bottomBar = { if (bottom != null) BottomAction(bottom) },
    ) { p ->
        val entrance = rememberEntrance()
        Box(Modifier.fillMaxSize().padding(p).consumeWindowInsets(p).imePadding(), Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), state, contentPadding = PaddingValues(start = pad, end = pad, top = 4.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(gap)) { moving(entrance, content) }
        }
    }
}

@Composable
fun BackButton(onBack: () -> Unit, close: Boolean = false) = FilledTonalIconButton(
    onBack, IconButtonDefaults.shapes(), Modifier.padding(start = 8.dp, end = 4.dp),
    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface),
) { HIcon(if (close) R.drawable.h_x_mark else R.drawable.h_arrow_left, if (close) tr("Закрити", "Close") else tr("Назад", "Back")) }

@Composable
fun BottomAction(content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().imePadding(), Alignment.Center) {
    Column(Modifier.widthIn(max = 640.dp).padding(horizontal = pad, vertical = 12.dp), Arrangement.spacedBy(8.dp), content = content)
}

// ---------------------------------------------------------------- buttons

@Composable
fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, busy: Boolean = false, tonal: Boolean = false, danger: Boolean = false, paint: ButtonColors? = null) {
    val h = ButtonDefaults.MediumContainerHeight; val c = MaterialTheme.colorScheme
    val colors = paint ?: when { danger -> ButtonDefaults.buttonColors(c.error, c.onError); tonal -> ButtonDefaults.buttonColors(c.secondaryContainer, c.onSecondaryContainer); else -> ButtonDefaults.buttonColors() }
    Button(onClick, ButtonDefaults.shapesFor(h), modifier.press().fillMaxWidth().heightIn(min = h), enabled && !busy, colors, contentPadding = ButtonDefaults.contentPaddingFor(h, hasStartIcon = icon != null)) {
        if (busy) { LoadingIndicator(Modifier.size(28.dp), color = LocalContentColor.current); Spacer(Modifier.width(8.dp)) }
        else if (icon != null) { HIcon(icon, size = 22.dp); Spacer(Modifier.width(8.dp)) }
        FitText(text, MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun SmallButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, enabled: Boolean = true, filled: Boolean = false) {
    val c = if (filled) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors()
    Button(onClick, ButtonDefaults.shapes(), modifier.press(), enabled, c, elevation = null) {
        if (icon != null) { HIcon(icon, size = 18.dp); Spacer(Modifier.width(6.dp)) }
        FitText(text, MaterialTheme.typography.labelLarge)
    }
}

/**
 * Confirms by holding, so that money never leaves after a stray tap. The fill follows the finger's hold and springs
 * back on release. Screen readers get an ordinary click.
 */
@Composable
fun HoldButton(text: String, onDone: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false) {
    val p = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val haptic = LocalHapticFeedback.current
    val c = MaterialTheme.colorScheme; val on = enabled && !busy; val done by rememberUpdatedState(onDone)
    val corner by animateDpAsState(if (p.targetValue > 0f) 18.dp else 34.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner")
    Box(
        modifier.fillMaxWidth().height(68.dp).clip(RoundedCornerShape(corner)).background(if (on || busy) c.primaryContainer else c.onSurface.copy(alpha = .1f))
            .drawBehind { drawRect(c.primary, size = Size(size.width * p.value, size.height)) }
            .semantics(mergeDescendants = true) { role = Role.Button; if (!on) disabled(); onClick(text) { if (on) done(); on } }
            .pointerInput(on) {
                if (on) awaitEachGesture {
                    awaitFirstDown(); haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    val run = scope.launch { p.animateTo(1f, tween(900, easing = LinearEasing)); haptic.performHapticFeedback(HapticFeedbackType.Confirm); done(); p.snapTo(0f) }
                    waitForUpOrCancellation(); if (p.value < 1f) { run.cancel(); scope.launch { p.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) } }
                }
            }, Alignment.Center,
    ) {
        if (busy) LoadingIndicator(color = c.onPrimaryContainer)
        else {
            val label: @Composable (Color, Modifier) -> Unit = { col, m -> Row(m, Arrangement.Center, Alignment.CenterVertically) { HIcon(R.drawable.h_finger_print, tint = col); Spacer(Modifier.width(10.dp)); Text(text, style = MaterialTheme.typography.titleMedium, color = col, maxLines = 1) } }
            label(if (on) c.onPrimaryContainer else c.onSurface.copy(alpha = .38f), Modifier.fillMaxSize())
            // The same label in the contrasting color shows only over the filled part.
            label(c.onPrimary, Modifier.fillMaxSize().clearAndSetSemantics {}.drawWithContent { clipRect(right = size.width * p.value) { this@drawWithContent.drawContent() } })
        }
    }
}

/** Single choice from a few options, as a connected button group. */
@Composable
fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, (v, label) ->
            ToggleButton(
                v == selected, { if (v != selected) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); onSelect(v) } }, Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = when (i) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() },
                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurfaceVariant, checkedContainerColor = MaterialTheme.colorScheme.primary, checkedContentColor = MaterialTheme.colorScheme.onPrimary),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
            ) { FitText(label, MaterialTheme.typography.labelLarge) }
        }
    }
}

// ---------------------------------------------------------------- lists

class Row_(
    val title: String, val subtitle: String?, val icon: Int?, val leading: (@Composable () -> Unit)?, val trailing: (@Composable () -> Unit)?,
    val onClick: (() -> Unit)?, val danger: Boolean, val checked: Boolean?, val onCheck: ((Boolean) -> Unit)?, val selected: Boolean, val enabled: Boolean, val lines: Int,
)
class GroupScope {
    val rows = ArrayList<Row_>()
    fun row(title: String, subtitle: String? = null, icon: Int? = null, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, danger: Boolean = false, selected: Boolean = false, enabled: Boolean = true, lines: Int = 3, onClick: (() -> Unit)? = null) {
        rows += Row_(title, subtitle, icon, leading, trailing, onClick, danger, null, null, selected, enabled, lines)
    }
    fun switch(title: String, subtitle: String? = null, icon: Int? = null, checked: Boolean, enabled: Boolean = true, leading: (@Composable () -> Unit)? = null, onCheck: (Boolean) -> Unit) {
        rows += Row_(title, subtitle, icon, leading, null, null, false, checked, onCheck, false, enabled, 4)
    }
}

/** A titled set of rows in the expressive "segmented" style. */
@Composable
fun Group(title: String? = null, modifier: Modifier = Modifier, content: GroupScope.() -> Unit) {
    val rows = GroupScope().apply(content).rows
    Column(modifier.fillMaxWidth()) {
        if (title != null) SectionTitle(title)
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) { rows.forEachIndexed { i, r -> GroupRow(r, i, rows.size) } }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) = Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp, top = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary); action?.invoke()
}

@Composable
fun rowColors(): ListItemColors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceBright)

@Composable
private fun GroupRow(r: Row_, i: Int, n: Int) {
    val c = MaterialTheme.colorScheme; val tint = if (r.danger) c.error else c.onSurfaceVariant
    val lead: (@Composable () -> Unit)? = r.leading ?: r.icon?.let { { HIcon(it, tint = tint) } }
    val sub: (@Composable () -> Unit)? = r.subtitle?.let { { Text(it, maxLines = r.lines, overflow = TextOverflow.Ellipsis) } }
    val text: @Composable () -> Unit = { Text(r.title, color = if (r.danger) c.error else Color.Unspecified, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    val shapes = ListItemDefaults.segmentedShapes(i, n); val haptic = LocalHapticFeedback.current
    when {
        r.checked != null -> SegmentedListItem(
            checked = r.checked, onCheckedChange = { on: Boolean -> haptic.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); r.onCheck!!(on) }, shapes = shapes, enabled = r.enabled, verticalAlignment = Alignment.CenterVertically, leadingContent = lead, supportingContent = sub, colors = ListItemDefaults.segmentedColors(containerColor = c.surfaceBright, selectedContainerColor = c.surfaceBright, selectedContentColor = c.onSurface, selectedLeadingContentColor = c.onSurfaceVariant, selectedTrailingContentColor = c.onSurfaceVariant, selectedSupportingContentColor = c.onSurfaceVariant),
            trailingContent = { Switch(r.checked, null, enabled = r.enabled, thumbContent = { HIcon(if (r.checked) R.drawable.h_check else R.drawable.h_x_mark, size = 14.dp) }) }, content = text)
        r.onClick != null -> SegmentedListItem(r.onClick, shapes, enabled = r.enabled, verticalAlignment = Alignment.CenterVertically, leadingContent = lead, supportingContent = sub, trailingContent = r.trailing ?: { HIcon(R.drawable.h_chevron_right, size = 18.dp, tint = c.onSurfaceVariant) },
            colors = if (r.selected) ListItemDefaults.segmentedColors(containerColor = c.secondaryContainer) else rowColors(), content = text)
        else -> SegmentedListItem(shapes, enabled = r.enabled, verticalAlignment = Alignment.CenterVertically, leadingContent = lead, supportingContent = sub, trailingContent = r.trailing, colors = rowColors(), content = text)
    }
}

// ---------------------------------------------------------------- pictures

/** Shapes that stand for wallets and assets. The same thing always gets the same shape. */
val marks = listOf(
    MaterialShapes.Cookie9Sided, MaterialShapes.Clover4Leaf, MaterialShapes.Sunny, MaterialShapes.Pentagon, MaterialShapes.Flower, MaterialShapes.Gem,
    MaterialShapes.Cookie6Sided, MaterialShapes.Puffy, MaterialShapes.SoftBurst, MaterialShapes.Ghostish, MaterialShapes.Clover8Leaf, MaterialShapes.Cookie4Sided,
)

@Composable
fun WalletMark(mark: Int, name: String, size: Dp = 40.dp) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when (mark % 3) { 0 -> c.primary to c.onPrimary; 1 -> c.tertiary to c.onTertiary; else -> c.secondary to c.onSecondary }
    Box(Modifier.size(size).clip(marks[mark % marks.size].toShape()).background(bg), Alignment.Center) {
        Text(name.trim().take(1).uppercase().ifEmpty { "•" }, color = fg, style = MaterialTheme.typography.titleMedium.copy(fontSize = (size.value * .4f).sp, lineHeight = (size.value * .5f).sp))
    }
}

@Composable
fun Letter(text: String, color: Color, size: Dp) = Box(Modifier.size(size).clip(CircleShape).background(color), Alignment.Center) {
    Text(text.take(1).uppercase(), color = if (color.luminance() > .45f) Color(0xFF1B1B1B) else Color.White, style = MaterialTheme.typography.titleMedium.copy(fontSize = (size.value * .42f).sp, lineHeight = (size.value * .5f).sp))
}

@Composable
fun Logo(url: String?, fallback: String, color: Color, size: Dp, modifier: Modifier = Modifier) {
    if (url == null) { Box(modifier) { Letter(fallback, color, size) }; return }
    // A plain picture with the letter standing in until it comes. The library's way with parts of its own costs several times more, and a list has dozens of these.
    var here by remember(url) { mutableStateOf(url in shown) }
    Box(modifier.size(size).clip(CircleShape)) { if (!here) Letter(fallback, color, size)
        AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, onSuccess = { shown += url; here = true }, onError = { shown -= url; here = false }) }
}
/** Pictures that have been drawn once since the start: they come from memory, so nothing needs to stand in for them. */
private val shown = java.util.Collections.synchronizedSet(HashSet<String>())

@Composable
fun NetLogo(net: Net, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    // Several networks use ether as their coin, so each of them is told apart by its own color and letter.
    if (net.symbol == "ETH" && net != Net.ETHEREUM) Box(modifier) { Letter(net.title, Color(net.color), size) } else Logo(net.native.logo, net.symbol, Color(net.color), size, modifier)
}

@Composable
fun AssetLogo(a: Asset, size: Dp = 44.dp, modifier: Modifier = Modifier, badge: Boolean = true) = Box(modifier.size(size)) {
    Logo(a.logo, a.symbol, Color(a.net.color), size)
    if (badge && (!a.isNative || (a.net.symbol == "ETH" && a.net != Net.ETHEREUM))) Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(size * .44f).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceBright), Alignment.Center) { NetLogo(a.net, size * .37f) }
}

/** A second button that stays in the background: grey next to the bright one. */
@Composable
fun quietPaint(): ButtonColors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface)

/** The quietest action: words with an icon and no paper. */
@Composable
fun PlainButton(text: String, onClick: () -> Unit, @DrawableRes icon: Int, modifier: Modifier = Modifier) = TextButton(onClick, modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { HIcon(icon, size = 18.dp); Spacer(Modifier.width(8.dp)); FitText(text, MaterialTheme.typography.titleSmall) }

/** An icon on a shaped patch of colour. */
@Composable
fun Badge_(@DrawableRes icon: Int, shape: androidx.graphics.shapes.RoundedPolygon, paper: Color, ink: Color, size: Dp = 52.dp) = Box(Modifier.size(size).clip(shape.toShape()).background(paper), Alignment.Center) { HIcon(icon, size = size * .48f, tint = ink) }

// ---------------------------------------------------------------- text

/** Text whose characters roll when they change. Aligned from the right, so digits keep their places. */
@Composable
fun RollingText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>(); val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    Row(modifier.clearAndSetSemantics { contentDescription = text }) {
        text.forEachIndexed { i, ch ->
            key(text.length - i) {
                AnimatedContent(ch, transitionSpec = {
                    val up = targetState > initialState
                    (slideInVertically(spec) { if (up) it else -it } + fadeIn(fade)) togetherWith (slideOutVertically(spec) { if (up) -it else it } + fadeOut(fade)) using SizeTransform(clip = false)
                }, label = "digit") { Text(it.toString(), style = style, color = color, softWrap = false) }
            }
        }
    }
}

@Composable
fun Change(v: Double?, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.labelLarge, pill: Boolean = false) {
    if (v == null) return
    val c = MaterialTheme.colorScheme; val col = if (v > -.005) c.up else c.down
    Row(if (pill) modifier.clip(CircleShape).background(c.surfaceBright).padding(horizontal = 10.dp, vertical = 4.dp) else modifier, verticalAlignment = Alignment.CenterVertically) {
        if (pill) { HIcon(if (v >= 0) R.drawable.h_arrow_trending_up else R.drawable.h_arrow_trending_down, size = 16.dp, tint = col); Spacer(Modifier.width(4.dp)) }
        Text(Fmt.percent(v), color = col, style = style, maxLines = 1)
    }
}

enum class Tone { INFO, WARN, DANGER }

@Composable
fun Note(text: String, tone: Tone = Tone.INFO, modifier: Modifier = Modifier, title: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when (tone) { Tone.INFO -> c.surfaceContainerHighest to c.onSurface; Tone.WARN -> c.secondaryContainer to c.onSecondaryContainer; Tone.DANGER -> c.errorContainer to c.onErrorContainer }
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(bg).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        HIcon(when (tone) { Tone.INFO -> R.drawable.h_information_circle; Tone.WARN -> R.drawable.h_exclamation_circle; Tone.DANGER -> R.drawable.h_exclamation_triangle }, tint = fg)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            if (title != null) Text(title, color = fg, style = MaterialTheme.typography.titleMedium)
            Text(text, color = fg, style = MaterialTheme.typography.bodyMedium)
            if (action != null) SmallButton(action, onAction, Modifier.padding(top = 4.dp), filled = true)
        }
    }
}

@Composable
fun Empty(@DrawableRes icon: Int, title: String, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) = Column(modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
    Box(Modifier.appear().size(88.dp).clip(MaterialShapes.Cookie7Sided.toShape()).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) { HIcon(icon, size = 36.dp, tint = MaterialTheme.colorScheme.onSecondaryContainer) }
    Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    if (action != null) SmallButton(action, onAction, Modifier.padding(top = 8.dp), filled = true)
}

@Composable
fun Loading(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(36.dp), Alignment.Center) { ContainedLoadingIndicator(Modifier.size(64.dp).semantics { contentDescription = tr("Завантаження", "Loading") }) }

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, error: String? = null, hint: String? = null, keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default,
    single: Boolean = true, trailing: (@Composable () -> Unit)? = null, leading: (@Composable () -> Unit)? = null, visual: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None, enabled: Boolean = true, lines: Int = 1,
) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(), enabled, label = { Text(label) }, isError = error != null, singleLine = single, minLines = if (single) 1 else lines, supportingText = (error ?: hint)?.let { { Text(it) } }, shape = RoundedCornerShape(20.dp),
    keyboardOptions = keyboard, keyboardActions = actions, trailingIcon = trailing, leadingIcon = leading, visualTransformation = visual,
    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceBright, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright, errorContainerColor = MaterialTheme.colorScheme.surfaceBright, unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
)

@Composable
fun SearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, onGo: (() -> Unit)? = null, uri: Boolean = false) = TextField(
    value, onChange, modifier.fillMaxWidth(), placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, shape = CircleShape,
    leadingIcon = { HIcon(R.drawable.h_magnifying_glass) }, trailingIcon = if (value.isNotEmpty()) { { IconButton({ onChange("") }) { HIcon(R.drawable.h_x_mark, tr("Очистити", "Clear")) } } } else null,
    keyboardOptions = KeyboardOptions(imeAction = if (onGo != null) androidx.compose.ui.text.input.ImeAction.Go else androidx.compose.ui.text.input.ImeAction.Search, keyboardType = if (uri) KeyboardType.Uri else KeyboardType.Text, autoCorrectEnabled = false),
    keyboardActions = KeyboardActions(onGo = { onGo?.invoke() }),
    colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceBright, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
)

/** A labelled fact on a review or details screen. */
@Composable
fun Fact(label: String, value: String, modifier: Modifier = Modifier, sub: String? = null, color: Color = Color.Unspecified, leading: (@Composable () -> Unit)? = null) = androidx.compose.ui.layout.Layout({
    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (leading != null) { leading(); Spacer(Modifier.width(8.dp)) }
        Column(horizontalAlignment = Alignment.End) {
            Text(value, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.End, color = color)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}, modifier.fillMaxWidth().padding(vertical = 8.dp)) { (l, v), c ->
    // The value comes first: a long label goes onto a second line, and a sum is not torn apart.
    val all = c.maxWidth; val gap = 16.dp.roundToPx(); val room = maxOf(all * 62 / 100, all - gap - l.maxIntrinsicWidth(c.maxHeight))
    val pv = v.measure(androidx.compose.ui.unit.Constraints(maxWidth = room.coerceIn(0, all))); val pl = l.measure(androidx.compose.ui.unit.Constraints(maxWidth = (all - gap - pv.width).coerceAtLeast(0))); val h = maxOf(pl.height, pv.height)
    layout(all, h) { pl.placeRelative(0, (h - pl.height) / 2); pv.placeRelative(all - pv.width, (h - pv.height) / 2) }
}

/** A whole address in groups of four, so that two addresses can be compared by eye. The ends stand out. */
@Composable
fun AddressText(a: String, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme; val parts = (if (a.startsWith("0x")) listOf("0x") + a.drop(2).chunked(4) else a.chunked(4))
    val head = if (a.startsWith("0x")) 2 else 1
    FlowRow(modifier.clearAndSetSemantics { contentDescription = a }, Arrangement.spacedBy(9.dp), Arrangement.spacedBy(2.dp)) {
        parts.forEachIndexed { i, p -> val end = i < head || i >= parts.size - 2; Text(p, style = MaterialTheme.typography.titleMedium, color = if (end) c.primary else c.onSurface) }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceBright, shape: Shape = RoundedCornerShape(28.dp), padding: PaddingValues = PaddingValues(20.dp), content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), shape, color) { Column(Modifier.padding(padding), content = content) }

@Composable
fun Sheet(onClose: () -> Unit, title: String? = null, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer,
    // A plain strip: the library's own shows a label and a grey box when held.
    dragHandle = { Box(Modifier.padding(top = 12.dp, bottom = 10.dp).size(32.dp, 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant)) }) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = pad).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        if (title != null) Text(title, Modifier.padding(horizontal = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        content()
    }
}
