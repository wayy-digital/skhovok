package ua.skhovok.wallet.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ua.skhovok.wallet.R
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.components.*
import ua.skhovok.wallet.ui.theme.*
import kotlin.math.roundToInt


@Composable
fun MainScreen(start: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(start.coerceIn(0, 2)) }; val holder = rememberSaveableStateHolder(); val haptic = LocalHapticFeedback.current
    androidx.activity.compose.BackHandler(tab != 0) { tab = 0 }
    LaunchedEffect(Jump.tab) { Jump.tab?.let { tab = it; Jump.tab = null } }
    val tabs = listOf(R.drawable.h_wallet to tr("Гаманець", "Wallet"), R.drawable.h_chart_bar to tr("Ринок", "Market"), R.drawable.h_arrows_right_left to tr("Обмін", "Swap"))
    val c = MaterialTheme.colorScheme; val move = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    // The glass follows the pages while they change places.
    val page = rememberBehind(); LaunchedEffect(tab) { page.back(); val from = withFrameMillis { it }; while (withFrameMillis { it } - from < 700) page.moves++ }
    // The page of assets waits beyond the left edge: a swipe to the right pulls it over the wallet, a swipe back or "back" puts it away.
    val repo = LocalRepo.current; val scope = rememberCoroutineScope(); val side = rememberSaveable(saver = AnchoredDraggableState.Saver<Boolean>()) { AnchoredDraggableState(false) }
    fun x() = if (side.offset.isNaN()) 0f else side.offset
    val open: () -> Unit = { scope.launch { side.animateTo(true, tween(320, easing = FastOutSlowInEasing)) } }; val close: () -> Unit = { scope.launch { side.animateTo(false, tween(260, easing = FastOutSlowInEasing)) } }
    // Half a dot, because a page sent away by small steps may stop a hair short.
    val seen by remember { derivedStateOf { x() > .5f || side.currentValue } }
    LaunchedEffect(Jump.tab) { if (Jump.tab != null) side.snapTo(false) }; LaunchedEffect(Jump.notices) { if (Jump.notices) { tab = 0; side.snapTo(true) } }
    LaunchedEffect(side.targetValue) { if (side.targetValue && side.isAnimationRunning.not() && x() > 0f) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) }
    LaunchedEffect(side.settledValue) { if (side.settledValue && !repo.store.now.settings.swiped) repo.store.settings { it.copy(swiped = true) } }
    androidx.activity.compose.BackHandler(seen, close)
    Box(Modifier.fillMaxSize().background(c.surfaceContainer).onSizeChanged { z -> side.updateAnchors(DraggableAnchors { false at 0f; true at z.width.toFloat() }) }
        .anchoredDraggable(side, Orientation.Horizontal, enabled = tab == 0, flingBehavior = rememberLetGo(side))) {
      Box(Modifier.fillMaxSize().graphicsLayer { translationX = x() * .22f }) {
        AnimatedContent(tab, Modifier.fillMaxSize().behind(page), transitionSpec = { val d = if (targetState > initialState) 1 else -1; (slideInHorizontally(move) { d * it / 8 } + fadeIn(tween(220, 60))) togetherWith (slideOutHorizontally(move) { -d * it / 8 } + fadeOut(tween(140))) }, label = "tab") { t ->
            holder.SaveableStateProvider(t) { when (t) { 0 -> WalletTab(open); 1 -> MarketTab(); else -> SwapTab() } }
        }
        // The page fades only at the very bottom: under the strip it has to be seen through the glass.
        AnimatedVisibility(!WindowInsets.isImeVisible && !page.away, Modifier.align(Alignment.BottomCenter), enter = slideInVertically(tween(280, easing = LinearOutSlowInEasing)) { it } + fadeIn(tween(200)), exit = slideOutVertically(tween(240, easing = FastOutLinearInEasing)) { it } + fadeOut(tween(200)), label = "tabs") {
            Box(Modifier.fillMaxWidth().height(tabsRoom() + 12.dp).background(Brush.verticalGradient(.35f to Color.Transparent, 1f to c.surfaceContainer.copy(alpha = .85f))), Alignment.BottomCenter) {
                Tabs(tabs, tab, page, Modifier.navigationBarsPadding().padding(bottom = 12.dp)) { if (tab != it) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); tab = it } }
            }
        }
        // Android keeps the very edge of the screen for "back"; here a part of it belongs to the swipe.
        if (tab == 0 && !seen) Box(Modifier.align(Alignment.CenterStart).padding(top = 120.dp).size(40.dp, 200.dp).systemGestureExclusion())
      }
      if (seen) { Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = .4f * x() / size.width) })
          Box(Modifier.fillMaxSize().graphicsLayer { translationX = x() - size.width }) { AssetsScreen(close) } }
    }
}

/** Where a page pulled by a finger ends up: a flick decides by its direction, a slow pull by whether it has come a third of the way. The library alone would want half of it from a finger that has paused. */
@Composable
private fun rememberLetGo(side: AnchoredDraggableState<Boolean>): FlingBehavior { val fast = with(androidx.compose.ui.platform.LocalDensity.current) { 125.dp.toPx() }
    return remember(side, fast) { object : FlingBehavior { override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        val x = side.requireOffset(); val far = side.anchors.positionOf(true); val out = if (side.settledValue) far - x else x
        val open = if (kotlin.math.abs(initialVelocity) > fast) initialVelocity > 0 else (out > far * .3f) != side.settledValue; var last = 0f
        animate(0f, (if (open) far else 0f) - x, 0f, tween(260, easing = FastOutSlowInEasing)) { v, _ -> scrollBy(v - last); last = v }; return 0f } } } }

@Composable
private fun WalletTab(assets: () -> Unit) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme
    val busy by repo.refreshing.collectAsState(); val off by repo.offline.collectAsState(); val hide = s.settings.hideBalances
    var pulled by remember { mutableStateOf(false) }; LaunchedEffect(busy) { if (!busy) pulled = false }; Live(); var pickWallet by remember { mutableStateOf(false) }
    val list = s.holdings(w); val total = list.sumOf { it.value ?: 0.0 }
    val was = list.dayAgo(); val diff = total - was
    val pull = rememberPullToRefreshState(); val past = rememberPast(s, 20)

    PullToRefreshBox(pulled, { haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate); pulled = true; repo.refresh(byHand = true); repo.refreshActivity() }, state = pull,
        indicator = { val shown by remember { derivedStateOf { pull.distanceFraction > 0f } }; if (pulled || shown) with(PullToRefreshDefaults) { LoadingIndicator(pull, pulled, Modifier.align(Alignment.TopCenter).statusBarsPadding()) } }) {
        val entrance = rememberEntrance(); LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), rememberLazyListState(), contentPadding = PaddingValues(start = pad, end = pad, bottom = tabsRoom() + 24.dp), horizontalAlignment = Alignment.CenterHorizontally) { moving(entrance) {
            item("top") { Row(Modifier.wide().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Surface({ pickWallet = true }, shape = CircleShape, color = c.surfaceContainerHighest) {
                    Row(Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        MarkStack(listOf(w) + s.wallets.filter { it.id != w.id }, c.surfaceContainerHighest); Spacer(Modifier.width(8.dp)); HIcon(R.drawable.h_chevron_down, tr("Змінити гаманець", "Switch wallet") + ". " + w.name, size = 16.dp)
                    }
                }
                    Surface({ nav.go(InsightsPage) }, Modifier.size(52.dp).press(.92f), shape = CircleShape, color = c.surfaceContainerHighest) { Box(contentAlignment = Alignment.Center) { HIcon(R.drawable.h_chart_pie, tr("Аналітика", "Analytics")) } } }
                Spacer(Modifier.width(8.dp))
                IconButton({ nav.go(ScanPage()) }) { HIcon(R.drawable.h_qr_code, tr("Сканувати QR", "Scan QR")) }
                IconButton({ nav.go(SettingsPage) }) { HIcon(R.drawable.h_cog_6_tooth, tr("Налаштування", "Settings")) }
            } }
            item("sum") { Column(Modifier.wide().clip(RoundedCornerShape(24.dp)).clickable(onClickLabel = if (hide) tr("Показати суми", "Show amounts") else tr("Сховати суми", "Hide amounts")) { haptic.performHapticFeedback(HapticFeedbackType.ToggleOn); repo.store.settings { it.copy(hideBalances = !hide) } }
                .semantics { customActions = listOf(CustomAccessibilityAction(tr("Активи", "Assets")) { assets(); true }) }.padding(horizontal = 4.dp, vertical = 10.dp)) {
                val money = Fmt.money(total, s.settings.currency)
                val style = with(MaterialTheme.typography) { if (money.length <= 11) displayLarge else if (money.length <= 14) displayMedium else displaySmall }
                RollingText(if (hide) "••••••" else money, style)
                Row(Modifier.heightIn(min = 30.dp).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (hide) Text(tr("Суми сховано. Торкнись, щоб показати", "Amounts hidden. Tap to show"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    else if (total > 0 && was > 0) { Change(diff / was * 100, pill = true); Spacer(Modifier.width(8.dp)); Text((if (diff >= 0) "+" else "") + Fmt.money(diff, s.settings.currency) + tr(" за добу", " in 24 h"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
                    else Text(if (s.walletData.updatedAt == 0L) (if (off.isEmpty() || busy) tr("Дізнаюся баланс…", "Checking the balance…") else tr("Баланс невідомий: немає зв'язку", "Balance unknown: no connection")) else tr("Тут буде сума всіх активів", "The total of all assets will be here"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            } }
            item("do") { Row(Modifier.wide().padding(top = 12.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
                Act(R.drawable.h_credit_card, tr("Поповнити", "Top up"), Modifier.weight(1f), main = true) { nav.go(TopUpPage()) }
                if (w.canSign) Act(R.drawable.h_arrow_up_right, tr("Надіслати", "Send"), Modifier.weight(1f)) { nav.go(SendPage()) }
                Act(R.drawable.h_arrow_down_left, tr("Отримати", "Receive"), Modifier.weight(1f)) { nav.go(ReceivePage()) }
            } }
            item("goals") { GoalStrip(s, w, Modifier.wide().padding(top = 4.dp, bottom = 4.dp)) { nav.go(SavingsPage) } }
            if (!s.settings.swiped) item("swipe") { SwipeHint(Modifier.wide().padding(vertical = 4.dp).animateItem(), assets) }
            item("hist-title") { Text(tr("Історія", "History"), Modifier.wide().padding(start = 4.dp, top = 18.dp, bottom = 2.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge) }
            history(s, past, nav, split = true)
        } }
    }
    if (pickWallet) WalletPicker { pickWallet = false }
}

/** Says once where the coins and NFTs are. It goes away for good after the first swipe. */
@Composable
private fun SwipeHint(modifier: Modifier, onClick: () -> Unit) { val c = MaterialTheme.colorScheme
    Surface(onClick, modifier.press(), shape = RoundedCornerShape(24.dp), color = c.surfaceContainerHighest) { Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        HIcon(R.drawable.h_hand_raised, tint = c.primary); Text(tr("Монети й NFT тепер тут: змахни зліва направо", "Coins and NFTs are here now: swipe from left to right"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.onSurface); HIcon(R.drawable.h_chevron_right, size = 18.dp, tint = c.onSurfaceVariant) } } }

/** Everything the app has to say right now. None of it stands on the first page: it waits on its own tab next to the coins. */
@Composable
private fun plates(s: AppState, w: Wallet): List<Pair<String, @Composable () -> Unit>> {
    val repo = LocalRepo.current; val nav = LocalNav.current; val off by repo.offline.collectAsState(); val ctx = androidx.compose.ui.platform.LocalContext.current; var fell by remember { mutableStateOf(Crash.fresh(ctx)) }
    return buildList {
        fun add(key: String, plate: @Composable () -> Unit) = add(key to plate)
        s.voice.notice?.takeIf { it.live(Clock.now()) && it.id != s.voice.shut }?.let { n -> add("notice") { NoticeCard(n) } }
        s.voice.poll?.takeIf { it.live(Clock.now()) && !(s.voice.vote.id == it.id && s.voice.vote.shut) }?.let { p -> add("poll") { PollCard(p) } }
        if (s.stale) add("stale") { Note(s.closed(Part.SWAP)!!, Tone.WARN, title = tr("Онови Сховок", "Update Skhovok")) }
        if (fell) add("crash") { Note(tr("Минулого разу Сховок закрився через збій. Гроші на місці. Звіт допоможе це виправити.", "Last time Skhovok closed because of an error. The money is safe. A report will help fix it."), action = tr("Показати звіт", "Show the report")) { Crash.seen(ctx); fell = false; nav.go(CrashPage) } }
        s.link.newer()?.let { r -> add("update") { UpdateCard(r) } }
        if (!w.backedUp && w.kind == WalletKind.MNEMONIC) add("backup") { Note(tr("Поки фразу не записано, втрата телефона означає втрату грошей.", "Until the phrase is written down, losing the phone means losing the money."), Tone.WARN, title = tr("Збережи фразу", "Save your phrase"), action = tr("Записати зараз", "Do it now")) { nav.go(SecretPage(w.id, true)) } }
        if (s.feeJob?.walletId == w.id) add("fee") { FeeCard(s, w) }
        if (!w.canSign) add("watch") { Note(tr("Лише перегляд: ключа від цієї адреси тут немає.", "View only: there is no key for this address here.")) }
        if (off.isNotEmpty()) add("off") { Note(tr("Не відповіли: {0}. Показано останні відомі суми.", "No answer from {0}. Showing the last known amounts.", off.joinToString { it.title }), action = tr("Оновити", "Refresh")) { repo.refresh(byHand = true) } }
    }
}

/** Everything the wallet holds, and what the app has to say: coins first, NFTs and notices one tap away. */
@Composable
fun AssetsScreen(onBack: () -> Unit) {
    val nav = LocalNav.current; val s by appState(); val w = s.wallet ?: return; var part by rememberSaveable { mutableIntStateOf(0) }; var empties by rememberSaveable { mutableStateOf<Boolean?>(null) }; val list = s.holdings(w); val plates = plates(s, w)
    LaunchedEffect(Jump.notices) { if (Jump.notices) { part = 2; Jump.notices = false } }
    Screen(tr("Активи", "Assets"), onBack, actions = { IconButton({ nav.go(ManageAssets) }) { HIcon(R.drawable.h_adjustments_horizontal, tr("Керувати списком", "Manage list")) } }) {
        item("parts") { Choice(listOf(0 to tr("Монети", "Coins"), 1 to "NFT", 2 to tr("Сповіщення", "Notices") + if (plates.isEmpty()) "" else " ${plates.size}"), part, { part = it }) }
        if (part == 1) item("nft") { NftGrid(w) }
        else if (part == 2) { if (plates.isEmpty()) item("quiet") { Empty(R.drawable.h_bell, tr("Поки тихо", "All quiet"), tr("Тут з'являтимуться повідомлення Сховку: оновлення, поради й попередження.", "Skhovok's messages will show up here: updates, tips and warnings.")) }
            plates.forEach { (k, plate) -> item(k) { plate() } } }
        else { val hide = s.settings.hideBalances; val cur = s.settings.currency; val (none, some) = list.partition { it.raw.signum() == 0 }
            val shown = if (s.settings.hideSmall) some.filter { !((it.value ?: 1e9) < s.rate) } else some; val opened = empties ?: some.isEmpty()
            item("total") { TotalCard(some, hide, cur) }
            // An odd number leaves one without a pair; that is the largest, and it takes the whole width.
            val lone = shown.size % 2; if (lone == 1) item(shown[0].asset.id) { CoinTile(shown[0], hide, cur, Modifier.fillMaxWidth()) { nav.go(AssetPage(shown[0].asset.id)) } }
            shown.drop(lone).chunked(2).forEach { (a, b) -> item(a.asset.id) { Pair_({ m -> CoinTile(a, hide, cur, m) { nav.go(AssetPage(a.asset.id)) } }) { m -> CoinTile(b, hide, cur, m) { nav.go(AssetPage(b.asset.id)) } } } }
            if (none.isNotEmpty()) { if (some.isNotEmpty()) item("none") { NoneRow(none, opened) { empties = !opened } }
                if (opened) item("empties") { Column { none.forEachIndexed { i, h -> key(h.asset.id) { AssetRow(h, i, none.size, hide, cur) { nav.go(AssetPage(h.asset.id)) } } } } } }
        }
    }
}

/** What all the coins are worth together and what that is made of. */
@Composable
private fun TotalCard(some: List<Holding>, hide: Boolean, cur: String) { val c = MaterialTheme.colorScheme; val rich = some.filter { val v = it.value ?: 0.0; v > 0 && v.isFinite() }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(36.dp), color = c.lead, contentColor = c.onLead) { Column(Modifier.padding(20.dp)) {
        Text(tr("Усі монети", "All coins"), style = MaterialTheme.typography.titleMedium); FitText(if (hide) "••••••" else Fmt.money(rich.sumOf { it.value!! }, cur), MaterialTheme.typography.displayMedium)
        if (rich.size > 1 && !hide) Shares(rich, Modifier.fillMaxWidth().padding(top = 14.dp))
    } }
}

/** A coin: what it is worth in large print, how much of it there is, and the day's change. */
@Composable
private fun CoinTile(h: Holding, hide: Boolean, cur: String, modifier: Modifier, onClick: () -> Unit) { val c = MaterialTheme.colorScheme; val sum = if (hide) "••••" else Fmt.amount(h.amount)
    Surface(onClick, modifier.press(), shape = RoundedCornerShape(32.dp), color = c.surfaceBright, contentColor = c.onSurface) { Column(Modifier.padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { AssetLogo(h.asset, 46.dp); if (h.change != null) Box(Modifier.clip(CircleShape).background(c.surfaceContainerHighest).padding(horizontal = 10.dp, vertical = 5.dp)) { Change(h.change, style = MaterialTheme.typography.labelMedium) } }
        Spacer(Modifier.height(14.dp)); FitText(if (h.value == null) "$sum ${h.asset.symbol}" else if (hide) "••••" else Fmt.money(h.value, cur), MaterialTheme.typography.titleLarge)
        FitText(if (h.value == null) h.asset.net.title else "$sum ${h.asset.symbol}", MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    } }
}

/** The coins with nothing on them, folded into one line. */
@Composable
private fun NoneRow(none: List<Holding>, opened: Boolean, onClick: () -> Unit) { val c = MaterialTheme.colorScheme; val turn by androidx.compose.animation.core.animateFloatAsState(if (opened) 180f else 0f, label = "turn"); val state = if (opened) tr("Згорнути", "Show less") else tr("Показати все", "Show all")
    Surface(onClick, Modifier.fillMaxWidth().press().semantics { stateDescription = state }, shape = RoundedCornerShape(28.dp), color = c.surfaceBright, contentColor = c.onSurface) { Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) { none.take(3).forEachIndexed { i, h -> Box(Modifier.zIndex(-i.toFloat()).clip(CircleShape).background(c.surfaceBright).padding(2.dp)) { AssetLogo(h.asset, 30.dp, badge = false) } } }
        Text(tr("Порожні: {0}", "Empty: {0}", none.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); HIcon(R.drawable.h_chevron_down, null, Modifier.graphicsLayer { rotationZ = turn }, 18.dp, c.onSurfaceVariant)
    } }
}

/** The wallet's makeup as one bar on the bright card: the three largest coins by name, the rest together. */
@Composable
private fun Shares(rich: List<Holding>, modifier: Modifier) {
    val c = MaterialTheme.colorScheme; val sum = rich.sumOf { it.value!! }
    val by = rich.groupBy { it.asset.symbol }.map { (k, v) -> Triple(k, v.sumOf { it.value!! } / sum, shareColor(v[0].asset)) }.sortedByDescending { it.second }
    val rest = by.drop(3).sumOf { it.second }; val parts = by.take(3) + if (rest > 0) listOf(Triple(tr("Інше", "Other"), rest, c.onLead.copy(alpha = .55f))) else emptyList()
    fun pct(x: Double) = if (x < .01) "<1%" else "${(x * 100).roundToInt()}%"
    Column(modifier.clearAndSetSemantics { contentDescription = tr("Склад гаманця: ", "Wallet makeup: ") + parts.joinToString { it.first + " " + pct(it.second) } }, Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(18.dp).unroll(), Arrangement.spacedBy(4.dp)) { parts.forEach { Box(Modifier.weight(it.second.toFloat().coerceAtLeast(.02f)).fillMaxHeight().clip(CircleShape).background(it.third)) } }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(4.dp)) { parts.forEach { Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(it.third)); Text(it.first + " " + pct(it.second), style = MaterialTheme.typography.labelMedium, color = c.onLead, maxLines = 1)
        } } }
    }
}

/** Stablecoins get their own color: by network they would look like the network's coin. */
private fun shareColor(a: Asset) = when (a.symbol) { "USDT" -> Color(0xFF26A17B); "USDC" -> Color(0xFF3E8BDD); else -> Color(a.net.color) }

/** One of the main actions: an icon with its name below. */
@Composable
private fun Act(icon: Int, label: String, modifier: Modifier, main: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Button(onClick, ButtonShapes(RoundedCornerShape(24.dp), RoundedCornerShape(12.dp)), modifier.press().height(76.dp), colors = if (main) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(c.secondaryContainer, c.onSecondaryContainer), contentPadding = PaddingValues(horizontal = 6.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) { HIcon(icon, size = 22.dp); FitText(label, MaterialTheme.typography.labelLarge, min = 7.5.sp) }
    }
}

fun Modifier.wide() = widthIn(max = 640.dp).fillMaxWidth()

@Composable
fun AssetRow(h: Holding, i: Int, n: Int, hide: Boolean, cur: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(modifier) {
        SegmentedListItem(onClick, ListItemDefaults.segmentedShapes(i, n), verticalAlignment = Alignment.CenterVertically, colors = rowColors(), leadingContent = { AssetLogo(h.asset, 44.dp) },
            supportingContent = { Row { if (h.price != null) { Text(Fmt.money(h.price, cur), Modifier.alignByBaseline(), maxLines = 1); Spacer(Modifier.width(6.dp)); Change(h.change, Modifier.alignByBaseline(), MaterialTheme.typography.labelMedium) } else Text(h.asset.net.title, maxLines = 1) } },
            trailingContent = { Column(horizontalAlignment = Alignment.End) {
                Text(if (hide) "••••" else Fmt.amount(h.amount), style = MaterialTheme.typography.titleMedium, color = c.onSurface, maxLines = 1)
                if (h.value != null) Text(if (hide) "••••" else Fmt.money(h.value, cur), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, maxLines = 1)
            } }) { Text(h.asset.symbol, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (i < n - 1) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
    }
}

// ---------------------------------------------------------------- wallets

/** The wallets' marks, one over another, the one in use in front. */
@Composable
private fun MarkStack(l: List<Wallet>, under: Color) { val some = if (l.size > 4) l.take(3) else l
    Row(horizontalArrangement = Arrangement.spacedBy((-12).dp), verticalAlignment = Alignment.CenterVertically) {
        some.forEachIndexed { i, w -> Box(Modifier.zIndex(-i.toFloat()).clip(CircleShape).background(under).padding(2.dp)) { WalletMark(w.mark, w.name, 36.dp) } }
        if (some.size < l.size) Box(Modifier.zIndex(-9f).clip(CircleShape).background(under).padding(2.dp).size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), Alignment.Center) { Text("+${l.size - some.size}", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer) }
    }
}

/** Wallets to switch between, one line each. The code at the end of a line opens the addresses of that wallet, each copied with a tap. */
@Composable
fun WalletPicker(onClose: () -> Unit) {
    val repo = LocalRepo.current; val nav = LocalNav.current; val s by appState(); var shown by remember { mutableStateOf<String?>(null) }; val w = s.wallets.firstOrNull { it.id == shown }; val now = s.wallet
    Sheet(onClose, if (w == null) null else tr("Адреси гаманця", "Wallet addresses")) {
        AnimatedContent(w, label = "addresses") { x -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (x != null) { AddressList(x); BigButton(tr("До гаманців", "Back to wallets"), { shown = null }, icon = R.drawable.h_chevron_left, tonal = true) }
            else Column {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(tr("Гаманці", "Wallets"), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    IconButton({ onClose(); nav.go(NewSeed(false)) }) { HIcon(R.drawable.h_plus, tr("Додати", "Add"), size = 22.dp) }; IconButton({ onClose(); nav.go(WalletsPage) }) { HIcon(R.drawable.h_cog_6_tooth, tr("Керувати", "Manage"), size = 22.dp) } }
                s.wallets.forEach { v -> val sum = s.holdings(v).sumOf { it.value ?: 0.0 }; val on = v.id == now?.id
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(if (on) 22.dp else 16.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).selectable(on, role = Role.RadioButton) { repo.store.update { it.copy(currentId = v.id) }; repo.refresh(); onClose() }.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val ink = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
                        WalletMark(v.mark, v.name, 36.dp); Spacer(Modifier.width(12.dp)); Text(v.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis); Spacer(Modifier.width(8.dp))
                        if (!v.canSign) { HIcon(R.drawable.h_eye, tr("Стежити", "Watch"), size = 16.dp, tint = ink); Spacer(Modifier.width(6.dp)) }
                        Text(if (s.settings.hideBalances) "••••" else Fmt.money(sum, s.settings.currency), style = MaterialTheme.typography.bodyLarge, color = ink, maxLines = 1)
                        IconButton({ shown = v.id }) { HIcon(R.drawable.h_qr_code, tr("Адреси гаманця {0}", "Addresses of {0}", v.name), size = 20.dp, tint = ink) }
                    } }
            }
        } }
    }
}

/** Every address of a wallet. A tap copies the whole of it and leaves a tick. */
@Composable
private fun AddressList(w: Wallet) {
    val s by appState(); val ctx = androidx.compose.ui.platform.LocalContext.current; val haptic = LocalHapticFeedback.current; val c = MaterialTheme.colorScheme; var done by remember(w.id) { mutableStateOf<ua.skhovok.wallet.core.Family?>(null) }
    LaunchedEffect(done) { if (done != null) { kotlinx.coroutines.delay(2500); done = null } }
    Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { WalletMark(w.mark, w.name, 40.dp); Column { Text(w.name, style = MaterialTheme.typography.titleMedium); Text(tr("Торкнись адреси, щоб скопіювати", "Tap an address to copy it"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) } }
    Group { ua.skhovok.wallet.core.Family.entries.forEach { f -> w.addresses[f]?.let { a -> val on = done == f; val nets = s.netsFor(w).filter { it.family == f && !it.test }.ifEmpty { listOf(main(f)) }
        row(if (nets.size > 1) tr("{0} та ще {1}", "{0} and {1} more", main(f).title, nets.size - 1) else main(f).title, a, leading = { NetLogo(main(f), 36.dp) }, selected = on, trailing = { HIcon(if (on) R.drawable.h_check else R.drawable.h_document_duplicate, if (on) tr("Скопійовано", "Copied") else tr("Копіювати", "Copy"), size = 22.dp, tint = if (on) c.primary else c.onSurfaceVariant) }) { haptic.performHapticFeedback(HapticFeedbackType.Confirm); copy(ctx, a); done = f } } } }
    val evm = s.netsFor(w).filter { it.family == ua.skhovok.wallet.core.Family.EVM && !it.test }
    if (evm.size > 1 && w.addresses.containsKey(ua.skhovok.wallet.core.Family.EVM)) Text(tr("Адреса Ethereum спільна для мереж: {0}.", "The Ethereum address also works on {0}.", evm.joinToString { it.title }), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
}
