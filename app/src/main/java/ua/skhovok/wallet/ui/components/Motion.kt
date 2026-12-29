package ua.skhovok.wallet.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/*
 * One calm way of moving for the whole app: things fade in and rise a little, one after another, and nothing bounces.
 * When animations are off in the phone's settings, Compose runs all of this in no time.
 */

/** Hands out places in the line to what is on a screen when it opens for the first time. Whatever is scrolled to later just appears. */
class Entrance(private val on: Boolean) { private val born = System.nanoTime(); private var n = 0; fun place(): Int = if (on && System.nanoTime() - born < 450_000_000L) minOf(n++, 9) else -1 }
@Composable
fun rememberEntrance(): Entrance { var seen by rememberSaveable { mutableStateOf(false) }; val e = remember { Entrance(!seen) }; LaunchedEffect(Unit) { seen = true }; return e }

/** Fades in and rises into its place. */
@Composable
fun Modifier.enter(e: Entrance): Modifier { val i = remember { e.place() }; if (i < 0) return this
    val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(320, i * 35, LinearOutSlowInEasing)) }
    return graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 20.dp.toPx() } }

/** A list whose parts come in one after another and glide when something above them comes or goes. */
fun LazyListScope.moving(e: Entrance, content: LazyListScope.() -> Unit) = Moving(this, e).content()
// A column, because some parts consist of several pieces that stand under one another. Parts without a key are told apart by their number,
// so when one is put in the middle, those after it would seem to change places; they stay still instead.
@Composable private fun LazyItemScope.Part(e: Entrance, glide: Boolean, content: @Composable LazyItemScope.() -> Unit) = Column((if (glide) Modifier.animateItem(tween(220), tween(280, easing = FastOutSlowInEasing), tween(160)) else Modifier).enter(e)) { content() }
private class Moving(private val to: LazyListScope, private val e: Entrance) : LazyListScope by to {
    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) { val line = e; to.item(key, contentType) { Part(line, key != null, content) } }
    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) { val line = e; to.items(count, key, contentType) { i -> Part(line, key != null) { itemContent(i) } } }
}

/** Gives way a little under the finger. It only watches, so whatever is pressed works as before. */
fun Modifier.press(to: Float = .97f): Modifier = composed { var down by remember { mutableStateOf(false) }; val k by animateFloatAsState(if (down) to else 1f, tween(if (down) 90 else 220, easing = FastOutSlowInEasing), label = "press")
    pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); down = true; try { waitForUpOrCancellation() } finally { down = false } } }.graphicsLayer { scaleX = k; scaleY = k } }

/** Grows into view once: for pictures that stand alone on a page. */
@Composable
fun Modifier.appear(): Modifier { val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(420, easing = LinearOutSlowInEasing)) }; return graphicsLayer { alpha = a.value; val k = .88f + .12f * a.value; scaleX = k; scaleY = k } }
/** Draws a bar out from its beginning. */
@Composable
fun Modifier.unroll(): Modifier { val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(700, 150, FastOutSlowInEasing)) }; return graphicsLayer { scaleX = a.value; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f) } }

// ---------------------------------------------------------------- frosted glass

/** A page that something translucent lies on: it is drawn as usual and kept, so that the glass can show it once more, blurred. */
class Behind(val page: GraphicsLayer, private val far: Float) : NestedScrollConnection { var where: LayoutCoordinates? = null
    /** Grows with every move of the page. A scrolled list only shifts its layers, and the phone may not notice that the glass over it has to be drawn anew. */
    var moves by mutableIntStateOf(0)
    /** The finger is reading on: what floats over the page steps aside. A short move back brings it again, and so does pulling a page that has nowhere to move. */
    var away by mutableStateOf(false); private var run = 0f
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset { if (consumed != Offset.Zero) moves++
        val y = if (consumed.y != 0f) consumed.y else available.y.coerceAtLeast(0f); if (y != 0f) { run = if (run * y < 0) y else run + y; if (run < -far) away = true else if (run > far / 2) away = false }
        return Offset.Zero }
    fun back() { away = false; run = 0f } }
@Composable
fun rememberBehind(): Behind { val l = rememberGraphicsLayer(); val far = with(androidx.compose.ui.platform.LocalDensity.current) { 28.dp.toPx() }; return remember(l) { Behind(l, far) } }
fun Modifier.behind(b: Behind) = nestedScroll(b).onGloballyPositioned { b.where = it }.drawWithContent { b.page.record { this@drawWithContent.drawContent() }; drawLayer(b.page) }
/** Blurring needs Android 12; the glass is almost solid on older phones. */
val canBlur get() = android.os.Build.VERSION.SDK_INT >= 31
/**
 * Blurring costs the graphics chip something in every frame. Where the chip alone cannot keep up with the screen while things move,
 * the glass becomes almost solid for good: a smooth list matters more than what shows through.
 */
object Glass { var heavy by mutableStateOf(false); private set
    fun watch(a: android.app.Activity) { val p = a.getSharedPreferences("glass", android.content.Context.MODE_PRIVATE); heavy = p.getBoolean("heavy", false); if (!canBlur || heavy) return
        val due = (1e9 / (a.display?.refreshRate?.takeIf { it > 30 } ?: 60f) * .8).toLong(); var n = 0; var late = 0
        lateinit var ear: android.view.Window.OnFrameMetricsAvailableListener
        ear = android.view.Window.OnFrameMetricsAvailableListener { w, m, _ -> if (n < 0) return@OnFrameMetricsAvailableListener; val gpu = m.getMetric(android.view.FrameMetrics.GPU_DURATION); if (gpu <= 0) return@OnFrameMetricsAvailableListener
            n++; if (gpu > due) late++; if (n < 300) return@OnFrameMetricsAvailableListener
            if (late > n / 4) { n = -1; heavy = true; p.edit().putBoolean("heavy", true).apply(); runCatching { w.removeOnFrameMetricsAvailableListener(ear) } } else { n = 0; late = 0 } }
        a.window.addOnFrameMetricsAvailableListener(ear, android.os.Handler(android.os.Looper.getMainLooper())) } }
/** The glass itself: the [paper] under the page, the blurred page, and a veil of [tint] that keeps the icons readable. */
@Composable
fun Modifier.frost(b: Behind, paper: Color, tint: Color): Modifier { if (!canBlur || Glass.heavy) return background(tint.copy(alpha = .96f)); val glass = rememberGraphicsLayer(); var at by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { me -> b.where?.takeIf { it.isAttached && me.isAttached }?.let { at = it.localPositionOf(me, Offset.Zero) } }.drawBehind {
        // A little more than the glass covers, so that the edges take their color from what is next to them.
        b.moves; val r = 11.dp.toPx(); val m = (r * 2).toInt()
        glass.renderEffect = BlurEffect(r, r, TileMode.Clamp); glass.topLeft = IntOffset(-m, -m)
        glass.record(size = IntSize(size.width.toInt() + 2 * m, size.height.toInt() + 2 * m)) { drawRect(paper); translate(m - at.x, m - at.y) { drawLayer(b.page) } }
        drawRect(paper); drawLayer(glass); drawRect(tint, alpha = .38f) } }

// ---------------------------------------------------------------- the floating tabs

private val spot = 56.dp; private val step = 68.dp
/** What the tabs take from the bottom of a page, the phone's own bar included. */
@Composable
fun tabsRoom() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 92.dp

/** The main sections as icons on a floating strip of frosted glass; a bright circle glides to the chosen one. */
@Composable
fun Tabs(tabs: List<Pair<Int, String>>, now: Int, page: Behind, modifier: Modifier = Modifier, onPick: (Int) -> Unit) { val c = MaterialTheme.colorScheme
    Surface(modifier, CircleShape, Color.Transparent, shadowElevation = 6.dp, border = androidx.compose.foundation.BorderStroke(1.dp, c.onSurface.copy(alpha = .14f))) {
        val at by androidx.compose.animation.core.animateFloatAsState(now.toFloat(), tween(320, easing = FastOutSlowInEasing), label = "tab")
        Box(Modifier.frost(page, c.surfaceContainer, c.surfaceContainerHighest).padding(8.dp)) {
            Box(Modifier.graphicsLayer { translationX = at * step.toPx() }.size(spot).clip(CircleShape).background(c.onSurface))
            Row(Modifier.selectableGroup(), Arrangement.spacedBy(step - spot)) { tabs.forEachIndexed { i, (icon, name) ->
                Box(Modifier.size(spot).press(.9f).clip(CircleShape).selectable(now == i, remember { MutableInteractionSource() }, null, role = Role.Tab) { onPick(i) }, Alignment.Center) {
                    // The icon takes the circle's contrast as the circle passes under it.
                    val near = (1f - kotlin.math.abs(at - i)).coerceIn(0f, 1f); HIcon(icon, name, Modifier.graphicsLayer { val k = 1f + .08f * near; scaleX = k; scaleY = k }, tint = lerp(c.onSurfaceVariant, c.surfaceContainerHighest, near)) } } }
        } } }
