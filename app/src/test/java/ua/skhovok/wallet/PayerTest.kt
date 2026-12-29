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
 * A wallet with dollars and not a drop of the network's coin. On a fork: BUNDLER is a local stand-in for the service that pays the network,
 * working through the real contracts. With LIVE=1 the real service is asked what a payment would cost, without sending anything.
 */
class PayerTest {
    private val node = System.getenv("FORK"); private val stand = System.getenv("BUNDLER"); private val eth = Net.ETHEREUM.native
    private fun coin(n: Net, s: String) = Catalog.tokens.first { it.net == n && it.symbol == s }
    private val usdt = coin(Net.ETHEREUM, "USDT"); private val usdc = coin(Net.ETHEREUM, "USDC"); private val friend = "0x1111111111111111111111111111111111111234"
    private lateinit var repo: Repo; private lateinit var w: Wallet; private lateinit var me: String
    private suspend fun rpc(m: String, vararg p: Any?) = Http.rpc(listOf(node!!), m, params(*p))
    private suspend fun bal(a: Asset, who: String = me) = repo.evm.balances(Net.ETHEREUM, who, listOf(a)).values.first()
    private suspend fun sync() { val b = repo.balances(w, Net.ETHEREUM); repo.store.walletData(w.id) { it.copy(balances = b) } }
    private suspend fun done(t: Tx): Tx = withTimeout(60_000) { while (true) { val x = repo.store.now.data[w.id]!!.activity.first { it.id == t.id }; if (x.status != TxStatus.PENDING) return@withTimeout x; delay(200) }; error("") }
    private fun d(v: String) = usdt.raw(v.toBigDecimal())
    private suspend fun give(a: Asset, slot: Long, v: BigInteger) { rpc("anvil_setStorageAt", a.address!!, keccak256(Abi.word(me) + Abi.word(BigInteger.valueOf(slot))).hex(true), Abi.word(v).hex(true)) }
    private suspend fun evil(x: String) { Payer.forget(); Http.text("$stand/evil/$x") }

    private fun make() = runBlocking {
        val dir = Files.createTempDirectory("sk").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        repo = Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), Vault(File(dir, "vault.json"), MemoryKeys()), scope, File(dir, "wc.box"), MemoryKeys())
        repo.vault.create("482915"); w = repo.addMnemonic("t", Mnemonic.generate(), true); me = w.addresses[Family.EVM]!!
        repo.refreshPrices(Payer.coins + Net.entries.map { it.native })
    }
    private suspend fun fork(sum: String = "10") { Assume.assumeTrue(node != null && stand != null); make(); Payer.server = { stand!! }; evil("-"); repo.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }; rpc("anvil_setBalance", me, "0x0"); give(usdt, 2, d(sum)); sync() }
    @After fun back() { Payer.server = { "https://public.pimlico.io/v2/${it.chainId}/rpc" }; if (stand != null) runBlocking { evil("-") } }

    @Test fun sendsWithoutEther() = runBlocking { fork()
        assertEquals(BigInteger.ZERO, bal(eth)); assertTrue(FeeCoin.gaps(repo.store.now, w).isEmpty()); val i = SendInput(w, usdt, friend, d("3"), inside = true); val was = bal(usdt, friend)
        val fee = repo.quote(i)[1]; assertEquals(usdt.id, fee.coin!!.id); val gets = repo.finalAmount(i, fee); println("## fee ${usdt.amount(fee.total)} at most ${usdt.amount(fee.max)}, arrives ${usdt.amount(gets)}")
        assertEquals(d("3") - fee.total, gets); val t = done(repo.send(i, fee)); assertEquals(TxStatus.OK, t.status); assertEquals(was + gets, bal(usdt, friend)); assertEquals(usdt.id, t.feeCoin.id); assertNotEquals("the network's number is known", t.op, t.hash)
        val left = bal(usdt); println("## paid ${usdt.amount(t.fee!!)}"); assertEquals("every unit is accounted for", d("10") - gets - t.fee!!, left); assertTrue(t.fee!! <= fee.max && t.fee!!.signum() > 0); assertEquals(BigInteger.ZERO, bal(eth))
        // The second time the address is already set up, and the rest of the old approval is cleared first.
        sync(); val all = SendInput(w, usdt, friend, left, max = true, inside = true); val f2 = repo.quote(all)[0]; val g2 = repo.finalAmount(all, f2); assertEquals(left - f2.max, g2); val t2 = done(repo.send(all, f2)); assertEquals(TxStatus.OK, t2.status)
        assertEquals(left - g2 - t2.fee!!, bal(usdt)); println("## second ${usdt.amount(t2.fee!!)}, left after all ${usdt.amount(bal(usdt))}")
        // What an explorer shows under the real number does not double it.
        assertEquals(2, repo.store.now.data[w.id]!!.activity.size)
        // On top of the sum, exactly.
        give(usdt, 2, d("10")); sync(); val x = SendInput(w, usdt, friend, d("4")); val b = bal(usdt, friend); assertEquals(TxStatus.OK, done(repo.send(x, repo.quote(x)[2])).status); assertEquals(b + d("4"), bal(usdt, friend))
        // Ether that comes in later is received and spent as before.
        rpc("anvil_setBalance", me, eth.raw("1".toBigDecimal()).toQuantity()); sync(); val y = SendInput(w, eth, friend, eth.raw("0.1".toBigDecimal())); val fy = repo.quote(y)[1]; assertNull(fy.coin); assertEquals(TxStatus.OK, done(repo.send(y, fy)).status)
        sync(); val z = SendInput(w, usdt, friend, d("1")); assertNull("with ether the fee is the usual one", repo.quote(z)[1].coin)
    }

    @Test fun swapsWithoutEther() = runBlocking { fork("100"); val keep = repo.keep(w, usdt); assertTrue(keep.signum() > 0); println("## keeps ${usdt.amount(keep)}"); val sum = d("100") - keep
        val q = SwapApi.quote(usdt, eth, sum, me, 1.0); val a = EvmAction(w, q.call, TxKind.SWAP, usdt, q.amount, eth, q.receive, approve = q.amount, promise = q.promise); println("## by ${q.provider}"); val (f, twice) = repo.quote(a); assertFalse(twice); assertEquals(usdt.id, f[1].coin!!.id)
        val t = done(repo.execute(a, Speed.NORMAL, f[1])); assertEquals(TxStatus.OK, t.status); println("## swapped for ${eth.amount(bal(eth))} ETH, fee ${usdt.amount(t.fee!!)}"); assertTrue(bal(eth) >= q.minimum); assertEquals(d("100") - sum - t.fee!!, bal(usdt)) }

    /** The service may be broken or worse. The money stays. */
    @Test fun badServer() = runBlocking { fork(); val i = SendInput(w, usdt, friend, d("3"), inside = true)
        for (x in listOf("rate", "payer")) { evil(x); try { repo.quote(i); fail(x) } catch (e: WalletError.NoPayer) { } }
        evil("-"); val fee = repo.quote(i)[1]; evil("late"); try { repo.send(i, fee); fail() } catch (e: IllegalStateException) { }; assertEquals(d("10"), bal(usdt))
        // Taken and never carried out: counted as on its way, and nothing else goes until that is settled.
        evil("silent"); val t = repo.send(i, fee); assertEquals(TxStatus.PENDING, t.status); try { repo.send(i, fee); fail() } catch (e: WalletError.Wait) { }
        assertNull(Payer.look(repo.evm, Net.ETHEREUM, t.op!!, 5_000)); assertFalse(Payer.look(repo.evm, Net.ETHEREUM, t.op!!, 700_000)!!.ok); assertEquals(d("10"), bal(usdt))
        // A payment that cannot be made fails whole.
        repo.store.walletData(w.id) { it.copy(activity = emptyList(), balances = it.balances + (usdt.id to d("50"))) }; evil("-"); val big = SendInput(w, usdt, friend, d("30")); val r = runCatching { done(repo.send(big, repo.quote(big)[1])) }; assertTrue(r.isFailure || r.getOrThrow().status == TxStatus.FAILED); assertEquals(d("10"), bal(usdt)); Unit }

    @Test fun termsAreRead() { val good = ByteArray(183).also { it[0] = 3; usdt.address!!.unhex().copyInto(it, 14); it[81] = 7 }; assertTrue(Payer.Terms.read(good).token.equals(usdt.address, true)); assertEquals(BigInteger.valueOf(7), Payer.Terms.read(good).rate)
        for (b in listOf(good.copyOf(199), good.copyOf().also { it[0] = 1 }, good.copyOf().also { it[1] = 1 }, good.copyOf().also { it[1] = 4 })) try { Payer.Terms.read(b); fail() } catch (e: IllegalStateException) { } }

    /** No site may get a bundle signed, or make the address call itself. */
    @Test fun sitesCannotUseIt() = runBlocking { val dir = Files.createTempDirectory("sk").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); repo = Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), Vault(File(dir, "vault.json"), MemoryKeys()), scope, File(dir, "wc.box"), MemoryKeys()); repo.vault.create("482915"); w = repo.addMnemonic("t", Mnemonic.generate(), true); me = w.addresses[Family.EVM]!!
        val d = DappBridge(repo); val c = DappBridge.Context("https://example.org", w, Net.ETHEREUM); suspend fun no(m: String, vararg p: Any?) = try { d.act(c, m, params(*p)); fail(m) } catch (e: DappError) { assertEquals(4200, e.code) }
        val op = "{\"types\":{\"PackedUserOperation\":[{\"name\":\"sender\",\"type\":\"address\"}]},\"primaryType\":\"PackedUserOperation\",\"domain\":{\"name\":\"ERC4337\",\"version\":\"1\",\"chainId\":1,\"verifyingContract\":\"${Payer.ENTRY}\"},\"message\":{\"sender\":\"$me\"}}"
        no("eth_signTypedData_v4", me, op); no("eth_signTypedData_v4", me, op.replace("PackedUserOperation", "Hello")); no("eth_sendTransaction", buildJsonObject { put("from", me); put("to", me.lowercase()); put("data", "0x34fcd5be") }) }

    /** What the real service would take, in every network. The wallet is empty, so the coins are only imagined, and nothing is sent. */
    @Test fun live() = runBlocking { Assume.assumeTrue(System.getenv("LIVE") != null); make()
        for (n in Payer.coins.map { it.net }.distinct().filter { System.getenv("NETS")?.contains(it.name) != false }) for (c in Payer.coins.filter { it.net == n }) { delay(9_000); val r = runCatching { Payer.probe(repo, me, c, friend) }; println("## ${n.name} ${c.symbol}: " + (r.getOrNull() ?: r.exceptionOrNull())) } }
}
