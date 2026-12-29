package ua.skhovok.wallet

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import java.math.BigInteger
import java.nio.file.Files

/** New versions, goals, and what counts as an arrival. */
class NewsTest {
    @Test fun newer() { val l = Link(Release(15, "1.8.1")); assertEquals("only the build that updates itself offers a version", BuildConfig.SELF, l.newer(14) != null); assertNull(l.newer(15)); assertNull(l.newer(16)) }

    private val w = Wallet("w", "Мій", WalletKind.WATCH, mapOf(Family.EVM to "0x1")); private val usdc = Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" }
    @Test fun goals() {
        fun s(units: Long, reached: Set<String>?) = AppState(wallets = listOf(w), currentId = "w", data = mapOf("w" to WalletData(mapOf(usdc.id to BigInteger.valueOf(units * 1_000_000)))), prices = mapOf(usdc.priceKey!! to Price(1.0)), goals = listOf(Goal("g", "w", "Телефон", 100.0, "USD")), reached = reached)
        assertEquals("the first look is silent", emptyList<Goal>(), s(120, null).goalNews().second); assertEquals(setOf("g"), s(120, null).goalNews().first.reached)
        assertEquals(1, s(100, emptySet()).goalNews().second.size); assertEquals("told once", 0, s(100, emptySet()).goalNews().first.goalNews().second.size)
        val over = s(100, emptySet()).goalNews(5).first; assertEquals("reached means in the archive", 5L, over.goals.single().done); assertTrue(over.goalsOf(w).isEmpty()); assertEquals(1, over.goalsDone(w).size)
        val dip = over.copy(data = mapOf("w" to WalletData(mapOf(usdc.id to BigInteger.TEN)))).goalNews(9); assertEquals("and stays there whatever the prices do", 5L, dip.first.goals.single().done); assertTrue(dip.second.isEmpty()); assertNull(s(99, emptySet()).goalNews().first.goals.single().done)
        assertEquals("a small dip is not a new goal", setOf("g"), s(97, setOf("g")).goalNews().first.reached); assertEquals(emptySet<String>(), s(50, setOf("g")).goalNews().first.reached)
    }

    /** A real address on Base is asked twice, so the "arrival" is made by lowering what the app remembers. */
    @Test fun gains() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("LIVE") != null)
        val dir = Files.createTempDirectory("gain").toFile(); val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default); val store = Store(java.io.File(dir, "s"), sc)
        val repo = Repo(dir, store, Vault(java.io.File(dir, "v"), MemoryKeys()), sc, java.io.File(dir, "w"), MemoryKeys()); val x = w.copy(addresses = mapOf(Family.EVM to "0xbe2d6f86C1e6e9a34C3091E51872d145afbF5d6B"))
        store.update { it.copy(wallets = listOf(x), currentId = "w", prices = mapOf(usdc.priceKey!! to Price(1.0))) }; val got = java.util.Collections.synchronizedList(ArrayList<Gain>()); repo.onGain = { got += it }
        val real = repo.balances(x, Net.BASE); val now = real.getValue(usdc.id); assertTrue(now.signum() > 0)
        store.walletData("w") { it.copy(balances = real + (usdc.id to now - BigInteger.valueOf(5_000_000))) }; repo.take(x, Net.BASE, real); repo.settleGains(); assertEquals(listOf(BigInteger.valueOf(5_000_000)), got.map { it.amount })
        repo.take(x, Net.BASE, real); repo.settleGains(); assertEquals("the same balance is no news", 1, got.size)
        repo.take(x, Net.BASE, real + (usdc.id to now + BigInteger.valueOf(9_000_000))); repo.settleGains(); assertEquals("a node that lags or lies is asked again", 1, got.size)
        store.walletData("w") { it.copy(balances = real + (usdc.id to now - BigInteger.valueOf(5_000))) }; repo.take(x, Net.BASE, real); repo.settleGains(); assertEquals("dust is not told about", 1, got.size); sc.cancel()
    }

    /** The state left by 1.8.0 still holds the schedule and letters of the panel; they must neither break the reading nor do anything. */
    @Test fun after180() { val s = json.decodeFromString<AppState>("""{"settings":{"tellNews":true},"link":{"me":"x","office":{"limit":{"id":"1","kind":"daily","from":"22:00","to":"07:00","text":"t","block":["swap"]},"messages":[{"id":"a"}]},"at":5,"hello":"q","heard":["a"],"told":14,"offered":14}}"""); assertEquals(Link(told = 14, offered = 14), s.link) }

    /** Reads the real address the way the app does. */
    @Test fun realFeed() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("LIVE") != null)
        val dir = Files.createTempDirectory("feed").toFile(); val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default); val store = Store(java.io.File(dir, "s"), sc)
        Feed(store).pull(); println("## feed ${store.now.link.release}"); assertNotNull(store.now.link.release); sc.cancel()
    }
}
