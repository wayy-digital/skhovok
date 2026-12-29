package ua.skhovok.wallet

import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.util.Date

class SafeTest {
    private val day = 86_400_000L; private val eth = Net.ETHEREUM.native; private val usdc = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDC" }
    private val w = Wallet("w", "Мій", WalletKind.MNEMONIC, mapOf(Family.EVM to "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", Family.BTC to "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"))
    private fun safe(a: Asset, v: String, until: Long, id: String = "1", wallet: String = "w") = Safe(id, wallet, a, a.raw(v.toBigDecimal()), 0, until)
    private fun state(vararg x: Safe) = AppState(wallets = listOf(w), data = mapOf("w" to WalletData(mapOf(eth.id to eth.raw("2".toBigDecimal()), usdc.id to usdc.raw("100".toBigDecimal())))), safes = x.toList())
    @After fun clean() = Clock.forget()

    @Test fun `what is put away is not free`() { val now = 1_000_000L; val s = state(safe(usdc, "30", now + day), safe(usdc, "20", now + 2 * day, "2"), safe(eth, "1", now + day, "3"), safe(usdc, "50", now + day, "4", "another"))
        fun f(a: Asset, t: Long) = a.amount(s.free(w, a, t)).toPlainString().toBigDecimal().stripTrailingZeros().toPlainString()
        assertEquals("50", f(usdc, now)); assertEquals("1", f(eth, now)); assertEquals("the first has opened", "80", f(usdc, now + day)); assertEquals("100", f(usdc, now + 2 * day))
        assertEquals("never below nothing", BigInteger.ZERO, state(safe(usdc, "500", now + 1)).free(w, usdc, now)) }
    @Test fun `opening is told once`() { val s = state(safe(usdc, "1", 100), safe(usdc, "1", 900, "2")); val (a, l) = s.opened(500); assertEquals(listOf("1"), l.map { it.id }); assertTrue(a.opened(500).second.isEmpty()); assertEquals(listOf("2"), a.opened(900).second.map { it.id }); assertEquals(2, a.safes.size) }
    @Test fun `only a long wait can be cut`() { val x = safe(usdc, "1", 3 * day); assertTrue(x.hurry(0)); assertFalse(x.hurry(2 * day)); assertFalse(x.copy(early = true).hurry(0)) }
    @Test fun `the phone's clock does not open it`() { assertFalse(Clock.sure); val far = System.currentTimeMillis() - 40 * day; Clock.heard(Date(far), true); assertFalse("a stored copy tells nothing", Clock.sure); Clock.heard(null, false); assertFalse(Clock.sure)
        Clock.heard(Date(far), false); assertTrue(Clock.sure); assertTrue(kotlin.math.abs(Clock.now() - far) < 2000); assertTrue("the server's word is believed, not the phone's", safe(usdc, "1", far + day).shut(Clock.now())) }
    @Test fun `a little stays outside for fees`() { val s = state(); assertEquals(s.free(w, usdc, 0), s.storable(w, usdc)); val left = s.free(w, eth) - s.storable(w, eth); assertTrue(left >= FeeCoin.enough(Net.ETHEREUM)); assertTrue(left < eth.raw("0.001".toBigDecimal())) }
    @Test fun `it survives a restart and goes with its wallet`() { runBlocking { val d = Files.createTempDirectory("safe").toFile(); val k = MemoryKeys(); val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()); fun repo() = Repo(File(d, "l"), Store(File(d, "s"), scope), Vault(File(d, "v"), k), scope, File(d, "w"), k)
        val r = repo(); r.vault.create("482915"); val m = r.addMnemonic("Мій", Mnemonic.generate(), true); r.store.update { it.copy(safes = listOf(safe(usdc, "5", Long.MAX_VALUE, wallet = m.id))) }; r.store.save(); assertEquals(r.store.now.safes, repo().store.now.safes) } }
    /** Sending: the safe is told apart from an empty wallet, and "all" leaves it whole. */
    @Test fun `sending leaves it alone`() { runBlocking { val d = Files.createTempDirectory("safe").toFile(); val k = MemoryKeys(); val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob()); val r = Repo(File(d, "l"), Store(File(d, "s"), scope), Vault(File(d, "v"), k), scope, File(d, "w"), k)
        r.vault.create("482915"); val m = r.addMnemonic("Мій", Mnemonic.generate(), true); val to = "0x1111111111111111111111111111111111111234"; r.store.walletData(m.id) { it.copy(balances = mapOf(eth.id to eth.raw("2".toBigDecimal()), usdc.id to usdc.raw("100".toBigDecimal()))) }
        val far = Clock.now() + day; r.store.update { it.copy(safes = listOf(safe(eth, "1.5", far, "1", m.id), safe(usdc, "40", far, "2", m.id))) }; val cost = eth.raw("0.01".toBigDecimal()); val fee = Fee(Speed.NORMAL, cost, cost, 1)
        fun go(a: Asset, v: String, max: Boolean = false) = SendInput(m, a, to, a.raw(v.toBigDecimal()), max).let { r.verify(it, fee); a.amount(r.finalAmount(it, fee)) }
        go(usdc, "60"); assertThrows(WalletError.InSafe::class.java) { go(usdc, "60.01") }; assertThrows(WalletError.NotEnough::class.java) { go(usdc, "101") }
        go(eth, "0.4"); assertThrows(WalletError.InSafe::class.java) { go(eth, "0.5") }; assertThrows(WalletError.NotEnough::class.java) { go(eth, "2") }; assertEquals("0.49".toBigDecimal().compareTo(go(eth, "0.5", true)), 0)
        r.store.update { it.copy(safes = listOf(safe(eth, "1.995", far, "1", m.id))) }; assertThrows("the fee may not come out of it either", WalletError.InSafe::class.java) { go(usdc, "1") } } }
}
