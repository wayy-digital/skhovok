package ua.skhovok.wallet.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

private fun tongue() = when (appLang) { Lang.RU -> "ru"; Lang.UK -> "uk"; else -> "en" }
/** The terms and the privacy policy, in the language of the app when the site has it. */
fun law(page: String) = BuildConfig.SITE + (if (appLang == Lang.RU) "" else "/" + tongue()) + "/" + page

private fun told(why: String) = when (why) {
    "google", "ticket", "pass" -> tr("Вхід не вдався або застарів. Спробуй ще раз.", "Signing in did not work or has expired. Try again.")
    "many", "full", "wait" -> tr("На сьогодні змін досить. Спробуй завтра.", "Enough changes for today. Try tomorrow.")
    "pic" -> tr("Ця картинка не підходить. Вибери іншу.", "This picture does not fit. Choose another.")
    "name", "taken", "words" -> tr("Таке ім'я не підходить. Вибери інше.", "This name does not fit. Choose another.")
    "barred" -> tr("Розробник заборонив тобі ставити фото.", "The developer has forbidden you to set photos.")
    else -> tr("Не вдалося. Перевір інтернет і спробуй ще раз.", "It did not work. Check the internet and try again.")
}
private fun why(e: Throwable) = told((e as? People.Refused)?.why ?: "net")

/** One's own face: the photo from this phone, or the first letter of the name. */
@Composable
fun MyFace(me: Me, size: Dp, modifier: Modifier = Modifier) { val c = MaterialTheme.colorScheme; val dir = LocalContext.current.filesDir
    val pic = remember(me.have) { if (me.have.isEmpty()) null else runCatching { BitmapFactory.decodeFile(People.file(dir).path)?.asImageBitmap() }.getOrNull() }
    Box(modifier.size(size).clip(RoundedCornerShape(size * .32f)).background(c.secondaryContainer), Alignment.Center) {
        if (pic != null) Image(pic, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (me.name.isNotBlank()) Text(me.name.trim().take(1).uppercase(), color = c.onSecondaryContainer, style = MaterialTheme.typography.headlineMedium.copy(fontSize = (size.value * .44f).sp, lineHeight = (size.value * .5f).sp))
        else HIcon(R.drawable.h_user, size = size * .56f, tint = c.onSecondaryContainer) } }

/** Somebody's photo by the number on the card. Until it comes, and when it is no longer there, nothing stands in its place. */
@Composable
fun FacePic(id: String, size: Dp, modifier: Modifier = Modifier) { var here by remember(id) { mutableStateOf(true) }
    if (here) AsyncImage(People.url(id), tr("Фото", "Photo"), modifier.size(size).clip(RoundedCornerShape(size * .32f)).background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .12f)), contentScale = ContentScale.Crop, onError = { here = false }) }

/** The first page of all: how to sign in, and the consent without which neither button works. Those who had a wallet before see it once and can put it off: their money must never be out of reach. */
@Composable
fun JoinScreen() {
    val repo = LocalRepo.current; val s by appState(); val ctx = LocalContext.current; val c = MaterialTheme.colorScheme; val haptic = LocalHapticFeedback.current; val busy by People.busy.collectAsState(); val err by People.err.collectAsState()
    var ok by rememberSaveable { mutableStateOf(s.me.agreed >= People.TERMS) }; var miss by rememberSaveable { mutableStateOf(false) }; var tongue by remember { mutableStateOf(false) }; if (tongue) LangSheet { tongue = false }
    fun go(f: () -> Unit) { if (!ok) { miss = true; haptic.performHapticFeedback(HapticFeedbackType.Reject) } else { People.agree(repo); f() } }
    // On a low screen, or with very large letters, the words matter more than the falling coins.
    val pile = remember { StashState() }; val room = LocalConfiguration.current.let { it.screenHeightDp / it.fontScale >= 660 }; val old = s.wallets.isNotEmpty(); val link = TextLinkStyles(SpanStyle(color = c.primary, fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline))
    Column(Modifier.fillMaxSize().background(c.surfaceContainer).systemBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.mark), null, Modifier.size(34.dp), tint = c.primary); Spacer(Modifier.width(10.dp)); Text(tr("Сховок", "Skhovok"), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            TextButton({ tongue = true }) { HIcon(R.drawable.h_language, size = 18.dp); Spacer(Modifier.width(8.dp)); Text(appLang.title) } }
        if (room) BoxWithConstraints(Modifier.weight(1f).widthIn(max = 560.dp).padding(vertical = 12.dp)) { Stash(remember { firstCoins() }, pile, {}, tr("Монети падають у сховок", "Coins falling into the stash"), height = maxHeight) }
        Column((if (room) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())).widthIn(max = 560.dp), Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
            Text(tr("Твоя крипта.\nТвої ключі.", "Your crypto.\nYour keys."), Modifier.semantics { heading() }, style = MaterialTheme.typography.displaySmall)
            Text(tr("Вибери, як увійти. Ключі в будь-якому разі лишаються тільки на цьому телефоні.", "Choose how to sign in. Either way the keys stay on this phone only."), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            val asks = tr("Приймаю {0} та {1}", "I accept the {0} and the {1}"); val a = tr("умови користування", "terms of use"); val b = tr("політику приватності", "privacy policy")
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(24.dp)).background(c.surfaceBright).then(if (miss) Modifier.border(2.dp, c.error, RoundedCornerShape(24.dp)) else Modifier).toggleable(ok, role = Role.Checkbox) { ok = it; miss = false }.padding(start = 8.dp, top = 10.dp, bottom = 10.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(ok, null, Modifier.padding(12.dp))
                Text(buildAnnotatedString { var i = 0; for (m in Regex("\\{(\\d)\\}").findAll(asks)) { append(asks.substring(i, m.range.first)); val first = m.groupValues[1] == "0"; withLink(LinkAnnotation.Clickable(if (first) "terms" else "privacy", link) { outside(ctx, law(if (first) "terms" else "privacy")) }) { append(if (first) a else b) }; i = m.range.last + 1 }; append(asks.substring(i)) }, style = MaterialTheme.typography.bodyLarge, color = c.onSurface) }
            val note = if (miss) tr("Спершу постав галочку", "Tick the box first") else err?.let { told(it) }
            if (note != null) Text(note, Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = c.error)
            BigButton(tr("Увійти через Google", "Sign in with Google"), { go { outside(ctx, People.door(repo, tongue())) } }, Modifier.fillMaxWidth(), busy = busy)
            BigButton(tr("Лише на цьому телефоні", "On this phone only"), { go { People.here(repo) } }, Modifier.fillMaxWidth(), R.drawable.h_lock_closed, tonal = true)
        }
        if (old) TextButton({ People.later(repo) }, Modifier.padding(top = 4.dp).heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = c.onSurfaceVariant)) { Text(tr("Не зараз", "Not now"), style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
fun ProfileScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val me = s.me; val ctx = LocalContext.current; val dir = ctx.filesDir; val c = MaterialTheme.colorScheme; val scope = rememberWork(); val say = LocalSay.current
    var name by rememberSaveable(me.name) { mutableStateOf(me.name) }; var err by remember { mutableStateOf<String?>(null) }; var work by remember { mutableStateOf<String?>(null) }; var sure by rememberSaveable { mutableStateOf<String?>(null) }; val back by People.err.collectAsState(); val busy by People.busy.collectAsState()
    LaunchedEffect(me.google) { try { People.look(repo, dir) } catch (e: Exception) { if (e is CancellationException) throw e } }
    fun run(what: String, f: suspend () -> Unit) { if (work == null) scope.launch { work = what; err = null; try { f() } catch (e: Exception) { if (e is CancellationException) throw e; err = why(e) } finally { work = null } } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) run("pic") { val b = withContext(Dispatchers.Default) { runCatching { ctx.contentResolver.openInputStream(u)!!.use { it.readNBytes(40_000_000) } }.getOrNull()?.let { runCatching { People.shrink(it) }.getOrNull() } } ?: throw People.Refused("pic"); People.face(repo, dir, b) } }
    fun choose() { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { err = tr("На телефоні немає галереї.", "There is no gallery on this phone.") } }
    val can = me.google && !me.barred; val new = CardCode.clean(name) != me.name
    Screen(tr("Профіль", "Profile"), { nav.back() }, large = false, bottom = if (new) ({ BigButton(tr("Зберегти", "Save"), { run("name") { People.name(repo, name); say(tr("Збережено", "Saved")) } }, Modifier.fillMaxWidth(), busy = work == "name") }) else null) {
        item { Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Box { val change = if (me.have.isEmpty()) tr("Поставити фото", "Set a photo") else tr("Змінити фото", "Change the photo")
                Box(Modifier.clip(RoundedCornerShape(42.dp)).then(if (can) Modifier.clickableFace(change) { if (work == null) choose() } else Modifier)) { MyFace(me, 132.dp); if (work == "pic") Box(Modifier.matchParentSize().background(c.scrim.copy(alpha = .4f)), Alignment.Center) { LoadingIndicator(Modifier.size(56.dp), color = c.primaryContainer) } }
                Box(Modifier.align(Alignment.BottomEnd).offset(8.dp, 8.dp).size(44.dp).clip(CircleShape).background(c.surfaceContainer).padding(4.dp).clip(CircleShape).background(if (can) c.primary else c.surfaceContainerHighest), Alignment.Center) { HIcon(if (can) R.drawable.h_camera else R.drawable.h_lock_closed, size = 20.dp, tint = if (can) c.onPrimary else c.onSurfaceVariant) } }
            Text(if (me.google) tr("Вхід через Google", "Signed in with Google") else tr("Лише на цьому телефоні", "On this phone only"), style = MaterialTheme.typography.titleMedium, color = c.onSurfaceVariant)
        } }
        (err ?: back?.let { told(it) })?.let { t -> item { Note(t, Tone.DANGER) } }
        if (me.google) { if (me.barred) item { Note(tr("Розробник заборонив тобі ставити фото.", "The developer has forbidden you to set photos.")) } else if (me.wait.isNotEmpty()) item { Note(tr("Фото на перевірці. Поки його бачиш лише ти.", "The photo is being checked. For now only you see it.")) }
            else if (me.no.isNotEmpty()) item { Note(tr("Фото не прийнято.", "The photo was not accepted.") + (if (me.no == "-") "" else " " + me.no), Tone.WARN) } }
        item { Field(name, { name = it.take(24) }, tr("Твоє ім'я", "Your name"), hint = tr("Його побачать ті, кому ти покажеш картку", "Seen by those you show the card to"), enabled = work != "name") }
        if (me.google) {
            item { Group { if (can) row(if (me.have.isEmpty()) tr("Поставити фото", "Set a photo") else tr("Змінити фото", "Change the photo"), tr("Став лише те, на що маєш право", "Set only what you have the right to use"), R.drawable.h_camera) { choose() }
                if (me.pic.isNotEmpty() || me.wait.isNotEmpty()) row(tr("Прибрати фото", "Remove the photo"), icon = R.drawable.h_x_mark, trailing = { if (work == "bare") LoadingIndicator(Modifier.size(24.dp)) }) { run("bare") { People.bare(repo, dir) } } } }
            item { Group { row(tr("Вийти з Google", "Sign out of Google"), tr("Ім'я лишиться на цьому телефоні, фото зникне з нього", "The name stays on this phone, the photo leaves it"), R.drawable.h_link_slash) { sure = "out" }
                row(tr("Видалити профіль", "Delete the profile"), tr("Ім'я й фото зітруться із сервера назавжди", "The name and the photo will be erased from the server for good"), R.drawable.h_trash, danger = true) { sure = "gone" } } }
        } else {
            item { Text(tr("Замість фото тут перша буква імені. Своє фото можна поставити після входу через Google.", "Instead of a photo there is the first letter of the name. You can set your own photo after signing in with Google."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant) }
            item { BigButton(tr("Увійти через Google", "Sign in with Google"), { outside(ctx, People.door(repo, tongue())) }, Modifier.fillMaxWidth(), busy = busy) }
        }
        item { Group { row(tr("Умови користування", "Terms of use"), icon = R.drawable.h_document_text) { openWeb(ctx, law("terms")) }; row(tr("Політика приватності", "Privacy policy"), icon = R.drawable.h_shield_check) { openWeb(ctx, law("privacy")) } } }
    }
    sure?.let { w -> AlertDialog({ sure = null }, { Button({ sure = null; if (w == "out") People.leave(repo, dir) else run("gone") { People.gone(repo, dir); say(tr("Профіль видалено", "The profile is deleted")) } }, colors = ButtonDefaults.buttonColors(c.error, c.onError)) { Text(if (w == "out") tr("Вийти", "Sign out") else tr("Видалити", "Delete")) } }, dismissButton = { TextButton({ sure = null }) { Text(tr("Скасувати", "Cancel")) } },
        title = { Text(if (w == "out") tr("Вийти з Google?", "Sign out of Google?") else tr("Видалити профіль?", "Delete the profile?")) }, text = { Text(tr("Гаманець і гроші лишаться на цьому телефоні.", "The wallet and the money stay on this phone.") + " " + (if (w == "out") tr("Увійдеш знову, і фото повернеться.", "Sign in again and the photo comes back.") else tr("Повернути ім'я й фото не вийде.", "The name and the photo cannot be brought back."))) }) }
}
private fun Modifier.clickableFace(label: String, f: () -> Unit) = this.then(Modifier.semantics { contentDescription = label }).then(androidx.compose.ui.Modifier.toggleable(false, role = Role.Button) { f() })
