package ua.skhovok.wallet.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import kotlin.math.roundToInt

/** In place of a part of the app that the author has closed. */
@Composable
fun Closed(why: String, modifier: Modifier = Modifier) = Empty(R.drawable.h_no_symbol, tr("Тимчасово недоступно", "Not available for now"), why, modifier)

/** The author's words on the home screen. They stay until read or until their time is over. */
@Composable
fun NoticeCard(n: Notice, modifier: Modifier = Modifier) { val repo = LocalRepo.current; val said = n.said()
    Note(said.text, when (n.level) { "danger" -> Tone.DANGER; "warn" -> Tone.WARN; else -> Tone.INFO }, modifier, said.title, tr("Зрозуміло", "Got it")) { repo.store.update { it.copy(voice = it.voice.copy(shut = n.id)) } } }

/** The author's question on the home screen. After the answer it shows how the others have answered, until it is put away. */
@Composable
fun PollCard(p: Poll, modifier: Modifier = Modifier) {
    val repo = LocalRepo.current; val s by appState(); val c = MaterialTheme.colorScheme; val said = p.said(); val haptic = LocalHapticFeedback.current; val scope = rememberWork(); val v = s.voice.vote.takeIf { it.id == p.id }; val done = v != null && v.pick >= 0
    var busy by remember(p.id) { mutableStateOf<Int?>(null) }; var err by remember(p.id) { mutableStateOf<String?>(null) }
    Surface(modifier, RoundedCornerShape(24.dp), c.surfaceContainerHighest) { Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp).animateContentSize(), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(if (done) tr("Дякую за відповідь", "Thank you for the answer") else tr("Розробник питає", "A question from the developer"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            IconButton({ repo.store.update { it.copy(voice = it.voice.copy(vote = (v ?: Vote(p.id, told = true)).copy(shut = true))) } }, Modifier.offset(x = 12.dp)) { HIcon(R.drawable.h_x_mark, tr("Закрити", "Close"), size = 20.dp, tint = c.onSurfaceVariant) } }
        Text(said.q, Modifier.padding(bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        if (done) { val sum = v.all.sum().coerceAtLeast(1); said.options.forEachIndexed { i, o -> val part = (v.all.getOrNull(i) ?: 0) / sum.toFloat(); val mine = i == v.pick
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(true) { }, Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { if (mine) HIcon(R.drawable.h_check_circle, tr("Твоя відповідь", "Your answer"), size = 18.dp, tint = c.primary); Text(o, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.onSurface); Text("${(part * 100).roundToInt()}%", style = MaterialTheme.typography.titleMedium, color = c.onSurface) }
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.onSurface.copy(alpha = .1f))) { if (part > 0) Box(Modifier.fillMaxWidth(part).fillMaxHeight().unroll().clip(CircleShape).background(if (mine) c.primary else c.onSurfaceVariant)) } } } }
        else said.options.forEachIndexed { i, o -> Button({ scope.launch { busy = i; err = null; try { Owner.vote(repo, p, i); haptic.performHapticFeedback(HapticFeedbackType.Confirm) } catch (e: Owner.Refused) { err = tr("Опитування вже закінчилося.", "The poll is over.") } catch (e: java.io.IOException) { err = explain(e) } finally { busy = null } } }, ButtonDefaults.shapes(), Modifier.press().fillMaxWidth().heightIn(min = 52.dp), busy == null, ButtonDefaults.buttonColors(c.surfaceBright, c.onSurface), elevation = null) {
            if (busy == i) { LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current); Spacer(Modifier.width(8.dp)) }; Text(o, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium) } }
        err?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodyMedium) }
    } }
}

/** Letters to the author and his answers. */
@Composable
fun TalkScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val c = MaterialTheme.colorScheme; val haptic = LocalHapticFeedback.current; val scope = rememberWork(); val shut = s.closed(Part.TALK)
    var text by rememberSaveable { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (s.voice.letters.isNotEmpty()) try { Owner.write(repo) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    LaunchedEffect(s.voice.letters) { val last = s.voice.letters.maxOfOrNull { it.done } ?: 0; if (last > s.voice.heard) repo.store.update { it.copy(voice = it.voice.copy(heard = last)) } }
    Screen(tr("Написати розробнику", "Write to the developer"), { nav.back() }, bottom = if (shut != null) null else ({ BigButton(tr("Надіслати", "Send"), { if (Owner.secret(text)) { err = tr("Тут є щось схоже на фразу або ключ. Не показуй їх нікому, навіть розробникові.", "This looks like a phrase or a key. Never show them to anyone, not even to the developer."); haptic.performHapticFeedback(HapticFeedbackType.Reject) } else scope.launch { busy = true; err = null
        try { Owner.write(repo, text.trim()); haptic.performHapticFeedback(HapticFeedbackType.Confirm); text = "" } catch (e: Owner.Refused) { err = when (e.why) { "many" -> tr("Сьогодні ти вже написав тричі. Продовжимо завтра.", "You have written three times today. Let's go on tomorrow."); "full" -> tr("Сьогодні вже багато листів. Спробуй завтра.", "There are many letters today. Try tomorrow."); "barred" -> tr("Зараз листи не приймаються.", "Letters are not accepted right now."); else -> refused("") } } catch (e: java.io.IOException) { err = explain(e) } finally { busy = false } } }, enabled = text.isNotBlank(), busy = busy, icon = R.drawable.h_paper_airplane) })) {
        if (shut != null) item("shut") { Closed(shut) }
        else { item("text") { Field(text, { text = it.take(500); err = null }, tr("Твій лист", "Your letter"), single = false, lines = 4, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), error = err) }
            item("note") { Text(tr("Розробник побачить текст, код пристрою {0}, версію й мову Сховку. Відповідь прийде сюди й сповіщенням.", "The developer will see the text, the device code {0}, and Skhovok's version and language. The answer comes here and as a notification.", remember { Owner.pretty(Owner.number(Owner.key(repo.store))) }), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } }
        s.voice.letters.forEach { l -> item(l.id) { Panel(padding = PaddingValues(16.dp)) {
            Text(Fmt.dateTime(l.at), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant); Text(l.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge)
            if (l.reply.isNotEmpty()) Surface(Modifier.padding(top = 12.dp).fillMaxWidth(), RoundedCornerShape(18.dp), c.primaryContainer) { Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) { Text(tr("Відповідь розробника", "The developer's answer"), style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer); Text(l.reply, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyLarge, color = c.onPrimaryContainer) } }
        } } }
    }
}

@Composable
fun RewardScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val c = MaterialTheme.colorScheme; val haptic = LocalHapticFeedback.current; val scope = rememberWork(); val r = s.voice.reward
    val coins = remember(w.id) { listOf(Net.BASE, Net.SOLANA).mapNotNull { n -> Catalog.tokens.firstOrNull { it.net == n && it.symbol == "USDC" }?.takeIf { w.address(n) != null } } }
    var text by rememberSaveable { mutableStateOf("") }; var net by rememberSaveable { mutableStateOf(coins.firstOrNull()?.net) }; var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }; val coin = coins.firstOrNull { it.net == net }
    LaunchedEffect(Unit) { if (r.state == "new" || r.state == "ok") try { Owner.reward(repo); repo.store.update { it.copy(voice = it.voice.copy(reward = it.voice.reward.copy(told = true))) } } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    val shut = s.closed(Part.REWARD); val open = r.again(System.currentTimeMillis())
    Screen(tr("Винагорода", "Reward"), { nav.back() }, bottom = if (shut != null || !open || coin == null) null else ({ BigButton(tr("Надіслати заявку", "Send the request"), { if (Owner.secret(text)) err = tr("Тут є щось схоже на фразу або ключ. Не показуй їх нікому, навіть розробникові.", "This looks like a phrase or a key. Never show them to anyone, not even to the developer.") else scope.launch { busy = true; err = null
        try { Owner.reward(repo, text.trim(), coin, w.address(coin.net)!!); haptic.performHapticFeedback(HapticFeedbackType.Confirm); text = "" } catch (e: Owner.Refused) { err = refused(e.why) } catch (e: java.io.IOException) { err = explain(e) } finally { busy = false } } }, enabled = text.isNotBlank(), busy = busy, icon = R.drawable.h_paper_airplane) })) {
        if (r.state != "none") item("last") { val sum = Fmt.amount(java.math.BigDecimal(r.sum.toString())) + " USDC"; val good = r.state == "ok" || r.state == "paid"
            Panel(color = if (good) c.primaryContainer else c.surfaceBright) { val ink = if (good) c.onPrimaryContainer else c.onSurface
                if (good) Text(sum, style = MaterialTheme.typography.displaySmall, color = ink)
                Text(when (r.state) { "new" -> tr("Заявку надіслано", "The request is sent"); "ok" -> tr("Схвалено", "Approved"); "paid" -> tr("Надіслано на твою адресу", "Sent to your address"); else -> tr("Цього разу ні", "Not this time") }, style = MaterialTheme.typography.titleLarge, color = ink)
                Text(r.reply.ifBlank { when (r.state) { "new" -> tr("Розробник прочитає її сам. Відповідь прийде сюди й сповіщенням.", "The developer reads it in person. The answer comes here and as a notification."); "ok" -> tr("Розробник надішле гроші сам, це може зайняти кілька днів.", "The developer sends the money in person, which may take a few days."); "paid" -> tr("Дякую, що допомагаєш Сховку.", "Thank you for helping Skhovok."); else -> tr("Нову заявку можна подати через тиждень після попередньої.", "A new request can be made a week after the last one.") } }, Modifier.padding(top = 6.dp), color = ink) } }
        if (shut != null) item("shut") { Closed(shut) }
        else if (coin == null) item("none") { Note(tr("Потрібен гаманець з адресою Ethereum або Solana.", "You need a wallet with an Ethereum or Solana address."), Tone.WARN) }
        else if (open) {
            item("text") { Field(text, { text = it.take(400) }, tr("За що винагорода", "What the reward is for"), single = false, keyboard = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), hint = tr("Наприклад: знайшов помилку, допоміг з перекладом, розповів про Сховок", "For example: found a bug, helped with a translation, told others about Skhovok"), error = err) }
            if (coins.size > 1) item("net") { SectionTitle(tr("Куди отримати", "Where to receive")); Choice(coins.map { it.net to it.net.title }, net!!, { net = it; haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }) }
            item("note") { Text(tr("Розробник сам вирішує, кому й скільки дати, тому винагорода не гарантована. Він побачить цей текст, код пристрою {0} і твою адресу в мережі {1}, а за адресою видно її баланс.", "The developer decides who gets a reward and how much, so it is not guaranteed. They will see this text, the device code {0} and your {1} address, and an address shows its balance.", remember { Owner.pretty(Owner.number(Owner.key(repo.store))) }, coin.net.title), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
            item("scam") { Note(tr("За винагороду ніколи не треба платити чи називати фразу. Хто просить про це, той шахрай.", "You never have to pay or name your phrase to get a reward. Whoever asks for that is a scammer."), Tone.WARN) }
        }
    }
}
private fun refused(why: String) = when (why) { "open" -> tr("Попередня заявка ще чекає на відповідь.", "Your last request is still waiting for an answer."); "soon" -> tr("Нову заявку можна подати через тиждень після попередньої.", "A new request can be made a week after the last one."); "full" -> tr("Сьогодні вже багато заявок. Спробуй завтра.", "There are many requests today. Try tomorrow."); "barred" -> tr("Розробник закрив це для твого телефона. Свої гроші ти можеш надіслати будь-коли.", "The developer has closed this for your phone. You can send your money at any time."); else -> tr("Щось пішло не так. Спробуй ще раз.", "Something went wrong. Try again.") }

/** The code by which the author can find this phone, and the switch for being counted. */
@Composable
fun DeviceGroup() { val repo = LocalRepo.current; val s by appState(); val ctx = LocalContext.current; val say = LocalSay.current; val code = remember { Owner.pretty(Owner.number(Owner.key(repo.store))) }
    Group { row(tr("Код пристрою", "Device code"), code, R.drawable.h_identification, trailing = { HIcon(R.drawable.h_document_duplicate, tr("Копіювати", "Copy"), size = 20.dp) }) { copy(ctx, code) }
        switch(tr("Рахувати цей телефон", "Count this phone"), tr("Раз на день: версія й мова. Без адрес, сум і коду", "Once a day: the version and the language. No addresses, sums or code"), R.drawable.h_chart_bar, s.settings.count) { on -> repo.store.settings { it.copy(count = on) } }
        switch(tr("Повідомляти про збої", "Report errors"), tr("Лише версія, Android і місце в коді", "Only the version, Android and the place in the code"), R.drawable.h_lifebuoy, s.settings.tellCrash) { on -> repo.store.settings { it.copy(tellCrash = on) } } } }
