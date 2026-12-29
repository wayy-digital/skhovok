package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigInteger

/** Where the coin [k] can be got for USDC. Null while it is not known yet. */
@Composable
fun places(k: Coin?, s: AppState): List<Asset>? { val repo = LocalRepo.current; val w = s.wallet; val on = k != null && w != null && AnyCoin.fits(s, w); var got by remember(k?.id) { mutableStateOf<List<Asset>?>(null) }
    LaunchedEffect(k?.id, on) { if (on) while (got == null) { try { got = repo.anyCoin.places(k!!) } catch (e: CancellationException) { throw e } catch (e: Exception) { kotlinx.coroutines.delay(20_000) } } }
    return if (k == null) null else if (!on) emptyList() else got?.filter { it.net !in s.settings.disabledNets }
}

/** A coin that Mercuryo does not sell: USDC for a card first, then the exchange. The screen always knows which step is next. */
@Composable
fun BuyScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val board by repo.market.board.collectAsState(); val k = board?.find(id); val c = MaterialTheme.colorScheme
    val usdc = AnyCoin.from; val eth = usdc.net.native; val have = s.free(w, usdc); val where = places(k, s)
    val paid = have >= LEAST; val fee = s.free(w, eth) >= usdc.net.feeFloor || Payer.coin(s, w, usdc.net, usdc) != null; val trial = if (paid) have else usdc.raw(java.math.BigDecimal(50))
    var q by remember { mutableStateOf<SwapQuote?>(null) }; var err by remember { mutableStateOf<String?>(null) }; var n by remember { mutableIntStateOf(0) }
    (s.closed(Part.SWAP) ?: s.closed(Part.BUY))?.let { why -> Screen(tr("Купити ", "Buy ") + (k?.symbol ?: ""), { nav.back() }) { item { Closed(why) } }; return }
    LaunchedEffect(Unit) { repo.refreshNet(usdc.net) }
    LaunchedEffect(where, trial, n) { if (!where.isNullOrEmpty()) { err = null; try { q = repo.anyCoin.quote(where, trial, w.address(usdc.net)!!); if (q == null) err = tr("Зараз ніхто не міняє USDC на цю монету. Спробуй пізніше.", "Nobody swaps USDC for this coin right now. Try later.") } catch (e: CancellationException) { throw e } catch (e: Exception) { q = null; err = explain(e) } } }
    val to = q?.to; val sym = k?.symbol ?: ""
    Screen(tr("Купити ", "Buy ") + sym, { nav.back() }, bottom = if (k == null || err != null || where?.isEmpty() == true) null else { {
        if (!paid) BigButton(tr("Купити USDC", "Buy USDC"), { nav.go(TopUpPage(usdc.id, id)) }, enabled = q != null, icon = R.drawable.h_credit_card)
        else if (!fee) { if (FeeCoin.helps(s, w, usdc.net)) BigButton(feeLabel(usdc.net), { nav.go(FeePage(usdc.net.name, true)) }, icon = R.drawable.h_arrows_right_left) else BigButton(tr("Купити ETH", "Buy ETH"), { nav.go(TopUpPage(eth.id)) }, icon = R.drawable.h_credit_card) }
        else BigButton(tr("Обміняти на ", "Swap for ") + sym, { to?.let { repo.addToken(it); openSwap(usdc to it, have); nav.home() } }, enabled = to != null, icon = R.drawable.h_arrows_right_left)
        if (paid) BigButton(tr("Докупити USDC", "Buy more USDC"), { nav.go(TopUpPage(usdc.id, id)) }, tonal = true)
    } }) {
        if (k == null) { item("wait") { Text(tr("Дізнаюся ціну…", "Getting the price…"), color = c.onSurfaceVariant) }; return@Screen }
        item("top") { Big(when { q != null -> tr("За ", "For ") + Fmt.amount(usdc.amount(q!!.amount).trimmed(2)) + " USDC ≈ " + Fmt.amount(q!!.to.amount(q!!.receive)) + " " + sym; err != null || where?.isEmpty() == true -> k.name; else -> tr("Шукаю шлях…", "Looking for a way…") },
            q?.let { x -> tr("Обмін забере ", "The swap takes ") + (x.loss(s)?.takeIf { it > .01 }?.let { "≈ " + Fmt.rate(it) } ?: tr("менше цента", "less than a cent")) + tr(". Комісія Mercuryo за картку окремо.", ". Mercuryo's card fee is separate.") }) { Logo(k.image, k.symbol, c.secondary, 96.dp) } }
        if (where?.isEmpty() == true) item("none") { Note(tr("Цю монету через USDC купити не можна.", "This coin cannot be bought through USDC."), Tone.WARN) }
        err?.let { e -> item("err") { Note(e, Tone.WARN, action = tr("Спробувати ще", "Try again")) { n++ } } }
        if (err == null && where?.isEmpty() != true) item("steps") { Panel {
            Step(1, paid, !paid, tr("USDC карткою", "USDC with a card"), if (paid) tr("Є ", "You have ") + (if (s.settings.hideBalances) "••••" else Fmt.amount(usdc.amount(have))) + " USDC" else tr("Мережа Base, купівля в Mercuryo", "On Base, bought at Mercuryo"))
            Step(2, fee, paid && !fee, tr("Трохи ETH на комісію", "A little ETH for the fee"), if (s.free(w, eth) >= usdc.net.feeFloor) tr("Уже є", "Already there") else tr("Застосунок візьме його з USDC", "The app takes it from the USDC"))
            Step(3, false, paid && fee, tr("Обмін на ", "Swap for ") + sym, to?.let { tr("Прийде в мережі ", "Arrives on ") + it.net.title } ?: "…")
        } }
        q?.loss(s)?.takeIf { it > 3 }?.let { item("loss") { Note(tr("На цьому обміні багато губиться. Спробуй більшу суму або іншу монету.", "This swap loses a lot. Try a larger amount or another coin."), Tone.WARN) } }
        if (to != null && to.net != usdc.net && (s.walletData.balances[to.net.native.id] ?: BigInteger.ZERO) < to.net.feeFloor) item("gas") { Note(tr("Щоб потім надіслати чи продати {0}, знадобиться трохи {1} у мережі {2}.", "To send or sell {0} later you will need a little {1} on {2}.", sym, to.net.symbol, to.net.title)) }
        val other = to?.let { t -> if (paid) null else s.holdings(w).filter { it.asset.net.family == ua.skhovok.wallet.core.Family.EVM && !it.asset.net.test && it.asset.id != t.id && it.asset.id != usdc.id && (it.value ?: 0.0) > s.rate }.maxByOrNull { it.value ?: 0.0 } }
        if (other != null) item("other") { Group { row(tr("Обміняти {0}, що вже є", "Swap the {0} you have", other.asset.symbol), tr("Без картки, ", "No card, ") + other.asset.net.title, leading = { AssetLogo(other.asset, 40.dp) }) { repo.addToken(to); openSwap(other.asset to to); nav.home() } } }
    }
}

/** Less than this is not worth a swap. */
private val LEAST = BigInteger.valueOf(2_000_000)

@Composable
private fun Step(n: Int, done: Boolean, now: Boolean, title: String, text: String) { val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) { stateDescription = if (done) tr("Зроблено", "Done") else if (now) tr("Зараз", "Now") else tr("Далі", "Later") }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(if (now) MaterialShapes.Cookie9Sided.toShape() else CircleShape).background(if (done) c.primaryContainer else if (now) c.primary else c.surfaceContainerHighest), Alignment.Center) { if (done) HIcon(R.drawable.h_check, size = 18.dp, tint = c.onPrimaryContainer) else Text("$n", style = MaterialTheme.typography.titleMedium, color = if (now) c.onPrimary else c.onSurfaceVariant) }
        Column { Text(title, style = MaterialTheme.typography.titleMedium, color = if (done || now) c.onSurface else c.onSurfaceVariant); Text(text, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
    }
}
