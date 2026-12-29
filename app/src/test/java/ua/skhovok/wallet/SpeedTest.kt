package ua.skhovok.wallet

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.Fmt
import ua.skhovok.wallet.ui.appLang
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** What keeps the screen from waiting. */
class SpeedTest {
    /** A node that answers after [ms]; it counts how often it was asked. */
    private inner class Node(ms: Long, code: Int = 200, answer: String = """{"jsonrpc":"2.0","id":1,"result":"0x$ms"}""") { val asked = AtomicInteger(); private val pool = Executors.newCachedThreadPool()
        private val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = pool; createContext("/") { x -> asked.incrementAndGet(); try { x.requestBody.readBytes(); Thread.sleep(ms); val b = answer.toByteArray(); x.sendResponseHeaders(code, b.size.toLong()); x.responseBody.use { it.write(b) } } catch (_: Exception) { } }; start() }
        val url = "http://127.0.0.1:${s.address.port}"; init { open += { s.stop(0); pool.shutdownNow() } } }
    private val open = ArrayList<() -> Unit>(); @After fun close() = open.forEach { it() }
    private fun <T> timed(f: suspend () -> T): Pair<T, Long> { val t = System.nanoTime(); val r = runBlocking { f() }; return r to (System.nanoTime() - t) / 1_000_000 }

    @Test fun `a silent node does not hold anybody up`() { val slow = Node(9_000); val quick = Node(5); val (r, ms) = timed { Http.rpc(listOf(slow.url, quick.url), "eth_blockNumber", params()) }; println("## silent first node: $ms ms"); assertEquals("0x5", r.str); assertTrue("$ms", ms < 3_500) }
    @Test fun `a quick node is the only one asked`() { val a = Node(300); val b = Node(1); assertEquals("0x300", timed { Http.rpc(listOf(a.url, b.url), "eth_blockNumber", params()) }.first.str); assertEquals(0, b.asked.get()) }
    @Test fun `a broken node hands over at once`() { val bad = Node(1, 503, "down"); val good = Node(7); val (r, ms) = timed { Http.rpc(listOf(bad.url, good.url), "eth_blockNumber", params()) }; assertEquals("0x7", r.str); assertTrue("$ms", ms < 1_500)
        val junk = Node(1, 200, "<html>"); assertEquals("0x7", timed { Http.rpc(listOf(junk.url, good.url), "eth_blockNumber", params()) }.first.str); assertThrows(IOException::class.java) { runBlocking { Http.rpc(listOf(bad.url, junk.url), "eth_blockNumber", params()) } } }
    @Test fun `a refusal by the network is an answer, a refusal by the node is not`() { val no = Node(1, 200, """{"error":{"message":"execution reverted: no","data":"0x"}}"""); val busy = Node(1, 200, """{"error":{"message":"rate limit"}}"""); val good = Node(7)
        assertTrue(assertThrows(RpcError::class.java) { runBlocking { Http.rpc(listOf(no.url, good.url), "eth_call", params()) } }.message!!.contains("reverted")); assertEquals(0, good.asked.get()); assertEquals("0x7", timed { Http.rpc(listOf(busy.url, good.url), "eth_call", params()) }.first.str) }
    /** Two nodes given the same payment is no harm to the money, but the second would complain about a repeated number and it would look like a failure. */
    @Test fun `a payment is never handed to two nodes at once`() { for (m in listOf("eth_sendRawTransaction", "sendTransaction")) { val slow = Node(2_600); val other = Node(1); assertEquals("0x2600", timed { Http.rpc(listOf(slow.url, other.url), m, params("0x")) }.first.str); assertEquals(m, 0, other.asked.get()) } }
    @Test fun `a person's own node is not abandoned early`() { val own = Node(2_600); val a = Node(1); val b = Node(1); assertEquals("0x2600", timed { Http.rpc(listOf(own.url, a.url, b.url), "eth_blockNumber", params()) }.first.str); assertEquals(0, a.asked.get() + b.asked.get()) }
    @Test fun `whoever stops waiting is let go`() { val slow = Node(8_000); val (_, ms) = timed { withTimeoutOrNull(200) { Http.get(slow.url) } }; assertTrue("$ms", ms < 1_500) }

    /** A long answer has to be read somewhere, only not on the thread that asked: on a phone that one draws the screen. */
    @Test fun `long answers are not read by the one who asks`() { val big = buildJsonObject { putJsonArray("a") { repeat(60_000) { add(buildJsonObject { put("name", "coin $it"); put("n", it) }) } } }.toString(); val n = Node(1, 200, big); val one = Executors.newSingleThreadExecutor(); open += { one.shutdownNow() }
        val free = AtomicInteger(); runBlocking(one.asCoroutineDispatcher()) { val tick = launch { while (true) { delay(5); free.incrementAndGet() } }; var held = 0L; val watch = launch { var last = System.nanoTime(); while (true) { delay(1); val t = System.nanoTime(); held = maxOf(held, (t - last) / 1_000_000); last = t } }
            val r = Http.get(n.url); tick.cancel(); watch.cancel(); assertEquals(60_000, r["a"].list.size); println("## ${big.length / 1024} KB read, the asking thread was held for $held ms at most"); assertTrue("$held", held < 120) } }

    @Test fun `numbers and dates stay the same when their tools are shared`() { val was = appLang; try { for (l in listOf(Lang.UK, Lang.EN, Lang.DE, Lang.JA, Lang.UK)) { appLang = l; val c = if (l.comma) "," else "."; assertEquals(l.name, "12${c}35", Fmt.money(12.3456, "USD").filter { it.isDigit() || it in ",." }); assertTrue(Fmt.price(43210.4, "USD").contains("43") && !Fmt.price(43210.4, "USD").contains("00$c")); assertEquals(5, Fmt.time(1_700_000_000_000).length) }
        appLang = Lang.UK; val a = Fmt.day(1_700_000_000_000); appLang = Lang.DE; val b = Fmt.day(1_700_000_000_000); assertNotEquals(a, b); appLang = Lang.UK; assertEquals(a, Fmt.day(1_700_000_000_000))
        val want = (1..300).map { Fmt.money(it * 1.37, "UAH") }; val pool = Executors.newFixedThreadPool(8); open += { pool.shutdownNow() }; (1..40).map { pool.submit<List<String>> { (1..300).map { Fmt.money(it * 1.37, "UAH") } } }.forEach { assertEquals(want, it.get()) } } finally { appLang = was } }

    @Test fun `a state is written once and its spare copy is always whole`() { val d = Files.createTempDirectory("st").toFile(); val f = File(d, "s"); val sc = CoroutineScope(Job()); open += { sc.cancel() }; val s = Store(f, sc)
        s.settings { it.copy(currency = "EUR") }; s.save(); val at = f.lastModified(); f.setLastModified(at - 5_000); s.save(); assertEquals("nothing changed, nothing written", at - 5_000, f.lastModified()); s.settings { it.copy(currency = "PLN") }; s.save()
        assertEquals("PLN", Store(f, sc).now.settings.currency); assertTrue(File(d, "s.bak").readText().contains("EUR")); f.writeText("{broken"); val t = Store(f, sc); assertEquals("EUR", t.now.settings.currency); t.settings { it.copy(currency = "GBP") }; t.save(); assertTrue("a damaged file never becomes the spare one", File(d, "s.bak").readText().contains("EUR")); assertEquals("GBP", Store(f, sc).now.settings.currency) }

    @Test fun `lists of a state are made once, and a new state makes its own`() { val w = Wallet("1", "а", WalletKind.WATCH, mapOf(Family.EVM to "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")); val s = AppState(wallets = listOf(w)); assertSame(s.holdings(w), s.holdings(w)); val id = Net.BASE.native.id; assertTrue(s.holdings(w).none { it.asset.id == id })
        val t = s.copy(data = mapOf("1" to WalletData(balances = mapOf(id to java.math.BigInteger.TEN)))); assertTrue(t.holdings(w).any { it.asset.id == id }); assertEquals(s, json.decodeFromString<AppState>(json.encodeToString(s))); assertFalse(json.encodeToString(s).contains("held")) }

    @Test fun `lists of tokens and lines of prices come from the phone the second time`() { Assume.assumeTrue(System.getenv("LIVE") != null); val d = Files.createTempDirectory("tk").toFile()
        val (a, first) = timed { TokenLists(d).of(Net.ETHEREUM) }; val (b, again) = timed { TokenLists(d).of(Net.ETHEREUM) }; println("## tokens ${a.size}: $first ms, then $again ms, ${File(d, "list-ETHEREUM.json").length() / 1024} KB kept"); assertEquals(a.map { it.asset }, b.map { it.asset }); assertTrue(a.size > 300)
        val m = MarketApi(d); val (x, t1) = timed { m.chart("coingecko:bitcoin", Span.DAY) }; val (y, t2) = timed { MarketApi(d).chart("coingecko:bitcoin", Span.DAY) }; println("## line ${x.size}: $t1 ms, then $t2 ms"); assertEquals(x, y); assertTrue(x.size > 20); assertEquals(x, runBlocking { MarketApi(d).lastChart("coingecko:bitcoin", Span.DAY) }); assertNull(runBlocking { MarketApi(d).lastChart("coingecko:bitcoin", Span.YEAR) }) }

    /** The companion made on the phone has to be the one the build tools make. DM=<their file>, APK=<the APK>. */
    @Test fun `the code list is translated the way Android expects`() { val apk = System.getenv("APK"); Assume.assumeTrue(apk != null); val to = File.createTempFile("code", ".dm"); assertTrue(androidx.profileinstaller.Ahead.write(File(apk!!), to)); fun all(f: File) = java.util.zip.ZipFile(f).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).readBytes().toList() } }
        System.getenv("OUT")?.let { to.copyTo(File(it), true) }; val mine = all(to); val theirs = all(File(System.getenv("DM")!!)); println("## code list ${mine.mapValues { it.value.size }}"); assertEquals(theirs.keys, mine.keys); for (k in theirs.keys) assertEquals(k, theirs[k], mine[k]) }
}
