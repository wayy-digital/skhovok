package ua.skhovok.wallet.core

import kotlinx.serialization.json.*
import java.math.BigInteger

object Rlp {
    fun encode(item: Any): ByteArray = when (item) {
        is ByteArray -> if (item.size == 1 && item[0] in 0..0x7f) item else header(item.size, 0x80) + item
        is BigInteger -> encode(item.unsignedBytes())
        is Long -> encode(BigInteger.valueOf(item))
        is List<*> -> item.fold(ByteArray(0)) { a, x -> a + encode(x!!) }.let { header(it.size, 0xc0) + it }
        else -> error("rlp: ${item::class}")
    }
    private fun header(len: Int, base: Int): ByteArray =
        if (len <= 55) byteArrayOf((base + len).toByte())
        else BigInteger.valueOf(len.toLong()).unsignedBytes().let { byteArrayOf((base + 55 + it.size).toByte()) + it }
}

data class EvmTx(
    val chainId: Long, val nonce: Long, val maxPriorityFee: BigInteger, val maxFee: BigInteger,
    val gasLimit: BigInteger, val to: String?, val value: BigInteger, val data: ByteArray,
) {
    private fun fields(): List<Any> = listOf(
        chainId, nonce, maxPriorityFee, maxFee, gasLimit, to?.unhex() ?: ByteArray(0), value, data, emptyList<Any>(),
    )

    /** Signs an EIP-1559 transaction and returns the raw bytes; the hash is keccak of them. */
    fun sign(key: ByteArray): ByteArray {
        val sig = secpSignRecoverable(key, keccak256(byteArrayOf(2) + Rlp.encode(fields())))
        return byteArrayOf(2) + Rlp.encode(
            fields() + listOf(sig[64].toLong(), BigInteger(1, sig.copyOfRange(0, 32)), BigInteger(1, sig.copyOfRange(32, 64)))
        )
    }
}

object Abi {
    private fun sel(sig: String) = keccak256(sig.toByteArray()).copyOf(4)
    fun word(v: BigInteger) = v.unsignedBytes().leftPad(32)
    fun word(addr: String) = addr.unhex().leftPad(32)
    private fun call(sig: String, vararg words: ByteArray) = words.fold(sel(sig)) { a, w -> a + w }

    val MAX: BigInteger = BigInteger.ONE.shiftLeft(256) - BigInteger.ONE

    fun balanceOf(owner: String) = call("balanceOf(address)", word(owner))
    fun allowance(owner: String, spender: String) = call("allowance(address,address)", word(owner), word(spender))
    fun transfer(to: String, amount: BigInteger) = call("transfer(address,uint256)", word(to), word(amount))
    fun approve(spender: String, amount: BigInteger) = call("approve(address,uint256)", word(spender), word(amount))
    fun ethBalance(owner: String) = call("getEthBalance(address)", word(owner))
    fun nonces(owner: String) = call("nonces(address)", word(owner))
    /** EIP-4337 entry point: the number of the next bundle. */
    fun nonceAt(owner: String) = call("getNonce(address,uint192)", word(owner), ByteArray(32))
    /** Several calls that go through together or not at all. */
    fun batch(calls: List<Triple<String, BigInteger, ByteArray>>): ByteArray {
        fun n(x: Int) = word(BigInteger.valueOf(x.toLong()))
        val bodies = calls.map { (to, value, data) -> word(to) + word(value) + n(96) + bytes(data) }; var off = 32 * calls.size
        val heads = bodies.fold(ByteArray(0)) { a, b -> (a + n(off)).also { off += b.size } }
        return call("executeBatch((address,uint256,bytes)[])", n(32), n(calls.size), heads, bodies.fold(ByteArray(0)) { a, b -> a + b }) }
    /** EIP-2612: an approval given by signature, so the owner pays no fee. [sig] is r, s and the recovery bit. */
    fun permit(owner: String, spender: String, amount: BigInteger, deadline: BigInteger, sig: ByteArray) =
        call("permit(address,address,uint256,uint256,uint8,bytes32,bytes32)", word(owner), word(spender), word(amount), word(deadline), word(BigInteger.valueOf(sig[64] + 27L)), sig.copyOfRange(0, 32), sig.copyOfRange(32, 64))
    fun decimals() = call("decimals()")
    fun symbol() = call("symbol()")
    fun name() = call("name()")
    fun l1Fee(tx: ByteArray) = call("getL1Fee(bytes)", word(BigInteger.valueOf(32)), bytes(tx))
    fun nftTransfer(from: String, to: String, id: BigInteger) = call("safeTransferFrom(address,address,uint256)", word(from), word(to), word(id))
    fun nftOwner(id: BigInteger) = call("ownerOf(uint256)", word(id))
    /** ERC-1155: one piece out of a kind that may have many. */
    fun manyTransfer(from: String, to: String, id: BigInteger) = call("safeTransferFrom(address,address,uint256,uint256,bytes)", word(from), word(to), word(id), word(BigInteger.ONE), word(BigInteger.valueOf(160)), ByteArray(32))
    fun manyBalance(owner: String, id: BigInteger) = call("balanceOf(address,uint256)", word(owner), word(id))
    fun manyUri(id: BigInteger) = call("uri(uint256)", word(id))
    fun nftUri(id: BigInteger) = call("tokenURI(uint256)", word(id))

    // Lido
    fun lidoSubmit() = call("submit(address)", ByteArray(32))
    // Aave V3 pool
    fun aaveSupply(asset: String, amount: BigInteger, owner: String) =
        call("supply(address,uint256,address,uint16)", word(asset), word(amount), word(owner), ByteArray(32))
    fun aaveWithdraw(asset: String, amount: BigInteger, to: String) = call("withdraw(address,uint256,address)", word(asset), word(amount), word(to))
    fun aaveReserve(asset: String) = call("getReserveData(address)", word(asset))

    // ENS
    fun ensResolver(node: ByteArray) = call("resolver(bytes32)", node)
    fun ensAddr(node: ByteArray) = call("addr(bytes32)", node)
    fun namehash(name: String): ByteArray = name.lowercase().split('.').reversed()
        .fold(ByteArray(32)) { node, label -> keccak256(node + keccak256(label.toByteArray())) }

    fun bytes(b: ByteArray): ByteArray = word(BigInteger.valueOf(b.size.toLong())) + b + ByteArray((32 - b.size % 32) % 32)

    /** Multicall3.aggregate3 with allowFailure = true for every call. */
    fun aggregate3(calls: List<Pair<String, ByteArray>>): ByteArray {
        val bodies = calls.map { (to, data) -> word(to) + word(BigInteger.ONE) + word(BigInteger.valueOf(96)) + bytes(data) }
        var off = 32L * calls.size
        val heads = ArrayList<ByteArray>()
        for (b in bodies) { heads += word(BigInteger.valueOf(off)); off += b.size }
        val w = ByteWriter().bytes(sel("aggregate3((address,bool,bytes)[])")).bytes(word(BigInteger.valueOf(32))).bytes(word(BigInteger.valueOf(calls.size.toLong())))
        heads.forEach { w.bytes(it) }; bodies.forEach { w.bytes(it) }
        return w.done()
    }

    /** Result of aggregate3: the return data of each call, or null for a call that failed. */
    fun decodeAggregate3(ret: ByteArray): List<ByteArray?> {
        fun int(at: Int) = BigInteger(1, ret.copyOfRange(at, at + 32)).intValueExact()
        val base = int(0); val n = int(base); val start = base + 32
        return (0 until n).map { i ->
            val t = start + int(start + 32 * i)
            val ok = int(t) == 1; val d = t + int(t + 32); val len = int(d)
            if (ok && len > 0) ret.copyOfRange(d + 32, d + 32 + len) else null
        }
    }

    fun uint(ret: ByteArray?): BigInteger = if (ret == null || ret.size < 32) BigInteger.ZERO else BigInteger(1, ret.copyOf(32))
    fun address(ret: ByteArray?): String? = ret?.takeIf { it.size >= 32 }?.copyOfRange(12, 32)?.takeIf { b -> b.any { it != 0.toByte() } }?.let { Addresses.checksum(it) }

    /** Reads a string result; a few old tokens return bytes32 instead. */
    fun string(ret: ByteArray?): String? {
        if (ret == null) return null
        return runCatching {
            if (ret.size == 32) String(ret.takeWhile { it != 0.toByte() }.toByteArray())
            else { val o = uint(ret).intValueExact(); val n = BigInteger(1, ret.copyOfRange(o, o + 32)).intValueExact(); String(ret.copyOfRange(o + 32, o + 32 + n)) }
        }.getOrNull()
    }

    /** What a contract call will do, for the calls that matter to a user reading a confirmation. */
    sealed interface Call {
        data class Transfer(val to: String, val amount: BigInteger) : Call
        /** [token] is set when the call goes to Permit2 rather than to the token itself. */
        data class Approve(val spender: String, val amount: BigInteger, val token: String? = null) : Call { val unlimited get() = amount >= BigInteger.ONE.shiftLeft(159) }
        data class ApproveAll(val operator: String, val on: Boolean) : Call
        data class Other(val selector: String) : Call
    }

    fun describe(data: ByteArray): Call? {
        if (data.size < 4) return null
        val s = data.copyOf(4)
        fun w(i: Int) = data.copyOfRange(4 + 32 * i, 36 + 32 * i)
        val two = data.size >= 68
        return when {
            two && s.contentEquals(sel("transfer(address,uint256)")) -> Call.Transfer(Addresses.checksum(w(0).copyOfRange(12, 32)), BigInteger(1, w(1)))
            two && (s.contentEquals(sel("approve(address,uint256)")) || s.contentEquals(sel("increaseAllowance(address,uint256)")) || s.contentEquals(sel("increaseApproval(address,uint256)"))) ->
                Call.Approve(Addresses.checksum(w(0).copyOfRange(12, 32)), BigInteger(1, w(1)))
            // Permit2 keeps permissions for every token in one place; the first word names the token.
            data.size >= 132 && s.contentEquals(sel("approve(address,address,uint160,uint48)")) -> Call.Approve(Addresses.checksum(w(1).copyOfRange(12, 32)), BigInteger(1, w(2)), Addresses.checksum(w(0).copyOfRange(12, 32)))
            two && s.contentEquals(sel("setApprovalForAll(address,bool)")) -> Call.ApproveAll(Addresses.checksum(w(0).copyOfRange(12, 32)), w(1).any { it != 0.toByte() }) // old contracts take any number but zero for a yes
            else -> Call.Other(s.hex(true))
        }
    }
}

object EvmMessage {
    fun personalHash(msg: ByteArray): ByteArray = keccak256("\u0019Ethereum Signed Message:\n${msg.size}".toByteArray() + msg)

    /** Signature in the 27/28 form that dApps expect. */
    fun sign(key: ByteArray, hash: ByteArray): String = secpSignRecoverable(key, hash).also { it[64] = (it[64] + 27).toByte() }.hex(true)
}

/** EIP-712 typed data hashing (eth_signTypedData_v4). */
class TypedData(json: String) {
    private val root = Json.parseToJsonElement(json).jsonObject
    private val types: Map<String, List<Pair<String, String>>> = root.getValue("types").jsonObject.mapValues { (_, v) ->
        v.jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content to it.jsonObject.getValue("type").jsonPrimitive.content }
    }
    val primaryType: String = root.getValue("primaryType").jsonPrimitive.content
    val domain: JsonObject = root["domain"]?.jsonObject ?: JsonObject(emptyMap())
    val message: JsonObject = root.getValue("message").jsonObject
    val chainId: Long? = domain["chainId"]?.jsonPrimitive?.content?.let { num(it).toLong() }

    fun hash(): ByteArray {
        val domainTypes = types["EIP712Domain"] ?: listOf("name" to "string", "version" to "string", "chainId" to "uint256", "verifyingContract" to "address", "salt" to "bytes32").filter { it.first in domain }
        val all = types + ("EIP712Domain" to domainTypes)
        val head = byteArrayOf(0x19, 0x01) + struct("EIP712Domain", domain, all)
        return keccak256(if (primaryType == "EIP712Domain") head else head + struct(primaryType, message, all))
    }

    /** Exactly what the signature covers: a site may add fields to the message that are not in the types, to show one thing and have another signed. */
    val signed: JsonObject get() = pick(primaryType, message)
    private fun pick(type: String, v: JsonObject): JsonObject = JsonObject(types.getValue(type).associate { (n, t) -> n to pick(t, v[n] ?: JsonNull) })
    private fun pick(t: String, v: JsonElement): JsonElement = if (t.endsWith("]") && v is JsonArray) JsonArray(v.map { pick(t.substringBeforeLast('['), it) }) else if (t in types && v is JsonObject) pick(t, v) else v
    /** Whether the signature can let someone move tokens: told by the names of the structures in use and of their fields. */
    val spends: Boolean by lazy {
        val seen = HashSet<String>(); fun walk(t: String) { val b = t.substringBefore('['); if (b in types && seen.add(b)) types.getValue(b).forEach { walk(it.second) } }; walk(primaryType)
        seen.any { SPEND.containsMatchIn(it) } || seen.any { t -> types.getValue(t).any { (n, _) -> n.lowercase() in setOf("spender", "operator", "delegate", "taker", "offerer", "allowed") } }
    }
    val contract: String? get() = domain["verifyingContract"]?.let { (it as? JsonPrimitive)?.contentOrNull }?.let { Addresses.normalize(Family.EVM, it.lowercase()) }

    private fun struct(type: String, value: JsonObject, all: Map<String, List<Pair<String, String>>>): ByteArray {
        var enc = keccak256(encodeType(type, all).toByteArray())
        for ((name, t) in all.getValue(type)) enc += field(t, value[name] ?: JsonNull, all)
        return keccak256(enc)
    }

    private fun encodeType(type: String, all: Map<String, List<Pair<String, String>>>): String {
        val seen = sortedSetOf<String>()
        fun walk(t: String) { val b = t.substringBefore('['); if (b in all && seen.add(b)) all.getValue(b).forEach { walk(it.second) } }
        walk(type); seen.remove(type)
        return (listOf(type) + seen).joinToString("") { t -> t + all.getValue(t).joinToString(",", "(", ")") { "${it.second} ${it.first}" } }
    }

    private companion object { val SPEND = Regex("permit|allowance|order|delegat|transferfrom|bulk|forwardrequest|metatransaction|useroperation|safetx", RegexOption.IGNORE_CASE) }
    private fun num(s: String): BigInteger { require(s.length <= 90) { "number too long" }; return if (s.startsWith("0x")) s.hexToBig() else s.toBigDecimal().also { require(it.scale() > -100) { "number too large" } }.toBigIntegerExact() }

    private fun field(t: String, v: JsonElement, all: Map<String, List<Pair<String, String>>>): ByteArray {
        if (t.endsWith("]")) {
            val inner = t.substringBeforeLast('[')
            return keccak256(v.jsonArray.fold(ByteArray(0)) { a, x -> a + field(inner, x, all) })
        }
        if (t in all) return if (v is JsonNull) ByteArray(32) else struct(t, v.jsonObject, all)
        if (v is JsonNull) return if (t == "string" || t == "bytes") keccak256(ByteArray(0)) else ByteArray(32)
        val s = v.jsonPrimitive.content
        return when {
            t == "string" -> keccak256(s.toByteArray())
            t == "bytes" -> keccak256(s.unhex())
            t == "bool" -> ByteArray(31) + (if (s == "true" || s == "1") 1 else 0).toByte()
            t == "address" -> s.unhex().leftPad(32)
            t.startsWith("bytes") -> s.unhex().let { it + ByteArray(32 - it.size) }
            t.startsWith("uint") -> num(s).unsignedBytes().leftPad(32)
            t.startsWith("int") -> num(s).let { n -> (if (n.signum() < 0) n + BigInteger.ONE.shiftLeft(256) else n).unsignedBytes().leftPad(32) }
            else -> error("unknown type $t")
        }
    }
}
