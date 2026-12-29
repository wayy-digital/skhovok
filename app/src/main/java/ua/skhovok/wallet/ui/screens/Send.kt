package ua.skhovok.wallet.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

/** Text read by the scanner for the screen that opened it. */
object Scanned { var text by mutableStateOf<String?>(null) }

private enum class Step { ASSET, TO, AMOUNT, REVIEW }

@Composable
fun SendScreen(r: SendPage) {
    if (r.asked != null) { AskedScreen(r, r.asked); return }
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val list = s.holdings(w)
    // Everything typed survives a visit to another page and back.
    var assetId by rememberSaveable { mutableStateOf(r.assetId?.takeIf { id -> s.assets(w).any { it.id == id } }) }; val asset = assetId?.let { id -> s.assets(w).firstOrNull { it.id == id } }
    var step by rememberSaveable { mutableStateOf(if (asset == null) Step.ASSET else Step.TO) }; val firstStep = rememberSaveable { step }
    var to by rememberSaveable { mutableStateOf("") }; var name by rememberSaveable { mutableStateOf<String?>(null) }; var typed by rememberSaveable { mutableStateOf(r.amount?.replace('.', Fmt.decimal) ?: "") }; var fiat by rememberSaveable { mutableStateOf(false) }; var max by rememberSaveable { mutableStateOf(false) }
    fun back() { when (step) { firstStep -> nav.back(); Step.REVIEW -> step = Step.AMOUNT; Step.AMOUNT -> step = Step.TO; else -> step = Step.ASSET } }
    BackHandler(step != firstStep) { back() }
    val a = asset; val price = a?.let { s.price(it) }
    val units: BigDecimal? = Fmt.parse(typed)?.let { v -> if (fiat && price != null && price > 0) v.divide(BigDecimal(price), a.decimals, RoundingMode.DOWN) else v }
    val raw = if (a == null) null else if (max) s.free(w, a) else units?.let { a.raw(it) }

    AnimatedContent(step, transitionSpec = { val d = if (targetState > initialState) 1 else -1; (slideInHorizontally { d * it / 3 } + fadeIn()) togetherWith (slideOutHorizontally { -d * it / 3 } + fadeOut()) }, label = "send") { st ->
        when (st) {
            Step.ASSET -> Screen(tr("Що надіслати", "What to send"), ::back) {
                // With the recipient known, only the coins of that address's networks can go there.
                val only = r.to?.let { Addresses.detect(it) }; val any = list.filter { it.raw.signum() > 0 }; val have = any.filter { only == null || it.asset.net.family == only }
                item { if (have.isEmpty() && any.isNotEmpty()) Empty(R.drawable.h_wallet, tr("Немає монет для цієї адреси", "No coins for this address"), tr("Вона приймає лише монети мережі {0}.", "It takes only {0} coins.", familyName(only!!)), action = tr("Поповнити", "Top up")) { nav.replace(TopUpPage()) }
                    else if (have.isEmpty()) Empty(R.drawable.h_wallet, tr("Поки нічого надсилати", "Nothing to send yet"), tr("Спершу поповни гаманець.", "Fund the wallet first."), action = tr("Поповнити", "Top up")) { nav.replace(TopUpPage()) }
                    else Group { have.forEach { h -> row(h.asset.symbol, h.asset.net.title, leading = { AssetLogo(h.asset, 42.dp) }, trailing = { Money(h, s) }) { assetId = h.asset.id; step = Step.TO } } } }
            }
            Step.TO -> if (a != null) ToStep(a, w, r.to, ::back) { addr, n -> to = addr; name = n; step = Step.AMOUNT }
            Step.AMOUNT -> if (a != null) AmountStep(a, s, to, r.exact || r.amount != null, typed, fiat, max, raw, units, { typed = it; max = false }, { fiat = it }, { max = true }, ::back) { step = Step.REVIEW }
            Step.REVIEW -> if (a != null && raw != null) ReviewStep(SendInput(w, a, to, raw, max), name, ::back, exact = r.exact || r.amount != null)
        }
    }
}

@Composable
fun Money(h: Holding, s: AppState) = Column(horizontalAlignment = Alignment.End) {
    Text(if (s.settings.hideBalances) "••••" else Fmt.amount(h.amount), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    if (h.value != null) Text(if (s.settings.hideBalances) "••••" else Fmt.money(h.value, s.settings.currency), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ToStep(a: Asset, w: Wallet, preset: String?, back: () -> Unit, next: (String, String?) -> Unit) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val ctx = LocalContext.current; val f = a.net.family
    var text by remember { mutableStateOf(preset ?: "") }; var ens by remember { mutableStateOf<String?>(null) }; var looking by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }
    fun take(raw: String) { val t = ua.skhovok.wallet.data.CardCode.open(raw)?.text ?: raw; val l = PaymentLink.parse(t); text = if (l != null && (l.family == f)) l.address else t.trim() }
    LaunchedEffect(Scanned.text) { Scanned.text?.let { take(it); Scanned.text = null } }
    val direct = Addresses.normalize(f, text)
    LaunchedEffect(text) {
        ens = null; err = null
        if (direct != null || text.isBlank()) return@LaunchedEffect
        delay(450)
        if (f == Family.EVM && text.contains('.') && text.length > 4) { looking = true; ens = runCatching { repo.evm.resolveEns(text.trim()) }.getOrNull(); looking = false; if (ens == null) err = tr("Ім'я не знайдено.", "Name not found.") }
        else if (text.length > 8) { val other = Addresses.detect(text); err = if (other != null) tr("Це адреса {0}. Для {1} потрібна адреса мережі {2}.", "This is a {0} address. {1} needs a {2} address.", familyName(other), a.symbol, a.net.title) else tr("Адреса неправильна. Перевір, чи вона скопійована повністю.", "The address is wrong. Check that you copied all of it.") }
    }
    val addr = direct ?: ens; val own = s.wallets.filter { it.id != w.id && it.addresses[f] != null }; val book = s.contacts.filter { it.family == f }
    val recent = s.walletData.activity.filter { it.kind == TxKind.SEND && it.net.family == f && !it.suspicious && it.other.isNotEmpty() }.map { it.other }.distinct().filter { x -> book.none { it.address == x } && own.none { it.addresses[f] == x } }.take(4)
    fun label(x: String) = book.firstOrNull { it.address.equals(x, true) }?.name ?: s.wallets.firstOrNull { it.addresses[f].equals(x, true) }?.name ?: Support.name(x)
    Screen(tr("Кому", "Recipient"), back, subtitle = "${a.symbol} · ${a.net.title}", bottom = { BigButton(tr("Далі", "Next"), { next(addr!!, label(addr) ?: ens?.let { text.trim() }) }, enabled = addr != null, busy = looking) }) {
        item {
            Field(text, { text = it }, if (f == Family.EVM) tr("Адреса або ім'я .eth", "Address or .eth name") else tr("Адреса {0}", "{0} address", a.net.title), error = err, single = false, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri), hint = ens?.let { Fmt.short(it, 10, 8) } ?: direct?.let { label(it) })
            Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) { SmallButton(tr("Вставити", "Paste"), { paste(ctx)?.let(::take) }, icon = R.drawable.h_clipboard); SmallButton(tr("Сканувати", "Scan"), { nav.go(ScanPage(true)) }, icon = R.drawable.h_qr_code) }
        }
        if (book.isNotEmpty()) item { Group(tr("Контакти", "Contacts")) { book.forEach { c -> row(c.name, Fmt.short(c.address, 8, 6), leading = { Letter(c.name, MaterialTheme.colorScheme.tertiary, 40.dp) }) { text = c.address } } } }
        if (own.isNotEmpty()) item { Group(tr("Мої гаманці", "My wallets")) { own.forEach { x -> row(x.name, Fmt.short(x.addresses[f]!!, 8, 6), leading = { WalletMark(x.mark, x.name) }) { text = x.addresses[f]!! } } } }
        if (recent.isNotEmpty()) item { Group(tr("Нещодавні", "Recent")) { recent.forEach { x -> row(Fmt.short(x, 10, 8), icon = R.drawable.h_clock) { text = x } } } }
    }
}

@Composable
private fun AmountStep(a: Asset, s: AppState, to: String, exact: Boolean, typed: String, fiat: Boolean, max: Boolean, raw: BigInteger?, units: BigDecimal?, onType: (String) -> Unit, onFiat: (Boolean) -> Unit, onMax: () -> Unit, back: () -> Unit, next: () -> Unit) {
    val have = s.free(s.wallet!!, a); val safe = s.locked(s.wallet!!, a); val price = s.price(a); val over = raw != null && raw > have; val c = MaterialTheme.colorScheme; val haptic = LocalHapticFeedback.current; val cur = s.settings.currency
    fun key(k: Char) {
        haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap); val t = if (max) "" else typed; val dec = if (fiat) 2 else a.decimals
        onType(when { k == '<' -> t.dropLast(1); k == Fmt.decimal -> if (Fmt.decimal in t || dec == 0) t else if (t.isEmpty()) "0$k" else t + k; t == "0" -> k.toString(); Fmt.decimal in t && t.substringAfter(Fmt.decimal).length >= dec -> t; t.length >= 18 -> t; else -> t + k })
    }
    val shown = if (max) (if (fiat && price != null) Fmt.full(BigDecimal(a.amount(have).toDouble() * price).setScale(2, RoundingMode.DOWN)) else Fmt.full(a.amount(have).trimmed(8))) else typed.ifEmpty { "0" }
    // Asked for as "all", because the price of a transfer does not depend on the sum and that one is always possible.
    val repo = LocalRepo.current; var fee by remember { mutableStateOf<Fee?>(null) }
    LaunchedEffect(a.id, to, have.signum()) { if (have.signum() > 0) fee = runCatching { repo.quote(SendInput(s.wallet!!, a, to, have, true)) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()?.let { l -> l.firstOrNull { it.speed == Speed.NORMAL } ?: l.first() } }
    val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 720; val gap = if (short) 5.dp else 8.dp
    Scaffold(containerColor = c.surfaceContainer, topBar = { TopAppBar({ Text(tr("Сума", "Amount")) }, navigationIcon = { BackButton(back) }, colors = TopAppBarDefaults.topAppBarColors(containerColor = c.surfaceContainer)) }) { p ->
        Column(Modifier.padding(p).fillMaxSize().padding(horizontal = pad), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(shown, style = with(MaterialTheme.typography) { if (shown.length < 9 && !short) displayLarge else if (shown.length < 14 && !short) displayMedium else headlineLarge }, color = if (over) c.error else if (typed.isEmpty() && !max) c.outline else c.onSurface, textAlign = TextAlign.Center, maxLines = 2)
                Text(if (fiat) cur else a.symbol, style = if (short) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge, color = c.onSurfaceVariant)
                Spacer(Modifier.height(if (short) 2.dp else 10.dp))
                if (price != null) SmallButton(if (fiat) "≈ ${Fmt.amount(units ?: BigDecimal.ZERO)} ${a.symbol}" else "≈ " + Fmt.money((if (max) a.amount(have) else units ?: BigDecimal.ZERO).toDouble() * price, cur), { onFiat(!fiat); if (!max) onType("") }, icon = R.drawable.h_arrows_up_down)
                if (over) Text(tr("Це більше, ніж є на балансі", "This is more than you have"), Modifier.padding(top = 10.dp), color = c.error, style = MaterialTheme.typography.bodyMedium)
                else fee?.let { f -> val left = if (f.paidIn(a.net).id != a.id || exact && !max || raw == null || raw.signum() == 0) null else (if (max) have else raw) - f.total
                    Text(tr("Комісію ≈ {0} бере мережа, не ми", "The network takes ≈ {0} as its fee, not us", feeText(f, a.net, s)) + if (left != null && left.signum() > 0) "\n" + tr("Дійде ≈ {0}", "Arrives ≈ {0}", "${Fmt.amount(a.amount(left))} ${a.symbol}") else "", Modifier.padding(top = if (short) 4.dp else 12.dp), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center) }
            }
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceBright).padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                AssetLogo(a, 38.dp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(tr("Доступно", "Available"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant); Text("${Fmt.amount(a.amount(have))} ${a.symbol}", style = MaterialTheme.typography.titleSmall, maxLines = 1); if (safe.signum() > 0) Text(tr("Ще {0} у сейфі", "{0} more in the safe", Fmt.amount(a.amount(safe))), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1) }
                SmallButton(tr("Усе", "All"), { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); onMax() }, enabled = have.signum() > 0, filled = max)
            }
            Column(Modifier.widthIn(max = 460.dp).padding(vertical = gap), Arrangement.spacedBy(gap)) { for (row in listOf("123", "456", "789", "${Fmt.decimal}0<")) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { for (k in row) Box(Modifier.weight(1f).height(if (short) 44.dp else 56.dp)) {
                if (k == '<') PadKey({ key(k) }, tr("Стерти", "Delete")) { HIcon(R.drawable.h_backspace) } else PadKey({ key(k) }, null, filled = k.isDigit()) { Text(k.toString(), style = MaterialTheme.typography.headlineSmall) } } } }
            Box(Modifier.widthIn(max = 640.dp).padding(bottom = 12.dp)) { BigButton(tr("Далі", "Next"), next, enabled = raw != null && raw.signum() > 0 && !over) }
        }
    }
}

private fun feeText(f: Fee, net: Net, s: AppState): String { val y = f.paidIn(net); val n = y.amount(f.total); return s.price(y)?.let { Fmt.money(n.toDouble() * it, s.settings.currency) } ?: "${Fmt.amount(n)} ${y.symbol}" }
/** What the network takes, how fast it goes, and [more] about the sum. It always says whose fee it is. */
@Composable
fun FeePicker(fees: List<Fee>, picked: Speed, net: Net, s: AppState, more: @Composable ColumnScope.() -> Unit = {}, onPick: (Speed) -> Unit) = Panel {
    val f = fees.firstOrNull { it.speed == picked } ?: fees.first(); val y = f.paidIn(net); val p = s.price(y); val n = y.amount(f.total)
    Fact(tr("Комісія мережі", "Network fee"), if (p != null) Fmt.money(n.toDouble() * p, s.settings.currency) else "${Fmt.amount(n)} ${y.symbol}", sub = if (p != null) "${Fmt.amount(n)} ${y.symbol}" else null)
    f.seconds?.let { Fact(tr("Час", "Time"), Fmt.duration(it)) }
    Text(if (f.coin != null) tr("Монети {0} на комісію немає, тому її візьмуть із {1}. Мережі {2} заплатить сервіс Pimlico. Сховок не бере нічого.", "There is no {0} for the fee, so it comes out of your {1}. The Pimlico service pays the {2} network. Skhovok takes nothing.", net.symbol, y.symbol, net.title)
            .let { if (f.plan?.first == true) it + " " + tr("Перша така оплата один раз налаштує твою адресу в цій мережі. Ключ і гроші лишаються в тебе.", "The first payment like this sets up your address on this network once. The key and the money stay with you.") else it }
        else tr("Цю комісію бере мережа {0}. Сховок не бере нічого.", "This fee goes to the {0} network. Skhovok takes nothing.", net.title), Modifier.padding(top = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (fees.size > 1) Choice(listOf(Speed.SLOW to tr("Дешевше", "Cheaper"), Speed.NORMAL to tr("Звичайно", "Normal"), Speed.FAST to tr("Швидше", "Faster")), picked, onPick, Modifier.padding(top = 8.dp))
    more()
}

@Composable
private fun ReviewStep(sum: SendInput, name: String?, back: () -> Unit, asked: String? = null, exact: Boolean = asked != null) {
    // The person thinks of a sum that leaves the wallet, so the fee is taken out of it, unless somebody waits for exactly that much.
    val could = !sum.max && asked == null; var inside by rememberSaveable { mutableStateOf(could && !exact) }; val i = if (inside) sum.copy(inside = true) else sum
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val a = i.asset; val scope = rememberWork()
    var fees by remember { mutableStateOf<List<Fee>?>(null) }; var speed by remember { mutableStateOf(Speed.NORMAL) }; var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var n by remember { mutableIntStateOf(0) }; var contract by remember { mutableStateOf(false) }
    LaunchedEffect(n) { err = null; fees = null; try { coroutineScope { val q = async { repo.quote(i) }; if (a.net.family == Family.EVM) contract = runCatching { repo.evm.isContract(a.net, i.to) }.getOrDefault(false); fees = q.await(); if (fees!!.none { it.speed == speed }) speed = fees!!.first().speed } } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; err = explain(e) } }
    val fee = fees?.firstOrNull { it.speed == speed }; val wrong = if (fee == null) null else try { repo.verify(i, fee); null } catch (e: WalletError) { e }; val problem = wrong?.let { explain(it) }
    val pays = (fee ?: fees?.firstOrNull())?.paidIn(a.net) ?: a.net.native; val same = pays.id == a.id; val both = could && same; val amount = if (fee != null) repo.finalAmount(i, fee) else i.amount; val price = s.price(a); val like = remember(i.to) { repo.lookalike(i.to) }; val fresh = remember(i.to) { !repo.usedBefore(i.to) && name == null }; val self = i.wallet.address(a.net).equals(i.to, true)
    Screen(if (asked != null) tr("У тебе просять", "You are asked for") else tr("Перевір", "Review"), if (busy) null else back, bottom = {
        HoldButton(tr("Утримуй, щоб надіслати", "Hold to send"), { scope.launch {
            if (s.settings.confirmEverySend && !auth.ask(tr("Підтвердити платіж", "Confirm the payment"))) return@launch
            busy = true; err = null
            // Runs outside this screen, so leaving it cannot interrupt a payment halfway.
            repo.scope.launch { try { val t = repo.send(i, fee!!); nav.home(); nav.go(TxPage(t.id)) } catch (e: Exception) { err = explain(e); busy = false } }
        } }, enabled = fee != null && problem == null && amount.signum() > 0, busy = busy)
    }) {
        item { Panel(color = MaterialTheme.colorScheme.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) {
            Text(tr("Дійде до одержувача", "The recipient gets"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer); Text("${Fmt.amount(a.amount(amount), 8)} ${a.symbol}", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onPrimaryContainer); if (price != null) Text("≈ " + Fmt.money(a.amount(amount).toDouble() * price, s.settings.currency), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer) }; AssetLogo(a, 56.dp) } } }
        if (like != null) item { Note(tr("Ця адреса схожа на знайому тобі {0}, але відрізняється всередині. Шахраї так підробляють адреси. Звір її повністю.", "This address looks like one you know, {0}, but the middle differs. Scammers forge addresses this way. Compare all of it.", Fmt.short(like)), Tone.DANGER, title = tr("Схоже на підробку", "Possible forgery")) }
        item { Panel {
            if (name != null) Fact(tr("Кому", "To"), name) else if (!asked.isNullOrBlank()) Fact(tr("Хто просить", "Who asks"), asked, sub = tr("так підписано запит", "as the request says"))
            Text(tr("Адреса", "Address"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); AddressText(i.to, Modifier.padding(top = 6.dp, bottom = 10.dp))
            Fact(tr("Мережа", "Network"), a.net.title, leading = { NetLogo(a.net, 20.dp) }); Fact(tr("З гаманця", "From"), i.wallet.name)
        } }
        if (asked != null && name == null && !self) item { Note(tr("Плати, лише якщо сам домовлявся про ці гроші. Ім'я в запиті можна написати будь-яке.", "Pay only if you agreed on this money yourself. A request can carry any name."), Tone.WARN) } else if (self) item { Note(tr("Це твоя ж адреса.", "This is your own address."), Tone.WARN) } else if (contract) item { Note(tr("За цією адресою працює контракт. Якщо це не біржа чи відомий тобі застосунок, монети можуть застрягнути назавжди.", "This address is a contract. Unless it is an exchange or an app you know, coins may be stuck there for good."), Tone.WARN) } else if (fresh) item { Note(tr("Сюди ти ще не надсилав. Переказ не можна скасувати, тому звір адресу.", "You have not sent here before. Transfers cannot be undone, so check the address."), Tone.WARN) }
        when { fees != null -> item { FeePicker(fees!!, speed, a.net, s, more = {
            if (both) Choice(listOf(true to tr("Із суми", "From the sum"), false to tr("Понад суму", "On top")), inside, { inside = it }, Modifier.padding(top = 10.dp))
            if (fee != null && amount.signum() > 0) Fact(tr("Разом спишеться", "Leaves the wallet"), "${Fmt.amount(a.amount(if (same) amount + fee.total else amount), 8)} ${a.symbol}", Modifier.padding(top = 4.dp), sub = if (same) null else "+ ${Fmt.amount(pays.amount(fee.total))} ${pays.symbol}")
        }) { speed = it } }; err == null -> item { Loading() } }
        // The fee coin is missing: get it out of what is here and come straight back to this very payment.
        // Some nodes refuse to count the fee at all when there is nothing to pay it with.
        val dry = wrong is WalletError.NoGas || fees == null && err != null && !a.isNative && FeeCoin.gaps(s, i.wallet).any { it.native.net == a.net }
        if (dry && FeeCoin.helps(s, i.wallet, a.net)) item { Note(tr("На комісію не вистачає {0}. Обміняй трохи того, що вже є, і я поверну тебе до цього переказу.", "You are short of {0} for the fee. Swap a little of what you have and I will bring you back to this payment.", a.net.symbol), Tone.WARN, action = feeLabel(a.net)) { nav.go(FeePage(a.net.name, true)) } }
        else (err ?: problem)?.let { t -> item { Note(t, Tone.DANGER, action = if (fees == null) tr("Спробувати ще", "Try again") else null) { n++ } } }
    }
}

// ---------------------------------------------------------------- a request

/** Somebody asks for money: the coin, the sum and the address are there already, and only the check and the yes are left. */
@Composable
private fun AskedScreen(r: SendPage, who: String) {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme
    val a = s.assets(w).firstOrNull { it.id == r.assetId }; val coin = a ?: Net.entries.map { it.native }.plus(Catalog.tokens).firstOrNull { it.id == r.assetId }; val to = coin?.let { Addresses.normalize(it.net.family, r.to.orEmpty()) }; val raw = r.amount?.toBigDecimalOrNull()?.let { coin?.raw(it) }
    LaunchedEffect(coin == null || to == null || raw == null) { if (coin == null || to == null || raw == null) nav.back() }; if (coin == null || to == null || raw == null) return
    val have = s.free(w, coin); val name = s.contacts.firstOrNull { it.address.equals(to, true) }?.name ?: s.wallets.firstOrNull { it.address(coin.net).equals(to, true) }?.name ?: Support.name(to)
    if (a != null && w.canSign && have >= raw) { ReviewStep(SendInput(w, a, to, raw, false), name, { nav.back() }, who); return }
    Screen(tr("У тебе просять", "You are asked for"), { nav.back() }) {
        item { Panel(color = c.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { FitText("${Fmt.amount(coin.amount(raw), 8)} ${coin.symbol}", MaterialTheme.typography.headlineLarge, color = c.onPrimaryContainer); Text(coin.net.title, style = MaterialTheme.typography.titleMedium, color = c.onPrimaryContainer) }; AssetLogo(coin, 56.dp) } } }
        item { when {
            !w.canSign -> Note(tr("Цей гаманець лише для перегляду. Обери інший і відкрий запит ще раз.", "This wallet is view only. Pick another one and open the request again."), Tone.WARN)
            w.address(coin.net) == null -> Note(tr("Цей гаманець не працює з мережею {0}. Обери інший і відкрий запит ще раз.", "This wallet does not work with {0}. Pick another one and open the request again.", coin.net.title), Tone.WARN)
            a == null -> Note(tr("Мережу {0} вимкнено в налаштуваннях.", "{0} is switched off in the settings.", coin.net.title), Tone.WARN, action = tr("Відкрити «Мережі»", "Open Networks")) { nav.go(NetworksPage) }
            else -> Note(tr("Не вистачає {0} {1}. У тебе вільно {2}.", "You are {0} {1} short. You have {2} free.", Fmt.amount(a.amount(raw - have)), a.symbol, Fmt.amount(a.amount(have))) + if (s.locked(w, a).signum() > 0) " " + tr("Ще {0} у сейфі", "{0} more in the safe", Fmt.amount(a.amount(s.locked(w, a)))) + "." else "", Tone.WARN)
        } }
        if (a != null && w.canSign) item { BigButton(tr("Поповнити", "Top up"), { nav.go(TopUpPage(a.id)) }, icon = R.drawable.h_credit_card) }
    }
}

// ---------------------------------------------------------------- transaction

@Composable
fun TxScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val say = LocalSay.current; val s by appState(); val ctx = LocalContext.current; val scope = rememberWork(); val c = MaterialTheme.colorScheme
    val t = s.data.values.firstNotNullOfOrNull { d -> d.activity.firstOrNull { it.id == id } }; var busy by remember { mutableStateOf(false) }; var save by remember { mutableStateOf(false) }
    LaunchedEffect(t == null) { if (t == null) nav.back() }; if (t == null) return
    val price = s.price(t.asset); val out = t.kind != TxKind.RECEIVE && t.kind != TxKind.WITHDRAW; val who = s.contacts.firstOrNull { it.address.equals(t.other, true) }?.name ?: s.wallets.firstOrNull { w -> w.addresses.values.any { it.equals(t.other, true) } }?.name
    fun replace(cancel: Boolean) = scope.launch { if (!auth.ask(if (cancel) tr("Скасувати операцію", "Cancel it") else tr("Прискорити операцію", "Speed it up"))) return@launch; busy = true; try { val n = repo.replace(t, cancel); nav.replace(TxPage(n.id)) } catch (e: Exception) { say(explain(e)) }; busy = false }
    Screen(txTitle(t), { nav.back() }, bottom = if (t.hasSlip()) ({ BigButton(tr("Квитанція", "Receipt"), { nav.go(ReceiptPage(id)) }, icon = R.drawable.h_document_text) }) else null) {
        item { Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            TxBadge(t, 104.dp)
            if (t.amount.signum() > 0 && t.kind != TxKind.APPROVE) Text((if (out) "\u2212" else "+") + "${Fmt.amount(t.asset.amount(t.amount), 8)} ${t.asset.symbol}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
            if (t.toAmount != null && t.toAsset != null) Text("≈ +${Fmt.amount(t.toAsset.amount(t.toAmount))} ${t.toAsset.symbol}", style = MaterialTheme.typography.titleLarge, color = c.primary)
            else if (price != null && t.amount.signum() > 0) Text("≈ " + Fmt.money(t.asset.amount(t.amount).toDouble() * price, s.settings.currency), color = c.onSurfaceVariant)
            if (t.note != null && t.note != "cancel") Text(t.note, color = c.onSurfaceVariant)
            Text(when (t.status) { TxStatus.OK -> tr("Підтверджено", "Confirmed"); TxStatus.FAILED -> tr("Не виконано", "Failed"); TxStatus.PENDING -> tr("Чекаємо на підтвердження мережі", "Waiting for the network") }, style = MaterialTheme.typography.titleMedium, color = if (t.status == TxStatus.FAILED) c.error else c.onSurface)
        } }
        if (t.suspicious) item { Note(tr("Схоже на спам. Не переходь за посиланнями з назви токена й не копіюй звідси адресу.", "Looks like spam. Do not follow links in the token's name or copy this address."), Tone.DANGER) }
        if (t.status == TxStatus.PENDING && t.evm != null) item { Panel { Text(tr("Довго чекаєш? Підвищ комісію або скасуй, доки мережа не прийняла операцію.", "Taking long? Raise the fee, or cancel before the network accepts it."), style = MaterialTheme.typography.bodyMedium); Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) { SmallButton(tr("Прискорити", "Speed up"), { replace(false) }, icon = R.drawable.h_bolt, enabled = !busy, filled = true); SmallButton(tr("Скасувати", "Cancel"), { replace(true) }, enabled = !busy) } } }
        item { Panel {
            if (t.other.isNotEmpty()) Fact(when (t.kind) { TxKind.RECEIVE -> tr("Від", "From"); TxKind.SEND, TxKind.NFT -> tr("Кому", "To"); else -> tr("Контракт", "Contract") }, who ?: Fmt.short(t.other, 8, 6), sub = who?.let { Fmt.short(t.other, 8, 6) })
            Fact(tr("Коли", "When"), Fmt.dateTime(t.time)); Fact(tr("Мережа", "Network"), t.net.title, leading = { NetLogo(t.net, 20.dp) })
            t.fee?.let { f -> val v = t.feeCoin.amount(f); val p = s.price(t.feeCoin); Fact(tr("Комісія", "Fee"), "${Fmt.amount(v)} ${t.feeCoin.symbol}", sub = p?.let { Fmt.money(v.toDouble() * it, s.settings.currency) }) }
            if (t.op != t.hash) Fact(tr("Номер операції", "Transaction ID"), Fmt.short(t.hash, 8, 6))
        } }
        item { Group {
            if (t.op != t.hash) row(tr("Копіювати номер операції", "Copy transaction ID"), icon = R.drawable.h_document_duplicate, trailing = {}) { copy(ctx, t.hash) }
            if (who == null && !t.suspicious && t.kind in setOf(TxKind.SEND, TxKind.RECEIVE) && t.other.isNotEmpty()) row(tr("Додати до контактів", "Add to contacts"), icon = R.drawable.h_user_plus) { save = true }
            if (t.kind == TxKind.SEND && s.wallet?.canSign == true) row(tr("Повторити", "Send again"), icon = R.drawable.h_arrow_path) { nav.go(SendPage(t.asset.id, t.other, t.asset.amount(t.amount).toPlainString())) }
        } }
    }
    if (save) ContactSheet(Contact("", "", t.other, t.net.family)) { save = false }
}

// ---------------------------------------------------------------- receive

@Composable
fun ReceiveScreen(assetId: String?, ask: Boolean = false) {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val ctx = LocalContext.current; val haptic = LocalHapticFeedback.current; var asset by remember { mutableStateOf(assetId?.let { id -> s.assets(w).firstOrNull { it.id == id } }) }; var q by remember { mutableStateOf("") }; val a = asset
    var sum by rememberSaveable { mutableStateOf<String?>(null) }; var form by remember { mutableStateOf(ask && a != null) }
    val back = { sum = null; if (assetId == null && asset != null) asset = null else nav.back() }; BackHandler(assetId == null && asset != null) { asset = null; sum = null }
    AnimatedContent(a, transitionSpec = { (slideInHorizontally { (if (targetState != null) 1 else -1) * it / 3 } + fadeIn()) togetherWith fadeOut() }, label = "receive") { x ->
        if (x == null) Screen(if (ask) tr("Що попросити", "What to ask for") else tr("Що отримати", "What to receive"), back) {
            item { SearchField(q, { q = it }, tr("Монета або мережа", "Coin or network")) }
            val list = s.assets(w).filter { !ask || Wish.knows(it) }.filter { q.isBlank() || it.symbol.contains(q, true) || it.name.contains(q, true) || it.net.title.contains(q, true) }.sortedBy { if (it.isNative) 0 else if (it.symbol == "USDT") 1 else 2 }
            item { Group { list.forEach { k -> row(k.symbol, k.net.title, leading = { AssetLogo(k, 42.dp) }) { asset = k; if (ask) form = true } } } }
        } else {
            val addr = w.address(x.net)!!; val wish = sum?.takeIf { Wish.knows(x) }?.let { Wish(x, it.toBigDecimal()) }; val look = s.cards[w.id] ?: CardLook()
            if (wish != null) { val link = CardCode.link(look, addr, wish); val much = "${Fmt.full(wish.amount)} ${x.symbol}"
                Screen(tr("Попросити гроші", "Ask for money"), back, subtitle = x.net.title, bottom = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton(tr("Поділитися", "Share"), { shareText(ctx, tr("Надішли мені {0} (мережа {1}) у Сховку. Усе вже заповнено:", "Send me {0} (on {1}) with Skhovok. Everything is filled in:", much, x.net.title) + "\n" + link) }, Modifier.weight(1f), R.drawable.h_share); BigButton(tr("Копіювати", "Copy"), { haptic.performHapticFeedback(HapticFeedbackType.Confirm); copy(ctx, link) }, Modifier.weight(1f), R.drawable.h_document_duplicate, tonal = true) } }) {
                    item { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) { FitText(much, MaterialTheme.typography.displaySmall); s.price(x)?.let { Text("≈ " + Fmt.money(it * wish.amount.toDouble(), s.settings.currency), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } } }
                    item { Box(Modifier.fillMaxWidth(), Alignment.Center) { Box(Modifier.widthIn(max = 340.dp).fillMaxWidth(.92f), Alignment.Center) { Qr(addr, Modifier.fillMaxWidth(), tr("QR-код запиту на {0}", "QR code asking for {0}", much), look = look, wish = wish); AssetLogo(x, 44.dp, badge = false) } } }
                    item { Text(tr("Друг сканує код камерою або відкриває посилання. У його Сховку вже стоятимуть монета, сума й твоя адреса, лишиться підтвердити. Без Сховку відкриється сторінка, де його можна завантажити.", "Your friend scans the code with a camera or opens the link. In Skhovok the coin, the sum and your address are already there, and only the yes is left. Without Skhovok a page opens where it can be downloaded."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    item { Group { row(tr("Змінити суму", "Change the sum"), icon = R.drawable.h_pencil) { form = true }; row(tr("Для іншого гаманця чи біржі", "For another wallet or an exchange"), tr("Код лише з адресою", "A code with the address only"), icon = R.drawable.h_qr_code) { sum = null } } }
                }
            } else Screen(tr("Отримати {0}", "Receive {0}", x.symbol), back, subtitle = x.net.title, bottom = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { BigButton(tr("Копіювати", "Copy"), { haptic.performHapticFeedback(HapticFeedbackType.Confirm); copy(ctx, addr) }, Modifier.weight(1f), R.drawable.h_document_duplicate); BigButton(tr("Поділитися", "Share"), { shareText(ctx, addr) }, Modifier.weight(1f), R.drawable.h_share, tonal = true) } }) {
                item { Box(Modifier.fillMaxWidth(), Alignment.Center) { Box(Modifier.widthIn(max = 340.dp).fillMaxWidth(.88f), Alignment.Center) { Qr(addr, Modifier.fillMaxWidth(), tr("QR-код адреси {0}", "QR code of {0}", addr)); AssetLogo(x, 52.dp) } } }
                item { Panel { Text(tr("Адреса {0}", "{0} address", x.net.title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant); AddressText(addr, Modifier.padding(top = 8.dp)) } }
                if (Wish.knows(x)) item { Group { row(tr("Попросити суму", "Ask for a sum"), tr("У друга все буде заповнено", "Everything is filled in for your friend"), icon = R.drawable.h_banknotes) { form = true } } }
                item { Note(tr("Надсилай сюди лише {0} у мережі {1}. Монети з іншої мережі можуть не дійти.", "Send only {0} on {1} here. Coins from another network may be lost.", x.symbol, x.net.title), Tone.WARN) }
            }
        }
    }
    if (form && a != null) WishSheet(a, s, sum, { form = false }) { sum = it; form = false }
}

/** How much to ask for: in the coin, or in the person's own money, which is then counted into the coin. */
@Composable
private fun WishSheet(a: Asset, s: AppState, was: String?, onClose: () -> Unit, onDone: (String) -> Unit) {
    val price = s.price(a); val cur = s.settings.currency; var own by rememberSaveable { mutableStateOf(false) }; var text by rememberSaveable { mutableStateOf(was?.replace('.', Fmt.decimal) ?: "") }; val c = MaterialTheme.colorScheme
    val v = Fmt.parse(text)?.takeIf { it.signum() > 0 && it < BigDecimal("1000000000000") }
    // A sum of money becomes a round number of coins, never less than was asked for.
    val sum = (if (own && price != null && price > 0) v?.divide(BigDecimal(price), a.decimals, RoundingMode.UP)?.let { x -> if (price in .5 * s.rate..2 * s.rate) x.setScale(minOf(2, a.decimals), RoundingMode.UP) else x.round(java.math.MathContext(4, RoundingMode.UP)) } else v)?.let { it.setScale(minOf(it.scale().coerceAtLeast(0), a.decimals), RoundingMode.UP) }?.takeIf { it.signum() > 0 }
    Sheet(onClose, tr("Скільки попросити", "How much to ask for")) {
        if (price != null && price > 0) Choice(listOf(false to a.symbol, true to cur), own, { if (it != own) { own = it; text = "" } })
        Field(text, { if (it.length <= 20) text = it }, tr("Сума, {0}", "Amount, {0}", if (own) Fmt.sign(cur) else a.symbol), hint = if (sum == null) null else if (own) "${Fmt.full(sum.stripTrailingZeros())} ${a.symbol}" else price?.let { "≈ " + Fmt.money(it * sum.toDouble(), cur) }, keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        if (own) Text(tr("Друг надішле саме цю кількість {0}. Її вартість може трохи змінитися.", "Your friend sends exactly this much {0}. Its value may move a little.", a.symbol), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        BigButton(tr("Показати код", "Show the code"), { onDone(sum!!.stripTrailingZeros().toPlainString()) }, enabled = sum != null, icon = R.drawable.h_qr_code)
    }
}
