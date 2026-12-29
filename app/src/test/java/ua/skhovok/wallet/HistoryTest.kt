package ua.skhovok.wallet

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files

/** History when the explorer is silent, look-alike addresses, and payments whose confirmation from the node got lost. */
class HistoryTest {
    private val fork = System.getenv("FORK"); private val eth = Net.ETHEREUM.native; private val friend = "0x1111111111111111111111111111111111111234"
    private fun repo(dir: File = Files.createTempDirectory("hs").toFile()): Repo { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), Vault(File(dir, "vault.json"), MemoryKeys()), scope, File(dir, "wc.box"), MemoryKeys()) }

    /** Run with HISTORY_ADDR=<address with token transfers on Base within the last day>. */
    @Test fun readsTheNetworkItself() = runBlocking {
        val who = System.getenv("HISTORY_ADDR"); Assume.assumeTrue(who != null); val r = repo()
        val t0 = System.currentTimeMillis(); val l = r.evm.recent(Net.BASE, who!!, Catalog.tokens.filter { it.net == Net.BASE }); l.forEach { println("## ${it.kind} ${it.asset.amount(it.amount)} ${it.asset.symbol} ${it.other} ${java.time.Instant.ofEpochMilli(it.time)} spam=${it.suspicious}") }
        println("## took ${System.currentTimeMillis() - t0} ms"); assertTrue(l.isNotEmpty())
        val w = Wallet("a", "t", WalletKind.WATCH, mapOf(Family.EVM to who)); r.store.update { it.copy(wallets = listOf(w), currentId = w.id) }
        val t1 = System.currentTimeMillis(); r.refreshActivity(Net.BASE); withTimeout(120_000) { delay(300); while (r.loadingActivity.value) delay(200) }
        println("## partial ${r.partialActivity.value}"); val a = r.store.now.data[w.id]!!.activity; a.forEach { println("## shown ${!it.suspicious} ${it.kind} ${it.asset.amount(it.amount)} ${it.asset.symbol} -> ${it.toAmount?.let { x -> it.toAsset!!.amount(x) }} ${it.toAsset?.symbol} ${it.other} fee ${it.fee} ${java.time.Instant.ofEpochMilli(it.time)}") }
        println("## full reading took ${System.currentTimeMillis() - t1} ms"); assertTrue(r.partialActivity.value.isEmpty())
        val t2 = System.currentTimeMillis(); r.refreshActivity(); withTimeout(120_000) { delay(300); while (r.loadingActivity.value) delay(200) }; println("## all networks again ${System.currentTimeMillis() - t2} ms, partial ${r.partialActivity.value}"); r.store.now.data[w.id]!!.activity.forEach { println("## all ${it.net} ${!it.suspicious} ${it.kind} ${it.asset.amount(it.amount)} ${it.asset.symbol}") }
        assertTrue(r.store.now.data[w.id]!!.activity.containsAll(a))
        assertTrue(a.any { it.kind == TxKind.SEND && !it.suspicious })
    }

    /** Loading the history of one network must leave payments sent in the others alone. */
    @Test fun sentPaymentsStayWhenOtherNetworksLoad() = runBlocking {
        val r = repo(); val w = Wallet("a", "t", WalletKind.WATCH, mapOf(Family.EVM to friend, Family.TRON to "TWTvbnKvvHxvAhvGRNQ2eegXBLirFpqs7X", Family.SOL to "11111111111111111111111111111112")); val u = Catalog.tokens.first { it.net == Net.BASE }
        val sent = listOf(Net.BASE to u, Net.ETHEREUM to eth, Net.POLYGON to Net.POLYGON.native).mapIndexed { i, (n, a) -> Tx("0x" + "${i + 1}".repeat(64), n, TxKind.SEND, a, BigInteger.TEN, friend, 1000L * i, TxStatus.OK, local = true) }
        r.store.update { it.copy(wallets = listOf(w), currentId = w.id) }; r.store.walletData(w.id) { it.copy(activity = sent) }
        r.refreshActivity(); withTimeout(120_000) { delay(300); while (r.loadingActivity.value) delay(200) }
        assertTrue(r.store.now.data[w.id]!!.activity.containsAll(sent))
    }

    /** A goal counts the whole wallet or one coin, in its own currency, and says "unknown" rather than zero without prices. */
    @Test fun goals() {
        val u = Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" }; val b = Net.BASE.native; val w = Wallet("a", "t", WalletKind.WATCH, mapOf(Family.EVM to friend)); val g = Goal("g", "a", "Телефон", 200.0, "USD")
        val s = AppState(wallets = listOf(w), currentId = "a", settings = Settings(currency = "UAH"), fx = mapOf("USD" to 1.0, "UAH" to 45.0), prices = mapOf(u.priceKey!! to Price(1.0), b.priceKey!! to Price(1500.0)), goals = listOf(g), data = mapOf("a" to WalletData(balances = mapOf(u.id to BigInteger("35000000"), b.id to BigInteger("10000000000000000")))))
        assertEquals(50.0, s.saved(g)!!, 1e-6); assertEquals(35.0, s.saved(g.copy(symbol = "USDC"))!!, 1e-6); assertEquals(2250.0, s.saved(g.copy(currency = "UAH"))!!, 1e-6); assertEquals(0.0, s.saved(g.copy(symbol = "BTC"))!!, 1e-9)
        assertNull(s.copy(prices = emptyMap()).saved(g)); assertNull(s.saved(g.copy(currency = "EUR"))); val week = 604_800_000L
        assertEquals(15.0, g.copy(until = 10 * week).weekly(50.0, 0)!!, 1e-9); assertNull(g.weekly(50.0, 0)); assertNull(g.copy(until = week).weekly(50.0, week)); assertNull(g.copy(until = week).weekly(200.0, 0)); assertEquals("less than a week left", 150.0, g.copy(until = week / 7).weekly(50.0, 0)!!, 1e-9)
    }

    /** Pairs for the button "swap" on a coin's page, and which coins are left out of the big list. */
    @Test fun marketRules() {
        fun t(n: Net, sym: String): Asset = Catalog.tokens.first { it.net == n && it.symbol == sym }
        val w = Wallet("a", "t", WalletKind.MNEMONIC, mapOf(Family.EVM to friend)); val usdc = t(Net.BASE, "USDC"); val usdt = t(Net.ETHEREUM, "USDT")
        fun st(vararg b: Pair<Asset, String>) = AppState(wallets = listOf(w), currentId = "a", prices = (Net.entries.map { it.native } + Catalog.tokens).mapNotNull { it.priceKey }.associateWith { Price(1.0) }, data = mapOf("a" to WalletData(balances = b.associate { (a, v) -> a.id to a.raw(v.toBigDecimal()) })))
        fun p(s: AppState, id: String): String? = ua.skhovok.wallet.ui.screens.swapPair(s, w, id)?.let { "${it.first.symbol}/${it.second.symbol} ${it.second.net}" }
        assertEquals("USDC/ETH BASE", p(st(usdc to "35"), "ethereum")); assertEquals("USDT/LINK ETHEREUM", p(st(usdc to "35", usdt to "9"), "chainlink")); assertEquals("USDC/USDT BASE", p(st(usdc to "35"), "usd-coin")); assertEquals("ETH/LINK ETHEREUM", p(st(), "chainlink")); assertEquals("USDT/ETH ETHEREUM", p(st(), "ethereum")); assertNull(p(st(), "bitcoin")); assertNull(p(st(), "monero"))
        fun c(id: String, name: String, usd: Double, d: Double, w7: Double = 5.0) = Coin(id, "X", name, null, usd, d, w7, 1, null, null, null, null, emptyList())
        assertFalse(c("tether", "Tether", 1.0, 0.0, 0.0).dull); assertTrue(c("usds", "USDS", 1.0, 0.0, 0.0).dull); assertTrue(c("figure-heloc", "Figure Heloc", 1.03, 0.8).dull); assertTrue(c("wbtc", "Wrapped Bitcoin", 49000.0, 4.0).dull); assertFalse(c("render", "Render", 1.05, 2.4).dull); assertFalse(c("bitway", "Bitway", 1.0, -12.0).dull)
    }

    /** Run with LIVE=1. The market opens with the last known prices, and the second price service covers the coins of this app. */
    @Test fun marketSurvivesARefusal() = runBlocking {
        Assume.assumeTrue(System.getenv("LIVE") != null); val dir = Files.createTempDirectory("mk").toFile(); val m = MarketApi(dir); assertNull(m.board.value); m.update(listOf("bitcoin", "jupiter-exchange-solana")); val b = m.board.value!!; println("## top ${b.top.size}, dull ${b.top.count { it.dull }}, file ${File(dir, "market.json").length()} bytes")
        assertEquals(b, MarketApi(dir).also { runBlocking { it.warm() } }.board.value); val spare = m.basic(); println("## spare ${spare.size}: ${spare.map { it.symbol }}"); assertTrue(spare.size >= 15); val x = spare.first { it.id == "bitcoin" }.usd; assertEquals(b.find("bitcoin")!!.usd, x, x * .02)
        File(dir, "market.json").writeText("{broken"); assertNull(MarketApi(dir).also { runBlocking { it.warm() } }.board.value)
    }

    @Test fun interestIsNoTransfer() { val r = repo(); val u = Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" }.id; fun n(x: Long) = BigInteger.valueOf(x)
        assertTrue(r.moves(u, n(5_000_000_000), n(5_000_000_001))); assertTrue(r.moves(Net.BASE.native.id, n(5), n(6))); assertFalse(r.moves("BASE:0xaave", n(5_000_000_000), n(5_000_000_100))); assertTrue(r.moves("BASE:0xaave", n(5_000_000_000), n(5_100_000_000)))
        assertTrue(r.moves("BASE:0xaave", n(5_000_000_000), n(4_999_999_999))); assertTrue(r.moves(u, null, n(1))); assertFalse(r.moves(u, null, n(0))); assertFalse(r.moves(u, n(7), n(7))) }

    /** An open screen: money that arrives shows by itself, and while nothing happens nothing is redrawn. */
    @Test fun liveIsQuiet() = runBlocking {
        Assume.assumeTrue(fork != null); val r = repo(); r.vault.create("482915"); val w = r.addMnemonic("t", Mnemonic.generate(), true); val me = w.address(Net.ETHEREUM)!!
        r.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to fork!!), disabledNets = Net.entries.filter { n -> n != Net.ETHEREUM && !n.test }.toSet()) }
        Http.rpc(listOf(fork!!), "anvil_setBalance", params(me, eth.raw("1".toBigDecimal()).toQuantity())); val live = launch(Dispatchers.Default) { r.live() }
        withTimeout(60_000) { while (r.store.now.data[w.id]?.balances?.get(eth.id) != eth.raw("1".toBigDecimal()) || r.store.now.data[w.id]!!.historyAt == 0L) delay(100) }; delay(3000)
        var redraws = 0; var spins = 0; val a = launch(Dispatchers.Default) { r.store.state.collect { redraws++ } }; val b = launch(Dispatchers.Default) { r.loadingActivity.collect { if (it) spins++ } }
        delay(30_000); println("## 30 s of silence: ${redraws - 1} redraws, $spins loads"); assertEquals(0, redraws - 1); assertEquals(0, spins)
        Http.rpc(listOf(fork!!), "anvil_setBalance", params(me, eth.raw("2.5".toBigDecimal()).toQuantity())); val t = System.currentTimeMillis()
        withTimeout(20_000) { while (r.store.now.data[w.id]!!.balances[eth.id] != eth.raw("2.5".toBigDecimal())) delay(50) }; println("## new money seen after ${System.currentTimeMillis() - t} ms"); a.cancel(); b.cancel(); live.cancelAndJoin()
    }

    /** The node takes the payment and hangs up before answering; the payment must still be in the history, also after a restart. */
    @Test fun paymentSurvivesALostAnswer() = runBlocking {
        Assume.assumeTrue(fork != null); var cut = 0
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); s.executor = java.util.concurrent.Executors.newCachedThreadPool()
        s.createContext("/") { x -> val body = x.requestBody.readBytes(); val c = URI(fork!!).toURL().openConnection() as HttpURLConnection; c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("content-type", "application/json"); c.outputStream.use { it.write(body) }
            val out = c.inputStream.readBytes(); if (String(body).contains("eth_sendRawTransaction")) { cut++; x.close() } else { x.sendResponseHeaders(200, out.size.toLong()); x.responseBody.use { it.write(out) } } }
        s.start(); val dir = Files.createTempDirectory("hs").toFile(); val r = repo(dir)
        try {
            r.vault.create("482915"); val w = r.addMnemonic("t", Mnemonic.generate(), true); val me = w.address(Net.ETHEREUM)!!; r.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to "http://127.0.0.1:${s.address.port}")) }
            Http.rpc(listOf(fork!!), "anvil_setBalance", params(me, eth.raw("3".toBigDecimal()).toQuantity())); r.store.walletData(w.id) { d -> runBlocking { d.copy(balances = r.balances(w, Net.ETHEREUM)) } }
            val before = r.evm.balances(Net.ETHEREUM, friend, listOf(eth)).values.first()
            val i = SendInput(w, eth, friend, eth.raw("0.25".toBigDecimal())); val t = r.send(i, r.quote(i)[1]); println("## cut $cut times, hash ${t.hash}"); assertTrue(cut > 0)
            withTimeout(60_000) { while (r.store.now.data[w.id]!!.activity.first { it.id == t.id }.status != TxStatus.OK) delay(200) }
            assertEquals(before + i.amount, r.evm.balances(Net.ETHEREUM, friend, listOf(eth)).values.first())
            assertFalse(r.evm.missing(Net.ETHEREUM, t.hash, me, t.evm!!.nonce)); assertTrue(r.evm.missing(Net.ETHEREUM, "0x" + "ab".repeat(32), me, t.evm.nonce + 1))
            r.store.save(); assertEquals(TxStatus.OK, Store(File(dir, "state.json"), CoroutineScope(Dispatchers.Default)).now.data[w.id]!!.activity.first { it.id == t.id }.status)
        } finally { s.stop(0) }
    }

    /** The screen closes right after the button is pressed. */
    @Test fun paymentSurvivesAClosedScreen() = runBlocking {
        Assume.assumeTrue(fork != null); val r = repo(); r.vault.create("482915"); val w = r.addMnemonic("t", Mnemonic.generate(), true); val me = w.address(Net.ETHEREUM)!!; r.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to fork!!)) }
        Http.rpc(listOf(fork!!), "anvil_setBalance", params(me, eth.raw("3".toBigDecimal()).toQuantity())); r.store.walletData(w.id) { d -> runBlocking { d.copy(balances = r.balances(w, Net.ETHEREUM)) } }
        var sent = 0
        for (ms in listOf(5L, 20L, 40L, 80L, 160L)) {
            val i = SendInput(w, eth, friend, eth.raw("0.01".toBigDecimal())); val f = r.quote(i)[1]; val screen = CoroutineScope(Job() + Dispatchers.Default); screen.launch { r.send(i, f) }; delay(ms); screen.cancel(); delay(1500)
            val onChain = r.evm.balances(Net.ETHEREUM, friend, listOf(eth)); val nonce = r.evm.nonce(Net.ETHEREUM, me); val listed = r.store.now.data[w.id]!!.activity.count { it.kind == TxKind.SEND }
            println("## closed after $ms ms: sent $nonce, in history $listed, $onChain"); assertEquals(nonce.toInt(), listed); sent = listed; r.store.walletData(w.id) { d -> runBlocking { d.copy(balances = r.balances(w, Net.ETHEREUM)) } }
        }
        assertTrue(sent > 0)
    }
}
