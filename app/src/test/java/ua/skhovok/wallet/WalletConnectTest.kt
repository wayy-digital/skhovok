package ua.skhovok.wallet

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger
import java.nio.file.Files

class WalletConnectTest {
    @Test fun links() {
        val t = "a".repeat(64); val u = "wc:$t@2?relay-protocol=irn&symKey=${"b".repeat(64)}"
        assertEquals(u, WalletConnect.link(" $u ")); assertEquals(u, WalletConnect.link("skhovok://wc?uri=" + java.net.URLEncoder.encode(u, "UTF-8"))); assertEquals("", WalletConnect.link("skhovok://wc?requestId=1&sessionTopic=x")); assertNull(WalletConnect.link("https://a.example")); assertNull(WalletConnect.link("0xabc"))
    }
    @Test fun envelopes() {
        val a = WcCrypto.random(32); val b = WcCrypto.random(32); val k = WcCrypto.sharedKey(a, WcCrypto.publicKey(b)); assertArrayEquals(k, WcCrypto.sharedKey(b, WcCrypto.publicKey(a)))
        val m = WcCrypto.seal(k, "Привіт"); assertEquals("Привіт", WcCrypto.open(k, m)); assertThrows(Exception::class.java) { WcCrypto.open(WcCrypto.random(32), m) }
    }
    @Test fun trust() {
        val site = Peer("Uniswap", "https://app.uniswap.org/x"); fun p(origin: String, verified: Boolean = true, scam: Boolean = false, id: String = "h", exp: Long = 100) = buildJsonObject { put("id", id); put("exp", exp); put("origin", origin); put("isVerified", verified); put("isScam", scam) }
        fun j(o: JsonObject?) = WalletConnect.judge(site, o, "h", 50)
        assertEquals(Trust.VERIFIED, j(p("https://app.uniswap.org"))); assertEquals(Trust.MISMATCH, j(p("https://app-uniswap.org"))); assertEquals(Trust.SCAM, j(p("https://app.uniswap.org", scam = true))); assertEquals(Trust.UNKNOWN, j(p("https://app.uniswap.org", verified = false)))
        assertEquals("another message's proof", Trust.UNKNOWN, j(p("https://app.uniswap.org", id = "z"))); assertEquals("stale", Trust.UNKNOWN, j(p("https://app.uniswap.org", exp = 10))); assertEquals(Trust.UNKNOWN, j(null))
    }

    /**
     * A real conversation over WalletConnect's relay with the official client acting as a site.
     * Needs WCDAPP=<path to dapp.js> and FORK=<local anvil fork>.
     */
    @Test fun conversation() = runBlocking {
        val script = System.getenv("WCDAPP"); val node = System.getenv("FORK"); Assume.assumeTrue(script != null && node != null)
        val dir = Files.createTempDirectory("wc").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val keys = MemoryKeys()
        fun open(vault: Vault, store: Store) = Repo(File(dir, "lists"), store, vault, scope, File(dir, "wc.box"), keys)
        val vault = Vault(File(dir, "vault.json"), keys); vault.create("482915"); val store = Store(File(dir, "state.json"), scope); val repo = open(vault, store)
        val w = repo.addMnemonic("t", Mnemonic.generate(), true); val me = w.addresses[Family.EVM]!!; repo.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }
        Http.rpc(listOf(node!!), "anvil_setBalance", params(me, "0x29a2241af62c0000"))
        val p = ProcessBuilder("node", script, dir.path, BuildConfig.WC_PROJECT_ID).redirectErrorStream(true).redirectOutput(File(dir, "log")).start()
        suspend fun get(k: String, s: Int = 60): String { val f = File(dir, k); repeat(s * 10) { if (f.exists()) return f.readText(); File(dir, "fatal").takeIf { it.exists() }?.let { error(it.readText()) }; delay(100) }; error("no $k; log: ${File(dir, "log").readText().take(800)}") }
        suspend fun <T : Any> StateFlow<T?>.next() = withTimeout(45_000) { filterNotNull().first() }
        try {
            val wc = repo.wc; wc.foreground(true)
            wc.pair(get("uri0")); wc.proposal.next().let { a -> println("## proposal ${a.peer} ${a.trust} ${a.nets}"); assertEquals("Тестовий сайт", a.peer.name); assertEquals("unknown networks are left out", listOf(Net.ETHEREUM, Net.POLYGON), a.nets); assertFalse(a.problem); a.answer.complete(null) }
            println("## rejected: ${get("rejected")}"); assertTrue(get("rejected").startsWith("5000")); wc.proposal.first { it == null }
            wc.pair(get("urib")); wc.proposal.next().let { a -> assertTrue(a.problem); a.answer.complete(w) }; println("## unsupported: ${get("unsupported")}"); assertTrue(get("unsupported").startsWith("5100")); wc.proposal.first { it == null }; assertTrue(wc.sessions.value.isEmpty())
            wc.pair(get("uri1")); wc.proposal.next().answer.complete(w); val s = json.parseToJsonElement(get("session")); println("## session $s"); assertEquals(listOf("eip155:1:$me", "eip155:137:$me"), s["accounts"].list.map { it.str }); assertEquals("Skhovok", s["peer"].str)
            wc.asks.next().let { a -> a as Ask.Message; assertEquals("Вхід на сайт", a.text); assertEquals(w.id, a.context!!.wallet.id); a.answer.complete(true) }; assertEquals("ok", get("sign")); wc.asks.first { it !is Ask.Message }
            wc.asks.next().let { a -> assertEquals("Order", (a as Ask.Typed).data.primaryType); a.answer.complete(true) }; assertEquals("ok", get("typed"))
            wc.asks.filterIsInstance<Ask.Message>().first().answer.complete(false); println("## refused: ${get("refused")}"); assertTrue("4001" in get("refused")); println("## unsafe: ${get("unsafe")}"); assertTrue("4200" in get("unsafe") || "eth_signTransaction" in get("unsafe"))
            withTimeout(45_000) { wc.asks.filterIsInstance<Ask.Send>().first() }.let { a -> assertEquals(BigInteger("100000000000000000"), a.action.call.value); a.hash = repo.execute(a.action, Speed.NORMAL).hash; a.answer.complete(true) }
            val h = get("tx"); println("## tx $h"); assertEquals(true, repo.evm.waitReceipt(Net.ETHEREUM, h)); assertEquals("ok", get("ping"))
            assertFalse("the session key is sealed on disk", wc.sessions.value[0].key in File(dir, "wc.box").readText())
            // The app is closed and opened again; the session has to survive.
            wc.stopNow(); val again = open(vault, store); again.wc.foreground(true); File(dir, "restarted").writeText("1")
            again.wc.asks.next().answer.complete(true); assertEquals("ok", get("again"))
            again.wc.disconnect(again.wc.sessions.value[0]); assertEquals("1", get("deleted")); assertTrue(again.wc.sessions.value.isEmpty())
            // This time the site leaves.
            File(dir, "second").writeText("1"); again.wc.pair(get("uri2")); again.wc.proposal.next().answer.complete(w); get("bye"); withTimeout(30_000) { again.wc.sessions.first { it.isEmpty() } }
            again.wc.pair(get("uri2")); println("## used code: ${withTimeout(40_000) { again.wc.pairing.first { it != null && it != Pairing.WAITING } }}")
        } finally { p.destroyForcibly(); scope.cancel() }
    }

    /** Answers a site opened in a real browser: takes the code from SITE_DIR/uri and signs one message. */
    @Test fun realSite() = runBlocking {
        val site = System.getenv("SITE_DIR"); Assume.assumeTrue(site != null); val dir = Files.createTempDirectory("wc").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val vault = Vault(File(dir, "vault.json"), MemoryKeys()); vault.create("482915")
        val repo = Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), vault, scope, File(dir, "wc.box"), MemoryKeys()); val w = repo.addMnemonic("t", Mnemonic.generate(), true); val f = File(site, "uri")
        withTimeout(120_000) { while (!f.exists()) delay(200) }; repo.wc.foreground(true); repo.wc.pair(f.readText()); val p = withTimeout(30_000) { repo.wc.proposal.filterNotNull().first() }
        println("## ${p.peer} trust=${p.trust} nets=${p.nets} problem=${p.problem}"); File(site, "address").writeText(w.addresses[Family.EVM]!!); p.answer.complete(w)
        withTimeout(20_000) { repo.wc.proposal.first { it == null } }; println("## sessions ${repo.wc.sessions.value.size} pairing=${repo.wc.pairing.value}")
        val a = withTimeoutOrNull(90_000) { repo.wc.asks.filterNotNull().first() }; println("## ask ${a?.javaClass?.simpleName} ${(a as? Ask.Message)?.text} trust=${a?.context?.trust}"); a?.answer?.complete(true); delay(8000); scope.cancel()
    }
}
