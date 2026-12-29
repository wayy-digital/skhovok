package ua.skhovok.wallet

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.nio.file.Files

class VaultTest {
    private val dir = Files.createTempDirectory("vault").toFile(); private val file = File(dir, "vault.json"); private val keys = MemoryKeys()
    private val secret = Secret(words = List(12) { "abandon" })

    @Test fun pinOpensAndSecretsStayEncrypted() = runBlocking {
        val v = Vault(file, keys); v.create("482915"); v.put("a", secret); assertFalse("abandon" in file.readText()); v.lock(); assertThrows(IllegalStateException::class.java) { v.get("a") }
        val again = Vault(file, keys); assertEquals(PinResult.Wrong(4), again.unlock("000001")); assertEquals(PinResult.Ok, again.unlock("482915")); assertEquals(secret, again.get("a"))
        again.changePin("731406"); again.lock(); assertTrue(again.unlock("482915") is PinResult.Wrong); assertEquals(PinResult.Ok, again.unlock("731406")); assertEquals(secret, again.get("a"))
    }
    @Test fun guessingIsSlowedDown() = runBlocking {
        var now = 1_000_000L; var boot = 7; fun open() = Vault(file, keys) { Uptime(boot, now) }
        fun waits(r: PinResult, ms: Long) = assertTrue("$r", r is PinResult.Wait && kotlin.math.abs(r.ms - ms) < 3000)
        val v = open(); v.create("482915"); v.lock()
        repeat(4) { assertEquals(PinResult.Wrong(4 - it), v.unlock("11111$it")) }; waits(v.unlock("111115"), 30_000)
        now += 1000; waits(v.unlock("482915"), 29_000); now += 30_000; waits(open().unlock("111116"), 60_000); now += 30_000; waits(open().unlock("482915"), 30_000)
        // A restart begins the pause anew instead of ending it.
        boot++; now = 5000; waits(open().unlock("482915"), 60_000); now += 59_000; waits(open().unlock("482915"), 1000); now += 2000; assertEquals(PinResult.Ok, open().unlock("482915"))
        val again = open(); assertEquals("a good PIN clears the count", PinResult.Wrong(4), again.unlock("111111"))
    }
    @Test fun biometricOpens() = runBlocking {
        val v = Vault(file, keys); v.create("482915"); v.put("a", secret); v.enroll(v.enrollCipher()); v.lock(); assertTrue(v.unlockWith(v.biometricCipher()!!)); assertEquals(secret, v.get("a")); v.dropBiometric(); assertNull(v.biometricCipher())
    }
    @Test fun backupRoundTrip() = runBlocking {
        val w = Wallet("1", "Мій", WalletKind.MNEMONIC, mapOf(Family.BTC to "bc1q")); val text = Backup.seal(Backup.Content(listOf(Backup.Item(w, secret))), "довгий пароль 1")
        assertFalse("abandon" in text); assertNull(Backup.open(text, "інший пароль 1")); assertEquals(secret, Backup.open(text, "довгий пароль 1")!!.items[0].secret); assertThrows(Exception::class.java) { runBlocking { Backup.open("{}", "x") } }; Unit
    }
}
