package ua.skhovok.wallet.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Abi
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigDecimal
import java.math.BigInteger

/** The pair and amount survive switching tabs. */
private class SwapForm { var from by mutableStateOf<Asset?>(null); var to by mutableStateOf<Asset?>(null); var text by mutableStateOf(""); var slip by mutableDoubleStateOf(0.5) }
private val form = SwapForm()

/** Lets a page above the tabs ask for one of them. */
object Jump { var tab by mutableStateOf<Int?>(null); /** Straight to the page with everything the app has to say. */ var notices by mutableStateOf(false) }

/** The best pair for getting the coin [cgId]: on the network where the user has something to give for it. Null when it cannot be swapped here. */
fun swapPair(s: AppState, w: Wallet, cgId: String): Pair<Asset, Asset>? {
    if (!w.canSign) return null; val aims = s.assets(w).filter { it.cgId == cgId && it.net.family == Family.EVM && !it.net.test }; if (aims.isEmpty()) return null
    val rich = s.holdings(w).filter { it.raw.signum() > 0 && (it.value ?: 0.0) > 0 && it.asset.net.family == Family.EVM }
    for (h in rich) if (h.asset.cgId != cgId) aims.firstOrNull { it.net == h.asset.net }?.let { return h.asset to it }
    val own = rich.firstOrNull { it.asset.cgId == cgId }?.asset ?: aims[0]; val dollar = Catalog.tokens.first { it.net == own.net && it.symbol == (if (own.symbol == "USDT") "USDC" else "USDT") }
    return if (rich.any { it.asset.id == own.id }) own to dollar else (if (own.isNative) dollar else own.net.native) to own
}
fun openSwap(p: Pair<Asset, Asset>, amount: BigInteger? = null) { form.from = p.first; form.to = p.second; form.text = amount?.let { p.first.amount(it).trimmed(8).toPlainString().replace('.', Fmt.decimal) } ?: ""; Jump.tab = 2 }

/** What stays of a network's own coin to pay for its swap. */
fun swapTip(a: Asset): BigInteger = a.raw(BigDecimal(if (a.net == Net.ETHEREUM) "0.002" else if (a.net == Net.POLYGON) "0.5" else "0.0005"))

@Composable
fun SwapTab() {
    val repo = LocalRepo.current; val s by appState(); val w = s.wallet ?: return; val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme
    val nets = s.netsFor(w).filter { it.family == Family.EVM && !it.test }
    val title: @Composable () -> Unit = { Text(tr("Обмін", "Swap"), Modifier.wide().padding(start = 4.dp, top = 18.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineLarge) }
    if (nets.isEmpty() || !w.canSign) { Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = pad)) { title(); Empty(R.drawable.h_arrows_right_left, tr("Обмін тут недоступний", "Swaps are not available here"), if (!w.canSign) tr("Цей гаманець лише для перегляду.", "This wallet is view only.") else tr("Обмін працює в Ethereum і сумісних мережах. Обери гаманець із такою адресою.", "Swaps work on Ethereum and compatible networks. Pick a wallet with such an address."))
        if (w.canSign) FeeCard(s, w, Modifier.wide(), always = true) }; return }
    // The way to a fee coin stays open: without it money could get stuck.
    s.closed(Part.SWAP)?.let { why -> Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = pad).padding(bottom = tabsRoom() + 24.dp)) { title(); Closed(why); FeeCard(s, w, Modifier.wide(), always = true) }; return }
    LaunchedEffect(w.id, nets) {
        if (form.from == null || form.from!!.net !in nets) form.from = s.holdings(w).firstOrNull { it.asset.net in nets && it.raw.signum() > 0 }?.asset ?: nets.first().native
        if (form.to == null || form.to!!.net !in nets || form.to!!.id == form.from!!.id) form.to = Catalog.tokens.firstOrNull { it.net == form.from!!.net && it.symbol == (if (form.from!!.symbol == "USDT") "USDC" else "USDT") } ?: Catalog.tokens.first { it.net == form.from!!.net && it.symbol == "USDC" }
    }
    val from = form.from ?: return; val to = form.to ?: return; val have = s.free(w, from); val kept = s.locked(w, from)
    val raw = Fmt.parse(form.text)?.let { from.raw(it) } ?: BigInteger.ZERO; val over = raw > have
    var quote by remember { mutableStateOf<SwapQuote?>(null) }; var load by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }; var pick by remember { mutableIntStateOf(0) }; var review by remember { mutableStateOf(false) }; var slipSheet by remember { mutableStateOf(false) }
    // With none of the network's coin the fee comes out of what is being given away, so a little of it stays behind.
    var keep by remember(from.id, w.id) { mutableStateOf(BigInteger.ZERO) }; LaunchedEffect(from.id, w.id, have) { keep = try { repo.keep(w, from) } catch (e: CancellationException) { throw e } catch (e: Exception) { BigInteger.ZERO } }
    val give = if (raw + keep > have && !over) (have - keep).max(BigInteger.ZERO) else raw
    LaunchedEffect(from.id, to.id, give, form.slip, review) {
        if (!review) quote = null; err = null; if (raw.signum() == 0 || review) return@LaunchedEffect; if (give.signum() == 0) { err = explain(WalletError.FeeOverSum(from.net)); return@LaunchedEffect }
        delay(350)
        while (true) { load = true; try { quote = SwapApi.quote(from, to, give, w.address(from.net)!!, form.slip); err = null } catch (e: Exception) { if (e is CancellationException) throw e; quote = null; err = explain(e) } finally { load = false }; delay(30_000) }
    }
    // The exchange itself costs a fee, so with nothing to pay it the way out comes first.
    val gaps = FeeCoin.gaps(s, w); val stuck = s.feeJob?.walletId == w.id || gaps.isNotEmpty(); val short = !from.isNative && have.signum() > 0 && gaps.any { it.native.net == from.net }; val nav = LocalNav.current
    val q = quote?.takeIf { it.from.id == from.id && it.to.id == to.id && it.amount == give }
    val entrance = rememberEntrance(); LazyColumn(Modifier.fillMaxSize().statusBarsPadding().imePadding(), contentPadding = PaddingValues(start = pad, end = pad, bottom = tabsRoom() + 24.dp), horizontalAlignment = Alignment.CenterHorizontally) { moving(entrance) {
        item { title() }
        if (stuck) item("fee") { FeeCard(s, w, Modifier.wide().padding(bottom = 12.dp), net = from.net) }
        item { Column(Modifier.wide()) {
                Side(tr("Віддаєш", "You give"), from, s, RoundedCornerShape(32.dp, 32.dp, 10.dp, 10.dp), { pick = 1 }, footer = { Text(tr("Є ", "Have ") + Fmt.amount(from.amount(have)) + if (kept.signum() > 0) " · " + tr("Ще {0} у сейфі", "{0} more in the safe", Fmt.amount(from.amount(kept))) else "", Modifier.padding(bottom = 26.dp, top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = if (over) c.error else c.onSurfaceVariant) }, header = {
                    listOf(25, 50, 100).forEach { p -> TextButton({ haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        // On a network coin a little stays for the fee.
                        val part = have * BigInteger.valueOf(p.toLong()) / BigInteger.valueOf(100); val keep = if (from.isNative && p == 100) swapTip(from) else BigInteger.ZERO
                        form.text = from.amount((part - keep).max(BigInteger.ZERO)).trimmed(8).toPlainString().replace('.', Fmt.decimal) }, enabled = have.signum() > 0, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if (p == 100) tr("Усе", "All") else "$p%") } }
                }) { BasicTextField(form.text, { t -> if (t.length < 20 && t.count { it == ',' || it == '.' } <= 1 && t.all { it.isDigit() || it == ',' || it == '.' }) form.text = t }, Modifier.fillMaxWidth().semantics { contentDescription = tr("Сума {0}", "{0} amount", from.symbol) }, singleLine = true, textStyle = MaterialTheme.typography.displaySmall.copy(color = if (over) c.error else c.onSurface), cursorBrush = SolidColor(c.primary), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), decorationBox = { f -> if (form.text.isEmpty()) Text("0", style = MaterialTheme.typography.displaySmall, color = c.outline); f() }) }
                // It sits on the border of the two, wherever that is, and the text above ends before it begins.
                Box(Modifier.fillMaxWidth().height(4.dp).zIndex(1f), Alignment.Center) { var turns by remember { mutableIntStateOf(0) }; val angle by animateFloatAsState(turns * 180f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "flip")
                    FilledIconButton({ haptic.performHapticFeedback(HapticFeedbackType.ContextClick); turns++; form.from = to; form.to = from; form.text = "" }, IconButtonDefaults.shapes(), Modifier.requiredSize(56.dp)) { HIcon(R.drawable.h_arrows_up_down, tr("Поміняти місцями", "Flip"), Modifier.graphicsLayer { rotationZ = angle }) } }
                Side(tr("Отримуєш", "You get"), to, s, RoundedCornerShape(10.dp, 10.dp, 32.dp, 32.dp), { pick = 2 }, footer = { q?.toUsd?.let { Text("≈ " + Fmt.money(it * s.rate, s.settings.currency), Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } ?: Spacer(Modifier.height(44.dp)) }) {
                    if (load && q == null) LoadingIndicator(Modifier.size(42.dp)) else FitText(q?.let { Fmt.amount(to.amount(it.receive)) } ?: "0", MaterialTheme.typography.displaySmall, color = if (q == null) c.outline else c.onSurface)
                }
        } }
        if (q != null) item { Panel(Modifier.wide().padding(top = 12.dp)) {
            if (give != raw) Fact(tr("Обміняється", "Will be swapped"), "${Fmt.amount(from.amount(give), 6)} ${from.symbol}", sub = tr("решта лишиться на комісію", "the rest stays for the fee"))
            Fact(tr("Курс", "Rate"), "1 ${from.symbol} ≈ ${Fmt.amount(to.amount(q.receive).divide(from.amount(q.amount), 18, java.math.RoundingMode.DOWN))} ${to.symbol}"); Fact(tr("Маршрут", "Route"), q.provider, sub = if (from.net != to.net) "${from.net.title} → ${to.net.title}" else from.net.title)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { slipSheet = true }) { Fact(tr("Допустиме відхилення", "Slippage limit"), Fmt.rate(form.slip), sub = tr("Змінити", "Change"), color = c.primary) }
            Ours(q, s)
            q.loss(s)?.takeIf { it > 0.01 }?.let { Fact(tr("Втрати на курсі та комісіях", "Lost to rate and fees"), Fmt.rate(it), color = if (it > 3) c.error else androidx.compose.ui.graphics.Color.Unspecified) }
        } }
        err?.let { e -> item { Note(e, Tone.WARN, Modifier.wide().padding(top = 12.dp)) } }
        item { if (short) BigButton(feeLabel(from.net), { nav.go(FeePage(from.net.name)) }, Modifier.wide().padding(top = 16.dp), icon = R.drawable.h_bolt) else BigButton(if (raw.signum() == 0) tr("Введи суму", "Enter an amount") else if (over) tr("Недостатньо {0}", "Not enough {0}", from.symbol) else tr("Переглянути обмін", "Review swap"), { review = true }, Modifier.wide().padding(top = 16.dp), enabled = q != null && !over) }
        if (!stuck && (from.isNative || s.free(w, from.net.native) >= FeeCoin.enough(from.net) || Payer.coin(s, w, from.net, from) == null)) item("fee") { FeeCard(s, w, Modifier.wide().padding(top = 16.dp), always = true, net = from.net) }
        item { Text(tr("Маршрути шукає LI.FI. Його комісія й комісія Сховку вже враховані в сумі, яку ти отримаєш.", "LI.FI finds the routes. Its fee and Skhovok's are already counted in what you get."), Modifier.wide().padding(top = 14.dp, start = 8.dp, end = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
    } }
    if (pick != 0) AssetPicker(w, nets, if (pick == 1) from.net else to.net, pick == 1, { pick = 0 }) { a -> if (pick == 1) { if (a.id == to.id) form.to = from; form.from = a; form.text = "" } else { if (a.id == from.id) form.from = to; form.to = a }; pick = 0 }
    if (slipSheet) Sheet({ slipSheet = false }, tr("Допустиме відхилення", "Slippage limit")) { Text(tr("Якщо курс зміниться сильніше, обмін не відбудеться, а комісію мережі буде витрачено.", "If the price moves more than this, the swap fails and the network fee is spent."), color = c.onSurfaceVariant); Choice(listOf(0.3 to Fmt.rate(.3), 0.5 to Fmt.rate(.5), 1.0 to "1%", 3.0 to "3%"), form.slip, { form.slip = it; slipSheet = false }) }
    if (review && q != null) ActionSheet(tr("Перевір обмін", "Review swap"), EvmAction(w, q.call, TxKind.SWAP, from, q.amount, to, q.receive, approve = if (from.isNative) null else q.amount, promise = q.promise), q, { review = false }) { form.text = "" }
}

/** What Skhovok earns on this swap, said before it is signed. */
@Composable
private fun Ours(q: SwapQuote, s: AppState) { if (q.ours.signum() > 0) { val v = q.from.amount(q.ours); Fact(tr("Комісія Сховку, {0}", "Skhovok's fee, {0}", Fmt.rate(Cut.percent(Cut.SWAP))), "${Fmt.amount(v, 6)} ${q.from.symbol}", sub = s.price(q.from)?.let { Fmt.money(it * v.toDouble(), s.settings.currency) }) } }

@Composable
private fun Side(label: String, a: Asset, s: AppState, shape: RoundedCornerShape, onPick: () -> Unit, footer: @Composable RowScope.() -> Unit, header: @Composable RowScope.() -> Unit = {}, field: @Composable () -> Unit) = Panel(shape = shape, padding = PaddingValues(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)) {
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant); header() }
    Row(Modifier.heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { field() }; Spacer(Modifier.width(8.dp))
        Surface(onPick, shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) { Row(Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { AssetLogo(a, 36.dp); Spacer(Modifier.width(10.dp)); Column { Text(a.symbol, style = MaterialTheme.typography.titleMedium, maxLines = 1); Text(a.net.title.substringBefore(" Smart"), style = MaterialTheme.typography.bodySmall, maxLines = 1) }; Spacer(Modifier.width(6.dp)); HIcon(R.drawable.h_chevron_down, tr("Обрати токен", "Pick a token"), size = 16.dp) } } }
    Row(verticalAlignment = Alignment.CenterVertically, content = footer)
}

@Composable
fun AssetPicker(w: Wallet, nets: List<Net>, start: Net, owned: Boolean, onClose: () -> Unit, onPick: (Asset) -> Unit) {
    val repo = LocalRepo.current; val s by appState(); var net by remember { mutableStateOf(start) }; var q by remember { mutableStateOf("") }; var found by remember { mutableStateOf<List<Asset>?>(null) }; val scope = rememberWork()
    LaunchedEffect(net) { runCatching { repo.tokens.of(net) } }; LaunchedEffect(q, net) { found = null; if (q.isNotBlank()) { delay(300); found = runCatching { repo.searchTokens(net, q) }.getOrDefault(emptyList()) } }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(true), containerColor = MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.fillMaxHeight(.92f).padding(horizontal = pad)) {
        Text(tr("Обери токен", "Pick a token"), style = MaterialTheme.typography.headlineSmall); SearchField(q, { q = it }, tr("Назва, символ або адреса контракту", "Name, symbol or contract address"), Modifier.padding(vertical = 12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { nets.forEach { n -> FilterChip(net == n, { net = n }, { Text(n.title.substringBefore(" Smart")) }, leadingIcon = { NetLogo(n, 20.dp) }) } }
        val mine = s.holdings(w).filter { it.asset.net == net }.associateBy { it.asset.id }
        val list = found ?: if (q.isBlank()) (mine.values.filter { it.raw.signum() > 0 }.map { it.asset } + net.native + Catalog.tokens.filter { it.net == net } + s.customAssets.filter { it.net == net }).distinctBy { it.id } else null
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp)) {
            if (list == null) item { Loading() } else if (list.isEmpty()) item { Empty(R.drawable.h_magnifying_glass, tr("Токен не знайдено", "Token not found"), tr("Перевір мережу або встав адресу контракту.", "Check the network or paste the contract address.")) }
            else itemsIndexed(list, key = { _, a -> a.id }) { i, a -> Column { SegmentedListItem({ if (a.id !in Catalog.byId && !a.isNative) { repo.addToken(a); scope.launch { repo.refreshNow() } }; onPick(a) }, ListItemDefaults.segmentedShapes(i, list.size), verticalAlignment = Alignment.CenterVertically, colors = rowColors(), leadingContent = { AssetLogo(a, 40.dp, badge = false) }, supportingContent = { Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, trailingContent = { mine[a.id]?.takeIf { it.raw.signum() > 0 }?.let { Money(it, s) } }) { Text(a.symbol) }; Spacer(Modifier.height(2.dp)) } }
        }
    } }
}

/** Confirmation for a contract action (exchange, deposit, withdrawal), and its progress. */
@Composable
fun ActionSheet(title: String, a: EvmAction, q: SwapQuote?, onClose: () -> Unit, note: String? = null, /** The page that asked for this goes on by itself, so nobody is taken away from it. */ stay: ((Tx) -> Unit)? = null, onSent: () -> Unit = {}) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val scope = rememberWork(); val c = MaterialTheme.colorScheme; val net = a.call.net
    var fees by remember { mutableStateOf<List<Fee>?>(null) }; var speed by remember { mutableStateOf(Speed.NORMAL) }; var err by remember { mutableStateOf<String?>(null) }; var stage by remember { mutableStateOf<String?>(null) }; var needs by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { try {
        repo.quote(a).let { needs = it.second; fees = it.first }
    } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) } }
    val busy = stage != null
    Sheet({ if (!busy) onClose() }, title) {
        Panel(color = c.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { AssetLogo(a.asset, 40.dp); Spacer(Modifier.width(12.dp)); Text((if (a.kind == TxKind.WITHDRAW) "+" else "\u2212") + (if (a.amount == Abi.MAX) tr("усе", "all") else Fmt.amount(a.asset.amount(a.amount), 6)) + " ${a.asset.symbol}", style = MaterialTheme.typography.titleLarge, color = c.onPrimaryContainer) }
            if (a.toAsset != null && a.toAmount != null) { HIcon(R.drawable.h_arrow_down, modifier = Modifier.padding(start = 10.dp, top = 8.dp, bottom = 8.dp), size = 20.dp, tint = c.onPrimaryContainer); Row(verticalAlignment = Alignment.CenterVertically) { AssetLogo(a.toAsset, 40.dp); Spacer(Modifier.width(12.dp)); Text("≈ +${Fmt.amount(a.toAsset.amount(a.toAmount), 6)} ${a.toAsset.symbol}", style = MaterialTheme.typography.titleLarge, color = c.onPrimaryContainer) } } }
        if (q != null) Panel(padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) { Fact(tr("Отримаєш щонайменше", "You get at least"), "${Fmt.amount(q.to.amount(q.minimum), 6)} ${q.to.symbol}"); if (q.extra.signum() > 0) Fact(tr("Разом із викликом піде", "Sent with the call"), "${Fmt.amount(net.native.amount(q.extra), 8)} ${net.symbol}"); if (q.seconds > 0) Fact(tr("Час", "Time"), Fmt.duration(q.seconds)); Ours(q, s) }
        q?.loss(s)?.takeIf { it > 3 }?.let { Note(tr("Ти втратиш близько {0} вартості. Спробуй меншу суму або іншу пару.", "You will lose about {0} of the value. Try a smaller amount or another pair.", Fmt.rate(it)), Tone.DANGER) }
        if (note != null) Note(note)
        if (needs) Note(tr("Спочатку контракт отримає дозвіл рівно на цю суму, потім пройде сама операція. Комісію мережі буде сплачено двічі.", "First the contract is allowed to use exactly this amount, then the action runs. The network fee is paid twice."))
        when { fees != null -> FeePicker(fees!!, speed, net, s, ours = q != null && q.ours.signum() > 0) { if (!busy) speed = it }; err == null -> Loading() }
        err?.let { Note(it, Tone.DANGER) }
        if (stage == "approve") Text(tr("Крок 1 з 2: чекаємо на дозвіл…", "Step 1 of 2: waiting for the approval…"), color = c.onSurfaceVariant) else if (stage == "main" && needs) Text(tr("Крок 2 з 2: надсилаю…", "Step 2 of 2: sending…"), color = c.onSurfaceVariant)
        HoldButton(tr("Утримуй, щоб підтвердити", "Hold to confirm"), { scope.launch {
            if (s.settings.confirmEverySend && !auth.ask(title)) return@launch
            stage = "start"; err = null
            repo.scope.launch { try {
                // A quote older than a minute is refreshed, and a worse one is not accepted silently.
                val act = if (q != null && System.currentTimeMillis() - q.at > 60_000) { val n = SwapApi.quote(q.from, q.to, q.amount, a.wallet.address(net)!!, q.slippage); if (n.receive < q.minimum) throw WalletError.Rejected(tr("курс погіршився, онови обмін", "the price got worse, refresh the swap")); if (n.extra > q.extra) throw WalletError.FeeJumped(); a.copy(call = n.call, toAmount = n.receive, promise = n.promise) } else a
                val t = repo.execute(act, speed, fees!!.first { it.speed == speed }) { stage = it }; onSent(); if (stay != null) { stay(t); onClose() } else { onClose(); nav.home(); nav.go(TxPage(t.id)) }
            } catch (e: Exception) { err = explain(e); stage = null } }
        } }, enabled = fees != null, busy = busy)
    }
}

// ---------------------------------------------------------------- earn

private var offersCache by mutableStateOf<List<EarnOffer>>(emptyList())
/** What lies in deposits, by the owner's address, so that a page opens with what was known a moment ago. */
private val heldCache = mutableStateMapOf<String, Map<String, BigInteger>>()
class Deposits(val offers: List<EarnOffer>, private val pos: Map<String, BigInteger>, val load: Boolean) { fun held(o: EarnOffer): BigInteger = pos[o.id] ?: BigInteger.ZERO; val mine = offers.filter { held(it).signum() > 0 } }
@Composable
fun rememberDeposits(s: AppState, w: Wallet): Deposits { val repo = LocalRepo.current; val me = w.addresses[Family.EVM]; var load by remember { mutableStateOf(me != null && offersCache.isEmpty()) }
    LaunchedEffect(w.id) { if (me != null) { offersCache = repo.earn.offers(s.nets).ifEmpty { offersCache }; load = false; val was = heldCache[me].orEmpty(); /* A network that is silent changes nothing. */ heldCache[me] = was + repo.earn.positions(offersCache, me) } else load = false }
    return Deposits(offersCache, me?.let { heldCache[it] }.orEmpty(), load) }

@Composable
fun EarnScreen() {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme; val me = w.addresses[Family.EVM]; val d = rememberDeposits(s, w); val load = d.load; val mine = d.mine
    Screen(tr("Депозит", "Deposit"), { nav.back() }) {
        if (me == null) item { Empty(R.drawable.h_banknotes, tr("Потрібна адреса Ethereum", "An Ethereum address is needed"), tr("Депозити працюють у Ethereum і сумісних мережах.", "Deposits work on Ethereum and compatible networks.")) }
        else if (load) item { Loading() } else if (offersCache.isEmpty()) item { Note(tr("Ставки не завантажились. Перевір інтернет і відкрий сторінку ще раз.", "Rates did not load. Check the internet and reopen this page."), Tone.WARN) }
        if (mine.isNotEmpty()) item { Group(tr("Працює зараз", "Working now")) { mine.forEach { o -> val v = o.asset.amount(d.held(o)); row(if (s.settings.hideBalances) "••••" else "${Fmt.amount(v)} ${o.asset.symbol}", "${if (o.kind == EarnOffer.Kind.LIDO) "Lido" else "Aave"} · ${o.asset.net.title}", leading = { AssetLogo(o.asset, 42.dp) }, trailing = { Text(Fmt.rate(o.apy), style = MaterialTheme.typography.titleMedium, color = c.primary) }) { nav.go(EarnDeal(o.id)) } } } }
        val best = offersCache.filter { it.kind == EarnOffer.Kind.AAVE }; val lido = offersCache.firstOrNull { it.kind == EarnOffer.Kind.LIDO }
        if (lido != null) item { Group(tr("Стейкінг", "Staking")) { offer(lido, s, nav) } }
        if (best.isNotEmpty()) item { Group(tr("Депозити в доларових монетах", "Dollar coin deposits")) { best.forEach { offer(it, s, nav) } } }
        if (offersCache.isNotEmpty()) item { Note(tr("Ставка плаває і не гарантована. Гроші лежать у контрактах Lido та Aave: якщо контракт зламають, їх можна втратити.", "Rates float and are not guaranteed. The money sits in Lido and Aave contracts: if one is hacked, it can be lost.")) }
    }
}
private fun GroupScope.offer(o: EarnOffer, s: AppState, nav: Navigator) = row(o.asset.symbol, "${if (o.kind == EarnOffer.Kind.LIDO) "Lido" else "Aave"} · ${o.asset.net.title}", leading = { AssetLogo(o.asset, 42.dp) }, trailing = { Column(horizontalAlignment = Alignment.End) { Text(Fmt.rate(o.apy), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary); Text(tr("на рік", "per year"), style = MaterialTheme.typography.bodySmall) } }) { nav.go(EarnDeal(o.id)) }

@Composable
fun EarnDealScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val ctx = LocalContext.current; val o = offersCache.firstOrNull { it.id == id }; LaunchedEffect(o == null) { if (o == null) nav.back() }; if (o == null) return
    val me = w.addresses[Family.EVM] ?: return; var put by remember { mutableStateOf(true) }; var text by remember { mutableStateOf("") }; var held by remember { mutableStateOf(BigInteger.ZERO) }; var act by remember { mutableStateOf<EvmAction?>(null) }; val lido = o.kind == EarnOffer.Kind.LIDO; val c = MaterialTheme.colorScheme; /* What is there can always be taken back. */ val shut = s.closed(Part.EARN)
    LaunchedEffect(id) { held = repo.earn.positions(listOf(o), me)[o.id] ?: BigInteger.ZERO }
    val have = if (put) s.free(w, o.asset) else held; val raw = Fmt.parse(text)?.let { o.asset.raw(it) } ?: BigInteger.ZERO; val price = s.price(o.asset); val units = o.asset.amount(raw).toDouble()
    Screen(if (lido) tr("Стейкінг ETH", "ETH staking") else tr("Депозит {0}", "{0} deposit", o.asset.symbol), { nav.back() }, subtitle = "${if (lido) "Lido" else "Aave"} · ${o.asset.net.title}", bottom = {
        if (lido && !put) BigButton(tr("Відкрити Lido", "Open Lido"), { openWeb(ctx, "https://stake.lido.fi/withdrawals/request") }, icon = R.drawable.h_arrow_top_right_on_square)
        else BigButton(if (put) tr("Далі", "Next") else tr("Зняти", "Withdraw"), {
            val all = !put && raw >= held
            act = if (put) EvmAction(w, repo.earn.deposit(o, raw, me), if (lido) TxKind.STAKE else TxKind.SUPPLY, o.asset, raw, approve = if (lido) null else raw) else EvmAction(w, repo.earn.withdraw(o, if (all) Abi.MAX else raw, me), TxKind.WITHDRAW, o.asset, if (all) held else raw)
        }, enabled = raw.signum() > 0 && raw <= have && w.canSign && (!put || shut == null))
    }) {
        item { Panel(color = c.primaryContainer) { Text(Fmt.rate(o.apy), style = MaterialTheme.typography.displayMedium, color = c.onPrimaryContainer); Text(tr("на рік за поточною ставкою", "a year at the current rate"), color = c.onPrimaryContainer); if (held.signum() > 0) Text(tr("Уже працює: {0} {1}", "Already working: {0} {1}", Fmt.amount(o.asset.amount(held)), o.asset.symbol), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium, color = c.onPrimaryContainer) } }
        if (held.signum() > 0) item { Choice(listOf(true to tr("Покласти", "Deposit"), false to tr("Зняти", "Withdraw")), put, { put = it; text = "" }) }
        if (put && shut != null) item { Note(shut, Tone.WARN, title = tr("Тимчасово недоступно", "Not available for now")) }
        if (lido && !put) item { Note(tr("Вивід stETH триває від одного до кількох днів. Найпростіше обміняти stETH на ETH у вкладці «Обмін», це миттєво. Або подай заявку на сайті Lido.", "Withdrawing stETH takes from one to several days. The easiest way is to swap stETH for ETH in the Swap tab, which is instant. Or make a request on the Lido site.")) }
        else item { Field(text, { text = it }, tr("Сума, {0}", "Amount, {0}", o.asset.symbol), error = if (raw > have) tr("Доступно лише {0}", "Only {0} available", Fmt.amount(o.asset.amount(have))) else null, hint = tr("Доступно {0}", "{0} available", Fmt.amount(o.asset.amount(have))), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), trailing = { TextButton({ val keep = if (put && lido) o.asset.raw(BigDecimal("0.003")) else BigInteger.ZERO; text = o.asset.amount((have - keep).max(BigInteger.ZERO)).stripTrailingZeros().toPlainString().replace('.', Fmt.decimal) }) { Text(tr("Усе", "All")) } }) }
        if (put && units > 0 && price != null) item { Panel { Fact(tr("За місяць", "In a month"), "≈ " + Fmt.money(units * price * o.apy / 1200, s.settings.currency)); Fact(tr("За рік", "In a year"), "≈ " + Fmt.money(units * price * o.apy / 100, s.settings.currency)) } }
        item { Panel { Text(tr("Як це працює", "How it works"), style = MaterialTheme.typography.titleMedium); Text(if (lido) tr("ETH допомагає підтверджувати блоки Ethereum. Натомість ти отримуєш stETH, його кількість потроху росте щодня.", "Your ETH helps confirm Ethereum blocks. You get stETH in return, and its amount grows a little every day.") else tr("Монети беруть у позику інші люди під заставу й платять відсотки. Зняти можна будь-коли, якщо в пулі є вільні кошти.", "Other people borrow the coins against collateral and pay interest. You can withdraw any time while the pool has free funds."), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } }
    }
    act?.let { a -> ActionSheet(if (put) tr("Перевір депозит", "Review deposit") else tr("Перевір зняття", "Review withdrawal"), a, null, { act = null }) }
}
