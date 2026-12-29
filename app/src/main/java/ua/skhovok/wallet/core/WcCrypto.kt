package ua.skhovok.wallet.core

import kotlinx.serialization.json.*
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.*
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.math.ec.rfc7748.X25519
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64

/** The cryptography WalletConnect v2 prescribes: X25519, HKDF, ChaCha20-Poly1305 and signed tokens. */
object WcCrypto {
    private val rnd = SecureRandom()
    fun random(n: Int) = ByteArray(n).also { rnd.nextBytes(it) }
    fun publicKey(secret: ByteArray) = ByteArray(32).also { X25519.scalarMultBase(secret, 0, it, 0) }

    /** Both sides reach the same key from their own secret and the other's public key. */
    fun sharedKey(secret: ByteArray, peer: ByteArray): ByteArray {
        val s = ByteArray(32); require(X25519.calculateAgreement(secret, 0, peer, 0, s, 0)) { "bad public key" }
        return ByteArray(32).also { o -> HKDFBytesGenerator(SHA256Digest()).run { init(HKDFParameters(s, null, null)); generateBytes(o, 0, 32) } }
    }
    /** A channel is named by the hash of its key, so the relay learns nothing about the key. */
    fun topic(key: ByteArray) = sha256(key).hex()

    private fun box(seal: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray = ChaCha20Poly1305().run {
        init(seal, AEADParameters(KeyParameter(key), 128, iv)); val o = ByteArray(getOutputSize(data.size)); val n = processBytes(data, 0, data.size, o, 0); doFinal(o, n); o
    }
    fun seal(key: ByteArray, text: String): String { val iv = random(12); return Base64.getEncoder().encodeToString(byteArrayOf(0) + iv + box(true, key, iv, text.toByteArray())) }
    fun open(key: ByteArray, message: String): String {
        val b = Base64.getDecoder().decode(message); require(b.size > 29 && b[0] == 0.toByte()) { "unknown envelope" }
        return String(box(false, key, b.copyOfRange(1, 13), b.copyOfRange(13, b.size)))
    }

    private fun b64url(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    /** The token a client shows to the relay. Its identity is a throwaway key that has nothing to do with the wallet. */
    fun relayToken(seed: ByteArray, audience: String, nowSeconds: Long): String {
        val did = "did:key:z" + base58(byteArrayOf(0xed.toByte(), 0x01) + ed25519Public(seed))
        val body = buildJsonObject { put("iss", did); put("sub", random(32).hex()); put("aud", audience); put("iat", nowSeconds); put("exp", nowSeconds + 86_400) }
        val text = b64url("""{"alg":"EdDSA","typ":"JWT"}""".toByteArray()) + "." + b64url(body.toString().toByteArray())
        return text + "." + b64url(ed25519Sign(seed, text.toByteArray()))
    }

    private val p256 = CustomNamedCurves.getByName("secp256r1").let { ECDomainParameters(it.curve, it.g, it.n, it.h) }

    /** Checks an ES256 token and returns its contents, or null when the signature is wrong. */
    fun verifyEs256(token: String, x: String, y: String): JsonObject? = runCatching {
        val (h, p, s) = token.split('.'); val d = Base64.getUrlDecoder(); val sig = d.decode(s); if (sig.size != 64) return null
        val q = p256.curve.createPoint(BigInteger(1, d.decode(x)), BigInteger(1, d.decode(y))); require(q.isValid)
        val ok = ECDSASigner().run { init(false, ECPublicKeyParameters(q, p256)); verifySignature(sha256("$h.$p".toByteArray()), BigInteger(1, sig.copyOf(32)), BigInteger(1, sig.copyOfRange(32, 64))) }
        if (ok) Json.parseToJsonElement(String(d.decode(p))).jsonObject else null
    }.getOrNull()
}
