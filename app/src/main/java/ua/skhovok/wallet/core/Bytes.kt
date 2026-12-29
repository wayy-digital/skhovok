package ua.skhovok.wallet.core

import fr.acinq.bitcoin.Base58
import org.bouncycastle.crypto.digests.KeccakDigest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.KeyParameter
import java.io.ByteArrayOutputStream
import java.math.BigInteger

private const val HEX = "0123456789abcdef"

fun ByteArray.hex(prefix: Boolean = false): String {
    val sb = StringBuilder(size * 2 + 2)
    if (prefix) sb.append("0x")
    for (b in this) { sb.append(HEX[(b.toInt() shr 4) and 15]); sb.append(HEX[b.toInt() and 15]) }
    return sb.toString()
}

fun String.unhex(): ByteArray {
    var s = if (startsWith("0x") || startsWith("0X")) substring(2) else this
    if (s.length % 2 == 1) s = "0$s"
    return ByteArray(s.length / 2) {
        val hi = Character.digit(s[it * 2], 16); val lo = Character.digit(s[it * 2 + 1], 16)
        require(hi >= 0 && lo >= 0) { "invalid hex" }
        ((hi shl 4) or lo).toByte()
    }
}

fun String.isHex(): Boolean {
    val s = removePrefix("0x")
    return s.isNotEmpty() && s.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
}

/** Signs that cannot be seen but turn the rest of the text around or hide in a name, so that "safe" may read as something else. */
private fun Char.sly() = this in '\u202A'..'\u202E' || this in '\u2066'..'\u2069' || this in '\u2060'..'\u2064' || this == '\u200B' || this == '\uFEFF' || this == '\u00AD' || this == '\u061C'
fun String.isSly() = any { it.sly() }
/** A name given by a stranger, fit for showing. */
fun String.tidy() = filter { !it.isISOControl() && !it.sly() }.trim()

/** Reads an RPC quantity such as "0x1a" (or an empty "0x"). */
fun String.hexToBig(): BigInteger = removePrefix("0x").let { if (it.isEmpty()) BigInteger.ZERO else BigInteger(it, 16) }
fun BigInteger.toQuantity(): String = "0x" + toString(16)

/** Unsigned big-endian bytes without a leading sign byte. Zero is an empty array, as RLP wants. */
fun BigInteger.unsignedBytes(): ByteArray {
    require(signum() >= 0)
    if (signum() == 0) return ByteArray(0)
    val b = toByteArray()
    return if (b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
}

fun ByteArray.leftPad(size: Int): ByteArray {
    require(this.size <= size) { "value does not fit in $size bytes" }
    return ByteArray(size - this.size) + this
}

fun keccak256(data: ByteArray): ByteArray = KeccakDigest(256).run {
    update(data, 0, data.size); ByteArray(32).also { doFinal(it, 0) }
}

fun sha256(data: ByteArray): ByteArray = SHA256Digest().run {
    update(data, 0, data.size); ByteArray(32).also { doFinal(it, 0) }
}

fun hmacSha512(key: ByteArray, data: ByteArray): ByteArray = HMac(SHA512Digest()).run {
    init(KeyParameter(key)); update(data, 0, data.size); ByteArray(64).also { doFinal(it, 0) }
}

fun base58(data: ByteArray): String = Base58.encode(data)
fun unbase58(s: String): ByteArray = Base58.decode(s)

/** Base58Check with a double SHA-256 checksum: used by TRON addresses and Bitcoin WIF keys. */
fun base58Check(payload: ByteArray): String = base58(payload + sha256(sha256(payload)).copyOf(4))
fun unbase58Check(s: String): ByteArray {
    val raw = unbase58(s)
    require(raw.size > 4) { "too short" }
    val body = raw.copyOfRange(0, raw.size - 4)
    require(sha256(sha256(body)).copyOf(4).contentEquals(raw.copyOfRange(raw.size - 4, raw.size))) { "bad checksum" }
    return body
}

class ByteWriter {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v and 0xff) }
    fun u32le(v: Long) = apply { for (i in 0..3) out.write((v shr (8 * i)).toInt() and 0xff) }
    fun u64le(v: Long) = apply { for (i in 0..7) out.write((v shr (8 * i)).toInt() and 0xff) }
    fun bytes(b: ByteArray) = apply { out.write(b, 0, b.size) }
    fun done(): ByteArray = out.toByteArray()
}
