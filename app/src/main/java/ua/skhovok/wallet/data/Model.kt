package ua.skhovok.wallet.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.core.SolPath
import java.math.BigDecimal
import java.math.BigInteger

typealias BigInt = @Serializable(BigIntSerializer::class) BigInteger

object BigIntSerializer : KSerializer<BigInteger> {
    override val descriptor = PrimitiveSerialDescriptor("BigInt", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: BigInteger) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder) = BigInteger(decoder.decodeString())
}

@Serializable
enum class Net(
    val title: String, val family: Family, val chainId: Long, val symbol: String, val coin: String, val decimals: Int,
    val cgId: String, val color: Long, val rpc: List<String>, val logo: String, val test: Boolean = false,
    /** DefiLlama's name for the network, used for token prices. */ val llama: String = "",
) {
    BITCOIN("Bitcoin", Family.BTC, 0, "BTC", "Bitcoin", 8, "bitcoin", 0xFFF7931A, listOf("https://mempool.space/api", "https://blockstream.info/api"), "1/large/bitcoin.png"),
    ETHEREUM("Ethereum", Family.EVM, 1, "ETH", "Ethereum", 18, "ethereum", 0xFF627EEA, listOf("https://ethereum-rpc.publicnode.com", "https://eth.drpc.org"), "279/large/ethereum.png", llama = "ethereum"),
    SOLANA("Solana", Family.SOL, 0, "SOL", "Solana", 9, "solana", 0xFF9945FF, listOf("https://api.mainnet-beta.solana.com", "https://solana-rpc.publicnode.com"), "4128/large/solana.png", llama = "solana"),
    TRON("TRON", Family.TRON, 0, "TRX", "TRON", 6, "tron", 0xFFEB0029, listOf("https://tron-rpc.publicnode.com", "https://api.trongrid.io"), "1094/large/photo_2026-04-13_09-59-16.png", llama = "tron"),
    LITECOIN("Litecoin", Family.LTC, 0, "LTC", "Litecoin", 8, "litecoin", 0xFF345D9D, listOf("https://litecoinspace.org/api", "https://blockbook.ltc.zelcore.io/api/v2"), "2/large/litecoin.png"),
    DOGECOIN("Dogecoin", Family.DOGE, 0, "DOGE", "Dogecoin", 8, "dogecoin", 0xFFBA9F33, listOf("https://blockbook.doge.zelcore.io/api/v2", "https://api.blockcypher.com/v1/doge/main"), "5/large/dogecoin.png"),
    // The coin was called Toncoin until June 2026. The network kept its name.
    TON("TON", Family.TON, 0, "GRAM", "Gram", 9, "the-open-network", 0xFF0098EA, listOf("https://tonapi.io/v2", "https://toncenter.com/api"), "17980/large/Gram_Circular_Badge.png", llama = "ton"),
    BNB("BNB Smart Chain", Family.EVM, 56, "BNB", "BNB", 18, "binancecoin", 0xFFF0B90B, listOf("https://bsc-rpc.publicnode.com", "https://bsc-dataseed.bnbchain.org"), "825/large/bnb-icon2_2x.png", llama = "bsc"),
    BASE("Base", Family.EVM, 8453, "ETH", "Ethereum", 18, "ethereum", 0xFF0052FF, listOf("https://base-rpc.publicnode.com", "https://mainnet.base.org"), "279/large/ethereum.png", llama = "base"),
    ARBITRUM("Arbitrum", Family.EVM, 42161, "ETH", "Ethereum", 18, "ethereum", 0xFF28A0F0, listOf("https://arbitrum-one-rpc.publicnode.com", "https://arb1.arbitrum.io/rpc"), "279/large/ethereum.png", llama = "arbitrum"),
    OPTIMISM("Optimism", Family.EVM, 10, "ETH", "Ethereum", 18, "ethereum", 0xFFFF0420, listOf("https://optimism-rpc.publicnode.com", "https://mainnet.optimism.io"), "279/large/ethereum.png", llama = "optimism"),
    POLYGON("Polygon", Family.EVM, 137, "POL", "Polygon", 18, "polygon-ecosystem-token", 0xFF8247E5, listOf("https://polygon-bor-rpc.publicnode.com", "https://polygon.drpc.org"), "32440/large/pol.png", llama = "polygon"),
    AVALANCHE("Avalanche", Family.EVM, 43114, "AVAX", "Avalanche", 18, "avalanche-2", 0xFFE84142, listOf("https://avalanche-c-chain-rpc.publicnode.com", "https://api.avax.network/ext/bc/C/rpc"), "12559/large/Avalanche_Circle_RedWhite_Trans.png", llama = "avax"),
    SEPOLIA("Sepolia", Family.EVM, 11155111, "ETH", "Sepolia ETH", 18, "", 0xFF8A8F98, listOf("https://ethereum-sepolia-rpc.publicnode.com", "https://sepolia.drpc.org"), "279/large/ethereum.png", test = true);

    val native: Asset get() = natives.getValue(this)
    /** OP-stack networks charge an extra fee for publishing data to Ethereum. */
    val opStack get() = this == BASE || this == OPTIMISM

    companion object {
        private val natives by lazy { entries.associateWith { Asset(it, null, it.symbol, it.coin, it.decimals, "https://coin-images.coingecko.com/coins/images/" + it.logo, it.cgId.ifEmpty { null }) } }
        fun byChainId(id: Long) = entries.firstOrNull { it.family == Family.EVM && it.chainId == id }
    }
}

@Serializable
data class Asset(val net: Net, val address: String?, val symbol: String, val name: String, val decimals: Int, val logo: String? = null, val cgId: String? = null) {
    val id: String get() = "${net.name}:${address?.lowercaseIfEvm(net) ?: "native"}"
    val isNative get() = address == null
    /** Key of this asset in DefiLlama's price API. */
    val priceKey: String? get() = when {
        net.test -> null
        cgId != null -> "coingecko:$cgId"
        address != null && net.llama.isNotEmpty() -> "${net.llama}:$address"
        else -> null
    }
    fun amount(raw: BigInteger): BigDecimal = BigDecimal(raw, decimals)
    fun raw(amount: BigDecimal): BigInteger = amount.movePointRight(decimals).toBigInteger()
}
private fun String.lowercaseIfEvm(net: Net) = if (net.family == Family.EVM) lowercase() else this

@Serializable enum class WalletKind { MNEMONIC, KEY, WATCH }

@Serializable
data class Wallet(
    val id: String, val name: String, val kind: WalletKind, val addresses: Map<Family, String>,
    val mark: Int = 0, val backedUp: Boolean = false, val solPath: SolPath = SolPath.PHANTOM, val createdAt: Long = 0,
) {
    fun address(net: Net) = addresses[net.family]
    val canSign get() = kind != WalletKind.WATCH
}

@Serializable
data class Secret(val words: List<String>? = null, val key: String? = null, val family: Family? = null)

@Serializable enum class ThemeMode { SYSTEM, LIGHT, DARK }
@Serializable enum class Palette { OAK, PLUM, SEA, ROWAN, INK, SYSTEM }

@Serializable
data class Settings(
    val currency: String = "UAH", /** The language the person chose; by default the phone's. */ val tongue: Lang = Lang.AUTO, val theme: ThemeMode = ThemeMode.SYSTEM, val palette: Palette = Palette.OAK,
    val autoLockSeconds: Int = 60, val biometrics: Boolean = false, val confirmEverySend: Boolean = true, val hideBalances: Boolean = false,
    val hideSpam: Boolean = true, val hideSmall: Boolean = false, val haptics: Boolean = true,
    val testnets: Boolean = false, val disabledNets: Set<Net> = emptySet(), val customRpc: Map<Net, String> = emptyMap(), val blockScreenshots: Boolean = false,
    /** Notices: money in and out, goals, and word from the app itself. */ val tellMoney: Boolean = true, val tellGoals: Boolean = true, val tellNews: Boolean = true, /** The watch never stops, so that money is told about at once. */ val live: Boolean = false, val autoUpdate: Boolean = true, /** Whether this phone may be counted. */ val count: Boolean = !ua.skhovok.wallet.BuildConfig.ASKS, /** Whether it may say where the app has fallen. */ val tellCrash: Boolean = !ua.skhovok.wallet.BuildConfig.ASKS,
    /** The home screen is seen without a PIN, so its widgets can keep the sums to themselves. */ val hideOnTiles: Boolean = false,
    /** The page of assets has been opened with a swipe, so the hint about it is not needed. */ val swiped: Boolean = false,
)

@Serializable data class Contact(val id: String, val name: String, val address: String, val family: Family, /** Kept when the contact was made from a visiting card. */ val look: CardLook? = null)
@Serializable data class PriceAlert(val id: String, val cgId: String, val symbol: String, val logo: String?, val above: Boolean, val price: Double, val currency: String)
/** A price in US dollars and its change over 24 hours, in percent. */
@Serializable data class Price(val usd: Double, val change: Double? = null)

@Serializable enum class TxKind { SEND, RECEIVE, SWAP, APPROVE, STAKE, SUPPLY, WITHDRAW, NFT, CONTRACT, /** A collectible bought. */ BUY, /** One of one's own made. */ MINT }
@Serializable enum class TxStatus { PENDING, OK, FAILED }

@Serializable
data class EvmMeta(val nonce: Long, val to: String, val value: BigInt, val data: String, val maxFee: BigInt, val tip: BigInt, val gas: BigInt)

@Serializable
data class Tx(
    val hash: String, val net: Net, val kind: TxKind, val asset: Asset, val amount: BigInt, val other: String, val time: Long,
    val status: TxStatus, val fee: BigInt? = null, val toAsset: Asset? = null, val toAmount: BigInt? = null, val note: String? = null,
    /** Set on transactions sent from this device, so that a stuck one can be sped up or cancelled. */ val evm: EvmMeta? = null,
    val suspicious: Boolean = false, val local: Boolean = false,
    /** What the fee was paid in, when not in the network's own coin. */ val feeAsset: Asset? = null,
    /** The number of the bundle it went in. The network's number, [hash], is not known at first. */ val op: String? = null,
) { val id get() = "${net.name}:${op ?: hash}:${asset.id}:${kind.name}"; val feeCoin: Asset get() = feeAsset ?: net.native }

/** What a wallet's card tells others besides the address. */
@Serializable data class CardLook(val name: String = "", /** Skhovok does not show the balance to those who scan the card. */ val hide: Boolean = false, /** The photo may be shown on this card; [pic] is its number. */ val face: Boolean = true, val pic: String = "")

/** Something to save for. [symbol] limits it to one coin; without it the whole wallet counts. */
@Serializable data class Goal(val id: String, val walletId: String, val name: String, val amount: Double, val currency: String, val icon: Int = 0, val symbol: String? = null, val since: Long = 0, val until: Long? = null, /** When the whole sum was there: the goal is in the archive since then. */ val done: Long? = null) {
    /** How much a week it takes to be in time; null without a date, when it has passed, or when nothing is missing. */
    fun weekly(have: Double, now: Long): Double? { val left = amount - have; val t = (until ?: return null) - now; return if (left <= 0 || t <= 0) null else left / (t / 604_800_000.0).coerceAtLeast(1.0) }
}

@Serializable
data class WalletData(
    val balances: Map<String, BigInt> = emptyMap(), val activity: List<Tx> = emptyList(), val updatedAt: Long = 0,
    /** Per network, the block up to which the history has been read from the network itself. */ val scanned: Map<String, Long> = emptyMap(),
    /** When each network's history was last read in full, and when all of it was gone through at least once. */ val readAt: Map<String, Long> = emptyMap(), val historyAt: Long = 0,
    /** Collectibles that came through the app itself: "NETWORK:contract:number". */ val held: Set<String> = emptySet(),
)

@Serializable
data class AppState(
    val wallets: List<Wallet> = emptyList(), val currentId: String? = null, val settings: Settings = Settings(),
    val customAssets: List<Asset> = emptyList(), val hiddenAssets: Set<String> = emptySet(), val pinnedAssets: Set<String> = emptySet(),
    val contacts: List<Contact> = emptyList(), val alerts: List<PriceAlert> = emptyList(), val favorites: Set<String> = emptySet(),
    val data: Map<String, WalletData> = emptyMap(), val prices: Map<String, Price> = emptyMap(), val fx: Map<String, Double> = mapOf("USD" to 1.0),
    val stashTipSeen: Boolean = false, val cards: Map<String, CardLook> = emptyMap(), val goals: List<Goal> = emptyList(),
    /** Goals already announced; null until they are looked at for the first time. */ val reached: Set<String>? = null, val link: Link = Link(), val asked: Boolean = false, /** The person has been asked once whether to watch all the time. */ val liveAsked: Boolean = false,
    /** A little of another coin on its way to become the coin for fees. */ val feeJob: FeeJob? = null,
    /** Trips to Mercuryo, the latest last. */ val orders: List<Order> = emptyList(),
    /** Sums put away until their time. */ val safes: List<Safe> = emptyList(),
    /** What the site has said to this phone. */ val voice: Voice = Voice(),
    /** Pictures of one's own. */ val studio: Studio = Studio(),
    val me: Me = Me(),
) {
    val wallet: Wallet? get() = wallets.firstOrNull { it.id == currentId } ?: wallets.firstOrNull()
    val walletData: WalletData get() = data[wallet?.id] ?: WalletData()
    val nets: List<Net> get() = Net.entries.filter { it !in settings.disabledNets && (!it.test || settings.testnets) }
    fun netsFor(w: Wallet) = nets.filter { w.addresses.containsKey(it.family) }

    /** Every asset this wallet can hold on the networks that are switched on. */
    fun assets(w: Wallet): List<Asset> = whole.getOrPut(w) { all(w) }
    @kotlinx.serialization.Transient private val whole = java.util.concurrent.ConcurrentHashMap<Wallet, List<Asset>>()
    private fun all(w: Wallet): List<Asset> = netsFor(w).let { nets -> (nets.map { it.native } + Catalog.tokens.filter { it.net in nets } + customAssets.filter { it.net in nets }).distinctBy { it.id } }

    /** What a dollar costs in the chosen currency. Until the rates have come once, a rounded rate of 25.12.2026 is used, so that no dollar price is shown under another sign. */
    val rate: Double get() = fx[settings.currency] ?: ABOUT[settings.currency] ?: 1.0
    fun price(a: Asset): Double? = a.priceKey?.let { prices[it] }?.usd?.times(rate)?.takeIf { it.isFinite() }
    fun change(a: Asset): Double? = a.priceKey?.let { prices[it] }?.change?.takeIf { it.isFinite() }

    /** What the home screen lists: anything with a balance, plus pinned and main coins, minus what the user hid. */

    fun holdings(w: Wallet = wallet!!): List<Holding> = held.getOrPut(w) { list(w) }
    /** Several parts of the screen ask for the same list; a state never changes, so it is made once. */
    @kotlinx.serialization.Transient private val held = java.util.concurrent.ConcurrentHashMap<Wallet, List<Holding>>()
    private fun list(w: Wallet): List<Holding> {
        val d = data[w.id] ?: WalletData()
        val main = setOf(Net.BITCOIN, Net.ETHEREUM, Net.SOLANA, Net.TRON, Net.LITECOIN, Net.DOGECOIN, Net.TON, Net.SEPOLIA)
        return assets(w).mapNotNull { a ->
            val bal = d.balances[a.id] ?: BigInteger.ZERO
            val shown = a.id in pinnedAssets || (a.id !in hiddenAssets && (bal.signum() > 0 || (a.isNative && a.net in main) || a.id == USDT_TRON))
            if (!shown) null else Holding(a, bal, price(a)?.let { it * a.amount(bal).toDouble() }, price(a), change(a))
        }.sortedWith(compareByDescending<Holding> { it.value ?: 0.0 }.thenByDescending { it.raw.signum() }.thenBy { it.asset.net.ordinal })
    }

    /** What is still being saved for. */ fun goalsOf(w: Wallet) = goals.filter { it.walletId == w.id && it.done == null }
    fun goalsDone(w: Wallet) = goals.filter { it.walletId == w.id && it.done != null }.sortedByDescending { it.done }
    /** The goal closest to being reached, and how far it is. */ fun nearest(w: Wallet) = goalsOf(w).map { it to (saved(it) ?: 0.0) / it.amount }.maxByOrNull { it.second }
    /** How much of a goal is already there, in the goal's own currency; null while the prices or the rate are unknown. */
    fun saved(g: Goal): Double? {
        val w = wallets.firstOrNull { it.id == g.walletId } ?: return null; val k = fx[g.currency] ?: return null
        val l = holdings(w).filter { it.raw.signum() > 0 && !it.asset.net.test && (g.symbol == null || it.asset.symbol == g.symbol) }
        if (l.isNotEmpty() && l.all { it.value == null }) return null
        return l.sumOf { it.value ?: 0.0 } / rate * k
    }

    companion object { val USDT_TRON = Catalog.tokens.last().id }
}

/** Less than this does not pay for moving a token even on a quiet day. */
val Net.feeFloor: BigInteger get() = BigInteger(when (this) { Net.ETHEREUM, Net.SEPOLIA -> "10000000000000"; Net.BASE, Net.OPTIMISM, Net.ARBITRUM -> "250000000000"; Net.BNB -> "2000000000000"; Net.POLYGON -> "1000000000000000"; Net.AVALANCHE -> "10000000000000"; Net.SOLANA -> "5000"; Net.TRON -> "300000"; Net.TON -> "60000000"; else -> "1" })

/** Tokens that cannot move, because their network takes its fee in [native] and there is none. */
data class FeeGap(val token: Asset, val native: Asset)

/** What these coins cost a day ago. A coin that has lost everything would otherwise turn the sum into infinity. */
fun List<Holding>.dayAgo() = sumOf { h -> (h.value ?: 0.0) / (1 + (h.change ?: 0.0).coerceIn(-99.0, 1e6) / 100) }

data class Holding(val asset: Asset, val raw: BigInteger, val value: Double?, val price: Double?, val change: Double?) {
    val amount: BigDecimal get() = asset.amount(raw)
}

private val ABOUT = mapOf("UAH" to 45.0, "EUR" to 0.934, "PLN" to 4.13, "GBP" to 0.782, "CZK" to 22.9, "CAD" to 1.43, "CHF" to 0.863, "JPY" to 162.0)
