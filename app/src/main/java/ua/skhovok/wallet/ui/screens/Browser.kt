package ua.skhovok.wallet.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.view.ViewGroup
import android.webkit.WebChromeClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

/** The open page over everything else. It stays composed while the app is locked, because an answer from the gallery may come at that time. */
@Composable
fun BrowserHost(locked: Boolean) {
    val ctx = LocalContext.current; var shot by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> val own = shot; shot = null
        Browser.file?.answer(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data) ?: r.data?.clipData?.let { c -> Array(c.itemCount) { c.getItemAt(it).uri } } ?: own?.takeIf { r.resultCode == Activity.RESULT_OK }?.let { arrayOf(it) }) }
    var grant by remember { mutableStateOf<Browser.CameraAsk?>(null) }; var chosen by remember { mutableStateOf<Browser.FileAsk?>(null) }
    fun choose(f: Browser.FileAsk) { runCatching {
        val may = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED; val pictures = f.params.acceptTypes.all { it.isBlank() || it.startsWith("image") || it.startsWith(".") || it == "*/*" }
        // A fresh photo goes to the app's own cache and from there to the site.
        val camera = if (may && pictures) { val dir = java.io.File(ctx.cacheDir, "card").apply { mkdirs() }; val u = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".share", java.io.File(dir, "photo.jpg").apply { delete(); createNewFile() }); shot = u
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION).also { it.clipData = android.content.ClipData.newRawUri("", u) } } else null
        val list = f.params.createIntent().apply { if (f.params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true) }
        pick.launch(if (camera != null && f.params.isCaptureEnabled) camera else Intent.createChooser(list, null).apply { if (camera != null) putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(camera)) })
    }.onFailure { f.answer(null) } }
    val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> grant?.answer(ok); grant = null; chosen?.let { choose(it) }; chosen = null }
    LaunchedEffect(Browser.file) { val f = Browser.file ?: return@LaunchedEffect
        if (f.params.isCaptureEnabled && ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { chosen = f; permit.launch(Manifest.permission.CAMERA) } else choose(f) }

    // The last page is remembered so that it goes away as it was.
    var last by remember { mutableStateOf<Browser.Page?>(null) }; val top = Browser.top; if (top != null) last = top
    val grown = remember { Animatable(0f) }; val out = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val now = when { locked || top == null -> 0; Browser.open -> 2; else -> 1 }
    LaunchedEffect(now, locked) { when {
        locked -> { grown.snapTo(0f); out.snapTo(0f) }
        now == 2 -> { grown.animateTo(1f, tween(460, easing = FastOutSlowInEasing)); out.snapTo(0f) }
        else -> { if (grown.value > 0f) { grown.animateTo(0f, tween(380, easing = FastOutSlowInEasing)); out.snapTo(1f) }; out.animateTo(now.toFloat(), tween(if (now == 1) 620 else 320, easing = FastOutSlowInEasing)) }
    } }
    BoxWithConstraints(Modifier.fillMaxSize()) { val d = LocalDensity.current; val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
        val wide = with(d) { 52.dp.toPx() }; val high = with(d) { 40.dp.toPx() }; val rest = with(d) { 8.dp.toPx() }; val gone = with(d) { 14.dp.toPx() }
        val held = remember { Animatable(0f) }; val pull = remember { Animatable(0f) }; val tint = MaterialTheme.colorScheme.outlineVariant; val page = last
        val moving by remember { derivedStateOf { grown.value > 0f } }; val seen by remember { derivedStateOf { out.value > 0f } }
        if (!moving && seen && page != null) {
            /** From the drop's right side to the edge of the screen; below zero it is still inside the edge. */
            fun gap() = rest - (1f - out.value) * (wide + rest + 4f) - pull.value
            Box(Modifier.fillMaxSize().drawBehind { drop(Browser.spot * h, gap(), wide, high, rest, held.value, tint) })
            val close = { scope.launch { launch { pull.animateTo(0f, tween(320)) }; Browser.close() }; Unit }; val back = tr("Повернутися на сторінку", "Back to the page") + ". " + page.name; val shut = tr("Закрити сторінку", "Close the page")
            val haptic = LocalHapticFeedback.current
            // The place that feels the finger stands still while the drop is dragged: if it went along, the finger would seem to stop.
            var base by remember { mutableFloatStateOf(Browser.spot) }
            Box(Modifier.offset { val s = 64.dp.toPx(); androidx.compose.ui.unit.IntOffset((w - rest - wide / 2 - s / 2).toInt(), (base * h - s / 2).toInt()) }.size(64.dp).systemGestureExclusion()
                .semantics { role = Role.Button; contentDescription = back; onClick(back) { Browser.unfold(); true }; customActions = listOf(CustomAccessibilityAction(shut) { close(); true }) }
                .pointerInput(w, h) { awaitEachGesture { val first = awaitFirstDown(); first.consume(); var x = 0f; var y = 0f; var far = false; val speed = VelocityTracker(); speed.addPosition(first.uptimeMillis, first.position); scope.launch { held.animateTo(1f, tween(180)) }
                    while (true) { val e = awaitPointerEvent(); val c = e.changes.firstOrNull { it.id == first.id } ?: break; if (!c.pressed) { c.consume(); break }; val m = c.positionChange(); x += m.x; y += m.y; speed.addPosition(c.uptimeMillis, androidx.compose.ui.geometry.Offset(x, y)); c.consume()
                        if (!far && x * x + y * y > viewConfiguration.touchSlop * viewConfiguration.touchSlop) far = true
                        // The finger has only a little way to the edge, so the drop runs ahead of it there. The other way it only stretches; up and down it goes freely.
                        if (far) { val to = if (x > 0) x * 1.7f else x * .35f; scope.launch { pull.snapTo(to) }; Browser.spot = (Browser.spot + m.y / h).coerceIn(.09f, .82f) } }
                    scope.launch { held.animateTo(0f, tween(260)) }; base = Browser.spot
                    val fast = speed.calculateVelocity().x
                    if (!far) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); Browser.unfold(); scope.launch { pull.snapTo(0f) } }
                    else if (x > gone || x > rest * .6f && fast > 500f) { haptic.performHapticFeedback(HapticFeedbackType.GestureEnd); close() } else scope.launch { pull.animateTo(0f, tween(260, easing = FastOutSlowInEasing)) }
                } }, Alignment.Center) { val k = { 1f + .12f * held.value }
                Box(Modifier.graphicsLayer { scaleX = k(); scaleY = k(); alpha = out.value; translationX = rest - gap(); translationY = (Browser.spot - base) * h }, Alignment.Center) { val i = page.icon
                    if (page.progress < 100) CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.5.dp, trackColor = Color.White.copy(alpha = .2f)) else if (i != null) Image(i.asImageBitmap(), null, Modifier.size(24.dp).clip(CircleShape)) else HIcon(R.drawable.h_globe_alt, tint = Color.White) }
            }
        }
        if (moving && page != null) {
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = .45f * grown.value) })
            // The drop grows until it is the whole screen: black first, and the page shows through as it opens up.
            Box(Modifier.fillMaxSize().graphicsLayer { val q = grown.value; clip = q < 1f; shape = Grown(q, w - rest - wide, Browser.spot * h - high / 2, wide, high) }.drawWithContent { drawContent(); val q = grown.value; if (q < 1f) drawRect(Color.Black, alpha = (1.25f - q * 1.8f).coerceIn(0f, 1f)) }) { Window(page) { grown.value } }
        }
    }
    if (Browser.open && !locked) BackHandler { Browser.back() }
    val a = Browser.ask; if (a != null && Browser.open && !locked) AlertDialog({ a.answer(false) }, { Button({ if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) a.answer(true) else { grant = a; permit.launch(Manifest.permission.CAMERA) } }) { Text(tr("Дозволити", "Allow")) } }, dismissButton = { TextButton({ a.answer(false) }) { Text(tr("Ні", "No")) } },
        icon = { HIcon(R.drawable.h_camera) }, title = { Text(tr("Дати сайту камеру?", "Let the site use the camera?")) }, text = { Text(tr("{0} хоче знімати камерою. Зазвичай це потрібно, щоб підтвердити особу.", "{0} wants to use the camera. It is usually needed to confirm your identity.", a.host)) })
}

/** The window of the page between the drop (0) and the whole screen (1). */
private class Grown(private val q: Float, private val x: Float, private val y: Float, private val w: Float, private val h: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline { fun mix(a: Float, b: Float) = a + (b - a) * q
        val r = with(density) { mix(h / 2, 28.dp.toPx()) * (1f - q * q * q * q * q * q) }; val b = Rect(mix(x, 0f), mix(y, 0f), mix(x + w, size.width), mix(y + h, size.height)); return Outline.Rounded(RoundRect(b, CornerRadius(minOf(r, b.width / 2, b.height / 2)))) }
}

/**
 * A black drop beside the right edge of the screen. The edge itself is black glass, so when the drop is near, the edge swells towards it,
 * a neck joins the two, thins out and lets go.
 */
private fun DrawScope.drop(y: Float, gap: Float, w: Float, h: Float, rest: Float, held: Float, line: Color) { val edge = size.width
    val near = ((rest - gap) / (w + rest)).coerceIn(0f, 1f); val swell = maxOf(4f * near * (1f - near), held * .75f * (1f - near)); val k = 1f + .12f * held
    if (swell > .01f) { val a = 11.dp.toPx() * swell; val b = h * (.95f + .35f * swell)
        drawPath(Path().apply { moveTo(edge, y - b); cubicTo(edge, y - b * .45f, edge - a, y - b * .5f, edge - a, y); cubicTo(edge - a, y + b * .5f, edge, y + b * .45f, edge, y + b); close() }, Color.Black) }
    val right = edge - gap; val left = right - w; val tall = h * k; val broad = w * k; val mid = (left + right) / 2
    if (gap < rest * .92f && gap > -w) { val t = tall * .42f * (1f - (gap / rest).coerceIn(0f, 1f)); val f = tall * .5f; val x = right - tall * .3f
        if (t > 1f) drawPath(Path().apply { moveTo(edge + 1f, y - f); quadraticTo(edge - gap.coerceAtLeast(0f) * .5f, y - t, x, y - t); lineTo(x, y + t); quadraticTo(edge - gap.coerceAtLeast(0f) * .5f, y + t, edge + 1f, y + f); close() }, Color.Black) }
    val at = Offset(mid - broad / 2, y - tall / 2); val s = Size(broad, tall); drawRoundRect(Color.Black, at, s, CornerRadius(tall / 2)); drawRoundRect(line, at, s, CornerRadius(tall / 2), Stroke(1.dp.toPx()), alpha = .55f * (1f - near)) }

@Composable
private fun Window(p: Browser.Page, grown: () -> Float) { val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; val pull = remember { Animatable(0f) }; val scope = rememberCoroutineScope(); val far = with(androidx.compose.ui.platform.LocalDensity.current) { 96.dp.toPx() }; val back = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    Surface(Modifier.fillMaxSize().graphicsLayer { translationY = pull.value * grown() }, color = c.surfaceContainer) { Column {
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().draggable(rememberDraggableState { d -> scope.launch { pull.snapTo((pull.value + d).coerceAtLeast(0f)) } }, Orientation.Vertical, onDragStopped = { v -> if (pull.value > far || v > 2500) Browser.fold() else pull.animateTo(0f, back) }).statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            FilledTonalIconButton({ Browser.fold() }, IconButtonDefaults.shapes()) { HIcon(R.drawable.h_chevron_down, tr("Згорнути", "Minimize")) }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // The end of a long address says whose it is, so the beginning is what gets cut.
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { HIcon(R.drawable.h_lock_closed, size = 12.dp, tint = c.onSurfaceVariant); Text(p.host, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis) }
            }
            Box { IconButton({ menu = true }, IconButtonDefaults.shapes()) { HIcon(R.drawable.h_ellipsis_vertical, tr("Ще", "More")) }
                DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.large) {
                    DropdownMenuItem({ Text(tr("Оновити", "Refresh")) }, { menu = false; Browser.reload() }, leadingIcon = { HIcon(R.drawable.h_arrow_path) })
                    DropdownMenuItem({ Text(tr("Копіювати посилання", "Copy the link")) }, { menu = false; copy(ctx, p.url) }, leadingIcon = { HIcon(R.drawable.h_link) })
                    DropdownMenuItem({ Text(tr("Відкрити в іншому браузері", "Open in another browser")) }, { menu = false; outside(ctx, p.url) }, leadingIcon = { HIcon(R.drawable.h_arrow_top_right_on_square) })
                } }
            IconButton({ Browser.close() }, IconButtonDefaults.shapes()) { HIcon(R.drawable.h_x_mark, tr("Закрити", "Close")) }
        }
        Box(Modifier.fillMaxWidth().height(4.dp)) { if (p.progress < 100) LinearProgressIndicator({ p.progress / 100f }, Modifier.fillMaxWidth()) }
        Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(c.surfaceBright)) {
            // The view is the page itself: it is only taken from one place to another and never made anew.
            key(p) { AndroidView({ (p.view.parent as? ViewGroup)?.removeView(p.view); p.view }, Modifier.fillMaxSize()) }
            if (p.failed) Column(Modifier.fillMaxSize().background(c.surfaceContainer), Arrangement.Center, Alignment.CenterHorizontally) { Empty(R.drawable.h_signal_slash, tr("Сторінка не відкрилась", "The page did not open"), tr("Перевір інтернет і спробуй ще раз.", "Check the internet and try again."), action = tr("Спробувати ще", "Try again")) { Browser.reload() }
                // Whatever is wrong here, the page must not become a dead end.
                TextButton({ outside(ctx, p.url) }) { Text(tr("Відкрити в іншому браузері", "Open in another browser")) } }
        }
    } }
}
