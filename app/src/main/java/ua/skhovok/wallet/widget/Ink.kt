package ua.skhovok.wallet.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.material3.MaterialShapes
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.*
import ua.skhovok.wallet.data.CardCode
import ua.skhovok.wallet.data.CardLook
import ua.skhovok.wallet.ui.components.qr
import ua.skhovok.wallet.ui.screens.figures
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin

/** A home screen shows neither the app's typeface nor its shapes by itself, so those arrive as pictures: white ones, which take their color from the theme there. */
internal object Ink {
    private fun density(c: Context) = Density(c.resources.displayMetrics.density)
    private fun draw(d: Density, w: Float, h: Float, block: DrawScope.() -> Unit): Bitmap {
        val b = Bitmap.createBitmap(ceil(w).toInt().coerceAtLeast(1), ceil(h).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888); CanvasDrawScope().draw(d, LayoutDirection.Ltr, Canvas(b.asImageBitmap()), Size(w, h), block); return b
    }

    /** One line that shrinks until it fits. */
    fun text(c: Context, t: String, style: TextStyle, max: Dp): Bitmap {
        val d = density(c); val pen = TextMeasurer(createFontFamilyResolver(c), d, LayoutDirection.Ltr, 0); var size = style.fontSize.value; val room = max.value * d.density
        fun lay() = pen.measure(t, style.copy(color = Color.White, fontSize = size.sp, lineHeight = (size * 1.14f).sp), softWrap = false, maxLines = 1)
        var l = lay(); while (l.size.width > room && size > 11) { size -= 1; l = lay() }
        return draw(d, minOf(l.size.width.toFloat(), room), l.size.height.toFloat()) { drawText(l) }
    }

    /** The goal's progress. The travelled part is a wave, as in the app; the rest is a plain line, drawn apart to have its own color. */
    fun wave(c: Context, width: Dp, share: Float, done: Boolean): Bitmap { val d = density(c); val w = width.value * d.density; val h = 14 * d.density
        return draw(d, w, h) { val s = 5.dp.toPx(); val end = s / 2 + (w - s) * share; val step = 26.dp.toPx(); val gap = 9.dp.toPx()
            if (!done) { if (end + gap < w - s / 2) drawLine(Color.White.copy(alpha = .28f), Offset(if (share <= 0f) s / 2 else end + gap, h / 2), Offset(w - s / 2, h / 2), s, StrokeCap.Round) }
            else if (share > 0f) { val p = Path(); var x = s / 2; p.moveTo(x, h / 2); while (x < end) { x = minOf(end, x + 2); p.lineTo(x, h / 2 + sin((x - s / 2) / step * 2 * PI).toFloat() * 3.4f.dp.toPx()) }; drawPath(p, Color.White, style = Stroke(s, cap = StrokeCap.Round, join = StrokeJoin.Round)) } } }

    fun spark(c: Context, l: List<Float>, width: Dp, height: Dp): Bitmap { val d = density(c); val w = width.value * d.density; val h = height.value * d.density
        return draw(d, w, h) { val s = 2.dp.toPx(); val lo = l.min(); val span = (l.max() - lo).takeIf { it > 0 } ?: 1f
            drawPath(Path().apply { l.forEachIndexed { i, v -> val x = s + (w - 2 * s) * i / (l.size - 1); val y = h - s - (h - 2 * s) * (v - lo) / span; if (i == 0) moveTo(x, y) else lineTo(x, y) } }, Color.White, style = Stroke(s, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }

    fun badge(c: Context, sun: Boolean, side: Dp): Bitmap { val d = density(c); val w = side.value * d.density
        return draw(d, w, w) { val p = figures(if (sun) MaterialShapes.Sunny else MaterialShapes.Cookie7Sided); val b = p.getBounds(); p.transform(Matrix().apply { scale(w / b.width, w / b.height); translate(-b.left, -b.top) }); drawPath(p, Color.White) } }

    /** The visiting card's code on white paper at [at] of a clear picture. No logo in the middle: the code is small here and every dot counts. */
    fun code(c: Context, look: CardLook, address: String, size: DpSize, at: DpRect): Bitmap { val d = density(c)
        return draw(d, size.width.value * d.density, size.height.value * d.density) { val side = at.width.toPx(); val from = Offset(at.left.toPx(), at.top.toPx()); val edge = side * .075f
            drawRoundRect(Color.White, from, Size(side, side), CornerRadius(minOf(20.dp.toPx(), side * .14f))); translate(from.x + edge, from.y + edge) { qr(CardCode.matrix(look, address), side - 2 * edge, hole = false) } } }
}
