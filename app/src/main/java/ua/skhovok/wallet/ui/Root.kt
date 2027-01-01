package ua.skhovok.wallet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import kotlinx.coroutines.launch
import ua.skhovok.wallet.Biometrics
import ua.skhovok.wallet.core.PaymentLink
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.screens.*
import ua.skhovok.wallet.ui.theme.SkhovokTheme

private object Quiet : HapticFeedback { override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit }

@Composable
fun Root(repo: Repo, bio: Biometrics, link: PaymentLink?, onLink: () -> Unit, secure: (Boolean) -> Unit, first: Route? = null, connect: String? = null, onConnect: () -> Unit = {}, page: String? = null, onPage: () -> Unit = {}, card: Code? = null, onCard: () -> Unit = {}) {
    val s by repo.store.state.collectAsState(); val open by repo.vault.unlocked.collectAsState()
    val stack = rememberNavBackStack(first ?: if (repo.vault.exists && s.wallets.isNotEmpty()) Main else Welcome)
    val ctx = androidx.compose.ui.platform.LocalContext.current; var greet by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(first == null && !repo.vault.exists && s.wallets.isEmpty() && !s.asked && Permit.missing(ctx).isNotEmpty()) }
    val nav = remember(stack) { Navigator(stack) }; val auth = remember { Auth() }
    val snack = remember { SnackbarHostState() }; val scope = rememberCoroutineScope()
    val say: (String) -> Unit = { t -> scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(t) } }
    val phone = androidx.compose.ui.platform.LocalConfiguration.current; LaunchedEffect(s.settings.tongue, phone) { appLang = s.settings.tongue.real() }

    SkhovokTheme(s.settings.palette, s.settings.theme) {
        val haptic = LocalHapticFeedback.current
        CompositionLocalProvider(LocalRepo provides repo, LocalNav provides nav, LocalAuth provides auth, LocalSay provides say, LocalHapticFeedback provides if (s.settings.haptics) haptic else Quiet) {
            val top = stack.lastOrNull()
            val locked = repo.vault.exists && !open
            // The keypad too: a recording of the screen shows which keys light up.
            val sensitive = s.settings.blockScreenshots || locked || auth.request != null || top is SecretPage || top is ImportWallet || top is NewPin || top is BackupPage || top is NewSeed
            DisposableEffect(sensitive) { secure(sensitive); onDispose { } }
            LaunchedEffect(open) { if (open) { repo.rescue(); repo.widen() } }
            LaunchedEffect(card, locked, s.wallets.size) { if (card != null && !locked && s.wallets.isNotEmpty()) { nav.home(); nav.go(ask(card)); onCard() } }
            LaunchedEffect(link, locked, s.wallets.size) {
                val l = link
                if (l != null && !locked && s.wallets.isNotEmpty()) { nav.home(); nav.go(SendPage(s.netsFor(s.wallet!!).firstOrNull { it.family == l.family && (l.chainId == null || it.chainId == l.chainId) }?.native?.id, l.address, l.amount, memo = l.memo)); onLink() }
            }
            LaunchedEffect(connect, locked, s.wallets.size) { if (connect != null && !locked && s.wallets.isNotEmpty()) { repo.wc.pair(connect); onConnect() } }
            // From a widget: straight to the place it names.
            LaunchedEffect(page, locked, s.wallets.isEmpty()) { if (page != null && page.startsWith("go:") && !locked) { if (s.wallets.isNotEmpty()) { nav.home(); when (val p = page.drop(3)) {
                "send" -> nav.go(SendPage()); "receive" -> nav.go(ReceivePage()); "scan" -> nav.go(ScanPage()); "goals" -> nav.go(GoalsPage()); "goal" -> nav.go(GoalsPage(true)); "card" -> nav.go(ScanPage(mine = true)); "market" -> Jump.tab = 1; "notices" -> Jump.notices = true
                "show" -> { Jump.tab = 0; repo.store.settings { it.copy(hideBalances = false, hideOnTiles = false) } }; else -> if (p.startsWith("coin:")) nav.go(CoinPage(p.drop(5))) else Jump.tab = 0 } }; onPage() } }
            LaunchedEffect(page, locked) { if (page != null && !page.startsWith("go:") && !locked) { nav.home(); s.data.entries.firstOrNull { e -> e.value.activity.any { it.id == page } }?.let { nav.go(TxPage(page)) }; onPage() } }
            LaunchedEffect(Unit) { repo.settled.collect { t ->
                say(if (t.status == TxStatus.OK && (t.amount.signum() == 0 || t.kind == TxKind.APPROVE)) "${ua.skhovok.wallet.ui.screens.txTitle(t)}. ${tr("Підтверджено мережею", "Confirmed by the network")}" else if (t.status == TxStatus.OK) tr("Готово: {0} {1} підтверджено", "Done: {0} {1} confirmed", Fmt.amount(t.asset.amount(t.amount)), t.asset.symbol) else tr("Операцію з {0} не виконано", "The {0} transaction failed", t.asset.symbol))
                haptic.performHapticFeedback(if (t.status == TxStatus.OK) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
            } }

            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
                Box {
                    AnimatedContent(locked, transitionSpec = { (fadeIn(tween(220)) + scaleIn(initialScale = 1.06f)) togetherWith (fadeOut(tween(160)) + scaleOut(targetScale = .94f)) }, label = "lock") { l ->
                        if (l) LockScreen(bio) else Crossfade(if (People.due(s)) 0 else if (greet) 1 else 2, animationSpec = tween(260), label = "greet") { g -> when (g) { 0 -> JoinScreen(); 1 -> PermitScreen { greet = false }; else -> Pages(nav, bio) } }
                    }
                    BrowserHost(locked)
                    if (!locked && s.wallets.isNotEmpty() && !People.due(s)) { ConnectHost(); if (top == Main) { UpdateSheet(); if (link == null && card == null && connect == null && page == null && s.link.newer().let { it == null || it.code == s.link.offered }) LiveSheet() } }
                    // A window of its own: sheets are windows too, and the PIN pad has to be above them.
                    if (!locked) auth.request?.let { r -> Dialog({ auth.finish(false) }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false, securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn)) { AuthScreen(r.reason, bio, { auth.finish(true) }) { auth.finish(false) } } }
                    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp)) { Snackbar(it, shape = MaterialTheme.shapes.large, containerColor = MaterialTheme.colorScheme.inverseSurface) }
                }
            }
        }
    }
}

@Composable
private fun Pages(nav: Navigator, bio: Biometrics) {
    val move = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>(); val size = MaterialTheme.motionScheme.defaultSpatialSpec<Float>(); val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val pop = (slideInHorizontally(move) { -it / 10 } + fadeIn(fade)) togetherWith (slideOutHorizontally(move) { it / 5 } + scaleOut(size, .96f) + fadeOut(fade))
    NavDisplay(
        nav.stack, Modifier.background(MaterialTheme.colorScheme.surfaceContainer), onBack = { nav.back() },
        transitionSpec = { (slideInHorizontally(move) { it / 5 } + fadeIn(fade)) togetherWith (slideOutHorizontally(move) { -it / 10 } + fadeOut(fade)) },
        popTransitionSpec = { pop }, predictivePopTransitionSpec = { _ -> pop },
        entryProvider = entryProvider<NavKey> {
            entry<Welcome> { WelcomeScreen() }
            entry<NewPin> { NewPinScreen(it.next, bio) }
            entry<NewSeed> { NewSeedScreen(it.first) }
            entry<ImportWallet> { ImportScreen(it.first) }
            entry<Main> { MainScreen() }
            entry<AssetPage> { AssetScreen(it.id) }
            entry<CoinPage> { CoinScreen(it.id) }
            entry<SetPage> { SetScreen(it.id) }
            entry<StudioPage> { StudioScreen() }
            entry<NewPicturePage> { NewPictureScreen() }
            entry<SendPage> { SendScreen(it) }
            entry<TopUpPage> { TopUpScreen(it.assetId, it.aim) }
            entry<SupportPage> { SupportScreen() }
            entry<RewardPage> { RewardScreen() }
            entry<TalkPage> { TalkScreen() }
            entry<BuyPage> { BuyScreen(it.id) }
            entry<FeePage> { FeeScreen(it.net, it.back) }
            entry<ReceivePage> { ReceiveScreen(it.assetId, it.ask) }
            entry<ScanPage> { ScanScreen(it.forSend, it.mine) }
            entry<FriendPage> { FriendScreen(it.address, it.look, it.all) }
            entry<TxPage> { TxScreen(it.id) }
            entry<ReceiptPage> { ReceiptScreen(it.id) }
            entry<NoticesPage> { NoticesScreen() }
            entry<EarnPage> { EarnScreen() }
            entry<EarnDeal> { EarnDealScreen(it.id) }
            entry<WalletsPage> { WalletsScreen() }
            entry<WalletPage> { WalletScreen(it.id) }
            entry<SecretPage> { SecretScreen(it) }
            entry<ManageAssets> { ManageAssetsScreen() }
            entry<AddToken> { AddTokenScreen() }
            entry<ContactsPage> { ContactsScreen() }
            entry<AssetsPage> { AssetsScreen { nav.back() } }
            entry<HistoryPage> { HistoryScreen() }
            entry<InsightsPage> { InsightsScreen() }
            entry<SavingsPage> { SavingsScreen() }
            entry<ArchivePage> { ArchiveScreen() }
            entry<GoalsPage> { if (it.safe) SafeScreen() else GoalsScreen(it.add) }
            entry<SettingsPage> { SettingsScreen() }
            entry<ProfilePage> { ProfileScreen() }
            entry<TilesPage> { TilesScreen() }
            entry<LookPage> { LookScreen() }
            entry<MoneyPage> { MoneyScreen() }
            entry<SecurityPage> { SecurityScreen(bio) }
            entry<NetworksPage> { NetworksScreen() }
            entry<AlertsPage> { AlertsScreen() }
            entry<SitesPage> { SitesScreen() }
            entry<BackupPage> { BackupScreen() }
            entry<CrashPage> { CrashScreen() }
            entry<AboutPage> { AboutScreen() }
            entry<NftPage> { NftScreen(it.id) }
            entry<NftSend> { NftSendScreen(it.id) }
        },
    )
}
