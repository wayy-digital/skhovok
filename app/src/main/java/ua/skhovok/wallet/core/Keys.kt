package ua.skhovok.wallet.core

import fr.acinq.bitcoin.ByteVector64
import fr.acinq.bitcoin.Crypto
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.MnemonicCode
import fr.acinq.bitcoin.PrivateKey
import fr.acinq.bitcoin.byteVector32
import org.bouncycastle.math.ec.rfc8032.Ed25519
import java.security.SecureRandom

/** Groups of networks that share one key and one address format. */
enum class Family { BTC, EVM, SOL, TRON, LTC, DOGE, TON }

object Mnemonic {
    val words: List<String> get() = MnemonicCode.englishWordlist
    private val wordSet by lazy { words.toHashSet() }

    fun generate(wordCount: Int = 12): List<String> {
        val entropy = ByteArray(if (wordCount == 24) 32 else 16)
        SecureRandom().nextBytes(entropy)
        return MnemonicCode.toMnemonics(entropy).also { entropy.fill(0) }
    }

    fun split(text: String): List<String> = text.trim().lowercase().split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
    fun isWord(w: String) = w in wordSet
    fun suggest(prefix: String): List<String> = if (prefix.isEmpty()) emptyList() else words.filter { it.startsWith(prefix) }.take(4)
    fun isValid(list: List<String>): Boolean =
        list.size in setOf(12, 15, 18, 21, 24) && runCatching { MnemonicCode.validate(list) }.isSuccess

    fun seed(list: List<String>, passphrase: String = ""): ByteArray = MnemonicCode.toSeed(list, passphrase)
}

/** Solana wallets disagree on the derivation path, so the user can switch between the two common ones. */
enum class SolPath(val path: IntArray, val label: String) {
    PHANTOM(intArrayOf(44, 501, 0, 0), "m/44'/501'/0'/0'"),
    TRUST(intArrayOf(44, 501, 0), "m/44'/501'/0'"),
}

/** Private keys of one wallet. Lives in memory only while something is being signed. */
class KeySet(private val keys: Map<Family, ByteArray>) {
    constructor(f: Family, key: ByteArray) : this(mapOf(f to key))
    fun key(f: Family): ByteArray = keys[f] ?: error("This wallet has no key for $f")

    fun addresses(): Map<Family, String> = keys.mapValues { (f, k) -> when (f) {
        Family.BTC, Family.LTC, Family.DOGE -> Btc.kind(f).address(PrivateKey(k).publicKey().value.toByteArray())
        Family.EVM -> Addresses.evm(k)
        Family.SOL -> base58(ed25519Public(k))
        Family.TRON -> Addresses.tron(k)
        Family.TON -> Ton.address(ed25519Public(k)).text(false)
    } }

    fun wipe() { keys.values.forEach { it.fill(0) } }

    companion object {
        fun fromMnemonic(words: List<String>, solPath: SolPath = SolPath.PHANTOM): KeySet {
            val seed = Mnemonic.seed(words)
            val master = DeterministicWallet.generate(seed)
            fun k(path: String) = master.derivePrivateKey(path).privateKey.value.toByteArray()
            return KeySet(mapOf(
                Family.BTC to k("m/84'/0'/0'/0/0"),
                Family.EVM to k("m/44'/60'/0'/0/0"),
                Family.SOL to slip10(seed, solPath.path),
                Family.TRON to k("m/44'/195'/0'/0/0"),
                Family.LTC to k("m/84'/2'/0'/0/0"),
                Family.DOGE to k("m/44'/3'/0'/0/0"),
                Family.TON to slip10(seed, intArrayOf(44, 607, 0)),
            )).also { seed.fill(0) }
        }

        /** Accepts hex keys (EVM, TRON, TON), WIF (Bitcoin and its relatives) and base58 or hex (Solana). */
        fun fromPrivateKey(family: Family, text: String): KeySet {
            val t = text.trim()
            return when (family) {
                Family.EVM, Family.TRON -> KeySet(family, secpKey(t))
                Family.BTC, Family.LTC, Family.DOGE -> KeySet(family, if (t.removePrefix("0x").length == 64 && t.isHex()) secpKey(t) else {
                    val raw = unbase58Check(t)
                    require(raw[0] == Btc.kind(family).wif.toByte() && raw.size == 34 && raw[33] == 1.toByte()) { "not a compressed WIF key" }
                    raw.copyOfRange(1, 33).also { require(Crypto.isPrivKeyValid(it)) }
                })
                Family.SOL, Family.TON -> {
                    val raw = if (t.isHex() && t.removePrefix("0x").length in setOf(64, 128)) t.unhex() else { require(family == Family.SOL) { "a key is 64 hex characters" }; unbase58(t) }
                    require(raw.size == 32 || raw.size == 64) { "wrong key length" }
                    val seed = raw.copyOf(32)
                    if (raw.size == 64) require(ed25519Public(seed).contentEquals(raw.copyOfRange(32, 64))) { "key does not match" }
                    KeySet(family, seed)
                }
            }
        }

        private fun secpKey(t: String): ByteArray {
            require(t.isHex() && t.removePrefix("0x").length == 64) { "a key is 64 hex characters" }
            return t.unhex().also { require(Crypto.isPrivKeyValid(it)) { "key out of range" } }
        }

        /** SLIP-0010 for ed25519: hardened steps only. */
        fun slip10(seed: ByteArray, path: IntArray): ByteArray {
            var i = hmacSha512("ed25519 seed".toByteArray(), seed)
            for (p in path) {
                val idx = p.toLong() or 0x80000000L
                val data = byteArrayOf(0) + i.copyOf(32) + ByteArray(4) { (idx shr (24 - 8 * it)).toByte() }
                i = hmacSha512(i.copyOfRange(32, 64), data)
            }
            return i.copyOf(32)
        }
    }
}

fun ed25519Public(seed: ByteArray): ByteArray = ByteArray(32).also { Ed25519.generatePublicKey(seed, 0, it, 0) }
fun ed25519Sign(seed: ByteArray, msg: ByteArray): ByteArray = ByteArray(64).also { Ed25519.sign(seed, 0, msg, 0, msg.size, it, 0) }

/** 65 bytes: r, s, then the recovery id (0 or 1). */
fun secpSignRecoverable(key: ByteArray, hash: ByteArray): ByteArray {
    val priv = PrivateKey(key)
    val sig: ByteVector64 = Crypto.sign(hash.byteVector32(), priv)
    val pub = priv.publicKey()
    for (rec in 0..1) if (Crypto.recoverPublicKey(sig, hash, rec) == pub) return sig.toByteArray() + rec.toByte()
    error("no recovery id")
}

object Addresses {
    private fun uncompressed(key: ByteArray) = PrivateKey(key).publicKey().toUncompressedBin()
    fun evm(key: ByteArray): String = checksum(keccak256(uncompressed(key).copyOfRange(1, 65)).copyOfRange(12, 32))
    fun tron(key: ByteArray): String = base58Check(byteArrayOf(0x41) + keccak256(uncompressed(key).copyOfRange(1, 65)).copyOfRange(12, 32))

    /** EIP-55 mixed-case checksum. */
    fun checksum(addr: ByteArray): String {
        val h = addr.hex(); val k = keccak256(h.toByteArray()).hex()
        return "0x" + h.mapIndexed { i, c -> if (c.isLetter() && Character.digit(k[i], 16) >= 8) c.uppercaseChar() else c }.joinToString("")
    }

    /** Returns the address in its canonical form, or null when it is not valid for this family. */
    fun normalize(family: Family, text: String): String? = runCatching {
        val t = text.trim()
        when (family) {
            Family.EVM -> {
                if (!t.startsWith("0x") || t.length != 42 || !t.isHex()) return null
                val sum = checksum(t.unhex()); val body = t.substring(2)
                if (body != body.lowercase() && body != body.uppercase() && sum != t) return null
                sum
            }
            Family.TRON -> if (unbase58Check(t).let { it.size == 21 && it[0] == 0x41.toByte() }) t else null
            Family.SOL -> if (t.length in 32..44 && unbase58(t).size == 32) t else null
            Family.BTC, Family.LTC, Family.DOGE -> Btc.kind(family).read(t)?.let { t }
            // Every spelling of one address becomes the same, so that it can be compared with those already known.
            Family.TON -> TonAddress.parse(t)?.text(false)
        }
    }.getOrNull()

    fun tronToEvmBytes(addr: String): ByteArray = unbase58Check(addr).copyOfRange(1, 21)
    fun tronHexToBase58(hex: String): String = base58Check(hex.unhex())

    fun detect(text: String): Family? = Family.entries.firstOrNull { normalize(it, text) != null }
}

/** What a scanned QR code or a pasted payment link holds. */
data class PaymentLink(val address: String, val family: Family?, val amount: String? = null, val chainId: Long? = null, /** Words that have to go along with the money. */ val memo: String? = null) {
    companion object {
        const val MEMO = 120
        fun parse(raw: String): PaymentLink? {
            val t = raw.trim()
            val scheme = t.substringBefore(':', "").lowercase()
            if (scheme.isEmpty() || t.startsWith("0x")) return Addresses.detect(t)?.let { PaymentLink(t, it) }
            val rest = t.substringAfter(':').removePrefix("//")
            val path = rest.substringBefore('?').removePrefix("pay-")
            val query = rest.substringAfter('?', "").split('&').mapNotNull { p -> p.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val family = when (scheme) { "bitcoin" -> Family.BTC; "ethereum" -> Family.EVM; "solana" -> Family.SOL; "tron" -> Family.TRON; "litecoin" -> Family.LTC; "dogecoin" -> Family.DOGE; "ton" -> Family.TON; else -> return null }
            val addr = if (family == Family.TON) path.removePrefix("transfer/").substringBefore('/') else path.substringBefore('@').substringBefore('/')
            // A contract call link (ethereum:<token>/transfer) names a token, not a person: refuse to treat it as a recipient.
            if (family == Family.EVM && path.contains('/')) return null
            Addresses.normalize(family, addr) ?: return null
            if (family == Family.TON) {
                // The sum is in the smallest parts. A link that names a token or a ready message is not a simple payment, and to fill half of it in would mislead.
                if ("jetton" in query || "bin" in query || "init" in query) return PaymentLink(addr, family)
                return PaymentLink(addr, family, query["amount"]?.takeIf { Regex("\\d{1,20}").matches(it) }?.let { java.math.BigDecimal(it).movePointLeft(9).stripTrailingZeros().toPlainString() }, memo = query["text"]?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.tidy()?.take(MEMO)?.ifEmpty { null })
            }
            return PaymentLink(addr, family, query["amount"]?.takeIf { Regex("\\d{1,30}(\\.\\d{1,30})?").matches(it) }, path.substringAfter('@', "").toLongOrNull())
        }
    }
}
