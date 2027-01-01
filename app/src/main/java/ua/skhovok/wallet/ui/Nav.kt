package ua.skhovok.wallet.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.Serializable
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*

@Serializable sealed interface Route : NavKey
@Serializable data object Welcome : Route
@Serializable data class NewPin(val next: String) : Route
@Serializable data class NewSeed(val first: Boolean) : Route
@Serializable data class ImportWallet(val first: Boolean) : Route
@Serializable data object Main : Route
@Serializable data class AssetPage(val id: String) : Route
@Serializable data class CoinPage(val id: String) : Route
/** A collection of NFTs on the market. */
@Serializable data class SetPage(val id: String) : Route
/** Pictures of one's own, and sending a new one. */
@Serializable data object StudioPage : Route
@Serializable data object NewPicturePage : Route
/** [asked]: somebody asks for exactly this; the name is the one he goes by, or empty. */
@Serializable data class SendPage(val assetId: String? = null, val to: String? = null, val amount: String? = null, val asked: String? = null, /** Somebody waits for exactly this sum, so nothing may be taken out of it. */ val exact: Boolean = false, /** Words that have to go along, on TON. */ val memo: String? = null) : Route
/** [ask]: with a sum. */
@Serializable data class ReceivePage(val assetId: String? = null, val ask: Boolean = false) : Route
/** [aim]: the market coin the USDC is bought for. */
@Serializable data class TopUpPage(val assetId: String? = null, val aim: String? = null) : Route
@Serializable data object SupportPage : Route
@Serializable data object RewardPage : Route
@Serializable data object TalkPage : Route
@Serializable data class BuyPage(val id: String) : Route
/** Another coin into the one that [net] takes its fees in; null: where it is missing. */
@Serializable data class FeePage(val net: String? = null, val back: Boolean = false) : Route
@Serializable data class ScanPage(val forSend: Boolean = false, val mine: Boolean = false) : Route
/** Someone else's visiting card. [look] is there when it has just been scanned. */
@Serializable data class FriendPage(val address: String, val look: CardLook? = null, val all: List<String> = emptyList()) : Route
@Serializable data class TxPage(val id: String) : Route
@Serializable data class ReceiptPage(val id: String) : Route
@Serializable data object NoticesPage : Route
@Serializable data object EarnPage : Route
@Serializable data class EarnDeal(val id: String) : Route
@Serializable data object WalletsPage : Route
@Serializable data class WalletPage(val id: String) : Route
@Serializable data class SecretPage(val id: String, val verify: Boolean, val fresh: Boolean = false) : Route
@Serializable data object ManageAssets : Route
@Serializable data object AddToken : Route
@Serializable data object ContactsPage : Route
@Serializable data object SettingsPage : Route
@Serializable data object ProfilePage : Route
@Serializable data object HistoryPage : Route
@Serializable data object InsightsPage : Route
@Serializable data object AssetsPage : Route
/** Deposit, safe and goals on one page. */
@Serializable data object SavingsPage : Route
@Serializable data object ArchivePage : Route
@Serializable data class GoalsPage(val add: Boolean = false, val safe: Boolean = false) : Route

fun ask(c: Code): Route = c.wish?.let { SendPage(it.asset.id, c.text, it.amount.toPlainString(), c.look?.name.orEmpty()) } ?: FriendPage(c.text, c.look, c.all)
@Serializable data object TilesPage : Route
@Serializable data object LookPage : Route
@Serializable data object SecurityPage : Route
@Serializable data object MoneyPage : Route
@Serializable data object NetworksPage : Route
@Serializable data object AlertsPage : Route
@Serializable data object SitesPage : Route
@Serializable data object BackupPage : Route
@Serializable data object CrashPage : Route
@Serializable data object AboutPage : Route
@Serializable data class NftPage(val id: String) : Route
@Serializable data class NftSend(val id: String) : Route

class Navigator(val stack: NavBackStack<NavKey>) {
    fun go(r: Route) { if (stack.lastOrNull() != r) stack.add(r) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex); if (stack.firstOrNull() != Main) { stack.add(Main); stack.removeAt(0) } }
    fun replace(r: Route) { stack.add(r); stack.removeAt(stack.lastIndex - 1) }
    fun start(r: Route) { stack.add(r); while (stack.size > 1) stack.removeAt(0) }
}

/** Asks for the PIN or a fingerprint. */
class Auth {
    class Request(val reason: String, val result: CompletableDeferred<Boolean>)
    var request by mutableStateOf<Request?>(null)
    suspend fun ask(reason: String): Boolean { val r = Request(reason, CompletableDeferred()); request?.result?.complete(false); request = r; return r.result.await() }
    fun finish(ok: Boolean) { val r = request; request = null; r?.result?.complete(ok) }
}

val LocalRepo = staticCompositionLocalOf<Repo> { error("repo") }
val LocalNav = staticCompositionLocalOf<Navigator> { error("nav") }
val LocalAuth = staticCompositionLocalOf<Auth> { error("auth") }
val LocalSay = staticCompositionLocalOf<(String) -> Unit> { {} }
/** For what buttons start: when something unexpected goes wrong, the screen says so and the app stays open. */
@Composable
fun rememberWork(): kotlinx.coroutines.CoroutineScope {
    val say = rememberUpdatedState(LocalSay.current)
    // Runs where Compose runs its own coroutines, and only the job and the handling of errors are ours.
    val here = androidx.compose.runtime.rememberCoroutineScope().coroutineContext.minusKey(kotlinx.coroutines.Job)
    val w = remember { kotlinx.coroutines.CoroutineScope(here + kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> Crash.note("дія", e); say.value(explain(e)) }) }
    DisposableEffect(w) { onDispose { w.coroutineContext[kotlinx.coroutines.Job]?.cancel() } }
    return w
}


@Composable fun appState(): State<AppState> { val r = LocalRepo.current; return r.store.state.collectAsState() }

fun familyName(f: Family) = when (f) { Family.EVM -> tr("Ethereum і сумісні мережі", "Ethereum and compatible"); Family.BTC -> "Bitcoin"; Family.SOL -> "Solana"; Family.TRON -> "TRON"; Family.LTC -> "Litecoin"; Family.DOGE -> "Dogecoin"; Family.TON -> "TON" }
