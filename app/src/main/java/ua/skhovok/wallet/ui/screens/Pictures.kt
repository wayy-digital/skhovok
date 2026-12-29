package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.down
import ua.skhovok.wallet.ui.theme.up

/** OpenSea's own store gives a picture in the size asked for, and in a format every phone reads. Moving ones weigh megabytes, so they are always small. */
internal fun sized(url: String, w: Int, whole: Boolean = false) = if ("seadn.io/" in url && '?' !in url) "$url?w=${if (!whole && (url.endsWith(".webp") || url.endsWith(".gif"))) minOf(w, 250) else w}&format=webp" else url

@Composable
private fun Picture(url: String?, name: String, modifier: Modifier, mark: Dp = 28.dp, w: Int = 200) = Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
    // The sign stands in until the picture comes, and must not show through a transparent one.
    var here by remember(url) { mutableStateOf(false) }; if (!here) HIcon(R.drawable.h_photo, size = mark, tint = MaterialTheme.colorScheme.outline)
    if (url != null) AsyncImage(sized(url, w), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { here = true }, onError = { here = false }) }

/** Whose the numbers are, and how old if they are not fresh. */
internal fun source(at: Long) = if (at > 0 && System.currentTimeMillis() - at > 3 * 3600_000L) tr("Ціни станом на {0}, {1}. Дані OpenSea", "Prices as of {0}, {1}. Data by OpenSea", if (appLang == Lang.UK) Fmt.day(at).lowercase() else Fmt.day(at), Fmt.time(at)) else tr("Дані OpenSea", "Data by OpenSea")

/** An author in the search. The price is known for those on the first page. */
@Composable
internal fun AuthorRow(k: NftAuthor, price: String?, i: Int, n: Int, modifier: Modifier, onClick: () -> Unit) = Column(modifier) {
    SegmentedListItem(onClick, ListItemDefaults.segmentedShapes(i, n), verticalAlignment = Alignment.CenterVertically, colors = rowColors(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp), leadingContent = { Picture(k.image, k.name, Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)), 22.dp) }, supportingContent = { Text(k.net.title, maxLines = 1) },
        trailingContent = { if (price != null) Text(if (cramped()) price else tr("від {0}", "from {0}", price), style = MaterialTheme.typography.titleSmall, maxLines = 1) else HIcon(R.drawable.h_chevron_right, size = 20.dp, tint = MaterialTheme.colorScheme.outline) }) { Text(k.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (i < n - 1) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
}

/** Two pieces side by side. */
@Composable
internal fun SalePair(two: List<Pair<NftSale, Double>>, rate: Double, cur: String, modifier: Modifier = Modifier, onPick: (NftSale) -> Unit) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) { two.forEach { (x, usd) -> SaleCard(x, remember(usd, rate, cur, appLang) { Fmt.price(usd * rate, cur) }, Modifier.weight(1f)) { onPick(x) } }; if (two.size == 1) Spacer(Modifier.weight(1f)) }

/** A collection: its price, and what of it can be bought right here. */
@Composable
fun SetScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val c = MaterialTheme.colorScheme; val owner = LocalLifecycleOwner.current; val cur = s.settings.currency
    s.closed(Part.MARKET)?.let { why -> Screen(tr("Ринок", "Market"), { nav.back() }) { item { Closed(why) } }; return }
    val sets by repo.pictures.list.collectAsState(); var shelf by remember(id) { mutableStateOf<NftShelf?>(null) }; val k = sets?.firstOrNull { it.id == id } ?: shelf?.set
    var err by remember { mutableStateOf<String?>(null) }; var again by remember { mutableIntStateOf(0) }; var pick by remember { mutableStateOf<Pair<Long, Double>?>(null) }; var want by remember { mutableStateOf<NftSale?>(null) }
    LaunchedEffect(id, again) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { try { shelf = repo.pictures.shelf(id); err = null } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) }; delay(if (err == null) 120_000 else 20_000) } } }
    val sale = remember(shelf, s.prices) { shelf?.items.orEmpty().mapNotNull { x -> x.usd(s)?.let { x to it } }.sortedBy { it.second } }
    Screen(k?.name ?: repo.pictures.author(id)?.name ?: tr("Автор", "Author"), { nav.back() }, subtitle = k?.net?.title) {
        if (k != null) {
            item { Panel(padding = PaddingValues(vertical = 20.dp)) {
                val past = shelf?.past.orEmpty(); val first = past.firstOrNull()?.second; val ch = pick?.let { p -> first?.let { (p.second / it - 1) * 100 } } ?: k.d30 ?: first?.let { (k.usd / it - 1) * 100 }
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tr("Найнижча ціна", "Lowest price"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                        FitText(Fmt.money((pick?.second ?: k.usd) * s.rate, cur), MaterialTheme.typography.headlineLarge)
                        Row(Modifier.heightIn(min = 24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Change(ch); Text(pick?.let { Fmt.chartTime(it.first, 30) } ?: tr("за місяць", "in a month"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
                    }
                    Picture(k.image, k.name, Modifier.size(84.dp).clip(RoundedCornerShape(26.dp)), w = 250)
                }
                if (past.size > 1) Box(Modifier.fillMaxWidth().height(150.dp).padding(top = 8.dp)) { PriceChart(past, if ((ch ?: 0.0) >= 0) c.up else c.down, tr("Графік ціни, зміна {0}", "Price chart, change {0}", ch?.let(Fmt::percent) ?: "—"), { pick = it }, Modifier.fillMaxHeight()) }
            } }
            val mine = s.wallet?.let { NftStore.lists[it.id] }.orEmpty().filter { it.net == k.net && it.contract.equals(k.contract, true) }
            if (mine.isNotEmpty()) item { Group(tr("У тебе", "You have")) { mine.forEach { n -> row(n.name ?: "#${n.tokenId.toString().take(10)}", n.collection, leading = { Picture(n.image, n.name.orEmpty(), Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)), 20.dp) }) { nav.go(NftPage(n.id)) } } } }
            if (k.owners != null || k.sales != null) item { Panel { k.sales?.let { Fact(tr("Продано за добу", "Sold in 24 h"), Fmt.amount(it.toBigDecimal())) }; k.owners?.let { Fact(tr("Власників", "Owners"), Fmt.amount(it.toBigDecimal())) } } }
        }
        item { SectionTitle(tr("Зараз у продажу", "On sale now")) }
        when {
            shelf == null && err != null -> item { Empty(R.drawable.h_signal_slash, tr("Ціни не завантажились", "Prices did not load"), err!!, action = tr("Спробувати ще", "Try again")) { err = null; again++ } }
            shelf == null -> item { Loading() }
            sale.isEmpty() -> item { Empty(R.drawable.h_photo, tr("Зараз нічого не продають", "Nothing is on sale now"), tr("Зазирни сюди пізніше.", "Look in later.")) }
            else -> { sale.chunked(2).forEach { two -> item(two[0].first.id, "sale") { SalePair(two, s.rate, cur) { want = it } } }
                if (!id.startsWith("own-")) item { Text(source(k?.at ?: 0), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) } }
        }
    }
    want?.let { x -> SaleSheet(x, null, { want = null }) { want = null; shelf = shelf?.let { NftShelf(it.past, it.items - x, it.set) }; again++ } }
}

@Composable
internal fun SaleCard(x: NftSale, price: String, modifier: Modifier, onClick: () -> Unit) = Column(modifier.press().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceBright).clickable(onClick = onClick)) {
    Picture(x.image, x.name, Modifier.fillMaxWidth().aspectRatio(1f), w = 400)
    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) { Text(x.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis); FitText(price, MaterialTheme.typography.titleMedium) }
}

/** The whole picture on the whole screen. Two fingers bring it closer, two taps too. */
@Composable
internal fun FullPicture(url: String?, name: String, onClose: () -> Unit) = androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    var near by remember { mutableFloatStateOf(1f) }; var at by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }; var room by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }; var here by remember { mutableStateOf(false) }
    fun put(z: Float, p: androidx.compose.ui.geometry.Offset) { near = z.coerceIn(1f, 5f); val x = room.width * (near - 1) / 2; val y = room.height * (near - 1) / 2; at = androidx.compose.ui.geometry.Offset(p.x.coerceIn(-x, x), p.y.coerceIn(-y, y)) }
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).onSizeChanged { room = it }
        .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> put(near * zoom, at + pan) } }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (near > 1f) put(1f, androidx.compose.ui.geometry.Offset.Zero) else put(2.5f, (androidx.compose.ui.geometry.Offset(room.width / 2f, room.height / 2f) - it) * 1.5f) }, onTap = { if (near == 1f) onClose() }) }, Alignment.Center) {
        if (!here) LoadingIndicator(Modifier.size(56.dp), color = androidx.compose.ui.graphics.Color.White)
        // What is already on the phone stands in until the large one comes.
        if (url != null) { AsyncImage(sized(url, 400), null, Modifier.fillMaxWidth().aspectRatio(1f).graphicsLayer { scaleX = near; scaleY = near; translationX = at.x; translationY = at.y; alpha = if (here) 0f else 1f }, contentScale = ContentScale.Fit)
            AsyncImage(sized(url, 1200, true), name, Modifier.fillMaxSize().graphicsLayer { scaleX = near; scaleY = near; translationX = at.x; translationY = at.y }, contentScale = ContentScale.Fit, onSuccess = { here = true }, onError = { here = true }) }
        FilledTonalIconButton(onClose, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).size(48.dp), colors = IconButtonDefaults.filledTonalIconButtonColors(androidx.compose.ui.graphics.Color.White.copy(alpha = .18f), androidx.compose.ui.graphics.Color.White)) { HIcon(R.drawable.h_x_mark, tr("Закрити", "Close")) }
    }
}

/**
 * First the picture itself and whose it is, and then, if the person wants it, buying it without leaving the app. Nothing is signed until a node has shown
 * that exactly this picture comes for exactly this money.
 */
@Composable
internal fun SaleSheet(x: NftSale, author: NftAuthor?, onClose: () -> Unit, onGone: () -> Unit) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val auth = LocalAuth.current; val s by appState(); val scope = rememberWork(); val c = MaterialTheme.colorScheme; val ctx = LocalContext.current; val w = s.wallet ?: return; val cur = s.settings.currency
    val usd = x.usd(s) ?: return; val ways = remember(x, s.walletData.balances, s.prices.isEmpty()) { repo.pictures.payable(s, w, x) }; var pay by remember { mutableStateOf(ways.firstOrNull()) }
    var deal by remember { mutableStateOf<NftDeal?>(null) }; var fees by remember { mutableStateOf<List<Fee>?>(null) }; var speed by remember { mutableStateOf(Speed.NORMAL) }; var err by remember { mutableStateOf<String?>(null) }; var gone by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var two by remember { mutableStateOf(false) }; var tries by remember { mutableIntStateOf(0) }; var go by remember { mutableStateOf(false) }; var full by remember { mutableStateOf(false) }
    // The shop prepares only a few purchases a minute for everybody, so it is not asked while a person is just looking.
    LaunchedEffect(pay, tries, go) { val p = pay ?: return@LaunchedEffect; if (!go) return@LaunchedEffect; deal = null; fees = null; err = null
        try { val d = repo.pictures.deal(repo, w, x, p); deal = d; repo.quote(d.action).let { two = it.second; fees = it.first } } catch (e: Exception) { if (e is CancellationException) throw e; gone = e is WalletError.Sold; err = explain(e) } }
    val a = deal?.action; val f = fees?.firstOrNull { it.speed == speed }
    // The fee has to fit too, in whatever coin it is taken.
    val short = if (a == null || f == null) false else { val y = f.paidIn(x.net); f.max + (if (y.id == a.asset.id) a.amount else java.math.BigInteger.ZERO) > s.free(w, y) }
    if (full) FullPicture(x.image, x.name) { full = false }
    Sheet({ if (!busy) onClose() }, if (go) tr("Купити NFT", "Buy an NFT") else null) { if (!go) {
        Box(Modifier.fillMaxWidth(), Alignment.Center) { Box(Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(36.dp)).clickable(onClickLabel = tr("Відкрити на весь екран", "Open full screen")) { full = true }) { Picture(x.image, x.name, Modifier.fillMaxSize(), 40.dp, 800)
            Box(Modifier.align(Alignment.BottomEnd).padding(14.dp).size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(c.surface.copy(alpha = .82f)), Alignment.Center) { HIcon(R.drawable.h_magnifying_glass_plus, tint = c.onSurface) } } }
        Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(if (x.own != null) x.net.title else "${Fmt.amount(x.price)} ${x.coin} · ${x.net.title}", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
            Text(Fmt.price(usd * s.rate, cur), style = MaterialTheme.typography.headlineSmall, maxLines = 1) }
        if (author != null) Group { row(author.name, tr("Автор", "Author"), leading = { Picture(author.image, author.name, Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)), 20.dp) }, trailing = { HIcon(R.drawable.h_chevron_right, size = 20.dp, tint = c.outline) }) { onClose(); nav.go(SetPage(author.id)) } }
        if (x.own != null && s.wallets.any { it.address(x.net).equals(x.own.me, true) }) Note(tr("Це твоя картинка.", "This picture is yours.")) else BigButton(tr("Купити", "Buy"), { go = true }, Modifier.fillMaxWidth(), R.drawable.h_shopping_bag)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) { Picture(x.image, x.name, Modifier.size(112.dp).clip(RoundedCornerShape(28.dp)).clickable(onClickLabel = tr("Відкрити на весь екран", "Open full screen")) { full = true }, w = 400)
            Column(Modifier.weight(1f)) { Text(x.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(Fmt.price(usd * s.rate, cur), style = MaterialTheme.typography.headlineSmall); Text("${Fmt.amount(x.price)} ${x.coin} · ${x.net.title}", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } }
        if (!w.canSign) Note(tr("Цей гаманець лише для перегляду, купити з нього не можна.", "This wallet is view only and cannot buy."), Tone.WARN)
        else if (pay == null) { val coins = (if (x.own != null) x.own.offers.mapNotNull { Atelier.coin(x.net, it.coin) } else listOf(x.net.native) + Payer.coins.filter { it.net == x.net }).joinToString { it.symbol }
            Note(tr("Потрібно близько {0} у мережі {1} однією монетою: {2}.", "You need about {0} on the {1} network in one coin: {2}.", Fmt.money(usd * s.rate, cur), x.net.title, coins), Tone.WARN, title = tr("Не вистачає грошей", "Not enough money"), action = tr("Поповнити", "Top up")) { onClose(); nav.go(TopUpPage()) } }
        else {
            if (ways.size > 1) Choice(ways.map { it.id to it.symbol }, pay!!.id, { id -> if (!busy) pay = ways.first { it.id == id } })
            if (a != null) Panel(color = c.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) { AssetLogo(a.asset, 40.dp); Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { FitText("\u2212${Fmt.amount(a.asset.amount(a.amount), 6)} ${a.asset.symbol}", MaterialTheme.typography.titleLarge, color = c.onPrimaryContainer); Text(if (x.own != null) { if (x.own.offers.any { it.cut > 0 }) tr("Автору {0}, Сховку {1}", "{0} to the author, {1} to Skhovok", Fmt.rate(100 - Cut.percent(Cut.PICTURE)), Fmt.rate(Cut.percent(Cut.PICTURE))) else tr("Уся сума йде автору", "All of it goes to the author") } else tr("Комісія OpenSea вже в ціні", "OpenSea's fee is already in the price"), style = MaterialTheme.typography.bodyMedium, color = c.onPrimaryContainer) } } }
            if (two) Note(tr("Спочатку контракт отримає дозвіл рівно на цю суму, потім пройде сама операція. Комісію мережі буде сплачено двічі.", "First the contract is allowed to use exactly this amount, then the action runs. The network fee is paid twice."))
            when { fees != null -> FeePicker(fees!!, speed, x.net, s) { if (!busy) speed = it }; err == null -> Loading() }
            if (short) Note(if (f!!.coin == null) explain(WalletError.NoGas(x.net)) else explain(WalletError.NotEnough()), Tone.DANGER)
            err?.let { Note(it, Tone.DANGER) }
            if (err != null && fees == null && !gone) SmallButton(tr("Спробувати ще", "Try again"), { tries++ }, icon = R.drawable.h_arrow_path)
            if (gone) BigButton(tr("Показати інші", "Show others"), onGone, Modifier.fillMaxWidth(), tonal = true)
            else HoldButton(tr("Утримуй, щоб купити", "Hold to buy"), { scope.launch {
                if (s.settings.confirmEverySend && !auth.ask(tr("Купити NFT", "Buy an NFT"))) return@launch
                busy = true; err = null; val was = deal!!; val seen = f!!
                repo.scope.launch { try {
                    // An offer lives for minutes, so an old one is asked for again. A dearer one is shown first and not signed.
                    val now = if (System.currentTimeMillis() - was.at > 45_000) repo.pictures.deal(repo, w, x, was.action.asset) else was
                    if (now.action.amount > was.action.amount + was.action.amount / 200.toBigInteger()) { deal = now; err = tr("Ціна трохи змінилася. Перевір нову суму й утримуй кнопку ще раз.", "The price has changed a little. Check the new amount and hold the button again."); busy = false; return@launch }
                    val t = repo.execute(now.action, speed, seen); NftStore.lists.remove(w.id); onClose(); nav.home(); nav.go(TxPage(t.id))
                } catch (e: Exception) { gone = e is WalletError.Sold; err = explain(if (e is IllegalStateException) WalletError.Unclear() else e); busy = false } }
            } }, enabled = f != null && !short || busy, busy = busy)
        }
    } }
}
