package ua.skhovok.wallet.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as Names
import java.util.Locale

/** What a receipt says. Only facts of the operation: nothing here depends on today's prices. */
class Slip(val title: String, val status: TxStatus, val state: String, val sum: String, val sub: String?, val lines: List<Pair<String, String>>, val foot: String)

/** A receipt makes sense for real movements; a spam entry must not get a paper that looks trustworthy. */
fun Tx.hasSlip() = !suspicious

/** Addresses only: the names in the contacts are the person's own notes and are not for those who get the receipt. */
fun slipOf(s: AppState, t: Tx, worth: Double?): Slip {
    val w = s.data.entries.firstOrNull { e -> e.value.activity.any { it.id == t.id } }?.let { e -> s.wallets.firstOrNull { it.id == e.key } }; val me = w?.address(t.net).orEmpty()
    val out = t.kind != TxKind.RECEIVE && t.kind != TxKind.WITHDRAW; val zero = t.amount.signum() == 0 || t.kind == TxKind.APPROVE
    val at = Instant.ofEpochMilli(t.time).atZone(ZoneId.systemDefault()); val loc = appLang.locale
    return Slip(when (t.kind) { TxKind.SEND -> tr("Переказ", "Payment"); TxKind.RECEIVE -> tr("Надходження", "Incoming payment"); else -> txTitle(t) }, t.status,
        when (t.status) { TxStatus.OK -> tr("Підтверджено мережею", "Confirmed by the network"); TxStatus.FAILED -> tr("Не виконано", "Failed"); TxStatus.PENDING -> tr("Ще не підтверджено", "Not confirmed yet") },
        when { t.kind == TxKind.NFT -> t.note ?: "NFT"; zero -> t.asset.symbol; else -> (if (out) "\u2212" else "+") + Fmt.amount(t.asset.amount(t.amount), 8) + " " + t.asset.symbol },
        when { t.toAsset != null && t.toAmount != null -> "≈ +${Fmt.amount(t.toAsset.amount(t.toAmount), 8)} ${t.toAsset.symbol}"; worth != null && !zero -> tr("≈ {0} на час операції", "≈ {0} at the time", Fmt.money(worth, "USD")); else -> null },
        buildList {
            add(tr("Дата", "Date") to DateTimeFormatter.ofPattern(appLang.dayYear + ", HH:mm:ss", loc).format(at) + " (" + at.zone.getDisplayName(Names.SHORT, loc).let { z -> if (z.length <= 4) z else "UTC" + at.offset.id.replace("Z", "+00:00") } + ")")
            when (t.kind) {
                TxKind.RECEIVE -> { if (t.other.isNotEmpty()) add(tr("Від кого", "From") to t.other); if (me.isNotEmpty()) add(tr("Кому", "To") to me) }
                TxKind.SEND, TxKind.NFT -> { if (me.isNotEmpty()) add(tr("Від кого", "From") to me); if (t.other.isNotEmpty()) add(tr("Кому", "To") to t.other) }
                else -> { if (me.isNotEmpty()) add(tr("Гаманець", "Wallet") to me); if (t.other.isNotEmpty()) add(tr("Контракт", "Contract") to t.other) }
            }
            if ((t.kind == TxKind.BUY || t.kind == TxKind.MINT) && t.note != null) add("NFT" to t.note)
            add(tr("Мережа", "Network") to t.net.title)
            t.fee?.takeIf { out || t.kind == TxKind.WITHDRAW }?.let { add(tr("Комісія мережі", "Network fee") to Fmt.amount(t.feeCoin.amount(it), 10) + " " + t.feeCoin.symbol) }
            add(tr("Номер операції", "Transaction ID") to t.hash)
        }, tr("Створено у Сховку за даними мережі {0}. Це не банківський документ.", "Made in Skhovok from the {0} network's data. This is not a bank document.", t.net.title))
}

private val ground = Color(0xFFE9EEDF); private val paper = Color(0xFFFFFFFF); private val ink = Color(0xFF1C2114); private val soft = Color(0xFF5B6152); private val lime = Color(0xFFD9F27E); private val rule = Color(0xFFDDE2D3)
private const val WIDTH = 420f

/** Measured once, then drawn into a picture or a PDF page alike. */
private class Laid(val height: Float, val draw: DrawScope.() -> Unit)
private fun lay(ctx: Context, pen: TextMeasurer, type: Typography, s: Slip, d: Density): Laid = with(d) {
    val m = 14.dp.toPx(); val p = 24.dp.toPx(); val room = (WIDTH.dp.toPx() - 2 * (m + p)).toInt(); val gap = 18.dp.toPx()
    fun text(t: String, st: TextStyle, c: Color): TextLayoutResult = pen.measure(t, st.copy(color = c, textAlign = TextAlign.Start), constraints = Constraints(maxWidth = room), density = d)
    val brand = text(tr("Сховок", "Skhovok"), type.titleLarge, ink); val kind = text(tr("Квитанція", "Receipt"), type.titleSmall, soft); val title = text(s.title, type.titleMedium, soft)
    var big = 40f
    fun sized() = text(s.sum, type.displaySmall.copy(fontSize = big.sp, lineHeight = (big * 1.15f).sp), ink)
    var sum = sized(); while (sum.lineCount > 1 && big > 24) { big -= 1; sum = sized() }
    val sub = s.sub?.let { text(it, type.titleMedium, soft) }; val (tone, on) = when (s.status) { TxStatus.OK -> lime to Color(0xFF243300); TxStatus.FAILED -> Color(0xFFFFDAD3) to Color(0xFF7A1D0E); TxStatus.PENDING -> Color(0xFFFFE3CC) to Color(0xFF5C2E00) }
    val state = text(s.state, type.titleSmall, on)
    val rows = s.lines.map { (k, v) -> text(k, type.bodyMedium, soft) to text(v, type.titleSmall.copy(lineHeight = 21.sp), ink) }; val foot = text(s.foot, type.bodySmall, soft)
    val mark = 44.dp.toPx(); val head = m + p + mark + gap * 1.4f; val pill = state.size.height + 14.dp.toPx()
    val top = head + title.size.height + 2.dp.toPx() + sum.size.height + (sub?.let { it.size.height + 2.dp.toPx() } ?: 0f) + 14.dp.toPx() + pill + gap * 1.3f
    val body = rows.fold(0f) { a, (k, v) -> a + k.size.height + v.size.height + 16.dp.toPx() }; val h = top + gap + body + gap * .6f + foot.size.height + p + m
    Laid(h) {
        drawRect(ground); drawRoundRect(paper, Offset(m, m), Size(size.width - 2 * m, h - 2 * m), CornerRadius(30.dp.toPx()))
        val x = m + p; purse(Hide.LIME, Offset(x, m + p), mark, round = 162f)
        drawText(brand, topLeft = Offset(x + mark + 12.dp.toPx(), m + p + (mark - brand.size.height - kind.size.height) / 2)); drawText(kind, topLeft = Offset(x + mark + 12.dp.toPx(), m + p + (mark - brand.size.height - kind.size.height) / 2 + brand.size.height))
        var y = head; drawText(title, topLeft = Offset(x, y)); y += title.size.height + 2.dp.toPx(); drawText(sum, topLeft = Offset(x, y)); y += sum.size.height
        if (sub != null) { y += 2.dp.toPx(); drawText(sub, topLeft = Offset(x, y)); y += sub.size.height }
        y += 14.dp.toPx(); drawRoundRect(tone, Offset(x, y), Size(state.size.width + 28.dp.toPx(), pill), CornerRadius(pill / 2)); drawText(state, topLeft = Offset(x + 14.dp.toPx(), y + 7.dp.toPx()))
        y = top; drawLine(rule, Offset(x, y), Offset(size.width - x, y), 1.5.dp.toPx()); y += gap
        for ((k, v) in rows) { drawText(k, topLeft = Offset(x, y)); y += k.size.height; drawText(v, topLeft = Offset(x, y)); y += v.size.height + 16.dp.toPx() }
        drawText(foot, topLeft = Offset(x, y + gap * .6f))
    }
}
suspend fun slipPicture(ctx: Context, pen: TextMeasurer, type: Typography, s: Slip): Bitmap = withContext(Dispatchers.Default) {
    val d = Density(1080 / WIDTH); val l = lay(ctx, pen, type, s, d); val b = Bitmap.createBitmap(1080, l.height.toInt(), Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(d, LayoutDirection.Ltr, Canvas(b.asImageBitmap()), Size(1080f, l.height)) { l.draw(this) }; b
}
/** One page exactly the size of the receipt, with real text that can be selected and searched. */
suspend fun slipPdf(ctx: Context, pen: TextMeasurer, type: Typography, s: Slip, to: OutputStream) = withContext(Dispatchers.Default) {
    val d = Density(1f); val l = lay(ctx, pen, type, s, d); val doc = PdfDocument()
    try { val p = doc.startPage(PdfDocument.PageInfo.Builder(WIDTH.toInt(), l.height.toInt(), 1).create()); CanvasDrawScope().draw(d, LayoutDirection.Ltr, Canvas(p.canvas), Size(WIDTH, l.height)) { l.draw(this) }; doc.finishPage(p); withContext(Dispatchers.IO) { to.use { doc.writeTo(it) } } } finally { doc.close() }
}

@Composable
fun ReceiptScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val say = LocalSay.current; val s by appState(); val ctx = LocalContext.current; val scope = rememberWork(); val pen = rememberTextMeasurer(); val type = MaterialTheme.typography
    val t = s.data.values.firstNotNullOfOrNull { d -> d.activity.firstOrNull { it.id == id } }; LaunchedEffect(t == null) { if (t == null) nav.back() }; if (t == null) return
    var worth by remember { mutableStateOf<Double?>(null) }; var ready by remember { mutableStateOf(false) }; var pic by remember { mutableStateOf<Bitmap?>(null) }; var busy by remember { mutableStateOf(false) }
    LaunchedEffect(id) { if (t.toAsset == null && t.amount.signum() > 0) worth = withTimeoutOrNull(5000) { runCatching { repo.market.then(t.asset, t.time) }.getOrNull() }?.times(t.asset.amount(t.amount).toDouble()); ready = true }
    val slip = remember(t, worth, s.contacts, appLang) { slipOf(s, t, worth) }; LaunchedEffect(slip, ready) { if (ready) pic = slipPicture(ctx, pen, type, slip) }
    val name = "skhovok-" + DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm").format(Instant.ofEpochMilli(t.time).atZone(ZoneId.systemDefault()))
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u -> if (u != null) scope.launch { try { slipPdf(ctx, pen, type, slip, ctx.contentResolver.openOutputStream(u)!!); say(tr("Квитанцію збережено", "Receipt saved")) } catch (e: CancellationException) { throw e } catch (_: Exception) { say(tr("Не вдалося записати файл", "Could not write the file")) } } }
    Screen(tr("Квитанція", "Receipt"), { nav.back() }, bottom = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(tr("Поділитися", "Share"), { val b = pic; if (b != null && !busy) { busy = true; scope.launch { try { shareImage(ctx, b, null, "$name.png") } catch (e: CancellationException) { throw e } catch (_: Exception) { say(tr("Не вдалося поділитися", "Could not share")) } finally { busy = false } } } }, Modifier.weight(1f), R.drawable.h_share, enabled = pic != null)
        BigButton(if (cramped()) "PDF" else tr("Зберегти PDF", "Save PDF"), { runCatching { save.launch("$name.pdf") }.onFailure { say(tr("На телефоні немає програми для файлів. Скористайся «Поділитися».", "There is no files app on this phone. Use Share instead.")) } }, Modifier.weight(1f), R.drawable.h_document_arrow_down, tonal = true)
    } }) {
        item { val b = pic; if (b == null) Loading() else Image(b.asImageBitmap(), slip.title + ". " + slip.sum + ". " + slip.state + ". " + slip.lines.joinToString(". ") { it.first + ": " + it.second }, Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)), contentScale = ContentScale.FillWidth) }
    }
}
