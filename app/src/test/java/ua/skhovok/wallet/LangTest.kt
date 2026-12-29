package ua.skhovok.wallet

import org.junit.Assert.*
import org.junit.After
import org.junit.Test
import ua.skhovok.wallet.core.Addresses
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*

class LangTest {
    @After fun back() { appLang = Lang.UK }
    private val slot = Regex("\\{\\d\\}")

    @Test fun twentyFive() { assertEquals(25, Lang.all.size); assertEquals(25, Lang.all.map { it.tag }.distinct().size); assertEquals(25, Lang.all.map { it.title }.distinct().size) }
    /** Every dictionary is as long as the English one and keeps the places for numbers and names. */
    @Test fun dictionaries() {
        assertTrue(Words.keys.size > 800); assertEquals(Words.keys.size, Words.keys.distinct().size)
        for (l in Lang.all - Lang.UK - Lang.EN) { val w = Words.lines(l.tag); assertEquals(l.tag, Words.keys.size, w.size); assertEquals(Words.keys.size, Words.of(l).size)
            Words.keys.zip(w).forEach { (e, t) -> assertTrue("$l $e", t.isNotBlank()); assertEquals("$l $e", slot.findAll(e).map { it.value }.sorted().toList(), slot.findAll(t).map { it.value }.sorted().toList()) } }
    }
    @Test fun phone() {
        assertEquals(Lang.DE, Lang.AUTO.real(listOf("xx", "de", "uk"))); assertEquals(Lang.RU, Lang.AUTO.real(listOf("ru", "uk"))); assertEquals(Lang.EN, Lang.AUTO.real(listOf("ar"))); assertEquals(Lang.EN, Lang.AUTO.real(emptyList())); assertEquals(Lang.JA, Lang.JA.real(listOf("ru")))
    }
    @Test fun words() {
        fun w(l: Lang, vararg n: Int): List<String> { appLang = l; return n.map { plural(it, "гаманець", "гаманці", "гаманців", "wallet") } }
        assertEquals(listOf("1 кошелёк", "2 кошелька", "5 кошельков", "11 кошельков", "21 кошелёк"), w(Lang.RU, 1, 2, 5, 11, 21)); assertEquals(listOf("1 portfel", "3 portfele", "5 portfeli", "21 portfeli"), w(Lang.PL, 1, 3, 5, 21))
        assertEquals(listOf("1 portofel", "2 portofele", "20 de portofele"), w(Lang.RO, 1, 2, 20)); assertEquals(listOf("1 cüzdan", "5 cüzdan"), w(Lang.TR, 1, 5)); assertEquals(listOf("1 Wallet", "2 Wallets"), w(Lang.DE, 1, 2))
        for (l in Lang.all) { appLang = l; for (k in listOf("word", "wallet", "coin", "address", "network")) for (n in listOf(0, 1, 2, 5, 11, 21, 100)) assertTrue("$l", plural(n, "а", "б", "в", k).let { it.startsWith("$n ") && '|' !in it }) }
    }
    @Test fun slots() { appLang = Lang.RU; assertEquals("Сайт ждёт", tr("Чекає {0}", "{0} is waiting", "Сайт")); appLang = Lang.UK; assertEquals("Чекаємо \$1 {0}", tr("Чекаємо {0}", "Waiting for {0}", "\$1 {0}")) }
    @Test fun indirect() { val k = Words.keys.toSet(); for (i in AppIcon.entries) assertTrue(i.en, i.en in k) }
    @Test fun numbers() { val t = 1735084800000L; for (l in Lang.all) { appLang = l; assertTrue(Fmt.money(1234.5, "USD").let { if (l.comma) it == "1\u00A0234,50\u00A0\$" else it == "\$1,234.50" }); assertTrue(Fmt.compact(2.5e12, "USD").isNotBlank()) } }
    /** The author's own wallet: a slip in a letter here would send thanks to nobody. */
    @Test fun support() {
        assertEquals(setOf(Family.BTC, Family.EVM, Family.SOL, Family.TRON), Support.addresses.keys); for ((f, a) in Support.addresses) assertEquals(a, Addresses.normalize(f, a))
        assertEquals("bc1qrz8val6mgxuq66ls73m0fw75ah7c0s9ekw4m4a", Support.addresses[Family.BTC]); assertEquals("0x191CDE9c53Bb227b69B99Efc9BaeB9a27e6147c9", Support.addresses[Family.EVM]); assertEquals("GSq8eTBTnid9xX78mNruTVMCdmwYEh9RU8aBbi3fguLu", Support.addresses[Family.SOL]); assertEquals("TXwXvagbeyRZDTBqKqoTkaresAoHjmYeHV", Support.addresses[Family.TRON])
    }
}
