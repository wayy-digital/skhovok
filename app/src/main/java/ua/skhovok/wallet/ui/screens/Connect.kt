package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Abi
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.core.tidy
import java.math.BigInteger
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

/** The verdict on a site's address. A site picks its own name, so this matters more than the name does. */
@Composable
fun TrustNote(t: Trust, host: String) = when (t) {
    Trust.VERIFIED -> Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { HIcon(R.drawable.h_shield_check, size = 20.dp, tint = MaterialTheme.colorScheme.primary); Text(tr("Адресу {0} підтверджено", "The address {0} is verified", host), style = MaterialTheme.typography.titleSmall) }
    Trust.UNKNOWN -> Note(tr("WalletConnect не зміг підтвердити адресу. Переконайся, що сам відкрив саме {0}.", "WalletConnect could not verify the address. Make sure you opened exactly {0} yourself.", host), Tone.WARN)
    Trust.MISMATCH -> Note(tr("Запит прийшов не з {0}, хоча сайт так себе називає. Схоже на підробку.", "The request did not come from {0}, though the site says so. It looks like a fake.", host), Tone.DANGER, title = tr("Адреса не збігається", "Address mismatch"))
    Trust.SCAM -> Note(tr("Цей сайт позначено як шахрайський. Відхили запит.", "This site is reported as a scam. Reject the request."), Tone.DANGER, title = tr("Шахрайський сайт", "Scam site"))
}

/** Everything WalletConnect needs to show, on top of whatever page is open. */
@Composable
fun ConnectHost() {
    val repo = LocalRepo.current; val wc = repo.wc; val pairing by wc.pairing.collectAsState(); val proposal by wc.proposal.collectAsState(); val ask by wc.asks.collectAsState()
    val p = proposal; val a = ask
    when {
        p != null -> key(p.id) { ProposalSheet(p) }
        a != null -> key(a) { AskSheet(a, a.context!!.net) }
        pairing != null -> PairingSheet(pairing!!) { wc.closePairing() }
    }
}

@Composable
internal fun PairingSheet(p: Pairing, onClose: () -> Unit) = Sheet(onClose, if (p == Pairing.WAITING) tr("Чекаю на сайт…", "Waiting for the site…") else tr("Не підключилось", "Not connected")) {
    if (p == Pairing.WAITING) Loading() else {
        Text(when (p) {
            Pairing.CLOSED -> LocalRepo.current.store.now.closed(Part.SITES).orEmpty()
            Pairing.EXPIRED -> tr("Код застарів або вже використаний. Онови сторінку сайту й відскануй новий.", "The code is out of date or already used. Reload the site and scan a new one.")
            Pairing.OLD -> tr("Сайт використовує першу версію WalletConnect, яка більше не працює.", "The site uses WalletConnect version 1, which no longer works.")
            Pairing.REFUSED -> tr("WalletConnect відхилив з'єднання. Перевір, чи правильно виставлено дату й час на телефоні.", "WalletConnect refused the connection. Check that the phone's date and time are right.")
            else -> tr("Немає зв'язку з WalletConnect або сайтом. Перевір інтернет і спробуй ще раз.", "No connection to WalletConnect or the site. Check the internet and try again.")
        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BigButton(tr("Зрозуміло", "Got it"), onClose)
    }
}

@Composable
internal fun ProposalSheet(p: Proposal) {
    val repo = LocalRepo.current; val s by appState(); val haptic = LocalHapticFeedback.current; val list = s.wallets.filter { it.canSign && it.addresses.containsKey(Family.EVM) }
    var pick by remember { mutableStateOf(list.firstOrNull { it.id == s.wallet?.id } ?: list.firstOrNull()) }; var sure by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; val w = pick; val bad = p.trust == Trust.SCAM || p.trust == Trust.MISMATCH
    Sheet({ if (!busy) p.answer.complete(null) }, tr("Підключити гаманець?", "Connect the wallet?")) {
        Site(p.peer, p.peer.host)
        TrustNote(p.trust, p.peer.host)
        if (p.problem) Note(tr("Сайт вимагає мережу, якої у Сховку немає або яку вимкнено. Перевір «Налаштування → Мережі».", "The site needs a network that Skhovok lacks or that is off. See Settings → Networks."), Tone.WARN)
        else if (w == null) Note(tr("Потрібен гаманець з адресою Ethereum, яким можна підписувати.", "You need a wallet with an Ethereum address that can sign."), Tone.WARN)
        else {
            if (list.size > 1) Group(tr("Гаманець", "Wallet")) { list.forEach { x -> row(x.name, Fmt.short(x.addresses[Family.EVM]!!, 8, 6), leading = { WalletMark(x.mark, x.name) }, selected = x.id == w.id, trailing = { RadioButton(x.id == w.id, null) }) { pick = x } } }
            else Group { row(w.name, Fmt.short(w.addresses[Family.EVM]!!, 8, 6), leading = { WalletMark(w.mark, w.name) }) }
            Text(tr("Мережі: ", "Networks: ") + p.nets.joinToString { it.title }, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium)
            Text(tr("Сайт побачить адресу, баланс та історію. Витратити гроші без твого підтвердження він не зможе.", "The site will see the address, balance and history. It cannot spend without your approval."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val reject: @Composable (Boolean) -> Unit = { tonal -> BigButton(tr("Відхилити", "Reject"), { p.answer.complete(null) }, tonal = tonal, enabled = !busy) }
        val can = w != null && !p.problem
        if (bad) { reject(false); if (can) BigButton(if (sure) tr("Точно підключити", "Connect for sure") else tr("Підключити попри ризик", "Connect despite the risk"), { if (sure) { busy = true; p.answer.complete(w) } else sure = true }, busy = busy, danger = sure, tonal = !sure) }
        else if (can) Answer(tr("Відхилити", "Reject"), { p.answer.complete(null) }, !busy) { m -> BigButton(tr("Підключити", "Connect"), { haptic.performHapticFeedback(HapticFeedbackType.Confirm); busy = true; p.answer.complete(w) }, m, busy = busy, icon = R.drawable.h_link) } else reject(false)
    }
}

/** Scan or paste, for a site opened on a computer. */
@Composable
fun ConnectSheet(onClose: () -> Unit) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val ctx = LocalContext.current; var t by remember { mutableStateOf("") }; val link = WalletConnect.link(t)?.takeIf { it.isNotEmpty() }
    Sheet(onClose, tr("Підключити сайт", "Connect a site")) {
        Text(tr("На сайті натисни «Connect wallet», обери WalletConnect і відскануй код.", "On the site press Connect wallet, choose WalletConnect and scan the code."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        BigButton(tr("Сканувати код", "Scan the code"), { onClose(); nav.go(ScanPage()) }, icon = R.drawable.h_qr_code)
        Field(t, { t = it.trim() }, tr("Або встав посилання wc:", "Or paste a wc: link"), keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false), error = if (t.length > 8 && link == null) tr("Це не посилання WalletConnect.", "This is not a WalletConnect link.") else null, trailing = { IconButton({ paste(ctx)?.let { t = it } }) { HIcon(R.drawable.h_clipboard, tr("Вставити", "Paste")) } })
        if (link != null) BigButton(tr("Підключити", "Connect"), { onClose(); repo.wc.pair(link) }, tonal = true)
    }
}

/** The approval sheet for everything a site can request. */
@Composable
fun AskSheet(a: Ask, net: Net) {
    val from = a.context
    val repo = LocalRepo.current; val auth = LocalAuth.current; val s by appState(); val scope = rememberWork(); val c = MaterialTheme.colorScheme; val w = from?.wallet ?: s.wallet!!; val host = a.origin.removePrefix("https://")
    fun no() { a.answer.complete(false) }
    var fees by remember(a) { mutableStateOf<List<Fee>?>(null) }; var speed by remember(a) { mutableStateOf(Speed.NORMAL) }; var err by remember(a) { mutableStateOf<String?>(null) }; var busy by remember(a) { mutableStateOf(false) }
    // A signature may hand over what is in the safe without any transaction to stop.
    val shut = (a as? Ask.Typed)?.takeIf { it.spends }?.let { repo.inSafe(w, net, it.pretty + it.data.contract.orEmpty()) }
    var trial by remember(a) { mutableStateOf<Trial?>(null) }; if (a is Ask.Send) LaunchedEffect(a) { trial = tryOut(repo, a, w.address(net)!!) }
    if (a is Ask.Send) LaunchedEffect(a) { try { val f = repo.evm.fees(w.address(net)!!, a.action.call); fees = f; if (repo.evm.balances(net, w.address(net)!!, listOf(net.native)).values.first() < f[1].max + a.action.call.value) err = explain(WalletError.NoGas(net)) } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) } }
    Sheet({ if (!busy) no() }) {
        Site(from?.peer, host)
        if (from?.peer != null) TrustNote(from.trust, host)
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(top = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val (icon, title) = when { a !is Ask.Send -> R.drawable.h_pencil to tr("Підписати повідомлення?", "Sign the message?"); a.what is Abi.Call.Approve || a.what is Abi.Call.ApproveAll -> R.drawable.h_key to tr("Дати дозвіл?", "Give permission?"); a.what is Abi.Call.Transfer || a.action.call.data.isEmpty() -> R.drawable.h_arrow_up_right to tr("Надіслати?", "Send?"); else -> R.drawable.h_document_text to tr("Підтвердити операцію?", "Approve the transaction?") }
            Box(Modifier.size(44.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(c.tertiaryContainer), Alignment.Center) { HIcon(icon, size = 20.dp, tint = c.onTertiaryContainer) }; Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        val box: @Composable (String, Boolean) -> Unit = { t, mono -> Words(t, mono) }
        when (a) {
            is Ask.Message -> { box(a.text, !a.readable); if (!a.readable) Note(tr("Це не текст, і зрозуміти його неможливо. Підписуй лише там, де повністю довіряєш сайту.", "This is not readable text. Sign only if you fully trust the site."), Tone.WARN) }
            is Ask.Typed -> { if (a.spends) Note(tr("Такий підпис може дозволити сайту забрати твої токени без окремої операції. Перевір, кому й на яку суму.", "This signature may let the site take your tokens with no further transaction. Check who gets it and how much."), Tone.DANGER, title = a.data.primaryType.tidy()); a.data.contract?.let { Panel { Fact(tr("Контракт", "Contract"), Fmt.short(it, 8, 6)) } }; box(a.pretty, true) }
            is Ask.Send -> {
                val t = a.what
                when {
                    t is Abi.Call.Approve && a.token != null -> { val sum = if (t.unlimited) tr("без обмежень", "unlimited") else "${Fmt.amount(a.token.amount(t.amount), 6)} ${a.token.symbol}"; Panel { Fact(tr("Дозвіл витрачати", "Permission to spend"), sum, color = if (t.unlimited) c.error else androidx.compose.ui.graphics.Color.Unspecified); Fact(tr("Кому", "Spender"), Fmt.short(t.spender, 8, 6)) }; if (t.unlimited) Note(tr("Контракт зможе забрати всі {0} будь-коли, навіть майбутні. Погоджуйся лише для сайтів, яким довіряєш.", "The contract could take all your {0} at any time, even future ones. Agree only for sites you trust.", a.token.symbol), Tone.DANGER) }
                    t is Abi.Call.ApproveAll && t.on -> Note(tr("Контракт {0} отримає доступ до всіх твоїх NFT цієї колекції. Так часто крадуть NFT.", "Contract {0} will control all your NFTs of this collection. NFTs are often stolen this way.", Fmt.short(t.operator)), Tone.DANGER)
                    t is Abi.Call.Transfer && a.token != null -> Panel { Fact(tr("Надсилаєш", "You send"), "${Fmt.amount(a.token.amount(t.amount), 6)} ${a.token.symbol}"); Fact(tr("Кому", "To"), Fmt.short(t.to, 8, 6)) }
                    else -> Panel { val v = net.native.amount(a.action.call.value); Fact(if (a.action.call.data.isEmpty()) tr("Надсилаєш", "You send") else tr("Разом із викликом піде", "Sent with the call"), "${Fmt.amount(v, 8)} ${net.symbol}", sub = s.price(net.native)?.let { Fmt.money(it * v.toDouble(), s.settings.currency) }); Fact(if (a.action.call.data.isEmpty()) tr("Кому", "To") else tr("Контракт", "Contract"), Fmt.short(a.action.call.to, 8, 6)) }
                }
                // Coins may leave together with a permission or a transfer, and the lines above would not say so.
                if ((t is Abi.Call.Approve || t is Abi.Call.Transfer) && a.token != null && a.action.call.value.signum() > 0) Note("${tr("Разом із викликом піде", "Sent with the call")}: ${Fmt.amount(net.native.amount(a.action.call.value), 8)} ${net.symbol}", Tone.DANGER)
                if (a.token != null && !a.sure) Note(tr("Цього токена немає в перевірених списках. Підробці можна дати будь-яку знайому назву.", "This token is not on any checked list. A fake can be given any familiar name."), Tone.WARN)
                val plain = a.action.call.data.isEmpty() || (t is Abi.Call.Transfer || t is Abi.Call.Approve) && a.token != null && a.action.call.value.signum() == 0
                trial?.let { x -> if (!plain || x.odd(a)) TrialPanel(x, a) }
                if (fees != null) FeePicker(fees!!, speed, net, s) { speed = it } else if (err == null) Loading()
                err?.let { Note(it, Tone.DANGER) }
            }
        }
        val go: () -> Unit = { scope.launch {
            if (s.settings.confirmEverySend && !auth.ask(host)) return@launch
            if (a is Ask.Send) { busy = true; repo.scope.launch { try { a.hash = repo.execute(a.action, speed, fees!!.first { it.speed == speed }).hash } catch (e: Exception) { a.failure = Exception(explain(e)) }; a.answer.complete(true) } } else a.answer.complete(true)
        } }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(2.dp)) {
            Side(Fmt.short(w.address(net).orEmpty(), 6, 4), w.name, Modifier.weight(1f), RoundedCornerShape(24.dp, 6.dp, 6.dp, 24.dp)) { WalletMark(w.mark, w.name, 32.dp) }
            Side(if (net.test) tr("Тестова мережа", "Test network") else tr("Мережа", "Network"), net.title, Modifier.weight(1f), RoundedCornerShape(6.dp, 24.dp, 24.dp, 6.dp)) { NetLogo(net, 32.dp) }
        }
        if (shut != null) Note(explain(WalletError.InSafe(shut)), Tone.DANGER)
        Answer(tr("Відхилити", "Reject"), ::no, !busy) { m ->
            if (a is Ask.Send) HoldButton(tr("Утримуй", "Hold"), go, m, enabled = fees != null && trial != null && err == null && w.canSign, busy = busy) else BigButton(tr("Підписати", "Sign"), go, m, enabled = w.canSign && shut == null, icon = if (s.settings.confirmEverySend) R.drawable.h_finger_print else null)
        }
    }
}

/** What a try on a node has shown; [told] is null when no node could try it. */
internal class Trial(val told: Rehearsal?, val coins: List<Pair<Asset, BigInteger>>, val names: Map<String, String>, /** Something comes that is on no checked list. */ val doubt: Boolean) {
    val gives get() = coins.any { it.second.signum() < 0 } || told?.pieces?.values?.any { it < 0 } == true
    val gets get() = coins.any { it.second.signum() > 0 } || told?.pieces?.values?.any { it > 0 } == true
    /** More goes on than the request itself says: something else leaves, or somebody gets a permission. */
    fun odd(a: Ask.Send): Boolean { val r = told ?: return false; val t = a.what; val own = a.token?.address?.lowercase()
        return r.pieces.values.any { it < 0 } || coins.any { (c, v) -> v.signum() < 0 && !(t is Abi.Call.Transfer && c.address?.lowercase() == own && -v <= t.amount) && !(a.action.call.data.isEmpty() && c.isNative) } || r.permits.any { p -> !(t is Abi.Call.Approve && p.spender.equals(t.spender, true) && p.token == own) } }
}
private suspend fun tryOut(repo: Repo, a: Ask.Send, from: String): Trial { val net = a.action.call.net; val r = repo.evm.rehearse(from, listOf(a.action.call))
    suspend fun coin(t: String) = if (t.isEmpty()) net.native else repo.known(net)(t) ?: runCatching { repo.evm.tokenInfo(net, t) }.getOrNull()
    val names = (r?.permits.orEmpty().map { it.token } + r?.pieces.orEmpty().keys).distinct().take(8).associateWith { coin(it)?.symbol?.ifBlank { null } ?: "NFT" }
    val coins = r?.moved.orEmpty().entries.take(12).map { (k, v) -> (coin(k) ?: Asset(net, k, Fmt.short(k), "", 0)) to v }
    return Trial(r, coins, names, coins.any { (c, v) -> v.signum() > 0 && !c.isNative && c.id !in Catalog.byId && repo.tokens.cached(net)?.any { it.asset.id == c.id } == false }) }

@Composable
private fun TrialPanel(x: Trial, a: Ask.Send) { val c = MaterialTheme.colorScheme; val r = x.told
    if (r == null || !r.ok) { Note(tr("Сховок не зміг перевірити, що зробить ця операція. Підтверджуй, лише якщо повністю довіряєш сайту.", "Skhovok could not check what this transaction does. Approve it only if you fully trust the site."), Tone.WARN); return }
    Panel { Text(tr("Що зміниться", "What will change"), Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
        for ((t, v) in x.coins.sortedBy { it.second.signum() }) Fact(t.symbol.ifBlank { Fmt.short(t.address.orEmpty()) }, (if (v.signum() < 0) "\u2212" else "+") + Fmt.amount(t.amount(v.abs()), 8), leading = { AssetLogo(t, 24.dp, badge = false) }, color = if (v.signum() < 0) c.error else c.primary)
        for ((t, n) in r.pieces) Fact(x.names[t] ?: "NFT", (if (n < 0) "\u2212" else "+") + "${kotlin.math.abs(n)} NFT", color = if (n < 0) c.error else c.primary)
        if (x.coins.isEmpty() && r.pieces.isEmpty()) Text(tr("Нічого не піде й нічого не прийде.", "Nothing leaves and nothing comes."), color = c.onSurfaceVariant)
    }
    for (p in r.permits.filter { p -> (a.what as? Abi.Call.Approve)?.let { t -> a.token != null && p.spender.equals(t.spender, true) && p.token == a.token.address?.lowercase() } != true }) Note(tr("Після цього контракт {0} зможе забирати твої {1}.", "After this, contract {0} will be able to take your {1}.", Fmt.short(p.spender, 8, 6), x.names[p.token] ?: "NFT"), Tone.DANGER)
    if (x.doubt) Note(tr("Цього токена немає в перевірених списках. Підробці можна дати будь-яку знайому назву.", "This token is not on any checked list. A fake can be given any familiar name."), Tone.WARN)
    if (x.gives && !x.gets) Note(tr("Ти віддаєш, а натомість нічого не приходить. Якщо не збирався дарувати, відхили.", "You give and get nothing back. If you did not mean to, reject it."), Tone.DANGER)
}

/** Who is asking, large and in the middle: the first thing to check. */
@Composable
private fun Site(peer: Peer?, host: String) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
    val name = peer?.name?.ifBlank { null } ?: host; Logo(peer?.icon, name.ifBlank { "?" }, MaterialTheme.colorScheme.tertiary, 72.dp); Spacer(Modifier.height(4.dp))
    Text(name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis); if (name != host) Text(host, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
}

/** What is to be signed. Long words are folded, and it is plain to see that there are more of them. */
@Composable
private fun Words(t: String, mono: Boolean) { var all by remember(t) { mutableStateOf(false) }; var more by remember(t) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceBright).padding(18.dp), Arrangement.spacedBy(10.dp)) {
        Text(t, if (all) Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()) else Modifier, style = if (mono) MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge, maxLines = if (all) Int.MAX_VALUE else if (mono) 9 else 5, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!all) more = it.hasVisualOverflow })
        if (more) SmallButton(if (all) tr("Згорнути", "Show less") else tr("Показати все", "Show all"), { all = !all }, icon = if (all) R.drawable.h_chevron_up else R.drawable.h_chevron_down)
    }
}

@Composable
private fun Side(label: String, value: String, modifier: Modifier, shape: RoundedCornerShape, mark: @Composable () -> Unit) = Row(modifier.fillMaxHeight().clip(shape).background(MaterialTheme.colorScheme.surfaceBright).padding(14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    mark(); Column { Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(value, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}

/** No and yes side by side; one under the other where there is little room. */
@Composable
private fun Answer(no: String, onNo: () -> Unit, enabled: Boolean, yes: @Composable (Modifier) -> Unit) {
    if (cramped()) { yes(Modifier); BigButton(no, onNo, tonal = true, enabled = enabled) }
    else Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { BigButton(no, onNo, Modifier.weight(1f).height(68.dp), tonal = true, enabled = enabled); yes(Modifier.weight(1.15f).height(68.dp)) }
}
