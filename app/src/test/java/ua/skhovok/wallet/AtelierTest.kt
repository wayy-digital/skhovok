package ua.skhovok.wallet

import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger
import java.nio.file.Files

/** A picture of one's own from the first look to somebody else's wallet. On a fork, through the real contracts; SITE is the site's own code with its memory here. */
class AtelierTest {
    private val node = System.getenv("FORK"); private val stand = System.getenv("BUNDLER"); private val site = System.getenv("SITE"); private val eth = Net.ETHEREUM.native; private val usdt = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }
    private suspend fun rpc(m: String, vararg p: Any?) = Http.rpc(listOf(node!!), m, params(*p))
    private suspend fun bal(r: Repo, w: Wallet, a: Asset) = r.evm.balances(Net.ETHEREUM, w.address(Net.ETHEREUM)!!, listOf(a)).values.first()
    private suspend fun done(r: Repo, w: Wallet, t: Tx): Tx = withTimeout(60_000) { while (true) { val x = r.store.now.data[w.id]!!.activity.first { it.id == t.id }; if (x.status != TxStatus.PENDING) return@withTimeout x; delay(200) }; error("") }
    private fun person(ether: String, dollars: String): Pair<Repo, Wallet> = runBlocking { Assume.assumeTrue(node != null && stand != null && site != null)
        val dir = Files.createTempDirectory("sk").toFile(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val r = Repo(File(dir, "lists"), Store(File(dir, "state.json"), scope), Vault(File(dir, "vault.json"), MemoryKeys()), scope, File(dir, "wc.box"), MemoryKeys()); r.vault.create("482915"); val w = r.addMnemonic("t", Mnemonic.generate(), true); val me = w.address(Net.ETHEREUM)!!
        r.refreshPrices(Payer.coins + Net.entries.map { it.native }); Payer.server = { stand!! }; Payer.forget(); Http.text("$stand/evil/-"); r.pictures.base = site!!; r.store.settings { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }
        rpc("anvil_setBalance", me, eth.raw(ether.toBigDecimal()).toQuantity()); rpc("anvil_setStorageAt", usdt.address!!, keccak256(Abi.word(me) + Abi.word(BigInteger.TWO)).hex(true), Abi.word(usdt.raw(dollars.toBigDecimal())).hex(true)); val b = r.balances(w, Net.ETHEREUM); r.store.walletData(w.id) { it.copy(balances = b) }; r to w }
    @After fun back() { Payer.server = { "https://public.pimlico.io/v2/${it.chainId}/rpc" } }
    private val pic = byteArrayOf(-1, -40, -1) + ByteArray(2000) { 9 }
    private suspend fun ready(r: Repo, name: String): String { val id = Atelier.send(r, Files.createTempDirectory("p").toFile(), pic, name, "Марта", 250); assertEquals("new", Atelier.piece(r.store.now, id)!!.state); Http.text("$site/yes/$id"); Atelier.refresh(r); assertEquals("ok", Atelier.piece(r.store.now, id)!!.state); return id }
    private suspend fun shop(r: Repo, name: String): NftSale { r.pictures.update(); return r.pictures.own.value.first { it.name == name } }

    @Test fun fromAuthorToBuyer() = runBlocking { val (a, aw) = person("0.1", "0"); val (b, bw) = person("0", "40"); val id = ready(a, "Кіт")
        val make = Atelier.making(a, aw, Atelier.piece(a.store.now, id)!!, Net.ETHEREUM); val fee = a.quote(make).first[1]; println("## making costs ${eth.amount(fee.total)} ETH"); val steps = ArrayList<Int>(); Atelier.sell(a, aw, id, Net.ETHEREUM, 300, Speed.NORMAL, fee) { steps += it }; assertEquals(listOf(1, 2, 3), steps)
        val x = Atelier.piece(a.store.now, id)!!; assertEquals("live", x.state); assertEquals("1", x.token); println("## contract ${x.contract}"); val mine = a.evm.nfts(Net.ETHEREUM, aw.address(Net.ETHEREUM)!!, listOf(x.contract to BigInteger.ONE)); assertEquals("it is among one's own", 1, mine.size); assertTrue(mine[0].many); assertEquals("Марта", mine[0].collection); assertEquals(x.uri, mine[0].uri)
        // The second one goes into the same collection, and permission is not asked for again.
        val id2 = ready(a, "Пес"); val m2 = Atelier.making(a, aw, Atelier.piece(a.store.now, id2)!!, Net.ETHEREUM); assertTrue(m2.call.to.equals(x.contract, true)); val before = a.store.now.data[aw.id]!!.activity.size; Atelier.sell(a, aw, id2, Net.ETHEREUM, 100, Speed.NORMAL, a.quote(m2).first[1]) {}; assertEquals(before + 1, a.store.now.data[aw.id]!!.activity.size); assertEquals("2", Atelier.piece(a.store.now, id2)!!.token)
        // Somebody with dollars and no ether buys it; the author gets 97 % of the price, Skhovok the rest.
        val purse = Abi.uint(b.evm.call(Net.ETHEREUM, usdt.address!!, Abi.balanceOf(Cut.to))); val s = shop(b, "Кіт"); assertTrue(s.own!!.offers.all { it.cut == Cut.PICTURE }); assertEquals("Марта", b.pictures.author(s.set)!!.name); assertEquals(3.0, s.usd(b.store.now)!!, 0.0); assertEquals(listOf(usdt), b.pictures.payable(b.store.now, bw, s)); val d = b.pictures.deal(b, bw, s, usdt); val f = b.quote(d.action).first[1]; assertEquals(usdt.id, f.coin!!.id); val t = done(b, bw, b.execute(d.action, Speed.NORMAL, f)); assertEquals(TxStatus.OK, t.status); println("## buyer's fee ${usdt.amount(t.fee!!)} USDT")
        assertEquals(usdt.raw("2.91".toBigDecimal()), bal(a, aw, usdt)); assertEquals(usdt.raw("0.09".toBigDecimal()), Abi.uint(b.evm.call(Net.ETHEREUM, usdt.address!!, Abi.balanceOf(Cut.to))) - purse); assertEquals(usdt.raw("37".toBigDecimal()) - t.fee!!, bal(b, bw, usdt)); val his = b.evm.nfts(Net.ETHEREUM, bw.address(Net.ETHEREUM)!!, b.store.now.data[bw.id]!!.held.map { it.split(':').let { h -> h[1] to BigInteger(h[2]) } }); assertEquals(1, his.size)
        // Sold means sold: for the next buyer, for the site, and for the author's page.
        val (c, cw) = person("0.1", "40"); try { c.pictures.deal(c, cw, s, usdt); fail() } catch (e: WalletError.Sold) { }; Http.text("$site/sweep"); Atelier.refresh(a); assertEquals("sold", Atelier.piece(a.store.now, id)!!.state); c.pictures.update(); assertEquals(listOf("Пес"), c.pictures.own.value.filter { it.own!!.me.equals(aw.address(Net.ETHEREUM), true) }.map { it.name })
        // And it can be given on like any other.
        val i = SendInput(bw, eth, aw.address(Net.ETHEREUM)!!, BigInteger.ONE, nft = his[0]); rpc("anvil_setBalance", bw.address(Net.ETHEREUM)!!, eth.raw("0.1".toBigDecimal()).toQuantity()); val bb = b.balances(bw, Net.ETHEREUM); b.store.walletData(bw.id) { it.copy(balances = bb) }; assertEquals(TxStatus.OK, done(b, bw, b.send(i, b.quote(i)[1])).status); assertEquals(1, a.evm.nfts(Net.ETHEREUM, aw.address(Net.ETHEREUM)!!, listOf(x.contract to BigInteger.ONE)).size) }

    /** An author with nothing but dollars, and then a change of mind. */
    @Test fun dollarsOnlyAndOff() = runBlocking { val (a, aw) = person("0", "20"); val id = ready(a, "Гори"); val make = Atelier.making(a, aw, Atelier.piece(a.store.now, id)!!, Net.ETHEREUM); val fee = a.quote(make).first[1]; assertEquals(usdt.id, fee.coin!!.id); println("## making costs at most ${usdt.amount(fee.max)} USDT")
        Atelier.sell(a, aw, id, Net.ETHEREUM, 500, Speed.NORMAL, fee) {}; val x = Atelier.piece(a.store.now, id)!!; assertEquals("live", x.state); println("## all of it took ${usdt.amount(usdt.raw("20".toBigDecimal()) - bal(a, aw, usdt))} USDT"); val (c, cw) = person("0.1", "40"); val s = shop(c, "Гори"); c.pictures.deal(c, cw, s, usdt)
        val v = Atelier.voiding(aw, x); Atelier.off(a, aw, x, Speed.NORMAL, a.quote(v).first[1]); assertEquals("off", Atelier.piece(a.store.now, id)!!.state); try { c.pictures.deal(c, cw, s, usdt); fail("a kept offer is void") } catch (e: WalletError.Sold) { }
        // Back on sale for another price, without making it again.
        Atelier.sell(a, aw, id, Net.ETHEREUM, 700, Speed.NORMAL, null) { assertNotEquals(1, it) }; val (e, ew) = person("0.1", "40"); assertEquals(7.0, shop(e, "Гори").usd(e.store.now)!!, 0.0); e.pictures.deal(e, ew, shop(e, "Гори"), usdt); Unit }

    /** What the site might get wrong or make up. */
    @Test fun notWhatItSeems() = runBlocking { val (a, aw) = person("0.1", "0"); val id = ready(a, "Море"); Atelier.sell(a, aw, id, Net.ETHEREUM, 300, Speed.NORMAL, null) {}; val (c, cw) = person("0.1", "40"); val s = shop(c, "Море"); val o = s.own!!
        suspend fun no(x: NftSale, why: String) { try { c.pictures.deal(c, cw, x, usdt); fail(why) } catch (e: WalletError) { println("## $why: ${e::class.simpleName}") } }
        no(s.copy(own = o.copy(uri = "ar://other")), "another picture"); no(s.copy(price = "1.00".toBigDecimal()), "another price"); no(s.copy(own = o.copy(offers = o.offers.map { it.copy(cut = 0) })), "without our share"); no(s.copy(own = o.copy(offers = o.offers.map { it.copy(cut = 9000) })), "a huge share"); no(s.copy(own = o.copy(me = cw.address(Net.ETHEREUM)!!)), "another author"); no(s.copy(contract = usdt.address!!), "another contract"); no(s.copy(token = BigInteger.TWO), "another number"); no(s.copy(own = o.copy(offers = o.offers.map { it.copy(end = 5) })), "out of time"); assertEquals(usdt.raw("40".toBigDecimal()), bal(c, cw, usdt)) }

    @Test fun refusedHere() = runBlocking { val (a, _) = person("0.1", "0"); val id = Atelier.send(a, Files.createTempDirectory("p").toFile(), pic, "Мем", "Хтось", 100); Http.text("$site/no/$id"); Atelier.refresh(a); assertEquals("no", Atelier.piece(a.store.now, id)!!.state); assertEquals("Чуже фото", Atelier.piece(a.store.now, id)!!.reply); try { Atelier.send(a, Files.createTempDirectory("p").toFile(), pic, "evil.com", "x", 100); fail() } catch (e: Atelier.Refused) { } }
}
