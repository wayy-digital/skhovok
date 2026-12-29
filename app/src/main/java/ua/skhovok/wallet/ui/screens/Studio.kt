package ua.skhovok.wallet.ui.screens

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import java.io.File
import java.math.BigDecimal

private fun folder(c: android.content.Context) = File(c.filesDir, "own")
private fun state(x: Own) = when { x.state == "new" -> tr("На перевірці", "Being checked"); x.state == "no" -> tr("Не пройшла перевірку", "Not accepted"); x.state == "ok" && (x.contract.isNotEmpty() || x.made.isNotEmpty()) -> tr("Лишився останній крок", "One step left"); x.state == "ok" -> tr("Схвалено, можна виставляти", "Accepted, ready to sell"); x.state == "live" -> tr("У продажу", "On sale"); x.state == "sold" -> tr("Продано", "Sold"); else -> tr("Знято з продажу", "Off sale") }
private fun why(e: Throwable) = if (e is Atelier.Refused) when (e.why) { "many" -> tr("Сьогодні ти вже надіслав багато картинок. Спробуй завтра.", "You have sent many pictures today. Try tomorrow."); "full" -> tr("Сьогодні картинок уже забагато. Спробуй завтра.", "There are too many pictures today. Try tomorrow."); "barred" -> tr("Розробник закрив це для твого телефона. Свої гроші ти можеш надіслати будь-коли.", "The developer has closed this for your phone. You can send your money at any time.")
    "price" -> tr("Ціна має бути від 0,10 $ до 100 000 $.", "The price has to be from $0.10 to $100,000."); "pic" -> tr("Ця картинка не підходить. Вибери іншу.", "This picture does not fit. Choose another."); "state" -> tr("Щось змінилося. Онови сторінку й спробуй ще.", "Something has changed. Refresh the page and try again."); "later", "other" -> tr("Мережа ще не бачить твою картинку. Спробуй за хвилину.", "The network does not see your picture yet. Try in a minute."); else -> tr("Перевір назву й ім'я: без посилань і довгих кодів.", "Check the title and the name: no links or long codes.") } else explain(if (e is IllegalStateException) WalletError.Unclear() else e)

/** What the author gets out of the price he has typed. */
@Composable
private fun yours(cents: Long?, s: AppState) = if (cents == null) tr("Покупець заплатить USDT або USDC. {0} із ціни бере Сховок.", "The buyer pays in USDT or USDC. Skhovok takes {0} of the price.", Fmt.rate(Cut.percent(Cut.PICTURE)))
    else tr("Ти отримаєш {0}. Решта, {1}, це комісія Сховку.", "You get {0}. The rest, {1}, is Skhovok's fee.", Fmt.money(Atelier.left(cents, Cut.PICTURE) * s.rate, s.settings.currency), Fmt.rate(Cut.percent(Cut.PICTURE)))

/** The picture from this phone, or from the site once it is there for everybody. */
@Composable
private fun Mine(x: Own, modifier: Modifier) { val c = LocalContext.current; val repo = LocalRepo.current; val f = remember(x.id) { File(folder(c), "${x.id}.jpg") }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) { HIcon(R.drawable.h_photo, tint = MaterialTheme.colorScheme.outline); AsyncImage(if (f.exists()) f else if (x.state == "live" || x.state == "sold") "${repo.pictures.base}/api/nft?pic=${x.id}" else null, x.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }

/** Pictures of one's own: what has been sent, what came of it, and a place to send another. */
@Composable
fun StudioScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val cur = s.settings.currency; var open by rememberSaveable { mutableStateOf<String?>(null) }
    s.closed(Part.OWN)?.let { why -> Screen(tr("Мої картинки", "My pictures"), { nav.back() }) { item { Closed(why) } }; return }
    LaunchedEffect(Unit) { runCatching { Atelier.refresh(repo) }.onFailure { if (it is CancellationException) throw it }; repo.store.update { st -> st.copy(studio = st.studio.copy(list = st.studio.list.map { it.copy(told = it.state) })) } }
    val l = s.studio.list
    Screen(tr("Мої картинки", "My pictures"), { nav.back() }, bottom = { BigButton(tr("Нова картинка", "New picture"), { nav.go(NewPicturePage) }, Modifier.fillMaxWidth(), R.drawable.h_plus) }) {
        if (l.isEmpty()) item { Empty(R.drawable.h_paint_brush, tr("Продай свою картинку", "Sell a picture of your own"), tr("Намалював чи сфотографував сам? Надішли, постав ціну, і після перевірки її зможуть купити у Сховку. Гроші прийдуть одразу на твій гаманець.", "Have you drawn it or taken the photo yourself? Send it, set a price, and once it is checked people can buy it in Skhovok. The money comes straight to your wallet.")) }
        else item { Group { l.forEach { x -> row(x.name, state(x), leading = { Mine(x, Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))) }, trailing = { Text(Fmt.price(x.cents / 100.0 * s.rate, cur), style = MaterialTheme.typography.titleSmall) }) { open = x.id } } } }
    }
    open?.let { id -> val x = l.firstOrNull { it.id == id }; if (x != null) OwnSheet(x) { open = null } }
}

/** Choosing a picture and saying what it is called and what it costs. */
@Composable
fun NewPictureScreen() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val say = LocalSay.current; val scope = rememberWork(); val ctx = LocalContext.current; val c = MaterialTheme.colorScheme
    s.closed(Part.OWN)?.let { why -> Screen(tr("Нова картинка", "New picture"), { nav.back() }) { item { Closed(why) } }; return }
    var pic by remember { mutableStateOf<ByteArray?>(null) }; val view = remember(pic) { pic?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }; var name by rememberSaveable { mutableStateOf("") }; var who by rememberSaveable { mutableStateOf(s.studio.who) }; var price by rememberSaveable { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var working by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) scope.launch { working = true; err = null; val b = withContext(Dispatchers.Default) { runCatching { ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() } }.getOrNull()?.let { runCatching { Atelier.shrink(it) }.getOrNull() } }; working = false; if (b == null) err = tr("Ця картинка не підходить. Вибери іншу.", "This picture does not fit. Choose another.") else pic = b } }
    fun choose() { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { err = tr("На телефоні немає галереї.", "There is no gallery on this phone.") } }
    val cents = Fmt.parse(price)?.let { runCatching { it.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact() }.getOrNull() }; val good = cents != null && cents in 10..10_000_000
    Screen(tr("Нова картинка", "New picture"), { nav.back() }, bottom = { BigButton(tr("Надіслати на перевірку", "Send to be checked"), { scope.launch { busy = true; err = null; try { Atelier.send(repo, folder(ctx), pic!!, name, who, cents!!); say(tr("Надіслано. Відповідь прийде сповіщенням.", "Sent. The answer will come as a notification.")); nav.back() } catch (e: Exception) { if (e is CancellationException) throw e; err = why(e) }; busy = false } }, Modifier.fillMaxWidth(), R.drawable.h_paper_airplane, enabled = view != null && name.isNotBlank() && who.isNotBlank() && good, busy = busy) }) {
        item { Box(Modifier.fillMaxWidth(), Alignment.Center) { Box(Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(36.dp)).background(c.surfaceBright).clickable(enabled = !busy && !working) { choose() }, Alignment.Center) {
            if (working) Loading() else if (view != null) Image(view, tr("Вибрана картинка", "The chosen picture"), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { HIcon(R.drawable.h_photo, size = 48.dp, tint = c.primary); Text(tr("Вибрати картинку", "Choose a picture"), style = MaterialTheme.typography.titleMedium) } } } }
        item { Field(name, { name = it.take(40) }, tr("Назва", "Title"), single = true) }
        item { Field(who, { who = it.take(24) }, tr("Автор: ім'я, яке побачать усі", "Author: the name everybody will see"), single = true) }
        item { Field(price, { price = it }, tr("Ціна в доларах", "Price in dollars"), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), hint = if (price.isBlank()) yours(null, s) else if (good) yours(cents, s) else null, error = if (price.isNotBlank() && !good) tr("Ціна має бути від 0,10 $ до 100 000 $.", "The price has to be from $0.10 to $100,000.") else null) }
        err?.let { t -> item { Note(t, Tone.DANGER) } }
        item { Note(tr("Викладай лише те, що зробив сам. Чуже, інтимне й насильство не пройде. Після схвалення картинка лишиться в мережі назавжди, і видалити її не зможе ніхто.", "Send only what you have made yourself. Somebody else's work, intimate pictures and violence will not be accepted. Once accepted, the picture stays on the network for good and nobody can delete it.")) }
    }
}

/** One picture: how it is doing and the next step with it. */
@Composable
private fun OwnSheet(x: Own, onClose: () -> Unit) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val scope = rememberWork(); val c = MaterialTheme.colorScheme; val cur = s.settings.currency; val say = LocalSay.current
    var full by remember { mutableStateOf(false) }; val ctx = LocalContext.current; var busy by remember { mutableStateOf(false) }; var at by remember { mutableIntStateOf(0) }; var err by remember { mutableStateOf<String?>(null) }; var go by remember { mutableStateOf(false) }; var fees by remember { mutableStateOf<List<Fee>?>(null) }; var speed by remember { mutableStateOf(Speed.NORMAL) }; var tries by remember { mutableIntStateOf(0) }
    val begun = x.contract.isNotEmpty() || x.made.isNotEmpty(); val w = (if (begun) Atelier.wallet(s, x) else s.wallet?.takeIf { it.canSign }); val nets = remember(w, begun) { if (w == null) emptyList() else if (begun) listOfNotNull(Atelier.net(x)) else Atelier.open(s, w) }; var net by remember(nets) { mutableStateOf(nets.firstOrNull()) }; var price by remember { mutableStateOf(BigDecimal.valueOf(x.cents, 2).stripTrailingZeros().toPlainString()) }
    val cents = Fmt.parse(price)?.let { runCatching { it.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValueExact() }.getOrNull() }?.takeIf { it in 10..10_000_000 }; val selling = x.state == "ok" || x.state == "off"
    LaunchedEffect(go, net, tries) { if (!go || w == null) return@LaunchedEffect; fees = null; err = null; val n = net ?: return@LaunchedEffect
        try { fees = if (x.state == "live") repo.quote(Atelier.voiding(w, x)).first else if (x.contract.isEmpty() && x.made.isEmpty()) repo.quote(Atelier.making(repo, w, x, n)).first else emptyList() } catch (e: Exception) { if (e is CancellationException) throw e; err = why(e) } }
    val f = fees?.firstOrNull { it.speed == speed }; val short = f != null && w != null && net != null && f.max > s.free(w, f.paidIn(net!!))
    fun act(title: String, job: suspend () -> Unit) { scope.launch { if (s.settings.confirmEverySend && !auth.ask(title)) return@launch; busy = true; err = null; repo.scope.launch { try { job() } catch (e: Exception) { err = why(e) }; busy = false; at = 0 } } }
    if (full) FullPicture(File(folder(ctx), "${x.id}.jpg").takeIf { it.exists() }?.toURI()?.toString() ?: "${repo.pictures.base}/api/nft?pic=${x.id}", x.name) { full = false }
    Sheet({ if (!busy) onClose() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { Mine(x, Modifier.size(112.dp).clip(RoundedCornerShape(28.dp)).clickable(onClickLabel = tr("Відкрити на весь екран", "Open full screen")) { full = true })
            Column(Modifier.weight(1f)) { Text(x.name, style = MaterialTheme.typography.titleLarge, maxLines = 2); Text(Fmt.price(x.cents / 100.0 * s.rate, cur), style = MaterialTheme.typography.headlineSmall); Text(state(x), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } }
        when (x.state) {
            "new" -> Note(tr("Розробник дивиться кожну картинку сам. Коли він відповість, прийде сповіщення.", "The developer looks at every picture himself. You will get a notification when he answers."))
            "no" -> Note(x.reply.ifBlank { tr("Розробник не пропустив цю картинку на ринок.", "The developer has not let this picture onto the market.") }, Tone.WARN)
            "sold" -> Note(tr("Гроші прийшли на твій гаманець. Подивись в історії.", "The money has come to your wallet. See the history."))
            "live" -> if (!go) { Note(tr("Картинку видно всім на ринку. Коли її куплять, {0} прийдуть на твій гаманець.", "Everybody can see the picture on the market. When it is bought, {0} will come to your wallet.", Fmt.money(Atelier.left(x.cents, x.offers.firstOrNull()?.cut ?: Cut.PICTURE) * s.rate, cur))); if (w != null && x.offers.isNotEmpty()) BigButton(tr("Зняти з продажу", "Take off sale"), { go = true }, Modifier.fillMaxWidth(), tonal = true) }
            else -> if (!go) { Note(if (begun) tr("Картинка вже в мережі. Лишилося виставити її на продаж.", "The picture is already on the network. All that is left is to put it on sale.") else tr("Схвалено! Тепер картинка стане NFT у твоєму гаманці, і її можна буде купити.", "Accepted! Now the picture becomes an NFT in your wallet and can be bought.")); BigButton(tr("Виставити на продаж", "Put on sale"), { go = true }, Modifier.fillMaxWidth(), R.drawable.h_banknotes) }
        }
        if (go && (selling || x.state == "live")) {
            if (w == null) Note(tr("Відкрий гаманець, з якого ти створив цю картинку.", "Open the wallet you made this picture with."), Tone.WARN)
            else if (net == null) Note(tr("Щоб записати картинку в мережу, потрібно трохи USDT, USDC або ETH в одній із мереж: Base, Arbitrum, Optimism чи Ethereum.", "Writing the picture to a network takes a little USDT, USDC or ETH on one of these: Base, Arbitrum, Optimism or Ethereum."), Tone.WARN, title = tr("Не вистачає грошей", "Not enough money"), action = tr("Поповнити", "Top up")) { onClose(); nav.go(TopUpPage()) }
            else {
                if (selling) Field(price, { if (!busy) price = it }, tr("Ціна в доларах", "Price in dollars"), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), hint = cents?.let { yours(it, s) }, error = if (cents == null) tr("Ціна має бути від 0,10 $ до 100 000 $.", "The price has to be from $0.10 to $100,000.") else null)
                if (selling && nets.size > 1) Choice(nets.map { it to it.title }, net!!, { if (!busy) net = it })
                when { fees?.isNotEmpty() == true -> FeePicker(fees!!, speed, net!!, s) { if (!busy) speed = it }; fees == null && err == null -> Loading() }
                if (short) Note(if (f!!.coin == null) explain(WalletError.NoGas(net!!)) else explain(WalletError.NotEnough()), Tone.DANGER)
                if (at > 0) Text(when (at) { 1 -> tr("Крок 1 з 3: записую картинку в мережу…", "Step 1 of 3: writing the picture to the network…"); 2 -> tr("Крок 2 з 3: дозволяю продаж…", "Step 2 of 3: allowing the sale…"); else -> tr("Крок 3 з 3: виставляю на ринок…", "Step 3 of 3: putting it on the market…") }, color = c.onSurfaceVariant)
                err?.let { Note(it, Tone.DANGER) }; if (err != null && fees == null) SmallButton(tr("Спробувати ще", "Try again"), { tries++ }, icon = R.drawable.h_arrow_path)
                val ready = fees != null && !short
                if (x.state == "live") HoldButton(tr("Утримуй, щоб зняти", "Hold to take off"), { act(tr("Зняти з продажу", "Take off sale")) { Atelier.off(repo, w, x, speed, f!!); say(tr("Знято з продажу", "Off sale")); onClose() } }, enabled = ready || busy, busy = busy)
                else HoldButton(tr("Утримуй, щоб виставити", "Hold to put on sale"), { act(tr("Виставити на продаж", "Put on sale")) { Atelier.sell(repo, w, x.id, net!!, cents!!, speed, f) { at = it }; say(tr("Картинка на ринку", "The picture is on the market")); onClose() } }, enabled = ready && cents != null || busy, busy = busy)
                if (selling && !begun) Text(tr("Мережа бере комісію двічі: за запис картинки й за дозвіл на продаж. Друга значно менша.", "The network takes its fee twice: for writing the picture and for allowing the sale. The second is much smaller."), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
    }
}
