package ua.skhovok.wallet

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.Fmt
import java.io.File
import java.math.BigInteger
import java.nio.file.Files

/** Attacks tried during the security audit of 26.12.2026. Each of them once worked, or would have hurt if it did. */
class AuditTest {
    private val me = "0x9858EfFD232B4033E47d90003D41EC34EcaEda94"

    // ------------------------------------------------ links and numbers
    /** A page could freeze or close the app with one link: an amount with a billion zeros. */
    @Test(timeout = 5000) fun hugeAmountInLink() {
        val l = PaymentLink.parse("bitcoin:bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4a?amount=1e999999999"); assertNull(l!!.amount)
        assertNull(PaymentLink.parse("bitcoin:bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4a?amount=-5")!!.amount); assertEquals("0.05", PaymentLink.parse("bitcoin:bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4a?amount=0.05")!!.amount)
        assertNull(Fmt.parse("1e999999999")); assertNull(Fmt.parse("9".repeat(200))); assertEquals("1234.5", Fmt.parse("1 234,5")!!.toPlainString()); assertEquals("0.5", Fmt.parse(",5")!!.toPlainString()); assertEquals("5", Fmt.parse("5,")!!.toPlainString())
    }
    @Test(timeout = 5000) fun hugeNumberInTypedData() {
        val j = """{"types":{"A":[{"name":"x","type":"uint256"}]},"primaryType":"A","domain":{},"message":{"x":"1e999999999"}}"""; assertThrows(Exception::class.java) { TypedData(j).hash() }; Unit
    }

    /** Bitcoin addresses of the future have no rules yet: whoever comes first may spend what lies there. */
    @Test fun bitcoinKinds() {
        for (a in listOf("1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2", "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy", "bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4a", "bc1p5cyxnuxmeuwuvkwfem96lqzszd02n6xdcjrs20cac6yqjjwudpxqkedrcr")) assertEquals(a, Addresses.normalize(Family.BTC, a))
        for (a in listOf("bc1sw50qgdz25j", "bc1zw508d6qejxtdg4y5r3zarvaryvaxxpcs", "bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kw508d6qejxtdg4y5r3zarvary0c5xw7kt5nd6y", "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx", "bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4b")) assertNull(a, Addresses.normalize(Family.BTC, a))
    }

    // ------------------------------------------------ what a site shows and what is signed
    /** "setApprovalForAll" with a flag of 256 is a yes for an old contract and was read as a no. */
    @Test fun dirtyFlag() {
        val op = "1231deb6f5749ef6ce6943a275a1d3e7486f4eae"; val d = ("a22cb465" + "0".repeat(24) + op + "0".repeat(61) + "100").unhex(); val c = Abi.describe(d) as Abi.Call.ApproveAll; assertTrue(c.on)
    }

    /** The site adds a harmless field that no type mentions: it would be shown, and something else signed. */
    @Test fun unsignedFieldsAreNotShown() {
        val d = TypedData("""{"types":{"Permit":[{"name":"owner","type":"address"},{"name":"spender","type":"address"},{"name":"value","type":"uint256"},{"name":"more","type":"Extra[]"}],"Extra":[{"name":"a","type":"uint256"}]},"primaryType":"Permit","domain":{"chainId":1,"verifyingContract":"0xa0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"},
            "message":{"note":"Just a login, nothing is spent","owner":"$me","spender":"0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE","value":"5","more":[{"a":"1","b":"hidden"}]}}""")
        assertFalse("login" in d.signed.toString()); assertFalse("hidden" in d.signed.toString()); assertTrue("spender" in d.signed.toString()); assertTrue(d.spends); assertEquals("0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48", d.contract)
    }
    /** A permission to spend hidden one level deeper, under an innocent name on top. */
    @Test fun nestedPermission() {
        assertTrue(TypedData("""{"types":{"Login":[{"name":"x","type":"Inner"}],"Inner":[{"name":"spender","type":"address"}]},"primaryType":"Login","domain":{},"message":{"x":{"spender":"$me"}}}""").spends)
        assertFalse(TypedData("""{"types":{"Login":[{"name":"text","type":"string"}],"Permit":[{"name":"spender","type":"address"}]},"primaryType":"Login","domain":{},"message":{"text":"hi"}}""").spends)
    }
    @Test fun textThatTurnsAround() { assertTrue("Pay \u202E001 to me".isSly()); assertFalse("Привіт 👨‍👩‍👧, світе".isSly()); assertEquals("USDC", "US\u200BD\u202EC\n".tidy()) }
    @Test fun permit2IsRead() {
        val tok = "a0b86991c6218b36c1d19d4a2e9eb0ce3606eb48"; val sp = "1231deb6f5749ef6ce6943a275a1d3e7486f4eae"; fun w(s: String) = s.padStart(64, '0')
        val c = Abi.describe(("87517c45" + w(tok) + w(sp) + w("f".repeat(40)) + w("ffffffffffff")).unhex()) as Abi.Call.Approve; assertTrue(c.unlimited); assertTrue(c.token.equals("0x$tok", true)); assertTrue(c.spender.equals("0x$sp", true))
    }

    // ------------------------------------------------ rehearsal
    private fun topic(a: String) = "0x" + a.removePrefix("0x").lowercase().padStart(64, '0')
    private fun log(at: String, data: BigInteger, vararg t: String) = buildJsonObject { put("address", at); putJsonArray("topics") { t.forEach { add(it) } }; put("data", "0x" + data.toString(16).padStart(64, '0')) }
    private fun calls(vararg l: JsonObject) = listOf(buildJsonObject { put("status", "0x1"); putJsonArray("logs") { l.forEach { add(it) } } })
    private val coin = "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"; private val usdc = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDC" }; private val thief = "0x1111111111111111111111111111111111111111"
    private val move = "0xddf252ad1be2c89b69c2b068fc378daa952ba7f163c4a11628f55a4df523b3ef"; private val approval = keccak256("Approval(address,address,uint256)".toByteArray()).hex(true)
    @Test fun promises() {
        val w = Wallet("1", "", WalletKind.MNEMONIC, mapOf(Family.EVM to me)); val eth = Net.ETHEREUM.native; val sum = BigInteger("200000000000000000"); val router = Catalog.LIFI_ROUTER
        fun act(v: BigInteger = sum) = EvmAction(w, EvmCall(Net.ETHEREUM, router, v, ByteArray(4)), TxKind.SWAP, eth, sum, usdc, 300_000_000.toBigInteger(), promise = Promise(299_000_000.toBigInteger(), false))
        fun ok(vararg l: JsonObject) = act().promise!!.kept(act(), Rehearsal.read(calls(*l), me))
        val gives = log(coin, sum, move, topic(me), topic(router)); fun gets(n: Long, to: String = me) = log(usdc.address!!, n.toBigInteger(), move, topic(router), topic(to))
        assertTrue(ok(gives, gets(300_000_000))); assertFalse("too little", ok(gives, gets(200_000_000))); assertFalse("to somebody else", ok(gives, gets(300_000_000, thief))); assertFalse("more ether than agreed", ok(gives, gives, gets(300_000_000)))
        val dai = Catalog.tokens.first { it.symbol == "DAI" }; assertFalse("another token leaves too", ok(gives, gets(300_000_000), log(dai.address!!, BigInteger.TEN, move, topic(me), topic(thief))))
        assertFalse("a stranger gets a permission", ok(gives, gets(300_000_000), log(usdc.address!!, Abi.MAX, approval, topic(me), topic(thief)))); assertFalse("a collectible leaves", ok(gives, gets(300_000_000), log(dai.address!!, BigInteger.ZERO, move, topic(me), topic(thief), topic("0x5"))))
    }

    // ------------------------------------------------ exchange
    private val answers by lazy { Json.parseToJsonElement(javaClass.getResource("/lifi.json")!!.readText()).jsonArray }
    private fun token(t: JsonElement): Asset { val net = Net.byChainId(t["chainId"].long!!)!!; val a = t["address"].str!!; return if (a == TokenLists.ZERO) net.native else Asset(net, a, t["symbol"].str!!, "", t["decimals"].long!!.toInt()) }
    private fun read(r: JsonElement) = SwapApi.read(r, token(r["action"]["fromToken"]!!), token(r["action"]["toToken"]!!), r["action"]["fromAmount"].str!!.toBigInteger(), "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", .5)
    private fun JsonElement.with(path: String, v: String): JsonElement { val k = path.substringBefore('.'); val o = this as JsonObject; return JsonObject(o + (k to if ('.' in path) o.getValue(k).with(path.substringAfter('.'), v) else JsonPrimitive(v))) }
    /** 42 real answers of LI.FI: all are taken and all are understood. Then each is spoiled in every way a broken-in server would. */
    @Test fun spoiledQuotes() {
        assertTrue(answers.size > 35); for (r in answers) { val q = read(r); assertFalse(r["tool"].str, q.promise.must); val d = r["transactionRequest"]["data"].str!!; val v = r["transactionRequest"]["value"].str!!.hexToBig()
            fun no(why: String, x: JsonElement) { try { read(x) } catch (e: IllegalStateException) { return }; fail("${r["tool"].str}: $why") }
            no("takes the whole balance", r.with("transactionRequest.value", (v + BigInteger.TEN.pow(18)).toQuantity())); no("another recipient", r.with("transactionRequest.data", d.replace("d8da6bf26964af9d7eed9e03e53415d37aa96045", thief.drop(2)))); no("another contract", r.with("transactionRequest.to", thief))
            no("minimum of one", r.with("estimate.toAmountMin", "1")); no("another network", r.with("transactionRequest.chainId", "5")); if (!q.from.isNative) no("permission for another", r.with("estimate.approvalAddress", thief))
            if (q.from.net == q.to.net) { val w = d.indexOf("d8da6bf26964af9d7eed9e03e53415d37aa96045") + 40; no("a minimum of nothing inside the call", r.with("transactionRequest.data", d.take(w) + "0".repeat(63) + "1" + d.drop(w + 64))); assertTrue("an unknown function needs a rehearsal", read(r.with("transactionRequest.data", "0xdeadbeef" + d.drop(10))).promise.must) } }
    }

    /** Skhovok's own share goes to one address and is never more than was said, whatever the answer claims. */
    @Test fun share() { val r = answers.first(); val all = r["action"]["fromAmount"].str!!.toBigInteger(); assertEquals(BigInteger.ZERO, read(r).ours)
        fun with(sum: BigInteger, who: String?): JsonElement { val e = r["estimate"] as JsonObject; val part = buildJsonObject { put("name", "Distributions"); put("amount", sum.toString()); put("included", true); putJsonObject("feeSplit") { putJsonArray("recipients") { if (who != null) addJsonObject { put("walletAddress", who); put("fee", sum.toString()) } } } }; return JsonObject((r as JsonObject) + ("estimate" to JsonObject(e + ("feeCosts" to JsonArray(e["feeCosts"].list + part))))) }
        val half = all * BigInteger.valueOf(5) / BigInteger.valueOf(1000); assertEquals(half, read(with(half, Cut.to)).ours); assertEquals(half, read(with(half, Cut.to.lowercase())).ours)
        for ((why, x) in listOf("more than was said" to with(half + BigInteger.TEN, Cut.to), "to somebody else" to with(half, thief), "to nobody named" to with(half, null))) assertThrows(why, IllegalStateException::class.java) { read(x) }
        assertEquals("0x191CDE9c53Bb227b69B99Efc9BaeB9a27e6147c9", Cut.to); assertEquals(2.91, Atelier.left(300, Cut.PICTURE), 0.0); assertEquals(3.0, Atelier.left(300, 0), 0.0) }

    // ------------------------------------------------ nodes that lie
    /** The node names the program that will get the owner's signature on Solana. A made-up one could empty the account. */
    @Test fun solanaProgram() { assertThrows(WalletError.BadRecipient::class.java) { tokenProgram("Evi1111111111111111111111111111111111111111") }; assertThrows(WalletError.BadRecipient::class.java) { tokenProgram(null) }; assertEquals(Solana.TOKEN, tokenProgram(Solana.TOKEN)) }
    private fun node(answer: (String) -> String): String { val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0); s.createContext("/") { x -> val b = answer(x.requestBody.reader().readText()).toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; s.start(); return "http://127.0.0.1:${s.address.port}/" }
    private fun says(a: String) = """{"jsonrpc":"2.0","id":1,"result":"${topic(a)}"}"""
    @Test fun ensNeedsAgreement() = runBlocking {
        val good = node { says(me) }; val bad = node { says(thief) }; assertEquals(me, EvmChain { listOf(good, good) }.resolveEns("anna.eth")); assertNull("nodes disagree", EvmChain { listOf(good, bad) }.resolveEns("anna.eth")); assertNull("a Cyrillic letter", EvmChain { listOf(good) }.resolveEns("аnna.eth"))
        assertEquals("a dead node is no reason to stop", me, EvmChain { listOf("http://127.0.0.1:1/", good) }.resolveEns("anna.eth"))
    }
    @Test fun endlessAnswer() = runBlocking { val u = node { "x".repeat(300_000) }; assertThrows(java.io.IOException::class.java) { runBlocking { Http.text(u, limit = 100_000) } }; assertEquals(300_000, Http.text(u).length) }

    // ------------------------------------------------ PIN
    /** Moving the phone's clock forward must not buy new guesses. */
    @Test fun clockDoesNotHelpGuessing() = runBlocking {
        val f = File(Files.createTempDirectory("a").toFile(), "v"); val k = MemoryKeys(); val v = Vault(f, k); v.create("482915"); v.lock(); repeat(5) { v.unlock("11111$it") }; assertTrue(v.unlock("482915") is PinResult.Wait)
        // The state left by 1.14.1 is taken over with its pause.
        val old = json.parseToJsonElement(f.readText()).jsonObject; f.writeText(JsonObject(old - setOf("pause", "since", "boot") + ("waitUntil" to JsonPrimitive(1))).toString()); assertTrue("the end of the pause passed long ago by the clock", Vault(f, k).unlock("482915") is PinResult.Wait)
    }
    /** A damaged file with the keys must not be written over by a new wallet. */
    @Test fun damagedVaultIsKept() = runBlocking {
        val dir = Files.createTempDirectory("a").toFile(); val f = File(dir, "v"); val k = MemoryKeys(); Vault(f, k).create("482915"); val half = f.readText().dropLast(20); f.writeText(half); Vault(f, k).create("731406")
        assertTrue(dir.listFiles()!!.any { it.readText() == half })
    }

    // ------------------------------------------------ wallets
    private fun repo(dir: File, k: MemoryKeys = MemoryKeys()) = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()).let { s -> Repo(File(dir, "l"), Store(File(dir, "s"), s), Vault(File(dir, "v"), k), s, File(dir, "w"), k) }
    private val words = "legal winner thank year wave sausage worth useful legal winner thank yellow".split(" ")
    @Test fun lostListIsRebuilt() = runBlocking {
        val dir = Files.createTempDirectory("a").toFile(); val k = MemoryKeys(); val r = repo(dir, k); r.vault.create("482915"); val w = r.addMnemonic("Мій", words, true); r.store.save(); assertEquals(0, r.rescue())
        File(dir, "s").delete(); File(dir, "s.bak").delete(); val again = repo(dir, k); assertTrue(again.store.now.wallets.isEmpty()); assertEquals(PinResult.Ok, again.vault.unlock("482915")); assertEquals(1, again.rescue()); assertEquals(w.addresses, again.store.now.wallet!!.addresses); assertEquals(words, again.vault.get(w.id).words)
    }
    /** A "backup" from a stranger: his address next to your phrase, so that you top up him. */
    @Test fun forgedBackup() = runBlocking {
        val r = repo(Files.createTempDirectory("a").toFile()); r.vault.create("482915"); r.restore(Backup.Content(listOf(Backup.Item(Wallet("x", "Мій", WalletKind.MNEMONIC, mapOf(Family.EVM to thief)), Secret(words = words)))))
        assertEquals(KeySet.fromMnemonic(words).addresses(), r.store.now.wallet!!.addresses)
    }
    @Test fun tokenToItself() = runBlocking {
        val r = repo(Files.createTempDirectory("a").toFile()); r.vault.create("482915"); val w = r.addMnemonic("Мій", words, true); r.store.walletData(w.id) { it.copy(balances = mapOf(usdc.id to BigInteger.TEN, Net.ETHEREUM.native.id to BigInteger.TEN.pow(18))) }; val fee = Fee(Speed.NORMAL, BigInteger.ONE, BigInteger.ONE, 1)
        assertThrows(WalletError.BadRecipient::class.java) { r.verify(SendInput(w, usdc, usdc.address!!.lowercase(), BigInteger.ONE), fee) }; r.verify(SendInput(w, usdc, thief, BigInteger.ONE), fee)
    }
}
