package ua.skhovok.wallet

import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.data.Insights.Kind
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TreeMap

class InsightsTest {
    private val z = ZoneOffset.UTC; private fun at(d: String, h: Int = 12) = LocalDate.parse(d).atTime(h, 0).toInstant(z).toEpochMilli(); private val now = at("2026-12-27")
    private val eth = Net.ETHEREUM.native; private val usdc = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDC" }; private val btc = Net.BITCOIN.native; private val sol = Net.SOLANA.native
    private val me = "0x1111111111111111111111111111111111111111"; private val mine2 = "0x2222222222222222222222222222222222222222"; private val marta = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"; private val shop = "0x3333333333333333333333333333333333333333"
    private fun Asset.of(v: String) = raw(BigDecimal(v)); private var n = 0
    private fun tx(k: TxKind, a: Asset, v: String, who: String, d: String, fee: String? = "0.001", hash: String = "0x${n++}", to: Asset? = null, toV: String? = null, st: TxStatus = TxStatus.OK, bad: Boolean = false, local: Boolean = false, h: Int = 12) = Tx(hash, a.net, k, a, a.of(v), who, at(d, h), st, fee?.let { a.net.native.of(it) }, to, toV?.let { to!!.of(it) }, suspicious = bad, local = local)
    private fun wallet(id: String, a: String) = Wallet(id, id, WalletKind.WATCH, mapOf(Family.EVM to a, Family.BTC to "bc1$id"), 0, true, SolPath.PHANTOM, 0)
    private val w = wallet("a", me); private val w2 = wallet("b", mine2)
    private fun state(l: List<Tx>, bal: Map<Asset, String> = emptyMap(), orders: List<Order> = emptyList(), contacts: List<Contact> = emptyList()) = AppState(wallets = listOf(w, w2), currentId = "a", data = mapOf("a" to WalletData(balances = bal.map { (a, v) -> a.id to a.of(v) }.toMap(), activity = l.sortedByDescending { it.time })), orders = orders, contacts = contacts, prices = mapOf(eth.priceKey!! to Price(3000.0, null), usdc.priceKey!! to Price(1.0, null)))
    /** ETH costs 1000 in the first half of the year and 2000 in the second. */
    private val prices = run { fun line(f: (LocalDate) -> Double) = TreeMap<Long, Double>().apply { var d = LocalDate.parse("2024-12-01"); while (d <= LocalDate.parse("2026-12-27")) { put(d.atTime(12, 0).toInstant(z).toEpochMilli() / Worth.HOUR, f(d)); d = d.plusDays(1) } }
        mapOf(eth.priceKey!! to line { if (it < LocalDate.parse("2026-07-01")) 1000.0 else 2000.0 }, usdc.priceKey!! to line { 1.0 }, btc.priceKey!! to line { 50000.0 }) }
    private fun report(s: AppState, r: Reach = Reach.ALL) = Insights.report(s, Insights.deeds(s, w), listOf(w), r, now, prices, z)

    @Test fun `sums are counted at the price of the day`() {
        val s = state(listOf(tx(TxKind.SEND, eth, "1", marta, "2026-03-10"), tx(TxKind.SEND, eth, "1", marta, "2026-10-10"), tx(TxKind.SEND, usdc, "50", shop, "2026-12-20")))
        val r = report(s); assertEquals(3050.0, r.sent, .01); assertEquals(1.0 + 2 + 2, r.fees, .001); assertEquals(3, r.sends); assertEquals(3055.0, r.spent, .01); assertEquals(0, r.blind)
        assertEquals(Insights.Step.MONTH, r.step); assertEquals(10, r.bars.size); assertEquals(1001.0, r.bars[0].sum, .01); assertEquals(52.0, r.bars.last().sum, .01)
        val m = report(s, Reach.MONTH); assertEquals(Insights.Step.DAY, m.step); assertEquals(30, m.bars.size); assertEquals(50.0, m.sent, .01); assertEquals(50.0, m.bars[22].sent, .01)
        assertEquals(12, report(s, Reach.YEAR).bars.size)
    }
    @Test fun `the same person is one whatever the letters`() {
        val s = state(listOf(tx(TxKind.SEND, eth, "1", marta, "2026-03-10"), tx(TxKind.SEND, usdc, "5", marta.lowercase(), "2026-04-10"), tx(TxKind.SEND, usdc, "50", shop, "2026-05-20")), contacts = listOf(Contact("1", "Марта", marta, Family.EVM)))
        val p = report(s).people; assertEquals(2, p.size); assertEquals("Марта", p[0].name); assertEquals(2, p[0].times); assertEquals(1005.0, p[0].usd, .01); assertNull(p[1].name)
    }
    @Test fun `moving money between own wallets is no spending but its fee is`() { val r = report(state(listOf(tx(TxKind.SEND, eth, "1", mine2, "2026-03-10")))); assertEquals(0.0, r.sent, .0); assertEquals(1.0, r.fees, .001); assertTrue(r.people.isEmpty()) }
    @Test fun `exchanges deposits spam and failures are no spending`() {
        val l = listOf(tx(TxKind.SWAP, usdc, "100", "x", "2026-08-01", to = eth, toV = "0.05", local = true), tx(TxKind.SEND, usdc, "70", shop, "2026-08-02", hash = "0xq"), tx(TxKind.RECEIVE, eth, "0.03", shop, "2026-08-02", fee = null, hash = "0xq"), tx(TxKind.SUPPLY, usdc, "40", shop, "2026-08-03", local = true),
            // A deposit read back from the network after a new installation: the receipt token is unknown and so marked as suspicious.
            tx(TxKind.SEND, usdc, "30", shop, "2026-08-04", hash = "0xd"), tx(TxKind.RECEIVE, Asset(Net.ETHEREUM, "0x4444444444444444444444444444444444444444", "aUSDC", "", 6), "30", shop, "2026-08-04", fee = null, hash = "0xd", bad = true),
            tx(TxKind.SEND, eth, "9", shop, "2026-08-05", st = TxStatus.FAILED), tx(TxKind.SEND, usdc, "9", shop, "2026-08-06", bad = true), tx(TxKind.APPROVE, usdc, "999", shop, "2026-08-07"), tx(TxKind.SEND, usdc, "20", Catalog.LIFI_ROUTER, "2026-08-08"))
        val d = Insights.deeds(state(l), w); assertEquals(listOf(Kind.SWAP, Kind.SWAP, Kind.SAVED, Kind.SAVED, Kind.FAILED, Kind.OTHER, Kind.OTHER), d.map { it.kind })
        val r = report(state(l)); assertEquals(0.0, r.sent, .0); assertEquals(7 * 2.0, r.fees, .001); assertEquals(100.0, r.buy!!.usd, .01); assertFalse(r.buy.card); assertEquals("ETH", r.coins.first { it.asset.symbol == "ETH" }.asset.symbol); assertEquals("USDC", r.coins[0].asset.symbol)
    }
    @Test fun `a purchase for a card is told from a gift`() {
        val l = listOf(tx(TxKind.RECEIVE, eth, "3", marta, "2026-09-01", fee = null), tx(TxKind.RECEIVE, eth, "0.5", shop, "2026-09-10", fee = null), tx(TxKind.SEND, usdc, "80", shop, "2026-09-15"))
        assertNull(report(state(l)).buy)
        val r = report(state(l, orders = listOf(Order("a", eth.id, false, at("2026-09-10", 11)), Order("a", usdc.id, true, at("2026-09-15", 10))))); assertEquals(1000.0, r.buy!!.usd, .01); assertTrue(r.buy.card); assertEquals("money that went to the card is not spent", 0.0, r.sent, .0)
        assertNull("an order of another wallet", report(state(l, orders = listOf(Order("b", eth.id, false, at("2026-09-10", 11))))).buy)
    }
    @Test fun `selling into dollars is no purchase`() = assertNull(report(state(listOf(tx(TxKind.SWAP, eth, "1", "x", "2026-08-01", to = usdc, toV = "2000", local = true)))).buy)
    @Test fun `an exchange into another network counts once`() { val s = state(listOf(tx(TxKind.SWAP, usdc, "100", "x", "2026-08-01", to = sol, toV = "1", local = true))); val d = Insights.deeds(s, w).single(); assertTrue(d.got.isEmpty()); assertEquals(sol, d.aim!!.first); assertEquals(100.0, report(s).buy!!.usd, .01) }
    @Test fun `the largest sum is found even between the marks`() {
        val l = listOf(tx(TxKind.RECEIVE, eth, "1", shop, "2026-01-05", fee = null), tx(TxKind.RECEIVE, usdc, "9000", shop, "2026-08-10", fee = null, h = 9), tx(TxKind.SEND, usdc, "9000", marta, "2026-08-10", fee = "0.1", h = 15))
        val r = report(state(l, mapOf(eth to "0.9"))); assertEquals(11000.0, r.top!!.second, 1.0); assertEquals(at("2026-08-10", 9), r.top.first); assertEquals("now at the current price", 2700.0, r.line.last().second, .01); assertEquals(1000.0, r.line.first().second, .01); assertTrue(r.line.zipWithNext().all { (a, b) -> a.first < b.first })
    }
    @Test fun `what has no price is said and not guessed`() { val x = Asset(Net.ETHEREUM, "0x5555555555555555555555555555555555555555", "ODD", "", 18); val r = report(state(listOf(tx(TxKind.SEND, x, "5", shop, "2026-08-01")))); assertEquals(1, r.blind); assertEquals(0.0, r.sent, .0); assertEquals(1, r.people[0].times) }
    @Test fun `many years go by years`() { val r = report(state(listOf(tx(TxKind.SEND, usdc, "10", shop, "2022-03-10", fee = null), tx(TxKind.SEND, usdc, "7", shop, "2026-12-01", fee = null)))); assertEquals(Insights.Step.YEAR, r.step); assertEquals(5, r.bars.size); assertEquals(10.0, r.bars[0].sum, .0); assertEquals(7.0, r.bars[4].sum, .0) }
    @Test fun `nothing yet`() { val r = report(state(emptyList())); assertEquals(0, r.deeds); assertNull(r.buy); assertNull(r.top); assertTrue(r.line.isEmpty()); assertEquals(6, r.bars.size) }
    @Test fun `only what is missing is asked for`() { val s = state(listOf(tx(TxKind.SEND, eth, "1", marta, "2026-03-10"))); val (m, g, k) = Insights.needs(s, Insights.deeds(s, w), listOf(w), 0, now); assertEquals(setOf(eth.priceKey), m.keys); assertTrue(g!!.times.size in 40..100); assertEquals(setOf(eth.priceKey), k) }
    /** The real service. LIVE=1 */
    @Test fun `past prices come`() { org.junit.Assume.assumeTrue(System.getenv("LIVE") != null); val w = Worth(null); val t = at("2026-11-20"); val g = Grid.of(at("2026-01-05"), now)
        assertTrue(kotlinx.coroutines.runBlocking { w.learn(mapOf(eth.priceKey!! to setOf(t), usdc.priceKey!! to setOf(t)), g, setOf(btc.priceKey!!, eth.priceKey!!)) }); val p = w.known.value; println("## ${p.mapValues { it.value.size }} grid ${g.times.size}x${g.days}"); with(Worth) { assertTrue(p.at(eth, t)!! > 100); assertEquals(1.0, p.at(usdc, t)!!, .02); assertNotNull(p.at(btc, at("2026-05-05"))) } }
}
