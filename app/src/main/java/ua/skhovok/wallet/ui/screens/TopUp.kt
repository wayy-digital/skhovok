package ua.skhovok.wallet.ui.screens

import android.content.Context
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigInteger

/** What the person left the app to do. Kept outside the screen, because paying takes minutes and the app locks meanwhile. */
private class Deal(val walletId: String, val coin: Mercuryo.Coin, val sell: Boolean, val before: BigInteger, /** The market coin all this is for. */ val aim: String? = null)
private var deal by mutableStateOf<Deal?>(null)
/** A question asked before leaving. It keeps the coin that was tapped: the list may change while the sheet is open. */
private class Ask(val coin: Mercuryo.Coin, val phrase: Boolean)

@Composable
fun TopUpScreen(assetId: String?, aim: String? = null, open: (Context, String) -> Unit = ::openWeb) {
    val repo = LocalRepo.current; val s by appState(); val w = s.wallet ?: return; val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current
    val now = deal?.takeIf { it.walletId == w.id }; val nav = LocalNav.current
    // A purchase that is under way is seen through to its end.
    s.closed(Part.BUY)?.takeIf { now == null }?.let { why -> Screen(tr("Поповнити", "Top up"), { nav.back() }) { item { Closed(why) }; if (w.addresses.isNotEmpty()) item { Group { row(tr("Отримати", "Receive"), tr("З іншого гаманця чи біржі", "From another wallet or an exchange"), R.drawable.h_arrow_down_left) { nav.go(ReceivePage()) } } } }; return }
    fun start(coin: Mercuryo.Coin, sell: Boolean) {
        haptic.performHapticFeedback(HapticFeedbackType.Confirm); if (now == null) repo.store.update { it.copy(orders = (it.orders + Order(w.id, coin.asset.id, sell, System.currentTimeMillis())).takeLast(100)) }
        if (now == null) deal = Deal(w.id, coin, sell, s.walletData.balances[coin.asset.id] ?: BigInteger.ZERO, aim.takeIf { !sell && coin.asset == AnyCoin.from })
        if (!sell) copy(ctx, w.address(coin.asset.net)!!) else if (!coin.asset.isNative) copy(ctx, plain(coin.asset, s)); open(ctx, Mercuryo.PAGE)
    }
    LaunchedEffect(Unit) { try { Mercuryo.check() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { } }
    if (now != null) { val owner = LocalLifecycleOwner.current
        LaunchedEffect(now) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { repo.refreshNet(now.coin.asset.net); delay(15_000) } } } }
    if (now == null) Choose(s, w, assetId, aim != null, ::start) else if (now.sell) Selling(now, s) { start(now.coin, true) } else Buying(now, s, w) { start(now.coin, false) }
}

@Composable
private fun Choose(s: AppState, w: Wallet, assetId: String?, aimed: Boolean, start: (Mercuryo.Coin, Boolean) -> Unit) {
    val nav = LocalNav.current; val repo = LocalRepo.current; val c = MaterialTheme.colorScheme
    val off by Mercuryo.off.collectAsState(); val coins = Mercuryo.coins(s, w, off = off); fun held(x: Mercuryo.Coin) = s.free(w, x.asset)
    var sell by rememberSaveable { mutableStateOf(false) }; var id by rememberSaveable { mutableStateOf(assetId) }; var ask by remember { mutableStateOf<Ask?>(null) }; var all by remember { mutableStateOf(false) }
    val list = if (sell) Mercuryo.coins(s, w, true, off).filter { held(it).signum() > 0 } else coins; val x = list.firstOrNull { it.asset.id == id } ?: list.firstOrNull()
    // The arrival is measured against the balance at the moment of leaving, so that balance has to be fresh.
    LaunchedEffect(x?.asset?.net) { if (x != null) repo.refreshNet(x.asset.net) }

    // Selling ends with a transfer, so without the fee coin there is no point in opening the site yet.
    val stuck = sell && x != null && !x.asset.isNative && FeeCoin.gaps(s, w).any { it.native.net == x.asset.net } && FeeCoin.helps(s, w, x.asset.net)
    Screen(if (sell) tr("Продати", "Sell") else tr("Поповнити", "Top up"), { nav.back() }, bottom = if (x == null) null else { {
        if (!sell) Text(tr("Адреса скопіюється сама. На сайті лише встав її.", "The address is copied for you. Just paste it on the site."), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        if (stuck) BigButton(feeLabel(x.asset.net), { nav.go(FeePage(x.asset.net.name, true)) }, icon = R.drawable.h_arrows_right_left) else BigButton(act(if (sell) tr("Продати", "Sell") else tr("Купити", "Buy"), x.asset.symbol), { when { !sell && !w.backedUp && w.kind == WalletKind.MNEMONIC -> ask = Ask(x, true); sell || !x.preset -> ask = Ask(x, false); else -> start(x, false) } }, icon = if (sell) R.drawable.h_banknotes else R.drawable.h_credit_card)
    } }) {
        if (w.canSign) item("side") { Choice(listOf(false to tr("Купити", "Buy"), true to tr("Продати", "Sell")), sell, { sell = it }) }
        if (x == null) item("none") { if (sell) Empty(R.drawable.h_banknotes, tr("Поки нічого продавати", "Nothing to sell yet"), tr("Тут з'являться монети з твого гаманця.", "Coins from your wallet will show up here.")) else Empty(R.drawable.h_credit_card, tr("Тут нічого купити", "Nothing to buy here"), tr("Для мереж цього гаманця купівлі немає.", "There is nothing on sale for this wallet's networks.")) }
        else {
            item("coins") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { 
                val rest = if (sell) emptyList() else list.filter { it.more }; val first = if (sell) list else list.filter { !it.more || it == x }
                first.chunked(3).forEach { r -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.forEach { k -> Tile(k.asset, if (sell) Fmt.amount(k.asset.amount(held(k))) else k.asset.net.title.removeSuffix(" Smart Chain"), k == x, Modifier.weight(1f)) { id = k.asset.id } }
                repeat(3 - r.size) { Spacer(Modifier.weight(1f)) }
            } }
                if (rest.isNotEmpty()) MoreTile(rest) { all = true }
            } }
            val fee = x.asset.net.native; val feeCoin = coins.firstOrNull { it.asset == fee }
            if (!sell && !aimed && !x.asset.isNative && (s.walletData.balances[fee.id] ?: BigInteger.ZERO) < fee.net.feeFloor) item("fee") { Note(tr("Щоб потім надсилати {0}, потрібно трохи {1} у мережі {2}. Краще купити його першим.", "To send {0} later you need a little {1} on {2}. Better buy it first.", x.asset.symbol, fee.symbol, fee.net.title), Tone.WARN, action = if (feeCoin == null) null else tr("Вибрати ", "Choose ") + fee.symbol) { id = fee.id } }
            if (!sell && x.more) item("eu") { Note(tr("У Євросоюзі {0} карткою зазвичай не продають. Якщо на сайті його немає, купи USDC і обміняй.", "In the EU {0} is usually not sold for a card. If the site does not have it, buy USDC and swap it.", x.asset.symbol)) }
            if (stuck) item("stuck") { Note(tr("Щоб надіслати USDC на продаж, потрібен ETH на комісію. Спершу отримай його тут, потім продаси всю решту.", "Sending USDC for sale takes a little ETH for the fee. Get it here first, then sell all the rest."), Tone.WARN) }
            item("card") { Note(if (sell) tr("Гроші прийдуть на картку в $ або €. Уперше Mercuryo попросить підтвердити особу.", "The money goes to a card in $ or €. The first time, Mercuryo will ask you to confirm your identity.")
                else tr("Плати карткою в $ чи € або через Google Pay. Гривневу картку банк, найімовірніше, відхилить.", "Pay with a card in $ or €, or with Google Pay. A Ukrainian bank will most likely decline a hryvnia card.") + " " + tr("Якщо на сторінці немає Google Pay, відкрий її в іншому браузері: ця кнопка в меню з трьома крапками.", "If the page has no Google Pay, open it in another browser: the button is in the menu with three dots.")) }
        }
    }
    if (all) CoinSheet(coins.filter { it.more }, x, { all = false }, { all = false; Jump.tab = 1; nav.home() }) { id = it.asset.id; all = false }
    val q = ask; val y = q?.coin
    if (q != null && q.phrase) Sheet({ ask = null }, tr("Спершу збережи фразу", "Save your phrase first")) {
        Text(tr("Якщо телефон загубиться, повернути гроші зможуть лише ці слова. Записати їх забирає хвилину.", "If the phone is lost, only these words can bring the money back. Writing them down takes a minute."), color = c.onSurfaceVariant)
        BigButton(tr("Записати зараз", "Write it down now"), { ask = null; nav.go(SecretPage(w.id, true)) }, icon = R.drawable.h_pencil)
        BigButton(tr("Поповнити без цього", "Top up anyway"), { if (q.coin.preset) { ask = null; start(q.coin, false) } else ask = Ask(q.coin, false) }, tonal = true)
    }
    if (q != null && !q.phrase && y != null) Sheet({ ask = null }, if (sell && y.preset) tr("На сайті натисни «Продати»", "On the site, tap “Sell”") else tr("На сайті зміни монету", "Change the coin on the site")) {
        if (!y.preset) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Badge(Net.BITCOIN.native, null, Modifier.weight(1f).alpha(.55f)); HIcon(R.drawable.h_chevron_right, tr("змінити на", "change to")); Badge(y.asset, y.mark, Modifier.weight(1.35f), main = true)
        }
        val named = y.asset.symbol + (y.mark?.let { tr(" з позначкою {0}", " marked {0}", it) } ?: "")
        Text(when {
            sell && y.preset -> tr("Mercuryo відкриється на купівлі. Угорі перемкни на «Продати».", "Mercuryo opens on buying. Switch to “Sell” at the top.")
            sell -> tr("Угорі перемкни на «Продати». Потім торкнись напису BTC і вибери {0}.", "Switch to “Sell” at the top. Then tap BTC and choose {0}.", named)
            else -> tr("Mercuryo завжди відкривається з BTC. Торкнись там напису BTC і вибери {0}. Для іншої монети адреса не підійде.", "Mercuryo always opens with BTC. Tap BTC there and choose {0}. The address will not fit any other coin.", named)
        }, style = MaterialTheme.typography.bodyLarge)
        if (sell && !y.asset.isNative) Note(tr("Щоб продати все, встав суму {0}. Вона скопіюється сама.", "To sell everything, paste the amount {0}. It is copied for you.", plain(y.asset, s)))
        // Repeated here because on a small screen the same note sits below the coins, out of sight.
        val fee = y.asset.net.native
        if (!sell && !aimed && !y.asset.isNative && (s.walletData.balances[fee.id] ?: BigInteger.ZERO) < fee.net.feeFloor) Note(tr("У тебе ще немає {0} у мережі {1}. Без нього {2} не вийде надіслати.", "You have no {0} on {1} yet. Without it {2} cannot be sent.", fee.symbol, fee.net.title, y.asset.symbol), Tone.WARN)
        BigButton(tr("Зрозуміло, відкрити", "Got it, open"), { ask = null; start(y, sell) }, icon = R.drawable.h_arrow_top_right_on_square)
    }
}

/** The whole balance the way a web form takes it: a dot and no spaces. */
private fun plain(a: Asset, s: AppState) = a.amount(s.free(s.wallet!!, a)).stripTrailingZeros().toPlainString()

/** A coin to choose: big enough to hit without looking, with the network spelled out. */
@Composable
private fun Tile(a: Asset, sub: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme; val r by animateDpAsState(if (on) 36.dp else 20.dp, MaterialTheme.motionScheme.fastSpatialSpec(), label = "corner"); val haptic = LocalHapticFeedback.current
    Surface(selected = on, onClick = { if (!on) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); onClick() } }, modifier = modifier.press().semantics { role = Role.RadioButton }, shape = RoundedCornerShape(r), color = if (on) c.primaryContainer else c.surfaceBright, contentColor = if (on) c.onPrimaryContainer else c.onSurface) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 14.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            AssetLogo(a, 40.dp, badge = false); Spacer(Modifier.height(4.dp)); Text(a.symbol, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = if (on) c.onPrimaryContainer else c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The way to the rest: a few of their faces and how many there are. */
@Composable
private fun MoreTile(rest: List<Mercuryo.Coin>, onClick: () -> Unit) { val c = MaterialTheme.colorScheme
    Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = c.secondaryContainer, contentColor = c.onSecondaryContainer) { Row(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) { rest.take(4).forEach { Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(c.secondaryContainer).padding(2.dp)) { AssetLogo(it.asset, 32.dp, badge = false) } } }
        Text(tr("Ще ", "More: ") + plural(rest.size, "монета", "монети", "монет", "coin"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); HIcon(R.drawable.h_chevron_right, size = 18.dp)
    } }
}

@Composable
private fun CoinSheet(list: List<Mercuryo.Coin>, now: Mercuryo.Coin?, onClose: () -> Unit, market: () -> Unit, onPick: (Mercuryo.Coin) -> Unit) = Sheet(onClose, tr("Ще монети", "More coins")) {
    Column(Modifier.heightIn(max = 460.dp).clip(RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState())) { Group { list.forEach { k -> row(k.asset.symbol, k.asset.name + " · " + k.asset.net.title, leading = { AssetLogo(k.asset, 40.dp) }, selected = k == now) { onPick(k) } } } }
    Note(tr("Потрібна інша монета? Знайди її на Ринку, там теж є «Купити».", "Need another one? Find it in the Market, “Buy” is there too."), action = tr("На Ринок", "To the Market")) { market() }
}

/** The coin the way Mercuryo's list shows it. */
@Composable
private fun Badge(a: Asset, mark: String?, modifier: Modifier, main: Boolean = false) = Row(modifier.clip(RoundedCornerShape(20.dp)).background(if (main) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest).padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    val c = if (main) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    AssetLogo(a, 36.dp, badge = false); Column { Text(a.symbol, style = MaterialTheme.typography.titleMedium, color = c); if (mark != null) Text(mark, style = MaterialTheme.typography.labelLarge, color = c) }
}

@Composable
internal fun Big(title: String, text: String?, top: @Composable () -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 28.dp).semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
    Box(Modifier.appear()) { top() }; Spacer(Modifier.height(8.dp)); Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    if (text != null) Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun Buying(d: Deal, s: AppState, w: Wallet, again: () -> Unit) {
    val nav = LocalNav.current; val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current; val a = d.coin.asset; val got = (s.walletData.balances[a.id] ?: BigInteger.ZERO) - d.before; val done = got.signum() > 0
    LaunchedEffect(done) { if (done) haptic.performHapticFeedback(HapticFeedbackType.Confirm) }
    Screen(tr("Поповнити", "Top up"), { nav.back() }, bottom = { val aim = d.aim; if (done && aim != null) BigButton(tr("Далі", "Next"), { deal = null; nav.home(); nav.go(BuyPage(aim)) }, icon = R.drawable.h_arrows_right_left) else if (done) BigButton(tr("Готово", "Done"), { deal = null; nav.home() }, icon = R.drawable.h_check) else BigButton(tr("Купити іншу монету", "Buy another coin"), { deal = null }, tonal = true) }) {
        if (done) item("done") { Big("+" + Fmt.amount(a.amount(got)) + " " + a.symbol, tr("Уже в гаманці", "Already in your wallet")) { AssetLogo(a, 112.dp) } }
        else {
            item("wait") { Big(tr("Чекаю на {0}", "Waiting for {0}", a.symbol), tr("Щойно Mercuryo надішле монети, вони з'являться тут.", "As soon as Mercuryo sends the coins, they will show up here.")) { Box(contentAlignment = Alignment.Center) { ContainedLoadingIndicator(Modifier.size(128.dp)) } } }
            item("do") { Group {
                row(tr("Копіювати адресу ще раз", "Copy the address again"), Fmt.short(w.address(a.net)!!) + " · " + a.net.title, R.drawable.h_document_duplicate) { haptic.performHapticFeedback(HapticFeedbackType.Confirm); copy(ctx, w.address(a.net)!!) }
                row(tr("Відкрити Mercuryo знову", "Open Mercuryo again"), if (d.coin.preset) null else tr("Там вибери ", "Choose ") + a.symbol + (d.coin.mark?.let { " · $it" } ?: ""), R.drawable.h_arrow_top_right_on_square) { again() }
            } }
        }
    }
}

@Composable
private fun Selling(d: Deal, s: AppState, again: () -> Unit) {
    val nav = LocalNav.current; val ctx = LocalContext.current; val a = d.coin.asset
    Screen(tr("Продати", "Sell"), { nav.back() }, bottom = {
        BigButton(act(tr("Надіслати", "Send"), a.symbol), { nav.go(SendPage(a.id, exact = true)) }, icon = R.drawable.h_arrow_up_right); BigButton(tr("Завершити", "Finish"), { deal = null }, tonal = true)
    }) {
        item("wait") { Big(tr("Mercuryo дав адресу?", "Did Mercuryo give an address?"), tr("Скопіюй її на сайті та надішли звідси рівно ту суму, яку він показує.", "Copy it on the site and send exactly the amount it shows from here.")) { AssetLogo(a, 112.dp) } }
        item("do") { Group { if (!a.isNative) row(tr("Копіювати всю суму", "Copy the full amount"), Fmt.amount(a.amount(s.free(s.wallet!!, a))) + " " + a.symbol, R.drawable.h_document_duplicate) { copy(ctx, plain(a, s)) }
            row(tr("Відкрити Mercuryo знову", "Open Mercuryo again"), tr("Там «Продати», монета ", "There: “Sell”, coin ") + a.symbol + (d.coin.mark?.let { " · $it" } ?: ""), R.drawable.h_arrow_top_right_on_square) { again() } } }
        if (d.coin.mark != null) item("net") { Note(tr("Мережа на сайті має бути {0}, інакше монети не дійдуть.", "The network on the site must be {0}, or the coins will be lost.", d.coin.mark), Tone.WARN) }
    }
}
