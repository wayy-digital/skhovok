package ua.skhovok.wallet.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.bouncycastle.crypto.generators.SCrypt
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
internal fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)
internal fun randomBytes(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }

internal object Aes {
    fun seal(key: SecretKey, plain: ByteArray, aad: String = ""): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key); updateAAD(aad.toByteArray()); iv + doFinal(plain)
    }
    fun open(key: SecretKey, box: ByteArray, aad: String = ""): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, box, 0, 12)); updateAAD(aad.toByteArray()); doFinal(box, 12, box.size - 12)
    }
    fun key(b: ByteArray) = SecretKeySpec(b, "AES")
}

/** Keys that never leave the phone's secure hardware. Tests replace this with an in-memory version. */
interface DeviceKeys {
    fun main(): SecretKey
    /** A key that works only right after a fingerprint or face check. */
    fun biometric(create: Boolean): SecretKey?
    fun clear()
}

class KeystoreKeys : DeviceKeys {
    private val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun make(alias: String, bio: Boolean): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
            .apply { if (bio) { setUserAuthenticationRequired(true); setInvalidatedByBiometricEnrollment(true) } }.build())
        generateKey()
    }
    private fun find(alias: String) = ks.getKey(alias, null) as? SecretKey
    override fun main() = find("skhovok.main") ?: make("skhovok.main", false)
    override fun biometric(create: Boolean): SecretKey? = if (create) { runCatching { ks.deleteEntry("skhovok.bio") }; make("skhovok.bio", true) } else find("skhovok.bio")
    override fun clear() { listOf("skhovok.main", "skhovok.bio").forEach { runCatching { ks.deleteEntry(it) } } }
}

sealed interface PinResult {
    data object Ok : PinResult
    data class Wrong(val left: Int) : PinResult
    /** How long is left, in milliseconds. */ data class Wait(val ms: Long) : PinResult
}

/**
 * Holds recovery phrases and keys.
 *
 * A random vault key encrypts every secret. The vault key itself is stored only wrapped: first with a key made from
 * the PIN (scrypt), then with a key inside the phone's secure hardware. Copying the files off the phone is therefore
 * not enough to start guessing the PIN.
 */
/** Time that cannot be set by hand: how many times the phone has been started and the milliseconds since the last start. */
class Uptime(val boot: Int, val ms: Long)

class Vault(private val file: File, private val keys: DeviceKeys, private val uptime: () -> Uptime = { Uptime(0, System.nanoTime() / 1_000_000) }) {
    @Serializable
    private data class Disk(
        val salt: String = "", val pinBox: String = "", val bioBox: String? = null, val secrets: Map<String, String> = emptyMap(),
        val fails: Int = 0, /** Before 1.15.0: the end of the pause by the phone's clock. */ val waitUntil: Long = 0,
        /** The pause after wrong PINs, in milliseconds, with the start of it by the time since the phone was turned on. */ val pause: Long = 0, val since: Long = 0, val boot: Int = -1,
    )

    private var disk: Disk? = if (file.exists()) runCatching { json.decodeFromString<Disk>(file.readText()) }.getOrNull() else null
    private var vaultKey: ByteArray? = null
    private val _unlocked = MutableStateFlow(false)
    val unlocked: StateFlow<Boolean> = _unlocked
    val exists get() = disk != null
    /** The wallets whose keys are here. */ val ids: Set<String> get() = disk?.secrets?.keys.orEmpty()
    val hasBiometric get() = disk?.bioBox != null

    private fun save(d: Disk) { disk = d; writeAtomic(file, json.encodeToString(d)) }
    private fun open(key: ByteArray) { vaultKey = key; _unlocked.value = true }
    private fun need() = Aes.key(vaultKey ?: error("locked"))

    private fun pinKey(pin: String, salt: ByteArray) = Aes.key(SCrypt.generate(pin.toByteArray(), salt, 1 shl 15, 8, 1, 32))
    private fun wrap(pin: String, salt: ByteArray, key: ByteArray) = b64(Aes.seal(keys.main(), Aes.seal(pinKey(pin, salt), key, "pin"), "device"))

    suspend fun create(pin: String) = withContext(Dispatchers.Default) {
        val key = randomBytes(32); val salt = randomBytes(16)
        // A file that is there and cannot be read may still hold somebody's keys. It is put aside, never written over.
        if (disk == null && file.exists()) file.renameTo(File(file.parentFile, "${file.name}.damaged-${System.currentTimeMillis()}"))
        save(Disk(salt = b64(salt), pinBox = wrap(pin, salt, key))); open(key)
    }

    /** What is left of the pause. It is measured by the time since the phone was turned on, so moving the clock changes nothing; a restart begins it anew. */
    private fun left(): Long {
        var d = disk!!; val t = uptime(); if (d.waitUntil > 0) { d = d.copy(waitUntil = 0, pause = pause(d.fails), since = t.ms, boot = t.boot); save(d) }
        if (d.pause == 0L) return 0; if (d.boot != t.boot || t.ms < d.since) { save(d.copy(since = t.ms, boot = t.boot)); return d.pause }
        return (d.since + d.pause - t.ms).coerceAtLeast(0)
    }
    private fun pause(fails: Int) = when { fails < 5 -> 0L; fails == 5 -> 30_000L; fails == 6 -> 60_000L; fails == 7 -> 300_000L; fails == 8 -> 900_000L; else -> 3_600_000L }
    private val one = kotlinx.coroutines.sync.Mutex()

    /** Checks the PIN. Five misses in a row start a growing pause. */
    suspend fun unlock(pin: String): PinResult = withContext(Dispatchers.Default) { one.withLock {
        left().let { if (it > 0) return@withContext PinResult.Wait(it) }
        // The miss is written down before the PIN is tried: closing the app halfway does not give the attempt back.
        val fails = disk!!.fails + 1; val pause = pause(fails); val t = uptime(); val d = disk!!.copy(fails = fails, pause = pause, since = t.ms, boot = t.boot); save(d)
        val inner = Aes.open(keys.main(), unb64(d.pinBox), "device")
        val key = runCatching { Aes.open(pinKey(pin, unb64(d.salt)), inner, "pin") }.getOrNull()
        if (key != null) { save(d.copy(fails = 0, pause = 0)); open(key); return@withContext PinResult.Ok }
        if (pause > 0) PinResult.Wait(pause) else PinResult.Wrong(5 - fails)
    } }

    suspend fun changePin(pin: String) = withContext(Dispatchers.Default) {
        val key = vaultKey ?: error("locked"); val salt = randomBytes(16)
        save(disk!!.copy(salt = b64(salt), pinBox = wrap(pin, salt, key)))
    }

    fun lock() { vaultKey?.fill(0); vaultKey = null; _unlocked.value = false }

    // Biometrics: the system unlocks the cipher after a successful scan, then the cipher opens the vault key.
    fun enrollCipher(): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keys.biometric(true)) }
    fun enroll(c: Cipher) { save(disk!!.copy(bioBox = b64(c.iv + c.doFinal(vaultKey ?: error("locked"))))) }
    /** Null when biometrics were changed in system settings: the old key is dead and the PIN is needed. */
    fun biometricCipher(): Cipher? = runCatching {
        val box = unb64(disk?.bioBox ?: return null)
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, keys.biometric(false) ?: return null, GCMParameterSpec(128, box, 0, 12)) }
    }.getOrNull()
    fun unlockWith(c: Cipher): Boolean = runCatching { val box = unb64(disk!!.bioBox!!); open(c.doFinal(box, 12, box.size - 12)); disk!!.let { if (it.fails > 0) save(it.copy(fails = 0, waitUntil = 0, pause = 0)) } }.isSuccess
    fun dropBiometric() { disk?.let { save(it.copy(bioBox = null)) } }

    fun put(id: String, s: Secret) = save(disk!!.let { it.copy(secrets = it.secrets + (id to b64(Aes.seal(need(), json.encodeToString(s).toByteArray(), id)))) })
    fun get(id: String): Secret = json.decodeFromString(String(Aes.open(need(), unb64(disk!!.secrets.getValue(id)), id)))
    fun remove(id: String) = save(disk!!.let { it.copy(secrets = it.secrets - id) })
    fun wipe() { lock(); disk = null; file.delete(); keys.clear() }
}

fun writeAtomic(file: File, text: String) {
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.outputStream().use { it.write(text.toByteArray()); it.fd.sync() }
    if (!tmp.renameTo(file)) { file.delete(); check(tmp.renameTo(file)) { "cannot save" } }
}

/** A password-protected file with every wallet and contact, to keep outside the phone. */
object Backup {
    @Serializable data class Item(val wallet: Wallet, val secret: Secret?)
    @Serializable data class Content(val items: List<Item>, val contacts: List<Contact> = emptyList(), val customAssets: List<Asset> = emptyList())
    @Serializable private data class Envelope(val app: String = "skhovok", val v: Int = 1, val n: Int = 1 shl 16, val r: Int = 8, val salt: String, val box: String)

    suspend fun seal(c: Content, password: String): String = withContext(Dispatchers.Default) {
        val salt = randomBytes(16); val n = 1 shl 16
        json.encodeToString(Envelope(salt = b64(salt), box = b64(Aes.seal(Aes.key(SCrypt.generate(password.toByteArray(), salt, n, 8, 1, 32)), json.encodeToString(c).toByteArray(), "skhovok-backup"))))
    }
    /** Returns null when the password is wrong. Throws when the text is not a backup file. */
    suspend fun open(text: String, password: String): Content? = withContext(Dispatchers.Default) {
        val e = json.decodeFromString<Envelope>(text); require(e.app == "skhovok" && e.n in 1024..(1 shl 18) && e.r in 1..16)
        val key = Aes.key(SCrypt.generate(password.toByteArray(), unb64(e.salt), e.n, e.r, 1, 32))
        runCatching { json.decodeFromString<Content>(String(Aes.open(key, unb64(e.box), "skhovok-backup"))) }.getOrNull()
    }
}
