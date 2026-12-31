package ua.skhovok.wallet

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.math.BigInteger

/** Litecoin, Dogecoin and TON against the real servers, each one by itself. Nothing is sent. Run with LIVE=1. */
class NetsLiveTest {
    @Before fun on() = Assume.assumeTrue(System.getenv("LIVE") == "1")
    private fun show(n: String, v: Any?) = println("## $n: ${v.toString().take(1400)}")
    private fun known(a: String) = Catalog.tokens.firstOrNull { it.net == Net.TON && it.address == a }
    private val me = "UQAzWZa6nM5mJev91wGc7VCSfBoIsYRqKJpV78N8Add9-RKY"; private val seed = KeySet.fromMnemonic(Mnemonic.split("abandon ".repeat(11) + "about")).key(Family.TON)

    @Test fun coins() = runBlocking {
        for ((net, a, to) in listOf(Triple(Net.LITECOIN, "LVg2kJoFNg45Nbpy53h7Fe1wKyeXVRhMH9", "ltc1qg0457yp54vvw74mdkrqhkvp2fyu387x2c8zs43"), Triple(Net.DOGECOIN, "DH5yaieqoZN36fDVciNyRueRGvGLR3mr7L", "DMM78DyiwEPzWmykiQQUFcPcUv13YPe2ZK"))) {
            val all = net.rpc.map { u -> val c = BtcChain({ listOf(u) }, net); val b = c.balance(a); val n = c.utxos(a); val h = c.history(a); show("${net.name} $u", "$b, coins ${n.size} of ${n.sumOf { it.value }}, rates ${c.rates()}, history ${h.size}: ${h.take(2).map { "${it.kind} ${it.amount} ${it.other} ${it.status} ${it.time} fee ${it.fee}" }}")
                assertTrue(h.isNotEmpty()); delay(2500); assertEquals(true, c.status(h.first { it.status == TxStatus.OK }.hash)); assertNull(c.status("00".repeat(31) + "07")); delay(1500); Triple(b, n.map { it.txid to it.vout }.toSet().size, h.first().let { Triple(it.hash, it.amount, it.kind) }) }
            assertEquals(all[0].first, all[1].first); assertEquals(all[0].third, all[1].third); val c = BtcChain({ it.rpc }, net); show("fees", c.fees(a, to, BigInteger.valueOf(net.native.raw(java.math.BigDecimal("0.04")).toLong()), false).map { "${it.speed} ${it.total} ${it.seconds}" }) }
    }

    @Test fun ton() = runBlocking {
        val rich = "EQDD8dqOzaj4zUK6ziJOo_G2lx6qf1TEktTRkFJ7T1c_fPQb"; val a = Addresses.normalize(Family.TON, rich)!!; val usdt = Catalog.tokens.first { it.net == Net.TON }
        val got = Net.TON.rpc.map { u -> val t = TonChain({ listOf(u) }); val b = t.balances(a, listOf(usdt)); val h = t.history(a, ::known); show(u, "GRAM ${b[Net.TON.native.id]} USDT ${b[usdt.id]}, history ${h.size}: ${h.take(3).map { "${it.kind} ${it.asset.symbol} ${it.amount} ${it.other} ${it.status} ${it.time} fee ${it.fee} «${it.note}» ${it.hash.take(8)} ${it.suspicious}" }}")
            val x = h.first { it.status == TxStatus.OK }; assertEquals(true, t.status(x.hash)); assertNull(t.status("00".repeat(31) + "07")); delay(1500); h }
        val both = got[0].map { it.id }.toSet().intersect(got[1].map { it.id }.toSet()); show("in both", both.size); assertTrue(both.isNotEmpty()); for (id in both.take(10)) { val x = got[0].first { it.id == id }; val y = got[1].first { it.id == id }; assertEquals(id, x.amount, y.amount); assertEquals(x.other, y.other) }
        val t = TonChain { it.rpc }; try { t.fees(me, a, Net.TON.native, null); fail("no memo") } catch (e: WalletError.NoMemo) { show("exchange", "asks for a comment") }; show("fee", t.fees(me, a, Net.TON.native, "5")); show("never used", t.balances(KeySet.fromMnemonic(Mnemonic.split("legal winner thank year wave sausage worth useful legal winner thank yellow")).addresses().getValue(Family.TON), listOf(usdt)))
        show("token", t.tokenInfo("EQAvlWFDxGF2lXm67y4yzC17wYKD9A0guwPkMs1gOsM__NOT"))
    }

    /** The network's own rules are run over signed payments as if there were money on the wallet. */
    @Test fun rehearsal() = runBlocking {
        val seqno = Http.get("https://tonapi.io/v2/wallet/$me/seqno")["seqno"].long!!; val until = System.currentTimeMillis() / 1000 + 300; val mine = TonAddress.parse(me)!!; fun n(x: Long) = BigInteger.valueOf(x)
        suspend fun play(name: String, o: Ton.Order, purse: Long = 3_000_000_000) { val s = Ton.sign(o, seed, seqno, until, false); val r = try { Http.post("https://tonapi.io/v2/wallet/emulate", buildJsonObject { put("boc", b64(s.boc)); putJsonArray("params") { addJsonObject { put("address", mine.raw); put("balance", purse) } } }) } catch (e: HttpError) { fail("$name: ${e.body}"); return }
            val e = r["event"]; show(name, "extra ${e["extra"].str} " + e["actions"].list.map { x -> "${x["type"].str} ${x["status"].str} ${x[x["type"].str!!].let { "${it["amount"].str} «${it["comment"].str}» to ${it["recipient"]["address"].str}" }}" } + " left ${r["trace"]["transaction"]["end_balance"].str}"); assertTrue(name, e["actions"].list.isNotEmpty() && e["actions"].list.all { it["status"].str == "ok" }); delay(1200) }
        val old = TonAddress.parse("EQDD8dqOzaj4zUK6ziJOo_G2lx6qf1TEktTRkFJ7T1c_fPQb")!!; val fresh = TonAddress(0, ByteArray(32) { 7 })
        play("to a wallet", Ton.Order(old, n(1_000_000_000), Ton.comment("Дякую"), true)); play("to an empty place", Ton.Order(fresh, n(1_000_000_000), null, false)); play("everything", Ton.Order(old, n(0), null, true, true)); play("long words", Ton.Order(old, n(10_000_000), Ton.comment("Привіт ".repeat(17)), true))
    }
}
