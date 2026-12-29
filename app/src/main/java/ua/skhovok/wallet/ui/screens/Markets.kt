package ua.skhovok.wallet.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.down
import ua.skhovok.wallet.ui.theme.up
import java.util.UUID

private enum class Sort { TOP, UP, DOWN }
private enum class Cost { TOP, LOW, HIGH }
/** Two from each author, or one of them would take up the whole page. */
private fun List<Pair<NftSale, Double>>.few(): List<Pair<NftSale, Double>> { val n = HashMap<String, Int>(); return filter { n.merge(it.first.set, 1, Int::plus)!! <= 2 } }

/** The market in the order it is needed: the user's own coins, then everything else. */
@Composable
fun MarketTab() {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val c = MaterialTheme.colorScheme; val owner = LocalLifecycleOwner.current; val board by repo.market.board.collectAsState()
    s.closed(Part.MARKET)?.let { why -> Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = pad)) { Text(tr("Ринок", "Market"), Modifier.wide().padding(start = 4.dp, top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.headlineLarge); Closed(why) }; return }
    var art by rememberSaveable { mutableStateOf(false) }; val sets by repo.pictures.list.collectAsState(); val feed by repo.pictures.feed.collectAsState(); val people by repo.pictures.own.collectAsState(); var cost by rememberSaveable { mutableStateOf(Cost.TOP) }; var who by remember { mutableStateOf<Pair<String, List<NftAuthor>>?>(null) }; var want by remember { mutableStateOf<NftSale?>(null) }
    var err by remember { mutableStateOf<String?>(null) }; var again by remember { mutableIntStateOf(0) }; var sort by rememberSaveable { mutableStateOf(Sort.TOP) }; var week by rememberSaveable { mutableStateOf(false) }
    var q by rememberSaveable { mutableStateOf("") }; var found by remember { mutableStateOf<Pair<String, List<Coin>>?>(null) }
    val mine = remember(s) { (s.wallet?.let { w -> s.holdings(w).filter { (it.value ?: 0.0) > 0 }.mapNotNull { it.asset.cgId } }.orEmpty() + s.favorites).distinct() }; val shelf = mine.ifEmpty { listOf("bitcoin", "ethereum", "solana") }
    LaunchedEffect(art, again) { if (art) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { try { repo.pictures.update(); err = null } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) }; delay(if (err == null) 300_000 else 20_000) } } }
    LaunchedEffect(shelf.toSet(), again, art) { if (!art) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) {
        try { if (s.fx.size < 2) repo.refreshPrices(emptyList()); repo.market.update(shelf); err = null } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) }
        delay(if (err == null) 90_000 else 20_000) } } }
    LaunchedEffect(q, art) { if (art && q.trim().length > 1) { delay(600); runCatching { repo.pictures.find(q) }.onSuccess { who = q to it }.onFailure { if (it is CancellationException) throw it; who = q to emptyList() } }
        if (!art && q.trim().length > 1) { delay(450); runCatching { repo.market.search(q.trim()) }.onSuccess { found = q to it }.onFailure { if (it is CancellationException) throw it } } }
    fun Coin.move() = if (week) change7 else change24
    // Sorted when something it depends on changes, and not every time the page is drawn.
    val list = remember(board, q, found, sort, week) { if (q.isNotBlank()) { val all = board?.let { b -> (b.top + b.more).distinctBy { it.id } }.orEmpty(); val t = q.trim(); val near = all.filter { it.name.contains(t, true) || it.symbol.contains(t, true) }.sortedBy { !it.symbol.equals(t, true) }; (near + found?.takeIf { it.first == q }?.second.orEmpty()).distinctBy { it.id } }
        else board?.top.orEmpty().distinctBy { it.id }.filter { !it.dull }.let { l -> when (sort) { Sort.TOP -> l; Sort.UP -> l.filter { (it.move() ?: 0.0) > 0 }.sortedByDescending { it.move() }; Sort.DOWN -> l.filter { (it.move() ?: 0.0) < 0 }.sortedBy { it.move() } } } }
    // Authors first by what is at hand, then by the whole catalogue. A word finds pieces by their own names as well.
    val authors = remember(sets, q, who, people) { if (q.isBlank()) emptyList() else { val t = q.trim(); (people.map { it.set }.distinct().mapNotNull { repo.pictures.author(it) }.filter { it.name.contains(t, true) } + sets.orEmpty().filter { it.name.contains(t, true) }.map { NftAuthor(it.id, it.name, it.net, it.image) } + who?.takeIf { it.first == q }?.second.orEmpty()).distinctBy { it.id } } }
    val pieces = remember(feed, q, cost, s.prices, authors, people) { ((if (q.isBlank() && cost == Cost.TOP) emptyList() else people) + feed.orEmpty()).mapNotNull { x -> x.usd(s)?.let { x to it } }.let { l -> if (q.isNotBlank()) { val near = authors.mapTo(HashSet()) { it.id }; l.filter { it.first.set in near || it.first.name.contains(q.trim(), true) } } else when (cost) { Cost.TOP -> l; Cost.LOW -> l.sortedBy { it.second }.few(); Cost.HIGH -> l.sortedByDescending { it.second }.few() } }.chunked(2) }
    val entrance = rememberEntrance(); LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(start = pad, end = pad, bottom = tabsRoom() + 24.dp), horizontalAlignment = Alignment.CenterHorizontally) { moving(entrance) {
        item("title") { Row(Modifier.wide().padding(start = 4.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text(tr("Ринок", "Market"), Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
            IconButton({ nav.go(AlertsPage) }) { if (s.alerts.isEmpty()) HIcon(R.drawable.h_bell, tr("Сповіщення про ціну", "Price alerts")) else BadgedBox({ Badge { Text(s.alerts.size.toString()) } }) { HIcon(R.drawable.h_bell_alert, tr("Сповіщення про ціну", "Price alerts")) } } } }
        item("kind") { Choice(listOf(false to tr("Монети", "Coins"), true to "NFT"), art, { art = it; q = ""; err = null }, Modifier.wide().padding(bottom = 10.dp)) }
        item("search") { SearchField(q, { q = it }, if (art) tr("Знайти автора", "Find an author") else tr("Знайти монету", "Find a coin"), Modifier.wide()) }
        if (art) {
            if (feed == null) item("wait") { if (err != null) Empty(R.drawable.h_signal_slash, tr("Картинки не завантажились", "The pictures did not load"), err!!, action = tr("Спробувати ще", "Try again")) { err = null; again++ } else Loading(Modifier.wide()) }
            else {
                if (q.isBlank() && s.closed(Part.OWN) == null) item("own") { val wait = s.studio.list.count { it.state == "ok" }
                    Surface({ nav.go(if (s.studio.list.isEmpty()) NewPicturePage else StudioPage) }, Modifier.wide().padding(top = 10.dp), shape = RoundedCornerShape(28.dp), color = c.primaryContainer) { Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { HIcon(R.drawable.h_paint_brush, tint = c.onPrimaryContainer)
                        Column(Modifier.weight(1f)) { Text(if (s.studio.list.isEmpty()) tr("Виклади свою картинку", "Put up your own picture") else tr("Мої картинки", "My pictures"), style = MaterialTheme.typography.titleMedium, color = c.onPrimaryContainer); Text(if (wait > 0) tr("Схвалено, можна виставляти", "Accepted, ready to sell") else tr("Постав ціну, а гроші прийдуть тобі", "Set a price, and the money comes to you"), style = MaterialTheme.typography.bodyMedium, color = c.onPrimaryContainer) }; HIcon(R.drawable.h_chevron_right, size = 20.dp, tint = c.onPrimaryContainer) } } }
                if (q.isBlank() && cost == Cost.TOP && people.isNotEmpty()) { item("people-title") { SectionTitle(tr("Від людей зі Сховком", "From people with Skhovok"), Modifier.wide().padding(top = 8.dp)) }
                    item("people") { LazyRow(Modifier.wide().clip(RoundedCornerShape(28.dp)), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(people, key = { it.id }) { x -> SaleCard(x, Fmt.price(x.price.toDouble() * s.rate, s.settings.currency), Modifier.width(164.dp)) { want = x } } } } }
                if (q.isBlank()) item("cost") { Choice(listOf(Cost.TOP to tr("Популярні", "Popular"), Cost.LOW to tr("Дешевші", "Cheaper"), Cost.HIGH to tr("Дорожчі", "Dearer")), cost, { cost = it }, Modifier.wide().padding(vertical = 10.dp)) }
                else if (authors.isNotEmpty()) { item("who-title") { SectionTitle(tr("Автори", "Authors"), Modifier.wide().padding(top = 8.dp)) }
                    itemsIndexed(authors, key = { _, k -> "who-" + k.id }, contentType = { _, _ -> "who" }) { i, k -> AuthorRow(k, sets?.firstOrNull { it.id == k.id }?.let { Fmt.price(it.usd * s.rate, s.settings.currency) }, i, authors.size, Modifier.wide()) { nav.go(SetPage(k.id)) } }
                    if (pieces.isNotEmpty()) item("piece-title") { SectionTitle(tr("Зараз у продажу", "On sale now"), Modifier.wide().padding(top = 8.dp)) } }
                else item("gap") { Spacer(Modifier.height(12.dp)) }
                if (q.isNotBlank() && authors.isEmpty() && pieces.isEmpty()) item("none") { if (who?.first == q || q.trim().length < 2) Empty(R.drawable.h_magnifying_glass, tr("Нічого не знайдено", "Nothing found"), tr("Спробуй іншу назву.", "Try another name.")) else Text(tr("Шукаю…", "Searching…"), Modifier.wide().padding(horizontal = 4.dp, vertical = 16.dp), color = c.onSurfaceVariant) }
                items(pieces, key = { "nft-" + it[0].first.id }, contentType = { "sale" }) { two -> SalePair(two, s.rate, s.settings.currency, Modifier.wide().padding(bottom = 10.dp)) { want = it } }
                item("source") { Text(source(sets.orEmpty().maxOfOrNull { it.at } ?: 0), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
            }
        } else if (board == null) item("wait") { if (err != null) Empty(R.drawable.h_signal_slash, tr("Ціни не завантажились", "Prices did not load"), err!!, action = tr("Спробувати ще", "Try again")) { err = null; again++ } else Text(tr("Дізнаюся ціни…", "Getting the prices…"), Modifier.wide().padding(horizontal = 4.dp, vertical = 24.dp), color = c.onSurfaceVariant) }
        else {
            if (q.isBlank()) {
                item("mine-title") { SectionTitle(if (mine.isEmpty()) tr("Популярні", "Popular") else if (s.favorites.isEmpty()) tr("Мої монети", "My coins") else tr("Мої й обрані", "Mine and saved"), Modifier.wide().padding(top = 8.dp)) }
                item("mine") { val row = shelf.mapNotNull { board?.find(it) }; LazyRow(Modifier.wide().clip(RoundedCornerShape(28.dp)), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(row, key = { it.id }) { k -> CoinCard(k, s.rate, s.settings.currency, Modifier.animateItem()) { nav.go(CoinPage(k.id)) } } } }
                item("all-title") { SectionTitle(tr("Усі монети", "All coins"), Modifier.wide()) { Term(week) { week = !week } } }
                item("sort") { Choice(listOf(Sort.TOP to tr("Найбільші", "Largest"), Sort.UP to tr("Ростуть", "Rising"), Sort.DOWN to tr("Падають", "Falling")), sort, { sort = it }, Modifier.wide().padding(bottom = 10.dp)) }
            } else item("gap") { Spacer(Modifier.height(12.dp)) }
            if (list.isEmpty()) item("none") { if (q.isNotBlank()) { if (found?.first == q || q.trim().length < 2) Empty(R.drawable.h_magnifying_glass, tr("Нічого не знайдено", "Nothing found"), tr("Спробуй іншу назву або символ.", "Try another name or symbol.")) else Text(tr("Шукаю…", "Searching…"), Modifier.wide().padding(horizontal = 4.dp, vertical = 16.dp), color = c.onSurfaceVariant) }
                else Text(if (sort == Sort.UP) tr("Зараз жодна з великих монет не росте.", "None of the large coins is rising now.") else tr("Зараз жодна з великих монет не падає.", "None of the large coins is falling now."), Modifier.wide().padding(horizontal = 4.dp, vertical = 16.dp), color = c.onSurfaceVariant) }
            itemsIndexed(list, key = { _, k -> k.id }, contentType = { _, _ -> "coin" }) { i, k -> CoinRow(k, i, list.size, s.rate, s.settings.currency, k.id in s.favorites, if (week && q.isBlank()) k.change7 else k.change24, Modifier.wide()) { nav.go(CoinPage(k.id)) } }
            item("source") { val at = board!!.at; val old = at > 0 && System.currentTimeMillis() - at > 600_000
                Text(if (old) tr("Ціни станом на {0}, {1}. Дані CoinGecko", "Prices as of {0}, {1}. Data by CoinGecko", if (appLang == Lang.UK) Fmt.day(at).lowercase() else Fmt.day(at), Fmt.time(at)) else tr("Дані CoinGecko", "Data by CoinGecko"), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
        }
    } }
    want?.let { x -> SaleSheet(x, repo.pictures.author(x.set), { want = null }) { want = null; again++ } }
}

@Composable private fun Term(week: Boolean, onClick: () -> Unit) = TextButton(onClick, ButtonDefaults.shapes(), contentPadding = PaddingValues(horizontal = 10.dp)) { HIcon(R.drawable.h_arrows_up_down, size = 16.dp); Spacer(Modifier.width(6.dp)); Text(if (week) tr("за тиждень", "in a week") else tr("за добу", "in 24 h")) }

@Composable
private fun CoinCard(k: Coin, rate: Double, cur: String, modifier: Modifier, onClick: () -> Unit) { val c = MaterialTheme.colorScheme
    Surface(onClick, modifier.width(148.dp), shape = RoundedCornerShape(28.dp), color = c.surfaceBright) { Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Logo(k.image, k.symbol, c.secondary, 32.dp); Spacer(Modifier.width(10.dp)); Text(k.symbol, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Sparkline(k.spark, if ((k.change7 ?: 0.0) >= 0) c.up else c.down, Modifier.fillMaxWidth().height(38.dp).padding(top = 10.dp))
        FitText(Fmt.price(k.usd * rate, cur), MaterialTheme.typography.titleMedium, Modifier.padding(top = 8.dp), c.onSurface); Change(k.change24, style = MaterialTheme.typography.labelMedium)
    } }
}

@Composable
private fun CoinRow(k: Coin, i: Int, n: Int, rate: Double, cur: String, fav: Boolean, move: Double?, modifier: Modifier, onClick: () -> Unit) = Column(modifier) {
    val c = MaterialTheme.colorScheme
    SegmentedListItem(onClick, ListItemDefaults.segmentedShapes(i, n), verticalAlignment = Alignment.CenterVertically, colors = rowColors(), contentPadding = PaddingValues(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), leadingContent = { Logo(k.image, k.symbol, c.secondary, 42.dp) }, supportingContent = { Text(k.symbol, maxLines = 1) },
        trailingContent = { Row(verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.End) { Text(remember(k.usd, rate, cur, appLang) { Fmt.price(k.usd * rate, cur) }, style = MaterialTheme.typography.titleSmall, maxLines = 1, color = c.onSurface); Change(move, style = MaterialTheme.typography.labelMedium) }
            Star(k.id, k.name, fav)
        } }) { Text(k.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    if (i < n - 1) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
}

@Composable
private fun Star(id: String, name: String, fav: Boolean) { val repo = LocalRepo.current; val haptic = LocalHapticFeedback.current
    IconToggleButton(fav, { haptic.performHapticFeedback(if (fav) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn); repo.store.update { st -> st.copy(favorites = if (fav) st.favorites - id else st.favorites + id) } }) { HIcon(R.drawable.h_star, if (fav) tr("Прибрати {0} з обраних", "Remove {0} from saved", name) else tr("Додати {0} в обрані", "Save {0}", name), size = 20.dp, tint = if (fav) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant) } }

/** Price, chart and period switch. Used on both the asset page and the market page. */
@Composable
fun ChartCard(key: String, usd: Double?, change: Double?, s: AppState) {
    val repo = LocalRepo.current; var span by rememberSaveable { mutableStateOf(Span.DAY) }; var pts by remember(key) { mutableStateOf<Map<Span, List<Pair<Long, Double>>>>(emptyMap()) }; var bad by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf<Pair<Long, Double>?>(null) }
    LaunchedEffect(key, span) { bad = false; if (span !in pts) repo.market.lastChart(key, span)?.let { pts = pts + (span to it) }
        runCatching { repo.market.chart(key, span) }.onSuccess { if (pts[span] != it) pts = pts + (span to it) }.onFailure { if (it is CancellationException) throw it; bad = span !in pts } }
    // The other periods come quietly after the first one, so that switching between them takes no waiting.
    LaunchedEffect(key) { delay(900); for (x in Span.entries) if (x !in pts) runCatching { repo.market.chart(key, x) }.onSuccess { if (x !in pts) pts = pts + (x to it) }.onFailure { if (it is CancellationException) throw it } }
    val c = MaterialTheme.colorScheme; var last by remember(key) { mutableStateOf(span) }; if (span in pts) last = span; val p = pts[span] ?: if (bad) null else pts[last]; val first = p?.firstOrNull()?.second; val now = pick?.second ?: usd ?: p?.lastOrNull()?.second
    val ch = if (first != null && now != null && first > 0 && (span != Span.DAY || pick != null) && (span in pts || pick != null)) (now / first - 1) * 100 else if (span == Span.DAY || pts.isEmpty()) change else null
    Panel(padding = PaddingValues(vertical = 20.dp)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            // Under a moving finger the price changes many times a second, and rolling digits would not keep up.
            val price = now?.let { Fmt.money(it * s.rate, s.settings.currency) } ?: "—"; if (pick != null) Text(price, style = MaterialTheme.typography.headlineLarge, maxLines = 1) else RollingText(price, MaterialTheme.typography.headlineLarge)
            Row(Modifier.heightIn(min = 24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Change(ch); Text(pick?.let { Fmt.chartTime(it.first, span.days) } ?: when (span) { Span.DAY -> tr("за добу", "in 24 hours"); Span.WEEK -> tr("за тиждень", "in a week"); Span.MONTH -> tr("за місяць", "in a month"); Span.YEAR -> tr("за рік", "in a year"); Span.ALL -> tr("за 5 років", "in 5 years") }, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
        }
        Box(Modifier.fillMaxWidth().height(190.dp).padding(top = 8.dp), Alignment.Center) {
            if (p != null && p.size > 1) PriceChart(p, if ((ch ?: 0.0) >= 0) c.up else c.down, tr("Графік ціни, зміна {0}", "Price chart, change {0}", ch?.let(Fmt::percent) ?: "—"), { pick = it }, Modifier.fillMaxHeight())
            else if (p != null || bad) Text(tr("Графіка для цього періоду немає", "No chart for this period"), color = c.onSurfaceVariant)
        }
        Choice(listOf(Span.DAY to tr("День", "Day"), Span.WEEK to tr("Тиж.", "Week"), Span.MONTH to tr("Міс.", "Mon."), Span.YEAR to tr("Рік", "Year"), Span.ALL to tr("5 р.", "5 y.")), span, { span = it }, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
    }
}

/** A coin from the market: the chart, what the user has of it, and what can be done with it right here. */
@Composable
fun CoinScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); var err by remember { mutableStateOf<String?>(null) }; var again by remember { mutableIntStateOf(0) }; var alert by remember { mutableStateOf(false) }; val owner = LocalLifecycleOwner.current
    s.closed(Part.MARKET)?.let { why -> Screen(tr("Ринок", "Market"), { nav.back() }) { item { Closed(why) } }; return }
    val board by repo.market.board.collectAsState(); val coin = board?.find(id); val cur = s.settings.currency; val w = s.wallet
    LaunchedEffect(id, again) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { try { repo.market.one(id); err = null } catch (e: Exception) { if (e is CancellationException) throw e; err = explain(e) }; delay(60_000) } } }
    val buy = w?.let { x -> Mercuryo.coins(s, x).firstOrNull { it.asset.cgId == id } }; val swap = w?.let { swapPair(s, it, id) }; val way = places(coin.takeIf { buy == null }, s)?.isNotEmpty()
    Screen(coin?.name ?: "", { nav.back() }, subtitle = coin?.symbol, actions = {
        IconButton({ alert = true }, enabled = coin != null && s.rate.isFinite()) { HIcon(R.drawable.h_bell, tr("Сповістити про ціну", "Price alert")) }; if (coin != null) Star(id, coin.name, id in s.favorites)
    }, bottom = if (coin == null || buy == null && swap == null && way != true) null else { { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (buy != null || way == true) BigButton(tr("Купити", "Buy"), { nav.go(if (buy != null) TopUpPage(buy.asset.id) else BuyPage(id)) }, Modifier.weight(1f), R.drawable.h_credit_card)
        if (swap != null) BigButton(tr("Обміняти", "Swap"), { openSwap(swap); nav.home() }, Modifier.weight(1f), R.drawable.h_arrows_right_left, tonal = buy != null || way == true)
    } } }) {
        if (coin == null) item { if (err != null) Empty(R.drawable.h_signal_slash, tr("Ціна не завантажилась", "The price did not load"), err!!, action = tr("Спробувати ще", "Try again")) { err = null; again++ } else Text(tr("Дізнаюся ціну…", "Getting the price…"), color = MaterialTheme.colorScheme.onSurfaceVariant) } else {
            item { ChartCard("coingecko:$id", coin.usd, coin.change24, s) }
            val mine = w?.let { x -> s.holdings(x).filter { it.asset.cgId == id && it.raw.signum() > 0 } }.orEmpty()
            if (mine.isNotEmpty()) item { Group(tr("У тебе", "You have")) { mine.forEach { h -> row(if (s.settings.hideBalances) "••••" else "${Fmt.amount(h.amount)} ${h.asset.symbol}", h.asset.net.title + if (h.value != null && !s.settings.hideBalances) " · " + Fmt.money(h.value, cur) else "", leading = { AssetLogo(h.asset, 40.dp) }) { nav.go(AssetPage(h.asset.id)) } } } }
            val watch = s.alerts.filter { it.cgId == id }
            if (watch.isNotEmpty()) item { Group(tr("Сповіщення", "Alerts")) { watch.forEach { a -> row((if (a.above) tr("Вище за ", "Above ") else tr("Нижче за ", "Below ")) + Fmt.money(a.price, a.currency), icon = R.drawable.h_bell_alert, trailing = { IconButton({ repo.store.update { st -> st.copy(alerts = st.alerts - a) } }) { HIcon(R.drawable.h_trash, tr("Видалити", "Delete")) } }) } } }
            if (buy == null && swap == null && way == false) item { Note(tr("Тут цю монету можна лише відстежувати: її мережі в Сховку ще немає.", "Here this coin can only be followed: Skhovok does not support its network yet.")) }
            if (coin.cap != null || coin.high != null) item { Panel {
                if (coin.low != null && coin.high != null) Fact(tr("Найнижча і найвища за добу", "24 h low and high"), Fmt.price(coin.low * s.rate, cur), sub = Fmt.price(coin.high * s.rate, cur)); coin.ath?.let { Fact(tr("Найвища ціна за весь час", "All-time high"), Fmt.price(it * s.rate, cur)) }
                coin.cap?.let { Fact(tr("Капіталізація", "Market cap"), Fmt.compact(it * s.rate, cur), sub = coin.rank?.let { r -> tr("{0} місце серед монет", "No. {0} among coins", r) }) }; coin.volume?.let { Fact(tr("Торги за добу", "24 h volume"), Fmt.compact(it * s.rate, cur)) }
            } }
        }
    }
    if (alert && coin != null) AlertSheet(coin.id, coin.symbol, coin.image, coin.usd * s.rate) { alert = false }
}

@Composable
fun askNotifications(): () -> Unit {
    val ctx = LocalContext.current; val l = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
    return { if (android.os.Build.VERSION.SDK_INT >= 33 && !Notices.allowed(ctx)) l.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
fun AlertSheet(id: String, symbol: String, logo: String?, now: Double, onClose: () -> Unit) {
    val repo = LocalRepo.current; val s by appState(); val say = LocalSay.current; val ask = askNotifications(); var t by remember { mutableStateOf("") }; val v = Fmt.parse(t)?.toDouble()
    Sheet(onClose, tr("Сповістити про ціну {0}", "{0} price alert", symbol)) {
        Text(tr("Зараз {0}", "Now {0}", Fmt.money(now, s.settings.currency)), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Field(t, { t = it }, tr("Ціна, {0}", "Price, {0}", s.settings.currency), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal), hint = if (v == null || v == 0.0) tr("Сповіщення прийде один раз", "The alert fires once") else if (v > now) tr("Коли ціна підніметься до цього рівня", "When the price rises to this level") else tr("Коли ціна впаде до цього рівня", "When the price falls to this level"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(-10, -5, 5, 10).forEach { p -> SuggestionChip({ val x = now * (1 + p / 100.0); t = (if (x >= 100) "%.0f" else if (x >= 1) "%.2f" else "%.6f").format(java.util.Locale.ROOT, x) }, { Text((if (p > 0) "+" else "\u2212") + "${kotlin.math.abs(p)}%") }) } }
        BigButton(tr("Стежити", "Watch"), { ask(); repo.store.update { it.copy(alerts = it.alerts + PriceAlert(UUID.randomUUID().toString(), id, symbol, logo, v!! > now, v, it.settings.currency)) }; say(tr("Перевірятиму ціну приблизно раз на 15 хвилин", "Checking the price about every 15 minutes")); onClose() }, enabled = v != null && v > 0, icon = R.drawable.h_bell_alert)
    }
}

@Composable
fun AssetScreen(id: String) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val a = s.assets(w).firstOrNull { it.id == id } ?: return; val ctx = LocalContext.current; var alert by remember { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }
    val raw = s.walletData.balances[id] ?: java.math.BigInteger.ZERO; val price = s.price(a); val hide = s.settings.hideBalances; val c = MaterialTheme.colorScheme
    val past = rememberPast(s, 20, id) { it.asset.id == id || it.toAsset?.id == id }
    LaunchedEffect(id) { repo.refreshActivity(a.net) }
    Screen(a.name, { nav.back() }, subtitle = if (a.net.title == a.name) a.symbol else a.net.title, actions = {
        if (a.cgId != null) IconButton({ alert = true }) { HIcon(R.drawable.h_bell, tr("Сповістити про ціну", "Price alert")) }
        Box { IconButton({ menu = true }) { HIcon(R.drawable.h_ellipsis_vertical, tr("Ще", "More")) }
            DropdownMenu(menu, { menu = false }, shape = MaterialTheme.shapes.large) {
                if (a.address != null) DropdownMenuItem({ Text(tr("Копіювати адресу контракту", "Copy contract address")) }, { menu = false; copy(ctx, a.address) }, leadingIcon = { HIcon(R.drawable.h_document_duplicate) })
                DropdownMenuItem({ Text(tr("Сховати зі списку", "Hide from the list")) }, { menu = false; repo.store.update { it.copy(hiddenAssets = it.hiddenAssets + id, pinnedAssets = it.pinnedAssets - id) }; nav.back() }, leadingIcon = { HIcon(R.drawable.h_eye_slash) })
            } }
    }) {
        item { Panel(color = c.primaryContainer) { Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Баланс", "Balance"), style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer); Text(if (hide) "••••" else Fmt.amount(a.amount(raw), 8), style = MaterialTheme.typography.displaySmall, color = c.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(a.symbol + if (price != null && !hide) " · " + Fmt.money(price * a.amount(raw).toDouble(), s.settings.currency) else "", style = MaterialTheme.typography.titleMedium, color = c.onPrimaryContainer)
            }; AssetLogo(a, 60.dp)
        } } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (w.canSign) BigButton(tr("Надіслати", "Send"), { nav.go(SendPage(id)) }, Modifier.weight(1f), R.drawable.h_arrow_up_right, enabled = raw.signum() > 0)
            BigButton(tr("Отримати", "Receive"), { nav.go(ReceivePage(id)) }, Modifier.weight(1f), R.drawable.h_arrow_down_left, tonal = true)
        } }
        s.shut(w).filter { it.asset.id == id }.takeIf { it.isNotEmpty() }?.let { l -> item { Group { row(tr("У сейфі", "In the safe"), (if (hide) "••••" else Fmt.amount(a.amount(s.locked(w, a)))) + " " + a.symbol + " · " + tr("Відкриється {0}", "Opens {0}", Fmt.dateTime(l.minOf { it.until })), R.drawable.h_lock_closed) { nav.go(GoalsPage(safe = true)) } } } }
        a.priceKey?.let { k -> item { ChartCard(k, s.prices[k]?.usd, s.change(a), s) } }
        if (a.net.test) item { Note(tr("Це тестова мережа. Монети тут не мають цінності, зручно для спроб.", "This is a test network. Its coins have no value, which is handy for practice.")) }
        history(s, past, nav)
    }
    if (alert) AlertSheet(a.cgId!!, a.symbol, a.logo, price ?: 0.0) { alert = false }
}
