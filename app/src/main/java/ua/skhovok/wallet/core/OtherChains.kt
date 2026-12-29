package ua.skhovok.wallet.core

import fr.acinq.bitcoin.*
import fr.acinq.bitcoin.utils.Either
import org.bouncycastle.math.ec.rfc8032.Ed25519
import java.math.BigInteger

// ---------------------------------------------------------------- Bitcoin

data class Utxo(val txid: String, val vout: Long, val value: Long, val confirmed: Boolean)

class InsufficientFunds : Exception("insufficient funds")

data class BtcPlan(val inputs: List<Utxo>, val amount: Long, val fee: Long, val change: Long)

object Btc {
    private val chain = Block.LivenetGenesisBlock.hash
    private const val DUST = 546L

    fun script(address: String): ByteArray = when (val r = Bitcoin.addressToPublicKeyScript(chain, address)) {
        is Either.Right -> Script.write(r.value)
        is Either.Left -> error("bad address")
    }

    // P2WPKH input is 68 vB; an output is 9 bytes plus its script; 11 vB covers the rest.
    private fun vsize(inputs: Int, outScripts: List<Int>) = 11L + 68L * inputs + outScripts.sumOf { 9L + it }

    /** Picks coins largest first. With [max] the whole balance goes to the recipient, minus the fee. */
    fun plan(utxos: List<Utxo>, to: String, from: String, amount: Long, feeRate: Double, max: Boolean): BtcPlan {
        val toLen = script(to).size; val changeLen = script(from).size
        fun fee(n: Int, outs: List<Int>) = kotlin.math.ceil(vsize(n, outs) * feeRate).toLong()
        val sorted = utxos.sortedWith(compareByDescending<Utxo> { it.confirmed }.thenByDescending { it.value })
        if (max) {
            val total = sorted.sumOf { it.value }; val f = fee(sorted.size, listOf(toLen))
            if (total - f <= DUST) throw InsufficientFunds()
            return BtcPlan(sorted, total - f, f, 0)
        }
        require(amount > DUST) { "amount is below the network minimum" }
        val picked = ArrayList<Utxo>(); var sum = 0L
        for (u in sorted) {
            picked += u; sum += u.value
            val f2 = fee(picked.size, listOf(toLen, changeLen)); val change = sum - amount - f2
            if (change > DUST) return BtcPlan(picked, amount, f2, change)
            if (sum - amount >= fee(picked.size, listOf(toLen))) return BtcPlan(picked, amount, sum - amount, 0)
        }
        throw InsufficientFunds()
    }

    fun sign(plan: BtcPlan, to: String, from: String, key: ByteArray): Transaction {
        val priv = PrivateKey(key); val pub = priv.publicKey()
        val outs = buildList {
            add(TxOut(plan.amount.sat(), script(to)))
            if (plan.change > 0) add(TxOut(plan.change.sat(), script(from)))
        }
        val ins = plan.inputs.map { TxIn(OutPoint(TxId(it.txid), it.vout), ByteVector.empty, 0xfffffffdL) }
        var tx = Transaction(2, ins, outs, 0)
        plan.inputs.forEachIndexed { i, u ->
            val sig = tx.signInput(i, Script.pay2pkh(pub), SigHash.SIGHASH_ALL, u.value.sat(), SigVersion.SIGVERSION_WITNESS_V0, priv)
            tx = tx.updateWitness(i, Script.witnessPay2wpkh(pub, sig.byteVector()))
        }
        return tx
    }
}

// ---------------------------------------------------------------- Solana

object Solana {
    const val SYSTEM = "11111111111111111111111111111111"
    const val TOKEN = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val WRAPPED = "So11111111111111111111111111111111111111112"
    private const val JUPITER = "JUP6LkbZbjS1jKKwapdHNy74zcZ3tLUZoi5QNyVTaV4"
    private const val ATA = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    private const val BUDGET = "ComputeBudget111111111111111111111111111111"

    private class Meta(val key: String, val signer: Boolean, val writable: Boolean)
    private class Ix(val program: String, val accounts: List<Meta>, val data: ByteArray)

    fun isOnCurve(p: ByteArray) = Ed25519.validatePublicKeyPartial(p, 0)

    fun associatedToken(owner: String, mint: String, program: String): String {
        for (bump in 255 downTo 0) {
            val h = sha256(unbase58(owner) + unbase58(program) + unbase58(mint) + bump.toByte() + unbase58(ATA) + "ProgramDerivedAddress".toByteArray())
            if (!isOnCurve(h)) return base58(h)
        }
        error("no address")
    }

    private fun budget(limit: Long, microLamports: Long) = listOf(
        Ix(BUDGET, emptyList(), ByteWriter().u8(2).u32le(limit).done()),
        Ix(BUDGET, emptyList(), ByteWriter().u8(3).u64le(microLamports).done()),
    )

    fun transfer(from: String, to: String, lamports: Long, blockhash: String, price: Long): ByteArray = message(
        from, blockhash, budget(1000, price) + Ix(SYSTEM, listOf(Meta(from, true, true), Meta(to, false, true)), ByteWriter().u32le(2).u64le(lamports).done()),
    )

    fun tokenTransfer(from: String, to: String, mint: String, program: String, amount: Long, decimals: Int, blockhash: String, price: Long): ByteArray {
        val src = associatedToken(from, mint, program); val dst = associatedToken(to, mint, program)
        val create = Ix(ATA, listOf(Meta(from, true, true), Meta(dst, false, true), Meta(to, false, false), Meta(mint, false, false), Meta(SYSTEM, false, false), Meta(program, false, false)), byteArrayOf(1))
        val move = Ix(program, listOf(Meta(src, false, true), Meta(mint, false, false), Meta(dst, false, true), Meta(from, true, false)), ByteWriter().u8(12).u64le(amount).u8(decimals).done())
        return message(from, blockhash, budget(80_000, price) + create + move)
    }

    private fun compact(n: Int): ByteArray {
        var v = n; val w = ByteWriter()
        while (true) { if (v < 0x80) { w.u8(v); return w.done() }; w.u8((v and 0x7f) or 0x80); v = v shr 7 }
    }

    private fun message(payer: String, blockhash: String, ixs: List<Ix>): ByteArray {
        val flags = LinkedHashMap<String, Pair<Boolean, Boolean>>()
        fun add(k: String, s: Boolean, w: Boolean) { val o = flags[k]; flags[k] = ((o?.first ?: false) || s) to ((o?.second ?: false) || w) }
        add(payer, true, true)
        ixs.forEach { ix -> ix.accounts.forEach { add(it.key, it.signer, it.writable) } }
        ixs.forEach { add(it.program, false, false) }
        val keys = flags.entries.sortedBy { (k, f) -> if (k == payer) -1 else (if (f.first) 0 else 2) + (if (f.second) 0 else 1) }.map { it.key }
        val signers = flags.values.count { it.first }
        val w = ByteWriter().u8(signers).u8(flags.values.count { it.first && !it.second }).u8(flags.values.count { !it.first && !it.second })
        w.bytes(compact(keys.size)); keys.forEach { w.bytes(unbase58(it)) }
        w.bytes(unbase58(blockhash)).bytes(compact(ixs.size))
        ixs.forEach { ix ->
            w.u8(keys.indexOf(ix.program)).bytes(compact(ix.accounts.size))
            ix.accounts.forEach { w.u8(keys.indexOf(it.key)) }
            w.bytes(compact(ix.data.size)).bytes(ix.data)
        }
        return w.done()
    }

    /** One step of a transaction: the program, the numbers of its accounts and the data. */
    class Step(val program: String?, val accounts: List<Int>, val data: ByteArray)
    class Parsed(val signers: Int, val keys: List<String>, val steps: List<Step>, val message: ByteArray, val slots: Int)

    /** Takes a serialized transaction apart. Anything out of place, a leftover byte included, is an error. */
    fun read(tx: ByteArray): Parsed {
        var p = 0; fun u8(): Int { check(p < tx.size) { "short" }; return tx[p++].toInt() and 0xff }
        fun size(): Int { var n = 0; var s = 0; while (true) { val x = u8(); n = n or ((x and 0x7f) shl s); if (x < 0x80) return n; s += 7; check(s <= 14) { "long size" } } }
        fun take(n: Int): ByteArray { check(n >= 0 && p + n <= tx.size) { "short" }; p += n; return tx.copyOfRange(p - n, p) }
        val slots = size(); take(64 * slots); val start = p
        val versioned = tx[p].toInt() and 0x80 != 0; if (versioned) check(u8() == 0x80) { "unknown version" }
        val signers = u8(); u8(); u8(); val keys = List(size()) { base58(take(32)) }; check(slots == signers && signers in 1..keys.size && keys.toSet().size == keys.size) { "bad keys" }; take(32)
        val steps = List(size()) { val prog = u8(); val acc = take(size()).map { it.toInt() and 0xff }; Step(keys.getOrNull(prog), acc, take(size())) }
        if (versioned) repeat(size()) { take(32); take(size()); take(size()) }
        check(p == tx.size) { "leftover" }; return Parsed(signers, keys, steps, tx.copyOfRange(start, tx.size), slots)
    }

    /**
     * Checks a swap of a token into SOL whose network fee somebody else pays. The owner's signature may serve exactly this: Jupiter's
     * swap, closing his own account of wrapped SOL into his own address, and one small payment back to the one who pays the fee.
     * Returns that payment. What the swap itself does to the balances is seen in a trial run, see SolChain.sponsored.
     */
    fun sponsored(t: Parsed, me: String): Long {
        check(t.signers == 2 && t.keys[1] == me && t.keys[0] != me) { "unexpected signers" }; val payer = t.keys[0]; val pot = associatedToken(me, WRAPPED, TOKEN); var swaps = 0; var tip = 0L; var tips = 0
        for (s in t.steps) { fun acc(i: Int) = s.accounts.getOrNull(i)?.let { t.keys.getOrNull(it) }
            when (s.program) {
                BUDGET -> check(1 !in s.accounts) { "unexpected account" }
                ATA -> check(acc(0) == payer && acc(2) == me && (s.data.isEmpty() || s.data.size == 1 && s.data[0].toInt() in 0..1)) { "unexpected account" }
                JUPITER -> swaps++
                TOKEN -> check(s.data.size == 1 && s.data[0].toInt() == 9 && s.accounts.size == 3 && acc(0) == pot && acc(1) == me && acc(2) == me) { "unexpected token step" }
                SYSTEM -> { check(s.data.size == 12 && s.data[0].toInt() == 2 && s.data[1].toInt() == 0 && s.data[2].toInt() == 0 && s.data[3].toInt() == 0 && s.accounts.size == 2 && acc(0) == me && acc(1) == payer) { "unexpected payment" }
                    tip = java.math.BigInteger(1, s.data.copyOfRange(4, 12).reversedArray()).also { check(it.bitLength() < 40) { "too much" } }.toLong(); tips++ }
                else -> error("unexpected program")
            } }
        check(swaps == 1 && tips <= 1) { "unexpected steps" }; return tip
    }
    /** Puts the second of two signatures in its place; the first one is left to the one who pays the fee. */
    fun signSecond(tx: ByteArray, t: Parsed, seed: ByteArray): ByteArray = tx.copyOf().also { ed25519Sign(seed, t.message).copyInto(it, 1 + 64) }

    /** One-signer transaction: signature count, signature, message. */
    fun sign(message: ByteArray, seed: ByteArray): ByteArray = byteArrayOf(1) + ed25519Sign(seed, message) + message
}

// ---------------------------------------------------------------- TRON

object Tron {
    private class Proto {
        val w = ByteWriter()
        private fun varint(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { w.u8(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }; w.u8(x.toInt()) }
        fun int(field: Int, v: Long) = apply { if (v != 0L) { varint((field shl 3).toLong()); varint(v) } }
        fun bytes(field: Int, b: ByteArray) = apply { varint(((field shl 3) or 2).toLong()); varint(b.size.toLong()); w.bytes(b) }
        fun done() = w.done()
    }

    class BlockRef(val number: Long, val id: String, val timestamp: Long)

    private fun raw(ref: BlockRef, type: Long, name: String, value: ByteArray, feeLimit: Long, now: Long): ByteArray {
        val any = Proto().bytes(1, "type.googleapis.com/protocol.$name".toByteArray()).bytes(2, value).done()
        val contract = Proto().int(1, type).bytes(2, any).done()
        val num = ByteArray(8) { (ref.number shr (56 - 8 * it)).toByte() }
        return Proto().bytes(1, num.copyOfRange(6, 8)).bytes(4, ref.id.unhex().copyOfRange(8, 16))
            .int(8, ref.timestamp + 10 * 60_000).bytes(11, contract).int(14, now).int(18, feeLimit).done()
    }

    fun transfer(from: String, to: String, sun: Long, ref: BlockRef, now: Long): ByteArray =
        raw(ref, 1, "TransferContract", Proto().bytes(1, unbase58Check(from)).bytes(2, unbase58Check(to)).int(3, sun).done(), 0, now)

    fun tokenTransfer(from: String, to: String, contract: String, amount: BigInteger, feeLimit: Long, ref: BlockRef, now: Long): ByteArray {
        val data = Abi.transfer(Addresses.tronToEvmBytes(to).hex(true), amount)
        return raw(ref, 31, "TriggerSmartContract", Proto().bytes(1, unbase58Check(from)).bytes(2, unbase58Check(contract)).bytes(4, data).done(), feeLimit, now)
    }

    fun txId(raw: ByteArray) = sha256(raw).hex()
    fun sign(raw: ByteArray, key: ByteArray): ByteArray =
        Proto().bytes(1, raw).bytes(2, secpSignRecoverable(key, sha256(raw))).done()
}
