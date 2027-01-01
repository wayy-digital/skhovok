package ua.skhovok.wallet

import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.data.*

/** How often the watch asks the networks. */
class BeatTest {
    private val lit = Beat.Phone(lit = true); private val night = Beat.Phone(lit = false); private val road = Beat.Phone(lit = false, free = false)
    private val eth = Beat.Spot("w", Net.ETHEREUM); private val btc = Beat.Spot("w", Net.BITCOIN)

    @Test fun `everything is asked at the start`() = assertEquals(listOf(eth, btc), Beat().due(listOf(eth, btc), 0))
    @Test fun `money is seen within seconds on a lit phone and within a minute on a sleeping one`() {
        assertEquals(10_000, Beat().pause(lit)); assertEquals(30_000, Beat().pause(night)); assertEquals(60_000, Beat().pause(road)); assertEquals(20_000, Beat().pause(night.copy(fed = true)))
        for (p in listOf(lit, night, road)) assertTrue(Beat().rest(Net.ETHEREUM, true, p) <= 60_000) }
    @Test fun `a saving phone is asked for less`() { assertEquals(20_000, Beat().pause(lit.copy(saver = true))); assertEquals(120_000, Beat().pause(road.copy(saver = true))); assertEquals("on a charger there is nothing to save", 20_000, Beat().pause(night.copy(fed = true, saver = true))) }
    @Test fun `a network where nothing ever was waits longer`() { assertEquals(40_000, Beat().rest(Net.ETHEREUM, false, lit)); assertEquals(120_000, Beat().rest(Net.ETHEREUM, false, night)); assertEquals(600_000, Beat().rest(Net.ETHEREUM, false, road)); assertEquals(600_000, Beat().rest(Net.ETHEREUM, false, road.copy(saver = true))) }
    @Test fun `slow networks are not hurried`() = assertEquals(30_000, Beat().rest(Net.BITCOIN, true, lit))
    @Test fun `each network has its own turn`() { val b = Beat(); b.done(eth, true, true, lit, 0); b.done(btc, true, true, lit, 0)
        assertTrue(b.due(listOf(eth, btc), 5_000).isEmpty()); assertEquals("a round that comes a second early still counts", listOf(eth), b.due(listOf(eth, btc), 9_000)); assertEquals(listOf(eth, btc), b.due(listOf(eth, btc), 30_000)) }
    @Test fun `a dead network is left alone, and is asked normally again when it is back`() { val b = Beat(); var t = 0L; var asked = 0
        while (t < 3_600_000) { if (b.due(listOf(eth), t).isNotEmpty()) { asked++; b.done(eth, false, true, lit, t) }; t += 10_000 }
        assertTrue("$asked times in an hour", asked in 8..14); b.done(eth, true, true, lit, t); assertEquals(1, b.due(listOf(eth), t + 10_000).size) }
    @Test fun `lighting up asks at once, but not those that do not answer`() { val b = Beat(); b.done(eth, true, false, road, 0); b.done(btc, false, true, road, 0); b.hurry(); assertEquals(listOf(eth), b.due(listOf(eth, btc), 1)) }
    @Test fun `all coins every five minutes`() { val b = Beat(); assertTrue(b.whole(eth, 0)); assertFalse(b.whole(eth, 200_000)); assertTrue(b.whole(eth, 300_001)) }
    @Test fun `a removed wallet is forgotten`() { val b = Beat(); b.done(eth, true, true, lit, 0); b.due(listOf(btc), 1); assertEquals(listOf(eth), b.due(listOf(eth), 2)) }

    /** The website makes the same names (lib/push.js); if they differ, letters and photo checks ring on nobody's phone. */
    @Test fun `the app and the website call the doors alike`() {
        val w = listOf(Wallet("1", "A", WalletKind.WATCH, emptyMap()))
        assertEquals(emptySet<String>(), Owner.doors(AppState())); assertEquals(setOf("news"), Owner.doors(AppState(wallets = w)))
        assertEquals(emptySet<String>(), Owner.doors(AppState(wallets = w, settings = Settings(tellNews = false), me = Me(id = "0123456789ab", way = "google"))))
        assertEquals(setOf("news", "f-62dbeb1d729d3a95570bb85be74de13c"), Owner.doors(AppState(wallets = w, me = Me(id = "0123456789ab", way = "google"))))
        assertEquals("one who never wrote has no door of his own", setOf("news"), Owner.doors(AppState(wallets = w, voice = Voice(key = "k"))))
        assertEquals(setOf("news", "m-709fc2c6d491dcca4cd4261274ec9284"), Owner.doors(AppState(wallets = w, voice = Voice(key = "k", letters = listOf(Letter("1"))))))
    }
}
