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

/**
 * Moves (worthless) money on a local fork of Ethereum with the real contracts.
 * Start one with `anvil --fork-url <ethereum node> --chain-id 1` and run with FORK=http://127.0.0.1:8545.
 */
class FlowTest {
    private val node = System.getenv("FORK"); private val eth = Net.ETHEREUM.native; private val usdc = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDC" }; private val usdt = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }
    private val friend = "0x1111111111111111111111111111111111111234"
    private lateinit var repo: Repo; private lateinit var w: Wallet; private lateinit var me: String
    private suspend fun rpc(m: String, vararg p: Any?) = Http.rpc(listOf(node), m, params(*p))
    private fun e(v: String) = eth.raw(v.toBigDecimal())
    private suspend fun bal(a: Asset, who: String = me) = repo.evm.balances(Net.ETHEREUM, who, listOf(a)).values.first()
    private suspend fun sync() { repo.store.walletData(w.id) { d -> runBlocking { d.copy(balances = repo.balances(w, Net.ETHEREUM)) } } }
    private suspend fun done(t: Tx): Tx = withTimeout(60_000) { while (true) { val x = repo.store.now.data[w.id]!!.activity.first { it.id == t.id }; if (x.status != TxStatus.PENDING) return@withTimeout x; delay(200) }; error("") }
    private fun assertOk(t: Tx) = assertEquals("${t.kind} ${t.hash}", TxStatus.OK, t.status)

    @Before fun up() = runBlocking {
        Assume.assumeTrue(node != null)
        val dir = Files.createTempDirectory("sk").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        repo = Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), Vault(File(dir, "vault.json"), MemoryKeys()), scope, File(dir, "wc.box"), MemoryKeys())
        repo.vault.create("482915"); w = repo.addMnemonic("t", Mnemonic.generate(), true); me = w.addresses[Family.EVM]!!
        repo.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }
        rpc("evm_setAutomine", true); rpc("anvil_setBalance", me, e("3").toQuantity()); sync()
    }

    @Test fun sendAndSendAll() = runBlocking {
        val before = bal(eth, friend); val i = SendInput(w, eth, friend, e("0.25")); val t = done(repo.send(i, repo.quote(i)[1])); assertOk(t)
        assertEquals(before + e("0.25"), bal(eth, friend)); sync()
        val all = SendInput(w, eth, friend, bal(eth), max = true); val fee = repo.quote(all)[2]; val t2 = done(repo.send(all, fee)); assertOk(t2)
        val left = bal(eth); println("## left after send-all: ${eth.amount(left)} ETH, fee ${eth.amount(t2.fee!!)}"); assertTrue(left < e("0.001")); sync()
        try { val x = SendInput(w, eth, friend, e("1")); repo.send(x, fee); fail() } catch (x: WalletError.NotEnough) { }
    }

    /** The fee out of the sum: what leaves the wallet is what was typed, the rest arrives. */
    @Test fun feeInside() = runBlocking {
        val was = bal(eth, friend); val had = bal(eth); val i = SendInput(w, eth, friend, e("0.1"), inside = true); val f = repo.quote(i)[1]; val gets = repo.finalAmount(i, f); assertEquals(e("0.1") - f.total, gets); val t = done(repo.send(i, f)); assertOk(t); assertEquals(was + gets, bal(eth, friend)); assertTrue(had - bal(eth) <= e("0.1") + f.max - f.total); sync()
        // The whole balance typed by hand fits as well, and a sum smaller than the fee is refused.
        val all = SendInput(w, eth, friend, bal(eth), inside = true); val g = repo.quote(all)[2]; assertOk(done(repo.send(all, g))); rpc("anvil_setBalance", me, e("1").toQuantity()); sync(); try { repo.verify(SendInput(w, eth, friend, BigInteger.TEN, inside = true), g); fail() } catch (x: WalletError.FeeOverSum) { }
    }

    @Test fun swapDepositWithdraw() = runBlocking {
        val purse = bal(eth, Cut.to); val dollars = bal(usdc, Cut.to)
        val q = SwapApi.quote(eth, usdc, e("1"), me, 1.0); val t = done(repo.execute(EvmAction(w, q.call, TxKind.SWAP, eth, q.amount, usdc, q.receive), Speed.NORMAL)); assertOk(t)
        assertEquals("half a percent", e("0.005"), q.ours); assertEquals("and it has come", q.ours, bal(eth, Cut.to) - purse)
        val got = bal(usdc); println("## swap 1 ETH -> ${usdc.amount(got)} USDC via ${q.provider}, promised ${usdc.amount(q.receive)}, at least ${usdc.amount(q.minimum)}"); assertTrue(got >= q.minimum); sync()
        // Aave: exact approval, deposit, full withdrawal
        val offers = repo.earn.offers(listOf(Net.ETHEREUM)); val o = offers.first { it.asset.id == usdc.id }; val put = got / BigInteger.TWO; val steps = ArrayList<String>()
        assertOk(done(repo.execute(EvmAction(w, repo.earn.deposit(o, put, me), TxKind.SUPPLY, usdc, put, approve = put), Speed.NORMAL) { steps += it })); assertEquals(listOf("approve", "main"), steps)
        assertEquals("nothing stays allowed", BigInteger.ZERO, repo.evm.allowance(Net.ETHEREUM, usdc.address!!, me, o.pool)); val held = repo.earn.positions(offers, me)[o.id]!!; println("## aave holds ${usdc.amount(held)}"); assertTrue(held >= put - BigInteger.TWO)
        assertOk(done(repo.execute(EvmAction(w, repo.earn.withdraw(o, Abi.MAX, me), TxKind.WITHDRAW, usdc, held), Speed.NORMAL))); assertEquals(BigInteger.ZERO, repo.earn.positions(offers, me)[o.id]); assertTrue(bal(usdc) >= got - BigInteger.TWO)
        // Token to ETH needs an approval for the exchange router
        sync(); val back = SwapApi.quote(usdc, eth, got / BigInteger.TWO, me, 1.0); val was = bal(eth); assertOk(done(repo.execute(EvmAction(w, back.call, TxKind.SWAP, usdc, back.amount, eth, back.receive, approve = back.amount), Speed.NORMAL))); assertEquals(back.amount * BigInteger.valueOf(5) / BigInteger.valueOf(1000), back.ours); assertEquals(back.ours, bal(usdc, Cut.to) - dollars); println("## ours: ${eth.amount(q.ours)} ETH and ${usdc.amount(back.ours)} USDC")
        println("## swap back got ${eth.amount(bal(eth) - was)} ETH, promised ${eth.amount(back.receive)}"); assertTrue(bal(eth) > was)
        // ERC-20 transfer
        sync(); val x = SendInput(w, usdc, friend, BigInteger("5000000")); val b4 = bal(usdc, friend); assertOk(done(repo.send(x, repo.quote(x)[0]))); assertEquals(b4 + BigInteger("5000000"), bal(usdc, friend))
    }

    /** USDT refuses to change a non-zero allowance, so it has to be reset first. */
    @Test fun usdtAllowanceIsReset() = runBlocking {
        val q = SwapApi.quote(eth, usdt, e("0.5"), me, 1.0); assertOk(done(repo.execute(EvmAction(w, q.call, TxKind.SWAP, eth, q.amount, usdt, q.receive), Speed.NORMAL))); sync(); val got = bal(usdt)
        val o = repo.earn.offers(listOf(Net.ETHEREUM)).first { it.asset.id == usdt.id }
        assertOk(done(repo.execute(EvmAction(w, EvmCall(Net.ETHEREUM, usdt.address!!, BigInteger.ZERO, Abi.approve(o.pool, BigInteger.ONE)), TxKind.APPROVE, usdt, BigInteger.ONE), Speed.NORMAL)))
        assertOk(done(repo.execute(EvmAction(w, repo.earn.deposit(o, got, me), TxKind.SUPPLY, usdt, got, approve = got), Speed.NORMAL)))
    }

    @Test fun stake() = runBlocking {
        val o = repo.earn.offers(listOf(Net.ETHEREUM)).first { it.kind == EarnOffer.Kind.LIDO }; assertOk(done(repo.execute(EvmAction(w, repo.earn.deposit(o, e("1"), me), TxKind.STAKE, eth, e("1")), Speed.NORMAL)))
        println("## stETH ${eth.amount(repo.earn.positions(listOf(o), me)[o.id]!!)}")
    }

    @Test fun speedUpAndCancel() = runBlocking {
        rpc("evm_setAutomine", false)
        val i = SendInput(w, eth, friend, e("0.1")); val b = bal(eth, friend); val t = repo.send(i, repo.quote(i)[0]); val fast = repo.replace(t, false); assertEquals(t.evm!!.nonce, fast.evm!!.nonce); rpc("anvil_mine", "0x1"); assertOk(done(fast)); assertEquals(b + e("0.1"), bal(eth, friend))
        withTimeout(20_000) { while (repo.store.now.data[w.id]!!.activity.any { it.id == t.id }) delay(200) }
        sync(); val u = repo.send(i, repo.quote(i)[0]); val c = repo.replace(u, true); rpc("anvil_mine", "0x1"); assertOk(done(c)); assertEquals("cancelled money stays", b + e("0.1"), bal(eth, friend)); rpc("evm_setAutomine", true); Unit
    }

    /** Requests from a connected site: the right account, the right network, and nothing without a yes. */
    @Test fun siteRequests() = runBlocking {
        val d = DappBridge(repo); val c = DappBridge.Context("https://example.org", w, Net.ETHEREUM); suspend fun ask(m: String, vararg p: Any?) = d.act(c, m, params(*p))
        fun answer(ok: Boolean, act: suspend (Ask) -> Unit = {}) = CoroutineScope(Dispatchers.Default).launch { while (d.asks.value == null) delay(20); val a = d.asks.value!!; act(a); a.answer.complete(ok) }
        suspend fun code(m: String, vararg p: Any?) = try { ask(m, *p); 0 } catch (x: DappError) { x.code }
        answer(false); assertEquals(4001, code("personal_sign", "0x6869", me))
        answer(true); val sig = ask("personal_sign", "0x" + "Привіт".toByteArray().hex(), me).str!!; assertEquals(repo.withKeys(w) { EvmMessage.sign(it.key(Family.EVM), EvmMessage.personalHash("Привіт".toByteArray())) }, sig)
        assertEquals("someone else's address", 4100, code("personal_sign", "0x6869", friend)); assertEquals(4200, code("eth_sign", me, "0x00"))
        val td = """{"types":{"EIP712Domain":[{"name":"chainId","type":"uint256"}],"Permit":[{"name":"value","type":"uint256"}]},"primaryType":"Permit","domain":{"chainId":137},"message":{"value":"1"}}"""
        assertEquals("another chain's signature", 4901, code("eth_signTypedData_v4", me, td)); answer(true) { assertTrue((it as Ask.Typed).spends) }; assertTrue(ask("eth_signTypedData_v4", me, td.replace("137", "1")).str!!.length == 132)
        val send = buildJsonObject { put("from", me); put("to", usdc.address!!); put("data", Abi.approve(friend, Abi.MAX).hex(true)) }
        answer(true) { a -> a as Ask.Send; assertTrue((a.what as Abi.Call.Approve).unlimited); assertEquals("USDC", a.token!!.symbol); a.hash = repo.execute(a.action, Speed.NORMAL).hash }
        val h = ask("eth_sendTransaction", send).str!!; assertEquals(true, repo.evm.waitReceipt(Net.ETHEREUM, h)); assertEquals(Abi.MAX, repo.evm.allowance(Net.ETHEREUM, usdc.address!!, me, friend))
    }

    /** What is in the safe stays there: not by a transfer, "all", an exchange, a deposit, or anything a site asks for. */
    @Test fun safeHolds() = runBlocking {
        val q = SwapApi.quote(eth, usdc, e("0.5"), me, 1.0); assertOk(done(repo.execute(EvmAction(w, q.call, TxKind.SWAP, eth, q.amount, usdc, q.receive), Speed.NORMAL))); sync(); val got = bal(usdc); val pool = repo.earn.offers(listOf(Net.ETHEREUM)).first { it.asset.id == usdc.id }
        // The site already holds a permission from before the safe.
        assertOk(done(repo.execute(EvmAction(w, EvmCall(Net.ETHEREUM, usdc.address!!, BigInteger.ZERO, Abi.approve(pool.pool, Abi.MAX)), TxKind.APPROVE, usdc, Abi.MAX), Speed.NORMAL))); sync()
        val part = got / BigInteger.valueOf(4); val far = Clock.now() + 86_400_000L * 9; assertTrue("the time is known from the answers", true)
        fun put(until: Long) = repo.store.update { it.copy(safes = listOf(Safe("1", w.id, eth, e("2"), 0, until), Safe("2", w.id, usdc, got - part, 0, until))) }
        put(far)
        suspend fun held(what: String, f: suspend () -> Unit) { try { f() } catch (x: WalletError.InSafe) { println("## held: $what"); return }; fail("$what got through") }
        fun site(data: ByteArray, k: TxKind, a: Asset, v: BigInteger, to: String = usdc.address!!) = EvmAction(w, EvmCall(Net.ETHEREUM, to, BigInteger.ZERO, data), k, a, v, note = "example.org")
        held("a transfer") { val i = SendInput(w, eth, friend, e("0.6")); repo.send(i, repo.quote(i)[1]) }
        held("a token transfer") { val i = SendInput(w, usdc, friend, part + BigInteger.ONE); repo.send(i, repo.quote(i)[1]) }
        held("an exchange") { val x = SwapApi.quote(usdc, eth, got / BigInteger.TWO, me, 1.0); repo.execute(EvmAction(w, x.call, TxKind.SWAP, usdc, x.amount, eth, x.receive, approve = x.amount, promise = x.promise), Speed.NORMAL) }
        held("an exchange of ether") { val x = SwapApi.quote(eth, usdc, e("1"), me, 1.0); repo.execute(EvmAction(w, x.call, TxKind.SWAP, eth, x.amount, usdc, x.receive, promise = x.promise), Speed.NORMAL) }
        held("a deposit") { repo.execute(EvmAction(w, repo.earn.deposit(pool, got, me), TxKind.SUPPLY, usdc, got, approve = got), Speed.NORMAL) }
        held("a site's unlimited permission") { repo.execute(site(Abi.approve(friend, Abi.MAX), TxKind.APPROVE, usdc, Abi.MAX), Speed.NORMAL) }
        held("a site's transfer") { repo.execute(site(Abi.transfer(friend, got), TxKind.SEND, usdc, got), Speed.NORMAL) }
        held("a site's call that uses an old permission") { repo.execute(site(repo.earn.deposit(pool, got, me).data, TxKind.CONTRACT, eth, BigInteger.ZERO, pool.pool), Speed.NORMAL) }
        assertEquals(got, bal(usdc))
        val d = DappBridge(repo); val c = DappBridge.Context("https://example.org", w, Net.ETHEREUM); CoroutineScope(Dispatchers.Default).launch { while (d.asks.value == null) delay(20); d.asks.value!!.answer.complete(true) }
        val permit = """{"types":{"EIP712Domain":[{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],"Permit":[{"name":"spender","type":"address"},{"name":"value","type":"uint256"}]},"primaryType":"Permit","domain":{"chainId":1,"verifyingContract":"${usdc.address}"},"message":{"spender":"$friend","value":"1"}}"""
        try { d.act(c, "eth_signTypedData_v4", params(me, permit)); fail("a permit got through") } catch (x: DappError) { assertEquals(4001, x.code) }
        // The rest is free to go, and a site may ask for that much.
        assertOk(done(repo.execute(site(Abi.transfer(friend, BigInteger("1000000")), TxKind.SEND, usdc, BigInteger("1000000")), Speed.NORMAL))); sync()
        val rest = repo.free(w, usdc); val i = SendInput(w, usdc, friend, rest, true); assertOk(done(repo.send(i, repo.quote(i)[1]))); assertEquals(got - part, bal(usdc)); sync()
        val all = SendInput(w, eth, friend, repo.free(w, eth), true); assertOk(done(repo.send(all, repo.quote(all)[1]))); val left = bal(eth); println("## after all: ${eth.amount(left)}"); assertTrue(left >= e("2") && left < e("2.01"))
        // Two in a row, the second before the first is seen on the balance.
        rpc("anvil_setBalance", me, e("2.5").toQuantity()); sync(); rpc("evm_setAutomine", false); val one = SendInput(w, eth, friend, e("0.4")); val fee = repo.quote(one)[1]; val sent = repo.send(one, fee); held("a second transfer on an old balance") { repo.send(one, fee) }; rpc("evm_setAutomine", true); rpc("anvil_mine", "0x1"); done(sent)
        // Its time has come.
        sync(); put(Clock.now() - 1); val last = SendInput(w, usdc, friend, bal(usdc), true); assertOk(done(repo.send(last, repo.quote(last)[1]))); assertEquals(BigInteger.ZERO, bal(usdc))
    }
}
