package ua.skhovok.wallet.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.toPath
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import kotlin.math.*

/** One asset in the pile. [share] is its part of the wallet's value, from 0 to 1. */
data class Nugget(val id: String, val share: Float, val logo: String?, val letter: String, val color: Color)

private class Body(val id: String) {
    var x = 0f; var y = 0f; var vx = 0f; var vy = 0f; var r = 0f; var angle = 0f; var goal = 0f
}

/** The physics behind the pile. It outlives the screen, so the pile looks the same when you come back to it. */
class StashState {
    private var bodies = listOf<Body>()
    private var w = 0f; private var h = 0f; private var corner = 0f
    var gx = 0f; var gy = 1f
    private var calm = 0; var frame by mutableIntStateOf(0); private set
    var awake by mutableStateOf(false); private set
    fun wake() { calm = 0; awake = true }

    fun fit(items: List<Nugget>, width: Float, height: Float, round: Float, minR: Float, maxR: Float, fill: Float) {
        if (width <= 0 || height <= 0) return
        val same = bodies.map { it.id } == items.map { it.id } && w == width && h == height
        w = width; h = height; corner = round
        // Radii follow the square root of the share, then shrink together until the pile fills a bit over half of the box.
        val raw = items.map { sqrt(it.share.coerceAtLeast(0f)).coerceAtLeast(.16f) }
        var k = sqrt(width * height * fill / (PI.toFloat() * raw.sumOf { (it * it).toDouble() }.toFloat()))
        repeat(4) { val area = raw.sumOf { val r = (it * k).coerceIn(minR, maxR); (PI * r * r) }.toFloat(); if (area > width * height * (fill + .04f)) k *= .92f }
        val old = bodies.associateBy { it.id }
        bodies = items.mapIndexed { i, n ->
            val r = (raw[i] * k).coerceIn(minR, maxR)
            (old[n.id] ?: Body(n.id).also { it.x = width * (.2f + .6f * ((i * .618f) % 1f)); it.y = -r - i * maxR * .9f; it.r = r; it.angle = i * 40f }).also { it.goal = r }
        }
        if (!same || bodies.any { abs(it.r - it.goal) > .5f }) wake()
    }

    fun step(dt: Float, unit: Float) {
        val g = 2600f * unit; val sub = 4; val s = dt / sub; var energy = 0f
        repeat(sub) {
            for (b in bodies) {
                b.r += (b.goal - b.r) * min(1f, s * 8)
                b.vx = (b.vx + gx * g * s) * .998f; b.vy = (b.vy + gy * g * s) * .998f
                b.x += b.vx * s; b.y += b.vy * s; b.angle += b.vx * s / b.r * 57.3f
            }
            repeat(3) {
                for (i in bodies.indices) for (j in i + 1 until bodies.size) {
                    val a = bodies[i]; val b = bodies[j]; val dx = b.x - a.x; val dy = b.y - a.y; val min = a.r + b.r; val d2 = dx * dx + dy * dy
                    if (d2 >= min * min || d2 == 0f) continue
                    val d = sqrt(d2); val nx = dx / d; val ny = dy / d; val ma = a.r * a.r; val mb = b.r * b.r; val push = (min - d) * .8f / (ma + mb)
                    a.x -= nx * push * mb; a.y -= ny * push * mb; b.x += nx * push * ma; b.y += ny * push * ma
                    val v = (b.vx - a.vx) * nx + (b.vy - a.vy) * ny
                    if (v < 0) { val imp = -(1f + if (v < -300 * unit) .35f else 0f) * v / (ma + mb); a.vx -= nx * imp * mb; a.vy -= ny * imp * mb; b.vx += nx * imp * ma; b.vy += ny * imp * ma }
                    // Rubbing at the contact slows sliding, so the pile comes to rest.
                    val tx = -ny; val vt = ((b.vx - a.vx) * tx + (b.vy - a.vy) * nx) * .06f; a.vx += tx * vt; a.vy += nx * vt; b.vx -= tx * vt; b.vy -= nx * vt
                }
                for (b in bodies) wall(b)
            }
        }
        for (b in bodies) energy = max(energy, hypot(b.vx, b.vy))
        calm = if (energy < 26 * unit) calm + 1 else 0
        if (calm > 24) { bodies.forEach { it.vx = 0f; it.vy = 0f }; awake = false }
        frame++
    }

    private fun wall(b: Body) {
        val e = .28f
        if (b.x < b.r) { b.x = b.r; if (b.vx < 0) b.vx *= -e; b.vy *= .985f }
        if (b.x > w - b.r) { b.x = w - b.r; if (b.vx > 0) b.vx *= -e; b.vy *= .985f }
        if (b.y > h - b.r) { b.y = h - b.r; if (b.vy > 0) b.vy *= -e; b.vx *= .985f }
        if (gy < .25f && b.y < b.r) { b.y = b.r; if (b.vy < 0) b.vy *= -e }
        // Rounded corners of the card.
        val cx = if (b.x < corner) corner else if (b.x > w - corner) w - corner else return
        val cy = if (b.y < corner) (if (gy < .25f) corner else return) else if (b.y > h - corner) h - corner else return
        val dx = b.x - cx; val dy = b.y - cy; val d = hypot(dx, dy); val lim = max(corner - b.r, 0f)
        if (d > lim && d > 0) { val nx = dx / d; val ny = dy / d; b.x = cx + nx * lim; b.y = cy + ny * lim; val v = b.vx * nx + b.vy * ny; if (v > 0) { b.vx -= nx * v * 1.2f; b.vy -= ny * v * 1.2f } }
    }

    /** Runs the fall at once, for people who turned animations off. */
    fun settle(unit: Float) { var n = 0; wake(); while (awake && n++ < 900) step(1 / 60f, unit); awake = false }

    fun hit(p: Offset) = bodies.firstOrNull { hypot(it.x - p.x, it.y - p.y) <= it.r }?.id
    fun drag(id: String, p: Offset, v: Offset) { bodies.firstOrNull { it.id == id }?.let { it.x = p.x.coerceIn(it.r, max(it.r, w - it.r)); it.y = p.y.coerceIn(it.r, max(it.r, h - it.r)); it.vx = v.x; it.vy = v.y }; wake() }
    fun each(f: (id: String, x: Float, y: Float, r: Float, angle: Float) -> Unit) = bodies.forEach { f(it.id, it.x, it.y, it.r, it.angle) }
}

/** The shape scaled to fit a circle of radius 1 around its middle, whichever way it is turned. */
private fun rounded(p: RoundedPolygon): Path {
    val b = p.calculateMaxBounds(); val r = max(b[2] - b[0], b[3] - b[1]) / 2
    return p.toPath().apply { transform(android.graphics.Matrix().apply { setTranslate(-p.centerX, -p.centerY); postScale(1 / r, 1 / r) }) }.asComposePath()
}

/**
 * «Купка»: the wallet drawn as a pile of shapes, each sized by its share of the total. It leans with the phone,
 * a finger can push it, and a tap opens the asset.
 */
@Composable
fun Stash(items: List<Nugget>, state: StashState, onTap: (String) -> Unit, label: String, modifier: Modifier = Modifier, tilt: Boolean = true, faded: Boolean = false, height: Dp = 228.dp) {
    val ctx = LocalContext.current; val density = LocalDensity.current; val unit = density.density
    val still = remember { runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val round = with(density) { 40.dp.toPx() }
    val c = MaterialTheme.colorScheme

    LaunchedEffect(items, box) {
        with(density) { state.fit(items, box.width.toFloat(), box.height.toFloat(), round, 19.dp.toPx(), 66.dp.toPx(), if (faded) .34f else .56f) }
        if (still && box != IntSize.Zero) state.settle(unit)
    }
    LaunchedEffect(state.awake) { if (!still) { var last = 0L; while (state.awake) withFrameNanos { t -> if (last != 0L) state.step(((t - last) / 1e9f).coerceIn(.001f, .033f), unit); last = t } } }

    DisposableEffect(tilt, still) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager; val s = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val l = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(e: SensorEvent) {
                // Lying flat has no direction to fall, so the pile keeps a gentle pull downwards.
                val x = -e.values[0] / 9.81f; val y = max(e.values[1] / 9.81f, if (e.values[1] < -3) -1f else .22f)
                if (hypot(x - state.gx, y - state.gy) > .07f) { state.gx = x; state.gy = y; state.wake() }
            }
        }
        if (tilt && !still && s != null) sm.registerListener(l, s, SensorManager.SENSOR_DELAY_GAME) else { state.gx = 0f; state.gy = 1f }
        onDispose { sm?.unregisterListener(l) }
    }

    val pics = items.associate { n -> n.id to key(n.id) { n.logo?.let { rememberAsyncImagePainter(remember(it) { ImageRequest.Builder(ctx).data(it).size(256).build() }) } } }
    val shapes = remember(items.map { it.id }) { items.mapIndexed { i, n -> n.id to rounded(marks[(n.id.hashCode() and 0x7fffffff) % marks.size]) }.toMap() }
    val byId = items.associateBy { it.id }
    val tones = listOf(c.primary, c.secondary, c.tertiary)

    Canvas(
        modifier.fillMaxWidth().height(height).onSizeChanged { box = it }.clip(RoundedCornerShape(40.dp)).background(if (faded) c.surfaceContainerHighest else c.primaryContainer).semantics { contentDescription = label }
            .pointerInput(items) {
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false); val id = state.hit(d.position) ?: return@awaitEachGesture
                    var last = d.position; var time = d.uptimeMillis; var v = Offset.Zero; var moved = false
                    while (true) {
                        val e = awaitPointerEvent(); val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                        if (!ch.pressed) { if (!moved) onTap(id); break }
                        val total = ch.position - d.position
                        if (!moved) { if (abs(total.y) > viewConfiguration.touchSlop && abs(total.y) > abs(total.x) * 1.4f) break; if (total.getDistance() > viewConfiguration.touchSlop) moved = true }
                        if (moved) { val dt = max(ch.uptimeMillis - time, 1L) / 1000f; v = v * .5f + (ch.position - last) / dt * .5f; val cap = 2400 * unit; val k = min(1f, cap / max(v.getDistance(), 1f)); state.drag(id, ch.position, v * k); ch.consume() }
                        last = ch.position; time = ch.uptimeMillis
                    }
                }
            },
    ) {
        state.frame
        state.each { id, x, y, r, angle ->
            val n = byId[id] ?: return@each; val path = shapes[id] ?: return@each
            val tone = tones[(id.hashCode() and 0x7fffffff) % 3]
            translate(x, y) { rotate(angle, Offset.Zero) { scale(r, r, Offset.Zero) { drawPath(path, if (faded) c.surfaceContainerLow else tone) } } }
            val s = r * 1.16f; val p: Painter? = pics[id]
            translate(x - s / 2, y - s / 2) {
                clipPath(Path().apply { addOval(androidx.compose.ui.geometry.Rect(0f, 0f, s, s)) }) { drawRect(n.color, size = Size(s, s), alpha = if (faded) .35f else 1f); if (p != null) with(p) { draw(Size(s, s), if (faded) .5f else 1f) } }
            }
        }
    }
}
