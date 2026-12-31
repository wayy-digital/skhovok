package ua.skhovok.wallet.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Addresses
import ua.skhovok.wallet.core.PaymentLink
import ua.skhovok.wallet.data.CardCode
import ua.skhovok.wallet.data.Code
import ua.skhovok.wallet.data.WalletConnect
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.util.concurrent.Executors

internal fun read(src: LuminanceSource): Code? {
    val hints = mapOf(DecodeHintType.TRY_HARDER to true)
    for (s in listOf(src, src.invert())) runCatching { return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(s)), hints).let { CardCode.open(it.text) ?: Code(it.text, CardCode.find(it.text, it.rawBytes)) } }
    return null
}

/** What lies over the camera is white on dark glass; without the camera it takes the colours of the app. */
private class Glass(val ground: Color, val ink: Color, val bright: Color, val onBright: Color)
@Composable private fun glass(camera: Boolean) = with(MaterialTheme.colorScheme) { if (camera) Glass(Color(0x99101214), Color.White, Color.White, Color(0xFF101214)) else Glass(surfaceContainerHighest, onSurface, onSurface, surfaceContainerHighest) }

/** The two halves of this screen, reading a code and showing one's own. A bright plate glides between them, the way the tabs do. */
@Composable
private fun Halves(mine: Boolean, g: Glass, modifier: Modifier = Modifier, onPick: (Boolean) -> Unit) {
    val at by animateFloatAsState(if (mine) 1f else 0f, tween(320, easing = FastOutSlowInEasing), label = "half")
    BoxWithConstraints(modifier.widthIn(max = 420.dp).fillMaxWidth().clip(CircleShape).background(g.ground).padding(6.dp)) { val half = maxWidth / 2
        Box(Modifier.graphicsLayer { translationX = at * half.toPx() }.size(half, 56.dp).clip(CircleShape).background(g.bright))
        Row(Modifier.selectableGroup()) { for ((own, icon, label) in listOf(Triple(false, R.drawable.h_viewfinder_circle, tr("Сканувати", "Scan")), Triple(true, R.drawable.h_qr_code, tr("Мій QR-код", "My QR code")))) {
            val near = if (own) at else 1f - at; val ink = lerp(g.ink, g.onBright, near)
            Row(Modifier.width(half).height(56.dp).press(.95f).clip(CircleShape).selectable(mine == own, role = Role.Tab) { onPick(own) }.padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                HIcon(icon, size = 20.dp, tint = ink); FitText(label, MaterialTheme.typography.titleSmall, Modifier.weight(1f, false), ink) }
        } }
    }
}

/** A round button with its name under it. */
@Composable
private fun Tool(icon: Int, label: String, g: Glass, on: Boolean? = null, onClick: () -> Unit) { val ground by animateColorAsState(if (on == true) g.bright else g.ground, tween(220), label = "tool")
    Column(Modifier.width(92.dp).press(.92f).clip(RoundedCornerShape(24.dp)).then(if (on == null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.toggleable(on, role = Role.Switch) { onClick() }).padding(vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(60.dp).clip(CircleShape).background(ground), Alignment.Center) { HIcon(icon, size = 26.dp, tint = if (on == true) g.onBright else g.ink) }
        FitText(label, MaterialTheme.typography.labelLarge, color = g.ink) }
}

@Composable
fun ScanScreen(forSend: Boolean, own: Boolean = false) {
    var mine by rememberSaveable { mutableStateOf(own) }; val haptic = LocalHapticFeedback.current; val nav = LocalNav.current; val ctx = LocalContext.current
    var ok by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    Box(Modifier.fillMaxSize().background(if (ok && !mine) Color.Black else MaterialTheme.colorScheme.surfaceContainer)) {
        AnimatedContent(mine, transitionSpec = { fadeIn(tween(240, 60)) togetherWith fadeOut(tween(160)) }, label = "scan") { m ->
            if (m) MyCode({ nav.back() }, Modifier.fillMaxSize(), below = 112.dp) else Scanner(forSend, ok, { ok = it }) }
        // One switch for both halves: it stays where it is while everything around it changes.
        if (!forSend) Box(Modifier.align(Alignment.BottomCenter).then(if (mine) Modifier.background(Brush.verticalGradient(0f to Color.Transparent, .4f to MaterialTheme.colorScheme.surfaceContainer)) else Modifier).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 16.dp), Alignment.Center) {
            Halves(mine, glass(ok && !mine)) { if (it != mine) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); mine = it } } }
    }
}

@Composable
private fun Scanner(forSend: Boolean, ok: Boolean, onOk: (Boolean) -> Unit) {
    val repo = LocalRepo.current; val ctx = LocalContext.current; val nav = LocalNav.current; val s by appState(); val haptic = LocalHapticFeedback.current; val owner = LocalLifecycleOwner.current; val scope = rememberWork(); val g = glass(ok)
    var done by remember { mutableStateOf(false) }; var msg by remember { mutableStateOf<String?>(null) }; var camera by remember { mutableStateOf<Camera?>(null) }; var torch by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onOk(it) }
    LaunchedEffect(Unit) { if (!ok) runCatching { ask.launch(Manifest.permission.CAMERA) } }
    // A complaint about a code goes away by itself, so that the next one starts clean.
    LaunchedEffect(msg) { if (msg != null) { delay(4500); msg = null } }
    fun found(x: Code) {
        if (done) return; val t = x.text
        // The frame closes on the code for a moment, and then the screen moves on.
        fun go(then: () -> Unit) { done = true; haptic.performHapticFeedback(HapticFeedbackType.Confirm); scope.launch { delay(if (ok) 260 else 0); then() } }
        if (forSend) { go { Scanned.text = if (x.all.size > 1) x.all.joinToString("~") else t; nav.back() }; return }
        WalletConnect.link(t)?.takeIf { it.isNotEmpty() }?.let { go { nav.back(); repo.wc.pair(it) }; return }
        val l = PaymentLink.parse(t)
        when {
            x.wish != null -> go { nav.replace(ask(x)) }
            // A bare address is someone's card; a sum or a network makes it a request to pay.
            l?.family != null && l.amount == null && l.chainId == null && l.memo == null -> go { nav.replace(FriendPage(Addresses.normalize(l.family, l.address) ?: l.address, x.look, x.all)) }
            l != null -> go { val w = s.wallet!!; nav.replace(SendPage(s.netsFor(w).firstOrNull { it.family == l.family && (l.chainId == null || it.chainId == l.chainId) }?.native?.id?.takeIf { l.family != ua.skhovok.wallet.core.Family.EVM || l.chainId != null }, l.address, l.amount, memo = l.memo)) }
            t.startsWith("https://") || t.startsWith("http://") -> msg = tr("Це посилання на сайт, а не адреса гаманця.", "This is a link to a site, not a wallet address.")
            else -> msg = tr("У цьому коді немає адреси гаманця.", "There is no wallet address in this code.")
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) { val b = runCatching { ctx.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) } }.getOrNull(); val t = b?.let { val px = IntArray(it.width * it.height); it.getPixels(px, 0, it.width, 0, 0, it.width, it.height); read(RGBLuminanceSource(it.width, it.height, px)) }; if (t != null) found(t) else msg = tr("На зображенні немає QR-коду.", "No QR code in this picture.") } }
    Box(Modifier.fillMaxSize()) {
        if (ok) Lens({ camera = it }) { found(it) }
        val low = if (forSend) 24.dp else 124.dp
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(bottom = low), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { Box(Modifier.size(48.dp).press(.9f).clip(CircleShape).background(g.ground).clickable(role = Role.Button) { nav.back() }, Alignment.Center) { HIcon(R.drawable.h_x_mark, tr("Закрити", "Close"), tint = g.ink) } }
            if (ok) Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Frame(done, Modifier.weight(1f, false).widthIn(max = 340.dp).fillMaxWidth(.74f).aspectRatio(1f, true))
                AnimatedContent(msg, Modifier.graphicsLayer { alpha = if (done) 0f else 1f }.padding(horizontal = 24.dp), transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) }, label = "hint") { m ->
                    Row(Modifier.clip(RoundedCornerShape(24.dp)).background(if (m == null) g.ground else MaterialTheme.colorScheme.errorContainer).padding(horizontal = 18.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { val ink = if (m == null) g.ink else MaterialTheme.colorScheme.onErrorContainer
                        if (m != null) HIcon(R.drawable.h_exclamation_circle, size = 20.dp, tint = ink); Text(m ?: tr("Наведи камеру на QR-код", "Point the camera at a QR code"), color = ink, style = MaterialTheme.typography.bodyLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center) } }
            } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Empty(R.drawable.h_camera, tr("Потрібен доступ до камери", "Camera access needed"), tr("Або обери знімок екрана з QR-кодом із галереї.", "Or pick a screenshot with a QR code from the gallery."), action = tr("Дозволити камеру", "Allow camera")) { ask.launch(Manifest.permission.CAMERA) }; msg?.let { Note(it, Tone.WARN) } }
            Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp)) {
                Tool(R.drawable.h_photo, tr("Галерея", "Gallery"), g) { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { msg = tr("На телефоні немає галереї. Наведи камеру на код.", "There is no gallery on this phone. Point the camera at the code.") } }
                if (camera?.cameraInfo?.hasFlashUnit() == true) Tool(R.drawable.h_light_bulb, tr("Ліхтарик", "Flashlight"), g, torch) { torch = !torch; haptic.performHapticFeedback(if (torch) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff); camera?.cameraControl?.enableTorch(torch) }
                Tool(R.drawable.h_clipboard, tr("Вставити", "Paste"), g) { val t = paste(ctx); if (t == null) msg = tr("Буфер обміну порожній.", "The clipboard is empty.") else found(CardCode.open(t) ?: Code(t, null)) }
            }
        }
    }
}

/** Four corners around the place for the code. They breathe slowly while waiting and close in when the code is read. */
@Composable
private fun Frame(done: Boolean, modifier: Modifier) { val calm = rememberInfiniteTransition(label = "wait"); val wait by calm.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "wait"); val hit by animateFloatAsState(if (done) 1f else 0f, tween(220, easing = FastOutSlowInEasing), label = "hit"); val lit = MaterialTheme.colorScheme.primary
    Box(modifier, Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) { val k = 1f - .025f * wait * (1f - hit) - .16f * hit; val side = size.minDimension * k; val o = Offset((size.width - side) / 2, (size.height - side) / 2); val r = 40.dp.toPx().coerceAtMost(side / 4); val arm = side * .1f
            val pen = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round); val ink = lerp(Color.White, lit, hit)
            val corner = Path().apply { moveTo(0f, r + arm); lineTo(0f, r); arcTo(Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false); lineTo(r + arm, 0f) }
            for ((sx, sy) in listOf(1f to 1f, -1f to 1f, -1f to -1f, 1f to -1f)) withTransform({ translate(if (sx > 0) o.x else o.x + side, if (sy > 0) o.y else o.y + side); scale(sx, sy, Offset.Zero) }) { drawPath(corner, ink, style = pen) } }
        if (hit > 0f) Box(Modifier.graphicsLayer { alpha = hit; val k = .7f + .3f * hit; scaleX = k; scaleY = k }.size(72.dp).clip(CircleShape).background(lit), Alignment.Center) { HIcon(R.drawable.h_check, size = 36.dp, tint = MaterialTheme.colorScheme.onPrimary) }
    } }

/** The picture from the camera. A tap focuses, two fingers bring a distant code closer. */
@Composable
private fun Lens(onCamera: (Camera?) -> Unit, onCode: (Code) -> Unit) { val ctx = LocalContext.current; val owner = LocalLifecycleOwner.current; val code by rememberUpdatedState(onCode); var cam by remember { mutableStateOf<Camera?>(null) }; val view = remember { PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE /* A picture inside the window: it takes part in the animations and always fills the screen. */; layoutParams = android.view.ViewGroup.LayoutParams(-1, -1) } }
    val exec = remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) { val f = ProcessCameraProvider.getInstance(ctx); var gone = false
        f.addListener({ if (!gone) runCatching {
            val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val an = ImageAnalysis.Builder().setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(android.util.Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build()) // WalletConnect codes are dense
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            an.setAnalyzer(exec) { img ->
                val t = runCatching { val p = img.planes[0]; val data = ByteArray(p.buffer.remaining()).also { p.buffer.get(it) }; read(PlanarYUVLuminanceSource(data, p.rowStride, img.height, 0, 0, img.width, img.height, false)) }.getOrNull(); img.close()
                if (t != null) view.post { if (!gone) code(t) }
            }
            f.get().run { unbindAll(); cam = bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, an) }; onCamera(cam)
        } }, ContextCompat.getMainExecutor(ctx))
        onDispose { gone = true; onCamera(null); f.addListener({ runCatching { f.get().unbindAll() }; exec.shutdown() }, ContextCompat.getMainExecutor(ctx)) } }
    AndroidView({ view }, Modifier.fillMaxSize().pointerInput(cam) { val c = cam ?: return@pointerInput
        awaitEachGesture { val first = awaitFirstDown(); var fingers = 1; do { val e = awaitPointerEvent(); fingers = maxOf(fingers, e.changes.count { it.pressed }); val z = c.cameraInfo.zoomState.value
            if (z != null && e.changes.count { it.pressed } > 1) { c.cameraControl.setZoomRatio((z.zoomRatio * e.calculateZoom()).coerceIn(z.minZoomRatio, z.maxZoomRatio)); e.changes.forEach { it.consume() } } } while (e.changes.any { it.pressed })
            if (fingers == 1) runCatching { c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(view.meteringPointFactory.createPoint(first.position.x, first.position.y)).build()) } } })
    // Only the upper and the lower edge are shaded, for the white words to stand out; the picture itself stays clear.
    Canvas(Modifier.fillMaxSize()) { drawRect(Brush.verticalGradient(0f to Color.Black.copy(alpha = .45f), .2f to Color.Black.copy(alpha = .12f), .62f to Color.Black.copy(alpha = .12f), 1f to Color.Black.copy(alpha = .6f))) }
}
