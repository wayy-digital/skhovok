package ua.skhovok.wallet

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.*
import java.math.BigInteger

/** Every value here was produced by ethers, bitcoinjs-lib, @solana/web3.js, spl-token and tronweb. */
class CryptoTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/vectors.json")!!.readText()).jsonObject
    private val cases = v["cases"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun JsonObject.l(k: String) = getValue(k).jsonPrimitive.long
    private fun JsonObject.o(k: String) = getValue(k).jsonObject

    @Test fun addresses() = cases.forEach { c ->
        val words = Mnemonic.split(c.s("m")); assertTrue(Mnemonic.isValid(words))
        val a = KeySet.fromMnemonic(words).addresses()
        assertEquals(c.s("btc"), a[Family.BTC]); assertEquals(c.s("evm"), a[Family.EVM])
        assertEquals(c.s("sol"), a[Family.SOL]); assertEquals(c.s("tron"), a[Family.TRON])
        assertEquals(c.s("sol2"), KeySet.fromMnemonic(words, SolPath.TRUST).addresses()[Family.SOL])
        a.forEach { (f, x) -> assertEquals(x, Addresses.normalize(f, x)); assertEquals(f, Addresses.detect(x)) }
        assertEquals(c.s("btc"), KeySet.fromPrivateKey(Family.BTC, c.s("wif")).addresses()[Family.BTC])
        assertEquals(c.s("sol"), KeySet.fromPrivateKey(Family.SOL, c.s("solKey")).addresses()[Family.SOL])
    }

    @Test fun badInputIsRejected() {
        assertFalse(Mnemonic.isValid(List(12) { "abandon" }))
        val a = cases[1].s("evm")
        val broken = a.map { if (it.isLetter() && it != 'x') (if (it.isUpperCase()) it.lowercaseChar() else it.uppercaseChar()) else it }.joinToString("")
        assertNull(Addresses.normalize(Family.EVM, broken))
        for (f in listOf(Family.BTC to "btc", Family.TRON to "tron")) { val x = cases[0].s(f.second); assertNull(Addresses.normalize(f.first, x.dropLast(1) + (if (x.last() == 'q') 'p' else 'q'))) }
        assertNull(PaymentLink.parse("ethereum:$a/transfer?address=$a")); assertNull(PaymentLink.parse("hello"))
        assertEquals("0.5", PaymentLink.parse("bitcoin:${cases[0].s("btc")}?amount=0.5")!!.amount)
    }

    @Test fun evm() = cases.forEach { c ->
        val key = c.s("evmKey").unhex(); val t = c.o("evmTx")
        val tx = EvmTx(t.l("chainId"), t.l("nonce"), BigInteger(t.s("prio")), BigInteger(t.s("max")), BigInteger(t.s("gas")), t.s("to"), BigInteger(t.s("value")), t.s("data").let { if (it == "0x") ByteArray(0) else it.unhex() })
        assertEquals(t.s("signed"), tx.sign(key).hex(true))
        assertEquals(c.s("pm"), EvmMessage.sign(key, EvmMessage.personalHash(c.s("pmText").toByteArray())))
        assertEquals(c.s("tdSig"), EvmMessage.sign(key, TypedData(c.s("typed")).hash()))
    }

    @Test fun ens() = assertEquals(v.s("ens"), Abi.namehash("vitalik.eth").hex(true))

    @Test fun solana() = cases.forEach { c ->
        val seed = unbase58(c.s("solKey")).copyOf(32); val t = c.o("solTx"); val from = c.s("sol")
        assertEquals(t.s("ata"), Solana.associatedToken(from, t.s("mint"), t.s("prog")))
        // Libraries may order accounts of equal rank differently, so compare a canonical decoding.
        fun check(expected: String, msg: ByteArray) {
            assertEquals(decode(expected.unhex().copyOfRange(65, expected.length / 2)), decode(msg))
            val signed = Solana.sign(msg, seed)
            assertTrue(org.bouncycastle.math.ec.rfc8032.Ed25519.verify(signed, 1, unbase58(from), 0, msg, 0, msg.size))
        }
        check(t.s("st"), Solana.transfer(from, t.s("dst"), t.l("lam"), t.s("bh"), t.l("price")))
        check(t.s("spltx"), Solana.tokenTransfer(from, t.s("dst"), t.s("mint"), t.s("prog"), t.l("lam"), 6, t.s("bh"), t.l("price")))
    }

    private fun decode(m: ByteArray): String {
        var p = 0
        fun b(): Int { return m[p++].toInt() and 255 }
        fun n(k: Int): ByteArray { p += k; return m.copyOfRange(p - k, p) }
        val s = b(); val rs = b(); val ru = b(); val cnt = b(); val keys = List(cnt) { base58(n(32)) }
        fun flags(i: Int) = "${i < s}/${if (i < s) i < s - rs else i < cnt - ru}"
        val bh = base58(n(32)); val ixs = List(b()) { val pr = keys[b()]; val ac = List(b()) { b().let { "${keys[it]}:${flags(it)}" } }; val d = n(b()).hex(); "$pr $ac $d" }
        assertEquals(m.size, p)
        return "payer=${keys[0]} bh=$bh keys=${keys.mapIndexed { i, k -> k + flags(i) }.sorted()} $ixs"
    }

    @Test fun bitcoin() = cases.forEach { c ->
        val key = KeySet.fromPrivateKey(Family.BTC, c.s("wif")).key(Family.BTC); val t = c.o("btcTx")
        val utxos = t["utx"]!!.jsonArray.map { it.jsonObject.let { u -> Utxo(u.s("txid"), u.l("vout"), u.l("value"), true) } }
        val tx = Btc.sign(BtcPlan(utxos, 60000, 1500, t.l("chg")), t.s("to"), c.s("btc"), key)
        assertEquals(t.s("hex"), fr.acinq.bitcoin.Transaction.write(tx).hex())
        // The size estimate that sets the fee must never fall below the real size.
        val plan = Btc.plan(utxos, t.s("to"), c.s("btc"), 60000, 10.0, false)
        val real = Btc.sign(plan, t.s("to"), c.s("btc"), key).weight() / 4.0
        assertTrue("fee ${plan.fee} size $real", plan.fee >= real * 10 - 10 && plan.fee < real * 10 + 40)
        assertEquals(plan.inputs.sumOf { it.value }, plan.amount + plan.fee + plan.change)
        val all = Btc.plan(utxos, t.s("to"), c.s("btc"), 0, 10.0, true); assertEquals(utxos.sumOf { it.value }, all.amount + all.fee)
    }

    @Test fun tron() {
        val t = v.o("tron"); val ref = Tron.BlockRef(t.l("number"), t.s("hash"), t.l("ts"))
        t["list"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
            val a = Tron.transfer(c.s("from"), t.s("to"), 1234567, ref, t.l("now"))
            assertEquals(c.s("raw1"), a.hex()); assertEquals(c.s("id1"), Tron.txId(a))
            val b = Tron.tokenTransfer(c.s("from"), t.s("to"), t.s("usdt"), BigInteger.valueOf(5000000), 30000000, ref, t.l("now"))
            assertEquals(c.s("raw2"), b.hex()); assertEquals(c.s("id2"), Tron.txId(b))
            val sig = Tron.sign(b, c.s("key").unhex()).hex(); assertTrue(sig.contains(c.s("s2").removePrefix("0x").take(128).lowercase()))
        }
    }

    @Test fun multicallRoundTrip() {
        val r = ByteWriter().bytes(Abi.word(BigInteger.valueOf(32))).bytes(Abi.word(BigInteger.TWO)).bytes(Abi.word(BigInteger.valueOf(64))).bytes(Abi.word(BigInteger.valueOf(192)))
            .bytes(Abi.word(BigInteger.ONE)).bytes(Abi.word(BigInteger.valueOf(64))).bytes(Abi.bytes(Abi.word(BigInteger.TEN)))
            .bytes(Abi.word(BigInteger.ZERO)).bytes(Abi.word(BigInteger.valueOf(64))).bytes(Abi.bytes(ByteArray(0))).done()
        assertEquals(listOf(BigInteger.TEN, null), Abi.decodeAggregate3(r).map { it?.let(Abi::uint) })
    }
}
