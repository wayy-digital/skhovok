package ua.skhovok.wallet.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.Addresses
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

/** Someone else's card after a scan or from the contacts: who it is, what is on it, and what can be done with it. */
@Composable
fun FriendScreen(first: String, scanned: CardLook?, all: List<String> = emptyList()) {
    var address by rememberSaveable(first) { mutableStateOf(first) }
    val repo = LocalRepo.current; val nav = LocalNav.current; val say = LocalSay.current; val ctx = LocalContext.current; val s by appState(); val scope = rememberWork(); val pen = rememberTextMeasurer(); val type = MaterialTheme.typography
    val f = remember(address) { Addresses.detect(address) }; LaunchedEffect(f) { if (f == null) nav.back() }; if (f == null) return; val w = s.wallet ?: return
    val saved = s.contacts.firstOrNull { it.address.equals(address, true) }; val own = s.wallets.firstOrNull { it.addresses[f].equals(address, true) }
    // The newest scan wins: a friend may have hidden the balance or changed the look since the contact was saved.
    LaunchedEffect(scanned, saved?.id) { if (scanned != null && saved != null && saved.look != scanned) repo.store.update { st -> st.copy(contacts = st.contacts.map { if (it.id == saved.id) it.copy(look = scanned) else it }) } }
    val look = scanned ?: saved?.look ?: CardLook(); val name = saved?.name ?: look.name.ifBlank { own?.name }
    val nets = s.nets.filter { it.family == f && !it.test }; var peek by remember { mutableStateOf<Repo.Peek?>(null) }; var busy by remember { mutableStateOf(false) }; var turn by remember { mutableIntStateOf(0) }; var every by remember { mutableStateOf(false) }; var edit by remember { mutableStateOf(false) }
    LaunchedEffect(address, look.hide, turn) { if (!look.hide && nets.isNotEmpty()) { peek = null; peek = repo.peek(f, address) } }
    val coat = coat()
    val p = peek; val dead = p != null && p.silent.size == p.asked; val twin = if (saved == null && own == null && look.name.isNotBlank()) s.contacts.firstOrNull { it.family == f && it.name.equals(look.name, true) } else null

    Screen(if (own != null) tr("Твоя картка", "Your card") else tr("Картка", "Card"), { nav.back() }, large = false, bottom = if (w.canSign && f in w.addresses && own?.id != w.id) ({ BigButton(tr("Надіслати", "Send"), { nav.go(SendPage(null, address)) }, icon = R.drawable.h_arrow_up_right) }) else null) {
        item { Face(look, name, f, address, nets, s, p, dead) }
        if (all.size > 1) item { val each = all.mapNotNull { a -> Addresses.detect(a)?.let { it to a } }.toMap(); Nets(each.keys.toList(), f) { address = each.getValue(it) } }
        if (twin != null) item { Note(tr("У твоїх контактах «{0}» має іншу адресу. Уточни, чия це картка, перш ніж надсилати.", "“{0}” in your contacts has a different address. Check whose card this is before sending.", twin.name), Tone.DANGER) }
        if (own != null) item { Note(if (own.id == w.id) tr("Це адреса гаманця, яким ти зараз користуєшся.", "This is the address of the wallet you are using now.") else tr("Це твій гаманець «{0}».", "This is your wallet “{0}”.", own.name)) }
        if (!w.canSign) item { Note(tr("Поточний гаманець лише для перегляду, тому надіслати з нього не можна.", "The current wallet is view-only, so it cannot send.")) }
        if (dead) item { Note(tr("Не вдалося завантажити баланс.", "Could not load the balance."), Tone.WARN, action = tr("Ще раз", "Try again")) { turn++ } }
        else if (p != null && p.silent.isNotEmpty()) item { Note(tr("Не відповіли: {0}. Там може бути ще щось.", "No answer from {0}. There may be more there.", p.silent.joinToString { it.title }), Tone.WARN, action = tr("Ще раз", "Try again")) { turn++ } }
        item { Group {
            if (saved != null) row(tr("Змінити контакт", "Edit contact"), tr("Збережено як «{0}»", "Saved as “{0}”", saved.name), R.drawable.h_user) { edit = true } else if (own == null) row(tr("Зберегти в контакти", "Save to contacts"), tr("Картка лишиться в тебе", "The card stays with you"), R.drawable.h_user_plus) { edit = true }
            row(tr("Копіювати адресу", "Copy address"), Fmt.short(address, 10, 8), R.drawable.h_document_duplicate, trailing = {}) { copy(ctx, address) }
            row(tr("Поділитися карткою", "Share the card"), icon = R.drawable.h_share, trailing = { if (busy) LoadingIndicator(Modifier.size(24.dp)) }) { if (!busy) { busy = true; scope.launch { try { shareImage(ctx, picture(ctx, pen, type, coat, look.copy(name = look.name.ifBlank { name ?: familyName(f) }), f, address, nets.ifEmpty { listOf(main(f)) }), address) } catch (e: Exception) { if (e is CancellationException) throw e; shareText(ctx, address) } finally { busy = false } } } }
        } }
        if (p != null && !look.hide && p.coins.isNotEmpty()) item { Group(tr("Монети на картці", "Coins on the card")) {
            (if (every) p.coins else p.coins.take(5)).forEach { h -> row(h.asset.symbol, h.asset.net.title, leading = { AssetLogo(h.asset, 40.dp) }, trailing = { Column(horizontalAlignment = Alignment.End) { Text(Fmt.amount(h.amount), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface); if (h.value != null) Text(Fmt.money(h.value, s.settings.currency), style = MaterialTheme.typography.bodySmall) } }) }
            if (!every && p.coins.size > 5) row(tr("Показати всі", "Show all"), p.coins.size.toString(), R.drawable.h_chevron_down, trailing = {}) { every = true }
        } }
    }
    if (edit) ContactSheet(saved ?: Contact("", look.name, address, f, look.takeIf { scanned != null })) { edit = false }
}

/** The card itself, with the balance where the owner's own card has the code. */
@Composable
private fun Face(look: CardLook, name: String?, f: Family, address: String, nets: List<Net>, s: AppState, p: Repo.Peek?, dead: Boolean) {
    val k = coat(); val t = MaterialTheme.typography
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(36.dp)).background(k.ground).padding(horizontal = 24.dp, vertical = 22.dp)) {
        if (look.pic.isNotEmpty()) FacePic(look.pic, 92.dp, Modifier.padding(bottom = 16.dp))
        Column { FitText(name ?: tr("Картка без імені", "Card without a name"), t.headlineLarge, color = k.ink); Text(places(nets.ifEmpty { listOf(main(f)) }), style = t.titleSmall, color = k.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(28.dp))
        Column(Modifier.fillMaxWidth()) {
            AnimatedContent(Triple(look.hide, p, dead), label = "sum") { (hide, x, off) -> Column(Modifier.fillMaxWidth().heightIn(min = 56.dp), Arrangement.Center) { when {
                hide -> Row(verticalAlignment = Alignment.CenterVertically) { HIcon(R.drawable.h_eye_slash, tint = k.ink); Spacer(Modifier.width(10.dp)); Text(tr("Власник приховав баланс", "The owner has hidden the balance"), style = t.titleMedium, color = k.ink) }
                nets.isEmpty() -> Text(tr("Цю мережу вимкнено в налаштуваннях", "This network is off in the settings"), style = t.titleMedium, color = k.ink)
                x == null -> LoadingIndicator(Modifier.size(48.dp).clearAndSetSemantics { contentDescription = tr("Завантаження балансу", "Loading the balance") }, color = k.ink)
                off -> Text(tr("Баланс невідомий", "Balance unknown"), style = t.headlineMedium, color = k.ink)
                else -> { Text(tr("Баланс", "Balance"), style = t.labelLarge, color = k.ink); FitText(x.sum?.let { (if (x.silent.isEmpty()) "" else "≥ ") + Fmt.money(it, s.settings.currency) } ?: x.coins.first().let { "${Fmt.amount(it.amount)} ${it.asset.symbol}" }, t.displaySmall, color = k.ink) }
            } } }
            Spacer(Modifier.height(4.dp)); Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { NetLogo(main(f), 20.dp); Text(Fmt.short(address, 10, 8), Modifier.clearAndSetSemantics { contentDescription = address }, style = t.titleSmall, color = k.ink) }
        }
    }
}
