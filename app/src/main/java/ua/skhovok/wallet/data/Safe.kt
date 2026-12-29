package ua.skhovok.wallet.data

import kotlinx.serialization.Serializable
import ua.skhovok.wallet.core.Family
import java.math.BigInteger

/**
 * A sum put away. Until [until] the app does not send it, swap it, deposit it or let a site have it. It is the app that holds back,
 * not the network: whoever has the phrase can take the money through another wallet.
 */
@Serializable data class Safe(val id: String, val walletId: String, val asset: Asset, val amount: BigInt, val since: Long, val until: Long, /** The owner asked to open it before the time, and a day has to pass. */ val early: Boolean = false, /** Its opening has been announced. */ val told: Boolean = false) {
    fun shut(now: Long) = until > now
    /** With a day or less to go there is nothing to hurry. */
    fun hurry(now: Long) = !early && until - now > PAUSE
    companion object { const val PAUSE = 86_400_000L }
}

/** The time by the servers the app talks to, so that a safe does not open when somebody turns the phone's clock forward. */
object Clock {
    @Volatile private var ahead: Long? = null
    private fun steady() = System.nanoTime() / 1_000_000
    /** Every answer from a server tells the time. A stored copy tells an old one and is passed over. */
    fun heard(date: java.util.Date?, stored: Boolean) { if (date != null && !stored) ahead = date.time - steady() }
    /** Whether a server has told the time since the app was started. */
    val sure get() = ahead != null
    fun now(): Long = ahead?.let { steady() + it } ?: System.currentTimeMillis()
    /** For tests. */ internal fun forget() { ahead = null }
}

fun AppState.safesOf(w: Wallet) = safes.filter { it.walletId == w.id }.sortedBy { it.until }
fun AppState.shut(w: Wallet, now: Long = Clock.now()) = safes.filter { it.walletId == w.id && it.shut(now) }
/** How much of a coin is put away right now. */
fun AppState.locked(w: Wallet, a: Asset, now: Long = Clock.now()): BigInteger = shut(w, now).filter { it.asset.id == a.id }.fold(BigInteger.ZERO) { x, y -> x + y.amount }
/** What can be spent: the balance without what is in the safe. */
fun AppState.free(w: Wallet, a: Asset, now: Long = Clock.now()): BigInteger = ((data[w.id]?.balances?.get(a.id) ?: BigInteger.ZERO) - locked(w, a, now)).max(BigInteger.ZERO)
/** What of a coin can be put away. A network's own coin leaves a little outside, or nothing else could be sent either. */
fun AppState.storable(w: Wallet, a: Asset): BigInteger { val f = free(w, a); if (!a.isNative) return f
    val fee = if (a.net == Net.BITCOIN) BigInteger.valueOf(3_000) else FeeCoin.enough(a.net) * BigInteger.valueOf(5); return (f - fee.min(f / BigInteger.valueOf(5))).max(BigInteger.ZERO) }

/** Safes that have opened since the last look, and the state that remembers they were told about. */
fun AppState.opened(now: Long = Clock.now()): Pair<AppState, List<Safe>> { val l = safes.filter { !it.told && !it.shut(now) }; return if (l.isEmpty()) this to l else copy(safes = safes.map { if (it in l) it.copy(told = true) else it }) to l }

/** Sums on their way out that a node does not show yet. Bitcoin's balance already counts them. */
internal fun WalletData.leaving(a: Asset): BigInteger = if (a.net.family == Family.BTC) BigInteger.ZERO else activity.filter { it.status == TxStatus.PENDING && it.net == a.net }.fold(BigInteger.ZERO) { x, t ->
    x + (if (t.asset.id == a.id && t.kind in setOf(TxKind.SEND, TxKind.SWAP, TxKind.STAKE, TxKind.SUPPLY)) t.amount else BigInteger.ZERO) + (if (t.local && a.id == t.feeCoin.id) t.fee ?: BigInteger.ZERO else BigInteger.ZERO) }
