package ua.skhovok.wallet

import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import java.util.Base64

/** The name and the photo on a card, and when the first page is shown. */
class PeopleTest {
    private val eth = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"; private val tron = "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"; private val id = "0123456789ab"
    private val w = Wallet("w1", "Основний", WalletKind.entries.first(), mapOf(Family.EVM to eth, Family.TRON to tron)); private val google = Me(agreed = People.TERMS, way = People.GOOGLE, name = "Аня", id = id, pic = "aaaaaaaa")

    @Test fun thePhotoTravelsInTheCodeAndOldVersionsStillReadTheRest() { val look = CardLook("Аня", pic = id)
        for (l in listOf(CardCode.link(look, eth), CardCode.link(look, mapOf(Family.EVM to eth, Family.TRON to tron)))) { val c = CardCode.open(l)!!; assertEquals("Аня", c.look!!.name); assertEquals(id, c.look!!.pic); assertFalse(c.look!!.hide) }
        // What a version before 1.36.0 sees: the same bytes up to the first check, the rest it passes over.
        val b = CardCode.pack(look, eth); val old = CardCode.pack(look.copy(pic = ""), eth); assertArrayEquals(old, b.copyOf(old.size)); assertEquals(old.size + 8, b.size)
        b[old.size] = (b[old.size] + 1).toByte(); assertEquals("", CardCode.unpack(b, eth)!!.pic); assertEquals("Аня", CardCode.unpack(b, eth)!!.name); assertEquals("", CardCode.unpack(CardCode.pack(look, eth), tron)?.pic ?: "")
        assertArrayEquals(old, CardCode.pack(look.copy(pic = "../../etc"), eth)); println("## page " + Base64.getUrlEncoder().withoutPadding().encodeToString(CardCode.pack(look, eth))) }
    @Test fun onlyAnAcceptedPhotoOfSomebodyWithGoogleIsOnTheCard() { val s = AppState(wallets = listOf(w), me = google); assertEquals(id, s.card(w).pic); assertEquals("Аня", s.card(w).name)
        assertEquals("", s.copy(me = google.copy(pic = "", wait = "bbbbbbbb")).card(w).pic); assertEquals("", s.copy(me = google.copy(way = People.HERE)).card(w).pic); assertEquals("", s.copy(cards = mapOf("w1" to CardLook(face = false))).card(w).pic)
        assertEquals("Робота", s.copy(cards = mapOf("w1" to CardLook("Робота"))).card(w).name) }
    @Test fun theFirstPage() { val now = 1_000_000_000L; assertTrue(People.due(AppState(), now)); assertFalse(People.due(AppState(me = google), now)); assertTrue("the terms have changed", People.due(AppState(me = google.copy(agreed = People.TERMS - 1)), now))
        val old = AppState(wallets = listOf(w)); assertTrue(People.due(old, now)); assertFalse("not now", People.due(old.copy(me = Me(later = now + 1)), now)); assertTrue("a new phone cannot put it off", People.due(AppState(me = Me(later = now + 1)), now)); assertTrue(People.due(AppState(me = Me(agreed = People.TERMS)), now)) }
    @Test fun theTicketComesOnlyFromTheBrowsersLink() { val t = "a".repeat(32) + ".1798800000000." + "b".repeat(40) + "." + "c".repeat(40); assertEquals(t, People.ticket("skhovok://in?t=$t")); for (x in listOf("https://in?t=$t", "skhovok://in?t=$t&x=1", "skhovok://in?t=<script>", "skhovok://c?to=$t")) assertNull(People.ticket(x)) }
}
