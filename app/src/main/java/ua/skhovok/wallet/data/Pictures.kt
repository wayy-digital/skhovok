package ua.skhovok.wallet.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.core.*
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger

/** A collection of NFTs on the market. [floor] is the lowest price asked, in [coin]; [usd] is the same in dollars, and the changes are those of [usd] in percent. */
@Serializable data class NftSet(val id: String, val name: String, val net: Net, val contract: String, val image: String? = null, val banner: String? = null, val floor: Double, val coin: String, val usd: Double,
    val d1: Double? = null, val d7: Double? = null, val d30: Double? = null, val sales: Double? = null, val owners: Double? = null, val at: Long = 0)

/** One picture on sale. [hash] is the seller's signed offer. */
data class NftSale(val net: Net, val chain: String, val contract: String, val token: BigInteger, val hash: String, val protocol: String, val price: BigDecimal, val coin: String, val name: String, val image: String?, val rank: Int?, /** Whose it is: the name of the collection in the shop's address. */ val set: String = "", /** Brought by a person through Skhovok itself. */ val own: OwnSale? = null) {
    val id get() = "$contract:$token".lowercase()
    /** What it costs in dollars by the app's own prices. Null for a coin the app cannot value, and such an offer is not shown. */
    fun usd(s: AppState): Double? { val p = when (coin) { "USDC", "USDC.E", "USDT", "USDT0", "DAI" -> 1.0; "ETH", "WETH" -> s.prices[Net.ETHEREUM.native.priceKey]?.usd; "POL", "WPOL", "MATIC", "WMATIC" -> s.prices[Net.POLYGON.native.priceKey]?.usd; "AVAX", "WAVAX" -> s.prices[Net.AVALANCHE.native.priceKey]?.usd; else -> null }; return p?.let { it * price.toDouble() } }
}
class NftShelf(val past: List<Pair<Long, Double>>, val items: List<NftSale>, val set: NftSet? = null)
/** Somebody whose pictures can be bought, found by name. */
data class NftAuthor(val id: String, val name: String, val net: Net, val image: String?)
/** A purchase that has been tried out: what exactly will leave the wallet and what will come. */
class NftDeal(val sale: NftSale, val action: EvmAction, val at: Long = System.currentTimeMillis())

/** Collections worth watching, and buying from them. The app's own site asks OpenSea about them for everyone at once. */
class Pictures(private val dir: File? = null) {
    var base = BuildConfig.SITE
    @Serializable private data class Raw(val id: String = "", val name: String = "", val net: String = "", val contract: String = "", val image: String? = null, val banner: String? = null, val floor: Double = 0.0, val coin: String = "", val usd: Double = 0.0,
        val d1: Double? = null, val d7: Double? = null, val d30: Double? = null, val sales: Double? = null, val owners: Double? = null, val at: Long = 0)
    @Serializable private data class Answer(val list: List<Raw> = emptyList())
    private val file get() = dir?.let { File(it, "pictures2.json") }; private val lock = Mutex(); private var warm = false; private var asked = 0L
    private val _list = MutableStateFlow<List<NftSet>?>(null); val list: StateFlow<List<NftSet>?> = _list

    /** The pieces themselves, one from each author in turn. */
    private val _feed = MutableStateFlow<List<NftSale>?>(null); val feed: StateFlow<List<NftSale>?> = _feed; /** Pictures that people have brought themselves, the newest first. */ private val _own = MutableStateFlow<List<NftSale>>(emptyList()); val own: StateFlow<List<NftSale>> = _own; private val met = java.util.concurrent.ConcurrentHashMap<String, NftAuthor>()
    fun author(id: String): NftAuthor? = _list.value?.firstOrNull { it.id == id }?.let { NftAuthor(it.id, it.name, it.net, it.image) } ?: met[id]

    /** Fails only when there is nothing at all to show. */
    suspend fun update() = withContext(Dispatchers.Default) { lock.withLock {
        fun read(t: String): Boolean { val l = json.decodeFromString<Answer>(t).list.mapNotNull(::sound).distinctBy { it.id }; val f = json.parseToJsonElement(t)["items"].list.mapNotNull { sale(it, null) }.filter { it.image != null }.distinctBy { it.id }; _own.value = json.parseToJsonElement(t)["own"].list.mapNotNull(::own).distinctBy { it.id }; if (l.isEmpty() || f.isEmpty()) return false; _list.value = l; _feed.value = f; return true }
        if (!warm) { warm = true; val was = withContext(Dispatchers.IO) { runCatching { file?.takeIf { it.exists() }?.readText() }.getOrNull() }; if (_feed.value == null && was != null) runCatching { read(was) } }
        if (_feed.value != null && System.currentTimeMillis() - asked in 0..60_000) return@withLock
        try { val t = Http.text("$base/api/nft?feed=1"); if (!read(t)) throw IOException("empty"); asked = System.currentTimeMillis(); withContext(Dispatchers.IO) { runCatching { dir!!.mkdirs(); writeAtomic(file!!, t) } } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (_feed.value == null) throw e } } }

    /** The next question goes to the site even if the last one was a moment ago. */
    fun fresh() { asked = 0L }
    /** Authors by a part of the name, out of the whole catalogue. */
    suspend fun find(q: String): List<NftAuthor> = withContext(Dispatchers.Default) { Http.get("$base/api/nft?find=${java.net.URLEncoder.encode(q.trim().lowercase().take(40), "UTF-8")}")["list"].list.mapNotNull { x -> val net = CHAINS.keys.firstOrNull { it.name == x["net"].str }; val id = x["id"].str.orEmpty(); val name = plain(x["name"].str.orEmpty(), 60)
        if (net == null || id.isEmpty() || name.isBlank()) null else NftAuthor(id, name, net, pic(x["image"].str)) }.distinctBy { it.id }.onEach { met[it.id] = it } }

    /** The site is one's own, and still nothing from it is shown unchecked. */
    private fun sound(r: Raw): NftSet? { val net = CHAINS.keys.firstOrNull { it.name == r.net } ?: return null
        if (!ADDRESS.matches(r.contract) || !(r.usd > 0) || !(r.floor > 0) || !r.usd.isFinite() || !r.floor.isFinite() || r.id.isEmpty()) return null
        return NftSet(r.id, plain(r.name, 60).ifBlank { return null }, net, r.contract, pic(r.image), pic(r.banner), r.floor, r.coin.take(8), r.usd, r.d1, r.d7, r.d30, r.sales, r.owners, r.at) }

    /** What of the collection is on sale now, the cheapest first. */
    suspend fun shelf(id: String): NftShelf = withContext(Dispatchers.Default) { if (id.startsWith("own-")) { update(); return@withContext NftShelf(emptyList(), _own.value.filter { it.set == id }) }; val r = Http.get("$base/api/nft?set=${java.net.URLEncoder.encode(id, "UTF-8")}")
        NftShelf(r["month"].list.mapNotNull { x -> val t = x[0].dbl?.toLong(); val p = x[1].dbl; if (t != null && p != null && p > 0) t to p else null }, r["items"].list.mapNotNull { sale(it, id) }, r["set"]?.takeIf { it is JsonObject }?.let { runCatching { json.decodeFromJsonElement<Raw>(it) }.getOrNull()?.let(::sound) }) }
    private fun own(x: JsonElement): NftSale? { val net = Atelier.nets.firstOrNull { it.name == x["net"].str } ?: return null; val c = x["contract"].str.orEmpty(); val me = x["me"].str.orEmpty(); val id = x["id"].str.orEmpty(); val cents = x["cents"].long ?: return null; val uri = x["uri"].str.orEmpty(); val who = plain(x["who"].str.orEmpty(), 24); val set = x["set"].str.orEmpty()
        if (!ADDRESS.matches(c) || !ADDRESS.matches(me) || !Regex("[0-9a-f-]{36}").matches(id) || cents !in 10..10_000_000 || !uri.startsWith("ar://") || !Regex("own-[0-9a-f]{12}").matches(set) || who.isBlank()) return null
        val offers = x["offers"].list.mapNotNull { o -> Offer(o["coin"].str.orEmpty(), o["start"].long ?: return@mapNotNull null, o["end"].long ?: return@mapNotNull null, o["salt"].str?.takeIf { it.toBigIntegerOrNull() != null } ?: return@mapNotNull null, o["counter"].str?.takeIf { it.toBigIntegerOrNull() != null } ?: return@mapNotNull null, o["sig"].str?.takeIf { Regex("0x[0-9a-fA-F]{130}").matches(it) } ?: return@mapNotNull null, o["cut"].long?.toInt() ?: 0).takeIf { Atelier.coin(net, it.coin) != null && (it.cut == 0 || it.cut == Cut.PICTURE) } }; if (offers.isEmpty()) return null
        val image = "$base/api/nft?pic=$id"; met[set] = NftAuthor(set, who, net, image); return NftSale(net, CHAINS.getValue(net), c, x["token"].str?.toBigIntegerOrNull() ?: return null, "", Atelier.SEAPORT, BigDecimal(BigInteger.valueOf(cents), 2), offers[0].coin, plain(x["name"].str.orEmpty(), 40), image, null, set, OwnSale(id, me, uri, offers)) }
    private fun sale(x: JsonElement?, set: String?): NftSale? { val net = CHAINS.entries.firstOrNull { it.value == x["chain"].str }?.key ?: return null; val c = x["contract"].str.orEmpty(); val p = x["protocol"].str.orEmpty(); val h = x["hash"].str.orEmpty(); val d = x["decimals"].dbl?.toInt() ?: return null
        if (!ADDRESS.matches(c) || !ADDRESS.matches(p) || !HASH.matches(h) || d !in 0..30) return null
        return NftSale(net, CHAINS.getValue(net), c, x["token"].str?.toBigIntegerOrNull() ?: return null, h, p, BigDecimal(x["price"].str?.toBigIntegerOrNull()?.takeIf { it.signum() > 0 } ?: return null, d), x["coin"].str.orEmpty(), plain(x["name"].str.orEmpty(), 80), pic(x["image"].str), x["rank"].dbl?.toInt(), set ?: x["set"].str.orEmpty()) }

    /** Coins in the wallet that [sale] could be paid with, the network's own first. */
    fun payable(s: AppState, w: Wallet, sale: NftSale): List<Asset> { val usd = sale.usd(s) ?: return emptyList(); if (!w.canSign) return emptyList()
        if (sale.own != null) return sale.own.offers.mapNotNull { Atelier.coin(sale.net, it.coin) }.filter { a -> a.amount(s.free(w, a)) >= sale.price }
        return (listOf(sale.net.native) + Payer.coins.filter { it.net == sale.net }).filter { a -> val p = s.prices[a.priceKey]?.usd ?: if (a.isNative) return@filter false else 1.0; a.amount(s.free(w, a)).toDouble() * p >= usd * (if (a.isNative) 1.0 else 1.005) } }

    /**
     * Asks for the purchase and tries it out on a node, which is not the one who has made it up. It goes on only if exactly this picture comes,
     * nothing leaves but the coin that was chosen, and not noticeably more of it than the price.
     */
    suspend fun deal(repo: Repo, w: Wallet, sale: NftSale, pay: Asset): NftDeal = withContext(Dispatchers.Default) {
        if (sale.own != null) { val a = Atelier.buying(repo, w, sale, pay); if (a.amount > repo.store.now.free(w, pay)) throw WalletError.NotEnough(); try { repo.rehearsal(a, w.address(sale.net)!!) } catch (e: IllegalStateException) { throw WalletError.Unclear() } catch (e: WalletError.Reverted) { throw WalletError.Sold() }; return@withContext NftDeal(sale, a) }
        val me = w.address(sale.net)!!; val s = repo.store.now; val usd = sale.usd(s) ?: throw WalletError.Unclear()
        val r = Http.post("$base/api/nft", buildJsonObject { put("chain", sale.chain); put("hash", sale.hash); put("protocol", sale.protocol); put("me", me); put("coin", pay.address ?: ZERO) })
        when (r["error"].str) { null -> {}; "funds" -> throw WalletError.NotEnough(); "refused" -> throw WalletError.Unwelcome(); "gone" -> throw WalletError.Sold(); else -> throw IOException("no answer") }
        val steps = r["steps"].list; val last = steps.lastOrNull() ?: throw WalletError.Sold(); val to = last["to"].str.orEmpty(); val value = last["value"].str.orEmpty().let { if (it.startsWith("0x")) it.hexToBig() else it.toBigIntegerOrNull() ?: BigInteger.ZERO }; val data = last["data"].str.orEmpty().unhex()
        // Permissions come before the purchase, on the chosen coin alone and for the one who carries the purchase out.
        val allow = steps.dropLast(1).map { x -> (Abi.describe(x["data"].str.orEmpty().unhex()) as? Abi.Call.Approve)?.takeIf { a -> !pay.isNative && x["to"].str.equals(pay.address, true) && a.token == null && a.spender.equals(to, true) } ?: throw WalletError.Unclear() }.maxOfOrNull { it.amount }
        if (!ADDRESS.matches(to) || data.size < 4 || Abi.describe(data).let { it !is Abi.Call.Other && it != null } || !pay.isNative && value.signum() != 0) throw WalletError.Unclear()
        val price = s.prices[pay.priceKey]?.usd ?: if (pay.isNative) throw WalletError.Unclear() else 1.0; val most = pay.raw(BigDecimal((usd * 1.08 + .5) / price).setScale(pay.decimals, java.math.RoundingMode.UP)); val sum = if (pay.isNative) value else allow ?: throw WalletError.Unclear()
        if (sum.signum() <= 0 || sum > most) throw WalletError.Unclear(); if (sum > s.free(w, pay)) throw WalletError.NotEnough()
        val a = EvmAction(w, EvmCall(sale.net, to, value, data), TxKind.BUY, pay, sum, note = sale.name, approve = if (pay.isNative) null else sum, promise = Promise(null, true), piece = sale.id)
        try { repo.rehearsal(a, me) } catch (e: IllegalStateException) { throw WalletError.Unclear() }; NftDeal(sale, a)
    }

    companion object {
        /** What OpenSea calls the networks. */
        val CHAINS = mapOf(Net.ETHEREUM to "ethereum", Net.POLYGON to "polygon", Net.BASE to "base", Net.ARBITRUM to "arbitrum", Net.OPTIMISM to "optimism", Net.AVALANCHE to "avalanche")
        private const val ZERO = "0x0000000000000000000000000000000000000000"; private val ADDRESS = Regex("0x[0-9a-fA-F]{40}"); private val HASH = Regex("0x[0-9a-fA-F]{64}")
        private fun plain(t: String, max: Int) = t.filter { !it.isISOControl() && it !in '\u200b'..'\u200f' && it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069' }.trim().take(max)
        private fun pic(u: String?) = u?.takeIf { runCatching { java.net.URI(it) }.getOrNull()?.let { x -> x.scheme == "https" && (x.host == "seadn.io" || x.host?.endsWith(".seadn.io") == true || x.host?.endsWith("openseauserdata.com") == true) } == true }
    }
}
