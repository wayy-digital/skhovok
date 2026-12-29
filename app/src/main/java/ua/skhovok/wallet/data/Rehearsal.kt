package ua.skhovok.wallet.data

import kotlinx.serialization.json.*
import ua.skhovok.wallet.core.*
import java.io.IOException
import java.math.BigInteger

/**
 * A transaction tried out on a node before it is signed: nothing is sent, and the node tells what would have moved.
 *
 * The one who asks for a signature (an exchange's server, a site) and the node are different parties, so a lie of one of them
 * shows. A key is the token's address in small letters, or an empty string for the network's own coin.
 */
data class Rehearsal(
    val ok: Boolean, /** What the owner gains (+) and loses (−). */ val moved: Map<String, BigInteger>,
    /** Collectibles that come (+1) and go (−1), by contract. */ val pieces: Map<String, Int>,
    /** Permissions to spend that would be left behind. */ val permits: List<Permit>,
    /** Exactly which collectibles come: "contract:number", in small letters. */ val came: Set<String> = emptySet(),
) {
    data class Permit(val token: String, val spender: String, /** Null: everything of this collection. */ val amount: BigInteger?)

    companion object {
        private const val COIN = "0xeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
        private fun event(s: String) = keccak256(s.toByteArray()).hex(true)
        private val APPROVAL = event("Approval(address,address,uint256)"); private val FOR_ALL = event("ApprovalForAll(address,address,bool)"); private val PERMIT2 = event("Approval(address,address,address,uint160,uint48)")
        private val SINGLE = event("TransferSingle(address,address,address,uint256,uint256)"); private val BATCH = event("TransferBatch(address,address,address,uint256[],uint256[])")

        private val DEPOSIT = event("Deposit(address,uint256)"); private val WITHDRAWAL = event("Withdrawal(address,uint256)")
        /** Wrapped coins tell about wrapping in words of their own. Only these contracts are believed: anyone can write such an event. */
        private val WRAPPED = setOf("0xc02aaa39b223fe8d0a0e5c4f27ead9083c756cc2", "0x4200000000000000000000000000000000000006", "0x82af49447d8a07e3bd95bd0d56f35241523fbab1", "0xbb4cdb9cbd36b01bd1cbaebf2de08d9173bc095c", "0x0d500b1d8e8ef31e21c99d1db9a6444d3adf1270")

        /** Reads the calls of eth_simulateV1. */
        fun read(calls: List<JsonElement>, owner: String): Rehearsal {
            val me = owner.lowercase(); val moved = HashMap<String, BigInteger>(); val pieces = HashMap<String, Int>(); val permits = LinkedHashMap<Pair<String, String>, Permit>(); val came = HashSet<String>()
            fun addr(t: String?) = "0x" + t.orEmpty().takeLast(40).lowercase()
            for (l in calls.flatMap { it["logs"].list }) {
                val at = l["address"].str.orEmpty().lowercase(); val t = l["topics"].list.map { it.str.orEmpty() }; val data = l["data"].str.orEmpty().removePrefix("0x"); fun word(i: Int) = data.drop(64 * i).take(64).let { if (it.length == 64) BigInteger(it, 16) else null }
                fun piece(from: String, to: String) { if (from != to) { if (from == me) pieces.merge(at, -1, Int::plus); if (to == me) pieces.merge(at, 1, Int::plus) } }
                fun note(at: String, n: BigInteger?, from: String, to: String) { if (n != null && from != to) { if (to == me) came += "$at:$n" else if (from == me) came -= "$at:$n" } }
                when (t.firstOrNull()) {
                    TRANSFER -> if (t.size == 3) { val v = word(0) ?: continue; val k = if (at == COIN) "" else at; if (addr(t[1]) == me) moved.merge(k, -v, BigInteger::add); if (addr(t[2]) == me) moved.merge(k, v, BigInteger::add) } else if (t.size == 4) { piece(addr(t[1]), addr(t[2])); note(at, t[3].removePrefix("0x").toBigIntegerOrNull(16), addr(t[1]), addr(t[2])) }
                    DEPOSIT, WITHDRAWAL -> if (at in WRAPPED && t.size == 2 && addr(t[1]) == me) word(0)?.let { moved.merge(at, if (t[0] == DEPOSIT) it else -it, BigInteger::add) }
                    SINGLE, BATCH -> if (t.size == 4) { piece(addr(t[2]), addr(t[3])); if (t[0] == SINGLE) note(at, word(0), addr(t[2]), addr(t[3])) }
                    APPROVAL -> if (t.size == 3 && addr(t[1]) == me) permits[at to addr(t[2])] = Permit(at, Addresses.checksum(addr(t[2]).unhex()), word(0) ?: BigInteger.ZERO)
                    FOR_ALL -> if (t.size == 3 && addr(t[1]) == me) permits[at to addr(t[2])] = Permit(at, Addresses.checksum(addr(t[2]).unhex()), if (word(0)?.signum() == 0) BigInteger.ZERO else null)
                    PERMIT2 -> if (t.size == 4 && addr(t[1]) == me) permits[addr(t[2]) to addr(t[3])] = Permit(addr(t[2]), Addresses.checksum(addr(t[3]).unhex()), word(0) ?: BigInteger.ZERO)
                }
            }
            return Rehearsal(calls.isNotEmpty() && calls.all { it["status"].str == "0x1" }, moved.filterValues { it.signum() != 0 }, pieces.filterValues { it != 0 }, permits.values.filter { it.amount?.signum() != 0 }, came)
        }
    }
}

/** Tries the calls one after another as [from]. Null when no node of this network can do that. */
suspend fun EvmChain.rehearse(from: String, calls: List<EvmCall>): Rehearsal? = try {
    val r = rpc(calls.first().net, "eth_simulateV1", buildJsonObject {
        putJsonArray("blockStateCalls") { addJsonObject { putJsonArray("calls") { calls.forEach { c -> addJsonObject { put("from", from); put("to", c.to); put("value", c.value.toQuantity()); if (c.data.isNotEmpty()) put("input", c.data.hex(true)) } } } } }
        put("traceTransfers", true); put("validation", false)
    }, "latest")
    r[0]["calls"].list.takeIf { it.size == calls.size }?.let { Rehearsal.read(it, from) }
} catch (e: IOException) { null }

/** What an exchange was agreed to do. Checked by a rehearsal before anything is signed. */
data class Promise(/** The least that has to come, when it comes in the same transaction. */ val least: BigInteger?, /** The call itself could not be read, so without a rehearsal it is not signed. */ val must: Boolean) {
    /** Nothing may leave but what was agreed, nobody else may be allowed to spend, and what was promised has to come. */
    fun kept(a: EvmAction, r: Rehearsal): Boolean {
        val gave = a.asset.address?.lowercase().orEmpty(); val got = a.toAsset?.takeIf { it.net == a.call.net }?.address.let { if (a.toAsset?.net == a.call.net) it?.lowercase().orEmpty() else null }
        val limit = mapOf(gave to (if (a.asset.isNative) a.call.value else a.amount)) + if (a.asset.isNative || a.call.value.signum() == 0) emptyMap() else mapOf("" to a.call.value)
        return r.moved.all { (k, v) -> v.signum() > 0 || -v <= (limit[k] ?: DUST) } && r.pieces.values.none { it < 0 } && r.permits.all { it.spender.equals(a.call.to, true) } &&
            (least == null || got == null || (r.moved[got] ?: BigInteger.ZERO) + DUST >= least)
    }
    /** stETH counts in shares, and a sum may come out one or two smallest units off. */
    private companion object { val DUST: BigInteger = BigInteger.TWO }
}
