package ua.skhovok.wallet.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The wallet at the door. A coin drops in and the clasp shuts; while the PIN is being checked it stands ajar. */
class Door {
    val lid = Animatable(0f); val coin = Animatable(0f); val squash = Animatable(0f); /** From the middle of the screen, where Android has left the logo, to its place over the PIN. */ val rise = Animatable(0f)
    /** The PIN is being looked at. */ var asking by mutableStateOf(false)

    private suspend fun shut() { lid.animateTo(0f, tween(150, easing = FastOutLinearInEasing)); squash.animateTo(1f, tween(60)); squash.animateTo(0f, spring(.42f, 520f)) }
    /** [far]: the app has just been started. Otherwise the logo is already in its place. */
    suspend fun greet(far: Boolean) = coroutineScope { if (!far) rise.snapTo(1f)
        launch { lid.animateTo(1f, tween(240, easing = FastOutSlowInEasing)); delay(190); shut() }
        launch { delay(90); coin.animateTo(1f, tween(360, easing = FastOutLinearInEasing)); coin.snapTo(0f) }
        if (far) launch { delay(540); rise.animateTo(1f, tween(380, easing = FastOutSlowInEasing)) } }
    suspend fun wait(on: Boolean) { if (on) lid.animateTo(.55f, tween(180, easing = FastOutSlowInEasing)) else if (lid.value > 0f && !lid.isRunning) shut() }

    companion object { /** Set when Android has just shown its own page with the logo. */ var fresh = false }
}

/** What the wallet is made of: the lining, the inner pocket, the front with its button, and the clasp. */
class Hide(val back: Color, val mid: Color, val front: Color, val clasp: Color, val dot: Color = front) { companion object { /** The colours of the app's icon. */ val LIME = Hide(Color(0xFFF0FFB8), Color(0xFFB6F13C), Color(0xFF14170E), Color(0xFFB6F13C)) } }

// The same sheets as in tools/icons.py, on a square of 512.
private const val SIDE = 512f
private fun sheet(l: Float, r: Float) = Path().apply { val c = 92f; val m = (r - l) / (SIDE - 2 * c); moveTo(0f, l + c); cubicTo(0f, l + c * .45f, c * .45f, l - m * c * .55f, c, l); lineTo(SIDE - c, r); cubicTo(SIDE - c * .45f, r + m * c * .55f, SIDE, r + c * .45f, SIDE, r + c); lineTo(SIDE, 700f); lineTo(0f, 700f); close() }
private val POCKET = sheet(118f, 74f); private val FRONT = sheet(232f, 188f)

/** Draws the wallet in a square with the corner at [at] and the side [side]. [lid]: how far it is open. [coin]: a coin on its way in, from 0 to 1. */
fun DrawScope.purse(h: Hide, at: Offset, side: Float, lid: Float = 0f, coin: Float = 0f, gold: Color = Color(0xFFF2B632), round: Float = 150f) = translate(at.x, at.y) { scale(side / SIDE, side / SIDE, Offset.Zero) {
    val body = Path().apply { addRoundRect(RoundRect(0f, 0f, SIDE, SIDE, CornerRadius(round))) }
    clipPath(body) { drawRect(h.back, size = Size(SIDE, SIDE)); drawPath(POCKET, h.mid) }
    // The front hides the coin as it falls in.
    if (coin > 0f && coin < 1f) { val c = Offset(232f, -300f + 690f * coin); val a = (coin * 6).coerceAtMost(1f); drawCircle(gold, 92f, c, alpha = a); drawCircle(Color.White, 58f, c, alpha = a * .45f, style = androidx.compose.ui.graphics.drawscope.Stroke(13f)) }
    clipPath(body) { translate(0f, 62f * lid) { drawPath(FRONT, h.front); translate(236f * lid, 0f) { drawRoundRect(h.clasp, Offset(300f, 282f), Size(400f, 124f), CornerRadius(62f)); drawCircle(h.dot, 25f, Offset(366f, 344f)) } } }
} }

/** Drawn on the same 108 by 108 field as the icon that Android shows at the start, so that the one turns into the other unnoticed. */
@Composable
fun Purse(d: Door, h: Hide, modifier: Modifier = Modifier) = Canvas(modifier) { val u = size.width / 108f; val q = d.squash.value
    scale(1f + .05f * q, 1f - .06f * q, Offset(54f * u, 81f * u)) { purse(h, Offset(27f * u, 27f * u), 54f * u, d.lid.value, d.coin.value) } }
