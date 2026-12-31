package ua.skhovok.wallet

import kotlinx.serialization.json.*
import org.junit.Assume
import org.junit.Test
import ua.skhovok.wallet.core.*
import java.io.File
import java.math.BigInteger
import java.util.Random

/** Writes random keys, addresses and signed transactions for tools/check.py, which checks them with other people's libraries. Run with FUZZ=<file>. */
class FuzzTest {
    @Test fun write() {
        val out = System.getenv("FUZZ"); Assume.assumeTrue(out != null); val r = Random(20261226); fun bytes(n: Int) = ByteArray(n).also { r.nextBytes(it) }
        fun big(n: Int) = BigInteger(r.nextInt(n) + 1, r)
        File(out!!).writeText(buildJsonArray { repeat(400) { i -> addJsonObject {
            val words = Mnemonic.generate(if (i % 2 == 0) 12 else 24); val k = KeySet.fromMnemonic(words); val a = k.addresses(); val e = k.key(Family.EVM)
            put("words", words.joinToString(" ")); a.forEach { (f, x) -> put(f.name, x) }; put("trust", KeySet.fromMnemonic(words, SolPath.TRUST).addresses().getValue(Family.SOL))
            val to = Addresses.evm(bytes(32)); val data = bytes(if (i % 3 == 0) 0 else r.nextInt(300)); val tx = EvmTx(longArrayOf(1, 56, 8453, 43114)[i % 4], r.nextInt(5000).toLong(), big(40), big(45), big(24), to, if (i % 5 == 0) BigInteger.ZERO else big(80), data)
            putJsonObject("tx") { put("raw", tx.sign(e).hex(true)); put("chainId", tx.chainId); put("nonce", tx.nonce); put("tip", tx.maxPriorityFee.toString()); put("max", tx.maxFee.toString()); put("gas", tx.gasLimit.toString()); put("to", to); put("value", tx.value.toString()); put("data", data.hex(true)) }
            val m = bytes(r.nextInt(80)); put("msg", m.hex(true)); put("msgSig", EvmMessage.sign(e, EvmMessage.personalHash(m)))
            val typed = """{"types":{"EIP712Domain":[{"name":"name","type":"string"},{"name":"version","type":"string"},{"name":"chainId","type":"uint256"},{"name":"verifyingContract","type":"address"}],"Order":[{"name":"who","type":"address"},{"name":"items","type":"Item[]"},{"name":"salt","type":"bytes32"},{"name":"note","type":"string"},{"name":"blob","type":"bytes"},{"name":"on","type":"bool"},{"name":"low","type":"int256"},{"name":"grid","type":"uint8[2][]"}],"Item":[{"name":"token","type":"address"},{"name":"amount","type":"uint256"}]},"primaryType":"Order","domain":{"name":"Тест","version":"1","chainId":${tx.chainId},"verifyingContract":"$to"},
                "message":{"who":"${a[Family.EVM]}","items":[${List(r.nextInt(4)) { """{"token":"$to","amount":"${big(255)}"}""" }.joinToString(",")}],"salt":"${bytes(32).hex(true)}","note":"щось $i","blob":"${bytes(r.nextInt(70)).hex(true)}","on":${r.nextBoolean()},"low":"-${big(200)}","grid":[[1,2],[3,${r.nextInt(255)}]]}}"""
            put("typed", typed); put("typedSig", EvmMessage.sign(e, TypedData(typed).hash()))
            val coins = List(1 + r.nextInt(5)) { Utxo(bytes(32).hex(), r.nextInt(4).toLong(), 20_000L + r.nextInt(3_000_000), true) }; val from = a.getValue(Family.BTC); val dest = Btc.Kind.BTC.address(fr.acinq.bitcoin.PrivateKey(bytes(32)).publicKey().value.toByteArray()); val max = i % 4 == 0; val plan = Btc.plan(coins, dest, from, if (max) 0 else 3000L + r.nextInt(5000), 1 + r.nextDouble() * 5, max)
            putJsonObject("btc") { put("raw", fr.acinq.bitcoin.Transaction.write(Btc.sign(plan, dest, from, k.key(Family.BTC))).hex()); put("to", dest); put("amount", plan.amount); put("fee", plan.fee); put("change", plan.change); putJsonArray("in") { plan.inputs.forEach { u -> addJsonObject { put("txid", u.txid); put("vout", u.vout); put("value", u.value) } } } }
            val sol = a.getValue(Family.SOL); val peer = base58(ed25519Public(bytes(32))); val mint = base58(ed25519Public(bytes(32))); val block = base58(bytes(32)); val lam = 1L + r.nextInt(2_000_000_000); val seed = k.key(Family.SOL)
            putJsonObject("sol") { put("coin", Solana.sign(Solana.transfer(sol, peer, lam, block, 7000), seed).hex()); put("token", Solana.sign(Solana.tokenTransfer(sol, peer, mint, if (i % 2 == 0) Solana.TOKEN else Solana.TOKEN_2022, lam, i % 10, block, 9000), seed).hex()); put("to", peer); put("mint", mint); put("program", if (i % 2 == 0) Solana.TOKEN else Solana.TOKEN_2022); put("amount", lam); put("decimals", i % 10); put("block", block) }
            val ref = Tron.BlockRef(70_000_000L + i, bytes(32).hex(), 1_798_000_000_000L + i); val tto = Addresses.tron(bytes(32)); val ttk = Addresses.tron(bytes(32))
            putJsonObject("tron") { put("coin", Tron.sign(Tron.transfer(a.getValue(Family.TRON), tto, lam, ref, ref.timestamp), k.key(Family.TRON)).hex()); put("token", Tron.sign(Tron.tokenTransfer(a.getValue(Family.TRON), tto, ttk, BigInteger.valueOf(lam), 30_000_000, ref, ref.timestamp), k.key(Family.TRON)).hex()); put("to", tto); put("contract", ttk); put("amount", lam); put("number", ref.number); put("id", ref.id) }
        } } }.toString())
    }
}
