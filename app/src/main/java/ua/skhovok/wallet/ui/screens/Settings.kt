package ua.skhovok.wallet.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ua.skhovok.wallet.Biometrics
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.R
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.*
import java.util.UUID

/** Everything on one page: the wallet, four subjects with their own colours, and the ways to reach the developer. */
@Composable
fun SettingsScreen() {
    val nav = LocalNav.current; val s by appState(); val c = MaterialTheme.colorScheme; val quiet = c.surfaceContainerHighest
    Screen(tr("Налаштування", "Settings"), { nav.back() }) {
        item { Surface({ nav.go(ProfilePage) }, Modifier.fillMaxWidth().press(), shape = Rounded, color = c.lead, contentColor = c.onLead) { Row(Modifier.padding(18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            MyFace(s.me, 56.dp); Column(Modifier.weight(1f)) { Text(s.me.name.ifBlank { tr("Твій профіль", "Your profile") }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (s.me.google) tr("Вхід через Google", "Signed in with Google") else tr("Лише на цьому телефоні", "On this phone only"), style = MaterialTheme.typography.bodyMedium) }; HIcon(R.drawable.h_chevron_right, size = 18.dp) } } }
        s.wallet?.let { w -> item { Surface({ nav.go(WalletsPage) }, Modifier.fillMaxWidth().press(), shape = Rounded, color = c.surfaceBright, contentColor = c.onSurface) { Row(Modifier.padding(18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(marks[w.mark % marks.size].toShape()).background(c.primaryContainer), Alignment.Center) { Text(w.name.trim().take(1).uppercase().ifEmpty { "•" }, color = c.onPrimaryContainer, style = MaterialTheme.typography.titleLarge) }
            Column(Modifier.weight(1f)) { Text(w.name, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(plural(s.wallets.size, "гаманець", "гаманці", "гаманців", "wallet") + tr(" у Сховку", " in Skhovok"), style = MaterialTheme.typography.bodyMedium) }
            HIcon(R.drawable.h_chevron_right, size = 18.dp)
        } } } }
        item { Pair_({ m -> Tile(R.drawable.h_shield_check, MaterialShapes.Cookie4Sided, c.lead, c.onLead, tr("Захист", "Protection"), tr("PIN, копія, сайти", "PIN, backup, sites"), m) { nav.go(SecurityPage) } }, { m -> Tile(R.drawable.h_banknotes, MaterialShapes.Cookie9Sided, Tint.MINT.paper, Tint.MINT.ink, tr("Гроші", "Money"), tr("Валюта, контакти, мережі", "Currency, contacts, networks"), m) { nav.go(MoneyPage) } }) }
        item { Pair_({ m -> Tile(R.drawable.h_swatch, MaterialShapes.Cookie7Sided, Tint.VIOLET.paper, Tint.VIOLET.ink, tr("Вигляд", "Look"), tr("Іконка, тема, мова", "Icon, theme, language"), m) { nav.go(LookPage) } }, { m -> Tile(R.drawable.h_bell, MaterialShapes.Pentagon, Tint.AMBER.paper, Tint.AMBER.ink, tr("Сповіщення", "Notifications"), tr("Гроші, цілі, ціни", "Money, goals, prices"), m) { nav.go(NoticesPage) } }) }
        item { val letter = s.voice.letters.any { it.done > s.voice.heard }
            val write: @Composable (Modifier) -> Unit = { m -> Tile(R.drawable.h_chat_bubble_left_right, MaterialShapes.Cookie6Sided, if (letter) c.error else quiet, if (letter) c.onError else c.onSurface, tr("Написати", "Write"), if (letter) tr("Є відповідь", "There is an answer") else tr("Питання чи помилка", "A question or a bug"), m) { nav.go(TalkPage) } }
            // Google Play has rules of its own for apps that hand out money.
            if (BuildConfig.PLAY) write(Modifier.fillMaxWidth()) else Pair_(write) { m -> Tile(R.drawable.h_gift, MaterialShapes.Clover8Leaf, quiet, c.onSurface, tr("Винагорода", "Reward"), tr("За допомогу Сховку", "For helping Skhovok"), m) { nav.go(RewardPage) } } }
        // Google Play wants money for the author to go through its own billing, so its build has no such plate.
        if (!BuildConfig.PLAY) item { SupportCard { nav.go(SupportPage) } }
        item { val r = s.link.newer(); Box(Modifier.fillMaxWidth(), Alignment.Center) { if (r != null) SmallButton(tr("Вийшла версія {0}", "Version {0} is out", r.version), { nav.go(AboutPage) }, icon = R.drawable.h_arrow_up, filled = true) else PlainButton(tr("Про Сховок, версія {0}", "About Skhovok, version {0}", BuildConfig.VERSION_NAME), { nav.go(AboutPage) }, R.drawable.h_information_circle) } }
    }
}

private val Rounded = androidx.compose.foundation.shape.RoundedCornerShape(32.dp)

/** Two tiles of the same height. */
@Composable
fun Pair_(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), Arrangement.spacedBy(12.dp)) { val half = Modifier.weight(1f).fillMaxHeight(); a(half); b(half) }

@Composable
private fun Tile(icon: Int, shape: androidx.graphics.shapes.RoundedPolygon, paper: androidx.compose.ui.graphics.Color, ink: androidx.compose.ui.graphics.Color, title: String, text: String, modifier: Modifier, onClick: () -> Unit) { val c = MaterialTheme.colorScheme
    Surface(onClick, modifier.press(), shape = Rounded, color = c.surfaceBright, contentColor = c.onSurface) { Column(Modifier.padding(16.dp)) {
        Badge_(icon, shape, paper, ink); Spacer(Modifier.height(14.dp)); FitText(title, MaterialTheme.typography.titleLarge.copy(fontSize = 17.5.sp)); Text(text, Modifier.padding(top = 2.dp), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    } }
}

/** What concerns sums, people and networks. */
@Composable
fun MoneyScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val st = s.settings; var cur by remember { mutableStateOf(false) }
    Screen(tr("Гроші", "Money"), { nav.back() }) {
        item { Group {
            row(tr("Валюта", "Currency"), "${st.currency} ${Fmt.sign(st.currency)}", R.drawable.h_banknotes) { cur = true }
            row(tr("Контакти", "Contacts"), plural(s.contacts.size, "адреса", "адреси", "адрес", "address"), R.drawable.h_users) { nav.go(ContactsPage) }
            row(tr("Мережі", "Networks"), plural(s.nets.size, "увімкнена", "увімкнені", "увімкнених", "network"), R.drawable.h_globe_alt) { nav.go(NetworksPage) }
        } }
        item { Group {
            switch(tr("Ховати спам", "Hide spam"), tr("Невідомі токени й порожні перекази в історії", "Unknown tokens and empty transfers in history"), R.drawable.h_no_symbol, st.hideSpam) { on -> repo.store.settings { it.copy(hideSpam = on) } }
            switch(tr("Ховати дрібні залишки", "Hide small balances"), tr("Активи, дешевші за 1 $", "Assets worth less than $1"), R.drawable.h_eye_slash, st.hideSmall) { on -> repo.store.settings { it.copy(hideSmall = on) } }
        } }
    }
    if (cur) Sheet({ cur = false }, tr("Валюта", "Currency")) { androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 480.dp)) { item { Group { Fmt.currencies.forEach { c -> row(c, Fmt.sign(c), selected = c == st.currency, trailing = { RadioButton(c == st.currency, null) }) { repo.store.settings { it.copy(currency = c) }; cur = false } } } } } }
}

@Composable
fun LookScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val st = s.settings; val dark = isDark(st.theme); var lang by remember { mutableStateOf(false) }
    if (lang) LangSheet { lang = false }
    Screen(tr("Вигляд", "Look"), { nav.back() }) {
        item { Group {
            row(tr("Мова", "Language"), if (st.tongue == Lang.AUTO) tr("Як у телефоні: ", "Same as the phone: ") + appLang.title else appLang.title, R.drawable.h_language) { lang = true }
            row(tr("Віджети", "Widgets"), tr("Баланс, картка, ціль і курси на головному екрані", "Balance, card, goal and prices on the home screen"), R.drawable.h_squares_2x2) { nav.go(TilesPage) }
        } }
        item { IconPicker() }
        item { SectionTitle(tr("Тема", "Theme")); Choice(listOf(ThemeMode.SYSTEM to tr("Як у системі", "System"), ThemeMode.LIGHT to tr("Світла", "Light"), ThemeMode.DARK to tr("Темна", "Dark")), st.theme, { v -> repo.store.settings { it.copy(theme = v) } }) }
        item { SectionTitle(tr("Кольори", "Colors")); Panel { val list = Palette.entries.filter { it != Palette.SYSTEM || Build.VERSION.SDK_INT >= 31 }
            list.chunked(3).forEach { l -> Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) { l.forEach { p ->
                val on = p == st.palette; val k by animateFloatAsState(if (on) 1f else .82f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "swatch"); val sc = if (p == Palette.SYSTEM) MaterialTheme.colorScheme else remember(p, dark) { scheme(p, dark) }
                Column(Modifier.weight(1f).clip(MaterialTheme.shapes.large).clickable(role = Role.RadioButton) { repo.store.settings { it.copy(palette = p) } }.semantics { selected = on }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(64.dp).graphicsLayer { scaleX = k; scaleY = k }.clip((if (on) MaterialShapes.Cookie9Sided else MaterialShapes.Circle).toShape()).background(sc.primary), Alignment.Center) { Row(Modifier.matchParentSize()) { Box(Modifier.weight(1f).fillMaxHeight()); Column(Modifier.weight(1f)) { Box(Modifier.weight(1f).fillMaxWidth().background(sc.secondary)); Box(Modifier.weight(1f).fillMaxWidth().background(sc.tertiary)) } }; if (on) Box(Modifier.size(28.dp).clip(CircleShape).background(sc.surface), Alignment.Center) { HIcon(R.drawable.h_check, size = 16.dp, tint = sc.onSurface) } else if (p == Palette.SYSTEM) HIcon(R.drawable.h_device_phone_mobile, tint = sc.onPrimary) }
                    FitText(when (p) { Palette.OAK -> tr("Дуб", "Oak"); Palette.PLUM -> tr("Слива", "Plum"); Palette.SEA -> tr("Море", "Sea"); Palette.ROWAN -> tr("Горобина", "Rowan"); Palette.INK -> tr("Чорнило", "Ink"); Palette.SYSTEM -> tr("Зі шпалер", "Wallpaper") }, MaterialTheme.typography.labelLarge, Modifier.padding(top = 6.dp))
                } } } }
        } }
        item { Group(tr("Рух", "Motion")) {
            switch(tr("Вібровідгук", "Haptics"), null, R.drawable.h_hand_raised, st.haptics) { v -> repo.store.settings { it.copy(haptics = v) } }
        } }
    }
}

/** Icons for the phone's home screen. A tap chooses it, and it changes on the way out of the app. */
@Composable
private fun IconPicker() {
    val ctx = LocalContext.current; val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current; val c = MaterialTheme.colorScheme; var now by remember { mutableStateOf(AppIcon.now(ctx)) }
    SectionTitle(tr("Іконка застосунку", "App icon")); Panel {
        AppIcon.entries.chunked(3).forEach { l -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { l.forEach { i ->
            val on = i == now; val k by animateFloatAsState(if (on) 1f else .86f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "icon")
            Column(Modifier.weight(1f).clip(MaterialTheme.shapes.large).clickable(role = Role.RadioButton) { AppIcon.pick(i); now = i; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm) }.semantics { selected = on }.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(80.dp).graphicsLayer { scaleX = k; scaleY = k }.then(if (on) Modifier.border(3.dp, c.primary, androidx.compose.foundation.shape.RoundedCornerShape(27.dp)) else Modifier).padding(6.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(21.dp))) {
                    // An icon is drawn with a margin of a sixth on every side, which the launcher cuts off.
                    for (d in listOf(i.back, i.front)) androidx.compose.foundation.Image(painterResource(d), null, Modifier.matchParentSize().graphicsLayer { scaleX = 1.5f; scaleY = 1.5f })
                    if (on) Box(Modifier.align(Alignment.BottomEnd).padding(5.dp).size(22.dp).clip(CircleShape).background(c.primary), Alignment.Center) { HIcon(R.drawable.h_check, size = 14.dp, tint = c.onPrimary) }
                }
                FitText(tr(i.uk, i.en), MaterialTheme.typography.labelLarge, Modifier.padding(top = 4.dp))
            }
        } } }
        Text(tr("На телефоні вона зміниться, щойно вийдеш на головний екран. Якщо значок звідти зникне, перетягни його знову зі списку застосунків.", "It changes on the phone as soon as you go to the home screen. If the icon disappears from there, drag it back from the app list."), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    }
}

@Composable
fun SecurityScreen(bio: Biometrics) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val st = s.settings; val scope = rememberWork(); var lock by remember { mutableStateOf(false) }; var wipe by remember { mutableStateOf(false) }
    val times = listOf(0 to tr("Одразу", "Right away"), 60 to tr("За хвилину", "After a minute"), 300 to tr("За 5 хвилин", "After 5 minutes"), 3600 to tr("За годину", "After an hour"))
    val links by repo.wc.sessions.collectAsState(); val ctx = androidx.compose.ui.platform.LocalContext.current
    Screen(tr("Захист", "Protection"), { nav.back() }) {
        item { Group {
            row(tr("Резервна копія", "Backup"), tr("Усі гаманці в одному зашифрованому файлі", "All wallets in one encrypted file"), R.drawable.h_archive_box) { nav.go(BackupPage) }
            row(tr("Підключені сайти", "Connected sites"), links.size.toString(), R.drawable.h_link) { nav.go(SitesPage) }
            row(tr("Дозволи", "Permissions"), tr("Сповіщення, камера та інше в налаштуваннях телефона", "Notifications, camera and more in the phone's settings"), R.drawable.h_hand_raised) { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", ctx.packageName, null))) } }
        } }
        item { Group {
            row(tr("Змінити PIN", "Change PIN"), icon = R.drawable.h_key) { scope.launch { if (auth.ask(tr("Чинний PIN", "Current PIN"))) nav.go(NewPin("change")) } }
            switch(tr("Відбиток або обличчя", "Fingerprint or face"), if (bio.available) tr("Для входу й підтвердження", "To open and confirm") else tr("Спершу додай відбиток або обличчя в налаштуваннях телефона", "Add a fingerprint or face in the phone settings first"), R.drawable.h_finger_print, st.biometrics, enabled = bio.available) { on -> scope.launch { if (on) { if (auth.ask(tr("Увімкнути біометрію", "Turn on biometrics"))) enrollBiometrics(repo, bio) } else { repo.vault.dropBiometric(); repo.store.settings { it.copy(biometrics = false) } } } }
            row(tr("Автоблокування", "Auto-lock"), times.first { it.first == st.autoLockSeconds }.second, R.drawable.h_lock_closed) { lock = true }
        } }
        item { Group {
            switch(tr("Підтверджувати кожен платіж", "Confirm every payment"), tr("PIN або біометрія перед надсиланням", "PIN or biometrics before sending"), R.drawable.h_shield_check, st.confirmEverySend) { on -> scope.launch { if (on || auth.ask(tr("Вимкнути підтвердження", "Turn off confirmation"))) repo.store.settings { it.copy(confirmEverySend = on) } } }
            switch(tr("Заборонити знімки екрана", "Block screenshots"), tr("Фразу й ключі захищено завжди", "Phrases and keys are always protected"), R.drawable.h_camera, st.blockScreenshots) { on -> repo.store.settings { it.copy(blockScreenshots = on) } }
        } }
        item { Group { row(tr("Заблокувати зараз", "Lock now"), icon = R.drawable.h_lock_closed, trailing = {}) { repo.vault.lock() }; row(tr("Стерти все з цього телефона", "Erase everything on this phone"), icon = R.drawable.h_trash, danger = true, trailing = {}) { wipe = true } } }
    }
    if (lock) Sheet({ lock = false }, tr("Автоблокування", "Auto-lock")) { Text(tr("Коли вимагати PIN після виходу із застосунку", "When to ask for the PIN after you leave the app"), color = MaterialTheme.colorScheme.onSurfaceVariant); Group { times.forEach { (t, n) -> row(n, selected = t == st.autoLockSeconds, trailing = { RadioButton(t == st.autoLockSeconds, null) }) { repo.store.settings { it.copy(autoLockSeconds = t) }; lock = false } } } }
    if (wipe) AlertDialog({ wipe = false }, { Button({ wipe = false; scope.launch { if (auth.ask(tr("Стерти всі гаманці", "Erase all wallets"))) { Browser.forget(); repo.wc.dropWallet(null); repo.store.wipe(); People.file(ctx.filesDir).delete(); repo.worth.wipe(); repo.vault.wipe(); nav.start(Welcome) } } }, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text(tr("Стерти", "Erase")) } }, dismissButton = { TextButton({ wipe = false }) { Text(tr("Залишити", "Keep")) } }, icon = { HIcon(R.drawable.h_exclamation_triangle) }, title = { Text(tr("Стерти всі гаманці?", "Erase all wallets?")) }, text = { Text(tr("Ключі зникнуть з телефона. Повернути гроші можна буде лише з фразою або файлом копії.", "The keys will be gone from this phone. Only a phrase or a backup file can bring the money back.") + s.wallets.filter { it.kind == WalletKind.MNEMONIC && !it.backedUp }.let { l -> if (l.isEmpty()) "" else tr("\n\nБез збереженої фрази: ", "\n\nPhrase not saved: ") + l.joinToString { it.name } }) })
}

@Composable
fun BackupScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val say = LocalSay.current; val ctx = LocalContext.current; val scope = rememberWork(); var p1 by remember { mutableStateOf("") }; var p2 by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var ready by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> val t = ready; ready = null; busy = false; if (u != null && t != null) runCatching { ctx.contentResolver.openOutputStream(u)!!.use { it.write(t.toByteArray()) } }.onSuccess { say(tr("Копію збережено", "Backup saved")); nav.back() }.onFailure { say(tr("Не вдалося записати файл", "Could not write the file")) } }
    val weak = p1.length < 10
    Screen(tr("Резервна копія", "Backup"), { nav.back() }, bottom = { BigButton(tr("Зберегти файл", "Save file"), { scope.launch { if (!auth.ask(tr("Створити копію", "Create a backup"))) return@launch; busy = true; ready = repo.backup(p1); save.launch("skhovok-backup.json") } }, enabled = !weak && p1 == p2, busy = busy, icon = R.drawable.h_arrow_down_tray) }) {
        item { Text(tr("Файл містить усі гаманці й контакти. Поклади його на Google Диск або комп'ютер: без пароля він нічого не відкриє.", "The file holds every wallet and contact. Keep it on Google Drive or a computer: it opens nothing without the password."), Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        val kb = KeyboardOptions(keyboardType = KeyboardType.Password)
        item { Field(p1, { p1 = it }, tr("Пароль", "Password"), visual = PasswordVisualTransformation(), keyboard = kb, hint = tr("Щонайменше 10 символів", "At least 10 characters")) }
        item { Field(p2, { p2 = it }, tr("Пароль ще раз", "Password again"), visual = PasswordVisualTransformation(), keyboard = kb, error = if (p2.isNotEmpty() && p2.length >= p1.length && p1 != p2) tr("Паролі різні.", "The passwords differ.") else null) }
        item { Note(tr("Забутий пароль відновити не можна. Паперовий запис фрази лишається найнадійнішим.", "A forgotten password cannot be recovered. A phrase on paper is still the safest."), Tone.WARN) }
    }
}

@Composable
fun NetworksScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); var edit by remember { mutableStateOf<Net?>(null) }
    Screen(tr("Мережі", "Networks"), { nav.back() }) {
        item { Group { Net.entries.filter { !it.test }.forEach { n -> switch(n.title, if (n in s.settings.customRpc) tr("Власний вузол", "Own node") else n.coin.takeIf { it != n.title }, leading = { NetLogo(n, 36.dp) }, checked = n !in s.settings.disabledNets, enabled = n in s.settings.disabledNets || s.nets.count { !it.test } > 1) { on -> repo.store.settings { it.copy(disabledNets = if (on) it.disabledNets - n else it.disabledNets + n) } } } } }
        item { Group(tr("Для спроб", "For practice")) { switch(tr("Тестова мережа Sepolia", "Sepolia test network"), tr("Безкоштовні монети без цінності", "Free coins with no value"), R.drawable.h_beaker, s.settings.testnets) { on -> repo.store.settings { it.copy(testnets = on) } } } }
        item { Group(tr("Власні вузли", "Own nodes")) { Net.entries.filter { it.family == Family.EVM && it in s.nets }.forEach { n -> row(n.title, s.settings.customRpc[n] ?: tr("Типовий", "Default"), leading = { NetLogo(n, 32.dp) }, lines = 1) { edit = n } } } }
    }
    edit?.let { n -> var t by remember(n) { mutableStateOf(s.settings.customRpc[n] ?: "") }; var err by remember(n) { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; val scope = rememberWork()
        Sheet({ edit = null }, tr("Вузол {0}", "{0} node", n.title)) {
            Field(t, { t = it.trim(); err = null }, tr("Адреса RPC", "RPC address"), error = err, hint = "https://…", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
            BigButton(tr("Зберегти", "Save"), { busy = true; scope.launch { val id = if (!t.startsWith("https://")) null else runCatching { Http.rpc(listOf(t), "eth_chainId", params()).str?.hexToBig()?.toLong() }.getOrNull(); busy = false; if (id == n.chainId) { repo.store.settings { it.copy(customRpc = it.customRpc + (n to t)) }; edit = null } else err = if (id == null) tr("Вузол не відповів. Потрібна адреса https.", "The node did not answer. An https address is needed.") else tr("Цей вузол належить іншій мережі.", "This node belongs to another network.") } }, enabled = t.isNotEmpty(), busy = busy)
            if (n in s.settings.customRpc) BigButton(tr("Повернути типовий", "Use default"), { repo.store.settings { it.copy(customRpc = it.customRpc - n) }; edit = null }, tonal = true)
        } }
}

@Composable
fun AlertsScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState()
    Screen(tr("Сповіщення про ціну", "Price alerts"), { nav.back() }) {
        if (s.alerts.isEmpty()) item { Empty(R.drawable.h_bell, tr("Сповіщень немає", "No alerts"), tr("Відкрий монету на вкладці «Ринок» і торкнись дзвіночка.", "Open a coin in the Market tab and tap the bell.")) }
        else item { Group { s.alerts.forEach { a -> row(a.symbol, (if (a.above) tr("Вище за ", "Above ") else tr("Нижче за ", "Below ")) + Fmt.money(a.price, a.currency), leading = { Logo(a.logo, a.symbol, MaterialTheme.colorScheme.secondary, 40.dp) }, trailing = { IconButton({ repo.store.update { st -> st.copy(alerts = st.alerts - a) } }) { HIcon(R.drawable.h_trash, tr("Видалити", "Delete")) } }) } } }
    }
}

@Composable
fun SitesScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val ctx = LocalContext.current; val s by appState(); val links by repo.wc.sessions.collectAsState(); var add by remember { mutableStateOf(false) }
    if (add) ConnectSheet { add = false }
    Screen(tr("Підключені сайти", "Connected sites"), { nav.back() }, actions = { IconButton({ add = true }) { HIcon(R.drawable.h_plus, tr("Підключити сайт", "Connect a site")) } }) {
        if (links.isNotEmpty()) item { Group("WalletConnect") { links.sortedByDescending { it.since }.forEach { x -> row(x.peer.name.ifBlank { x.peer.host }, x.peer.host + " · " + (s.wallets.firstOrNull { it.id == x.walletId }?.name ?: ""), leading = { Logo(x.peer.icon, x.peer.name.ifBlank { x.peer.host }.ifBlank { "?" }, MaterialTheme.colorScheme.tertiary, 40.dp) }, trailing = { IconButton({ repo.wc.disconnect(x) }) { HIcon(R.drawable.h_link_slash, tr("Відключити {0}", "Disconnect {0}", x.peer.name)) } }) } } }
        if (links.isEmpty()) item { Empty(R.drawable.h_link, tr("Немає підключень", "No connections"), tr("Тут будуть сайти, яким ти відкрив адресу гаманця.", "Sites that can see your address will be listed here.")) }
        item { Note(tr("Відключення ховає адресу від сайту, але не забирає видані дозволи на токени. Їх можна перевірити на revoke.cash.", "Disconnecting hides your address but does not take back token approvals. Check those on revoke.cash."), action = tr("Відкрити", "Open")) { openWeb(ctx, "https://revoke.cash") } }
    }
}

@Composable
fun AboutScreen() {
    val nav = LocalNav.current; val ctx = LocalContext.current
    Screen(tr("Про Сховок", "About Skhovok"), { nav.back() }) {
        item { Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) { Box(Modifier.size(112.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) { Icon(painterResource(R.drawable.mark), null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }; Text(tr("Сховок", "Skhovok"), style = MaterialTheme.typography.headlineMedium); Text(tr("Версія {0}", "Version {0}", BuildConfig.VERSION_NAME), color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        if (BuildConfig.SELF) item { UpdateSettings() }
        item { DeviceGroup() }
        item { Group { row(tr("Звіт про збої", "Error report"), tr("Якщо застосунок закривався сам", "If the app has closed by itself"), R.drawable.h_lifebuoy) { nav.go(CrashPage) } } }
        item { Note(tr("Акаунт у Сховку не обов'язковий. Розробник бачить лише загальні числа: скільки телефонів, які версії, мови й країни. Коли стається збій, він дізнається лише місце в коді. Вузли блокчейнів та сервіси нижче бачать твою адресу й IP, коли застосунок запитує баланс.", "An account is optional in Skhovok. The developer sees only totals: how many phones, which versions, languages and countries. When the app fails, only the place in the code is sent. The blockchain nodes and services below see your address and IP when the app asks for a balance.")) }
        item { Group { row(tr("Умови користування", "Terms of use"), icon = R.drawable.h_document_text) { openWeb(ctx, law("terms")) }; row(tr("Політика приватності", "Privacy policy"), icon = R.drawable.h_shield_check) { openWeb(ctx, law("privacy")) } } }
        item { Group(tr("Звідки дані", "Where data comes from")) { listOf("DefiLlama" to tr("Ціни й графіки", "Prices and charts"), "CoinGecko" to tr("Ринок і логотипи", "Market and logos"), "PublicNode, dRPC" to tr("Вузли блокчейнів", "Blockchain nodes"), "mempool.space" to "Bitcoin", "litecoinspace.org, Zelcore, BlockCypher" to "Litecoin, Dogecoin", "TON API, TON Center" to "TON", "TronGrid" to "TRON", "Routescan" to tr("Історія в мережах Ethereum", "History on Ethereum networks"), "LI.FI, CoW Swap, Jupiter, NEAR Intents" to tr("Обмін", "Swaps"), "Pimlico" to tr("Монета на комісію", "Coin for fees"), "Mercuryo" to tr("Купити", "Buy"), "WalletConnect" to tr("Зв'язок із сайтами", "Links to sites"), "Lido, Aave" to tr("Депозити", "Deposits")).forEach { (n, t) -> row(n, t) } } }
        item { Note(tr("Незалежного аудиту коду ще не було. Починай з невеликих сум.", "The code has not had an independent audit yet. Start with small amounts."), Tone.WARN) }
        item { Group(tr("Ліцензії", "Licenses")) { row(tr("Сховок", "Skhovok"), "GPL-3.0") { openWeb(ctx, "https://github.com/wayy-digital/skhovok") }; row("Heroicons", "MIT") { openWeb(ctx, "https://heroicons.com") }; row("Roboto Flex", "SIL Open Font License 1.1") { openWeb(ctx, "https://fonts.google.com/specimen/Roboto+Flex") }; row("bitcoin-kmp, secp256k1-kmp", "Apache 2.0, ACINQ") { openWeb(ctx, "https://github.com/ACINQ/bitcoin-kmp") }; row("Bouncy Castle", "MIT") { openWeb(ctx, "https://www.bouncycastle.org") } } }
    }
}

/** What the phone remembers about the app closing by itself. The whole report leaves the phone only by the person's own hand. */
@Composable
fun CrashScreen() {
    val nav = LocalNav.current; val ctx = LocalContext.current; var text by remember { mutableStateOf<String?>(null) }; LaunchedEffect(Unit) { Crash.seen(ctx); text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Crash.report(ctx) } }; val t = text
    Screen(tr("Звіт про збої", "Error report"), { nav.back() }, bottom = { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { BigButton(tr("Поділитися", "Share"), { t?.let { shareText(ctx, it) } }, Modifier.weight(1f), R.drawable.h_share, enabled = t != null); BigButton(tr("Копіювати", "Copy"), { t?.let { copy(ctx, it) } }, Modifier.weight(1f), R.drawable.h_document_duplicate, enabled = t != null, tonal = true) } }) {
        item { Text(tr("Тут лише технічні рядки: коли й де саме закрився застосунок. Адрес, сум, фраз і ключів немає. Повний звіт надсилаєш тільки ти.", "Only technical lines: when and where the app closed. No addresses, sums, phrases or keys. Only you can send the full report."), Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        item { if (t == null) Loading() else Panel(padding = PaddingValues(16.dp)) { androidx.compose.foundation.text.selection.SelectionContainer { Text(t, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)) } } }
    }
}

// ---------------------------------------------------------------- wallets, assets, contacts

@Composable
fun WalletsScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState()
    Screen(tr("Гаманці", "Wallets"), { nav.back() }) {
        item { Group { s.wallets.forEach { w -> row(w.name, when (w.kind) { WalletKind.MNEMONIC -> if (w.backedUp) tr("Фразу збережено", "Phrase saved") else tr("Фразу ще не збережено", "Phrase not saved yet"); WalletKind.KEY -> tr("Приватний ключ", "Private key"); WalletKind.WATCH -> tr("Лише перегляд", "View only") }, leading = { WalletMark(w.mark, w.name, 44.dp) }, selected = w.id == s.wallet?.id) { nav.go(WalletPage(w.id)) } } } }
        item { Group(tr("Додати", "Add")) { row(tr("Створити новий", "Create new"), tr("З власною фразою для відновлення", "With its own recovery phrase"), R.drawable.h_plus) { nav.go(NewSeed(false)) }; row(tr("Додати наявний", "Add existing"), tr("Фраза, ключ, адреса або файл копії", "Phrase, key, address or backup file"), R.drawable.h_arrow_down_tray) { nav.go(ImportWallet(false)) } } }
    }
}

@Composable
fun WalletScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val ctx = LocalContext.current; val scope = rememberWork(); val w = s.wallets.firstOrNull { it.id == id }; var del by remember { mutableStateOf(false) }; var sol by remember { mutableStateOf(false) }
    LaunchedEffect(w == null) { if (w == null) nav.back() }; if (w == null) return; var name by remember { mutableStateOf(w.name) }
    Screen(w.name, { nav.back() }, bottom = if (w.id != s.wallet?.id) ({ BigButton(tr("Користуватися цим гаманцем", "Use this wallet"), { repo.store.update { it.copy(currentId = id) }; repo.refresh(); nav.home() }) }) else null) {
        item { Field(name, { name = it.take(24); if (name.isNotBlank()) repo.editWallet(id) { x -> x.copy(name = name.trim()) } }, tr("Назва", "Name")) }
        item { SectionTitle(tr("Знак", "Mark")); Panel(padding = PaddingValues(12.dp)) { Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) { marks.indices.forEach { m -> Box(Modifier.clip(MaterialTheme.shapes.large).background(if (m == w.mark) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent).clickable(role = Role.RadioButton) { repo.editWallet(id) { it.copy(mark = m) } }.semantics { selected = m == w.mark; contentDescription = tr("Знак {0}", "Mark {0}", m + 1) }.padding(8.dp)) { WalletMark(m, w.name, 44.dp) } } } } }
        item { Group(tr("Адреси", "Addresses")) { w.addresses.forEach { (f, a) -> row(familyName(f), Fmt.short(a, 10, 8), leading = { NetLogo(Net.entries.first { it.family == f }, 36.dp) }, trailing = { HIcon(R.drawable.h_document_duplicate, tr("Копіювати", "Copy"), size = 20.dp) }) { copy(ctx, a) } } } }
        if (w.canSign) item { Group(tr("Секрети", "Secrets")) {
            if (w.kind == WalletKind.MNEMONIC) row(tr("Фраза для відновлення", "Recovery phrase"), if (w.backedUp) tr("Збережено", "Saved") else tr("Запиши її зараз", "Write it down now"), R.drawable.h_key) { nav.go(SecretPage(id, !w.backedUp)) } else row(tr("Приватний ключ", "Private key"), icon = R.drawable.h_key) { nav.go(SecretPage(id, false)) }
            if (w.kind == WalletKind.MNEMONIC) row(tr("Адреса Solana", "Solana address"), tr("Шлях {0}", "Path {0}", w.solPath.label), R.drawable.h_adjustments_horizontal) { sol = true }
        } }
        item { Group { row(tr("Прибрати з телефона", "Remove from this phone"), icon = R.drawable.h_trash, danger = true, trailing = {}) { del = true } } }
    }
    if (sol) Sheet({ sol = false }, tr("Адреса Solana", "Solana address")) { Text(tr("Гаманці рахують адресу Solana по-різному. Якщо після перенесення баланс порожній, обери інший шлях.", "Wallets derive the Solana address differently. If the balance looks empty after moving, pick the other path."), color = MaterialTheme.colorScheme.onSurfaceVariant); Group { SolPath.entries.forEach { p -> row(p.label, if (p == SolPath.PHANTOM) tr("Phantom, Solflare та інші", "Phantom, Solflare and others") else "Trust Wallet", selected = p == w.solPath, trailing = { RadioButton(p == w.solPath, null) }) { scope.launch { repo.setSolPath(w, p); repo.refresh(); sol = false } } } } }
    if (del) AlertDialog({ del = false }, { Button({ del = false; scope.launch { if (!w.canSign || auth.ask(tr("Прибрати {0}", "Remove {0}", w.name))) { val last = s.wallets.size == 1; repo.removeWallet(id); if (last) nav.start(Welcome) else nav.back() } } }, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text(tr("Прибрати", "Remove")) } }, dismissButton = { TextButton({ del = false }) { Text(tr("Залишити", "Keep")) } }, title = { Text(tr("Прибрати {0}?", "Remove {0}?", w.name)) }, text = { Text(if (!w.canSign) tr("Адреса просто зникне зі списку.", "The address just leaves the list.") else if (w.backedUp) tr("Гроші лишаться в блокчейні. Повернути гаманець можна буде лише з фразою або ключем.", "The money stays on the blockchain. Only the phrase or key can bring the wallet back.") else tr("Фразу цього гаманця не збережено. Якщо прибрати його, гроші буде втрачено назавжди.", "This wallet's phrase is not saved. If you remove it, the money is lost for good.")) })
}

@Composable
fun ManageAssetsScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; var q by remember { mutableStateOf("") }; val shown = s.holdings(w).map { it.asset.id }.toSet(); val order = remember { shown }
    val list = s.assets(w).filter { q.isBlank() || it.symbol.contains(q, true) || it.name.contains(q, true) || it.net.title.contains(q, true) }.sortedBy { if (it.id in order) 0 else 1 }
    Screen(tr("Список активів", "Asset list"), { nav.back() }, actions = { IconButton({ nav.go(AddToken) }) { HIcon(R.drawable.h_plus, tr("Додати токен", "Add token")) } }) {
        item { SearchField(q, { q = it }, tr("Токен або мережа", "Token or network")) }
        item { Group { list.forEach { a -> switch(a.symbol, a.net.title, checked = a.id in shown, leading = { AssetLogo(a, 40.dp) }) { on -> repo.store.update { if (on) it.copy(pinnedAssets = it.pinnedAssets + a.id, hiddenAssets = it.hiddenAssets - a.id) else it.copy(pinnedAssets = it.pinnedAssets - a.id, hiddenAssets = it.hiddenAssets + a.id) } } } } }
        item { BigButton(tr("Додати інший токен", "Add another token"), { nav.go(AddToken) }, tonal = true, icon = R.drawable.h_plus) }
    }
}

@Composable
fun AddTokenScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val say = LocalSay.current; val s by appState(); val w = s.wallet ?: return; val ctx = LocalContext.current; val nets = s.netsFor(w).filter { it.family in listOf(Family.EVM, Family.SOL, Family.TRON, Family.TON) }; var net by remember { mutableStateOf(nets.firstOrNull { it == Net.ETHEREUM } ?: nets.firstOrNull()) }; var q by remember { mutableStateOf("") }; var res by remember { mutableStateOf<List<Asset>?>(null) }; val have = s.assets(w).map { it.id }.toSet(); val n = net
    LaunchedEffect(q, net) { res = null; if (q.isNotBlank() && n != null) { kotlinx.coroutines.delay(400); res = runCatching { repo.searchTokens(n, q) }.getOrDefault(emptyList()) } }
    Screen(tr("Додати токен", "Add token"), { nav.back() }) {
        if (n == null) { item { Empty(R.drawable.h_circle_stack, tr("У цій мережі немає токенів", "This network has no tokens"), tr("Обери гаманець з іншою мережею.", "Pick a wallet with another network.")) }; return@Screen }
        item { Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { nets.forEach { x -> FilterChip(x == n, { net = x }, { Text(x.title.substringBefore(" Smart")) }, leadingIcon = { NetLogo(x, 20.dp) }) } } }
        item { SearchField(q, { q = it }, tr("Назва або адреса контракту", "Name or contract address")); SmallButton(tr("Вставити адресу", "Paste address"), { paste(ctx)?.let { q = it } }, Modifier.padding(top = 8.dp), R.drawable.h_clipboard) }
        val r = res
        if (q.isBlank()) item { Note(tr("Шукай за назвою або встав адресу контракту з офіційного сайту проєкту. Однакові назви мають і підробки.", "Search by name, or paste the contract address from the project's official site. Fakes can share a name.")) }
        else if (r == null) item { Loading() } else if (r.isEmpty()) item { Empty(R.drawable.h_magnifying_glass, tr("Не знайдено", "Not found"), tr("Перевір мережу й адресу.", "Check the network and the address.")) }
        else item { Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) { r.forEachIndexed { i, a -> val known = a.id in Catalog.byId || a.logo != null; val on = a.id in have; SegmentedListItem({ if (!on) { repo.addToken(a); repo.refresh(); say(tr("{0} додано", "{0} added", a.symbol)) } }, ListItemDefaults.segmentedShapes(i, r.size), Modifier.padding(bottom = 0.dp), verticalAlignment = Alignment.CenterVertically, colors = rowColors(), leadingContent = { AssetLogo(a, 40.dp) }, supportingContent = { Text(a.name + if (!known) tr(" · не перевірено", " · not verified") else "") }, trailingContent = { HIcon(if (on) R.drawable.h_check_circle else R.drawable.h_plus, if (on) tr("Уже в списку", "Already listed") else tr("Додати", "Add"), tint = MaterialTheme.colorScheme.primary) }) { Text(a.symbol) } } } }
    }
}

@Composable
fun ContactsScreen() {
    val nav = LocalNav.current; val s by appState(); var edit by remember { mutableStateOf<Contact?>(null) }
    Screen(tr("Контакти", "Contacts"), { nav.back() }, actions = { IconButton({ edit = Contact("", "", "", Family.EVM) }) { HIcon(R.drawable.h_plus, tr("Додати контакт", "Add contact")) } }) {
        if (s.contacts.isEmpty()) item { Empty(R.drawable.h_users, tr("Контактів ще немає", "No contacts yet"), tr("Збережи адресу під іменем, щоб не звіряти її щоразу.", "Save an address under a name so you need not check it each time."), action = tr("Додати", "Add")) { edit = Contact("", "", "", Family.EVM) } }
        else s.contacts.groupBy { it.family }.forEach { (f, l) -> item { Group(familyName(f)) { l.sortedBy { it.name }.forEach { c -> row(c.name, Fmt.short(c.address, 8, 6), leading = { Letter(c.name, MaterialTheme.colorScheme.tertiary, 40.dp) }) { nav.go(FriendPage(c.address)) } } } } }
    }
    edit?.let { ContactSheet(it) { edit = null } }
}

@Composable
fun ContactSheet(c: Contact, onClose: () -> Unit) {
    val repo = LocalRepo.current; val say = LocalSay.current; val ctx = LocalContext.current; var name by remember { mutableStateOf(c.name) }; var addr by remember { mutableStateOf(c.address) }; val f = Addresses.detect(addr)
    Sheet(onClose, if (c.id.isEmpty()) tr("Новий контакт", "New contact") else tr("Контакт", "Contact")) {
        Field(name, { name = it.take(30) }, tr("Ім'я", "Name")); Field(addr, { addr = it.trim() }, tr("Адреса", "Address"), single = false, error = if (addr.length > 10 && f == null) tr("Адреса неправильна.", "The address is wrong.") else null, hint = f?.let { familyName(it) }, trailing = { IconButton({ paste(ctx)?.let { addr = it } }) { HIcon(R.drawable.h_clipboard, tr("Вставити", "Paste")) } })
        BigButton(tr("Зберегти", "Save"), { val n = c.copy(id = c.id.ifEmpty { UUID.randomUUID().toString() }, name = name.trim(), address = Addresses.normalize(f!!, addr)!!, family = f); repo.store.update { s -> s.copy(contacts = s.contacts.filter { it.id != n.id && it.address != n.address } + n) }; say(tr("{0}: збережено", "{0}: saved", n.name)); onClose() }, enabled = name.isNotBlank() && f != null)
        if (c.id.isNotEmpty()) BigButton(tr("Видалити контакт", "Delete contact"), { repo.store.update { s -> s.copy(contacts = s.contacts.filter { it.id != c.id }) }; onClose() }, icon = R.drawable.h_trash, tonal = true)
    }
}
