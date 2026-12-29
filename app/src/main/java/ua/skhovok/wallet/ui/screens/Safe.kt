package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Days, then hours, then minutes: as exact as it matters. */
internal fun left(ms: Long): String { val m = ((ms + 59_999) / 60_000).toInt().coerceAtLeast(1)
    return if (m > 48 * 60) plural((m + 720) / 1440, "день", "дні", "днів", "day") else if (m > 90) plural((m + 30) / 60, "година", "години", "годин", "hour") else plural(m, "хвилина", "хвилини", "хвилин", "minute") }

/** The time, looked at again every half a minute. */
@Composable
internal fun rememberNow(): Long { var t by remember { mutableLongStateOf(Clock.now()) }; LaunchedEffect(Unit) { while (true) { t = Clock.now(); delay(30_000) } }; return t }

/** What is put away. What has opened is in the archive. */
@Composable
fun SafeScreen() {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; var put by remember { mutableStateOf(false) }; val c = MaterialTheme.colorScheme; val hide = s.settings.hideBalances; val now = rememberNow(); val list = s.safesOf(w).filter { it.shut(now) }; var hurry by remember { mutableStateOf<Safe?>(null) }
    hurry?.let { x -> HurrySheet(x) { hurry = null } }; if (put) SafeSheet(s, w) { put = false }
    Screen(tr("Сейф", "Safe"), { nav.back() }, bottom = if (!w.canSign) null else ({ BigButton(tr("Покласти в сейф", "Put in the safe"), { put = true }, icon = R.drawable.h_lock_closed) })) {
        if (list.isEmpty()) item("empty") { Empty(R.drawable.h_lock_closed, tr("Що відкласти?", "What to put away?"), tr("Обери суму й термін. До того часу Сховок не дасть її надіслати, обміняти чи віддати сайту.", "Pick a sum and a time. Until then Skhovok will not let it be sent, swapped or taken by a site.")) }
        list.forEach { x -> item("safe-" + x.id) { val soft = c.onSurfaceVariant; val price = s.price(x.asset); val sum = x.asset.amount(x.amount)
            Surface(Modifier.fillMaxWidth().animateItem(), shape = RoundedCornerShape(28.dp), color = c.surfaceBright) { Column(Modifier.padding(18.dp), Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { AssetLogo(x.asset, 52.dp)
                    Column(Modifier.weight(1f)) { FitText((if (hide) "••••" else Fmt.amount(sum)) + " " + x.asset.symbol, MaterialTheme.typography.titleLarge); Text(x.asset.net.title + if (price != null && !hide) " · ≈ " + Fmt.money(price * sum.toDouble(), s.settings.currency) else "", style = MaterialTheme.typography.bodyMedium, color = soft) }
                    Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie4Sided.toShape()).background(c.tertiaryContainer), Alignment.Center) { HIcon(R.drawable.h_lock_closed, size = 22.dp, tint = c.onTertiaryContainer) } }
                LinearProgressIndicator({ ((now - x.since).toFloat() / (x.until - x.since).coerceAtLeast(1)).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(8.dp), drawStopIndicator = {})
                Text((if (x.early) tr("Відкриється раніше: {0}", "Opens early: {0}", Fmt.dateTime(x.until)) else tr("Відкриється {0}", "Opens {0}", Fmt.dateTime(x.until))) + "\n" + tr("Лишилося: {0}", "Left: {0}", left(x.until - now)), style = MaterialTheme.typography.bodyMedium, color = soft)
                if (x.hurry(now)) SmallButton(tr("Відкрити раніше", "Open early"), { hurry = x }, icon = R.drawable.h_lock_open)
            } } } }
        item("about") { Text(tr("Сейф діє лише у Сховку на цьому телефоні. Хто знає секретну фразу, може забрати гроші через інший гаманець. Якщо видалити Сховок, сейф зникне, а гроші лишаться за фразою.", "The safe works only in Skhovok on this phone. Whoever knows the secret phrase can take the money through another wallet. If you delete Skhovok, the safe is gone and the money stays with the phrase."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
}

/** Opening before the time: a day passes first, long enough to think again or to notice that somebody is in a hurry for you. */
@Composable
private fun HurrySheet(x: Safe, onClose: () -> Unit) {
    val repo = LocalRepo.current; val auth = LocalAuth.current; val scope = rememberWork(); val at = Clock.now() + Safe.PAUSE; val title = tr("Відкрити раніше", "Open early")
    Sheet(onClose, title) {
        Text(tr("Гроші звільняться через добу: {0}. Цей час потрібен, щоб передумати або помітити, що тебе підганяють шахраї.", "The money is free in a day: {0}. This gives you time to change your mind or to notice that scammers are rushing you.", Fmt.dateTime(at)))
        if (!Clock.sure) Note(tr("Немає зв'язку з мережею. Перевір інтернет і спробуй ще раз.", "No connection. Check the internet and try again."), Tone.WARN)
        BigButton(tr("Відкрити через добу", "Open in a day"), { scope.launch { if (auth.ask(title) && Clock.sure) { repo.store.update { s -> s.copy(safes = s.safes.map { if (it.id == x.id && it.hurry(Clock.now())) it.copy(until = Clock.now() + Safe.PAUSE, since = Clock.now(), early = true) else it }) }; repo.store.save(); onClose() } } }, icon = R.drawable.h_lock_open, enabled = Clock.sure)
        BigButton(tr("Лишити закритим", "Keep it shut"), onClose, tonal = true)
    }
}

@Composable
fun SafeSheet(s: AppState, w: Wallet, onClose: () -> Unit) {
    val repo = LocalRepo.current; val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme; val coins = s.holdings(w).filter { !it.asset.net.test && s.storable(w, it.asset).signum() > 0 }.take(8)
    var id by remember { mutableStateOf(coins.firstOrNull()?.asset?.id) }; var text by remember { mutableStateOf("") }; var term by remember { mutableIntStateOf(1) }; val a = coins.firstOrNull { it.asset.id == id }?.asset
    Sheet(onClose, tr("Покласти в сейф", "Put in the safe")) {
        if (a == null) { Text(tr("Спершу поповни гаманець.", "Fund the wallet first."), color = c.onSurfaceVariant); return@Sheet }
        val most = s.storable(w, a); val raw = Fmt.parse(text)?.let { a.raw(it) } ?: BigInteger.ZERO; val price = s.price(a); val now = Clock.now(); val at = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()); val until = (when (term) { 0 -> at.plusDays(1); 1 -> at.plusWeeks(1); 2 -> at.plusMonths(1); else -> at.plusMonths(3) }).toInstant().toEpochMilli()
        if (coins.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { coins.forEach { h -> val k = h.asset; FilterChip(k.id == id, { if (k.id != id) { id = k.id; text = ""; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) } }, { Text(k.symbol + if (coins.count { it.asset.symbol == k.symbol } > 1) " · " + k.net.title.substringBefore(" Smart") else "") }, leadingIcon = { AssetLogo(k, 22.dp, badge = false) }) } }
        Field(text, { t -> if (t.length <= 24) text = t }, tr("Сума, {0}", "Amount, {0}", a.symbol), error = if (raw > most) tr("Доступно лише {0}", "Only {0} available", Fmt.amount(a.amount(most))) else null, hint = if (raw.signum() > 0 && price != null) "≈ " + Fmt.money(price * a.amount(raw).toDouble(), s.settings.currency) else tr("Доступно {0}", "{0} available", Fmt.amount(a.amount(most))), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), trailing = { TextButton({ text = a.amount(most).stripTrailingZeros().toPlainString().replace('.', Fmt.decimal) }) { Text(tr("Усе", "All")) } })
        if (a.isNative) Text(tr("Трохи {0} лишається поза сейфом на комісії.", "A little {0} stays out of the safe for fees.", a.symbol), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        SectionTitle(tr("На який час", "For how long"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(tr("Доба", "A day"), tr("Тиждень", "A week"), tr("Місяць", "A month"), tr("3 місяці", "3 months")).forEachIndexed { i, t -> FilterChip(term == i, { term = i; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }, { Text(t) }, leadingIcon = if (term == i) { { HIcon(R.drawable.h_check, size = 16.dp) } } else null) } }
        Panel { Fact(tr("Відкриється", "Opens"), Fmt.dateTime(until)); Text(if (term == 0) tr("До цього часу гроші не дістати.", "The money cannot be reached before that.") else tr("Якщо гроші знадобляться раніше, сейф відкриється через добу після запиту.", "If you need the money sooner, the safe opens a day after you ask."), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
        BigButton(tr("Закрити сейф", "Lock the safe"), { haptic.performHapticFeedback(HapticFeedbackType.Confirm); repo.store.update { it.copy(safes = it.safes + Safe(UUID.randomUUID().toString(), w.id, a, raw, now, until)) }; repo.store.save(); onClose() }, enabled = raw.signum() > 0 && raw <= most, icon = R.drawable.h_lock_closed)
    }
}
