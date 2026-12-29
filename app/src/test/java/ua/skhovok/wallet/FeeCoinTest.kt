package ua.skhovok.wallet

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger
import java.nio.file.Files

/** Coins for fees out of other coins. With LIVE=1 also against the real servers and contracts; nothing is ever bought there, because the wallets are empty. */
class FeeCoinTest {
    private val w = Wallet("a", "t", WalletKind.MNEMONIC, mapOf(Family.EVM to "0x" + "11".repeat(20), Family.SOL to "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM", Family.TRON to "TJRabPrwbZy45sbavfcjinPJC18kjpRTv8", Family.BTC to "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"))
    private fun coin(n: Net, s: String) = if (n.symbol == s) n.native else Catalog.tokens.first { it.net == n && it.symbol == s }
    private val prices: Map<String, Price> = (Catalog.tokens + Net.entries.map { it.native }).mapNotNull { it.priceKey }.associateWith { Price(1.0) } + mapOf(Net.ETHEREUM.native.priceKey!! to Price(1600.0), Net.TRON.native.priceKey!! to Price(.3), Net.SOLANA.native.priceKey!! to Price(125.0), Net.BITCOIN.native.priceKey!! to Price(60000.0))
    private fun state(vararg b: Pair<Asset, String>, x: Wallet = w) = AppState(wallets = listOf(x), data = mapOf("a" to WalletData(Net.entries.associate { it.native.id to BigInteger.ZERO } + b.associate { (a, v) -> a.id to a.raw(v.toBigDecimal()) })), prices = prices)
    private fun ways(s: AppState, to: Net, ids: Map<String, String> = emptyMap()) = FeeCoin.sources(s, w, to, ids).map { it.asset.symbol + "@" + it.asset.net.name + ":" + it.way.name }

    @Test fun findsTheWay() {
        assertEquals("the same network, signed", listOf("USDC@BASE:SIGN"), ways(state(coin(Net.BASE, "USDC") to "41"), Net.BASE)); assertEquals(listOf("USDT@POLYGON:SIGN"), ways(state(coin(Net.POLYGON, "USDT") to "2"), Net.POLYGON)); assertEquals(listOf("USDC@SOLANA:JUPITER"), ways(state(coin(Net.SOLANA, "USDC") to "20"), Net.SOLANA))
        assertEquals("TRON does not take its fee in anything else", emptyList<String>(), ways(state(coin(Net.TRON, "USDT") to "500"), Net.TRON)); assertEquals("nor does BNB", emptyList<String>(), ways(state(coin(Net.BNB, "USDT") to "500"), Net.BNB))
        assertEquals("a token that cannot leave its network is no help", emptyList<String>(), ways(state(coin(Net.AVALANCHE, "USDC") to "41"), Net.TRON)); assertEquals("dollars that pay for their own way", listOf("USDC@BASE:MOVE"), ways(state(coin(Net.BASE, "USDC") to "41"), Net.TRON)); assertEquals(listOf("USDC@BASE:MOVE"), ways(state(coin(Net.BASE, "USDC") to "41", Net.BASE.native to "0.0004"), Net.TRON))
        assertEquals("own network first, bitcoin last", listOf("USDC@BASE:SIGN", "SOL@SOLANA:MOVE", "BTC@BITCOIN:MOVE"), ways(state(coin(Net.BASE, "USDC") to "3", Net.SOLANA.native to "0.1", Net.BITCOIN.native to "0.01"), Net.BASE))
        assertEquals("too little", emptyList<String>(), ways(state(coin(Net.BASE, "USDC") to "0.49"), Net.BASE)); assertEquals("a dear network takes more", emptyList<String>(), ways(state(coin(Net.ETHEREUM, "USDC") to "2.9"), Net.ETHEREUM))
        assertTrue("a watched address signs nothing", FeeCoin.sources(state(coin(Net.BASE, "USDC") to "41"), w.copy(kind = WalletKind.WATCH), Net.BASE).isEmpty()); assertTrue("a coin of unknown worth", FeeCoin.sources(state(coin(Net.BASE, "cbBTC") to "1").copy(prices = emptyMap()), w, Net.BASE).isEmpty())
        assertTrue("an unlisted coin is dropped once the list is known", ways(state(Net.SOLANA.native to "1"), Net.TRON, mapOf("x" to "y")).isEmpty())
    }
    @Test fun seesWhatIsStuck() {
        val s = state(coin(Net.TRON, "USDT") to "50", coin(Net.AVALANCHE, "USDC") to "10", Net.TRON.native to "3"); assertEquals("3 TRX do not send USDT", listOf(Net.TRON, Net.AVALANCHE), FeeCoin.gaps(s, w).map { it.native.net })
        assertEquals(listOf(Net.AVALANCHE), FeeCoin.gaps(state(coin(Net.TRON, "USDT") to "50", coin(Net.AVALANCHE, "USDC") to "10", Net.TRON.native to "20"), w).map { it.native.net })
        run { val u = coin(Net.ETHEREUM, "USDT"); val st = state(u to "3.5"); assertTrue("what is all in the safe needs no fee", FeeCoin.gaps(st.copy(safes = listOf(Safe("1", w.id, u, u.raw("3.5".toBigDecimal()), 0, Clock.now() + 86_400_000L))), w).isEmpty()) }
        assertTrue("dollars pay the fee themselves", FeeCoin.gaps(state(coin(Net.ETHEREUM, "USDT") to "3.5", coin(Net.BASE, "USDC") to "10"), w).isEmpty())
    }
    @Test fun sums() {
        fun x(a: Asset, v: String, to: Net) = FeeCoin.sources(state(a to v, a.net.native.takeIf { !a.isNative && to != a.net }?.let { it to "1" } ?: (a to v)), w, to).first()
        val usdc = coin(Net.BASE, "USDC")
        assertEquals(listOf(1.0, 2.0, 5.0), FeeCoin.sums(x(usdc, "41", Net.BASE), Net.BASE)); assertEquals(listOf(1.0), FeeCoin.sums(x(usdc, "1.5", Net.BASE), Net.BASE)); assertEquals(listOf(.6), FeeCoin.sums(x(usdc, "0.6", Net.BASE), Net.BASE)); assertEquals(listOf(3.0, 5.0, 10.0), FeeCoin.sums(x(usdc, "41", Net.TRON), Net.TRON))
        val s = state(usdc to "0.612345"); val y = FeeCoin.sources(s, w, Net.BASE).first(); assertEquals("all of it, to the last digit", BigInteger("612345"), FeeCoin.raw(s, y, FeeCoin.sums(y, Net.BASE)[0])); val t = state(usdc to "41"); assertEquals(BigInteger("2000000"), FeeCoin.raw(t, FeeCoin.sources(t, w, Net.BASE).first(), 2.0))
    }
    @Test fun priceIsCheckedAgainstOurOwn() {
        val s = state(); val u = coin(Net.BASE, "USDC"); val e = Net.BASE.native; fun f(give: String, get: String, st: AppState = s) = FeeCoin.fair(st, u, u.raw(give.toBigDecimal()), e, e.raw(get.toBigDecimal()))
        assertTrue(f("2", "0.00123")); assertFalse(f("2", "0.0009")); assertFalse("too much at once", f("27", "0.0168")); assertFalse(f("2", "0.00123", s.copy(prices = emptyMap()))); assertFalse(f("0.5", "0.0001"))
    }

    // ---- a transaction that someone else pays for

    private val sample = Json.parseToJsonElement(javaClass.getResource("/jupiter-gasless.json")!!.readText()).jsonObject; private val me = sample["me"]!!.jsonPrimitive.content; private val raw = java.util.Base64.getDecoder().decode(sample["transaction"]!!.jsonPrimitive.content)
    private fun refused(why: String, t: Solana.Parsed, who: String = me) { try { Solana.sponsored(t, who); fail(why) } catch (e: IllegalStateException) { } }
    private fun Solana.Parsed.with(keys: List<String> = this.keys, steps: List<Solana.Step> = this.steps, signers: Int = this.signers) = Solana.Parsed(signers, keys, steps, message, slots)
    @Test fun readsTheRealOne() {
        val t = Solana.read(raw); val tip = Solana.sponsored(t, me); println("## tip $tip steps ${t.steps.map { it.program?.take(5) }}"); assertTrue(tip in 1..5_000_000)
        val seed = ByteArray(32) { 7 }; val s = Solana.signSecond(raw, t, seed); assertArrayEquals("only the second signature changes", raw.copyOf(65) + raw.copyOfRange(129, raw.size), s.copyOf(65) + s.copyOfRange(129, s.size)); assertFalse(s.contentEquals(raw))
    }
    @Test fun refusesEverythingElse() {
        val t = Solana.read(raw); fun at(p: String) = t.steps.indexOfFirst { it.program == p }
        fun change(i: Int, f: (Solana.Step) -> Solana.Step?) = t.with(steps = t.steps.mapIndexedNotNull { n, s -> if (n == i) f(s) else s })
        val pay = at(Solana.SYSTEM); val close = at(Solana.TOKEN); val mine = t.keys.indexOf(me); val other = t.keys.indices.first { it > 1 }
        refused("another owner", t, "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM"); refused("I pay the fee", t.with(keys = listOf(t.keys[1], t.keys[0]) + t.keys.drop(2))); refused("a third signer", t.with(signers = 3))
        refused("money to a stranger", change(pay) { Solana.Step(it.program, listOf(mine, other), it.data) }); refused("another system step", change(pay) { Solana.Step(it.program, it.accounts, it.data.copyOf().also { d -> d[0] = 1 }) }); refused("two payments", t.with(steps = t.steps + t.steps[pay])); refused("a huge payment", change(pay) { Solana.Step(it.program, it.accounts, it.data.copyOf().also { d -> d[11] = 1 }) })
        refused("closed into a stranger", change(close) { Solana.Step(it.program, listOf(it.accounts[0], 0, mine), it.data) }); refused("closes another account", change(close) { Solana.Step(it.program, listOf(other, mine, mine), it.data) })
        for (op in listOf(3, 4, 6, 12, 13)) refused("token step $op", change(close) { Solana.Step(it.program, it.accounts, byteArrayOf(op.toByte()) + ByteArray(8) { 1 }) }); refused("the newer token program", change(close) { Solana.Step(Solana.TOKEN_2022, it.accounts, it.data) })
        refused("an unknown program", t.with(steps = t.steps + Solana.Step(me, emptyList(), ByteArray(0)))); refused("a program out of a table", t.with(steps = t.steps + Solana.Step(null, emptyList(), ByteArray(0)))); refused("no swap", t.with(steps = t.steps.filter { it.program?.startsWith("JUP6") != true })); refused("two swaps", t.with(steps = t.steps + t.steps.first { it.program?.startsWith("JUP6") == true }))
        for (bad in listOf(raw + 0, raw.copyOf(raw.size - 1), ByteArray(0), raw.copyOf(66))) try { Solana.read(bad); fail("read ${bad.size}") } catch (e: IllegalStateException) { }
        // Whatever a byte turns into, the reader answers or refuses; it never hangs or runs out of bounds.
        val r = java.util.Random(5); repeat(20_000) { val b = raw.copyOf(); repeat(1 + r.nextInt(4)) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }; try { Solana.sponsored(Solana.read(b), me) } catch (e: IllegalStateException) { } }
    }

    // ---- the real servers

    private fun live() = Assume.assumeTrue(System.getenv("LIVE") == "1")
    private fun repo(): Repo { val dir = Files.createTempDirectory("fc").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val vault = Vault(File(dir, "vault.json"), MemoryKeys()); runBlocking { vault.create("482915") }; return Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), vault, scope, File(dir, "wc.box"), MemoryKeys()).also { r -> r.store.update { it.copy(prices = prices) } } }
    /** What the permit is signed for is compared with what the contract itself answers. */
    @Test fun permitsMatchTheContracts() = runBlocking { live(); val evm = EvmChain { it.rpc }
        for (a in Gasless.tokens) { val d = TypedData(Gasless.permitData(a, BigInteger.ONE, w.address(a.net)!!, BigInteger.ZERO, 1).replace("\"primaryType\":\"Permit\"", "\"primaryType\":\"EIP712Domain\"")).hash()
            val sep = evm.call(a.net, a.address!!, keccak256("DOMAIN_SEPARATOR()".toByteArray()).copyOf(4)); assertArrayEquals(a.id, keccak256(byteArrayOf(0x19, 1) + sep), d); println("## ${a.symbol} ${a.net} ok") } }
    /** Each server reads the order, finds the right signer and stops only at the empty balance. The contract has taken the permit by then. */
    @Test fun serversAcceptTheSignature() = runBlocking { live(); val r = repo(); val x = r.addMnemonic("t", Mnemonic.generate(), true)
        for (a in Gasless.tokens) { val amount = a.raw((if (a.symbol == "cbBTC") "0.0001" else if (a.symbol == "ARB") "30" else if (a.net == Net.ETHEREUM) "5" else "2").toBigDecimal()); val o = Gasless.offer(a, amount, x.address(a.net)!!); val e = try { Gasless.place(r, x, a, amount, o.minimum); null } catch (e: HttpError) { e }
            println("## ${a.symbol} ${a.net} gets ${o.receive} min ${o.minimum} fee ${o.fee}: ${e?.message}"); assertTrue(e!!.message!!.contains("InsufficientBalance")) } }
    @Test fun exchangeBetweenNetworks() = runBlocking { live(); val r = repo(); FeeCoin.learn(); val known = FeeCoin.known.value; println("## knows ${known.size}: ${known.keys}"); assertTrue(Net.entries.filter { !it.test }.all { it.native.id in known })
        val rich = r.addWatch("w", Family.EVM, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045").let { v -> v.copy(addresses = w.addresses + v.addresses) }; r.store.walletData(rich.id) { it.copy(balances = Net.entries.associate { n -> n.native.id to BigInteger.TEN.pow(17) }) }
        for ((from, to) in listOf(Net.BASE to Net.TRON, Net.ETHEREUM to Net.SOLANA, Net.ARBITRUM to Net.POLYGON)) { val a = from.native; val amount = a.raw("0.003".toBigDecimal()); val d = try { FeeCoin.offer(r, rich, FeeCoin.Source(a, FeeCoin.Way.MOVE, amount * BigInteger.TEN, 48.0), to, amount) } catch (e: FeeCoin.Poor) { println("## $from $to poor"); continue }
            println("## $from $to gets ${d.to.amount(d.receive)} ${d.to.symbol} min ${d.to.amount(d.least)} in ${d.seconds}s to ${d.send!!.to} fee ${d.fee!!.total}"); assertEquals(from.family, Addresses.detect(d.send!!.to)); assertEquals(FeeCoin.State.WAITING, FeeCoin.state(r, FeeJob("a", to, FeeCoin.Way.MOVE, d.send!!.to, System.currentTimeMillis() + 60_000, a.id))) } }
    /** The trial run on a real node, for a real owner of USDC, without his signature. */
    @Test fun trialRun() = runBlocking { live(); val usdc = coin(Net.SOLANA, "USDC"); val sol = SolChain { it.rpc }; var ok = 0
        for (amount in listOf(10_500_000L)) { val o = Http.get("https://api.jup.ag/swap/v2/order?inputMint=${usdc.address}&outputMint=${Solana.WRAPPED}&amount=$amount&taker=$me&excludeRouters=jupiterz"); if (o["gasless"].toString() != "true" || o["transaction"].str.isNullOrEmpty()) { println("## not now: ${o["gasless"]} ${o["errorMessage"]}"); continue }
            val b = java.util.Base64.getDecoder().decode(o["transaction"].str); val tip = BigInteger.valueOf(Solana.sponsored(Solana.read(b), me)); val least = o["otherAmountThreshold"].str!!.toBigInteger() - tip; sol.sponsored(b, me, usdc.address!!, BigInteger.valueOf(amount), least); ok++; println("## $amount → at least $least, tip $tip")
            try { sol.sponsored(b, me, usdc.address!!, BigInteger.valueOf(amount - 1), least); fail("took more than agreed") } catch (e: IllegalStateException) { println("## ${e.message}") }
            try { sol.sponsored(b, me, usdc.address!!, BigInteger.valueOf(amount), least * BigInteger.TWO); fail("gave less than agreed") } catch (e: IllegalStateException) { println("## ${e.message}") } }
        assertTrue(ok > 0) }
}
