package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.heading
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.toPath as outline
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

private val families = listOf(Family.EVM, Family.BTC, Family.SOL, Family.TRON, Family.LTC, Family.DOGE, Family.TON)
internal fun main(f: Family) = when (f) { Family.EVM -> Net.ETHEREUM; Family.BTC -> Net.BITCOIN; Family.SOL -> Net.SOLANA; Family.TRON -> Net.TRON; Family.LTC -> Net.LITECOIN; Family.DOGE -> Net.DOGECOIN; Family.TON -> Net.TON }
/** Which network's address to show. A few fit in a row of buttons; more of them wrap, so that none is hidden behind the edge. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Nets(all: List<Family>, on: Family, modifier: Modifier = Modifier, pick: (Family) -> Unit) { val haptic = LocalHapticFeedback.current; fun take(f: Family) { if (f != on) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); pick(f) } }
    if (all.size <= 4) Choice(all.map { it to main(it).title }, on, ::take, modifier)
    else FlowRow(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) { all.forEach { f -> FilterChip(f == on, { take(f) }, { Text(main(f).title) }, leadingIcon = { NetLogo(main(f), 20.dp) }) } } }

internal fun unnamed() = tr("Мій гаманець", "My wallet")

/** The colors of a card: [ink] for the words on its [ground]. */
class Coat(val ink: Color, val ground: Color)
@Composable
internal fun coat() = MaterialTheme.colorScheme.let { Coat(it.onPrimaryContainer, it.primaryContainer) }

/** The wallet's QR code on its own card: show it or send it, and money comes to the right address. */
@Composable
fun MyCode(onClose: () -> Unit, modifier: Modifier = Modifier, /** What floats over the lower edge. */ below: androidx.compose.ui.unit.Dp = 0.dp) {
    val repo = LocalRepo.current; val s by appState(); val w = s.wallet ?: return; val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current; val scope = rememberWork(); val c = MaterialTheme.colorScheme
    val nav = LocalNav.current; val look = s.card(w); val coat = coat(); var edit by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; val pen = rememberTextMeasurer(); val type = MaterialTheme.typography
    val can = families.filter { it in w.addresses }; var picked by rememberSaveable(w.id) { mutableStateOf(can.first()) }; val f = if (picked in can) picked else can.first()
    val address = w.addresses.getValue(f); val nets = s.netsFor(w).filter { it.family == f && !it.test }.ifEmpty { listOf(main(f)) }
    val entrance = rememberEntrance(); LazyColumn(modifier.fillMaxWidth().statusBarsPadding(), contentPadding = PaddingValues(start = pad, end = pad, bottom = 24.dp + below + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) { moving(entrance) {
        item("title") { Row(Modifier.wide().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClose, IconButtonDefaults.shapes()) { HIcon(R.drawable.h_x_mark, tr("Закрити", "Close")) }
            Text(tr("Мій QR-код", "My QR code"), Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FilledTonalIconButton({ edit = true }, IconButtonDefaults.shapes()) { HIcon(R.drawable.h_cog_6_tooth, tr("Налаштування картки", "Card settings")) }
        } }
        item("card") { Box(Modifier.widthIn(max = 420.dp).fillMaxWidth()) { VisitingCard(look, f, address, nets) } }
        if (can.size > 1) item("net") { Nets(can, f, Modifier.wide()) { picked = it } }
        item("do") { Row(Modifier.wide(), Arrangement.spacedBy(8.dp)) {
            BigButton(tr("Поділитися", "Share"), { if (!busy) { busy = true; scope.launch { try { shareImage(ctx, picture(ctx, pen, type, coat, look, f, address, nets), address) } catch (e: Exception) { if (e is CancellationException) throw e; shareText(ctx, address) } finally { busy = false } } } }, Modifier.weight(1f), R.drawable.h_share)
            BigButton(tr("Копіювати", "Copy"), { haptic.performHapticFeedback(HapticFeedbackType.Confirm); copy(ctx, address) }, Modifier.weight(1f), R.drawable.h_document_duplicate, tonal = true)
        } }
        item("other") { Group(modifier = Modifier.wide()) { row(tr("Попросити гроші", "Ask for money"), tr("Код або посилання з готовою сумою", "A code or a link with the sum in it"), icon = R.drawable.h_banknotes) { nav.go(ReceivePage(ask = true)) }; row(tr("Для іншого гаманця чи біржі", "For another wallet or an exchange"), tr("Код лише з адресою", "A code with the address only"), icon = R.drawable.h_qr_code) { nav.go(ReceivePage(main(f).native.id)) } } }
        item("google") { GoogleCardButton(w, look, Modifier.wide()) }
        item("about") { Text(tr("Цей код відкриває камера будь-якого телефона: одразу в Сховку або на сторінці, де його можна завантажити.", "Any phone's camera opens this code: right in Skhovok, or on a page where it can be downloaded.") + " " + (if (f == Family.EVM) tr("Адреса спільна для мереж: {0}. ", "One address for these networks: {0}. ", nets.joinToString { it.title }) else tr("Адреса лише для мережі {0}. ", "For the {0} network only. ", main(f).title)) +
            if (look.hide) tr("Баланс приховано: друг у Сховку його не побачить. Забрати за адресою нічого не можна.", "The balance is hidden: a friend in Skhovok will not see it. Nobody can take anything with an address.") else tr("Хто сканує картку, бачить баланс цієї адреси, але не може нічого забрати.", "Whoever scans the card sees this address's balance but cannot take anything."), Modifier.wide().padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    } }
    if (edit) LookSheet(s.cards[w.id] ?: CardLook(), s.me) { f -> if (f == null) edit = false else repo.store.update { it.copy(cards = it.cards + (w.id to f(it.cards[w.id] ?: CardLook()))) } }
}

@Composable
private fun VisitingCard(look: CardLook, f: Family, address: String, nets: List<Net>) {
    val k = coat()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).background(k.ground).padding(horizontal = 22.dp, vertical = 24.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (look.pic.isNotEmpty()) FacePic(look.pic, 104.dp, Modifier.padding(bottom = 14.dp))
            FitText(look.name.ifBlank { unnamed() }, MaterialTheme.typography.headlineLarge, color = k.ink)
            Text(places(nets), style = MaterialTheme.typography.titleSmall, color = k.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(Modifier.fillMaxWidth(.84f).clip(RoundedCornerShape(32.dp)).background(Color.White).padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(f to address, Modifier.fillMaxWidth(), transitionSpec = { (fadeIn() + scaleIn(initialScale = .9f)) togetherWith fadeOut() }, label = "code") { (g, a) ->
                Box(contentAlignment = Alignment.Center) { Qr(a, Modifier.fillMaxWidth(), tr("QR-код адреси {0}", "QR code of {0}", a), look = look); AssetLogo(main(g).native, 44.dp, badge = false) }
            }
            // The whole address, broken in the middle: it can be checked by eye or typed in.
            Halves(halves(address), Modifier.fillMaxWidth().padding(horizontal = 14.dp).clearAndSetSemantics { contentDescription = address })
        }
    }
}
@Composable
private fun Halves(text: String, modifier: Modifier) = Text(text, modifier, style = MaterialTheme.typography.titleSmall, color = paper, textAlign = TextAlign.Center, maxLines = 2, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, MaterialTheme.typography.titleSmall.fontSize, .5.sp))
private val paper = Color(0xFF1A1C12)

internal fun places(nets: List<Net>) = if (nets.size > 3) nets.take(3).joinToString { it.title } + tr(" та інші", " and more") else nets.joinToString { it.title }
private fun halves(a: String) = a.take((a.length + 1) / 2) + "\n" + a.drop((a.length + 1) / 2)

/**
 * The card as a picture for sending. It is drawn anew in ordinary memory instead of being copied from the screen: a copy
 * depends on the graphics chip and may come out empty, and this way everyone gets the same sharp picture.
 */
suspend fun picture(ctx: Context, pen: TextMeasurer, type: Typography, k: Coat, look: CardLook, f: Family, address: String, nets: List<Net>): Bitmap = withContext(Dispatchers.Default) {
    val m = CardCode.matrix(look, address); val w = 1080; val d = Density(w / 400f); fun Int.px() = this * d.density
    val room = Constraints(maxWidth = w - (2 * 28.px()).toInt()); var size = type.headlineLarge.fontSize.value
    val tight = Constraints(maxWidth = room.maxWidth); fun name() = pen.measure(look.name.ifBlank { unnamed() }, type.headlineLarge.copy(color = k.ink, fontSize = size.sp), overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = tight, density = d)
    var title = name(); while (title.hasVisualOverflow && size > 14) { size -= 1; title = name() }
    val sub = pen.measure(places(nets), type.titleSmall.copy(color = k.ink), overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = tight, density = d)
    val end = pen.measure(halves(address), type.titleSmall.copy(color = paper, textAlign = TextAlign.Center), constraints = Constraints.fixedWidth(room.maxWidth), density = d)
    suspend fun load(url: String?) = runCatching { withTimeoutOrNull(4000) { (coil3.SingletonImageLoader.get(ctx).execute(coil3.request.ImageRequest.Builder(ctx).data(url).size(400).allowHardware(false).build()) as? coil3.request.SuccessResult)?.image?.toBitmap() } }.getOrNull()
    val logo = load(main(f).native.logo); val face = if (look.pic.isEmpty()) null else load(People.url(look.pic)); val fs = 104.px()
    val edge = 28.px(); val top = edge + if (face != null) fs + 14.px() else 0f; val y1 = top + title.size.height; val y2 = y1 + sub.size.height + 18.px(); val side = 310.px(); val y3 = y2 + side - 8.px(); val low = y3 + end.size.height + 18.px(); val h = (low + edge).toInt()
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(d, LayoutDirection.Ltr, Canvas(out.asImageBitmap()), Size(w.toFloat(), h.toFloat())) {
        drawRect(k.ground)
        if (face != null) { val at = Offset((w - fs) / 2, edge); clipPath(Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(at, Size(fs, fs)), CornerRadius(fs * .32f))) }) { drawImage(face.asImageBitmap(), dstOffset = IntOffset(at.x.toInt(), at.y.toInt()), dstSize = IntSize(fs.toInt(), fs.toInt()), filterQuality = FilterQuality.High) } }
        drawText(title, topLeft = Offset((w - title.size.width) / 2f, top)); drawText(sub, topLeft = Offset((w - sub.size.width) / 2f, y1))
        val x = (w - side) / 2; drawRoundRect(Color.White, Offset(x, y2), Size(side, low - y2), CornerRadius(32.px())); translate(x + 24.px(), y2 + 24.px()) { qr(m, side - 48.px()) }
        if (logo != null) { val z = 44.px(); val at = Offset(w / 2f - z / 2, y2 + side / 2 - z / 2); clipPath(Path().apply { addOval(Rect(at, Size(z, z))) }) { drawImage(logo.asImageBitmap(), dstOffset = IntOffset(at.x.toInt(), at.y.toInt()), dstSize = IntSize(z.toInt(), z.toInt()), filterQuality = FilterQuality.High) } }
        drawText(end, topLeft = Offset(28.px(), y3))
    }
    out
}

internal fun figures(p: androidx.graphics.shapes.RoundedPolygon): Path = p.outline(android.graphics.Path()).asComposePath()
internal fun figures(): List<Path> = listOf(MaterialShapes.Cookie9Sided, MaterialShapes.Clover4Leaf, MaterialShapes.VerySunny, MaterialShapes.SoftBurst).map { figures(it) }
@Composable
private fun LookSheet(look: CardLook, me: Me, change: (((CardLook) -> CardLook)?) -> Unit) {
    var name by remember { mutableStateOf(look.name) }
    Sheet({ change(null) }, tr("Налаштування картки", "Card settings")) {
        Field(name, { name = it.take(24); change { l -> l.copy(name = name.trim()) } }, tr("Ім'я на картці", "Name on the card"), hint = if (look.name.isBlank() && me.name.isNotBlank()) tr("Поки порожньо, на картці ім'я з профілю: {0}", "While empty, the card shows the name from the profile: {0}", me.name) else tr("Його побачать ті, кому ти покажеш картку", "Seen by those you show the card to"))
        Group { switch(tr("Показувати баланс", "Show the balance"), if (look.hide) tr("Хто сканує картку в Сховку, баланс не побачить. У блокчейні адреса відкрита для всіх, а раніше надіслані картинки лишаться як були.", "Those who scan the card in Skhovok will not see it. On the blockchain an address is open to everyone, and pictures sent earlier stay as they were.") else tr("Його бачить кожен, хто сканує картку", "Seen by everyone who scans the card"), if (look.hide) R.drawable.h_eye_slash else R.drawable.h_eye, !look.hide) { on -> change { l -> l.copy(hide = !on) } }
            if (me.google && me.pic.isNotEmpty()) switch(tr("Показувати фото", "Show the photo"), tr("Його побачать ті, кому ти покажеш картку", "Seen by those you show the card to"), R.drawable.h_user, look.face) { on -> change { l -> l.copy(face = on) } } }
        BigButton(tr("Готово", "Done"), { change(null) })
    }
}
