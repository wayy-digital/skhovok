package ua.skhovok.wallet.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Addresses
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/** A way to get the money that is missing for a request. */
private class Means(val title: String, val sub: String, val icon: Int, val leading: (@Composable () -> Unit)? = null, val swap: Holding? = null, val go: () -> Unit = {})

/** The swap would have to give more than there is. */
private class TooDear : Exception()

/** What of [a] can be swapped, with something left for the network's fee. */
private suspend fun Repo.spare(w: Wallet, a: Asset): BigInteger = (store.now.free(w, a) - if (a.isNative) swapTip(a) else keep(w, a)).max(BigInteger.ZERO)

/** A swap that surely brings [miss] of [to]. The exchange takes its part, so its first answer corrects the guess. */
private suspend fun Repo.cover(w: Wallet, from: Asset, to: Asset, miss: BigInteger): SwapQuote {
    val s = store.now; val most = spare(w, from); val a = s.price(from) ?: throw TooDear(); val b = s.price(to) ?: throw TooDear()
    var give = from.raw(BigDecimal(to.amount(miss).toDouble() * b / a * 1.02).setScale(from.decimals, RoundingMode.UP)).max(BigInteger.ONE)
    repeat(4) { if (give > most) throw TooDear(); val q = SwapApi.quote(from, to, give, w.address(from.net)!!, 0.5); if (q.minimum >= miss) return q; give = give * miss * BigInteger.valueOf(102) / q.minimum.max(BigInteger.ONE) / BigInteger.valueOf(100) + BigInteger.ONE }
    throw TooDear()
}

/** Coins that could cover [miss] of [to], those of the same network first: no bridge, no waiting. */
internal fun covers(s: AppState, w: Wallet, to: Asset, miss: BigInteger): List<Holding> {
    if (!w.canSign || to.net.family != Family.EVM || to.net.test || s.closed(Part.SWAP) != null) return emptyList(); val need = (s.price(to) ?: return emptyList()) * to.amount(miss).toDouble(); val dry = FeeCoin.gaps(s, w).map { it.native.net }
    return s.holdings(w).filter { h -> val a = h.asset; val p = s.price(a); a.id != to.id && a.net.family == Family.EVM && !a.net.test && a.net !in dry && p != null && a.amount((s.free(w, a) - if (a.isNative) swapTip(a) else BigInteger.ZERO).max(BigInteger.ZERO)).toDouble() * p > need * 1.05 }.sortedBy { it.asset.net != to.net }.take(3)
}

/** Who asks, for how much, and how far the money here goes towards it. */
@Composable
internal fun AskedHead(coin: Asset, raw: BigInteger, have: BigInteger?, who: String?, to: String, s: AppState, safe: BigInteger = BigInteger.ZERO, waiting: Boolean = false) {
    val c = MaterialTheme.colorScheme; val ink = c.onPrimaryContainer; val price = s.price(coin)
    val typo = MaterialTheme.typography; val hide = s.settings.hideBalances
    fun sum(x: BigInteger): String { return if (hide) "••••" else Fmt.amount(coin.amount(x), 6) + " " + coin.symbol }
    Panel(color = c.primaryContainer, shape = RoundedCornerShape(36.dp), padding = PaddingValues(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(ink), Alignment.Center) { if (who != null) Text(who.trim().take(1).uppercase(), color = c.primaryContainer, style = typo.titleLarge) else HIcon(R.drawable.h_user, tint = c.primaryContainer) }
            Spacer(Modifier.width(14.dp)); Column { Text(who ?: Fmt.short(to, 6, 4), style = typo.titleLarge, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis); if (who != null) Text(Fmt.short(to, 6, 4), style = typo.bodyMedium, color = ink) }
        }
        Row(Modifier.padding(top = 26.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { FitText(Fmt.amount(coin.amount(raw), 8), typo.displayMedium, color = ink); Text(coin.symbol + (price?.let { " ≈ " + Fmt.money(coin.amount(raw).toDouble() * it, s.settings.currency) } ?: ""), style = typo.titleMedium, color = ink) }
            Spacer(Modifier.width(12.dp)); AssetLogo(coin, 60.dp)
        }
        if (have != null) {
            val part = if (raw.signum() == 0) 1f else (have.toDouble() / raw.toDouble()).toFloat().coerceIn(0f, 1f); val m = Modifier.padding(top = 24.dp, bottom = 12.dp).fillMaxWidth().clearAndSetSemantics {}; val rest = ink.copy(alpha = .24f)
            if (waiting) LinearWavyProgressIndicator(m, color = ink, trackColor = rest) else LinearWavyProgressIndicator({ part }, m, color = ink, trackColor = rest, amplitude = { 1f })
            if (waiting) Text(tr("Обмін триває. Щойно монети прийдуть, тут відкриється оплата.", "The swap is under way. The payment opens here as soon as the coins arrive."), style = typo.bodyLarge, color = ink)
            else if (have >= raw) Text(tr("Після оплати лишиться {0}", "{0} left after the payment", sum(have - raw)), style = typo.bodyLarge, color = ink)
            else FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(tr("Є {0}", "You have {0}", sum(have)), style = typo.bodyLarge, color = ink); Text(tr("Бракує {0}", "Short of {0}", sum(raw - have)), style = typo.titleMedium, color = ink) }
            if (safe.signum() > 0 && !waiting) Text(tr("Ще {0} у сейфі", "{0} more in the safe", sum(safe)), style = typo.bodyMedium, color = ink)
        }
    }
}

/** Somebody asks for money: the coin, the sum and the address are there already. With enough of the coin only the yes is left; without it, the ways to get it. */
@Composable
internal fun AskedScreen(r: SendPage, who: String) {
    val nav = LocalNav.current; val repo = LocalRepo.current; val s by appState(); val w = s.wallet ?: return; val scope = rememberWork(); val c = MaterialTheme.colorScheme
    val a = s.assets(w).firstOrNull { it.id == r.assetId }; val coin = a ?: Net.entries.map { it.native }.plus(Catalog.tokens).firstOrNull { it.id == r.assetId }; val to = coin?.let { Addresses.normalize(it.net.family, r.to.orEmpty()) }; val raw = r.amount?.toBigDecimalOrNull()?.let { coin?.raw(it) }
    LaunchedEffect(coin == null || to == null || raw == null) { if (coin == null || to == null || raw == null) nav.back() }; if (coin == null || to == null || raw == null) return
    val have = s.free(w, coin); val name = s.contacts.firstOrNull { it.address.equals(to, true) }?.name ?: s.wallets.firstOrNull { it.address(coin.net).equals(to, true) }?.name ?: Support.name(to)
    if (a != null && w.canSign && have >= raw) { ReviewStep(SendInput(w, a, to, raw, false), name, { nav.back() }, who); return }

    val here = w.address(coin.net) != null; val miss = (raw - have).max(BigInteger.ZERO); val off by Mercuryo.off.collectAsState()
    var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }; var quote by remember { mutableStateOf<SwapQuote?>(null) }
    // The swap that is on its way. From another network the coins come later than the operation there ends, but not by much.
    var sent by rememberSaveable { mutableStateOf<String?>(null) }; val job = sent?.let { id -> s.walletData.activity.firstOrNull { it.id == id } }; val waiting = sent != null && job?.status != TxStatus.FAILED
    LaunchedEffect(sent, job?.status) { if (sent != null) { if (job?.status == TxStatus.FAILED) { sent = null; err = tr("Обмін не відбувся, усі монети лишилися в тебе. Можна спробувати ще раз.", "The swap did not happen and all your coins are still yours. You can try again.") } else { repeat(if (job?.status == TxStatus.OK) 50 else 300) { delay(6_000); repo.refreshNet(coin.net) }; sent = null } } }
    val sources = remember(s, coin.id, miss) { if (a != null && here) covers(s, w, coin, miss) else emptyList() }
    val ways = buildList {
        sources.forEach { h -> val x = h.asset; val n = s.price(coin)!! * coin.amount(miss).toDouble() / s.price(x)!!
            add(Means(tr("Обміняти {0} на {1}", "Swap {0} for {1}", x.symbol, coin.symbol), "≈ ${Fmt.amount(BigDecimal(n))} ${x.symbol}, ${x.net.title}", R.drawable.h_arrows_right_left, { AssetLogo(x, 40.dp) }, h)) }
        s.wallets.filter { o -> o.id != w.id && o.canSign && !o.address(coin.net).equals(to, true) && o.address(coin.net) != null && coin.net !in s.settings.disabledNets && s.free(o, coin) >= raw }.take(2).forEach { o ->
            add(Means(tr("Заплатити з «{0}»", "Pay from “{0}”", o.name), tr("Там вистачає", "There is enough there"), R.drawable.h_wallet, { WalletMark(o.mark, o.name) }) { repo.store.update { it.copy(currentId = o.id) }; repo.refresh() }) }
        if (a != null && here && w.canSign) {
            if (s.closed(Part.BUY) == null && Mercuryo.coins(s, w, off = off).any { it.asset.id == a.id }) add(Means(tr("Купити карткою", "Buy with a card"), "${a.symbol}, ${a.net.title}", R.drawable.h_credit_card) { nav.go(TopUpPage(a.id)) })
            add(Means(tr("Отримати", "Receive"), tr("З іншого гаманця чи біржі", "From another wallet or an exchange"), R.drawable.h_qr_code) { nav.go(ReceivePage(a.id)) })
        }
    }
    fun take(x: Means) { val h = x.swap; if (h == null) { x.go(); return }; if (busy) return; busy = true; err = null
        scope.launch { try { quote = repo.cover(w, h.asset, coin, miss) } catch (e: CancellationException) { throw e } catch (e: Exception) { err = if (e is TooDear) tr("Цього не вистачить з урахуванням комісій. Обери інший спосіб.", "This is not enough once the fees are taken. Pick another way.") else explain(e) } finally { busy = false } } }
    val best = ways.firstOrNull().takeIf { !waiting }
    Screen(tr("У тебе просять", "You are asked for"), { nav.back() }, large = false, bottom = if (best != null) ({
        if (best.swap != null) Text(tr("Обміняється лише те, чого бракує. Точний курс побачиш до підтвердження.", "Only what is missing gets swapped. You see the exact price before you confirm."), Modifier.fillMaxWidth().padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        BigButton(best.title, { take(best) }, icon = best.icon, busy = busy)
    }) else if (a == null && here && !waiting) ({ BigButton(tr("Відкрити «Мережі»", "Open Networks"), { nav.go(NetworksPage) }) }) else null) {
        item("head") { AskedHead(coin, raw, have.takeIf { a != null && here && w.canSign }, name ?: who.ifBlank { null }, to, s, if (a != null) s.locked(w, a) else BigInteger.ZERO, waiting) }
        err?.let { t -> item("err") { Note(t, Tone.WARN) } }
        when {
            !w.canSign -> item("why") { Note(tr("Цей гаманець лише для перегляду. Обери інший і відкрий запит ще раз.", "This wallet is view only. Pick another one and open the request again."), Tone.WARN) }
            !here -> item("why") { Note(tr("Цей гаманець не працює з мережею {0}. Обери інший і відкрий запит ще раз.", "This wallet does not work with {0}. Pick another one and open the request again.", coin.net.title), Tone.WARN) }
            a == null -> item("why") { Note(tr("Мережу {0} вимкнено в налаштуваннях.", "{0} is switched off in the settings.", coin.net.title), Tone.WARN) }
        }
        val rest = if (waiting) emptyList() else ways.drop(1); if (rest.isNotEmpty()) item("ways") { Group(tr("Або інакше", "Or another way"), Modifier.animateContentSize()) { rest.forEach { x -> row(x.title, x.sub, icon = x.icon, leading = x.leading) { take(x) } } } }
    }
    quote?.let { q -> ActionSheet(tr("Перевір обмін", "Review swap"), EvmAction(w, q.call, TxKind.SWAP, q.from, q.amount, q.to, q.receive, approve = if (q.from.isNative) null else q.amount, promise = q.promise), q, { quote = null }, stay = { sent = it.id }) }
}
