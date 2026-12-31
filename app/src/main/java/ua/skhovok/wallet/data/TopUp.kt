package ua.skhovok.wallet.data

import kotlinx.coroutines.async

/**
 * Buying and selling for a card through Mercuryo. Skhovok only opens Mercuryo's page: the payment, the identity check and
 * the delivery are Mercuryo's own. Without a partner contract the page takes neither a coin nor an address from a link and
 * always opens with bitcoin, so the app says which coin to choose there and copies the address.
 *
 * A coin has one network here, because the site lists USDT on eight of them and picking a wrong one is how patience gets
 * lost. Ether is the exception: USDC lives on Base, and there it cannot be sent without ether on Base.
 */
object Mercuryo {
    const val PAGE = "https://exchange.mercuryo.io/"

    /** [mark] is the network badge next to the coin on Mercuryo's list, or null when there is only one entry for it. [more]: not among the first ones shown. */
    class Coin(val asset: Asset, val mark: String?, val more: Boolean = false, val sells: Boolean = true, /** Its name there, when it is not ours. */ val code: String = asset.symbol) { val preset get() = asset == Net.BITCOIN.native }

    private fun token(net: Net, symbol: String) = Catalog.tokens.first { it.net == net && it.symbol == symbol }

    val coins: List<Coin> by lazy { listOf(
        Coin(Net.BITCOIN.native, null), Coin(token(Net.TRON, "USDT"), "TRC-20"), Coin(Net.ETHEREUM.native, "ETHEREUM"),
        Coin(Net.SOLANA.native, null), Coin(token(Net.BASE, "USDC"), "BASE"), Coin(Net.BASE.native, "BASE"),
        Coin(Net.TRON.native, null), Coin(Net.BNB.native, null), Coin(Net.LITECOIN.native, null), Coin(Net.DOGECOIN.native, null), Coin(Net.TON.native, "TON", sells = false, code = "TON"), Coin(Net.POLYGON.native, null), Coin(Net.AVALANCHE.native, null, true),
        Coin(token(Net.ETHEREUM, "LINK"), "ERC-20", true), Coin(token(Net.ETHEREUM, "SHIB"), "ERC-20", true), Coin(token(Net.ETHEREUM, "PEPE"), "ETHEREUM", true), Coin(token(Net.ETHEREUM, "UNI"), "ERC-20", true),
        Coin(token(Net.ARBITRUM, "ARB"), "ARBITRUM", true), Coin(token(Net.BNB, "CAKE"), "BINANCESMARTCHAIN", true),
        Coin(token(Net.SOLANA, "RENDER"), "SOLANA", true, false), Coin(token(Net.SOLANA, "JUP"), "SOLANA", true, false), Coin(token(Net.SOLANA, "TRUMP"), "SOLANA", true, false), Coin(token(Net.SOLANA, "PENGU"), "SOLANA", true, false),
        Coin(token(Net.ETHEREUM, "CRV"), "ERC-20", true), Coin(token(Net.ETHEREUM, "MANA"), "ERC-20", true), Coin(token(Net.ETHEREUM, "SAND"), "ERC-20", true), Coin(token(Net.ETHEREUM, "BAT"), "ERC-20", true), Coin(token(Net.ETHEREUM, "GMT"), "ETHEREUM", true),
    ) }

    /** What Mercuryo has switched off for now: ids of coins that cannot be bought, and of those that cannot be sold. */
    class Off(val buy: Set<String>, val sell: Set<String>)
    val off = kotlinx.coroutines.flow.MutableStateFlow(Off(emptySet(), emptySet()))
    private val codes = mapOf(Net.BITCOIN to "BITCOIN", Net.ETHEREUM to "ETHEREUM", Net.SOLANA to "SOLANA", Net.TRON to "TRON", Net.LITECOIN to "LITECOIN", Net.DOGECOIN to "DOGECOIN", Net.TON to "NEWTON", Net.BNB to "BINANCESMARTCHAIN", Net.BASE to "BASE", Net.ARBITRUM to "ARBITRUM", Net.POLYGON to "POLYGON", Net.AVALANCHE to "AVALANCHE")
    @Volatile private var asked = 0L

    /** Asks Mercuryo what it sells today. A token whose contract is not the one this app keeps counts as switched off: the money would come in another coin. */
    suspend fun check() {
        if (System.currentTimeMillis() - asked < 3600_000) return
        off.value = parse(Http.get("https://api.mercuryo.io/v1.6/lib/currencies")); asked = System.currentTimeMillis()
    }
    internal fun parse(r: kotlinx.serialization.json.JsonElement?): Off {
        val list = r["data"]["config"]["crypto_currencies"].list; check(list.isNotEmpty()) { "no coins" }
        fun out(flag: String) = coins.filter { c -> list.none { it["currency"].str == c.code && it["network"].str == codes[c.asset.net] && it[flag].str != "false" && (c.asset.isNative || it["contract"].str.let { a -> a.isNullOrEmpty() || a.equals(c.asset.address, c.asset.net.family == ua.skhovok.wallet.core.Family.EVM) }) } }.map { it.asset.id }.toSet()
        return Off(out("widget_onramp_enabled"), out("widget_offramp_enabled"))
    }

    fun coins(s: AppState, w: Wallet, sell: Boolean = false, off: Off = this.off.value) = coins.filter { w.addresses.containsKey(it.asset.net.family) && it.asset.net !in s.settings.disabledNets && (if (sell) it.sells && it.asset.id !in off.sell else it.asset.id !in off.buy) }
}

/**
 * Almost any other coin: a card pays for USDC on Base, and the exchange turns it into the coin. CoinGecko says where the coin
 * lives, and LI.FI has to know the same contract as a verified one at about the same price, so that a namesake cannot slip in.
 */
class AnyCoin(private val market: MarketApi) {
    private val known = java.util.concurrent.ConcurrentHashMap<String, List<Asset>>()

    /** The contracts of the coin [k] that can be reached, cheaper networks first. Empty when there are none. */
    suspend fun places(k: Coin): List<Asset> = known[k.id] ?: kotlinx.coroutines.coroutineScope {
        val where = shipped[k.id] ?: market.contracts(k.id)
        ORDER.mapNotNull { (net, name) -> where[name]?.let { net to it } }.map { (net, address) -> async { verified(net, address, k) } }.mapNotNull { it.await() }
    }.also { known[k.id] = it }

    private suspend fun verified(net: Net, address: String, k: Coin): Asset? {
        val t = try { Http.get("https://li.quest/v1/token?chain=${net.chainId}&token=$address") } catch (e: HttpError) { if (e.code in setOf(400, 404, 422)) return null; throw e }
        return pick(t, net, address, k)
    }
    internal fun pick(t: kotlinx.serialization.json.JsonElement?, net: Net, address: String, k: Coin): Asset? {
        val usd = t["priceUSD"].dbl ?: return null; val d = t["decimals"].long?.toInt() ?: return null
        if (t["verificationStatus"].str != "verified" || !t["address"].str.equals(address, true) || t["chainId"].long != net.chainId || k.usd <= 0 || usd / k.usd !in .95..1.05) return null
        val a = Asset(net, ua.skhovok.wallet.core.Addresses.checksum(address.removePrefix("0x").chunked(2).map { it.toInt(16).toByte() }.toByteArray()), k.symbol.take(20), k.name.take(50), d, k.image, k.id); return Catalog.byId[a.id] ?: a
    }

    /** The first network where little is lost on the way, or else the one where the least is. */
    suspend fun quote(places: List<Asset>, amount: java.math.BigInteger, owner: String): SwapQuote? {
        var best: SwapQuote? = null; var fail: Exception? = null
        for (a in places.take(3)) {
            val q = try { SwapApi.quote(from, a, amount, owner, .5) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: NoRoute) { continue } catch (e: Exception) { fail = e; continue }
            if (best == null || (q.claimed ?: 100.0) < (best.claimed ?: 100.0)) best = q; if ((q.claimed ?: 100.0) < 1.5) break
        }
        if (best == null) fail?.let { throw it }; return best
    }

    companion object {
        val from: Asset by lazy { Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" } }
        /** The thousand largest coins, written by tools/places.py. Asking CoinGecko each time fails too often: it counts requests per address, and phones share theirs. */
        internal val shipped: Map<String, Map<String, String>> by lazy { AnyCoin::class.java.getResourceAsStream("/places.txt")!!.bufferedReader().useLines { l -> l.filter { it.isNotBlank() }.associate { x -> val p = x.split(' '); p[0] to p.drop(1).associate { it.substringBefore(':') to it.substringAfter(':') } } } }
        private val ORDER = listOf(Net.BASE to "base", Net.ARBITRUM to "arbitrum-one", Net.BNB to "binance-smart-chain", Net.OPTIMISM to "optimistic-ethereum", Net.POLYGON to "polygon-pos", Net.AVALANCHE to "avalanche", Net.ETHEREUM to "ethereum")
        fun fits(s: AppState, w: Wallet) = w.canSign && w.addresses.containsKey(ua.skhovok.wallet.core.Family.EVM) && from.net !in s.settings.disabledNets
    }
}
