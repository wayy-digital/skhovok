package ua.skhovok.wallet.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ua.skhovok.wallet.core.Family
import java.io.File
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.TreeMap

/** The person left for Mercuryo to buy or sell [assetId]. On a blockchain a purchase looks like any other arrival, so this is how it is recognized later. */
@Serializable data class Order(val walletId: String, val assetId: String, val sell: Boolean, val at: Long)

/** What coins cost in the past, in dollars. Asked once and kept on the phone. */
class Worth(private val dir: File?) {
    private val file get() = dir?.let { File(it, "worth.json") }
    private val _known = MutableStateFlow<Map<String, TreeMap<Long, Double>>>(emptyMap()); private val lock = kotlinx.coroutines.sync.Mutex(); private var warm = false
    /** Reads what has been learned before. Called aside at the start, and again before the first use. */
    suspend fun warm() = lock.withLock { if (!warm) { warm = true; val l = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { file?.takeIf { it.exists() }?.let { f -> json.decodeFromString<Map<String, Map<Long, Double>>>(f.readText()).mapValues { TreeMap(it.value) } } }.getOrNull() }; if (l != null) _known.update { l + it } } }
    val known: StateFlow<Map<String, TreeMap<Long, Double>>> = _known
    private val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** Learns the prices at the given moments, and [grid] for the coins that need a line drawn. Returns false when the service was silent. */
    suspend fun learn(moments: Map<String, Set<Long>>, grid: Grid?, keys: Set<String>): Boolean = coroutineScope {
        warm()
        fun new(k: String, h: Long) = _known.value[k]?.containsKey(h) != true && "$k@$h" !in asked
        val gate = Semaphore(3); val found = java.util.concurrent.ConcurrentLinkedQueue<Triple<String, Long, Double>>()
        val single = moments.flatMap { (k, l) -> l.map { it / HOUR }.distinct().filter { new(k, it) }.map { k to it } }.chunked(40).map { part -> async { gate.withPermit { runCatching {
            val q = JsonObject(part.groupBy({ it.first }, { it.second }).mapValues { (_, l) -> JsonArray(l.map { JsonPrimitive(it * 3600) }) }).toString()
            val got = Http.get("https://coins.llama.fi/batchHistorical?coins=${enc(q)}&searchWidth=12h")["coins"]
            // Answers carry the time of the price, not of the question, so each one goes to the nearest question.
            for ((k, l) in part.groupBy({ it.first }, { it.second })) { val p = got[k]["prices"].list.mapNotNull { x -> x["price"].dbl?.let { (x["timestamp"].long ?: 0) to it } }; for (h in l) { p.minByOrNull { kotlin.math.abs(it.first - h * 3600) }?.takeIf { kotlin.math.abs(it.first - h * 3600) <= 13 * 3600 }?.let { found += Triple(k, h, it.second) }; asked += "$k@$h" } }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.isSuccess } } }
        val lines = if (grid == null) emptyList() else keys.filter { k -> grid.times.any { new(k, it / HOUR) } }.chunked(6).map { part -> async { gate.withPermit { runCatching {
            val got = Http.get("https://coins.llama.fi/chart/${enc(part.joinToString(","))}?start=${grid.times[0] / 1000}&span=${grid.times.size}&period=${grid.days}d&searchWidth=${if (grid.days < 3) "12h" else "2d"}")["coins"]
            for (k in part) { for (x in got[k]["prices"].list) { val t = (x["timestamp"].long ?: continue) * 1000; val v = x["price"].dbl ?: continue; grid.times.minBy { kotlin.math.abs(it - t) }.let { found += Triple(k, it / HOUR, v) } }; grid.times.forEach { asked += "$k@${it / HOUR}" } }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.isSuccess } } }
        val ok = (single + lines).awaitAll().all { it }
        if (found.isNotEmpty()) { _known.update { old -> old + found.groupBy { it.first }.mapValues { (k, l) -> TreeMap(old[k].orEmpty()).apply { l.forEach { put(it.second, it.third) } } } }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { dir!!.mkdirs(); writeAtomic(file!!, json.encodeToString<Map<String, Map<Long, Double>>>(_known.value)) } } }
        ok
    }
    fun wipe() { _known.value = emptyMap(); asked.clear(); file?.delete() }

    companion object { const val HOUR = 3_600_000L
        /** The price nearest to the moment, if there is one within four days of it. */
        fun Map<String, TreeMap<Long, Double>>.at(a: Asset, ms: Long): Double? { val l = a.priceKey?.let { this[it] } ?: return null; val h = ms / HOUR
            return listOfNotNull(l.floorEntry(h), l.ceilingEntry(h)).minByOrNull { kotlin.math.abs(it.key - h) }?.takeIf { kotlin.math.abs(it.key - h) <= 96 }?.value } }
}
/** Evenly spaced days for a line. */
class Grid(val times: List<Long>, val days: Int) { companion object { fun of(from: Long, now: Long): Grid { val day = 86_400_000L; val step = ((now - from) / day / 80 + 1).toInt(); val s = step * day; val first = from / s * s; return Grid((0..((now - first) / s)).map { first + it * s }.filter { it <= now }, step) } } }

enum class Reach { MONTH, YEAR, ALL }

/** Works out what the person did with the money. Everything is counted from the history on this phone, in dollars of the day. */
object Insights {
    /** One operation as a person sees it: whatever happened under one hash. */
    class Deed(val walletId: String, val time: Long, val kind: Kind, val out: List<Pair<Asset, BigInteger>>, val got: List<Pair<Asset, BigInteger>>, val fee: Pair<Asset, BigInteger>?, val other: String, val net: Net, val txId: String, /** What an exchange was for, even when it arrives in another network. */ val aim: Pair<Asset, BigInteger>? = null)
    enum class Kind { SENT, OWN, SOLD, GOT, BOUGHT, SWAP, SAVED, OTHER, FAILED }

    enum class Step { DAY, MONTH, YEAR }
    class Bar(val from: Long, val sent: Double, val fees: Double) { val sum get() = sent + fees }
    class Buy(val asset: Asset, val amount: BigInteger, val usd: Double, val time: Long, val card: Boolean, val walletId: String, val txId: String)
    class Coin(val asset: Asset, val times: Int)
    class Person(val address: String, val name: String?, val times: Int, val usd: Double, val last: Long)
    class Report(val sent: Double, val fees: Double, val paid: Int, val sends: Int, val bars: List<Bar>, val step: Step, val buy: Buy?, val coins: List<Coin>, val people: List<Person>, val byNet: List<Pair<Net, Double>>, val line: List<Pair<Long, Double>>, val top: Pair<Long, Double>?, /** Operations whose price nobody remembers. */ val blind: Int, val deeds: Int) { val spent get() = sent + fees }

    private val STABLE = setOf("USDT", "USDC", "DAI", "USDT0", "USDC.E", "FDUSD", "PYUSD", "USDE", "USDS")
    /** LI.FI takes money for an exchange into another network, and that is no payment. */
    private val ROUTERS = setOf(Catalog.LIFI_ROUTER.lowercase())
    private fun same(a: String) = if (a.startsWith("0x")) a.lowercase() else a

    fun deeds(s: AppState, w: Wallet): List<Deed> {
        val mine = s.wallets.flatMap { it.addresses.values }.map(::same).toSet(); val orders = s.orders.filter { it.walletId == w.id }.toMutableList()
        val list = (s.data[w.id] ?: return emptyList()).activity.filter { !it.net.test }.groupBy { it.net to it.hash.lowercase() }.values.mapNotNull { g ->
            val clean = g.filter { !it.suspicious }; if (clean.isEmpty()) return@mapNotNull null
            val head = clean.firstOrNull { it.local } ?: clean.firstOrNull { it.kind == TxKind.SEND && it.amount.signum() > 0 } ?: clean.firstOrNull { it.kind != TxKind.RECEIVE } ?: clean[0]; val active = head.kind != TxKind.RECEIVE
            val fee = if (active) clean.firstNotNullOfOrNull { x -> x.fee?.let { x.feeCoin to it } } else null
            val out = ArrayList<Pair<Asset, BigInteger>>(); val got = ArrayList<Pair<Asset, BigInteger>>()
            if (head.status != TxStatus.FAILED) for (t in clean) when (t.kind) {
                TxKind.SEND, TxKind.CONTRACT, TxKind.SUPPLY, TxKind.BUY -> out += t.asset to t.amount; TxKind.RECEIVE, TxKind.WITHDRAW -> got += t.asset to t.amount
                TxKind.SWAP -> { out += t.asset to t.amount; if (t.toAsset != null && t.toAmount != null && t.toAsset.net == t.net) got += t.toAsset to t.toAmount }
                TxKind.STAKE -> { out += t.asset to t.amount; Catalog.byId["ETHEREUM:${Catalog.LIDO.lowercase()}"]?.let { got += it to t.amount } }
                TxKind.APPROVE, TxKind.NFT, TxKind.MINT -> { }
            }
            out.removeAll { it.second.signum() <= 0 }; got.removeAll { it.second.signum() <= 0 }
            val kind = when {
                head.status == TxStatus.FAILED -> Kind.FAILED
                head.kind == TxKind.SWAP -> Kind.SWAP
                head.kind == TxKind.STAKE || head.kind == TxKind.SUPPLY || head.kind == TxKind.WITHDRAW -> Kind.SAVED
                // Money out and something in under one hash is an exchange or a deposit, even when the thing that came is unknown.
                out.isNotEmpty() && got.isNotEmpty() -> if (out.any { o -> got.any { it.first.id != o.first.id } }) Kind.SWAP else Kind.OTHER
                out.isNotEmpty() && g.any { it.kind == TxKind.RECEIVE } -> Kind.SAVED
                got.isNotEmpty() -> if (same(head.other) in mine) Kind.OWN else Kind.GOT
                head.kind != TxKind.SEND || out.isEmpty() || same(head.other) in ROUTERS -> Kind.OTHER
                same(head.other) in mine -> Kind.OWN
                else -> Kind.SENT
            }
            Deed(w.id, head.time, kind, out, got, fee, head.other, head.net, head.id, if (kind != Kind.SWAP) null else if (head.kind == TxKind.SWAP) head.toAsset?.let { a -> head.toAmount?.let { a to it } } else got.firstOrNull())
        }.sortedBy { it.time }
        // Each trip to Mercuryo explains the first fitting operation after it.
        return list.map { d -> val sell = d.kind == Kind.SENT; if (!sell && d.kind != Kind.GOT) return@map d; val a = (if (sell) d.out else d.got)[0].first
            val o = orders.lastOrNull { it.sell == sell && it.assetId == a.id && d.time >= it.at - 60_000 && d.time <= it.at + 3 * 86_400_000L } ?: return@map d; orders.remove(o)
            Deed(d.walletId, d.time, if (sell) Kind.SOLD else Kind.BOUGHT, d.out, d.got, d.fee, d.other, d.net, d.txId) }
    }

    fun start(r: Reach, now: Long, first: Long, zone: ZoneId = ZoneId.systemDefault()): Long { val d = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (r) { Reach.MONTH -> d.minusDays(29); Reach.YEAR -> YearMonth.from(d).minusMonths(11).atDay(1); Reach.ALL -> Instant.ofEpochMilli(first).atZone(zone).toLocalDate() }.atStartOfDay(zone).toInstant().toEpochMilli() }

    /** What has to be known before [report] can count in full: a price for each operation and for each coin that ever lay in the wallets. */
    fun needs(s: AppState, l: List<Deed>, ws: List<Wallet>, from: Long, now: Long): Triple<Map<String, Set<Long>>, Grid?, Set<String>> {
        val m = HashMap<String, MutableSet<Long>>(); fun add(a: Asset, t: Long) { a.priceKey?.let { m.getOrPut(it) { HashSet() } += t } }
        for (d in l) if (d.time >= from) { (d.out + d.got + listOfNotNull(d.aim)).forEach { add(it.first, d.time) }; d.fee?.let { add(it.first, d.time) } }
        val held = held(s, ws).keys.mapNotNull { it.priceKey } + l.flatMap { d -> (d.out + d.got).mapNotNull { it.first.priceKey } }
        val first = l.firstOrNull()?.time ?: return Triple(m, null, emptySet())
        return Triple(m, Grid.of(maxOf(from, first), now), held.toSet())
    }
    private fun held(s: AppState, ws: List<Wallet>): Map<Asset, BigInteger> { val m = HashMap<Asset, BigInteger>(); for (w in ws) for (a in s.assets(w)) if (!a.net.test) s.data[w.id]?.balances?.get(a.id)?.takeIf { it.signum() > 0 }?.let { m.merge(a, it, BigInteger::add) }; return m }

    fun report(s: AppState, all: List<Deed>, ws: List<Wallet>, r: Reach, now: Long, prices: Map<String, TreeMap<Long, Double>>, zone: ZoneId = ZoneId.systemDefault()): Report {
        val first = all.firstOrNull()?.time ?: now; val from = start(r, now, first, zone); val l = all.filter { it.time in from..now }; var blind = 0
        fun usd(a: Asset, v: BigInteger, t: Long): Double? { val p = with(Worth) { prices.at(a, t) } ?: if (a.symbol.uppercase() in STABLE && Catalog.byId[a.id] != null) 1.0 else return null; return (p * a.amount(v).toDouble()).takeIf { it.isFinite() } }
        fun sum(x: List<Pair<Asset, BigInteger>>, t: Long): Double? = x.map { usd(it.first, it.second, t) }.let { v -> if (v.any { it == null }) null else v.sumOf { it!! } }

        val sent = l.filter { it.kind == Kind.SENT }.map { d -> d to (sum(d.out, d.time) ?: 0.0.also { blind++ }) }
        val fees = l.mapNotNull { d -> d.fee?.takeIf { it.second.signum() > 0 }?.let { f -> d to (usd(f.first, f.second, d.time) ?: 0.0.also { blind++ }) } }
        // Thirty days stand apart; anything longer goes by months, and by years once the months would not fit.
        val day = { t: Long -> Instant.ofEpochMilli(t).atZone(zone).toLocalDate() }; val today = day(now)
        val step = if (r == Reach.MONTH) Step.DAY else if (r == Reach.ALL && java.time.temporal.ChronoUnit.MONTHS.between(YearMonth.from(day(from)), YearMonth.from(today)) >= 24) Step.YEAR else Step.MONTH
        val starts: List<LocalDate> = if (step == Step.DAY) (29 downTo 0).map { today.minusDays(it.toLong()) } else if (step == Step.YEAR) (day(from).year..today.year).map { LocalDate.of(it, 1, 1) } else { val a = YearMonth.from(if (r == Reach.YEAR) day(from) else day(from).let { minOf(it, today.minusMonths(5)) }); generateSequence(a) { it.plusMonths(1) }.takeWhile { it <= YearMonth.from(today) }.map { it.atDay(1) }.toList() }
        val edge = starts.map { it.atStartOfDay(zone).toInstant().toEpochMilli() }; fun slot(t: Long) = edge.indexOfLast { it <= t }
        val a = DoubleArray(edge.size); val b = DoubleArray(edge.size); for ((d, v) in sent) slot(d.time).let { if (it >= 0) a[it] += v }; for ((d, v) in fees) slot(d.time).let { if (it >= 0) b[it] += v }

        val buys = l.mapNotNull { d -> when (d.kind) {
            Kind.BOUGHT -> d.got[0].let { (x, v) -> usd(x, v, d.time)?.let { Buy(x, v, it, d.time, true, d.walletId, d.txId) } }
            // Turning coins into dollars is a sale, not a purchase.
            Kind.SWAP -> { val (x, v) = d.aim ?: return@mapNotNull null; if (x.symbol.uppercase() in STABLE) null else (usd(x, v, d.time) ?: sum(d.out, d.time))?.let { Buy(x, v, it, d.time, false, d.walletId, d.txId) } }
            else -> null } }
        val coins = l.filter { it.kind != Kind.FAILED }.flatMap { d -> (d.out + d.got + listOfNotNull(d.aim)).map { it.first }.distinctBy { it.cgId ?: it.symbol } }.groupBy { it.cgId ?: it.symbol }.map { (_, x) -> Coin(x.groupingBy { it }.eachCount().maxBy { it.value }.key, x.size) }.sortedByDescending { it.times }
        val people = sent.groupBy { (d, _) -> s.contacts.firstOrNull { same(it.address) == same(d.other) }?.name ?: same(d.other) }.map { (_, x) -> val last = x.maxBy { it.first.time }.first; Person(last.other, s.contacts.firstOrNull { same(it.address) == same(last.other) }?.name, x.size, x.sumOf { it.second }, last.time) }.sortedWith(compareByDescending<Person> { it.times }.thenByDescending { it.usd })

        // Going back from what is there now, each operation is undone in turn.
        val have = held(s, ws).toMutableMap(); val line = ArrayList<Pair<Long, Double>>(); val back = ArrayDeque(all.sortedByDescending { it.time })
        fun total(t: Long) = have.entries.sumOf { (x, v) -> if (v.signum() > 0) (if (t == now) x.priceKey?.let { s.prices[it] }?.usd?.times(x.amount(v).toDouble()) else null) ?: usd(x, v, t) ?: 0.0 else 0.0 }
        fun undo(d: Deed) { d.got.forEach { (x, v) -> have.merge(x, v.negate(), BigInteger::add) }; d.out.forEach { (x, v) -> have.merge(x, v, BigInteger::add) }; d.fee?.let { (x, v) -> have.merge(x, v, BigInteger::add) } }
        if (all.isNotEmpty()) { val begin = maxOf(from, first); val marks = (Grid.of(begin, now).times.filter { it in begin..now } + all.map { it.time }.filter { it >= begin } + now).distinct().sortedDescending()
            for (t in marks) { while (back.isNotEmpty() && back.first().time > t) undo(back.removeFirst()); line += t to total(t) } }
        line.reverse()
        return Report(sent.sumOf { it.second }, fees.sumOf { it.second }, fees.size, sent.size, edge.indices.map { Bar(edge[it], a[it], b[it]) }, step, buys.maxByOrNull { it.usd }, coins, people,
            fees.groupBy { it.first.net }.map { (n, x) -> n to x.sumOf { it.second } }.sortedByDescending { it.second }, line, line.maxByOrNull { it.second }, blind, l.size)
    }
}
