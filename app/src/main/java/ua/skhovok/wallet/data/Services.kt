package ua.skhovok.wallet.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.io.File
import java.math.BigInteger
import java.net.URLEncoder

internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

@kotlinx.serialization.Serializable
data class Coin(
    val id: String, val symbol: String, val name: String, val image: String?, val usd: Double, val change24: Double?, val change7: Double?,
    val rank: Int?, val cap: Double?, val volume: Double?, val high: Double?, val low: Double?, val spark: List<Float>, val supply: Double? = null, val ath: Double? = null,
)

enum class Span(val days: Int, val points: Int, val period: String) { DAY(1, 48, "30m"), WEEK(7, 84, "2h"), MONTH(30, 90, "8h"), YEAR(365, 122, "3d"), ALL(1825, 122, "15d") }

/** What the market tab shows: the largest coins, and [more] that this user follows or has opened. */
@kotlinx.serialization.Serializable
data class Board(val at: Long, val top: List<Coin>, val more: List<Coin> = emptyList()) {
    fun find(id: String) = top.firstOrNull { it.id == id } ?: more.firstOrNull { it.id == id }
}

/** Prices come from DefiLlama, the market list from CoinGecko, currency rates from ExchangeRate-API. */
class MarketApi(private val dir: File? = null) {
    private val gate = Throttle(1500); private val lock = Mutex()
    private val file get() = dir?.let { File(it, "market.json") }
    private val _board = kotlinx.coroutines.flow.MutableStateFlow<Board?>(null); private val warmed = Mutex(); @Volatile private var warm = dir == null
    /** Reads what was known last time. It is long enough to hold the screen up, so it is done aside. */
    suspend fun warm() { if (!warm) warmed.withLock { if (!warm) { val b = withContext(Dispatchers.IO) { runCatching { file?.takeIf { it.exists() }?.let { json.decodeFromString<Board>(it.readText()) } }.getOrNull() }; _board.compareAndSet(null, b); warm = true } } }
    /** The last known market, kept on disk too, so that the tab is never empty while a new one is on its way. */
    val board: kotlinx.coroutines.flow.StateFlow<Board?> = _board

    /** Brings the board up to date, together with the coins in [ids]. Fails only when there is nothing at all to show. */
    suspend fun update(ids: Collection<String>) = withContext(Dispatchers.Default) { warm(); lock.withLock { refresh(ids) } }
    private suspend fun refresh(ids: Collection<String>) {
        val old = _board.value
        try {
            val top = if (old != null && old.top.isNotEmpty() && old.top[0].rank != null && System.currentTimeMillis() - old.at < 60_000) old.top else coins("order=market_cap_desc&per_page=100&page=1")
            val rest = ids.filter { id -> top.none { it.id == id } }.take(50)
            val more = if (rest.isEmpty()) emptyList() else runCatching { coins("per_page=100&ids=${enc(rest.joinToString(","))}") }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(emptyList())
            put(Board(if (top === old?.top) old.at else System.currentTimeMillis(), top, (more + old?.more.orEmpty()).distinctBy { it.id }.take(120)))
        } catch (e: java.io.IOException) {
            // CoinGecko turns anonymous users away now and then. The coins this app knows are priced by another service as well.
            if (old != null && System.currentTimeMillis() - old.at < 600_000) return
            val fresh = basic(); if (fresh.isEmpty()) { if (old == null) throw e else return }
            fun Coin.now() = fresh.firstOrNull { it.id == id }?.let { copy(usd = it.usd, change24 = it.change24) }
            put(if (old == null) Board(System.currentTimeMillis(), fresh) else Board(old.at, old.top.map { it.now() ?: it }, old.more.map { it.now() ?: it }))
        }
    }
    /** One coin for its own page: what is known already comes from [board], this only makes it fresh. */
    suspend fun one(id: String): Unit = withContext(Dispatchers.Default) { warm(); fresh(id) }
    private suspend fun fresh(id: String) {
        val c = try { coins("per_page=1&ids=${enc(id)}").first() } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; if (_board.value?.find(id) != null) return; basic().firstOrNull { it.id == id } ?: throw e }
        val b = _board.value ?: Board(0, emptyList()); put(if (b.top.any { it.id == id }) b.copy(top = b.top.map { if (it.id == id) c else it }) else b.copy(more = (listOf(c) + b.more).distinctBy { it.id }.take(120)))
    }
    private suspend fun put(x: Board) { val top = x.top.distinctBy { it.id }; val b = x.copy(top = top, more = x.more.distinctBy { it.id }); _board.value = b; kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { dir!!.mkdirs(); writeAtomic(file!!, json.encodeToString(b)) } } }
    internal suspend fun basic(): List<Coin> {
        val known = (Net.entries.map { it.native } + Catalog.tokens).filter { it.cgId != null }.distinctBy { it.cgId }
        val p = runCatching { prices(known.map { "coingecko:${it.cgId}" }) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(emptyMap())
        return known.mapNotNull { a -> p["coingecko:${a.cgId}"]?.let { Coin(a.cgId!!, a.symbol, a.name, a.logo, it.usd, it.change, null, null, null, null, null, null, emptyList()) } }
    }

    /** What one unit of [a] cost in dollars at the moment [ms]; null when nobody recorded it. */
    suspend fun then(a: Asset, ms: Long): Double? = a.priceKey?.let { k -> Http.get("https://coins.llama.fi/prices/historical/${ms / 1000}/${enc(k)}?searchWidth=4h")["coins"][k]["price"].dbl }

    suspend fun prices(keys: Collection<String>): Map<String, Price> = withContext(Dispatchers.Default) {
        keys.distinct().chunked(60).map { part ->
            async {
                val k = enc(part.joinToString(","))
                val ch = async { runCatching { Http.get("https://coins.llama.fi/percentage/$k?period=1d")["coins"] }.getOrNull() }
                val p = Http.get("https://coins.llama.fi/prices/current/$k")["coins"] as JsonObject; val c = ch.await()
                p.mapNotNull { (id, v) -> v["price"].dbl?.let { id to Price(it, c[id].dbl) } }
            }
        }.awaitAll().flatten().toMap()
    }

    @Volatile private var rates: Pair<Long, Map<String, Double>>? = null
    /** Money rates change once a day at their source, so they are asked for once an hour. */
    suspend fun rates(): Map<String, Double> { rates?.let { (at, r) -> if (System.currentTimeMillis() - at in 0..3_600_000) return r }
        return (Http.get("https://open.er-api.com/v6/latest/USD")["rates"] as JsonObject).mapNotNull { (k, v) -> v.dbl?.let { k to it } }.toMap().also { rates = System.currentTimeMillis() to it } }

    private suspend fun coins(q: String) = gate.run { Http.get("https://api.coingecko.com/api/v3/coins/markets?vs_currency=usd&sparkline=true&price_change_percentage=24h,7d&$q") }.list.map { c ->
        Coin(c["id"].str!!, c["symbol"].str!!.uppercase(), c["name"].str!!, c["image"].str?.substringBefore('?'), c["current_price"].dbl ?: 0.0, c["price_change_percentage_24h_in_currency"].dbl, c["price_change_percentage_7d_in_currency"].dbl,
            c["market_cap_rank"].long?.toInt(), c["market_cap"].dbl, c["total_volume"].dbl, c["high_24h"].dbl, c["low_24h"].dbl, c["sparkline_in_7d"]["price"].list.mapNotNull { it.dbl?.toFloat() }.let { l -> if (l.size > 60) l.filterIndexed { i, _ -> i % 4 == 0 } else l }, c["circulating_supply"].dbl, c["ath"].dbl)
    }
    /** Where the coin lives: the network's name at CoinGecko and the contract there. */
    suspend fun contracts(id: String): Map<String, String> = (gate.run { Http.get("https://api.coingecko.com/api/v3/coins/${enc(id)}?localization=false&tickers=false&market_data=false&community_data=false&developer_data=false") }["platforms"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> v.str?.takeIf { it.isNotBlank() }?.let { k to it } }.toMap()
    suspend fun search(q: String): List<Coin> = withContext(Dispatchers.Default) { look(q) }
    private suspend fun look(q: String): List<Coin> {
        val ids = gate.run { Http.get("https://api.coingecko.com/api/v3/search?query=${enc(q)}") }["coins"].list.take(25).mapNotNull { it["id"].str }
        if (ids.isEmpty()) return emptyList(); val b = _board.value; val have = ids.mapNotNull { b?.find(it) }
        val got = if (have.size == ids.size) have else coins("per_page=100&ids=${enc(ids.joinToString(","))}")
        if (b != null && got !== have) _board.value = b.copy(more = (got.filter { g -> b.top.none { it.id == g.id } } + b.more).distinctBy { it.id }.take(120))
        return got.sortedBy { it.rank ?: Int.MAX_VALUE }
    }

    private val charts = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Pair<Long, Double>>>>(); private val lines get() = dir?.let { File(it, "charts") }
    private fun place(key: String, span: Span) = "${key.map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")}-${span.name}"
    /** A line as it was last seen, whatever its age: better at once and a little old than an empty place. */
    suspend fun lastChart(key: String, span: Span): List<Pair<Long, Double>>? = held(key, span)?.second
    private suspend fun held(key: String, span: Span): Pair<Long, List<Pair<Long, Double>>>? { val k = place(key, span); charts[k]?.let { return it }
        return withContext(Dispatchers.IO) { runCatching { val f = File(lines!!, k); f.lastModified() to f.readLines().map { l -> l.substringBefore(' ').toLong() to l.substringAfter(' ').toDouble() } }.getOrNull() }?.takeIf { it.second.size > 1 }?.also { charts[k] = it } }
    /** Asks for a line, unless the one at hand is still good: a day's line for five minutes, longer ones for longer. */
    suspend fun chart(key: String, span: Span): List<Pair<Long, Double>> { val now = System.currentTimeMillis()
        held(key, span)?.let { (at, l) -> if (now - at in 0..when (span) { Span.DAY -> 300_000L; Span.WEEK -> 1_800_000L; else -> 6 * 3_600_000L }) return l }
        return load(key, span).also { l -> if (l.size > 1) { charts[place(key, span)] = now to l; withContext(Dispatchers.IO) { runCatching { val d = lines!!; d.mkdirs(); d.listFiles()?.takeIf { it.size > 300 }?.sortedBy { it.lastModified() }?.take(100)?.forEach { it.delete() }; writeAtomic(File(d, place(key, span)), l.joinToString("\n") { "${it.first} ${it.second}" }) } } } } }
    private suspend fun load(key: String, span: Span): List<Pair<Long, Double>> =
        ((Http.get("https://coins.llama.fi/chart/${enc(key)}?span=${span.points}&period=${span.period}&searchWidth=${if (span == Span.DAY) "1200" else "12h"}")["coins"] as? JsonObject)?.values?.firstOrNull())["prices"].list
            .mapNotNull { p -> p["price"].dbl?.let { (p["timestamp"].long ?: 0) * 1000 to it } }
}

data class ListedToken(val asset: Asset, val usd: Double?)

/** LI.FI's checked token lists; they feed token search, the exchange screen and spam detection. */
class TokenLists(private val dir: File) {
    private val mem = java.util.concurrent.ConcurrentHashMap<Net, List<ListedToken>>(); private val lock = Net.entries.associateWith { Mutex() }
    @kotlinx.serialization.Serializable private class Short(val a: String, val s: String, val n: String, val d: Int, val l: String? = null, val p: Double? = null)

    suspend fun of(net: Net): List<ListedToken> {
        if (net.family != Family.EVM || net.test) return Catalog.tokens.filter { it.net == net }.map { ListedToken(it, null) }
        mem[net]?.let { return it }
        // The answer is megabytes long, and most of it is of no use here. What is kept on the phone is short and quick to read.
        return withContext(Dispatchers.IO) { lock.getValue(net).withLock { mem[net]?.let { return@withLock it }
            val f = File(dir, "list-${net.name}.json"); File(dir, "tokens-${net.name}.json").delete()
            fun kept() = runCatching { json.decodeFromString<List<Short>>(f.readText()).map { t -> if (t.a == ZERO) ListedToken(net.native, t.p) else Asset(net, t.a, t.s, t.n, t.d, t.l).let { ListedToken(Catalog.byId[it.id] ?: it, t.p) } } }.getOrNull()?.takeIf { it.isNotEmpty() }
            val fresh = if (System.currentTimeMillis() - f.lastModified() in 0..24 * 3600_000L) kept() else null
            (fresh ?: try { parse(net, Http.get("https://li.quest/v1/tokens?chains=${net.chainId}")).also { l -> if (l.isNotEmpty()) runCatching { dir.mkdirs(); writeAtomic(f, json.encodeToString(l.map { Short(it.asset.address ?: ZERO, it.asset.symbol, it.asset.name, it.asset.decimals, it.asset.logo, it.usd) })) } } } catch (e: java.io.IOException) { kept() ?: throw e }).also { mem[net] = it }
        } }
    }

    private fun parse(net: Net, all: JsonElement): List<ListedToken> = all["tokens"][net.chainId.toString()].list.mapNotNull { t ->
        if (t["verificationStatus"].str != "verified") return@mapNotNull null
        val addr = t["address"].str ?: return@mapNotNull null; val d = t["decimals"].long?.toInt() ?: return@mapNotNull null
        if (addr == ZERO) return@mapNotNull ListedToken(net.native, t["priceUSD"].dbl)
        val a = Asset(net, addr, t["symbol"].str.orEmpty().tidy().take(20), t["name"].str.orEmpty().tidy().take(50), d, t["logoURI"].str)
        ListedToken(Catalog.byId[a.id] ?: a, t["priceUSD"].dbl)
    }
    fun cached(net: Net): List<ListedToken>? = mem[net]

    companion object { const val ZERO = "0x0000000000000000000000000000000000000000" }
}

data class SwapQuote(
    val from: Asset, val to: Asset, val amount: BigInteger, val receive: BigInteger, val minimum: BigInteger, val provider: String, val seconds: Int,
    val feesUsd: Double, val call: EvmCall, val fromUsd: Double?, val toUsd: Double?, val slippage: Double, val promise: Promise, /** Skhovok's own share, already out of the amount. */ val ours: BigInteger = BigInteger.ZERO, val at: Long = System.currentTimeMillis(),
) {
    /** Paid in the network's coin on top of the amount: some bridges ask for it. */
    val extra: BigInteger get() = if (from.isNative) call.value - amount else call.value
    /** Value lost between what is given and what is received, in percent. Counted by the app's own prices where it has them: the exchange's server would not tell on itself. */
    val claimed: Double? get() = if (fromUsd != null && toUsd != null && fromUsd > 0) (1 - toUsd / fromUsd) * 100 else null
    fun loss(s: AppState): Double? { val a = s.price(from)?.let { it * from.amount(amount).toDouble() }; val b = s.price(to)?.let { it * to.amount(receive).toDouble() }
        val (x, y) = if (a != null && b != null) a to b else fromUsd to toUsd; return if (x != null && y != null && x > 0) (1 - y / x) * 100 else null }
}

class NoRoute : java.io.IOException()

object SwapApi {
    suspend fun quote(from: Asset, to: Asset, amount: BigInteger, owner: String, slippage: Double): SwapQuote {
        val zero = TokenLists.ZERO
        val ask = "https://li.quest/v1/quote?fromChain=${from.net.chainId}&toChain=${to.net.chainId}&fromToken=${from.address ?: zero}&toToken=${to.address ?: zero}&fromAmount=$amount&fromAddress=$owner&toAddress=$owner&slippage=${slippage / 100}"
        val share = "&distributionFees%5B0%5D%5Breceiver%5D=${Cut.to}&distributionFees%5B0%5D%5Bpercentage%5D=${Cut.SWAP / 10_000.0}"
        val r = try {
            // A way that cannot give Skhovok its share is still a way: a person must not be left without a swap because of it.
            try { Http.get(ask + share) } catch (e: HttpError) { if (e.code in setOf(400, 403, 404, 422)) Http.get(ask) else throw e }
        } catch (e: HttpError) { if (e.code == 404 || e.code == 422) throw NoRoute() else throw e }
        return withContext(Dispatchers.Default) { read(r, from, to, amount, owner, slippage) }
    }

    /** Turns the answer into a quote, or refuses it. */
    internal fun read(r: JsonElement, from: Asset, to: Asset, amount: BigInteger, owner: String, slippage: Double): SwapQuote {
        val t = r["transactionRequest"] ?: throw NoRoute(); val e = r["estimate"]
        val target = t["to"].str.orEmpty(); val value = (t["value"].str ?: "0x0").hexToBig()
        // The quote comes from a server, so what will be signed is checked here and never trusted blindly.
        check(target.equals(Catalog.LIFI_ROUTER, true) && (from.isNative || e["approvalAddress"].str.equals(Catalog.LIFI_ROUTER, true))) { "unexpected contract" }
        check(t["chainId"].long == from.net.chainId && t["from"].str.equals(owner, true) && r["action"]["toAddress"].str.equals(owner, true)) { "unexpected route" }
        check(r["action"]["fromAmount"].str == amount.toString() && (!from.isNative || value >= amount)) { "unexpected amount" }
        // Whatever goes beyond the amount has to be a named fee, and a small one: otherwise the whole balance could leave as "value".
        val extra = if (from.isNative) value - amount else value
        val named = e["feeCosts"].list.filter { it["included"].str == "false" && it["token"]["address"].str == TokenLists.ZERO && it["token"]["chainId"].long == from.net.chainId }.sumOf { it["amount"].str?.toBigIntegerOrNull() ?: BigInteger.ZERO }
        check(extra.signum() == 0 || extra <= named && e["feeCosts"].list.filter { it["included"].str == "false" }.sumOf { it["amountUSD"].dbl ?: 1e9 } <= 15) { "unexpected fee" }
        val parts = e["feeCosts"].list.filter { it["name"].str == "Distributions" }; val ours = parts.sumOf { it["amount"].str?.toBigIntegerOrNull() ?: BigInteger.ZERO }
        check(ours <= Cut.of(amount, Cut.SWAP) && parts.all { p -> p["feeSplit"]["recipients"].list.let { l -> l.isNotEmpty() && l.all { it["walletAddress"].str.equals(Cut.to, true) } } }) { "unexpected share" }
        val data = t["data"].str!!.unhex(); val least = e["toAmountMin"].str!!.toBigInteger(); val receive = e["toAmount"].str!!.toBigInteger()
        // The person sees "receive" and "at least" side by side; they cannot be further apart than the limit he chose.
        check(least.signum() > 0 && receive >= least && least.toBigDecimal() >= receive.toBigDecimal() * java.math.BigDecimal(1 - slippage / 100 - .002)) { "unexpected minimum" }
        val sure = inside(data, from, to, owner, least)
        return SwapQuote(from, to, amount, receive, least, r["toolDetails"]["name"].str?.tidy()?.take(40) ?: "LI.FI", e["executionDuration"].long?.toInt() ?: 0,
            e["feeCosts"].list.sumOf { it["amountUSD"].dbl ?: 0.0 }, EvmCall(from.net, Catalog.LIFI_ROUTER, value, data), e["fromAmountUSD"].dbl, e["toAmountUSD"].dbl, slippage, Promise(least.takeIf { from.net == to.net }, !sure), ours)
    }

    /** The router's own exchange functions; in all of them the fourth word is the recipient and the fifth the least amount. */
    private val SWAPS = listOf("(bytes32,string,string,address,uint256,(address,address,address,address,uint256,bytes,bool)[])" to listOf("swapTokensGeneric", "swapTokensMultipleV3ERC20ToERC20", "swapTokensMultipleV3ERC20ToNative", "swapTokensMultipleV3NativeToERC20"),
        "(bytes32,string,string,address,uint256,(address,address,address,address,uint256,bytes,bool))" to listOf("swapTokensSingleV3ERC20ToERC20", "swapTokensSingleV3ERC20ToNative", "swapTokensSingleV3NativeToERC20")).flatMap { (a, l) -> l.map { keccak256((it + a).toByteArray()).copyOf(4).hex() } }.toSet()

    /**
     * Looks inside the call itself: whom the coins go to, how much at least, and to which network. A wrong answer stops everything.
     * False means that the call is of a kind not known here, and then only a rehearsal may let it through.
     */
    internal fun inside(data: ByteArray, from: Asset, to: Asset, owner: String, least: BigInteger): Boolean {
        fun word(at: Int): ByteArray { check(at >= 0 && 4 + 32 * at + 32 <= data.size) { "short call" }; return data.copyOfRange(4 + 32 * at, 36 + 32 * at) }
        fun num(at: Int) = BigInteger(1, word(at))
        fun mine(at: Int) = word(at).contentEquals(Abi.word(owner))
        if (from.net == to.net) { if (data.copyOf(4).hex() !in SWAPS) return false; check(mine(3)) { "another recipient" }; check(num(4) >= least) { "a lower minimum" }; return true }
        // Every bridge function starts with the same record: id, bridge, integrator, referrer, token, recipient, amount, network…
        val o = num(0).let { if (it.mod(BigInteger.valueOf(32)).signum() != 0 || it > BigInteger.valueOf(4096)) return false; it.toInt() / 32 }
        check(mine(o + 5)) { "another recipient" }; check(num(o + 7) == BigInteger.valueOf(to.net.chainId)) { "another network" }; return true
    }
}

data class EarnOffer(val id: String, val asset: Asset, val apy: Double, val kind: Kind, val receipt: Asset, val pool: String) { enum class Kind { LIDO, AAVE } }

class EarnApi(private val evm: EvmChain) {
    suspend fun offers(nets: List<Net>): List<EarnOffer> = coroutineScope {
        val lido = if (Net.ETHEREUM in nets) async {
            runCatching {
                val apr = Http.get("https://eth-api.lido.fi/v1/protocol/steth/apr/sma")["data"].let { d -> d["smaApr"].dbl ?: d["aprs"].list.mapNotNull { it["apr"].dbl }.sorted().let { it[it.size / 2] } }
                listOf(EarnOffer("lido", Net.ETHEREUM.native, apr, EarnOffer.Kind.LIDO, Catalog.byId.getValue("ETHEREUM:${Catalog.LIDO.lowercase()}"), Catalog.LIDO))
            }.getOrDefault(emptyList())
        } else null
        val aave = Catalog.aavePools.filterKeys { it in nets }.map { (net, pool) ->
            async {
                runCatching {
                    val coins = Catalog.tokens.filter { it.net == net && (it.symbol == "USDT" || it.symbol == "USDC") }
                    evm.many(net, coins.map { pool to Abi.aaveReserve(it.address!!) }).zip(coins) { r, a ->
                        if (r == null || r.size < 32 * 9) null else {
                            // ReserveData: word 2 is the supply rate in ray (1e27), word 8 is the interest-bearing token.
                            val rate = BigInteger(1, r.copyOfRange(64, 96)).toBigDecimal().movePointLeft(27).toDouble()
                            val token = Addresses.checksum(r.copyOfRange(32 * 8 + 12, 32 * 9))
                            EarnOffer("aave-${a.id}", a, (Math.exp(rate) - 1) * 100, EarnOffer.Kind.AAVE, a.copy(address = token, symbol = "a" + a.symbol, name = "Aave " + a.symbol), pool)
                        }
                    }.filterNotNull()
                }.getOrDefault(emptyList())
            }
        }
        (lido?.await().orEmpty() + aave.awaitAll().flatten()).sortedByDescending { it.apy }
    }

    suspend fun positions(offers: List<EarnOffer>, owner: String): Map<String, BigInteger> = coroutineScope {
        offers.groupBy { it.asset.net }.map { (net, l) -> async { runCatching { evm.many(net, l.map { it.receipt.address!! to Abi.balanceOf(owner) }).zip(l) { r, o -> o.id to Abi.uint(r) } }.getOrDefault(emptyList()) } }.awaitAll().flatten().toMap()
    }

    fun deposit(o: EarnOffer, amount: BigInteger, owner: String) = when (o.kind) {
        EarnOffer.Kind.LIDO -> EvmCall(o.asset.net, o.pool, amount, Abi.lidoSubmit())
        EarnOffer.Kind.AAVE -> EvmCall(o.asset.net, o.pool, BigInteger.ZERO, Abi.aaveSupply(o.asset.address!!, amount, owner))
    }
    fun withdraw(o: EarnOffer, amount: BigInteger, owner: String) = EvmCall(o.asset.net, o.pool, BigInteger.ZERO, Abi.aaveWithdraw(o.asset.address!!, amount, owner))
}

object NftApi {
    private fun web(u: String?): String? = when {
        u == null -> null
        u.startsWith("ipfs://ipfs/") -> "https://ipfs.io/ipfs/" + u.removePrefix("ipfs://ipfs/")
        u.startsWith("ipfs://") -> "https://ipfs.io/ipfs/" + u.removePrefix("ipfs://")
        u.startsWith("ar://") -> "https://turbo-gateway.com/" + u.removePrefix("ar://")
        u.startsWith("https://") || u.startsWith("data:") -> u
        else -> null
    }
    suspend fun details(n: Nft): Nft = runCatching {
        val u = web(n.uri) ?: return n
        val j = when {
            u.startsWith("data:application/json;base64,") -> json.parseToJsonElement(String(unb64(u.substringAfter(','))))
            u.startsWith("data:application/json") -> json.parseToJsonElement(java.net.URLDecoder.decode(u.substringAfter(',').replace("+", "%2B"), "UTF-8"))
            else -> Http.get(u, 1L shl 20)
        }
        n.copy(name = j["name"].str?.tidy()?.take(80), image = web(j["image"].str ?: j["image_url"].str), about = j["description"].str?.take(600))
    }.getOrDefault(n)
}

/** Funds, wrapped and pegged coins fill half of the top hundred and never move; they stay findable by name. */
val Coin.dull: Boolean get() = id !in setOf("tether", "usd-coin") && (Regex("fund|wrapped|staked|bridged|heloc|t-bill|treasur", RegexOption.IGNORE_CASE).containsMatchIn(name) ||
    (usd in 0.9..1.25 && kotlin.math.abs(change24 ?: 0.0) < 0.6 && kotlin.math.abs(change7 ?: 0.0) < 1.2))
