package ua.skhovok.wallet.data

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.Instant

/** A swap into a network's own coin that is under way. It lives outside the app, so what is needed to ask about it is written down. */
@Serializable data class FeeJob(val walletId: String, val net: Net, val way: FeeCoin.Way, val id: String, val until: Long, val from: String)

/**
 * Coins for network fees without a top-up: someone holds tokens, but not the coin that network takes its fee in, and so cannot
 * send or swap anything. A little of another coin of his is turned into it. There are three ways, and the app picks one:
 *
 * SIGN: the token lies in the same network and can be spent by signature. CoW Protocol pays the fee and keeps it out of the token.
 * JUPITER: the same for Solana, where Jupiter pays.
 * MOVE: the coin lies in another network and can pay for its own transfer there. NEAR Intents takes it and pays out in the needed network.
 */
object FeeCoin {
    @Serializable enum class Way { SIGN, JUPITER, MOVE }
    data class Source(val asset: Asset, val way: Way, val have: BigInteger, val usd: Double, /** Its own transfer is paid from it too, so it cannot leave to the last crumb. */ val tight: Boolean = asset.isNative)
    /** What the person is shown and what he agrees to. [paid] is the fee kept out of the coin itself, [fee] the one the sending network takes besides. */
    class Deal(val source: Source, val to: Asset, val amount: BigInteger, val receive: BigInteger, val least: BigInteger, val seconds: Int, val paid: BigInteger?, val fee: Fee?, val send: SendInput?, val bornAt: Long = System.currentTimeMillis())
    class Poor : java.io.IOException("poor price")
    /** This way takes no less than so many dollars right now. */
    class Least(val usd: Int) : java.io.IOException("too little")
    enum class State { WAITING, DONE, FAILED }

    const val CAP = 26.0
    private const val JUP = "https://api.jup.ag/swap/v2"
    private const val INTENTS = "https://1click.chaindefuser.com/v0"
    private val chains = mapOf(Net.BITCOIN to "btc", Net.ETHEREUM to "eth", Net.SOLANA to "sol", Net.TRON to "tron", Net.LITECOIN to "ltc", Net.DOGECOIN to "doge", Net.BNB to "bsc", Net.BASE to "base", Net.ARBITRUM to "arb", Net.OPTIMISM to "op", Net.POLYGON to "pol", Net.AVALANCHE to "avax")
    /** Names of coins on the exchange between networks: our id to theirs. Empty until it has been asked. */
    private val names = MutableStateFlow<Map<String, String>>(emptyMap()); val known: kotlinx.coroutines.flow.StateFlow<Map<String, String>> get() = names

    /** Networks that take a fee in a coin of their own that may be missing. */
    fun nets(s: AppState, w: Wallet) = s.netsFor(w).filter { !it.test && it in chains && it.family !in listOf(Family.BTC, Family.LTC, Family.DOGE) }
    /** Enough for a usual transfer of a token. On TRON it is far more than elsewhere. */
    fun enough(net: Net): BigInteger = if (net == Net.TRON) BigInteger.valueOf(7_000_000) else net.feeFloor
    /** Networks where tokens lie and there is nothing to pay the fee with, not even a dollar coin that would do (see [Payer]); the most valuable first. A balance never read is unknown, not zero. */
    fun gaps(s: AppState, w: Wallet): List<FeeGap> { val b = s.data[w.id]?.balances ?: return emptyList(); if (!w.canSign) return emptyList()
        return s.holdings(w).filter { !it.asset.isNative && /* What is all in the safe goes nowhere, so there is no fee to think of. */ s.free(w, it.asset).signum() > 0 && (it.value ?: 0.0) > 0 && it.asset.net in nets(s, w) && b[it.asset.net.native.id]?.let { x -> x - s.locked(w, it.asset.net.native) < enough(it.asset.net) } == true && Payer.coin(s, w, it.asset.net, it.asset) == null }.map { FeeGap(it.asset, it.asset.net.native) }.distinctBy { it.native.id } }

    private fun usd(s: AppState, a: Asset) = a.priceKey?.let { s.prices[it] }?.usd?.takeIf { it.isFinite() && it > 0 }
    /** Good enough to offer a dollar coin before the prices have arrived. The trade itself waits for the real ones, see [fair]. */
    private fun rough(s: AppState, a: Asset) = usd(s, a) ?: if (a.id in Catalog.byId && (a.symbol == "USDC" || a.symbol == "USDT")) 1.0 else null
    /** The least that makes sense on this way, in dollars. */
    fun floor(way: Way, to: Net) = when { way == Way.JUPITER -> 5.0; way == Way.SIGN && to == Net.ETHEREUM -> 3.0; way == Way.SIGN -> .5; to == Net.TRON -> 2.0; else -> 1.0 }

    /** What can be turned into the coin of [to], the best first: what lies in the same network, then the cheap networks, then the rest. */
    fun sources(s: AppState, w: Wallet, to: Net, ids: Map<String, String> = names.value): List<Source> {
        if (!w.canSign || to !in nets(s, w)) return emptyList(); val b = s.data[w.id]?.balances ?: return emptyList()
        return s.holdings(w).mapNotNull { h -> val a = h.asset; val price = rough(s, a) ?: return@mapNotNull null; val have = s.free(w, a); if (have.signum() <= 0 || a.net.test || a.id == to.native.id) return@mapNotNull null
            val worth = a.amount(have).toDouble() * price
            val way = when { a.net == to -> if (Gasless.takes(a)) Way.SIGN else if (a.net == Net.SOLANA) Way.JUPITER else null
                // A coin of another network has to be able to leave it.
                else -> Way.MOVE.takeIf { a.net in chains && (if (ids.isEmpty()) a.isNative || a.symbol in listOf("USDT", "USDC") else a.id in ids) && (a.isNative || b[a.net.native.id] != null && s.free(w, a.net.native) >= enough(a.net) || Payer.coin(s, w, a.net, a)?.id == a.id) } } ?: return@mapNotNull null
            val tight = a.isNative || way == Way.MOVE && s.free(w, a.net.native) < enough(a.net); Source(a, way, have, worth, tight).takeIf { worth >= floor(way, to) * (if (tight) 1.2 else 1.0) }
        }.sortedWith(compareBy<Source> { rank(it.asset.net, to) }.thenByDescending { it.usd })
    }
    private fun rank(n: Net, to: Net) = when (n) { to -> 0; Net.BITCOIN, Net.ETHEREUM -> 2; Net.TRON -> 3; else -> 1 }
    fun helps(s: AppState, w: Wallet, net: Net) = sources(s, w, net).isNotEmpty()

    /** Sums to choose from, in dollars. */
    fun sums(x: Source, to: Net): List<Double> { val all = when { x.way == Way.JUPITER -> listOf(5.0, 10.0, 20.0); to == Net.ETHEREUM || to == Net.TRON -> listOf(3.0, 5.0, 10.0); else -> listOf(1.0, 2.0, 5.0) }
        val room = if (x.tight) x.usd * .8 else x.usd; return all.filter { it <= room }.ifEmpty { listOf(room) } }
    fun start(x: Source, to: Net) = sums(x, to).let { l -> l.getOrElse(1) { l.last() } }
    fun raw(s: AppState, x: Source, dollars: Double): BigInteger { val p = rough(s, x.asset) ?: return BigInteger.ZERO
        if (!x.tight && dollars >= x.usd * .999) return x.have
        // A round sum of a dollar coin, and no more digits than needed of the others.
        val n = BigDecimal(dollars).divide(BigDecimal(p), 18, RoundingMode.HALF_UP); val round = if (p in .97..1.03) BigDecimal(dollars).setScale(2, RoundingMode.DOWN) else n.round(java.math.MathContext(4)); return x.asset.raw(round).min(x.have) }

    /** Reads which coins the exchange between networks takes. */
    suspend fun learn() { if (names.value.isNotEmpty()) return; val back = chains.entries.associate { it.value to it.key }; val m = HashMap<String, String>()
        for (t in Http.get("$INTENTS/tokens").list) { val net = back[t["blockchain"].str] ?: continue; val sym = t["symbol"].str ?: continue; val id = t["assetId"].str ?: continue; if (sym.contains("DEPRECATED")) continue
            val c = t["contractAddress"].str; val a = if (c == null) net.native.takeIf { it.symbol == sym } else Catalog.tokens.firstOrNull { it.net == net && it.address.equals(c, net.family == Family.EVM) }
            if (a != null && t["decimals"].long?.toInt() == a.decimals) m.putIfAbsent(a.id, id) }
        names.value = m }

    /** The price is measured against the app's own, since it comes from the same server that profits from the trade. */
    internal fun fair(s: AppState, from: Asset, amount: BigInteger, to: Asset, receive: BigInteger): Boolean { val a = usd(s, from) ?: return false; val b = usd(s, to) ?: return false
        val give = from.amount(amount).toDouble() * a; val get = to.amount(receive).toDouble() * b
        // The sender's fee is inside. On Ethereum it alone may be a dollar.
        return give <= CAP && get >= give - maxOf(give * .06, if (to.net == Net.ETHEREUM) 1.2 else .4).coerceAtMost(give * .5) }

    suspend fun offer(repo: Repo, w: Wallet, x: Source, to: Net, amount: BigInteger): Deal { val s = repo.store.now; val coin = to.native; val me = w.address(x.asset.net)!!
        check(amount.signum() > 0 && amount <= x.have) { "no such sum" }
        val d = when (x.way) {
            Way.SIGN -> Gasless.offer(x.asset, amount, me).let { Deal(x, coin, amount, it.receive, it.minimum, 60, it.fee, null, null) }
            // The price moves between the page and the signature, and a hair less is not worth asking again.
            Way.JUPITER -> jupiter(x, amount, me).let { Deal(x, coin, amount, it.receive, it.least * BigInteger.valueOf(99) / BigInteger.valueOf(100), 15, null, null, null) }
            Way.MOVE -> move(repo, w, x, coin, amount, me)
        }
        if (usd(s, x.asset) == null || usd(s, coin) == null) throw java.io.IOException("no prices")
        if (!fair(s, x.asset, amount, coin, d.receive)) throw Poor(); return d }

    /** Signs what was shown. From here on the swap goes its own way, whatever happens to the screen. */
    suspend fun place(repo: Repo, w: Wallet, d: Deal): FeeJob? { val x = d.source; val net = d.to.net; val me = w.address(x.asset.net)!!; val now = System.currentTimeMillis()
        check(now - d.bornAt < 180_000) { "an old price" }
        repo.guard(w, x.asset.net, mapOf(x.asset to d.amount))
        val job = when (x.way) {
            Way.SIGN -> Gasless.place(repo, w, x.asset, d.amount, d.least).let { FeeJob(w.id, net, x.way, it.id, it.until * 1000, x.asset.id) }
            Way.JUPITER -> { val o = jupiter(x, d.amount, me); check(o.least >= d.least) { "price moved" }; val raw = unb64(o.tx); val t = repo.sol.sponsored(raw, me, x.asset.address!!, d.amount, o.least)
                withContext(NonCancellable) { val signed = repo.withKeys(w) { k -> Solana.signSecond(raw, t, k.key(Family.SOL)) }
                    val r = Http.post("$JUP/execute", buildJsonObject { put("signedTransaction", b64(signed)); put("requestId", o.id) }); val sig = r["signature"].str
                    if (r["status"].str != "Success" || sig == null) throw WalletError.Rejected(r["error"].str?.tidy()?.take(100))
                    repo.note(w, Tx(sig, Net.SOLANA, TxKind.SWAP, x.asset, d.amount, "Jupiter", now, TxStatus.PENDING, toAsset = d.to, toAmount = o.least, local = true)); FeeJob(w.id, net, x.way, sig, now + 150_000, x.asset.id) } }
            Way.MOVE -> { val i = d.send!!; val t = repo.send(i, d.fee!!)
                // The exchange sees the money by itself; the hint only makes it quicker.
                runCatching { Http.post("$INTENTS/deposit/submit", buildJsonObject { put("txHash", t.hash); put("depositAddress", i.to) }) }
                FeeJob(w.id, net, x.way, i.to, now + 3 * 3600_000, x.asset.id) }
        }
        repo.store.update { it.copy(feeJob = job) }; return job }

    suspend fun state(repo: Repo, j: FeeJob): State = when (j.way) {
        Way.SIGN -> when (Gasless.state(j.net, j.id)) { Gasless.State.DONE -> State.DONE; Gasless.State.FAILED -> State.FAILED; else -> State.WAITING }
        Way.JUPITER -> when (repo.sol.status(j.id)) { true -> State.DONE; false -> State.FAILED; null -> if (System.currentTimeMillis() > j.until) State.FAILED else State.WAITING }
        Way.MOVE -> when (Http.get("$INTENTS/status?depositAddress=${j.id}")["status"].str) { "SUCCESS" -> State.DONE; "REFUNDED", "FAILED" -> State.FAILED
            // The transfer to the exchange itself may fail, and then nobody there will ever hear of it.
            else -> if (System.currentTimeMillis() > j.until || repo.store.now.data[j.walletId]?.activity?.any { it.other == j.id && it.status == TxStatus.FAILED } == true) State.FAILED else State.WAITING }
    }

    private class Jup(val receive: BigInteger, val least: BigInteger, val tx: String, val id: String)
    private suspend fun jupiter(x: Source, amount: BigInteger, me: String): Jup { val usd = x.usd * amount.toDouble() / x.have.toDouble()
        val r = Http.get("$JUP/order?inputMint=${x.asset.address}&outputMint=${Solana.WRAPPED}&amount=$amount&taker=$me&excludeRouters=jupiterz")
        // Jupiter pays only when the sum is worth it; otherwise it would want SOL that is not there.
        if (r["gasless"].let { it is JsonPrimitive && it.booleanOrNull == true }.not() || r["errorCode"].long == 3L) throw (when { usd < 9.9 -> Least(10); usd < 19.9 -> Least(20); else -> NoRoute() }); val tx = r["transaction"].str?.takeIf { it.isNotEmpty() } ?: throw NoRoute()
        check(r["inputMint"].str == x.asset.address && r["outputMint"].str == Solana.WRAPPED && r["inAmount"].str == amount.toString()) { "unexpected pair" }
        val tip = BigInteger.valueOf(Solana.sponsored(Solana.read(unb64(tx)), me)); val out = r["outAmount"].str!!.toBigInteger() - tip; val least = r["otherAmountThreshold"].str!!.toBigInteger() - tip
        check(least.signum() > 0 && out >= least && least >= out * BigInteger.valueOf(95) / BigInteger.valueOf(100)) { "unexpected minimum" }; return Jup(out, least, tx, r["requestId"].str!!)
    }

    private suspend fun move(repo: Repo, w: Wallet, x: Source, coin: Asset, amount: BigInteger, me: String): Deal { learn(); val a = names.value[x.asset.id] ?: throw NoRoute(); val b = names.value[coin.id] ?: throw NoRoute(); val home = w.address(coin.net)!!
        val r = try { Http.post("$INTENTS/quote", buildJsonObject {
            put("dry", false); put("swapType", "EXACT_INPUT"); put("slippageTolerance", 300); put("originAsset", a); put("depositType", "ORIGIN_CHAIN"); put("destinationAsset", b); put("amount", amount.toString())
            put("refundTo", me); put("refundType", "ORIGIN_CHAIN"); put("recipient", home); put("recipientType", "DESTINATION_CHAIN"); put("deadline", Instant.now().plusSeconds(3 * 3600).toString()) })
        } catch (e: HttpError) { if (e.code != 400) throw e; val m = Regex("minimum swap amount is \\$(\\d+)").find(e.body)?.groupValues?.get(1)?.toIntOrNull(); throw if (m != null) Least(m) else NoRoute() }
        val q = r["quote"]; val back = r["quoteRequest"]
        check(back["recipient"].str == home && back["refundTo"].str == me && back["originAsset"].str == a && back["destinationAsset"].str == b && q["amountIn"].str == amount.toString() && (q["depositMemo"].str ?: "").isEmpty()) { "unexpected terms" }
        val out = q["amountOut"].str!!.toBigInteger(); val least = q["minAmountOut"].str!!.toBigInteger(); check(least.signum() > 0 && out >= least && least >= out * BigInteger.valueOf(96) / BigInteger.valueOf(100)) { "unexpected minimum" }
        val at = checkNotNull(Addresses.normalize(x.asset.net.family, q["depositAddress"].str.orEmpty())) { "bad address" }; check(!at.equals(me, true)) { "bad address" }
        val i = SendInput(w, x.asset, at, amount, swap = coin to out); val fee = repo.quote(i).let { f -> f.firstOrNull { it.speed == Speed.NORMAL } ?: f.first() }; repo.verify(i, fee)
        return Deal(x, coin, amount, out, least, (q["timeEstimate"].long ?: 120).toInt(), null, fee, i) }
}
