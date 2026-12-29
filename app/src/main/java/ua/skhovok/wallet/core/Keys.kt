package ua.skhovok.wallet.core

import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.Block
import fr.acinq.bitcoin.ByteVector64
import fr.acinq.bitcoin.Crypto
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.MnemonicCode
import fr.acinq.bitcoin.PrivateKey
import fr.acinq.bitcoin.byteVector32
import fr.acinq.bitcoin.utils.Either
import org.bouncycastle.math.ec.rfc8032.Ed25519
import java.security.SecureRandom

/** Groups of networks that share one key and one address format. */
enum class Family { BTC, EVM, SOL, TRON }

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
class KeySet(
    private val btc: ByteArray? = null,
    private val evm: ByteArray? = null,
    private val sol: ByteArray? = null,
    private val tron: ByteArray? = null,
) {
    fun key(f: Family): ByteArray = when (f) { Family.BTC -> btc; Family.EVM -> evm; Family.SOL -> sol; Family.TRON -> tron }
        ?: error("This wallet has no key for $f")

    fun addresses(): Map<Family, String> = buildMap {
        btc?.let { put(Family.BTC, Addresses.btc(PrivateKey(it).publicKey().value.toByteArray())) }
        evm?.let { put(Family.EVM, Addresses.evm(it)) }
        sol?.let { put(Family.SOL, base58(ed25519Public(it))) }
        tron?.let { put(Family.TRON, Addresses.tron(it)) }
    }

    fun wipe() { btc?.fill(0); evm?.fill(0); sol?.fill(0); tron?.fill(0) }

    companion object {
        fun fromMnemonic(words: List<String>, solPath: SolPath = SolPath.PHANTOM): KeySet {
            val seed = Mnemonic.seed(words)
            val master = DeterministicWallet.generate(seed)
            fun k(path: String) = master.derivePrivateKey(path).privateKey.value.toByteArray()
            return KeySet(
                btc = k("m/84'/0'/0'/0/0"),
                evm = k("m/44'/60'/0'/0/0"),
                sol = slip10(seed, solPath.path),
                tron = k("m/44'/195'/0'/0/0"),
            ).also { seed.fill(0) }
        }

        /** Accepts hex keys (EVM, TRON), WIF (Bitcoin) and base58 or hex (Solana). */
        fun fromPrivateKey(family: Family, text: String): KeySet {
            val t = text.trim()
            return when (family) {
                Family.EVM -> KeySet(evm = secpKey(t))
                Family.TRON -> KeySet(tron = secpKey(t))
                Family.BTC -> KeySet(btc = if (t.removePrefix("0x").length == 64 && t.isHex()) secpKey(t) else {
                    val raw = unbase58Check(t)
                    require(raw[0] == 0x80.toByte() && raw.size == 34 && raw[33] == 1.toByte()) { "not a compressed WIF key" }
                    raw.copyOfRange(1, 33).also { require(Crypto.isPrivKeyValid(it)) }
                })
                Family.SOL -> {
                    val raw = if (t.isHex() && t.removePrefix("0x").length in setOf(64, 128)) t.unhex() else unbase58(t)
                    require(raw.size == 32 || raw.size == 64) { "wrong key length" }
                    val seed = raw.copyOf(32)
                    if (raw.size == 64) require(ed25519Public(seed).contentEquals(raw.copyOfRange(32, 64))) { "key does not match" }
                    KeySet(sol = seed)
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
    fun btc(pub: ByteArray): String = Bitcoin.computeP2WpkhAddress(fr.acinq.bitcoin.PublicKey(pub), Block.LivenetGenesisBlock.hash)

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
            Family.BTC -> (Bitcoin.addressToPublicKeyScript(Block.LivenetGenesisBlock.hash, t) as? Either.Right)?.let { fr.acinq.bitcoin.Script.write(it.value) }?.takeIf { s ->
                // Only the kinds that have rules for spending: what is sent to a version yet to come may be taken by anyone.
                fun starts(vararg b: Int) = b.withIndex().all { (i, x) -> s[i] == x.toByte() }
                s.size == 25 && starts(0x76, 0xa9, 0x14) || s.size == 23 && starts(0xa9, 0x14) || s.size == 22 && starts(0x00, 0x14) || s.size == 34 && (starts(0x00, 0x20) || starts(0x51, 0x20)) }?.let { t }
        }
    }.getOrNull()

    fun tronToEvmBytes(addr: String): ByteArray = unbase58Check(addr).copyOfRange(1, 21)
    fun tronHexToBase58(hex: String): String = base58Check(hex.unhex())

    fun detect(text: String): Family? = Family.entries.firstOrNull { normalize(it, text) != null }
}

/** What a scanned QR code or a pasted payment link holds. */
data class PaymentLink(val address: String, val family: Family?, val amount: String? = null, val chainId: Long? = null) {
    companion object {
        fun parse(raw: String): PaymentLink? {
            val t = raw.trim()
            val scheme = t.substringBefore(':', "").lowercase()
            if (scheme.isEmpty() || t.startsWith("0x")) return Addresses.detect(t)?.let { PaymentLink(t, it) }
            val rest = t.substringAfter(':').removePrefix("//")
            val path = rest.substringBefore('?').removePrefix("pay-")
            val query = rest.substringAfter('?', "").split('&').mapNotNull { p -> p.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            val family = when (scheme) { "bitcoin" -> Family.BTC; "ethereum" -> Family.EVM; "solana" -> Family.SOL; "tron" -> Family.TRON; else -> return null }
            val addr = path.substringBefore('@').substringBefore('/')
            // A contract call link (ethereum:<token>/transfer) names a token, not a person: refuse to treat it as a recipient.
            if (family == Family.EVM && path.contains('/')) return null
            Addresses.normalize(family, addr) ?: return null
            return PaymentLink(addr, family, query["amount"]?.takeIf { Regex("\\d{1,30}(\\.\\d{1,30})?").matches(it) }, path.substringAfter('@', "").toLongOrNull())
        }
    }
}
