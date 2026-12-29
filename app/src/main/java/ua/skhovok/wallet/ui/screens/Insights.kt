package ua.skhovok.wallet.ui.screens

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the person has done with the money so far: spending, fees, the largest purchase, the favorite coin, the record and the usual recipients. */
@Composable
fun InsightsScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; val scope = rememberWork(); val pen = rememberTextMeasurer(); val type = MaterialTheme.typography
    var reach by rememberSaveable { mutableStateOf(Reach.ALL) }; var every by rememberSaveable { mutableStateOf(false) }; Live()
    val ws = if (every) s.wallets else listOf(w); var view by remember { mutableStateOf<Insights.Report?>(null) }; var silent by remember { mutableStateOf(false) }; var turn by remember { mutableIntStateOf(0) }; var sharing by remember { mutableStateOf(false) }
    LaunchedEffect(ws.map { it.id }, ws.map { s.data[it.id]?.activity }, ws.map { s.data[it.id]?.balances }, s.orders, s.contacts, reach, turn) { val st = s; val now = System.currentTimeMillis()
        withContext(Dispatchers.Default) { repo.worth.warm()
            val deeds = ws.flatMap { Insights.deeds(st, it) }.sortedBy { it.time }; fun count() = Insights.report(st, deeds, ws, reach, now, repo.worth.known.value)
            // What is already known is shown at once; the prices that are missing come a moment later.
            count().let { if (it.blind == 0 && it.line.all { p -> p.second > 0 } || view != null) view = it }
            val (moments, grid, keys) = Insights.needs(st, deeds, ws, Insights.start(reach, now, deeds.firstOrNull()?.time ?: now), now); silent = !repo.worth.learn(moments, grid, keys); view = count()
        } }
    val v = view; val hide = s.settings.hideBalances; val rate = s.rate; val cur = s.settings.currency; fun money(usd: Double) = if (hide) "••••" else whole(usd * rate, cur)
    Screen(tr("Аналітика", "Analytics"), { nav.back() }, actions = { if (v != null && v.deeds > 0 && !hide) IconButton({ if (!sharing) { sharing = true; scope.launch { try { shareImage(ctx, insightsPicture(ctx, pen, type, Coat(c.onPrimaryContainer, c.primaryContainer), v, reach, rate, cur), null, "analytics.png") } catch (e: Exception) { if (e is CancellationException) throw e } finally { sharing = false } } } }) {
        if (sharing) LoadingIndicator(Modifier.size(24.dp)) else HIcon(R.drawable.h_share, tr("Поділитися", "Share")) } }) {
        item("reach") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(listOf(Reach.MONTH to tr("Місяць", "Month"), Reach.YEAR to tr("Рік", "Year"), Reach.ALL to tr("Увесь час", "All time")), reach, { reach = it })
            if (s.wallets.size > 1) Choice(listOf(false to tr("Цей гаманець", "This wallet"), true to tr("Усі гаманці", "All wallets")), every, { every = it }) } }
        when {
            v == null -> item("wait") { Loading() }
            v.deeds == 0 -> item("none") { if (reach != Reach.ALL) Empty(R.drawable.h_chart_pie, tr("За цей час операцій не було", "No operations in this time"), tr("Вибери довший період.", "Choose a longer period.")) else if (ws.any { s.data[it.id]?.historyAt ?: 0L == 0L }) Empty(R.drawable.h_clock, tr("Шукаю твої перекази", "Looking for your transfers"), tr("Перший раз це займає до хвилини. Вони з'являться тут самі.", "The first time takes up to a minute. They will appear here by themselves."))
                else Empty(R.drawable.h_chart_pie, tr("Поки рахувати нічого", "Nothing to count yet"), tr("Тут з'являться витрати, комісії та улюблена монета, щойно буде перша операція.", "Spending, fees and your favorite coin will show up here after the first operation.")) }
            else -> {
                item("spent") { Spent(v, hide, ::money) }
                item("two") { Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) { val b = v.buy
                    Tile(R.drawable.h_bolt, tr("Комісії мереж", "Network fees"), money(v.fees), plural(v.paid, "операція", "операції", "операцій", "operation"), Modifier.weight(1f))
                    Tile(if (b?.card == true) R.drawable.h_credit_card else R.drawable.h_arrows_right_left, tr("Найбільша купівля", "Largest purchase"), if (b == null) "—" else money(b.usd), if (b == null) tr("Карткою або обміном", "By card or swap") else (if (hide) "" else Fmt.amount(b.asset.amount(b.amount)) + " ") + b.asset.symbol + ", " + date(b.time), Modifier.weight(1f), if (b != null && b.walletId == w.id) ({ nav.go(TxPage(b.txId)) }) else null)
                } }
                if (v.coins.isNotEmpty()) item("coin") { Favorite(v.coins) }
                if (v.line.size > 1 && v.top != null && v.top.second > 0) item("line") { Record(v, hide, ::money) }
                if (v.people.isNotEmpty()) item("people") { People(v.people, ::money) { nav.go(FriendPage(it)) } }
                if (v.byNet.size > 1) item("nets") { Group(tr("Комісії за мережами", "Fees by network")) { v.byNet.take(5).forEach { (n, x) -> row(n.title, leading = { NetLogo(n, 32.dp) }, trailing = { Text(money(x), style = MaterialTheme.typography.titleSmall, color = c.onSurface) }) } } }
            }
        }
        if (v != null && silent) item("silent") { Note(tr("Сервіс цін не відповів, тому частину сум могло бути не пораховано.", "The price service did not answer, so some sums may be missing."), Tone.WARN, action = tr("Ще раз", "Try again")) { turn++ } }
        else if (v != null && v.blind > 0) item("blind") { Note(tr("Без ціни лишилося операцій: {0}. У суми вони не входять.", "Operations without a known price: {0}. The sums leave them out.", v.blind)) }
        val unread = if (every) s.wallets.filter { s.data[it.id]?.historyAt ?: 0L == 0L && it.id != w.id } else emptyList()
        if (unread.isNotEmpty()) item("unread") { Note(tr("Історію ще не прочитано: {0}. Відкрий цей гаманець на хвилину, і він теж увійде в підрахунок.", "The history is not read yet: {0}. Open that wallet for a minute, and it will be counted too.", unread.joinToString { it.name })) }
        if (v != null && v.deeds > 0) item("how") { Text(tr("Суми пораховано за цінами дня операції та сьогоднішнім курсом валют. Перекази між своїми гаманцями й обміни не є витратами. Купівлі карткою Сховок запам'ятовує, починаючи з версії 1.21.", "Sums use the prices of the day of each operation and today's currency rate. Transfers between your own wallets and swaps are not spending. Card purchases are remembered since version 1.21."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
}

/** Cents only matter while the sum is small. */
private fun whole(v: Double, cur: String) = Fmt.price(v, cur)
private fun date(t: Long) = Fmt.day(t)
private fun months(t: Long, full: Boolean): String = DateTimeFormatter.ofPattern(if (full) "LLLL yyyy" else "LLL", appLang.locale).format(local(t)).let { if (full) it.replaceFirstChar { x -> x.uppercase() } else it.trimEnd('.').take(4) }

private fun local(t: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
private fun name(s: Insights.Step, t: Long) = when (s) { Insights.Step.DAY -> Fmt.day(t); Insights.Step.MONTH -> months(t, true); Insights.Step.YEAR -> local(t).year.toString() }

/** The main number and where it comes from. A tap on a bar tells about that month or day. */
@Composable
private fun Spent(v: Insights.Report, hide: Boolean, money: (Double) -> String) { val c = MaterialTheme.colorScheme; val t = MaterialTheme.typography; val haptic = LocalHapticFeedback.current; var at by remember(v.bars.size, v.step) { mutableIntStateOf(-1) }; val x = v.bars.getOrNull(at); val ink = c.onPrimaryContainer
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(c.primaryContainer).padding(horizontal = 20.dp, vertical = 20.dp)) {
        AnimatedContent(at, transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "spent") { i -> val y = v.bars.getOrNull(i); Column(Modifier.fillMaxWidth()) {
            Text(if (y == null) tr("Витрачено", "Spent") else name(v.step, y.from), style = t.titleSmall, color = ink)
            FitText(money(y?.sum ?: v.spent), t.displaySmall, color = ink)
            Text(tr("Перекази {0}, комісії {1}", "Transfers {0}, fees {1}", money(y?.sent ?: v.sent), money(y?.fees ?: v.fees)), style = t.bodyMedium, color = ink)
        } }
        Spacer(Modifier.height(18.dp)); Bars(v.bars, at, ink, if (hide) "" else tr("Витрати за періодами. Найбільше: {0}", "Spending over time. The most: {0}", v.bars.maxByOrNull { it.sum }?.let { name(v.step, it.from) + ", " + money(it.sum) })) { i -> haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); at = if (at == i) -1 else i }
        Spacer(Modifier.height(6.dp)); Marks(v, ink)
    } }

@Composable
private fun Bars(l: List<Insights.Bar>, at: Int, ink: Color, label: String, onTap: (Int) -> Unit) { val grow = remember(l) { Animatable(0f) }; LaunchedEffect(l) { grow.animateTo(1f, tween(520, easing = FastOutSlowInEasing)) }; val most = l.maxOf { it.sum }.takeIf { it > 0 } ?: 1.0; val tap by rememberUpdatedState(onTap); val count by rememberUpdatedState(l.size)
    Canvas(Modifier.fillMaxWidth().height(112.dp).semantics { contentDescription = label }.pointerInput(Unit) { detectTapGestures { o -> tap((o.x / size.width * count).toInt().coerceIn(0, count - 1)) } }) { bars(l.map { it.sum / most }, at, ink, grow.value) } }
/** Empty places keep a dot, so that the row of months stays readable. */
private fun DrawScope.bars(l: List<Double>, at: Int, ink: Color, grow: Float) { val step = size.width / l.size; val gap = if (l.size > 20) 3.dp.toPx() else 6.dp.toPx(); val w = (step - gap).coerceIn(2.dp.toPx(), 36.dp.toPx()); val low = minOf(w, 6.dp.toPx())
    l.forEachIndexed { i, k -> val h = (low + (size.height - low) * k.toFloat() * grow); val r = CornerRadius(minOf(w / 2, 10.dp.toPx())); drawRoundRect(ink, Offset(step * i + (step - w) / 2, size.height - h), Size(w, h), r, alpha = if (k <= 0.0) .22f else if (at < 0 || at == i) 1f else .35f) } }
@Composable
private fun Marks(v: Insights.Report, ink: Color) { val n = v.bars.size; val every = if (v.step == Insights.Step.DAY) 7 else (n + 5) / 6
    Box(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth()) { v.bars.forEachIndexed { i, b -> Box(Modifier.weight(1f), Alignment.Center) { if ((n - 1 - i) % every == 0) Text(when (v.step) { Insights.Step.DAY -> local(b.from).dayOfMonth.toString(); Insights.Step.MONTH -> months(b.from, false); Insights.Step.YEAR -> local(b.from).year.toString() }, Modifier.wrapContentWidth(unbounded = true), style = MaterialTheme.typography.labelMedium, color = ink, maxLines = 1, softWrap = false) } } } } }

@Composable
private fun Tile(icon: Int, title: String, value: String, sub: String, modifier: Modifier, onClick: (() -> Unit)? = null) { val c = MaterialTheme.colorScheme; val t = MaterialTheme.typography
    val body: @Composable () -> Unit = { Column(Modifier.padding(16.dp)) { Box(Modifier.size(40.dp).clip(CircleShape).background(c.secondaryContainer), Alignment.Center) { HIcon(icon, size = 20.dp, tint = c.onSecondaryContainer) }
        Spacer(Modifier.height(12.dp)); Text(title, style = t.titleSmall, color = c.onSurfaceVariant); FitText(value, t.titleLarge, color = c.onSurface); Text(sub, style = t.bodySmall, color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
    if (onClick != null) Surface(onClick, modifier.fillMaxHeight().press(), shape = RoundedCornerShape(28.dp), color = c.surfaceBright) { body() } else Surface(modifier.fillMaxHeight(), shape = RoundedCornerShape(28.dp), color = c.surfaceBright) { body() } }

@Composable
private fun Favorite(l: List<Insights.Coin>) { val t = MaterialTheme.typography; val c = MaterialTheme.colorScheme; val x = l[0]
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) { AssetLogo(x.asset, 60.dp, badge = false); Spacer(Modifier.width(16.dp)); Column(Modifier.weight(1f)) {
            Text(tr("Улюблена монета", "Favorite coin"), style = t.titleSmall, color = c.onSurfaceVariant); FitText(x.asset.name, t.headlineSmall, color = c.onSurface); Text(plural(x.times, "операція", "операції", "операцій", "operation"), style = t.bodyMedium, color = c.onSurfaceVariant) } }
        if (l.size > 1) { Spacer(Modifier.height(16.dp)); Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { l.drop(1).take(3).forEach { y -> Row(verticalAlignment = Alignment.CenterVertically) {
            AssetLogo(y.asset, 28.dp, badge = false); Spacer(Modifier.width(10.dp)); Text(y.asset.symbol, Modifier.width(64.dp), style = t.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            LinearProgressIndicator({ y.times.toFloat() / x.times }, Modifier.weight(1f).height(8.dp), color = c.primary, trackColor = c.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {})
            Text(y.times.toString(), Modifier.widthIn(min = 36.dp).padding(start = 10.dp), style = t.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        } } } }
    }
}

@Composable
private fun Record(v: Insights.Report, hide: Boolean, money: (Double) -> String) { val t = MaterialTheme.typography; val c = MaterialTheme.colorScheme; var pick by remember { mutableStateOf<Pair<Long, Double>?>(null) }; val x = pick ?: v.top!!
    Panel { Text(if (pick == null) tr("Найбільше було в гаманці", "The most you have had") else date(x.first), style = t.titleSmall, color = c.onSurfaceVariant); FitText(money(x.second), t.headlineMedium, color = c.onSurface); Text(if (pick == null) date(x.first) else tr("Баланс того дня", "Balance on that day"), style = t.bodyMedium, color = c.onSurfaceVariant)
        Spacer(Modifier.height(12.dp)); PriceChart(v.line, c.primary, if (hide) tr("Графік балансу", "Balance chart") else tr("Графік балансу", "Balance chart") + ". " + tr("Найбільше було в гаманці", "The most you have had") + ": " + money(v.top!!.second), { pick = it }, Modifier.height(140.dp)) } }

@Composable
private fun People(l: List<Insights.Person>, money: (Double) -> String, open: (String) -> Unit) { val c = MaterialTheme.colorScheme; var all by remember { mutableStateOf(false) }
    Group(tr("Кому надсилаєш найчастіше", "Who you send to most")) {
        (if (all) l else l.take(5)).forEach { p -> row(p.name ?: Fmt.short(p.address, 8, 6), plural(p.times, "раз", "рази", "разів", "time") + ", " + tr("востаннє {0}", "last {0}", date(p.last).replaceFirstChar { it.lowercase() }), leading = { if (p.name != null) Letter(p.name, c.tertiary, 40.dp) else Box(Modifier.size(40.dp).clip(CircleShape).background(c.surfaceContainerHighest), Alignment.Center) { HIcon(R.drawable.h_user, size = 20.dp, tint = c.onSurfaceVariant) } },
            trailing = { Text(money(p.usd), style = MaterialTheme.typography.titleSmall, color = c.onSurface) }) { open(p.address) } }
        if (!all && l.size > 5) row(tr("Показати всі", "Show all"), l.size.toString(), R.drawable.h_chevron_down, trailing = {}) { all = true }
    } }

/** The summary as a picture. Neither names nor addresses of other people get into it. */
suspend fun insightsPicture(ctx: Context, pen: TextMeasurer, type: Typography, k: Coat, v: Insights.Report, r: Reach, rate: Double, cur: String): Bitmap = withContext(Dispatchers.Default) {
    val w = 1080; val d = Density(w / 400f); fun Int.px() = this * d.density
    val room = w - 56.px(); fun money(x: Double) = whole(x * rate, cur)
    fun text(s: String, st: TextStyle, max: Float = room, small: Boolean = false): androidx.compose.ui.text.TextLayoutResult { var z = st.fontSize.value
        fun lay() = pen.measure(s, st.copy(color = k.ink, fontSize = z.sp, lineHeight = (z * 1.2f).sp), TextOverflow.Ellipsis, softWrap = small, maxLines = if (small) 2 else 1, constraints = Constraints(maxWidth = max.toInt()), density = d)
        var l = lay(); while (l.hasVisualOverflow && z > 11) { z -= 1; l = lay() }; return l }
    val head = text(tr("Моя аналітика", "My analytics"), type.headlineMedium); val time = text(when (r) { Reach.MONTH -> tr("Останні 30 днів", "Last 30 days"); Reach.YEAR -> tr("Останні 12 місяців", "Last 12 months"); Reach.ALL -> tr("Увесь час", "All time") }, type.titleMedium)
    val spent = text(tr("Витрачено", "Spent"), type.titleMedium); val sum = text(money(v.spent), type.displaySmall)
    val rows = listOfNotNull(tr("Комісії мереж", "Network fees") to money(v.fees), v.buy?.let { tr("Найбільша купівля", "Largest purchase") to money(it.usd) }, v.coins.firstOrNull()?.let { tr("Улюблена монета", "Favorite coin") to it.asset.name }, v.top?.takeIf { it.second > 0 }?.let { tr("Найбільше було в гаманці", "The most you have had") to money(it.second) },
        v.people.firstOrNull()?.takeIf { it.times > 1 }?.let { tr("Одній людині надіслано", "Sent to the same person") to plural(it.times, "раз", "рази", "разів", "time") }).map { (a, b) -> text(a, type.bodyLarge, room * .56f, true) to text(b, type.titleMedium, room * .4f, true) }
    val foot = text(tr("Сховок", "Skhovok") + "  skhovok-app.vercel.app", type.titleSmall); val gap = 14.px(); val chart = 110.px(); var y = 28.px(); val tall = y + head.size.height + time.size.height + 22.px() + spent.size.height + sum.size.height + 16.px() + chart + 22.px() + rows.sumOf { maxOf(it.first.size.height, it.second.size.height) + gap.toDouble() }.toFloat() + 12.px() + foot.size.height + 28.px()
    val out = Bitmap.createBitmap(w, tall.toInt(), Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(d, LayoutDirection.Ltr, Canvas(out.asImageBitmap()), Size(w.toFloat(), tall)) { val x = 28.px(); drawRect(k.ground)
        fun put(t: androidx.compose.ui.text.TextLayoutResult, more: Float = 0f) { drawText(t, topLeft = Offset(x, y)); y += t.size.height + more }
        put(head); put(time, 22.px()); put(spent); put(sum, 16.px())
        val most = v.bars.maxOf { it.sum }.takeIf { it > 0 } ?: 1.0; drawContext.canvas.save(); drawContext.canvas.translate(x, y); val was = size; drawContext.size = Size(room, chart); bars(v.bars.map { it.sum / most }, -1, k.ink, 1f); drawContext.size = was; drawContext.canvas.restore(); y += chart + 22.px()
        for ((a, b) in rows) { val h = maxOf(a.size.height, b.size.height); drawText(a, topLeft = Offset(x, y + (h - a.size.height) / 2f)); drawText(b, topLeft = Offset(x + room - b.size.width, y + (h - b.size.height) / 2f)); y += h + gap }
        y += 12.px(); put(foot)
    }
    out
}
