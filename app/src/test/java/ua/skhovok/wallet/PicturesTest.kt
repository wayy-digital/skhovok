package ua.skhovok.wallet

import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger
import java.nio.file.Files

/** Collections on the market and buying from them. On a fork: SHOP is the site's own code with the real OpenSea behind it, and the purchase goes through the real contracts. */
class PicturesTest {
    private val node = System.getenv("FORK"); private val stand = System.getenv("BUNDLER"); private val shop = System.getenv("SHOP"); private val eth = Net.ETHEREUM.native; private val usdt = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }
    private lateinit var repo: Repo; private lateinit var w: Wallet; private lateinit var me: String
    private suspend fun rpc(m: String, vararg p: Any?) = Http.rpc(listOf(node!!), m, params(*p))
    private suspend fun bal(a: Asset) = repo.evm.balances(Net.ETHEREUM, me, listOf(a)).values.first()
    private suspend fun sync() { val b = repo.balances(w, Net.ETHEREUM); repo.store.walletData(w.id) { it.copy(balances = b) } }
    private suspend fun done(t: Tx): Tx = withTimeout(60_000) { while (true) { val x = repo.store.now.data[w.id]!!.activity.first { it.id == t.id }; if (x.status != TxStatus.PENDING) return@withTimeout x; delay(200) }; error("") }
    private suspend fun owner(x: NftSale) = "0x" + rpc("eth_call", params(0).let { kotlinx.serialization.json.buildJsonObject { put("to", kotlinx.serialization.json.JsonPrimitive(x.contract)); put("data", kotlinx.serialization.json.JsonPrimitive("0x6352211e" + Abi.word(x.token).hex())) } }, "latest").str!!.takeLast(40)

    private fun fork(ether: String, dollars: String) = runBlocking { Assume.assumeTrue(node != null && stand != null && shop != null)
        val dir = Files.createTempDirectory("sk").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        repo = Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), Vault(File(dir, "vault.json"), MemoryKeys()), scope, File(dir, "wc.box"), MemoryKeys()); repo.vault.create("482915"); w = repo.addMnemonic("t", Mnemonic.generate(), true); me = w.addresses[Family.EVM]!!
        repo.refreshPrices(Payer.coins + Net.entries.map { it.native }); Payer.server = { stand!! }; Payer.forget(); Http.text("$stand/evil/-"); Http.text("$shop/evil/-"); repo.pictures.base = shop!!; repo.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }
        rpc("anvil_setBalance", me, eth.raw(ether.toBigDecimal()).toQuantity()); rpc("anvil_setStorageAt", usdt.address!!, keccak256(Abi.word(me) + Abi.word(BigInteger.TWO)).hex(true), Abi.word(usdt.raw(dollars.toBigDecimal())).hex(true)); sync() }
    @After fun back() { Payer.server = { "https://public.pimlico.io/v2/${it.chainId}/rpc" } }
    /** Every test buys one of its own: the fork remembers what is sold. */ private suspend fun cheap(n: Int): NftSale { repo.pictures.update(); val l = repo.pictures.list.value!!; println("## ${l.size} collections"); val k = l.filter { it.net == Net.ETHEREUM && it.usd > .5 }.minBy { it.usd }; val x = repo.pictures.shelf(k.id); println("## ${k.name}: ${x.items.size} on sale, ${x.past.size} prices"); return x.items[n] }

    @Test fun withEther() = runBlocking { fork("1", "0"); val x = cheap(0); assertEquals(listOf(eth), repo.pictures.payable(repo.store.now, w, x)); val d = repo.pictures.deal(repo, w, x, eth); println("## price ${x.price} ${x.coin}, pays ${eth.amount(d.action.amount)}")
        val (f, two) = repo.quote(d.action); assertFalse(two); assertNull(f[1].coin); val t = done(repo.execute(d.action, Speed.NORMAL, f[1])); assertEquals(TxStatus.OK, t.status); assertEquals(TxKind.BUY, t.kind); assertEquals(me.lowercase(), owner(x)); println("## fee ${eth.amount(t.fee!!)}"); assertEquals(eth.raw("1".toBigDecimal()) - d.action.amount - t.fee!!, bal(eth))
        // The same one again: it is not there any more.
        try { val again = repo.pictures.deal(repo, w, x, eth); repo.execute(again.action, Speed.NORMAL, f[1]); fail() } catch (e: WalletError) { println("## again: ${e::class.simpleName}") } }

    @Test fun withDollarsOnly() = runBlocking { fork("0", "40"); val x = cheap(3); assertEquals(listOf(usdt), repo.pictures.payable(repo.store.now, w, x)); val d = repo.pictures.deal(repo, w, x, usdt); println("## price ${x.price} ${x.coin} = ${x.usd(repo.store.now)}, pays ${usdt.amount(d.action.amount)} USDT")
        val (f, two) = repo.quote(d.action); assertFalse(two); assertEquals(usdt.id, f[1].coin!!.id); val t = done(repo.execute(d.action, Speed.NORMAL, f[1])); assertEquals(TxStatus.OK, t.status); assertEquals(me.lowercase(), owner(x)); println("## fee ${usdt.amount(t.fee!!)} USDT, left ${usdt.amount(bal(usdt))}")
        assertEquals(usdt.raw("40".toBigDecimal()) - d.action.amount - t.fee!!, bal(usdt)) }

    @Test fun dollarsAndEther() = runBlocking { fork("0.1", "40"); val x = cheap(6); val d = repo.pictures.deal(repo, w, x, usdt); val (f, two) = repo.quote(d.action); assertTrue(two); val t = done(repo.execute(d.action, Speed.NORMAL, f[1])); assertEquals(TxStatus.OK, t.status); assertEquals(me.lowercase(), owner(x)); assertEquals(usdt.raw("40".toBigDecimal()) - d.action.amount, bal(usdt)) }

    /** A shop that lies: nothing of it gets as far as a signature. */
    @Test fun liarsAreRefused() = runBlocking { fork("1", "40"); val x = cheap(9)
        for ((e, pay) in listOf("spender" to usdt, "sum" to usdt, "other" to usdt, "steal" to usdt, "steal" to eth, "wrong" to eth, "wrong" to usdt, "dear" to eth)) { Http.text("$shop/evil/$e"); try { repo.pictures.deal(repo, w, x, pay); fail("$e ${pay.symbol}") } catch (r: WalletError) { println("## $e ${pay.symbol}: ${r::class.simpleName}"); assertTrue(r is WalletError.Unclear || r is WalletError.Reverted || r is WalletError.Sold) } }
        assertEquals(eth.raw("1".toBigDecimal()), bal(eth)); assertEquals(usdt.raw("40".toBigDecimal()), bal(usdt)) }

    /** Whatever the server answers, only what makes sense is shown, and pictures come from OpenSea's store alone. */
    @Test fun onlySoundThings() = runBlocking { val a = "0x" + "ab".repeat(20); val h = "0x" + "cd".repeat(32)
        fun set(x: String) = """{"id":"a","name":"A","net":"ETHEREUM","contract":"$a","floor":1,"coin":"ETH","usd":5,"image":"https://i2c.seadn.io/x.png"$x}"""
        fun item(x: String) = """{"chain":"ethereum","contract":"$a","token":"7","hash":"$h","protocol":"$a","price":"1000000","decimals":6,"coin":"USDC","name":"n"$x}"""
        var list = ""; var items = ""; val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> val b = (if (x.requestURI.query.startsWith("set")) """{"month":[[1,2.5],[2,-1],["x",3]],"items":[$items]}""" else """{"list":[$list],"items":[${item(",\"set\":\"a\",\"image\":\"https://i2c.seadn.io/y.png\"")},${item(",\"token\":\"8\"")}]}""").toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; s.start()
        fun pictures(dir: File? = null) = Pictures(dir).also { it.base = "http://127.0.0.1:${s.address.port}" }
        try { list = listOf(set(""), set(",\"id\":\"b\",\"net\":\"TRON\""), set(",\"id\":\"c\",\"contract\":\"0x12\""), set(",\"id\":\"d\",\"usd\":-1"), set(",\"id\":\"e\",\"image\":\"https://evil.example/seadn.io/x.png\""), set(",\"id\":\"f\",\"image\":\"http://i2c.seadn.io/x.png\""), set(",\"id\":\"g\",\"name\":\"\\u202e\"")).joinToString(",")
            val dir = Files.createTempDirectory("sk").toFile(); val p = pictures(dir); p.update(); val l = p.list.value!!; assertEquals(listOf("a", "e", "f"), l.map { it.id }); assertNotNull(l[0].image); assertNull(l[1].image); assertNull(l[2].image); assertEquals("only what has a picture", listOf("7" to "a"), p.feed.value!!.map { it.token.toString() to it.set }); assertEquals("A", p.author("a")!!.name); assertNull(p.author("zz"))
            items = listOf(item(""), item(",\"chain\":\"solana\""), item(",\"price\":\"0\""), item(",\"token\":\"x\""), item(",\"hash\":\"0x1\""), item(",\"decimals\":99")).joinToString(","); val shelf = p.shelf("a"); assertEquals(1, shelf.items.size); assertEquals(1, shelf.past.size); assertEquals("1.000000", shelf.items[0].price.toPlainString()); assertEquals(1.0, shelf.items[0].usd(AppState())!!, 0.0); assertNull(shelf.items[0].copy(coin = "SCAM").usd(AppState()))
            // Without a connection the last list is there; without that either, it says so.
            s.stop(0); val again = pictures(dir); again.update(); assertEquals(3, again.list.value!!.size); assertEquals(1, again.feed.value!!.size); try { pictures().update(); fail() } catch (e: java.io.IOException) { } } finally { s.stop(0) } }
}
