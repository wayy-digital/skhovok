package ua.skhovok.wallet.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

private fun line(v: List<Float>, w: Float, top: Float, bottom: Float): Path {
    val lo = v.min(); val span = (v.max() - lo).takeIf { it > 0 } ?: 1f
    fun x(i: Int): Float = w * i / (v.size - 1)
    fun y(i: Int): Float = bottom - (v[i] - lo) / span * (bottom - top)
    return Path().apply { moveTo(x(0), y(0)); for (i in 1 until v.size) { val mx = (x(i - 1) + x(i)) / 2; cubicTo(mx, y(i - 1), mx, y(i), x(i), y(i)) } }
}

@Composable
fun Sparkline(v: List<Float>, color: Color, modifier: Modifier = Modifier) = Spacer(modifier.drawWithCache {
    val p = if (v.size > 1) line(v, size.width, 2.dp.toPx(), size.height - 2.dp.toPx()) else null; val pen = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round); onDrawBehind { if (p != null) drawPath(p, color, style = pen) } })

/** A price line that can be scrubbed with a finger. [onPick] gets the touched point, or null when the finger lifts. */
@Composable
fun PriceChart(points: List<Pair<Long, Double>>, color: Color, label: String, onPick: (Pair<Long, Double>?) -> Unit, modifier: Modifier = Modifier) {
    val v = remember(points) { points.map { it.second.toFloat() } }; val grow = remember(points) { Animatable(0f) }; val haptic = LocalHapticFeedback.current
    var at by remember(points) { mutableIntStateOf(-1) }; val pick by rememberUpdatedState(onPick)
    val spec = MaterialTheme.motionScheme.slowEffectsSpec<Float>(); LaunchedEffect(points) { grow.animateTo(1f, tween(650, easing = FastOutSlowInEasing)) }
    val dot = MaterialTheme.colorScheme.surfaceBright; val guide = MaterialTheme.colorScheme.outlineVariant
    // The line is drawn again for every step of the finger, but worked out only once.
    val kept = remember(v) { arrayOfNulls<Any>(3) }
    val fill by animateFloatAsState(if (at >= 0) .22f else .14f, spec, label = "fill")
    Canvas(modifier.fillMaxWidth().semantics { contentDescription = label }.pointerInput(points) {
        fun set(x: Float) { val i = (x / size.width * (v.size - 1)).toInt().coerceIn(0, v.lastIndex); if (i != at) { if (at >= 0 && i % 3 == 0) haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick); at = i; pick(points[i]) } }
        awaitEachGesture {
            val d = awaitFirstDown(); val s = awaitHorizontalTouchSlopOrCancellation(d.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate); set(s.position.x); horizontalDrag(s.id) { set(it.position.x); it.consume() }; at = -1; pick(null)
        }
    }) {
        if (v.size < 2) return@Canvas
        val top = 14.dp.toPx(); val bottom = size.height - 10.dp.toPx(); if (kept[0] != size) { val l = line(v, size.width, top, bottom); kept[1] = l; kept[2] = Path().apply { addPath(l); lineTo(size.width, size.height); lineTo(0f, size.height); close() }; kept[0] = size }; val p = kept[1] as Path; val under = kept[2] as Path
        clipRect(right = size.width * grow.value) {
            drawPath(under, color, alpha = fill)
            drawPath(p, color, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (at >= 0) {
            val lo = v.min(); val span = (v.max() - lo).takeIf { it > 0 } ?: 1f; val x = size.width * at / (v.size - 1); val y = bottom - (v[at] - lo) / span * (bottom - top)
            drawLine(guide, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx()); drawCircle(color, 9.dp.toPx(), Offset(x, y)); drawCircle(dot, 4.dp.toPx(), Offset(x, y))
        }
    }
}

/** QR code with soft dots. The middle stays free for a logo, which the high error correction allows. */
@Composable
fun Qr(text: String, modifier: Modifier = Modifier, label: String, hole: Boolean = true, look: ua.skhovok.wallet.data.CardLook? = null, wish: ua.skhovok.wallet.data.Wish? = null) {
    val m = remember(text, look, wish) { if (look == null) qrMatrix(text) else ua.skhovok.wallet.data.CardCode.matrix(look, text, wish) }
    Canvas(modifier.clip(RoundedCornerShape(32.dp)).background(Color.White).padding(22.dp).aspectRatio(1f).semantics { contentDescription = label }) { qr(m, size.width, hole) }
}
fun qrMatrix(text: String): com.google.zxing.qrcode.encoder.ByteMatrix = Encoder.encode(text, ErrorCorrectionLevel.H, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
fun androidx.compose.ui.graphics.drawscope.DrawScope.qr(m: com.google.zxing.qrcode.encoder.ByteMatrix, side: Float, hole: Boolean = true) {
    val ink = Color(0xFF1A1C12); val n = m.width; val s = side / n
    fun eye(x: Int, y: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
    val h = if (hole) (n * .22f / 2) else 0f; val mid = (n - 1) / 2f
    for (y in 0 until n) for (x in 0 until n) if (m.get(x, y).toInt() == 1 && !eye(x, y) && !(hole && kotlin.math.abs(x - mid) <= h && kotlin.math.abs(y - mid) <= h)) drawCircle(ink, s * .47f, Offset((x + .5f) * s, (y + .5f) * s))
    for ((ex, ey) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
        drawRoundRect(ink, Offset((ex + .5f) * s, (ey + .5f) * s), Size(6 * s, 6 * s), CornerRadius(2.1f * s), style = Stroke(s)); drawRoundRect(ink, Offset((ex + 2) * s, (ey + 2) * s), Size(3 * s, 3 * s), CornerRadius(1.1f * s))
    }
}
