package ua.skhovok.wallet.ui.screens

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.Biometrics
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*

private const val PIN = 6
private val pinShapes = listOf(MaterialShapes.Sunny, MaterialShapes.Clover4Leaf, MaterialShapes.Pentagon, MaterialShapes.Cookie9Sided, MaterialShapes.Gem, MaterialShapes.Flower)

/** PIN keypad. Each digit appears as its own shape. [misses] grows after a wrong PIN: the row shakes and clears. */
@Composable
fun PinPad(title: String, text: String?, misses: Int, onDone: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, error: Boolean = false, onBio: (() -> Unit)? = null, top: (@Composable () -> Unit)? = null) {
    var pin by remember { mutableStateOf("") }; val shake = remember { Animatable(0f) }; val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme
    LaunchedEffect(misses) { if (misses > 0) { haptic.performHapticFeedback(HapticFeedbackType.Reject); shake.animateTo(0f, keyframes { durationMillis = 380; -22f at 50; 20f at 120; -14f at 190; 9f at 260 }); pin = "" } }
    fun press(ch: Char) { if (enabled && !busy && pin.length < PIN) { haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap); pin += ch; if (pin.length == PIN) onDone(pin) } }
    Column(modifier.fillMaxSize().systemBarsPadding().padding(24.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
            top?.invoke()
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(8.dp))
            Text(text.orEmpty(), Modifier.heightIn(min = 40.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = if (error) c.error else c.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(28.dp))
            Row(Modifier.graphicsLayer { translationX = shake.value * density }.semantics(mergeDescendants = true) { contentDescription = tr("Введено {0} з {1}", "{0} of {1} entered", pin.length, PIN) }, Arrangement.spacedBy(14.dp)) {
                repeat(PIN) { i ->
                    val on = i < pin.length; val k by animateFloatAsState(if (on) 1f else .42f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "dot"); val turn by animateFloatAsState(if (on) 0f else -90f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "turn")
                    Box(Modifier.size(28.dp).graphicsLayer { scaleX = k; scaleY = k; rotationZ = turn }.clip((if (on) pinShapes[i] else MaterialShapes.Circle).toShape()).background(if (on) (if (error && misses > 0 && shake.isRunning) c.error else c.primary) else c.outlineVariant))
                }
            }
            Box(Modifier.height(44.dp).padding(top = 14.dp)) { if (busy) LoadingIndicator(Modifier.size(30.dp)) }
        }
        Column(Modifier.widthIn(max = 340.dp), Arrangement.spacedBy(10.dp)) {
            for (r in listOf("123", "456", "789", "b0x")) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                for (ch in r) Box(Modifier.weight(1f).height(68.dp)) {
                    when (ch) {
                        'b' -> if (onBio != null) PadKey({ onBio() }, tr("Відбиток або обличчя", "Fingerprint or face"), enabled) { HIcon(R.drawable.h_finger_print, size = 30.dp) }
                        'x' -> PadKey({ if (pin.isNotEmpty() && !busy) { haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap); pin = pin.dropLast(1) } }, tr("Стерти", "Delete"), pin.isNotEmpty()) { HIcon(R.drawable.h_backspace, size = 26.dp) }
                        else -> PadKey({ press(ch) }, null, enabled, filled = true) { Text(ch.toString(), style = MaterialTheme.typography.headlineMedium) }
                    }
                }
            }
        }
    }
}

/** A keypad key: a pill that turns into a rounded square while pressed. */
@Composable
fun PadKey(onClick: () -> Unit, label: String?, enabled: Boolean = true, filled: Boolean = false, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    IconButton(onClick, IconButtonDefaults.shapes(MaterialTheme.shapes.extraLarge.copy(all = androidx.compose.foundation.shape.CornerSize(50)), RoundedCornerShape(16.dp)), Modifier.fillMaxSize().then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier), enabled,
        IconButtonDefaults.iconButtonColors(containerColor = if (filled) c.surfaceBright else androidx.compose.ui.graphics.Color.Transparent, contentColor = c.onSurface)) { content() }
}

private fun waitText(until: Long, now: Long): String { val s = ((until - now) / 1000).coerceAtLeast(1); return tr("Забагато спроб. Зачекай ", "Too many tries. Wait ") + if (s >= 60) tr("{0} хв", "{0} min", (s + 59) / 60) else tr("{0} с", "{0} s", s) }

@Composable
private fun PinCheck(title: String, sub: String?, bio: Biometrics, auto: Boolean, door: Door? = null, top: (@Composable () -> Unit)? = null, onOk: () -> Unit) {
    val repo = LocalRepo.current; val scope = rememberWork(); var misses by remember { mutableIntStateOf(0) }; var msg by remember { mutableStateOf<String?>(null) }
    var until by remember { mutableLongStateOf(0L) }; var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }; var busy by remember { mutableStateOf(false) }; LaunchedEffect(busy) { door?.asking = busy }
    val s by appState(); val canBio = s.settings.biometrics && repo.vault.hasBiometric && bio.available
    // Counted from the moment the phone was turned on, as the vault does: moving the clock must not even seem to help.
    LaunchedEffect(until) { while (SystemClock.elapsedRealtime() < until) { now = SystemClock.elapsedRealtime(); delay(500) }; now = SystemClock.elapsedRealtime() }
    val waiting = now < until
    fun scan() = scope.launch {
        val c = repo.vault.biometricCipher()
        if (c == null) { repo.vault.dropBiometric(); repo.store.settings { it.copy(biometrics = false) }; msg = tr("Біометрію на телефоні змінено. Введи PIN і ввімкни її знову в налаштуваннях.", "Biometrics changed on this phone. Enter the PIN and turn it on again in settings."); return@launch }
        bio.check(c, title)?.let { if (repo.vault.unlockWith(it)) onOk() }
    }
    LaunchedEffect(Unit) { if (auto && canBio) scan() }
    PinPad(title, if (waiting) waitText(until, now) else msg ?: sub, misses, { pin ->
        busy = true
        scope.launch {
            try { when (val r = repo.vault.unlock(pin)) {
                PinResult.Ok -> onOk()
                is PinResult.Wrong -> { msg = tr("Неправильний PIN. ", "Wrong PIN. ") + tr("Залишилося спроб: {0}", "Tries left: {0}", r.left); misses++ }
                is PinResult.Wait -> { now = SystemClock.elapsedRealtime(); until = now + r.ms; msg = null; misses++ }
            } } finally { busy = false }
        }
    }, enabled = !waiting, busy = busy, error = msg != null || waiting, onBio = if (canBio && !waiting) ({ scan() }) else null, top = top)
}

@Composable
fun LockScreen(bio: Biometrics) {
    val c = MaterialTheme.colorScheme; val far = remember { Door.fresh.also { Door.fresh = false } }; val d = remember { Door() }; var from by remember { mutableStateOf(Offset.Zero) }; var to by remember { mutableStateOf<Offset?>(null) }
    // On a low screen there is no room over the PIN, and the logo leaves once it has done its part.
    val room = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 640
    LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; d.greet(far) }; LaunchedEffect(d.asking) { d.wait(d.asking) }
    val bg = colorResource(R.color.splash_bg); val was = Hide(colorResource(R.color.splash_back), colorResource(R.color.splash_mid), colorResource(R.color.splash_front), colorResource(R.color.splash_clasp)); val on = c.surfaceContainer
    val now = Hide(lerp(on, c.primary, .28f), lerp(on, c.primary, .58f), c.primary, c.onPrimary)
    Box(Modifier.fillMaxSize().drawBehind { drawRect(lerp(bg, c.surfaceContainer, d.rise.value)) }.onGloballyPositioned { from = it.boundsInRoot().center }) {
        Box(Modifier.graphicsLayer { alpha = ((d.rise.value - .6f) / .4f).coerceIn(0f, 1f); translationY = (1f - d.rise.value) * 28.dp.toPx() }) {
            PinCheck(tr("Вітаю у Сховку", "Welcome back"), tr("Введи PIN, щоб відкрити гаманець", "Enter your PIN to open the wallet"), bio, true, door = d, top = if (room) ({ Spacer(Modifier.padding(bottom = 18.dp).size(88.dp).onGloballyPositioned { to = it.positionInRoot() + Offset(it.size.width / 2f, it.size.height / 2f) }) }) else null) {} }
        // Android draws its logo on a field of 288 dp in the very middle.
        d.rise.value.let { k -> Purse(d, Hide(lerp(was.back, now.back, k), lerp(was.mid, now.mid, k), lerp(was.front, now.front, k), lerp(was.clasp, now.clasp, k)), Modifier.align(Alignment.Center).requiredSize(288.dp).graphicsLayer { val r = d.rise.value; val k = 1f - .4f * r; scaleX = k; scaleY = k; val t = to; if (t != null) { translationX = (t.x - from.x) * r; translationY = (t.y - from.y) * r } else alpha = 1f - r }) }
    }
}

@Composable
fun AuthScreen(reason: String, bio: Biometrics, onOk: () -> Unit, onCancel: () -> Unit) {
    BackHandler { onCancel() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) { Box { PinCheck(reason, tr("Підтвердь, що це ти", "Confirm it is you"), bio, true, onOk = onOk); Box(Modifier.statusBarsPadding().padding(8.dp)) { BackButton(onCancel, close = true) } } }
}

// ---------------------------------------------------------------- first run

/** What falls into the stash on the first pages. */
internal fun firstCoins() = listOf(Net.BITCOIN to .3f, Net.ETHEREUM to .2f, Net.SOLANA to .12f, Net.TRON to .1f, Net.BNB to .1f, Net.AVALANCHE to .07f, Net.POLYGON to .05f).map { (n, s) -> Nugget(n.native.id, s, n.native.logo, n.symbol, androidx.compose.ui.graphics.Color(n.color)) }

@Composable
fun WelcomeScreen() {
    val nav = LocalNav.current; val repo = LocalRepo.current; val c = MaterialTheme.colorScheme; val pile = remember { StashState() }
    val coins = remember { firstCoins() }
    val scope = rememberWork(); var busy by remember { mutableStateOf(false) }; var tongue by remember { mutableStateOf(false) }; if (tongue) LangSheet { tongue = false }
    fun next(what: String) { if (!repo.vault.exists) nav.go(NewPin(what)) else if (what == "import") nav.go(ImportWallet(true)) else { busy = true; scope.launch { firstWallet(repo); nav.start(Main) } } }
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.mark), null, Modifier.size(34.dp), tint = c.primary); Spacer(Modifier.width(10.dp))
            Text(tr("Сховок", "Skhovok"), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            TextButton({ tongue = true }) { HIcon(R.drawable.h_language, size = 18.dp); Spacer(Modifier.width(8.dp)); Text(appLang.title) }
        }
        BoxWithConstraints(Modifier.weight(1f).widthIn(max = 560.dp).padding(vertical = 12.dp)) { Stash(coins, pile, {}, tr("Монети падають у сховок", "Coins falling into the stash"), height = maxHeight) }
        Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(10.dp)) {
            Text(tr("Тепер гаманець", "Now the wallet"), style = MaterialTheme.typography.displaySmall)
            Text(tr("Ключі створюються й лишаються тільки на цьому телефоні.", "Keys are made and kept only on this phone."), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            BigButton(tr("Створити гаманець", "Create a wallet"), { next("create") }, busy = busy)
            BigButton(tr("У мене вже є гаманець", "I already have one"), { next("import") }, tonal = true)
        }
    }
}

@Composable
fun NewPinScreen(next: String, bio: Biometrics) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val scope = rememberWork(); val change = next == "change"
    var first by remember { mutableStateOf<String?>(null) }; var misses by remember { mutableIntStateOf(0) }; var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf(false) }
    fun go() = when (next) { "create" -> { busy = true; scope.launch { firstWallet(repo); nav.start(Main) }; Unit } ; "import" -> nav.replace(ImportWallet(true)); else -> nav.back() }
    Box {
        AnimatedContent(first == null, transitionSpec = { (slideInHorizontally { it / 2 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 2 } + fadeOut()) }, label = "pin") { one ->
            if (one) PinPad(if (change) tr("Новий PIN", "New PIN") else tr("Придумай PIN", "Choose a PIN"), msg ?: tr("6 цифр. Він відкриває застосунок і підтверджує платежі.", "6 digits. It opens the app and confirms payments."), misses, { p ->
                if (p.toSet().size == 1 || p in "0123456789" || p in "9876543210") { msg = tr("Такий PIN легко вгадати. Обери інший.", "That PIN is easy to guess. Pick another."); misses++ } else { msg = null; first = p }
            }, error = msg != null)
            else PinPad(tr("Повтори PIN", "Repeat the PIN"), null, misses, { p ->
                if (p != first) { msg = tr("PIN не збігся. Почни спочатку.", "The PINs differ. Start again."); misses++; first = null } else { busy = true; scope.launch { if (change) repo.vault.changePin(p) else repo.vault.create(p); busy = false; if (!change && bio.available) ask = true else go() } }
            }, busy = busy)
        }
        Box(Modifier.statusBarsPadding().padding(8.dp)) { BackButton({ if (first != null) first = null else nav.back() }) }
    }
    if (ask) Sheet({ ask = false; go() }, tr("Відкривати відбитком або обличчям?", "Open with fingerprint or face?")) {
        Text(tr("Так швидше. PIN усе одно діятиме.", "It is quicker. The PIN will still work."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        BigButton(tr("Увімкнути", "Turn on"), { scope.launch { enrollBiometrics(repo, bio); ask = false; go() } }, icon = R.drawable.h_finger_print); BigButton(tr("Не зараз", "Not now"), { ask = false; go() }, tonal = true)
    }
}

suspend fun enrollBiometrics(repo: Repo, bio: Biometrics): Boolean {
    val ok = runCatching { bio.check(repo.vault.enrollCipher(), tr("Увімкнути біометрію", "Turn on biometrics"))?.let { repo.vault.enroll(it); true } ?: false }.getOrDefault(false)
    repo.store.settings { it.copy(biometrics = ok) }; return ok
}

/** The first wallet needs no questions. The home screen and the top-up page then ask to write the phrase down. */
private suspend fun firstWallet(repo: Repo) { repo.addMnemonic(nextName(repo), Mnemonic.generate(12), false); repo.refresh() }

private fun nextName(repo: Repo): String { val n = repo.store.now.wallets.size + 1; return if (n == 1) tr("Основний", "Main") else tr("Гаманець {0}", "Wallet {0}", n) }

@Composable
fun NewSeedScreen(first: Boolean) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val scope = rememberWork()
    var name by rememberSaveable { mutableStateOf(nextName(repo)) }; var count by rememberSaveable { mutableIntStateOf(12) }; var busy by remember { mutableStateOf(false) }
    Screen(tr("Новий гаманець", "New wallet"), { nav.back() }, bottom = {
        BigButton(tr("Створити", "Create"), { busy = true; scope.launch { val w = repo.addMnemonic(name.trim().ifEmpty { nextName(repo) }, Mnemonic.generate(count), false); repo.refresh(); if (first) nav.start(Main) else nav.home(); nav.go(SecretPage(w.id, verify = true, fresh = true)) } }, busy = busy)
    }) {
        item { Field(name, { name = it.take(24) }, tr("Назва", "Name")) }
        item { SectionTitle(tr("Довжина фрази для відновлення", "Recovery phrase length")); Choice(listOf(12 to tr("12 слів", "12 words"), 24 to tr("24 слова", "24 words")), count, { count = it }) }
        item { Note(tr("Далі з'являться слова, які відкривають цей гаманець на будь-якому телефоні. Приготуй папір і ручку.", "Next you will see the words that open this wallet on any phone. Have pen and paper ready.")) }
        item { Text(tr("Один гаманець містить адреси Bitcoin, Ethereum і сумісних мереж, Solana та TRON.", "One wallet holds addresses for Bitcoin, Ethereum and compatible networks, Solana and TRON."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private enum class Way { PHRASE, KEY, WATCH, FILE }

@Composable
fun ImportScreen(first: Boolean) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val scope = rememberWork(); val say = LocalSay.current; val ctx = LocalContext.current
    var way by rememberSaveable { mutableStateOf(Way.PHRASE) }; var name by rememberSaveable { mutableStateOf(nextName(repo)) }; var text by remember { mutableStateOf("") }; var family by rememberSaveable { mutableStateOf(Family.EVM) }
    var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var file by remember { mutableStateOf<String?>(null) }; var pass by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) runCatching { ctx.contentResolver.openInputStream(u)!!.use { String(it.readNBytes(2_000_000)) } }.onSuccess { file = it; err = null }.onFailure { err = tr("Файл не вдалося прочитати.", "Could not read the file.") } }
    fun done(msg: String) { repo.refresh(); if (first) nav.start(Main) else nav.home(); say(msg) }
    fun run() {
        err = null
        if (way == Way.PHRASE) { val w = Mnemonic.split(text); val bad = w.firstOrNull { !Mnemonic.isWord(it) }
            err = when { bad != null -> tr("Слова «{0}» немає у списку BIP-39. Перевір правопис.", "“{0}” is not a BIP-39 word. Check the spelling.", bad); w.size !in setOf(12, 15, 18, 21, 24) -> tr("Зараз {0}. Фраза має 12, 15, 18, 21 або 24.", "Now {0}. A phrase has 12, 15, 18, 21 or 24.", plural(w.size, "слово", "слова", "слів", "word")); !Mnemonic.isValid(w) -> tr("Контрольна сума не збігається. Перевір порядок слів.", "The checksum does not match. Check the word order."); else -> null }; if (err != null) return }
        if (way == Way.WATCH && Addresses.normalize(family, text) == null) { err = tr("Це не схоже на адресу {0}.", "This does not look like a {0} address.", familyName(family)); return }
        busy = true
        scope.launch {
            try {
                when (way) {
                    Way.PHRASE -> { val w = Mnemonic.split(text); val a = KeySet.fromMnemonic(w).addresses(); val d = repo.duplicate(a); if (d != null) err = tr("Цей гаманець уже додано: {0}.", "Already added: {0}.", d.name) else { repo.addMnemonic(name.trim().ifEmpty { nextName(repo) }, w, true); text = ""; done(tr("Гаманець відновлено", "Wallet restored")) } }
                    Way.KEY -> { val a = KeySet.fromPrivateKey(family, text).addresses(); val d = repo.duplicate(a); if (d != null) err = tr("Цей гаманець уже додано: {0}.", "Already added: {0}.", d.name) else { repo.addKey(name.trim().ifEmpty { nextName(repo) }, family, text); text = ""; done(tr("Гаманець додано", "Wallet added")) } }
                    Way.WATCH -> { repo.addWatch(name.trim().ifEmpty { nextName(repo) }, family, Addresses.normalize(family, text)!!); done(tr("Стежу за адресою", "Watching the address")) }
                    Way.FILE -> { val c = Backup.open(file!!, pass); if (c == null) err = tr("Пароль не підходить до цього файлу.", "The password does not fit this file.") else { val n = repo.restore(c); if (repo.store.now.wallets.isEmpty()) err = tr("У файлі немає гаманців.", "The file has no wallets.") else done(tr("Відновлено: {0}", "Restored: {0}", plural(n, "гаманець", "гаманці", "гаманців", "wallet"))) } }
                }
            } catch (e: Exception) { err = if (way == Way.FILE) tr("Це не резервна копія Сховку.", "This is not a Skhovok backup.") else tr("Ключ не підходить. Перевір, чи він скопійований повністю.", "This key does not work. Check that you copied all of it.") }
            busy = false
        }
    }
    Screen(tr("Додати наявний", "Add existing"), { nav.back() }, bottom = { BigButton(when (way) { Way.WATCH -> tr("Стежити", "Watch"); Way.KEY -> tr("Додати", "Add"); else -> tr("Відновити", "Restore") }, ::run, enabled = if (way == Way.FILE) file != null && pass.isNotEmpty() else text.isNotBlank(), busy = busy) }) {
        item { Choice(listOf(Way.PHRASE to tr("Фраза", "Phrase"), Way.KEY to tr("Ключ", "Key"), Way.WATCH to tr("Адреса", "Address"), Way.FILE to tr("Файл", "File")), way, { way = it; err = null; text = "" }) }
        if (way != Way.FILE) item { Field(name, { name = it.take(24) }, tr("Назва", "Name")) }
        if (way == Way.KEY || way == Way.WATCH) item { Group(tr("Мережа", "Network")) { Family.entries.forEach { f -> row(familyName(f), leading = { NetLogo(Net.entries.first { it.family == f }, 32.dp) }, selected = family == f, trailing = { RadioButton(family == f, null) }) { family = f; err = null } } } }
        when (way) {
            Way.PHRASE -> item {
                val last = text.substringAfterLast(' ').lowercase()
                Field(text, { text = it; err = null }, tr("Слова через пробіл", "Words separated by spaces"), error = err, single = false, lines = 4, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), hint = Mnemonic.split(text).size.takeIf { it > 0 }?.let { plural(it, "слово", "слова", "слів", "word") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Mnemonic.suggest(last).filter { it != last }.forEach { w -> SuggestionChip({ text = text.dropLast(last.length) + w + " " }, { Text(w) }) } }
                Note(tr("Вводь фразу лише тут. Жодна підтримка ніколи її не попросить.", "Enter your phrase only here. No support team will ever ask for it."), Tone.WARN, Modifier.padding(top = 8.dp))
            }
            Way.KEY -> item { Field(text, { text = it; err = null }, tr("Приватний ключ", "Private key"), error = err, single = false, lines = 2, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), hint = when (family) { Family.BTC -> tr("Формат WIF, починається з K або L", "WIF format, starts with K or L"); Family.LTC -> tr("Формат WIF, починається з T", "WIF format, starts with T"); Family.DOGE -> tr("Формат WIF, починається з Q", "WIF format, starts with Q"); Family.SOL -> tr("Рядок base58", "Base58 string"); else -> tr("64 символи hex", "64 hex characters") }) }
            Way.WATCH -> item { Field(text, { text = it.trim(); err = null }, tr("Адреса", "Address"), error = err, single = false, keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), hint = tr("Видно баланс та історію. Надсилати звідси не можна.", "You see the balance and history but cannot send.")) }
            Way.FILE -> { item { Group { row(if (file == null) tr("Обрати файл копії", "Choose a backup file") else tr("Файл обрано", "File chosen"), tr("Зазвичай має назву skhovok-backup.json", "Usually named skhovok-backup.json"), if (file == null) R.drawable.h_arrow_up_tray else R.drawable.h_check_circle) { runCatching { pick.launch(arrayOf("*/*")) }.onFailure { err = tr("На телефоні немає програми для файлів.", "There is no files app on this phone.") } } } }
                item { Field(pass, { pass = it; err = null }, tr("Пароль копії", "Backup password"), error = err, visual = PasswordVisualTransformation(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Password)) } }
        }
    }
}

/** Shows the recovery phrase or key, and checks that it was written down. */
@Composable
fun SecretScreen(r: SecretPage) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val say = LocalSay.current; val s by appState(); val w = s.wallets.firstOrNull { it.id == r.id } ?: return
    var secret by remember { mutableStateOf<Secret?>(null) }; var step by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { if (r.fresh || auth.ask(tr("Показати секрет", "Show the secret"))) secret = repo.vault.get(r.id) else nav.back() }
    val words = secret?.words
    AnimatedContent(step, transitionSpec = { (slideInHorizontally { it / 2 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 2 } + fadeOut()) }, label = "step") { st ->
        if (st == 0) Screen(if (secret?.key != null) tr("Приватний ключ", "Private key") else tr("Фраза для відновлення", "Recovery phrase"), { nav.back() }, bottom = {
            if (r.verify) { BigButton(tr("Записано, перевірити", "Written down, check me"), { step = 1 }, enabled = words != null); if (r.fresh) BigButton(tr("Зроблю пізніше", "Do it later"), { nav.back() }, tonal = true) }
            else BigButton(tr("Готово", "Done"), { nav.back() })
        }) {
            item { Note(tr("Хто бачить ці слова, той може забрати всі гроші. Запиши на папері й не фотографуй. Відновити їх без запису неможливо.", "Anyone who sees this can take all the money. Write it on paper, take no photos. Without your note it cannot be recovered."), Tone.DANGER) }
            if (words != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) { val rows = (words.size + 1) / 2
                    repeat(rows) { i -> Row(horizontalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) { listOf(i, i + rows).forEach { k -> Box(Modifier.weight(1f)) { if (k < words.size) Word(k + 1, words[k], RoundedCornerShape(if (k == 0) 24.dp else 6.dp, if (k == rows) 24.dp else 6.dp, if (k == words.lastIndex) 24.dp else 6.dp, if (k == rows - 1) 24.dp else 6.dp)) } } } } }
            }
            secret?.key?.let { k -> item { Panel { Text(k, style = MaterialTheme.typography.titleMedium) } } }
        } else if (words != null) Quiz(words, { step = 0 }) { repo.editWallet(w.id) { it.copy(backedUp = true) }; nav.back(); say(tr("Фразу збережено. Гаманець захищено.", "Phrase saved. Your wallet is safe.")) }
    }
}

@Composable
private fun Word(n: Int, w: String, shape: RoundedCornerShape) = Row(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceBright).padding(16.dp, 13.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
    Text("$n", Modifier.width(30.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge); Text(w, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Quiz(words: List<String>, onBack: () -> Unit, onDone: () -> Unit) {
    val asks = remember { words.indices.shuffled().take(3).sorted() }; val options = remember { asks.map { i -> (words.filterIndexed { k, w -> k != i && w != words[i] }.distinct().shuffled().take(3) + words[i]).shuffled() } }
    val picked = remember { mutableStateListOf<String?>(null, null, null) }; val haptic = LocalHapticFeedback.current; val right = asks.indices.all { picked[it] == words[asks[it]] }
    Screen(tr("Перевірка", "Quick check"), onBack, bottom = { BigButton(tr("Завершити", "Finish"), { haptic.performHapticFeedback(HapticFeedbackType.Confirm); onDone() }, enabled = right) }) {
        asks.forEachIndexed { q, i -> item {
            SectionTitle(tr("Яке слово під номером {0}?", "Which word is number {0}?", i + 1))
            val c = MaterialTheme.colorScheme
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { options[q].chunked(2).forEach { pair -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { pair.forEach { o ->
                val on = picked[q] == o; val ok = o == words[i]
                ToggleButton(on, { picked[q] = o; haptic.performHapticFeedback(if (ok) HapticFeedbackType.SegmentTick else HapticFeedbackType.Reject) }, Modifier.weight(1f).heightIn(min = 52.dp), icon = if (on) ({ HIcon(if (ok) R.drawable.h_check else R.drawable.h_x_mark, if (ok) tr("Правильно", "Right") else tr("Не те слово", "Wrong"), size = 18.dp) }) else null,
                    colors = ToggleButtonDefaults.colors(containerColor = c.surfaceBright, checkedContainerColor = if (ok) c.primary else c.error, checkedContentColor = if (ok) c.onPrimary else c.onError)) { Text(o, style = MaterialTheme.typography.titleMedium) }
            } } } }
        } }
    }
}
