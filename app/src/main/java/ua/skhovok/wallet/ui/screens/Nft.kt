package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.*
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

internal object NftStore { val lists = mutableStateMapOf<String, List<Nft>>(); fun find(id: String) = lists.values.flatten().firstOrNull { it.id == id } }

@Composable
fun NftGrid(w: Wallet, modifier: Modifier = Modifier) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val me = w.addresses[Family.EVM]; val list = NftStore.lists[w.id]; var load by remember { mutableStateOf(false) }
    LaunchedEffect(w.id) { if (me != null && list == null) { load = true
        val nets = s.nets.filter { n -> n.family == Family.EVM && (n == Net.ETHEREUM || s.holdings(w).any { it.asset.net == n && it.raw.signum() > 0 } || s.walletData.held.any { it.startsWith(n.name + ":") }) }
        for (n in nets) runCatching { repo.evm.nfts(n, me, s.walletData.held.mapNotNull { h -> h.split(':').takeIf { it.size == 3 && it[0] == n.name }?.let { it[1] to java.math.BigInteger(it[2]) } }) }.onSuccess { l -> NftStore.lists[w.id] = (NftStore.lists[w.id].orEmpty() + l).distinctBy { it.id }; l.forEach { x -> launch { val d = NftApi.details(x); NftStore.lists[w.id] = NftStore.lists[w.id].orEmpty().map { if (it.id == d.id) d else it } } } }
        if (NftStore.lists[w.id] == null) NftStore.lists[w.id] = emptyList(); load = false } }
    Column(modifier, Arrangement.spacedBy(10.dp)) {
        if (list.isNullOrEmpty()) { if (load) Loading() else Empty(R.drawable.h_photo, tr("NFT тут поки немає", "No NFTs yet"), if (me == null) tr("Колекції видно в гаманцях з адресою Ethereum.", "Collections show in wallets with an Ethereum address.") else tr("Коли отримаєш NFT в Ethereum чи сумісній мережі, він з'явиться тут.", "When you receive one on Ethereum or a compatible network, it will show up here.")) }
        else { list.chunked(2).forEach { p -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { p.forEach { n -> Column(Modifier.weight(1f).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceBright).clickable { nav.go(NftPage(n.id)) }) { NftImage(n, Modifier.fillMaxWidth().aspectRatio(1f)); Column(Modifier.padding(14.dp)) { Text(n.name ?: "#${n.tokenId.toString().take(10)}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(n.collection, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) } } }; if (p.size == 1) Spacer(Modifier.weight(1f)) } }; if (load) LinearWavyProgressIndicator(Modifier.fillMaxWidth()) }
    }
}
@Composable private fun NftImage(n: Nft, modifier: Modifier) = Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) { HIcon(R.drawable.h_photo, size = 32.dp, tint = MaterialTheme.colorScheme.outline); if (n.image != null) AsyncImage(n.image, n.name, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }

@Composable
fun NftScreen(id: String) {
    val nav = LocalNav.current; val s by appState(); val n = NftStore.find(id); LaunchedEffect(n == null) { if (n == null) nav.back() }; if (n == null) return
    Screen(n.name ?: "#${n.tokenId}", { nav.back() }, subtitle = n.collection, bottom = if (s.wallet?.canSign == true) ({ BigButton(tr("Надіслати", "Send"), { nav.go(NftSend(id)) }, icon = R.drawable.h_arrow_up_right) }) else null) {
        item { var full by remember { mutableStateOf(false) }; if (full) FullPicture(n.image, n.name.orEmpty()) { full = false }; NftImage(n, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(36.dp)).clickable(n.image != null, tr("Відкрити на весь екран", "Open full screen")) { full = true }) }
        n.about?.takeIf { it.isNotBlank() }?.let { t -> item { Panel { Text(t, style = MaterialTheme.typography.bodyLarge) } } }
        item { Panel { Fact(tr("Мережа", "Network"), n.net.title, leading = { NetLogo(n.net, 20.dp) }); Fact(tr("Номер", "Token ID"), n.tokenId.toString().let { if (it.length > 16) it.take(14) + "…" else it }); Fact(tr("Контракт", "Contract"), Fmt.short(n.contract)) } }
    }
}

@Composable
fun NftSendScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val w = s.wallet ?: return; val n = NftStore.find(id) ?: return; val scope = rememberWork(); val ctx = LocalContext.current
    var to by remember { mutableStateOf("") }; var fees by remember { mutableStateOf<List<Fee>?>(null) }; var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var speed by remember { mutableStateOf(Speed.NORMAL) }; val addr = ua.skhovok.wallet.core.Addresses.normalize(Family.EVM, to); val i = addr?.let { SendInput(w, n.net.native, it, java.math.BigInteger.ONE, nft = n) }
    LaunchedEffect(Scanned.text) { Scanned.text?.let { to = ua.skhovok.wallet.core.PaymentLink.parse(it)?.address ?: it; Scanned.text = null } }
    LaunchedEffect(addr) { fees = null; err = null; if (i != null) try { fees = repo.quote(i); repo.verify(i, fees!![1]) } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) } }
    Screen(tr("Надіслати NFT", "Send NFT"), { nav.back() }, subtitle = n.name ?: n.collection, bottom = { HoldButton(tr("Утримуй, щоб надіслати", "Hold to send"), { scope.launch { if (s.settings.confirmEverySend && !auth.ask(tr("Надіслати NFT", "Send NFT"))) return@launch; busy = true; repo.scope.launch { try { val t = repo.send(i!!, fees!!.first { it.speed == speed }); NftStore.lists[w.id] = NftStore.lists[w.id].orEmpty().filter { it.id != id }; nav.home(); nav.go(TxPage(t.id)) } catch (e: Exception) { err = explain(e); busy = false } } } }, enabled = fees != null && err == null, busy = busy) }) {
        item { Box(Modifier.fillMaxWidth(), Alignment.Center) { NftImage(n, Modifier.size(180.dp).clip(RoundedCornerShape(32.dp))) } }
        item { Field(to, { to = it.trim() }, tr("Адреса отримувача", "Recipient address"), error = if (to.length > 8 && addr == null) tr("Це не адреса Ethereum.", "Not an Ethereum address.") else null, single = false); Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) { SmallButton(tr("Вставити", "Paste"), { paste(ctx)?.let { to = it } }, icon = R.drawable.h_clipboard); SmallButton(tr("Сканувати", "Scan"), { nav.go(ScanPage(true)) }, icon = R.drawable.h_qr_code) } }
        if (fees != null) item { FeePicker(fees!!, speed, n.net, s) { speed = it } } else if (i != null && err == null) item { Loading() }
        addr?.let { repo.lookalike(it) }?.let { like -> item { Note(tr("Ця адреса схожа на знайому тобі {0}, але відрізняється всередині. Шахраї так підробляють адреси. Звір її повністю.", "This address looks like one you know, {0}, but the middle differs. Scammers forge addresses this way. Compare all of it.", Fmt.short(like)), Tone.DANGER, title = tr("Схоже на підробку", "Possible forgery")) } }
        err?.let { t -> item { Note(t, Tone.DANGER) } }
    }
}
