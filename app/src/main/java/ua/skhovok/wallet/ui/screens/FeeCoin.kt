package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

private var placing by mutableStateOf(false)

fun feeLabel(net: Net) = tr("Обміняти на {0}", "Swap for {0}", net.symbol)

/** The way to the page about fees. It shows up by itself where tokens are stuck, and with [always] waits quietly the rest of the time. */
@Composable
fun FeeCard(s: AppState, w: Wallet, modifier: Modifier = Modifier, always: Boolean = false, net: Net? = null) {
    val nav = LocalNav.current; val names by FeeCoin.known.collectAsState(); val job = s.feeJob?.takeIf { it.walletId == w.id }; val gaps = FeeCoin.gaps(s, w); val gap = gaps.firstOrNull { it.native.net == net } ?: gaps.firstOrNull()
    when {
        job != null -> Note(tr("Обмін на {0} у мережі {1} ще триває.", "The swap for {0} on {1} is still under way.", job.net.symbol, job.net.title), modifier = modifier, action = tr("Показати", "Show")) { nav.go(FeePage(job.net.name)) }
        gap != null -> { val n = gap.native; val easy = remember(s, names, n) { FeeCoin.helps(s, w, n.net) }
            Note(if (easy) tr("Без {1} не можна ні надіслати, ні обміняти {0} у мережі {2}. Поповнювати не треба: вистачить трохи того, що вже є.", "Without {1} you can neither send nor swap {0} on {2}. No top-up needed: a little of what you already have is enough.", gap.token.symbol, n.symbol, n.net.title)
                else tr("Щоб надсилати чи обмінювати {0}, потрібно трохи {1} у мережі {2}.", "To send or swap {0} you need a little {1} on {2}.", gap.token.symbol, n.symbol, n.net.title), if (easy) Tone.WARN else Tone.INFO, modifier, if (easy) tr("Немає монети на комісію", "No coin for the fee") else null, if (easy) feeLabel(n.net) else null) { nav.go(FeePage(n.net.name)) } }
        always && w.canSign && FeeCoin.nets(s, w).isNotEmpty() -> Group(modifier = modifier) { row(tr("Монета на комісію", "Coin for fees"), tr("Навіть коли на комісію нічого немає", "Even with nothing to pay the fee"), icon = R.drawable.h_bolt) { nav.go(FeePage(net?.name)) } }
    }
}

/** A little of another coin becomes the coin that a network takes its fees in, without having any of it. [back]: return to what was interrupted as soon as it is here. */
@Composable
fun FeeScreen(start: String?, back: Boolean) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val say = LocalSay.current; val s by appState(); val w = s.wallet ?: return; val scope = rememberWork(); val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme
    val names by FeeCoin.known.collectAsState(); val gaps = FeeCoin.gaps(s, w); val job = s.feeJob?.takeIf { it.walletId == w.id }
    // The order is settled once, so that nothing jumps under the finger when balances change.
    val nets = remember(w.id) { (listOfNotNull(Net.entries.firstOrNull { it.name == start }) + gaps.map { it.native.net } + FeeCoin.nets(s, w)).distinct().filter { it in FeeCoin.nets(s, w) } }
    var picked by rememberSaveable { mutableStateOf(nets.firstOrNull()?.name) }; val net = (job?.net ?: nets.firstOrNull { it.name == picked }) ?: return Screen(tr("Монета на комісію", "Coin for fees"), { nav.back() }) { item { Empty(R.drawable.h_bolt, tr("Тут це недоступно", "Not available here"), if (w.canSign) tr("Увімкни потрібну мережу в налаштуваннях.", "Turn on the network you need in the settings.") else tr("Цей гаманець лише для перегляду.", "This wallet is view only.")) } }
    val coin = net.native; val list = remember(s, names, net) { FeeCoin.sources(s, w, net) }; var give by rememberSaveable { mutableStateOf<String?>(null) }; val x = list.firstOrNull { it.asset.id == give } ?: list.firstOrNull()
    var dollars by remember(x?.asset?.id, net) { mutableStateOf(x?.let { FeeCoin.start(it, net) }) }; val amount = if (x != null && dollars != null) FeeCoin.raw(s, x, dollars!!) else null
    var deal by remember { mutableStateOf<FeeCoin.Deal?>(null) }; var err by remember { mutableStateOf<String?>(null) }; var n by remember { mutableIntStateOf(0) }; var done by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf(false) }
    val now = deal?.takeIf { it.source.asset.id == x?.asset?.id && it.to.id == coin.id && it.amount == amount }

    LaunchedEffect(Unit) { runCatching { FeeCoin.learn() } }
    LaunchedEffect(x?.asset?.id, net, dollars, n, job == null, placing) { if (job == null && !placing && !done && x != null && amount != null) { delay(250); while (true) {
        try { deal = FeeCoin.offer(repo, w, x, net, amount); err = null } catch (e: CancellationException) { throw e } catch (e: Exception) { deal = null; err = why(e); break }
        // Every price for a move between networks opens a new address there, so it is not asked for without need.
        delay(if (x.way == FeeCoin.Way.MOVE) 90_000 else 25_000)
    } } }
    LaunchedEffect(job) { if (job != null) while (true) {
        val st = try { FeeCoin.state(repo, job) } catch (e: CancellationException) { throw e } catch (e: Exception) { FeeCoin.State.WAITING }
        if (st != FeeCoin.State.WAITING) { repo.refreshNet(job.net); Catalog.byId[job.from]?.net?.takeIf { it != job.net }?.let { repo.refreshNet(it) } }
        if (st == FeeCoin.State.DONE) { haptic.performHapticFeedback(HapticFeedbackType.Confirm); done = true; repo.store.update { it.copy(feeJob = null) }; repo.refreshActivity()
            if (back) { say(tr("{0} уже в гаманці", "{0} is in your wallet", job.net.symbol)); nav.back() }; break }
        if (st == FeeCoin.State.FAILED) { err = if (job.way == FeeCoin.Way.MOVE) tr("Обмін не вдався. Монети повертаються на твою адресу.", "The swap failed. The coins are coming back to your address.") else tr("Обмін не відбувся, усі монети лишилися в тебе. Можна спробувати ще раз.", "The swap did not happen and all your coins are still yours. You can try again."); repo.store.update { it.copy(feeJob = null) }; break }
        delay(if (job.way == FeeCoin.Way.JUPITER) 2_000 else 4_000)
    } }

    Screen(tr("Монета на комісію", "Coin for fees"), { nav.back() }, bottom = when {
        done -> { { BigButton(tr("Готово", "Done"), { nav.back() }, icon = R.drawable.h_check) } }
        job != null || x == null -> null
        else -> { { HoldButton(tr("Утримуй, щоб обміняти", "Hold to swap"), { scope.launch {
            val d = now ?: return@launch; if (s.settings.confirmEverySend && !auth.ask(tr("Підтвердити обмін", "Confirm the swap"))) return@launch
            placing = true; err = null
            repo.scope.launch { try { FeeCoin.place(repo, w, d) } catch (e: Exception) { err = why(e) } finally { placing = false; repo.refreshNet(d.source.asset.net) } }
        } }, enabled = now != null, busy = placing) } }
    }) {
        when {
            done -> item("done") { Big(tr("{0} уже в гаманці", "{0} is in your wallet", coin.symbol), tr("Тепер у мережі {0} можна надсилати й обмінювати.", "Now you can send and swap on {0}.", net.title)) { AssetLogo(coin, 112.dp) } }
            job != null -> item("wait") { Big(tr("Чекаю на {0}", "Waiting for {0}", coin.symbol), if (job.way == FeeCoin.Way.MOVE) tr("Зазвичай кілька хвилин. Сторінку можна закрити, обмін дійде сам.", "Usually a few minutes. You can close this page; the swap will finish by itself.") else tr("Зазвичай до хвилини. Якщо не вийде, твої монети лишаться в тебе.", "Usually under a minute. If it fails, your coins stay with you.")) { ContainedLoadingIndicator(Modifier.size(128.dp)) } }
            else -> {
                if (nets.size > 1) item("nets") { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { nets.forEach { k -> FilterChip(net == k, { if (!placing) { picked = k.name; give = null; err = null } }, { Text(k.title.substringBefore(" Smart")) }, leadingIcon = { NetLogo(k, 20.dp) }) } } }
                if (x == null || amount == null) { val stuck = s.holdings(w).any { !it.asset.isNative && it.asset.net == net && it.raw.signum() > 0 }
                    item("none") { Empty(R.drawable.h_bolt, tr("Немає що обміняти на {0}", "Nothing to swap for {0}", coin.symbol), if (net == Net.TRON && stuck) tr("Мережа TRON бере комісію лише в TRX, тому токени TRON самі себе не виручать. Допоможе монета з іншої мережі або трохи TRX.", "TRON takes fees only in TRX, so TRON tokens cannot help themselves out. A coin from another network or a little TRX will do.")
                        else tr("Потрібна будь-яка інша монета хоча б на кілька доларів, яку можна обміняти.", "It takes any other coin worth at least a few dollars that can be swapped.")) }
                    item("ways") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { if (Mercuryo.coins(s, w).any { it.asset == coin }) BigButton(tr("Купити карткою", "Buy with a card"), { nav.go(TopUpPage(coin.id)) }, icon = R.drawable.h_credit_card); BigButton(tr("Отримати", "Receive"), { nav.go(ReceivePage(coin.id)) }, icon = R.drawable.h_qr_code, tonal = true) } }
                } else {
                    item("pair") { Panel {
                        Line(x.asset, tr("Віддаєш", "You give"), Fmt.amount(x.asset.amount(amount)), if (list.size > 1) ({ if (!placing) pick = true }) else null); Spacer(Modifier.height(10.dp)); Line(coin, tr("Отримаєш приблизно", "You get about"), now?.let { Fmt.amount(coin.amount(it.receive)) } ?: "…")
                        val sums = FeeCoin.sums(x, net); if (sums.size > 1) Choice(sums.map { it to Fmt.money(it, "USD").replace(Regex("[.,]00(?!\\d)"), "") }, dollars!!, { if (!placing) { dollars = it; err = null } }, Modifier.padding(top = 16.dp))
                    } }
                    if (err != null) item("err") { Note(err!!, Tone.DANGER, action = tr("Спробувати ще", "Try again")) { err = null; n++ } }
                    else { now?.let { d -> item("facts") { Panel {
                        Fact(tr("Щонайменше", "At least"), Fmt.amount(coin.amount(d.least)) + " " + coin.symbol)
                        d.paid?.takeIf { it.signum() > 0 }?.let { Fact(tr("Комісія мережі", "Network fee"), Fmt.amount(x.asset.amount(it)) + " " + x.asset.symbol, sub = tr("вже врахована", "already included")) }
                        d.fee?.let { f -> val y = f.paidIn(x.asset.net); Fact(tr("Комісія мережі", "Network fee"), Fmt.amount(y.amount(f.total), 8) + " " + y.symbol, sub = x.asset.net.title) }
                        Fact(tr("Обмінює", "Swapped by"), when (x.way) { FeeCoin.Way.SIGN -> "CoW Swap"; FeeCoin.Way.JUPITER -> "Jupiter"; FeeCoin.Way.MOVE -> "NEAR Intents" }); Fact(tr("Час", "Time"), Fmt.duration(d.seconds.coerceAtLeast(15)))
                    } } }
                        item("why") { Note(when (x.way) { FeeCoin.Way.MOVE -> tr("{0} піде з мережі {1}, де комісію є чим оплатити. Якщо обмін не вдасться, монети повернуться на твою адресу.", "{0} leaves from {1}, where you can pay the fee. If the swap fails, the coins return to your address.", x.asset.symbol, x.asset.net.title)
                            else -> tr("{0} для цього обміну не потрібен: комісію утримають із {1}. Решта твоїх монет лишається недоторканою.", "This swap needs no {0}: the fee is kept out of your {1}. The rest of your coins is not touched.", coin.symbol, x.asset.symbol) }) } }
                }
            }
        }
    }
    if (pick) Sheet({ pick = false }, tr("Що віддати", "What to give")) { Group { list.forEach { o -> row(o.asset.symbol, o.asset.net.title, leading = { AssetLogo(o.asset, 42.dp) }, trailing = { s.holdings(w).firstOrNull { it.asset.id == o.asset.id }?.let { Money(it, s) } }) { give = o.asset.id; err = null; pick = false } } } }
}

private fun why(e: Exception) = when (e) {
    is FeeCoin.Poor -> tr("Зараз невигідна ціна. Спробуй іншу суму, іншу монету або трохи пізніше.", "The price is poor right now. Try another sum, another coin or a little later.")
    is FeeCoin.Least -> tr("Для цієї монети зараз потрібно від {0} доларів. Обери більшу суму або іншу монету.", "This coin takes at least {0} dollars right now. Pick a larger sum or another coin.", e.usd.toString())
    else -> explain(e)
}

@Composable
private fun Line(a: Asset, label: String, amount: String, onPick: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).then(if (onPick != null) Modifier.clickable(onClickLabel = tr("Змінити", "Change"), onClick = onPick) else Modifier).padding(vertical = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    AssetLogo(a, 48.dp); Column(Modifier.weight(1f)) { Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); FitText("$amount ${a.symbol}", MaterialTheme.typography.headlineSmall); Text(a.net.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (onPick != null) HIcon(R.drawable.h_chevron_down, size = 20.dp)
}
