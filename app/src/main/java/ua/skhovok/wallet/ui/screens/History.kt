package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

fun txTitle(t: Tx) = when (t.kind) {
    TxKind.SEND -> tr("Надіслано", "Sent"); TxKind.RECEIVE -> tr("Отримано", "Received"); TxKind.SWAP -> tr("Обмін на {0}", "Swap to {0}", t.toAsset?.symbol); TxKind.APPROVE -> tr("Дозвіл контракту", "Contract approval")
    TxKind.STAKE -> tr("Стейкінг", "Staked"); TxKind.SUPPLY -> tr("Депозит", "Deposit"); TxKind.WITHDRAW -> tr("Зняття депозиту", "Withdrawal"); TxKind.NFT -> tr("Надіслано NFT", "NFT sent"); TxKind.BUY -> tr("Куплено NFT", "NFT bought"); TxKind.MINT -> tr("Створено NFT", "NFT made"); TxKind.CONTRACT -> if (t.note == "cancel") tr("Скасування", "Cancellation") else tr("Дія в застосунку", "App action")
}
private fun txIcon(t: Tx) = when (t.kind) { TxKind.SEND, TxKind.NFT -> R.drawable.h_arrow_up_right; TxKind.RECEIVE -> R.drawable.h_arrow_down_left; TxKind.SWAP -> R.drawable.h_arrows_right_left; TxKind.APPROVE -> R.drawable.h_key; TxKind.STAKE, TxKind.SUPPLY, TxKind.WITHDRAW -> R.drawable.h_banknotes; TxKind.CONTRACT -> R.drawable.h_cube; TxKind.BUY -> R.drawable.h_photo; TxKind.MINT -> R.drawable.h_paint_brush }

@Composable
fun TxBadge(t: Tx, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when { t.status == TxStatus.FAILED || t.suspicious -> c.errorContainer to c.onErrorContainer; t.kind == TxKind.RECEIVE -> c.primaryContainer to c.onPrimaryContainer; else -> c.surfaceContainerHighest to c.onSurface }
    if (t.status == TxStatus.PENDING) Box(Modifier.size(size), Alignment.Center) { LoadingIndicator(Modifier.size(size).semantics { contentDescription = tr("Очікує підтвердження", "Waiting for confirmation") }) }
    else Box(Modifier.size(size).clip((if (t.status == TxStatus.FAILED) MaterialShapes.SoftBurst else if (t.kind == TxKind.RECEIVE) MaterialShapes.Cookie9Sided else MaterialShapes.Circle).toShape()).background(bg), Alignment.Center) { HIcon(if (t.suspicious) R.drawable.h_exclamation_triangle else if (t.status == TxStatus.FAILED) R.drawable.h_x_mark else txIcon(t), size = size * .5f, tint = fg) }
}

@Composable
fun TxRow(t: Tx, i: Int, n: Int, hide: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme; val out = t.kind != TxKind.RECEIVE && t.kind != TxKind.WITHDRAW; val zero = t.amount.signum() == 0 || t.kind == TxKind.APPROVE
    Column { SegmentedListItem(onClick, ListItemDefaults.segmentedShapes(i, n), verticalAlignment = Alignment.CenterVertically, colors = rowColors(), leadingContent = { TxBadge(t) },
        supportingContent = { Text(when { t.suspicious -> tr("Не копіюй цю адресу", "Do not copy this address"); t.status == TxStatus.FAILED -> tr("Не виконано", "Failed"); t.status == TxStatus.PENDING -> tr("Очікує підтвердження", "Pending"); t.kind == TxKind.RECEIVE -> tr("Від ", "From ") + Fmt.short(t.other); t.kind == TxKind.SEND -> tr("Кому: ", "To ") + Fmt.short(t.other); t.kind == TxKind.SWAP && t.toAmount != null -> "+" + (if (hide) "•••" else Fmt.amount(t.toAsset!!.amount(t.toAmount))) + " " + t.toAsset!!.symbol.take(8); else -> t.net.title }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Column(horizontalAlignment = Alignment.End) {
            if (!zero) Text((if (out) "\u2212" else "+") + (if (hide) "•••" else Fmt.amount(t.asset.amount(t.amount))) + " " + t.asset.symbol.take(8), style = MaterialTheme.typography.titleSmall, color = if (out) c.onSurface else c.primary, maxLines = 1) else Text(t.asset.symbol.take(10), style = MaterialTheme.typography.titleSmall)
            Text(Fmt.time(t.time), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        } }) { Text(txTitle(t), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (i < n - 1) Spacer(Modifier.height(ListItemDefaults.SegmentedGap)) }
}

/** Keeps the wallet fresh while this screen is open and in front. */
@Composable
fun Live() { val repo = LocalRepo.current; val s by appState(); val owner = LocalLifecycleOwner.current
    LaunchedEffect(s.wallet?.id, s.settings.testnets, s.settings.disabledNets, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { repo.live() } } }

/** What the list of operations shows, by days. */
class Past(val list: List<Tx>, val more: Boolean) { val days: List<Pair<String, List<Tx>>> = list.groupBy { Fmt.day(it.time) }.toList() }
/** Sorts the history when it has changed, and not every time a price moves. [mark] tells one filter from another. */
@Composable
fun rememberPast(s: AppState, limit: Int?, mark: Any = Unit, filter: (Tx) -> Boolean = { true }): Past { val all = s.walletData.activity; val today = java.time.LocalDate.now()
    return remember(all, s.settings.hideSpam, s.settings.disabledNets, s.settings.testnets, limit, mark, appLang, today) { val nets = s.nets.toSet(); val l = all.filter { filter(it) && !(s.settings.hideSpam && it.suspicious) && it.net in nets }.sortedByDescending { it.time }; Past(if (limit != null) l.take(limit) else l, limit != null && l.size > limit) } }

/** The list of operations. New ones simply slide in; there is no sign of loading, because what is already here stays true. */
fun LazyListScope.history(s: AppState, past: Past, nav: Navigator, split: Boolean = false) { val list = past.list
    item("hist-state") { val repo = LocalRepo.current; val missed by repo.partialActivity.collectAsState()
        // An unused network that did not answer is worth a word only when there is nothing else to show.
        val part = if (list.isEmpty()) missed else missed.filter { n -> s.walletData.activity.any { it.net == n } || s.walletData.balances.any { (id, v) -> id.startsWith(n.name + ":") && v.signum() > 0 } }
        if (list.isEmpty() && s.walletData.historyAt == 0L) Empty(R.drawable.h_clock, tr("Шукаю твої перекази", "Looking for your transfers"), tr("Перший раз це займає до хвилини. Вони з'являться тут самі.", "The first time takes up to a minute. They will appear here by themselves."))
        else if (part.isNotEmpty()) Note(if (list.isEmpty()) tr("Сервіс історії не відповів: {0}. Це не означає, що переказів не було. На баланс це не впливає.", "The history service did not answer: {0}. That does not mean there were no transfers, and the balance is not affected.", part.joinToString { it.title })
            else tr("Історія неповна: {0}. Частину переказів прочитати не вдалося.", "The history is incomplete: {0}. Some transfers could not be read.", part.joinToString { it.title }), modifier = Modifier.wide().padding(bottom = 8.dp))
        else if (list.isEmpty()) Empty(R.drawable.h_clock, tr("Історії ще немає", "No history yet"), tr("Тут з'являться надходження, платежі та обміни.", "Incoming funds, payments and swaps will show up here.")) }
    past.days.forEach { (day, l) ->
        // Where the list itself leaves no space between items, every row is one, and a new row makes room for itself smoothly.
        if (split) { item("day-$day", "day") { SectionTitle(day, Modifier.wide()) }
            itemsIndexed(l, key = { _, t -> "tx-" + t.id }, contentType = { _, _ -> "tx" }) { i, t -> Box(Modifier.wide()) { TxRow(t, i, l.size, s.settings.hideBalances) { nav.go(TxPage(t.id)) } } } }
        else item("day-$day") { Column(Modifier.wide()) { SectionTitle(day); l.forEachIndexed { i, t -> key(t.id) { TxRow(t, i, l.size, s.settings.hideBalances) { nav.go(TxPage(t.id)) } } } } }
    }
    if (past.more) item("more") { Row(Modifier.wide().padding(top = 10.dp), Arrangement.Center) { SmallButton(tr("Уся історія", "All history"), { nav.go(HistoryPage) }) } }
}

@Composable
fun HistoryScreen() {
    Live(); val nav = LocalNav.current; val s by appState(); var f by rememberSaveable { mutableIntStateOf(0) }
    val past = rememberPast(s, null, f) { when (f) { 1 -> it.kind == TxKind.RECEIVE; 2 -> it.kind == TxKind.SEND || it.kind == TxKind.NFT; 3 -> it.kind == TxKind.SWAP; else -> true } }
    // Every operation is a part of its own here: a busy day in one piece would have to be made ready all at once.
    Screen(tr("Історія", "History"), { nav.back() }, gap = 0.dp) {
        item { Choice(listOf(0 to tr("Усе", "All"), 1 to tr("Вхідні", "In"), 2 to tr("Вихідні", "Out"), 3 to tr("Обмін", "Swaps")), f, { f = it }, Modifier.padding(bottom = 8.dp)) }
        history(s, past, nav, split = true)
    }
}
