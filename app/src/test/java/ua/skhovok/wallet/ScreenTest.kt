package ua.skhovok.wallet

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import ua.skhovok.wallet.core.Abi
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.core.hex
import ua.skhovok.wallet.core.keccak256
import ua.skhovok.wallet.core.toQuantity
import ua.skhovok.wallet.core.unhex
import ua.skhovok.wallet.data.*
import ua.skhovok.wallet.ui.*
import ua.skhovok.wallet.ui.screens.Jump
import ua.skhovok.wallet.ui.screens.openSwap
import java.io.File
import java.math.BigInteger
import javax.crypto.Cipher
import javax.crypto.SecretKey

class MemoryKeys : DeviceKeys {
    private val k = Aes.key(ByteArray(32) { 7 }); private var b: SecretKey? = null
    override fun main(): SecretKey = k
    override fun biometric(create: Boolean): SecretKey? { if (create) b = Aes.key(randomBytes(32)); return b }
    override fun clear() { b = null }
}
object NoBio : Biometrics { override val available = false; override suspend fun check(cipher: Cipher, reason: String): Cipher? = null }

/** Draws real screens to PNG files. Run with SHOTS=<folder>; ONLY=<part of a name> narrows the set. */
@RunWith(AndroidJUnit4::class)
@Config(application = App::class)
class ScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val out = System.getenv("SHOTS")?.let(::File); private val only = System.getenv("ONLY")
    private lateinit var repo: Repo
    private fun want(n: String) = only == null || only.split(",").any { n.contains(it) }
    private val words = "legal winner thank year wave sausage worth useful legal winner thank yellow".split(" ")

    /** Robolectric's native code looks its classes up on first use and only manages that from the main thread. */
    @Before fun warm() { val b = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888); b.copyPixelsToBuffer(java.nio.ByteBuffer.allocateDirect(16)); b.copyPixelsToBuffer(java.nio.IntBuffer.allocate(4)) }

    private fun setup(rich: Boolean = true, settings: (Settings) -> Settings = { it }) = runBlocking {
        // A page outlives its screen on purpose, so it must not outlive a test.
        rule.runOnUiThread { Browser.close(); ua.skhovok.wallet.ui.screens.openSwap(Net.ETHEREUM.native to Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }); ua.skhovok.wallet.ui.screens.Jump.tab = null; ua.skhovok.wallet.ui.screens.Jump.notices = false }
        val ctx = rule.activity; File(ctx.filesDir, "state.json").delete(); File(ctx.filesDir, "vault.json").delete()
        repo = App.build(ctx, MemoryKeys()); repo.vault.create("482915"); val w = repo.addMnemonic("Основний", words, rich)
        repo.store.settings { settings(it.copy(tongue = Lang.UK)) }; repo.store.update { it.copy(me = Me(agreed = People.TERMS, way = People.HERE)) }; appLang = repo.store.now.settings.tongue.real()
        if (rich) {
            fun bal(net: Net, sym: String, v: String): Pair<String, BigInteger> { val a = (listOf(net.native) + Catalog.tokens).first { it.net == net && it.symbol == sym }; return a.id to a.raw(v.toBigDecimal()) }
            val b = mapOf(bal(Net.BITCOIN, "BTC", "0.0214"), bal(Net.ETHEREUM, "ETH", "0.482"), bal(Net.TRON, "USDT", "640.5"), bal(Net.SOLANA, "SOL", "7.31"), bal(Net.BNB, "BNB", "0.61"), bal(Net.TRON, "TRX", "412.7"), bal(Net.BASE, "USDC", "210"), bal(Net.ARBITRUM, "ARB", "850"), bal(Net.ETHEREUM, "LINK", "14.2"), bal(Net.BASE, "ETH", "0.05"))
            val now = System.currentTimeMillis(); val usdt = Catalog.tokens.last(); val eth = Net.ETHEREUM.native
            repo.refreshPrices(repo.store.now.assets(w))
            val txs = listOf(
                Tx("0x5e5080455128ccca76ff42899c0c3755eebdca8fc16cfe58cde307dfb7759e3b", Net.ETHEREUM, TxKind.SEND, eth, eth.raw("0.12".toBigDecimal()), "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", now - 40_000, TxStatus.PENDING, BigInteger("44000000000000"), evm = EvmMeta(4, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", BigInteger.ONE, "0x", BigInteger.TEN, BigInteger.ONE, BigInteger("21000")), local = true),
                Tx("c76356c959abebf27e128766349ce62849d8396e7f8b5e296c4d797f155b6be3", Net.TRON, TxKind.RECEIVE, usdt, usdt.raw("250".toBigDecimal()), "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", now - 5_400_000, TxStatus.OK),
                Tx("0x228ee5dd03903f8f30c849e448234340cde693bd295afd78d7d7b8538ee5f078", Net.BASE, TxKind.SWAP, Net.BASE.native, eth.raw("0.03".toBigDecimal()), "0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE", now - 90_000_000, TxStatus.OK, BigInteger("900000000000"), Catalog.tokens.first { it.net == Net.BASE }, BigInteger("46800000"), local = true))
            repo.store.walletData(w.id) { WalletData(b, txs, now) }
            repo.store.update { it.copy(contacts = listOf(Contact("1", "Оля", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", Family.TRON), Contact("2", "Андрій", "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", Family.EVM)), alerts = listOf(PriceAlert("a", "bitcoin", "BTC", Net.BITCOIN.native.logo, true, 2300000.0, "UAH"))) }
        } else repo.store.walletData(w.id) { WalletData(updatedAt = System.currentTimeMillis()) }
        w
    }
    private fun show(r: Route?) { rule.mainClock.autoAdvance = false; rule.setContent { Root(repo, NoBio, null, {}, {}, r) } }
    private fun run(ms: Int) { repeat(ms / 50) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); rule.mainClock.advanceTimeBy(50); shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(25) } }
    private fun shot(name: String) {
        val roots = rule.onAllNodes(isRoot()); val n = roots.fetchSemanticsNodes().size
        // A sheet or dialog lives in its own window, so its view is drawn directly.
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
        val b = if (d == null) roots[n - 1].captureToImage().asAndroidBitmap() else {
            val m = rule.activity.resources.displayMetrics; val w = m.widthPixels; val h = m.heightPixels
            rule.runOnUiThread { if (d.width == 0) { d.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY)); d.layout(0, 0, w, h) } }; run(2500)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { rule.runOnUiThread { d.draw(android.graphics.Canvas(it)) } }
        }; val s = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        out!!.mkdirs(); File(out, "$name.png").outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 100, it) }; println("## shot $name ${b.width}x${b.height}")
    }
    private fun page(name: String, r: Route?, wait: Int = 4000, rich: Boolean = true, st: (Settings) -> Settings = { it }, then: () -> Unit = {}) {
        Assume.assumeTrue(out != null && (want(name))); setup(rich, st); show(r); run(wait); then(); shot(name)
    }
    private fun wallets(wait: Int = 2500) { rule.onNode(hasContentDescription("Змінити гаманець", substring = true)).performClick(); run(wait) }
    /** A year of made-up life for the analytics. */
    private fun past(w: Wallet): List<Tx> { val day = 86_400_000L; val now = System.currentTimeMillis(); val marta = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"; val shop = "0x3333333333333333333333333333333333333333"; val eth = Net.ETHEREUM.native; val sol = Net.SOLANA.native; val btc = Net.BITCOIN.native; fun c(n: Net, s: String) = Catalog.tokens.first { it.net == n && it.symbol == s }
        val usdt = c(Net.TRON, "USDT"); val usdc = c(Net.BASE, "USDC"); var n = 0
        fun t(ago: Int, k: TxKind, a: Asset, v: String, who: String, fee: String? = null, to: Asset? = null, toV: String? = null) = Tx("0xpast${n++}", a.net, k, a, a.raw(v.toBigDecimal()), who, now - ago * day - 3_600_000L * (n % 9), TxStatus.OK, fee?.let { a.net.native.raw(it.toBigDecimal()) }, to, toV?.let { to!!.raw(it.toBigDecimal()) }, local = true)
        return listOf(t(331, TxKind.RECEIVE, eth, "0.9", shop), t(318, TxKind.SEND, eth, "0.04", marta, "0.0011"), t(290, TxKind.SEND, usdt, "120", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "13.8"), t(262, TxKind.RECEIVE, usdt, "900", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"), t(251, TxKind.SWAP, usdc, "310", "0x1", "0.00002", c(Net.BASE, "USDC").let { Net.BASE.native }, "0.12"),
            t(224, TxKind.SEND, eth, "0.08", marta, "0.0009"), t(199, TxKind.SEND, usdt, "240", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "14.1"), t(176, TxKind.SEND, sol, "1.2", "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM", "0.00001"), t(150, TxKind.RECEIVE, btc, "0.0214", "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"), t(131, TxKind.SEND, eth, "0.11", marta, "0.0008"), t(120, TxKind.SWAP, eth, "0.2", "0x1", "0.0021", c(Net.ETHEREUM, "LINK"), "31"),
            t(97, TxKind.SEND, usdt, "85", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "13.4"), t(70, TxKind.SEND, eth, "0.02", shop, "0.0006"), t(44, TxKind.SEND, usdt, "160", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "6.7"), t(23, TxKind.SEND, eth, "0.03", marta, "0.0004"), t(16, TxKind.SEND, usdt, "40", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "6.4"), t(9, TxKind.SEND, eth, "0.015", marta, "0.0004"), t(2, TxKind.SEND, usdt, "25", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "6.5")) }
    private fun living(w: Wallet, more: List<Tx> = emptyList()): Thread { val real = repo.store.now.walletData.balances; val l = (past(w) + more).sortedByDescending { it.time }; repo.store.update { it.copy(orders = listOf(Order(w.id, Net.BITCOIN.native.id, false, l.first { t -> t.asset.net == Net.BITCOIN }.time - 60_000))) }
        repo.store.walletData(w.id) { it.copy(activity = l, historyAt = 1) }; return kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { if (repo.store.now.data[w.id]?.let { it.activity != l || it.balances != real } == true) repo.store.walletData(w.id) { d -> d.copy(balances = real, activity = l, historyAt = 1) }; try { Thread.sleep(15) } catch (e: InterruptedException) { break } } } }
    /** Swipes until the words are on the screen. */
    private fun down(t: String, up: Boolean = false) { var n = 0; while (!has(t) && n++ < 14) { rule.onAllNodes(hasScrollToIndexAction())[0].performTouchInput { if (up) swipeDown(height * .3f, height * .7f, 250) else swipeUp(height * .7f, height * .3f, 250) }; run(500) }; Assert.assertTrue(t, has(t)); run(700) }
    @Test fun insights() {
        Assume.assumeTrue(out != null && want("49-insights")); val w = setup(settings = { it.copy(currency = "USD", palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); show(null); run(2500); shot("49-insights-home"); tap("Аналітика", 1000); await("Витрачено", 200); run(4000); shot("49-insights-a"); Assert.assertTrue(has("Найбільша купівля")); Assert.assertTrue(has("Улюблена монета"))
        down("Найбільше було"); shot("49-insights-b"); down("Суми пораховано"); shot("49-insights-c"); Assert.assertTrue(has("Андрій") && has("Кому надсилаєш")); down("Увесь час", true); repeat(4) { rule.onAllNodes(hasScrollToIndexAction())[0].performTouchInput { swipeDown(height * .3f, height * .8f, 200) }; run(400) }; tap("Місяць", 5000); shot("49-insights-month"); tap("Рік", 7000)
        rule.onNode(hasContentDescription("Витрати за періодами", substring = true)).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .96f, height * .5f)) }; /* In a long run the bench does not pass state changes on by itself. */ androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); run(800); shot("49-insights-bar"); Assert.assertFalse("a month took the place of the total", has("Витрачено"))
        repo.store.settings { it.copy(hideBalances = true) }; run(1500); shot("49-insights-hidden"); Assert.assertFalse(has("$")); Assert.assertTrue(rule.onAllNodes(hasContentDescription("Поділитися")).fetchSemanticsNodes().isEmpty()); repo.store.settings { it.copy(hideBalances = false) }
        val pen = androidx.compose.ui.text.TextMeasurer(androidx.compose.ui.text.font.createFontFamilyResolver(rule.activity), androidx.compose.ui.unit.Density(2f), androidx.compose.ui.unit.LayoutDirection.Ltr); val s = repo.store.now; val now = System.currentTimeMillis(); val d = Insights.deeds(s, w)
        val b = runBlocking { ua.skhovok.wallet.ui.screens.insightsPicture(rule.activity, pen, androidx.compose.material3.Typography(), ua.skhovok.wallet.ui.screens.Coat(androidx.compose.ui.graphics.Color(0xFF1B2E00), androidx.compose.ui.graphics.Color(0xFFCEFA7C)), Insights.report(s, d, listOf(w), Reach.ALL, now, repo.worth.known.value), Reach.ALL, 1.0, "USD") }; File(out, "49-insights-picture.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; keep.interrupt()
    }
    @Test fun insightsLight() { Assume.assumeTrue(out != null && want("49-light")); val w = setup(settings = { it.copy(currency = "UAH") }); val keep = living(w); show(InsightsPage); await("Витрачено", 200); run(4000); shot("49-light-a"); keep.interrupt() }
    /** A phrase from the books with years of real operations, and then an address nobody has used. */
    @Test fun insightsNone() { Assume.assumeTrue(out != null && want("49-none")); setup(false); show(InsightsPage); await("Витрачено", 300); run(2500); shot("49-none-years"); repo.addWatch("Порожній", Family.EVM, "0x7a3f90be4d17c2a85e6013fd8b94e7c106d5af38".let { ua.skhovok.wallet.core.Addresses.checksum(it.drop(2).chunked(2).map { x -> x.toInt(16).toByte() }.toByteArray()) }); await("перекази", 40); shot("49-none-a"); repo.store.walletData(repo.store.now.wallet!!.id) { it.copy(historyAt = 1) }; await("Поки рахувати нічого", 100); run(800); shot("49-none-b") }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun insightsSmall() { Assume.assumeTrue(out != null && want("49-s-insights")); val w = setup(); val keep = living(w); show(InsightsPage); await("Витрачено", 200); run(3000); shot("49-s-insights-a"); down("Улюблена монета"); shot("49-s-insights-b"); down("Кому надсилаєш"); shot("49-s-insights-c"); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi") fun langInsights() { Assume.assumeTrue(out != null && want("65-insights")); val w = setup(settings = { it.copy(currency = "USD") }); val keep = living(w); show(InsightsPage); await("Витрачено", 200); run(4000); val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }; for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(500); shot("65-insights-${l.tag}"); cut().distinct().forEach { println("## cut 65-insights ${l.tag} $it") } }; keep.interrupt() }
    /** The strip is frosted glass: whatever passes under it shines through, blurred. */
    @Test fun frost() { Assume.assumeTrue(out != null && want("48-frost")); val w = setup(settings = { it.copy(currency = "USD", palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); show(null); run(3000); fun pull(n: Int) = repeat(n) { rule.onAllNodes(hasScrollToIndexAction())[0].performTouchInput { swipeUp(height * .6f, height * .45f, 300) }; run(400) }
        fun tabs() = rule.onAllNodes(hasContentDescription("Ринок")).fetchSemanticsNodes().isNotEmpty()
        fun nudge() { rule.onAllNodes(hasScrollToIndexAction())[0].performTouchInput { swipeDown(height * .5f, height * .56f, 300) }; run(700) }
        Assert.assertTrue(tabs()); pull(1); Assert.assertFalse("reading on hides the strip", tabs()); shot("48-frost-away"); nudge(); Assert.assertTrue("a short move back returns it", tabs()); shot("48-frost-home"); tap("Ринок", 6000); pull(2); nudge(); shot("48-frost-market"); repo.store.settings { it.copy(palette = Palette.OAK, theme = ThemeMode.LIGHT) }; run(1500); shot("48-frost-light"); tap("Обмін", 2500); shot("48-frost-swap"); keep.interrupt() }
    private val oak = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"
    /** Asking for a sum: from the coin to a code that says it all, and what the friend sees after opening it. */
    @Test fun wish() { Assume.assumeTrue(out != null && want("47-wish")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); repo.store.update { it.copy(cards = mapOf(w.id to CardLook("Марта"))) }; show(ScanPage(mine = true)); run(2500); shot("47-wish-card"); tap("Попросити гроші", 1500); Assert.assertTrue(has("Що попросити")); shot("47-wish-coins")
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("USDT"); run(500); rule.onAllNodesWithText("TRON")[0].performClick(); run(1800); rule.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performTextInput("20"); run(600); shot("47-wish-sum"); tap("UAH", 500); rule.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performTextInput("500"); run(600); shot("47-wish-uah"); tap("USDT", 500); rule.onAllNodes(hasSetTextAction()).let { it[it.fetchSemanticsNodes().size - 1] }.performTextInput("20"); run(400)
        tap("Показати код", 2000); Assert.assertTrue(has("20 USDT")); shot("47-wish-code"); down("Змінити суму"); shot("47-wish-code-low"); keep.interrupt() }
    @Test fun asked() { Assume.assumeTrue(out != null && want("47-asked")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); val usdt = Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }; val to = "TJRabPrwbZy45sbavfcjinPJC18kjpRTv8"
        val c = CardCode.open(CardCode.link(CardLook("Марта"), to, Wish(usdt, "20".toBigDecimal())))!!; show(ask(c)); await("Утримуй, щоб надіслати", 100); run(6000); shot("47-asked-a"); Assert.assertTrue(has("Марта") && has("Після оплати лишиться") && has("Плати, лише якщо")); Assert.assertTrue(has("Утримуй, щоб надіслати")); keep.interrupt() }
    @Test fun askedShort() = page("47-asked-short", SendPage(Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }.id, "TJRabPrwbZy45sbavfcjinPJC18kjpRTv8", "5000", ""), 2500) { Assert.assertTrue(has("Бракує")); Assert.assertTrue(has("Купити карткою") && has("Отримати")); Assert.assertFalse(has("Утримуй")) }
    /** The sum of a small shop, a little of the coin here and others to swap. */
    private fun shop(name: String, then: () -> Unit = {}) { Assume.assumeTrue(out != null && want(name)); val w = setup(settings = { it.copy(palette = Palette.OAK, theme = if (name.endsWith("light")) ThemeMode.LIGHT else ThemeMode.DARK, currency = "UAH", tongue = Lang.RU) }); full(w); val usdc = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDC" }
        repo.store.walletData(w.id) { it.copy(balances = it.balances + (usdc.id to usdc.raw("0.03602".toBigDecimal()))) }; val keep = living(w); show(SendPage(usdc.id, "0x3333333333333333333333333333333333333333", "0.114701", "Лавка погоди")); run(9000); rule.onAllNodes(hasScrollToIndexAction())[0].performTouchInput { swipeUp(height * .6f, height * .4f, 250) }; run(1500); then(); shot(name); keep.interrupt() }
    @Test fun askedShop() = shop("47-asked-shop-dark") { Assert.assertTrue(has("Лавка погоди") && has("Не хватает 0,078681 USDC") && has("Обменять ETH на USDC")) }
    @Test @Config(qualifiers = "w320dp-h600dp-xhdpi") fun askedSmall() = shop("47-asked-small-dark")
    @Test fun askedShopLight() = shop("47-asked-shop-light")
    /** An address that really has coins, because networks refuse to count a fee for an empty one. */
    private fun full(w: Wallet) = repo.store.update { it.copy(wallets = it.wallets.map { x -> if (x.id == w.id) x.copy(name = "Основной", addresses = x.addresses + (Family.EVM to "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")) else x }) }
    /** Enough of the coin: only the yes is left. */
    @Test fun askedPay() { Assume.assumeTrue(out != null && want("47-asked-pay")); val w = setup(settings = { it.copy(palette = Palette.OAK, theme = ThemeMode.DARK, currency = "UAH", tongue = Lang.RU) }); full(w); val keep = living(w); show(SendPage(Net.BASE.native.id, "0x3333333333333333333333333333333333333333", "0.0035", "Лавка погоди")); run(25000); Assert.assertTrue(has("После оплаты останется")); shot("47-asked-pay"); down("Комиссия сети"); shot("47-asked-pay-b"); keep.interrupt() }
    /** Another wallet has enough, and one touch pays from it. */
    @Test fun askedOther() { Assume.assumeTrue(out != null && want("47-asked-other")); val w = setup(settings = { it.copy(palette = Palette.OAK, theme = ThemeMode.DARK, currency = "UAH", tongue = Lang.RU) }); val usdt = Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }
        val o = w.copy(id = "o2", name = "Запас", mark = 1); repo.store.update { it.copy(wallets = it.wallets + o, data = it.data + ("o2" to WalletData(mapOf(usdt.id to usdt.raw("9000".toBigDecimal())), emptyList(), System.currentTimeMillis()))) }
        show(SendPage(usdt.id, "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "5000", "Лавка погоди")); run(3000); Assert.assertTrue(has("Заплатить из «Запас»")); shot("47-asked-other") }
    @Test fun askedWait() { Assume.assumeTrue(out != null && want("47-asked-wait")); val w = setup(); val usdc = Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" }; appLang = Lang.RU; rule.mainClock.autoAdvance = false
        rule.setContent { ua.skhovok.wallet.ui.theme.SkhovokTheme(Palette.OAK, ThemeMode.DARK) { ua.skhovok.wallet.ui.screens.AskedHead(usdc, usdc.raw("5".toBigDecimal()), BigInteger.ONE, "Лавка погоди", "0x3333333333333333333333333333333333333333", repo.store.now, waiting = true) } }; run(3000); Assert.assertTrue(has("Обмен идёт")); shot("47-asked-wait") }
    @Test fun askedSwap() = shop("47-asked-swap-dark") { rule.onAllNodes(hasText("Обменять ETH на USDC") and hasClickAction())[0].performClick(); run(20000) }
    @Test fun askedOff() = page("47-asked-off", SendPage(Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }.id, "TJRabPrwbZy45sbavfcjinPJC18kjpRTv8", "20", "Марта"), 1500, st = { it.copy(disabledNets = setOf(Net.TRON)) }) { Assert.assertTrue(has("вимкнено")) }
    /** The safe: empty, a sum put away, what is left to send, opening early after a PIN, and one that has opened. */
    @Test fun safe() { Assume.assumeTrue(out != null && want("46-safe")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); show(null); run(2500); shot("46-safe-home"); tap("Накопичення", 1800); shot("46-safe-goals"); tap("Сейф", 1800); shot("46-safe-empty"); tap("Покласти в сейф", 2000); shot("46-safe-sheet")
        rule.onAllNodesWithText("USDT", substring = true)[0].performClick(); run(500); rule.onAllNodes(hasSetTextAction())[0].performTextInput("400"); run(500); shot("46-safe-sum"); tap("Закрити сейф", 2000); val x = repo.store.now.safes.single(); Assert.assertEquals("USDT", x.asset.symbol); Assert.assertEquals(7.0, (x.until - x.since) / 86_400_000.0, .05)
        Assert.assertTrue(has("400 USDT") && has("Лишилося: 7 днів")); shot("46-safe-in"); Clock.heard(java.util.Date(), false); tap("Відкрити раніше", 2000); shot("46-safe-early"); tap("Відкрити через добу", 1500); Assert.assertTrue(repo.store.now.safes.single().let { !it.early }); pin("482915"); run(1500); Assert.assertTrue(repo.store.now.safes.single().early); Assert.assertTrue(has("Відкриється раніше")); Assert.assertFalse(has("Відкрити раніше")); 
        repo.store.update { it.copy(safes = it.safes + Safe("2", w.id, Net.ETHEREUM.native, BigInteger.TEN.pow(17), Clock.now() - 90_000_000, Clock.now() - 120_000)) }; run(1500); Assert.assertFalse("what has opened is not here", has("0,1 ETH")); rule.onNodeWithContentDescription("Назад").performClick(); run(1500); tap("Архів", 1500); shot("46-safe-two"); Assert.assertTrue(has("Відкриті сейфи") && has("0,1 ETH")); rule.onNodeWithContentDescription("Прибрати зі списку").performClick(); run(1500); Assert.assertEquals(1, repo.store.now.safes.size); Assert.assertTrue(has("Архів порожній")); keep.interrupt() }
    @Test fun safeSend() { Assume.assumeTrue(out != null && want("46-send")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); val usdt = Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }; repo.store.update { it.copy(safes = listOf(Safe("1", w.id, usdt, usdt.raw("600".toBigDecimal()), Clock.now(), Clock.now() + 5 * 86_400_000L))) }
        show(AssetPage(usdt.id)); run(3000); Assert.assertTrue(has("У сейфі")); shot("46-send-coin"); tap("Надіслати", 1500); rule.onAllNodes(hasSetTextAction())[0].performTextInput("TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"); run(800); tap("Далі", 1200); tap("Усе", 600); Assert.assertTrue(has("Ще 600 у сейфі")); Assert.assertTrue(has("40,5")); shot("46-send-amount"); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun safeSmall() { Assume.assumeTrue(out != null && want("46-s-safe")); val w = setup(); val keep = living(w); repo.store.update { it.copy(safes = listOf(Safe("1", w.id, Net.BITCOIN.native, BigInteger("1000000"), Clock.now() - 40_000_000, Clock.now() + 5 * 86_400_000L))) }; show(GoalsPage(safe = true)); run(2000); shot("46-s-safe-a"); tap("Покласти в сейф", 2000); shot("46-s-safe-b"); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun wishSmall() { Assume.assumeTrue(out != null && want("47-s-wish")); val w = setup(); val keep = living(w); val eth = Net.ETHEREUM.native.id; show(ReceivePage(eth, true)); run(2500); rule.onAllNodes(hasSetTextAction())[0].performTextInput("0,0125"); run(400); shot("47-s-wish-a"); tap("Показати код", 2000); shot("47-s-wish-b"); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langSafe() { Assume.assumeTrue(out != null && want("65-safe")); val w = setup(settings = { it.copy(currency = "USD") }); val keep = living(w); val usdt = Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }; repo.store.update { it.copy(safes = listOf(Safe("1", w.id, usdt, usdt.raw("400".toBigDecimal()), Clock.now() - 40_000_000, Clock.now() + 5 * 86_400_000L))) }
        val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }; fun all(n: String) { for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(500); shot("65-safe-$n-${l.tag}"); cut().distinct().forEach { println("## cut $n ${l.tag} $it") } }; repo.store.settings { it.copy(tongue = Lang.UK) }; run(500) }
        val at = androidx.compose.runtime.mutableStateOf<Route>(GoalsPage(safe = true)); rule.mainClock.autoAdvance = false; rule.setContent { androidx.compose.runtime.key(at.value) { Root(repo, NoBio, null, {}, {}, at.value) } }; run(1500); all("in"); at.value = ReceivePage(usdt.id, true); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); run(600); await("Скільки попросити"); run(1500); rule.onAllNodes(hasSetTextAction())[0].performTextInput("20"); run(300); tap("Показати код", 1500); all("wish"); at.value = SendPage(usdt.id, "TJRabPrwbZy45sbavfcjinPJC18kjpRTv8", "20", "Марта"); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); run(4000); all("asked"); keep.interrupt() }
    /** The author's side of the app: his warning, what he has closed, and a request for a reward. */
    private val alert = Notice("n1", level = "danger", title = "Обережно, шахраї", text = "Хтось пише від імені Сховку. Ми ніколи не просимо фразу.")
    @Test fun owner() { Assume.assumeTrue(out != null && want("45-own")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK, currency = "USD") }); val keep = living(w); repo.store.update { it.copy(voice = Voice(notice = alert, off = listOf("swap", "earn"), offText = "Лагодимо, скоро повернеться.")) }; show(null); run(2500); Assert.assertFalse("the first page stays clean", has("Обережно, шахраї")); told(); shot("45-own-home"); Assert.assertTrue(has("Сповіщення 1")); Assert.assertTrue(has("Обережно, шахраї")); tap("Зрозуміло", 1000); Assert.assertFalse(has("Обережно, шахраї"))
        Assert.assertTrue(has("Поки тихо")); shot("45-own-quiet"); leave(); tap("Обмін", 1500); Assert.assertTrue(has("Лагодимо, скоро")); shot("45-own-swap"); tap("Гаманець", 1200); told(); repo.store.update { it.copy(voice = it.voice.copy(off = emptyList(), min = Least(9999, "9.0"))) }; run(1000); Assert.assertTrue(has("Ця версія застаріла")); shot("45-own-old"); leave(); tap("Поповнити", 1500); Assert.assertTrue(has("Тимчасово недоступно")); shot("45-own-buy"); keep.interrupt() }
    /** Whatever is closed, a person can send his money and take back a deposit. */
    @Test fun ownerSends() { page("45-send", SendPage(Net.ETHEREUM.native.id, oak), 2000, then = { repo.store.update { it.copy(voice = Voice(off = Part.entries.map { p -> p.key }, min = Least(9999, "9.0"), barred = Barred(Part.entries.map { p -> p.key }))) }; tap("Далі"); for (k in "0,1") tap("$k", 200); tap("Далі", 7000); Assert.assertTrue(has("Утримуй, щоб надіслати")); Assert.assertFalse(has("недоступно")) }) }
    @Test fun rewards() { Assume.assumeTrue(out != null && want("45-reward")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); val keep = living(w); show(SettingsPage); run(1500); shot("45-reward-settings"); tap("Винагорода", 1800); rule.onAllNodes(hasSetTextAction())[0].performTextInput("Знайшов помилку в темній темі"); run(500); shot("45-reward-form")
        val now = System.currentTimeMillis(); for ((n, r) in listOf("new" to Reward("new", at = now), "ok" to Reward("ok", 15.0, "Дякую за допомогу!", now, now), "no" to Reward("no", at = now - 9 * 86_400_000L, done = now))) { repo.store.update { it.copy(voice = it.voice.copy(reward = r)) }; run(1200); shot("45-reward-$n") }; keep.interrupt() }
    private val asked = Poll("p1", until = Long.MAX_VALUE, q = "Що додати наступним?", options = listOf("Нагадування про ціну", "Більше монет для депозиту", "Темніший фон"))
    @Test fun poll() { Assume.assumeTrue(out != null && want("45-poll")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK, currency = "USD", swiped = true) }); val keep = living(w); repo.store.update { it.copy(voice = Voice(poll = asked)) }; show(null); run(2500); told(); Assert.assertTrue(has("Розробник питає")); shot("45-poll-a")
        repo.store.update { it.copy(voice = it.voice.copy(vote = Vote("p1", 1, listOf(12, 31, 7)))) }; run(1800); Assert.assertTrue(has("62%")); shot("45-poll-b"); rule.onNode(hasContentDescription("Закрити")).performClick(); run(1000); Assert.assertFalse(has("Що додати")); keep.interrupt() }
    @Test fun letters() { Assume.assumeTrue(out != null && want("45-letters")); setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); repo.feed.base = "http://127.0.0.1:1"; val now = System.currentTimeMillis(); show(SettingsPage); run(1500); shot("45-letters-settings"); Assert.assertTrue(has("Є відповідь") || has("Питання чи помилка")); tap("Написати", 1800); shot("45-letters-a")
        rule.onAllNodes(hasSetTextAction())[0].performTextInput(words.joinToString(" ")); run(400); tap("Надіслати", 800); Assert.assertTrue(has("схоже на фразу")); shot("45-letters-secret")
        repo.store.update { it.copy(voice = it.voice.copy(letters = listOf(Letter("2", now - 3600_000, "Чому обмін такий довгий?"), Letter("1", now - 86_400_000, "Дякую за сейф!", "Радий, що згодився. Скоро буде ще краще.", now)))) }; rule.onAllNodes(hasSetTextAction())[0].performTextReplacement(""); run(1200); Assert.assertTrue(has("Радий")); Assert.assertEquals(now, repo.store.now.voice.heard); shot("45-letters-b") }
    @Test fun aboutCode() = page("45-about", AboutPage, 1500) { Assert.assertTrue(has("Код пристрою")); Assert.assertTrue(has("Рахувати цей телефон")); Assert.assertTrue(has("Повідомляти про збої")) }
    private fun mine() { rule.onNode(hasContentDescription("Сканувати QR")).performClick(); run(1500); tap("Мій QR-код", 2500) }
    private fun tap(t: String, wait: Int = 1500) { val c = hasContentDescription(t) and hasClickAction()
        // The tabs are icons and have their names only for those who listen.
        val l = rule.onAllNodesWithText(t); (if (l.fetchSemanticsNodes().isEmpty() || t in listOf("Гаманець", "Ринок", "Обмін") && rule.onAllNodes(c).fetchSemanticsNodes().isNotEmpty()) rule.onAllNodes(c) else l)[0].performClick(); run(wait) }
    /** The page with everything the app has to say, and back to the wallet. */
    private fun told() { rule.runOnUiThread { ua.skhovok.wallet.ui.screens.Jump.notices = true; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }; run(1500) }
    private fun leave() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; run(1500); Assert.assertFalse(has("Активи")) }
    private fun strip() = rule.onNode(hasContentDescription("Повернутися на сторінку", substring = true))

    /** The made-up balance and the real one take turns on the screen; waits for the frame with the made-up one. */
    private fun await(t: String, tries: Int = 80) { var n = 0; while (!has(t) && n++ < tries) run(100); Assert.assertTrue(t, has(t)) }

    @Test fun home() = page("01-home", null, 9000)
    @Test fun homeDark() = page("02-home-dark", null, 9000, st = { it.copy(theme = ThemeMode.DARK) })
    /** Dollars and none of the network's coin: nothing to buy and nothing in the way. The fee comes out of the sum, and it is said how much and to whom. */
    @Test fun dollarsPay() {
        Assume.assumeTrue(out != null && want("05-pays")); val u = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }; val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK, currency = "USD", customRpc = mapOf(Net.ETHEREUM to stand())) }); val was = Payer.server; Payer.forget(); val at = repo.store.now.settings.customRpc.getValue(Net.ETHEREUM); Payer.server = { at }
        val fake = Net.entries.associate { it.native.id to BigInteger.ZERO } + (u.id to BigInteger("3500000")); val keep = kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { repo.store.walletData(w.id) { d -> d.copy(balances = fake) }; try { Thread.sleep(20) } catch (e: InterruptedException) { break } } }
        try { show(null); run(5000); shot("05-pays-home"); Assert.assertFalse(has("Додати ETH")); Assert.assertFalse(has("комісію")); tap("Надіслати", 1500); tap("USDT", 1500); rule.onAllNodes(hasSetTextAction())[0].performTextInput("0x1111111111111111111111111111111111111234"); run(800); tap("Далі", 1500); for (k in "3") tap("$k", 200); run(3000); await("Дійде"); shot("05-pays-sum"); tap("Далі", 5000); await("Pimlico"); shot("05-pays-review")
            Assert.assertTrue(has("Із суми") && has("Перша така оплата")); Assert.assertFalse(has("Обміняти на")); tap("Понад суму", 800); Assert.assertTrue(has("3 USDT")); rule.onAllNodes(isRoot())[0].performTouchInput { swipeUp(height * .7f, height * .3f, 200) }; run(800); shot("05-pays-top")
            rule.onNodeWithContentDescription("Назад").performClick(); run(1000); rule.onNodeWithContentDescription("Назад").performClick(); run(1000); rule.onNodeWithContentDescription("Назад").performClick(); run(1000); if (has("Що надіслати")) { rule.onNodeWithContentDescription("Назад").performClick(); run(1000) }; tap("Обмін", 2500); shot("05-pays-swap"); Assert.assertFalse(has("Обміняти на ETH")) } finally { keep.interrupt(); Payer.server = was; Payer.forget() }
    }
    /** A node and the service that takes fees in dollars, in one: enough to count a payment. */
    private fun stand(): String { val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0); s.executor = java.util.concurrent.Executors.newCachedThreadPool(); fun w(v: Long) = v.toString(16).padStart(64, '0')
        s.createContext("/") { x -> val q = Json.parseToJsonElement(x.requestBody.reader().readText()).jsonObject; val p = q["params"]!!.jsonArray; val r: String = when (q["method"]!!.jsonPrimitive.content) {
            "eth_getCode" -> if (p[0].jsonPrimitive.content == Payer.ACCOUNT) (runBlocking { Http.rpc(Net.ETHEREUM.rpc, "eth_getCode", p) }).toString() else "\"0x\""
            "eth_call" -> "\"0x${w(0)}\""; "eth_getTransactionCount" -> "\"0x0\""; "eth_getBlockByNumber" -> "{\"baseFeePerGas\":\"0x4000000\"}"
            "pimlico_getUserOperationGasPrice" -> listOf("slow", "standard", "fast").joinToString(",", "{", "}") { "\"$it\":{\"maxFeePerGas\":\"0x5369ce7\",\"maxPriorityFeePerGas\":\"0x918154\"}" }
            "pimlico_getTokenQuotes" -> "{\"quotes\":[{\"paymaster\":\"${Payer.PAYMASTER}\",\"token\":\"${Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }.address}\",\"postOpGas\":\"0x4c2c\",\"exchangeRate\":\"0x${(((repo.store.now.prices[Net.ETHEREUM.native.priceKey]?.usd ?: 1600.0) * 1.09e6).toLong()).toString(16)}\"}]}"
            "pm_getPaymasterStubData" -> "{\"paymaster\":\"${Payer.PAYMASTER}\",\"paymasterData\":\"0x03\",\"paymasterPostOpGasLimit\":\"0x10f7c\"}"
            "eth_estimateUserOperationGas" -> "{\"preVerificationGas\":\"0x14366\",\"verificationGasLimit\":\"0xf091\",\"callGasLimit\":\"0x102f5\",\"paymasterVerificationGasLimit\":\"0xb578\",\"paymasterPostOpGasLimit\":\"0x95dc\"}"
            else -> "null" }; val b = "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":$r}".toByteArray(); x.sendResponseHeaders(200, b.size.toLong()); x.responseBody.use { it.write(b) } }; s.start(); return "http://127.0.0.1:${s.address.port}" }
    /** The logo comes to life before the PIN. */
    /** The icons as Android itself draws them: under a round mask, tinted, and at the start. */
    @Test fun marks() { Assume.assumeTrue(out != null && want("17-marks")); val c = rule.activity; val b = Bitmap.createBitmap(1500, 620, Bitmap.Config.ARGB_8888); val g = android.graphics.Canvas(b); g.drawColor(0xFFE4E8DE.toInt()); var x = 20
        fun put(d: android.graphics.drawable.Drawable, side: Int, y: Int, tint: Int? = null) { d.mutate(); if (tint != null) d.setTint(tint); d.setBounds(x, y, x + side, y + side); d.draw(g); x += side + 14 }
        listOf(R.mipmap.ic_lime, R.mipmap.ic_moss, R.mipmap.ic_milk, R.mipmap.ic_rose, R.mipmap.ic_night, R.mipmap.ic_glass, R.mipmap.ic_plum, R.mipmap.ic_dawn, R.mipmap.ic_plan).forEach { val d = c.getDrawable(it)!!; Assert.assertTrue(d is android.graphics.drawable.AdaptiveIconDrawable); Assert.assertNotNull((d as android.graphics.drawable.AdaptiveIconDrawable).monochrome); put(d, 150, 20) }
        x = 20; put(c.getDrawable(R.drawable.ic_mono)!!, 300, 200, 0xFF3F5C00.toInt()); put(c.getDrawable(R.drawable.ic_splash)!!, 380, 200); val night = c.createConfigurationContext(android.content.res.Configuration(c.resources.configuration).apply { uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES }); g.drawRect(x.toFloat(), 200f, x + 380f, 580f, android.graphics.Paint().apply { color = 0xFF14150C.toInt() }); put(night.getDrawable(R.drawable.ic_splash)!!, 380, 200); put(c.getDrawable(R.drawable.ic_notice)!!, 96, 200, 0xFF000000.toInt()); put(c.getDrawable(R.drawable.ic_notice)!!, 48, 200, 0xFF000000.toInt())
        File(out, "17-marks.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    /** What Skhovok takes is said on the swap page and once more before signing. */
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun share() { Assume.assumeTrue(out != null && want("97-cut")); val w = setup(settings = { it.copy(currency = "USD") }); val keep = living(w); val eth = Net.ETHEREUM.native; val usdt = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }; show(null); run(2000); ua.skhovok.wallet.ui.screens.openSwap(eth to usdt); run(1500)
        rule.onNode(hasSetTextAction()).performTextInput("0,2"); run(9000); rule.onRoot().performTouchInput { swipeUp(durationMillis = 300) }; run(1200); shot("97-cut-swap"); Assert.assertTrue(has("Комісія Сховку, 0,5%") && has("0,001 ETH")); tap("Переглянути обмін", 5000); shot("97-cut-sheet"); Assert.assertTrue(rule.onAllNodesWithText("Комісія Сховку", substring = true).fetchSemanticsNodes().size > 1); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun langShare() { Assume.assumeTrue(out != null && want("70-cut")); val w = setup(settings = { it.copy(currency = "USD") }); val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }; val at = androidx.compose.runtime.mutableStateOf<Route>(SupportPage); rule.mainClock.autoAdvance = false; rule.setContent { androidx.compose.runtime.key(at.value) { Root(repo, NoBio, null, {}, {}, at.value) } }; run(2500)
        fun all(n: String) { for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(500); shot("70-cut-$n-${l.tag}"); cut().distinct().forEach { println("## cut $n ${l.tag} $it") } }; repo.store.settings { it.copy(tongue = Lang.UK) }; run(500) }
        all("thanks"); at.value = NewPicturePage; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); run(1500); all("new"); Assert.assertNotNull(w) }
    @Test fun door() { Assume.assumeTrue(out != null && want("06-door")); setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); repo.vault.lock(); ua.skhovok.wallet.ui.components.Door.fresh = true; show(null); for (i in 0..9) { run(100); shot("06-door-$i") }; run(1500); shot("06-door-z"); Assert.assertTrue(has("Введи PIN")) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun doorSmall() { Assume.assumeTrue(out != null && want("06-s-door")); setup(); repo.vault.lock(); ua.skhovok.wallet.ui.components.Door.fresh = true; show(null); run(450); shot("06-s-door-a"); run(2500); shot("06-s-door-z") }
    /** Coins for fees: what is stuck on the home screen and in the exchange, every way to help and the honest dead end. */
    @Test fun feeCoins() {
        Assume.assumeTrue(out != null && want("48-fee")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); fun c(n: Net, s: String) = Catalog.tokens.first { it.net == n && it.symbol == s }
        val none = Net.entries.associate { it.native.id to BigInteger.ZERO }; var fake = none
        val keep = kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { repo.store.walletData(w.id) { d -> d.copy(balances = fake) }; try { Thread.sleep(20) } catch (e: InterruptedException) { break } } }
        fake = none + (c(Net.TRON, "USDT").id to BigInteger("120000000")); show(null); run(5000); shot("48-fee-home-tron"); tap("Обмін", 2500); shot("48-fee-swap-tron"); Assert.assertTrue(has("потрібно трохи TRX")); Assert.assertFalse("nothing to buy", has("Додати TRX"))
        fake = none + mapOf(c(Net.TRON, "USDT").id to BigInteger("120000000"), Net.BASE.native.id to BigInteger("12000000000000000"), c(Net.BASE, "USDC").id to BigInteger("30000000")); run(2500); shot("48-fee-swap-move"); tap("Обміняти на TRX", 6000); shot("48-fee-move"); rule.onAllNodesWithText("10\u00A0$")[0].performClick(); run(5000); shot("48-fee-move-10"); rule.onAllNodes(hasText("Віддаєш") and hasClickAction())[0].performClick(); run(1500); shot("48-fee-pick"); tap("USDC", 6000); shot("48-fee-move-usdc")
        rule.onNodeWithContentDescription("Назад").performClick(); run(1500); fake = none + (c(Net.SOLANA, "USDC").id to BigInteger("40000000")); run(1500); tap("Обміняти на SOL", 6000); shot("48-fee-sol"); rule.onNodeWithContentDescription("Назад").performClick(); run(1500)
        fake = none + mapOf(c(Net.BASE, "USDC").id to BigInteger("41268210"), Net.BASE.native.id to BigInteger("3000000000000000")); run(2500); rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(hasText("Монета на комісію")); run(600); shot("48-fee-swap-calm")
        repo.store.update { it.copy(feeJob = FeeJob(w.id, Net.TRON, FeeCoin.Way.MOVE, "0x4c3E373B07002d00aD00aa7F858421be01072d12", System.currentTimeMillis() + 600_000, Net.BASE.native.id)) }; run(1500); shot("48-fee-job"); tap("Показати", 3000); shot("48-fee-wait"); repo.store.update { it.copy(feeJob = null) }; keep.interrupt()
    }
    /** The explorer refuses to answer: the app says so and shows what it knows, without the scammer's entries. */
    @Test fun historyPartial() {
        Assume.assumeTrue(out != null && want("09-partial")); val w = setup(rich = false, settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); val u = AnyCoin.from; val now = System.currentTimeMillis()
        fun tx(n: Int, k: TxKind, v: String, to: String, spam: Boolean = false) = Tx("0x" + "$n".repeat(64), Net.BASE, k, u, BigInteger(v), to, now - n * 600_000, TxStatus.OK, suspicious = spam)
        fun idle() { var n = 0; while (repo.loadingActivity.value && n++ < 120) run(500) }
        show(HistoryPage); run(1000); idle(); repo.store.walletData(w.id) { it.copy(balances = mapOf(u.id to BigInteger("268210")), activity = listOf(tx(1, TxKind.RECEIVE, "41", "0xbe2d5d0c00000000000000000000000000005d6b", true), tx(2, TxKind.SEND, "41000000", "0xbe2d6f8600000000000000000000000000005d6b"), tx(3, TxKind.RECEIVE, "20554860", "0x0832c93b00000000000000000000000000005f8e"))) }
        repo.refreshActivity(Net.BASE); run(1000); idle(); run(800); println("## partial ${repo.partialActivity.value}"); shot("09-partial-a")
        Assert.assertEquals("0xbe2d6f8600000000000000000000000000005d6b", repo.lookalike("0xbe2d5d0c00000000000000000000000000005d6b")); Assert.assertNull(repo.lookalike("0xbe2d6f8600000000000000000000000000005d6b"))
        repo.store.walletData(w.id) { it.copy(activity = emptyList()) }; run(1500); shot("09-partial-b")
    }
    /** The visiting card: every network, the look sheet, and a code that really reads back as the address. */
    @Test fun card() {
        Assume.assumeTrue(out != null && want("11-card")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); show(null); run(3000); Assert.assertFalse("the browser is gone", has("Мережа")); mine(); shot("11-card-a"); val texts = listOf(w.addresses.getValue(Family.EVM) to "Ethereum", w.addresses.getValue(Family.TRON) to "TRON")
        val reader = com.google.zxing.MultiFormatReader(); fun read(b: Bitmap): String { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(b.width, b.height, px))), mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).text }
        for ((a, t) in texts) { rule.onAllNodes(hasText(t) and hasClickAction())[0].performClick(); run(1500); rule.onNodeWithContentDescription("QR-код адреси $a").assertExists(); shot("11-card-$t"); Assert.assertEquals(a, CardCode.open(read(android.graphics.BitmapFactory.decodeFile(File(out, "11-card-$t.png").path)))?.text) }
        rule.onNodeWithContentDescription("Налаштування картки").performClick(); run(1500); rule.onNode(hasSetTextAction()).performTextInput("Василь"); run(500); shot("11-card-look"); Assert.assertFalse("no pictures to choose", has("Скін картки")); Assert.assertEquals(CardLook("Василь"), repo.store.now.cards[w.id])
        rule.onAllNodesWithText("Готово")[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); run(1500); for (k in Palette.entries) for (m in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) { repo.store.update { it.copy(cards = mapOf(w.id to CardLook("Кав'ярня на розі")), settings = it.settings.copy(palette = k, theme = m)) }; run(1500); shot("11-card-$k-$m"); Assert.assertEquals(texts[1].first, CardCode.open(read(android.graphics.BitmapFactory.decodeFile(File(out, "11-card-$k-$m.png").path)))?.text) }
        val pen = androidx.compose.ui.text.TextMeasurer(androidx.compose.ui.text.font.createFontFamilyResolver(rule.activity), androidx.compose.ui.unit.Density(2f), androidx.compose.ui.unit.LayoutDirection.Ltr); val evm = w.addresses.getValue(Family.EVM)
        for ((n, l) in listOf("long" to CardLook("Дуже довге ім'я кав'ярні"), "short" to CardLook("Марта"), "none" to CardLook())) { val b = runBlocking { ua.skhovok.wallet.ui.screens.picture(rule.activity, pen, androidx.compose.material3.Typography(), ua.skhovok.wallet.ui.screens.Coat(androidx.compose.ui.graphics.Color(0xFF1B2E00), androidx.compose.ui.graphics.Color(0xFFCEFA7C)), l, Family.EVM, evm, listOf(Net.ETHEREUM, Net.BNB, Net.BASE, Net.ARBITRUM)) }
            File(out, "11-picture-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Assert.assertEquals(evm, CardCode.open(read(b))?.text) }
    }
    /** A friend's card: from the picture he sent to his balance, a contact and a payment. */
    @Test fun friend() {
        Assume.assumeTrue(out != null && want("15-friend")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); val a = "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"; val look = CardLook("Марта"); repo.store.update { it.copy(contacts = emptyList()) }
        val pen = androidx.compose.ui.text.TextMeasurer(androidx.compose.ui.text.font.createFontFamilyResolver(rule.activity), androidx.compose.ui.unit.Density(2f), androidx.compose.ui.unit.LayoutDirection.Ltr)
        fun scan(l: CardLook): Code { val b = runBlocking { ua.skhovok.wallet.ui.screens.picture(rule.activity, pen, androidx.compose.material3.Typography(), ua.skhovok.wallet.ui.screens.Coat(androidx.compose.ui.graphics.Color(0xFF1B2E00), androidx.compose.ui.graphics.Color(0xFFCEFA7C)), l, Family.EVM, a, listOf(Net.ETHEREUM, Net.BASE)) }; File(out, "15-qr.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return ua.skhovok.wallet.ui.screens.read(com.google.zxing.RGBLuminanceSource(b.width, b.height, px))!! }
        val x = scan(look); Assert.assertEquals(a, x.text); Assert.assertEquals(look, x.look)
        show(FriendPage(x.text, x.look)); run(600); shot("15-friend-wait"); await("Монети на картці"); run(1500); Assert.assertTrue(has("Марта")); shot("15-friend-a")
        tap("Зберегти в контакти", 1500); tap("Зберегти", 1500); Assert.assertEquals(look, repo.store.now.contacts.single().look); Assert.assertTrue(has("Змінити контакт")); tap("Надіслати", 1500); Assert.assertTrue(has("Що надіслати")); Assert.assertTrue(has("ETH")); Assert.assertFalse(has("BTC")); Assert.assertFalse(has("TRX")); shot("15-friend-send")
    }
    @Test fun friendHidden() { page("15-friend-hidden", FriendPage("0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", CardLook("Оля", true)), 3000, st = { it.copy(theme = ThemeMode.DARK) }) { Assert.assertTrue(has("приховав")); Assert.assertFalse(has("Монети на картці")); Assert.assertTrue(has("Змінити контакт")) }; Assert.assertTrue(repo.store.now.contacts.first { it.name == "Андрій" }.look!!.hide) }
    @Test fun friendWhole() { val l = listOf("TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM", "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq"); page("15-friend-whole", FriendPage(l[0], CardLook("Марта", true), l), 3000) { Assert.assertTrue(has("Solana")); tap("Solana"); run(800); Assert.assertTrue(has("9WzDXwBbmk")); shot("15-friend-whole-b") } }
    /** Google's button as it looks with an issuer number; here nothing answers, so only the button itself is drawn. */
    @Test fun friendTwin() = page("15-friend-twin", FriendPage("0x1111111111111111111111111111111111111111", CardLook("Андрій")), 9000) { Assert.assertTrue(has("має іншу адресу")) }
    @Test fun ton() { val g = Net.TON.native; page("61-ton", SendPage(g.id, "EQAzWZa6nM5mJev91wGc7VCSfBoIsYRqKJpV78N8Add9-U9d", memo = "10023417"), 1500, st = { it.copy(theme = ThemeMode.DARK) }) { shot("61-ton-to"); Assert.assertTrue(has("Коментар (Memo)")); Assert.assertTrue(has("Та сама адреса"))
        val w = repo.store.now.wallet!!; repo.store.walletData(w.id) { it.copy(balances = it.balances + (g.id to BigInteger("152400000000"))) }; tap("Далі", 1500); for (k in "12") tap("$k", 200); run(1500); tap("Далі", 6000); Assert.assertTrue(has("10023417")) } }
    @Test fun sevenNets() = page("61-card", ScanPage(mine = true), 2500, st = { it.copy(theme = ThemeMode.DARK) }) { tap("Dogecoin", 1200); Assert.assertTrue(has("Litecoin")) }
    @Test fun tonReceive() = page("61-receive", ReceivePage(Net.TON.native.id), 2500) { Assert.assertTrue(has("Memo")) }
    @Test fun topUpTiles() = page("61-topup", TopUpPage(), 2500)
    @Test fun assetsNew() = page("61-assets", AssetsPage, 4000, st = { it.copy(theme = ThemeMode.DARK) }) { val w = repo.store.now.wallet!!; repo.store.walletData(w.id) { it.copy(balances = it.balances + mapOf(Net.TON.native.id to BigInteger("152400000000"), Net.LITECOIN.native.id to BigInteger("230000000"), Net.DOGECOIN.native.id to BigInteger("121000000000"))) }; run(4000); rule.onAllNodes(hasScrollAction())[0].performTouchInput { swipeUp(durationMillis = 300) }; run(2500) }
    @Test fun friendPlain() = page("15-friend-plain", FriendPage("TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"), 9000, st = { it.copy(tongue = Lang.EN, currency = "USD") }) { Assert.assertTrue(has("Оля")) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun friendSmall() = tight("15-friend-small", FriendPage("0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", CardLook("Дуже довге ім'я кав'ярні")), 9000)
    @Test fun cardOptions() { Assume.assumeTrue(out != null && want("16-hide")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK) }); show(null); run(3000); mine(); rule.onNodeWithContentDescription("Налаштування картки").performClick(); run(1500); shot("16-hide-a"); tap("Показувати баланс", 1200); Assert.assertTrue(repo.store.now.cards.getValue(w.id).hide); shot("16-hide-b"); tap("Готово", 1500); Assert.assertTrue(has("Баланс приховано")); shot("16-hide-c") }
    /** Tapping a picture moves the only entry in the phone's app list to that icon. */
    @Test fun icons() {
        Assume.assumeTrue(out != null && want("17-icons")); setup(); val ctx = rule.activity; show(LookPage); run(1500); shot("17-icons-a"); val pm = ctx.packageManager
        for (i in AppIcon.entries.drop(1) + AppIcon.LIME) { tap(i.uk, 700); Assert.assertEquals(i, AppIcon.now(ctx)); AppIcon.apply(ctx); Assert.assertEquals(i, AppIcon.now(ctx)); if (i == AppIcon.NIGHT) shot("17-icons-b") }
        val all = pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_ACTIVITIES or android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS).activities!!.filter { it.targetActivity != null }; Assert.assertEquals(9, all.size); Assert.assertEquals(9, all.map { it.icon }.distinct().size)
    }
    /** From the wallet's name to an address on the clipboard in two taps. */
    @Test fun addresses() {
        Assume.assumeTrue(out != null && want("20-addr")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK) }); repo.addWatch("Скарбничка", Family.TRON, "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"); repo.store.update { it.copy(currentId = w.id) }; show(null); run(3000); wallets(); shot("20-addr-a"); rule.onNodeWithContentDescription("Адреси гаманця Основний").performClick(); run(2500); shot("20-addr-b")
        rule.onAllNodesWithText(w.addresses.getValue(Family.TRON))[0].performClick(); run(600); Assert.assertEquals(w.addresses.getValue(Family.TRON), clip().primaryClip!!.getItemAt(0).text.toString()); shot("20-addr-c"); tap("До гаманців", 1500); Assert.assertTrue(has("Гаманці"))
    }
    /** A coin that fell to nothing, a number that is no number, the same coin twice: none of it may close the app. */
    @Test fun strange() {
        Assume.assumeTrue(out != null && want("22-strange")); val w = setup(); val keys = repo.store.now.prices.keys; repo.store.update { it.copy(prices = keys.associateWith { k -> if (k.endsWith("bitcoin")) Price(1.0, -100.0) else Price(Double.POSITIVE_INFINITY, Double.NaN) }) }
        show(null); run(3000); shot("22-strange-a"); Assert.assertEquals("—", Fmt.money(Double.NaN, "UAH")); Assert.assertEquals("—", Fmt.percent(Double.NEGATIVE_INFINITY)); Assert.assertTrue(repo.store.now.holdings(w).filter { it.asset.cgId == "bitcoin" }.dayAgo().isFinite())
    }
    @Test fun crashReport() {
        Assume.assumeTrue(out != null && want("23-crash")); val ctx = rule.activity; Crash.watch(ctx); val e = IllegalArgumentException("JSON input: legal winner thank year", RuntimeException("x")); Crash.note("перевірка", e); setup(); show(CrashPage); run(2000); shot("23-crash-a"); val t = Crash.report(ctx); Assert.assertTrue(t.contains("IllegalArgumentException")); Assert.assertFalse(t.contains("winner")); Assert.assertEquals("Key …", Crash.clean("Key 0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"))
    }

    // ---------------------------------------------------------------- languages and the support page
    /** Texts that do not fit: cut off with dots or squeezed to more lines than a button should have. */
    private fun cut(): List<String> { val out = mutableListOf<String>()
        rule.onAllNodes(SemanticsMatcher("text") { androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult in it.config }, useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            val r = mutableListOf<androidx.compose.ui.text.TextLayoutResult>(); rule.runOnUiThread { n.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(r) }
            r.firstOrNull()?.let { l -> val s = l.layoutInput.text.text; val dots = l.lineCount > 0 && l.isLineEllipsized(l.lineCount - 1); val split = (0 until l.lineCount - 1).any { i -> val e = l.getLineEnd(i); e in 1 until s.length && s[e - 1].isLetter() && s[e].isLetter() && s[e].code < 0x2E80 && s.substring(0, e).takeLastWhile { it.isLetterOrDigit() }.length + s.substring(e).takeWhile { it.isLetterOrDigit() }.length < 30 }
                if (dots || split || l.didOverflowHeight) out += (if (dots) "dots" else if (split) "split" else "high") + ": " + s.take(60) } }
        return out }
    private fun everywhere(name: String, r: Route?, wait: Int, then: () -> Unit = {}) { Assume.assumeTrue(out != null && want(name)); setup(settings = { it.copy(currency = "USD") }); show(r); run(wait); then()
        val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }; for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(300); shot("$name-${l.tag}"); cut().distinct().forEach { println("## cut $name ${l.tag} $it") } } }
    /** The pictures for the project page: DOCS=1, LANGS=en. */
    private fun doc(n: String, r: Route?, wait: Int, then: () -> Unit = {}) { Assume.assumeTrue(System.getenv("DOCS") != null)
        // Fading in never ends on the test bench, so the logos would be missing.
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(rule.activity).build()); val w = setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD", swiped = true) }); val keep = living(w); repo.store.update { x -> x.copy(wallets = x.wallets.map { it.copy(name = "Main") }, settings = x.settings.copy(tongue = Lang.EN)) }; show(r); run(wait); then(); shot("99-doc-$n"); keep.interrupt() }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun docHome() = doc("home", null, 5000)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun docAssets() = doc("assets", AssetsPage, 9000)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun docMarket() = doc("market", null, 1500) { tap("Market", 8000) }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun docSwap() = doc("swap", null, 1500) { tap("Swap", 3000) }
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun docSettings() = doc("settings", SettingsPage, 1500)
    @Test @Config(qualifiers = "w400dp-h860dp-xhdpi") fun docSavings() = doc("savings", SavingsPage, 2500)
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langHome() = everywhere("60-home", null, 5000)
    @Test @Config(qualifiers = "w360dp-h2400dp-xhdpi") fun langSettings() = everywhere("61-settings", SettingsPage, 1500)
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langSupport() = everywhere("62-support", SupportPage, 1500)
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langFee() = everywhere("64-fee", FeePage("TRON"), 2500)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun feeSmall() = tight("48-fee-small", FeePage("TRON"), 6000)
    @Test @Config(qualifiers = "w360dp-h1700dp-xhdpi") fun langBuy() = everywhere("63-buy", TopUpPage(), 2500)
    @Test @Config(qualifiers = "w360dp-h1300dp-xhdpi") fun langEarn() = everywhere("64-earn", EarnPage, 5000)
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langCoin() = everywhere("65-coin", CoinPage("ethereum"), 6000)
    @Test @Config(qualifiers = "w360dp-h900dp-xhdpi") fun langMarket() = everywhere("66-market", null, 1000) { tap("Ринок", 6000) }
    @Test @Config(qualifiers = "w360dp-h900dp-xhdpi") fun langSwap() = everywhere("67-swap", null, 1000) { tap("Обмін", 1500) }
    @Test @Config(qualifiers = "w360dp-h900dp-xhdpi") fun langSend() = everywhere("68-send", SendPage(Net.ETHEREUM.native.id, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", "0.1"), 1500) { if (has("Далі")) tap("Далі", 1200) }
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langLook() = everywhere("69-look", LookPage, 1500)
    @Test @Config(qualifiers = "w360dp-h1700dp-xhdpi") fun langTiles() = everywhere("70-tiles", TilesPage, 1500)
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langSafety() = everywhere("71-safety", SecurityPage, 1500)
    /** From the plate in the settings to a transfer that is already filled in. */
    @Test fun support() {
        Assume.assumeTrue(out != null && want("72-support")); setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); show(SettingsPage); run(1500); shot("72-support-a"); tap("Підтримати розробника", 1500); Assert.assertTrue(has("Моя подяка") && has("3 $")); shot("72-support-b")
        rule.onNode(androidx.compose.ui.test.hasProgressBarRangeInfo(androidx.compose.ui.semantics.ProgressBarRangeInfo(3f, 1f..50f))).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(12f) }; run(800); Assert.assertTrue(has("12 $")); rule.onNodeWithContentDescription("ETH, Ethereum").performClick(); run(500); shot("72-support-d"); tap("Подякувати", 2500); shot("72-support-c"); Assert.assertTrue(has("Розробник Сховку"))
        rule.onAllNodes(hasContentDescription("Назад"))[0].performClick(); run(1500); tap("Скопіювати адресу", 1200); Assert.assertTrue(has("TRON")); shot("72-support-e")
    }
    @Test @Config(qualifiers = "w360dp-h2400dp-xhdpi") fun langAbout() = everywhere("74-about", AboutPage, 1500)
    /** Google Play's build offers no installing of its own, no plate for the author, and links to the privacy page. */
    @Test @Config(qualifiers = "w390dp-h2400dp-xhdpi") fun store() {
        Assume.assumeTrue(out != null && want("75-store")); setup(); repo.store.update { it.copy(link = Link(Release(999, "9.9.9"))) }; show(AboutPage); run(1500); Assert.assertTrue(has("Політика приватності")); Assert.assertEquals(BuildConfig.SELF, has("Оновлювати автоматично")); Assert.assertEquals(BuildConfig.SELF, has("Вийшло оновлення")); val st = repo.store.now.settings; Assert.assertEquals(!BuildConfig.ASKS, st.count); Assert.assertEquals(!BuildConfig.ASKS, st.tellCrash); shot("75-store-about-${BuildConfig.FLAVOR}")
    }
    @Test @Config(qualifiers = "w390dp-h2400dp-xhdpi") fun storeSettings() {
        Assume.assumeTrue(out != null && want("75-store")); setup(); show(SettingsPage); run(1500); Assert.assertEquals(!BuildConfig.PLAY, has("Підтримати розробника")); shot("75-store-settings-${BuildConfig.FLAVOR}")
        val asks = rule.activity.packageManager.getPackageInfo(rule.activity.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty(); Assert.assertEquals(BuildConfig.SELF, asks.any { "INSTALL_PACKAGES" in it || "UPDATE_PACKAGES" in it })
    }
    /** The app speaks the phone's language until the owner picks another one. */
    @Test @Config(qualifiers = "ru-w390dp-h1500dp-xhdpi") fun phoneLang() {
        Assume.assumeTrue(out != null && want("73-lang")); setup(settings = { it.copy(tongue = Lang.AUTO) }); show(SettingsPage); run(1500); Assert.assertEquals(Lang.RU, appLang); Assert.assertTrue(has("Настройки")); shot("73-lang-a")
        tap("Вид", 1500); tap("Язык", 1500); shot("73-lang-b"); rule.onAllNodesWithText("Українська")[0].performClick(); run(1500); Assert.assertEquals(Lang.UK, repo.store.now.settings.tongue); Assert.assertTrue(has("Мова")); shot("73-lang-c")
    }

    // ---------------------------------------------------------------- widgets
    private fun tile(name: String, w: Int, h: Int, night: Boolean = false, body: @androidx.compose.runtime.Composable () -> Unit): Bitmap {
        val ctx = rule.activity.createConfigurationContext(android.content.res.Configuration(rule.activity.resources.configuration).apply { uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or if (night) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO })
        val one = object : androidx.glance.appwidget.GlanceAppWidget() { override val sizeMode = androidx.glance.appwidget.SizeMode.Exact; override suspend fun provideGlance(context: android.content.Context, id: androidx.glance.GlanceId) { provideContent { ua.skhovok.wallet.widget.Themed(repo.store.now, body) } } }
        val rv = runBlocking { one.run { compose(ctx, size = androidx.compose.ui.unit.DpSize(androidx.compose.ui.unit.Dp(w.toFloat()), androidx.compose.ui.unit.Dp(h.toFloat()))) } }
        val d = ctx.resources.displayMetrics.density; val pw = (w * d).toInt(); val ph = (h * d).toInt(); val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { val host = android.widget.FrameLayout(ctx); val v = rv.apply(ctx, host); host.addView(v, android.widget.FrameLayout.LayoutParams(-1, -1)); host.measure(android.view.View.MeasureSpec.makeMeasureSpec(pw, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(ph, android.view.View.MeasureSpec.EXACTLY)); host.layout(0, 0, pw, ph); host.draw(android.graphics.Canvas(b)) }
        out!!.mkdirs(); File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; return b
    }
    /** Every widget in the sizes phones give them, light and dark, with money and without. */
    @Test fun tiles() {
        Assume.assumeTrue(out != null && (want("18-tile") || want("18-shot"))); val w = setup(); val s0 = repo.store.now; runBlocking { runCatching { repo.market.update(ua.skhovok.wallet.widget.watched(s0)) } }; val b = repo.market.board.value; val logos = runBlocking { ua.skhovok.wallet.widget.logos(rule.activity, b, ua.skhovok.wallet.widget.watched(s0).take(8)) }; println("## board ${b?.top?.size} logos ${logos.size}")
        fun look(g: Goal? = null, f: (Settings) -> Settings = { it }) = s0.copy(goals = listOfNotNull(g), cards = mapOf(w.id to CardLook("Марта")), settings = f(s0.settings))
        val g = Goal("1", w.id, "Квитки до моря", 250000.0, "UAH", 3); val s = look(g)
        for ((n, x, y) in listOf(Triple("a", 344, 200), Triple("b", 344, 112), Triple("c", 164, 200), Triple("d", 164, 90), Triple("e", 250, 60), Triple("f", 280, 160))) { tile("18-tile-bal-$n", x, y) { ua.skhovok.wallet.widget.BalanceBody(s) } }
        appLang = Lang.RU; tile("18-tile-bal-ru", 344, 200) { ua.skhovok.wallet.widget.BalanceBody(s) }; appLang = Lang.DE; tile("18-tile-bal-de", 300, 200) { ua.skhovok.wallet.widget.BalanceBody(s) }; appLang = Lang.UK
        tile("18-tile-bal-dark", 344, 200, true) { ua.skhovok.wallet.widget.BalanceBody(s) }; tile("18-tile-bal-hide", 344, 200) { ua.skhovok.wallet.widget.BalanceBody(look { it.copy(hideOnTiles = true) }) }; tile("18-tile-bal-none", 344, 200) { ua.skhovok.wallet.widget.BalanceBody(AppState()) }
        // Pictures for the phone's list of widgets. The code there leads to the site: a wallet's address in it could be paid by mistake.
        val site = s.copy(wallets = listOf(w.copy(addresses = mapOf(Family.EVM to "https://skhovok-app.vercel.app"))))
        tile("18-shot-balance", 344, 200) { ua.skhovok.wallet.widget.BalanceBody(s) }; tile("18-shot-card", 180, 180) { ua.skhovok.wallet.widget.CardBody(site, 0) }; tile("18-shot-goal", 180, 180) { ua.skhovok.wallet.widget.GoalBody(s) }; tile("18-shot-prices", 344, 250) { ua.skhovok.wallet.widget.PricesBody(s, b, logos) }
        val pic = tile("18-tile-card-a", 164, 164) { ua.skhovok.wallet.widget.CardBody(s, 0) }; val px = IntArray(pic.width * pic.height); pic.getPixels(px, 0, pic.width, 0, 0, pic.width, pic.height); val code = ua.skhovok.wallet.ui.screens.read(com.google.zxing.RGBLuminanceSource(pic.width, pic.height, px))!!; Assert.assertEquals(w.addresses[Family.EVM], code.text); Assert.assertEquals("Марта", code.look!!.name)
        tile("18-tile-card-b", 344, 164) { ua.skhovok.wallet.widget.CardBody(s, 1) }; tile("18-tile-card-c", 164, 250) { ua.skhovok.wallet.widget.CardBody(s.copy(cards = mapOf(w.id to CardLook("Марта"))), 3) }; tile("18-tile-card-d", 280, 130) { ua.skhovok.wallet.widget.CardBody(s.copy(cards = mapOf(w.id to CardLook("Кав'ярня на розі"))), 0) }
        tile("18-tile-goal-a", 164, 164) { ua.skhovok.wallet.widget.GoalBody(s) }; tile("18-tile-goal-b", 344, 76) { ua.skhovok.wallet.widget.GoalBody(s) }; tile("18-tile-goal-dark", 164, 200, true) { ua.skhovok.wallet.widget.GoalBody(s) }; tile("18-tile-goal-done", 164, 164) { ua.skhovok.wallet.widget.GoalBody(look(g.copy(amount = 100.0))) }; tile("18-tile-goal-none", 164, 164) { ua.skhovok.wallet.widget.GoalBody(look()) }; tile("18-tile-goal-hide", 344, 164) { ua.skhovok.wallet.widget.GoalBody(look(g) { it.copy(hideOnTiles = true) }) }
        tile("18-tile-pr-a", 344, 250) { ua.skhovok.wallet.widget.PricesBody(s, b, logos) }; tile("18-tile-pr-b", 164, 200) { ua.skhovok.wallet.widget.PricesBody(s, b, emptyMap()) }; tile("18-tile-pr-dark", 344, 250, true) { ua.skhovok.wallet.widget.PricesBody(look { it.copy(palette = Palette.PLUM) }, b, logos) }; tile("18-tile-pr-none", 280, 110) { ua.skhovok.wallet.widget.PricesBody(s, null, emptyMap()) }
    }
    /** The same pictures in English, for phones in any other language. */
    @Test fun tilesEnglish() {
        Assume.assumeTrue(out != null && want("18-en")); val w = setup(settings = { it.copy(tongue = Lang.EN, currency = "USD") }).copy(name = "Main"); val s0 = repo.store.now.let { s -> s.copy(wallets = s.wallets.map { if (it.id == w.id) w else it }) }; runBlocking { runCatching { repo.market.update(ua.skhovok.wallet.widget.watched(s0)) } }; val b = repo.market.board.value; val logos = runBlocking { ua.skhovok.wallet.widget.logos(rule.activity, b, ua.skhovok.wallet.widget.watched(s0).take(8)) }
        val s = s0.copy(goals = listOf(Goal("1", w.id, "Trip to the sea", 5500.0, "USD", 3)), cards = mapOf(w.id to CardLook("Marta"))); val site = s.copy(wallets = listOf(w.copy(addresses = mapOf(Family.EVM to "https://skhovok-app.vercel.app"))))
        tile("18-en-balance", 344, 200) { ua.skhovok.wallet.widget.BalanceBody(s) }; tile("18-en-card", 180, 180) { ua.skhovok.wallet.widget.CardBody(site, 0) }; tile("18-en-goal", 180, 180) { ua.skhovok.wallet.widget.GoalBody(s) }; tile("18-en-prices", 344, 250) { ua.skhovok.wallet.widget.PricesBody(s, b, logos) }
    }
    /** Deposit, safe and goals together, and what is over. */
    private fun saving(w: Wallet) { val usdt = Catalog.tokens.first { it.net == Net.TRON && it.symbol == "USDT" }; val now = Clock.now()
        repo.store.update { it.copy(goals = listOf(Goal("1", w.id, "Телефон", 9000.0, "USD", 1), Goal("2", w.id, "Квитки до моря", 1000.0, "USD", 3, done = now - 86_400_000L)), safes = listOf(Safe("1", w.id, usdt, usdt.raw("400".toBigDecimal()), now - 40_000_000, now + 5 * 86_400_000L), Safe("2", w.id, Net.ETHEREUM.native, BigInteger.TEN.pow(17), now - 90_000_000, now - 120_000))) } }
    private fun taken() = Catalog.tokens.first { it.net == Net.BASE && it.symbol == "USDC" }.let { listOf(Tx("0x" + "a".repeat(64), Net.BASE, TxKind.WITHDRAW, it, it.raw("120".toBigDecimal()), "", Clock.now() - 3 * 86_400_000L, TxStatus.OK, local = true)) }
    @Test fun savings() { Assume.assumeTrue(out != null && want("95-save")); val w = setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK, currency = "USD") }); val keep = living(w, taken()); show(null); run(3000); tap("Накопичення", 9000); shot("95-save-new"); saving(w); run(1500); shot("95-save-all"); tap("Депозит", 3000); shot("95-save-deposit"); rule.onNodeWithContentDescription("Назад").performClick(); run(1500)
        tap("Архів", 1500); shot("95-save-archive"); Assert.assertTrue(has("Досягнуті цілі") && has("Відкриті сейфи") && has("120 USDC")); rule.onNodeWithContentDescription("Назад").performClick(); run(1000); rule.onNodeWithContentDescription("Назад").performClick(); run(1500); shot("95-save-home"); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun savingsSmall() { Assume.assumeTrue(out != null && want("95-s-save")); val w = setup(settings = { it.copy(currency = "USD") }); val keep = living(w, taken()); saving(w); show(SavingsPage); run(6000); shot("95-s-save"); keep.interrupt() }
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun langSavings() { Assume.assumeTrue(out != null && want("69-save")); val w = setup(settings = { it.copy(currency = "USD") }); val keep = living(w, taken()); val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }
        val at = androidx.compose.runtime.mutableStateOf<Route>(SavingsPage); rule.mainClock.autoAdvance = false; rule.setContent { androidx.compose.runtime.key(at.value) { Root(repo, NoBio, null, {}, {}, at.value) } }; run(6000)
        fun all(n: String) { for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(500); shot("69-save-$n-${l.tag}"); cut().distinct().forEach { println("## cut $n ${l.tag} $it") } }; repo.store.settings { it.copy(tongue = Lang.UK) }; run(500) }
        all("new"); saving(w); run(800); all("all"); at.value = ArchivePage; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); run(1500); all("archive"); keep.interrupt() }
    /** The round button between the two sides never lies on the text above it. */
    @Test @Config(qualifiers = "w360dp-h800dp-xhdpi") fun swapSafe() { Assume.assumeTrue(out != null && want("96-swap")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK) }); val keep = living(w); val usdt = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }; val usdc = Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDC" }; val sum = usdt.raw("3.50244".toBigDecimal())
        val had = repo.store.now.walletData.balances; keep.interrupt(); keep.join(); val on = kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { repo.store.walletData(w.id) { d -> d.copy(balances = mapOf(usdt.id to sum, Net.ETHEREUM.native.id to BigInteger.ZERO)) }; try { Thread.sleep(20) } catch (e: InterruptedException) { break } } }
        repo.store.update { it.copy(safes = listOf(Safe("1", w.id, usdt, sum, Clock.now(), Clock.now() + 5 * 86_400_000L))) }; show(null); run(2000); ua.skhovok.wallet.ui.screens.openSwap(usdt to usdc); run(3000); shot("96-swap"); Assert.assertTrue(has("у сейфі")); Assert.assertFalse("nothing to send, so no word about fees", has("потрібно трохи"))
        val text = rule.onNode(hasText("у сейфі", substring = true)).getUnclippedBoundsInRoot(); val b = rule.onNodeWithContentDescription("Поміняти місцями"); val box = b.getUnclippedBoundsInRoot(); Assert.assertTrue("the button is below the text: ${text.bottom} ${box.top}", box.top >= text.bottom)
        b.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .5f, height * .12f)) }; run(1500); shot("96-swap-b"); Assert.assertFalse("its edge can be tapped too", has("у сейфі")); on.interrupt() }
    @Test fun tilesScreen() = page("19-tiles", TilesPage, 1500) { Assert.assertTrue(has("Моя картка")) }
    /** From the button on the home screen to a goal with a date, back home, and deleting it. */
    @Test fun goals() {
        Assume.assumeTrue(out != null && want("12-goals")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); show(null); run(6000); shot("12-goals-a"); Assert.assertFalse("the deposit lives with the other savings", has("Депозит")); tap("Накопичення", 2000); tap("Ціль", 2000); tap("Нова ціль", 2000)
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("1"); run(500); Assert.assertTrue(has("Стільки вже є")); rule.onAllNodes(hasSetTextAction())[1].performTextClearance()
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("Телефон"); rule.onAllNodes(hasSetTextAction())[1].performTextInput("9000"); rule.onNodeWithContentDescription("Телефон").performClick(); run(500); tap("Пів року", 800); shot("12-goals-b"); tap("Зберегти", 2000)
        Assert.assertEquals(9000.0, repo.store.now.goals.single().amount, 0.0); Assert.assertTrue(has("на тиждень")); repo.store.update { it.copy(goals = it.goals + Goal("2", w.id, "Квитки до моря", 100.0, "USD", 3, done = 1_798_000_000_000)) }; run(1500); shot("12-goals-c"); Assert.assertFalse(has("Квитки до моря"))
        rule.onNodeWithContentDescription("Назад").performClick(); run(1500); tap("Архів", 1500); Assert.assertTrue(has("Квитки до моря")); shot("12-goals-x"); tap("Квитки до моря", 1500); shot("12-goals-y"); tap("Видалити ціль", 1500); Assert.assertTrue(has("Архів порожній")); repeat(2) { rule.onNodeWithContentDescription("Назад").performClick(); run(2000) }; Assert.assertTrue(has("Телефон")); shot("12-goals-d")
        tap("Накопичення", 2000); tap("Ціль", 2000); tap("Телефон", 2000); tap("Видалити ціль", 1500); Assert.assertTrue(repo.store.now.goals.isEmpty())
    }
    /** The history comes first on the home screen, coins and NFTs are a swipe away. */
    @Test fun assetsPage() {
        Assume.assumeTrue(out != null && want("13-assets")); setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); show(null); run(6000); Assert.assertTrue(has("Історія")); Assert.assertTrue(has("змахни зліва направо")); Assert.assertFalse(has("Активи")); shot("13-assets-home")
        val root = { rule.onAllNodes(isRoot())[0] }; root().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .3f, height * .6f)); repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(width * .055f, 0f)) } }; run(200); shot("13-assets-half"); root().performTouchInput { up() }; run(1500); Assert.assertTrue(has("Активи")); Assert.assertTrue(has("Монети")); Assert.assertTrue(repo.store.now.settings.swiped); shot("13-assets-a")
        // A coin and back: the page is still there. Then a swipe back, and the hint is gone for good.
        rule.onAllNodesWithText("0,482 ETH")[0].performClick(); run(2500); shot("13-assets-coin"); rule.onAllNodes(hasContentDescription("Назад"))[0].performClick(); run(2000); Assert.assertTrue(has("Активи")); tap("NFT", 2500); shot("13-assets-nft"); tap("Сповіщення", 1200); shot("13-assets-told"); Assert.assertTrue(has("Поки тихо"))
        root().performTouchInput { swipeLeft(width * .8f, width * .2f, 200) }; run(1500); Assert.assertFalse(has("Активи")); Assert.assertTrue(has("Історія")); Assert.assertFalse(has("змахни")); shot("13-assets-back")
        // A short pull lets go, reading down does not open it, and "back" closes it.
        root().performTouchInput { swipeRight(width * .3f, width * .42f, 600) }; run(1200); Assert.assertFalse("step 1", has("Активи")); root().performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .4f, height * .6f)); repeat(5) { moveBy(androidx.compose.ui.geometry.Offset(width * .05f, 0f)) } }; run(400); root().performTouchInput { up() }; run(1000); Assert.assertFalse("step 2", has("Активи")); root().performTouchInput { swipeUp(height * .7f, height * .3f, 300) }; run(1000); Assert.assertFalse("step 3", has("Активи"))
        root().performTouchInput { swipeRight(width * .2f, width * .8f, 200) }; run(1500); Assert.assertTrue(has("Активи")); rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; run(1500); Assert.assertFalse(has("Активи")); Assert.assertFalse(rule.activity.isFinishing)
        // Other sections do not have it.
        root().performTouchInput { swipeDown(height * .3f, height * .6f, 300) }; run(1000); tap("Обмін", 1500); root().performTouchInput { swipeRight(width * .2f, width * .8f, 200) }; run(1500); Assert.assertFalse(has("Активи"))
    }
    /** One coin, as with most people: its tile takes the whole width, and the empty ones wait in one line. */
    @Test fun assetsFew() { Assume.assumeTrue(out != null && want("13-few")); val w = setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); val eth = Net.ETHEREUM.native; val some = mapOf(eth.id to eth.raw("0.1".toBigDecimal())); repo.store.walletData(w.id) { it.copy(balances = some) }; val keep = living(w)
        show(AssetsPage); run(2500); Assert.assertTrue(has("Порожні")); Assert.assertTrue(has("0,1 ETH")); Assert.assertFalse(has("BTC")); shot("13-few-a"); rule.onAllNodesWithText("Порожні", substring = true)[0].performClick(); run(1500); Assert.assertTrue(has("BTC")); shot("13-few-b"); keep.interrupt() }
    /** Nothing at all yet: the coins are listed at once, or there would be nothing to receive to. */
    @Test fun assetsNone() = page("13-none", AssetsPage, 2500, rich = false) { Assert.assertTrue(has("BTC")); Assert.assertFalse(has("Порожні")) }
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langAssets() = everywhere("66-assets", AssetsPage, 2000)
    /** Every permission in a few languages, on a small phone too. */
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun permits() { Assume.assumeTrue(out != null && want("31-permit")); File(rule.activity.filesDir, "state.json").delete(); File(rule.activity.filesDir, "vault.json").delete(); repo = App.build(rule.activity, MemoryKeys()); shadowOf(rule.activity.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true)
        val at = androidx.compose.runtime.mutableStateOf(Lang.UK); rule.mainClock.autoAdvance = false; rule.setContent { androidx.compose.runtime.key(at.value) { Root(repo, NoBio, null, {}, {}) } }
        for (l in listOf(Lang.UK, Lang.RU, Lang.DE, Lang.EL, Lang.HU, Lang.JA)) { repo.store.update { it.copy(asked = false, settings = it.settings.copy(tongue = l)) }; appLang = l; at.value = l; run(1500); repeat(3) { i -> shot("31-permit-${l.name.lowercase()}-$i"); rule.onAllNodes(hasClickAction())[1].performClick(); run(900) }; Assert.assertTrue(repo.store.now.asked) } }

    /** The market: own coins first, a star without opening anything, search, and from a coin straight to an exchange. */
    @Test fun marketFlow() {
        Assume.assumeTrue(out != null && want("14-market")); setup(settings = { it.copy(theme = ThemeMode.DARK, currency = "USD") }); show(null); run(4000); tap("Ринок", 1500); var n = 0; while (repo.market.board.value == null && n++ < 60) run(500); run(6000)
        val b = repo.market.board.value!!; println("## board ${b.top.size} top, ${b.more.size} more, cached ${repo.market.board.value === b}"); Assert.assertTrue(has("Мої монети")); Assert.assertTrue(has("Усі монети")); Assert.assertFalse(has("Figure")); shot("14-market-a")
        rule.onAllNodes(hasContentDescription("Додати", substring = true))[1].performClick(); run(1200); Assert.assertEquals(1, repo.store.now.favorites.size); Assert.assertTrue(has("Мої й обрані"))
        tap("Ростуть", 1500); tap("за добу", 1500); Assert.assertTrue(has("за тиждень")); shot("14-market-up"); tap("Найбільші", 800)
        rule.onNode(hasSetTextAction()).performTextInput("link"); run(5000); Assert.assertTrue(has("Chainlink")); shot("14-market-find"); tap("Chainlink", 7000); shot("14-market-coin"); Assert.assertTrue(has("Обміняти")); Assert.assertTrue(has("Купити"))
        tap("Обміняти", 3000); shot("14-market-swap"); Assert.assertTrue(has("LINK"));
    }
    @Test fun coinBuy() = page("14-market-btc", CoinPage("bitcoin"), 9000, st = { it.copy(theme = ThemeMode.DARK, currency = "UAH") }) { Assert.assertTrue(has("Купити")) }
    @Test fun coinFollow() = page("14-market-xmr", CoinPage("monero"), 9000, st = { it.copy(theme = ThemeMode.DARK, currency = "UAH") }) { Assert.assertTrue(has("лише відстежувати")) }
    @Test fun homeEmpty() = page("03-home-empty", null, 8000, rich = false)
    @Test fun history() = page("04-history", HistoryPage, 3000)
    @Test fun welcome() { Assume.assumeTrue(out != null && want("05-welcome")); File(rule.activity.filesDir, "state.json").delete(); File(rule.activity.filesDir, "vault.json").delete(); repo = App.build(rule.activity, MemoryKeys()); repo.store.settings { it.copy(tongue = Lang.UK) }; repo.store.update { it.copy(asked = true, me = Me(agreed = People.TERMS, way = People.HERE)) }; show(null); run(6000); shot("05-welcome") }
    private fun photo(c: Int): ByteArray { val b = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888); android.graphics.Canvas(b).apply { drawColor(c); val p = android.graphics.Paint(1); p.color = 0xFFF6D7B8.toInt(); drawCircle(450f, 250f, 130f, p); p.color = 0xFF2C302A.toInt(); drawOval(230f, 410f, 670f, 800f, p) }; return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
    private fun press(t: String) { rule.onAllNodes(hasText(t) and hasClickAction())[0].performClick() }
    /** The very first page: nothing works without the consent, and "on this phone only" leads on. */
    @Test fun join() { Assume.assumeTrue(out != null && want("23-join")); File(rule.activity.filesDir, "state.json").delete(); File(rule.activity.filesDir, "vault.json").delete(); repo = App.build(rule.activity, MemoryKeys()); repo.store.settings { it.copy(tongue = Lang.RU) }; repo.store.update { it.copy(asked = true) }; show(null); run(1500); shot("23-join-a")
        press("Только на этом телефоне"); run(600); Assert.assertTrue(has("Сначала поставь галочку")); Assert.assertEquals("", repo.store.now.me.way); shot("23-join-b"); Assert.assertFalse(has("Не сейчас"))
        rule.onAllNodes(isToggleable())[0].performTouchInput { click(androidx.compose.ui.geometry.Offset(60f, centerY)) }; run(400); shot("23-join-c"); press("Только на этом телефоне"); run(900); Assert.assertEquals(People.HERE, repo.store.now.me.way); Assert.assertEquals(People.TERMS, repo.store.now.me.agreed); Assert.assertTrue(has("Создать кошелёк")); shot("23-join-d") }
    /** The longest languages have to fit too. */
    @Test fun joinTongues() { Assume.assumeTrue(out != null && want("23-tongues")); val w = setup(); repo.store.update { it.copy(me = Me()) }; show(null); for (l in Lang.all) { repo.store.settings { it.copy(tongue = l) }; appLang = l; run(1200); shot("23-tongues-${l.name.lowercase()}"); Assert.assertTrue(l.name, People.due(repo.store.now)) } }
    /** Somebody who had a wallet before can put it off, and his money is there. */
    @Test fun joinOld() { Assume.assumeTrue(out != null && want("23-old")); setup(settings = { it.copy(palette = Palette.SEA, theme = ThemeMode.DARK) }); repo.store.update { it.copy(me = Me()) }; show(null); run(1500); shot("23-old"); press("Не зараз"); run(1500); Assert.assertTrue(has("Поповнити")); Assert.assertEquals("", repo.store.now.me.way); Assert.assertFalse(People.due(repo.store.now)); Assert.assertTrue(People.due(repo.store.now, System.currentTimeMillis() + 90_000_000)) }
    @Test fun profile() { Assume.assumeTrue(out != null && want("23-profile")); setup(); repo.feed.base = "http://127.0.0.1:1"; repo.store.settings { it.copy(tongue = Lang.RU) }; repo.store.update { it.copy(me = it.me.copy(name = "Аня")) }; show(ProfilePage); run(1500); shot("23-profile-here"); Assert.assertFalse(has("Сменить фото"))
        val b = People.shrink(photo(0xFF8FBF9F.toInt()))!!; android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size).let { Assert.assertEquals(400, it.width); Assert.assertEquals(400, it.height) }; People.file(rule.activity.filesDir).writeBytes(b)
        repo.store.update { it.copy(me = Me(agreed = People.TERMS, way = People.GOOGLE, name = "Аня", pass = "x", id = "0123456789ab", wait = "aaaaaaaa", have = "aaaaaaaa", asked = System.currentTimeMillis())) }; run(900); shot("23-profile-wait"); Assert.assertTrue(has("Фото на проверке")); repo.store.update { it.copy(me = it.me.copy(wait = "", pic = "aaaaaaaa")) }; run(600); shot("23-profile-on") }
    @Test fun profileSettings() { Assume.assumeTrue(out != null && want("23-set")); setup(); repo.feed.base = "http://127.0.0.1:1"; repo.store.settings { it.copy(tongue = Lang.RU) }; People.file(rule.activity.filesDir).writeBytes(People.shrink(photo(0xFFE0A070.toInt()))!!); repo.store.update { it.copy(me = Me(agreed = People.TERMS, way = People.GOOGLE, name = "Аня", pass = "x", id = "0123456789ab", pic = "aaaaaaaa", have = "aaaaaaaa", asked = System.currentTimeMillis())) }; show(SettingsPage); run(1500); shot("23-set") }
    @Test fun lock() = page("06-lock", null, 1000, then = { rule.runOnUiThread { repo.vault.lock() }; run(1200); for (k in "482") tap("$k", 200); run(600) })
    @Test fun asset() = page("07-asset", AssetPage(Net.BITCOIN.native.id), 6000)
    @Test fun market() = page("08-market", null, 1000, then = { tap("Ринок", 7000) })
    @Test fun coin() = page("09-coin", CoinPage("ethereum"), 7000)
    @Test fun swap() = page("10-swap", null, 1000, then = { tap("Обмін", 1200); rule.onNodeWithContentDescription("Сума ETH").performTextInput("0,2"); run(7000) })
    @Test fun send() = page("12-send-to", SendPage(Catalog.tokens.last().id), 2500)
    @Test fun amount() = page("13-send-amount", SendPage(Catalog.tokens.last().id, "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"), 2000, then = { tap("Далі"); for (k in "120") tap("$k", 200); run(500) })
    @Test fun review() = page("14-send-review", SendPage(Net.ETHEREUM.native.id, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"), 2000, then = { tap("Далі"); for (k in "0,1") tap("$k", 200); tap("Далі", 7000) })
    @Test fun receive() = page("15-receive", ReceivePage(Catalog.tokens.last().id), 3000)
    @Test fun earn() = page("16-earn", EarnPage, 8000)
    @Test fun settings() = page("17-settings", SettingsPage, 2000)
    @Test fun look() = page("18-look", LookPage, 2000)
    @Test fun wallet() = page("19-wallet", null, 500, then = { rule.runOnUiThread { } ; })
    @Test fun tx() = page("20-tx", null, 1000, then = { run(1500); tap("Надіслано", 2500) })
    @Test fun import() = page("21-import", ImportWallet(false), 1500)
    @Test fun plum() = page("22-home-plum", null, 9000, st = { it.copy(palette = Palette.PLUM, tongue = Lang.EN, currency = "USD") })
    @Test fun secret() { Assume.assumeTrue(out != null && want("23-secret")); val w = setup(); show(SecretPage(w.id, true, true)); run(2000); shot("23-secret") }
    @Test fun deal() = page("24-deal", EarnPage, 8000, then = { rule.onAllNodesWithText("Aave · Ethereum")[0].performClick(); run(2500); rule.onNode(hasSetTextAction()).performTextInput("50"); run(800) })
    @Test fun nets() = page("25-nets", NetworksPage, 3000)
    @Test fun about() = page("26-about", AboutPage, 1500)

    private fun has(t: String) = rule.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun pin(p: String) { for (k in p) tap("$k", 150); run(1500) }

    /** The whole first run through the interface: PIN, new wallet, phrase, check, home. */
    @Test fun firstRun() {
        Assume.assumeTrue(out != null && want("30-first")); File(rule.activity.filesDir, "state.json").delete(); File(rule.activity.filesDir, "vault.json").delete(); repo = App.build(rule.activity, MemoryKeys()); repo.store.settings { it.copy(tongue = Lang.UK) }; shadowOf(rule.activity.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true); show(null); run(1500)
        Assert.assertTrue("the consent comes first", has("Лише на цьому телефоні") && !has("Не зараз")); rule.onAllNodes(isToggleable())[0].performTouchInput { click(androidx.compose.ui.geometry.Offset(60f, centerY)) }; run(300); tap("Лише на цьому телефоні", 1500)
        // Before anything else the phone's permissions, one by one, and never again.
        Assert.assertFalse(has("Створити гаманець")); shot("30-permit-a"); var n = 0; while (has("Не зараз") && n++ < 4) { tap("Не зараз", 900); if (has("Не зараз")) shot("30-permit-$n") }; Assert.assertTrue(n >= 1 && repo.store.now.asked)
        tap("Створити гаманець"); pin("111111"); Assert.assertTrue(has("легко вгадати")); pin("482915"); pin("482916"); Assert.assertTrue(has("не збігся")); pin("482915"); pin("482915"); shot("30-first-a"); await("Поповнити")
        Assert.assertTrue("the wallet is ready right after the PIN", has("Поповнити")); told(); Assert.assertTrue(has("Збережи фразу")); shot("30-first-b"); leave(); val w = repo.store.now.wallet!!; val words = repo.vault.get(w.id).words!!; Assert.assertFalse(w.backedUp)
        tap("Поповнити", 2500); shot("30-first-c0"); rule.onNodeWithText("Купити BTC").performClick(); run(1500); Assert.assertTrue(has("Спершу збережи фразу")); tap("Записати зараз", 1500); if (has("Підтвердь, що це ти")) pin("482915"); run(1500)
        Assert.assertTrue(words.all { has(it) }); tap("Записано, перевірити", 1500); shot("30-first-c")
        for (i in words.indices) rule.onAllNodesWithText("номером ${i + 1}?", substring = true).fetchSemanticsNodes().firstOrNull()?.let { q ->
            val n = rule.onAllNodesWithText(words[i]); val k = n.fetchSemanticsNodes().withIndex().filter { it.value.positionInRoot.y > q.positionInRoot.y }.minBy { it.value.positionInRoot.y }.index; n[k].performClick(); run(300) }
        tap("Завершити", 2500); Assert.assertTrue(repo.store.now.wallet!!.backedUp); shot("30-first-d")
        rule.runOnUiThread { repo.vault.lock() }; run(800); Assert.assertTrue(has("Вітаю")); pin("000000"); Assert.assertTrue(has("Неправильний PIN")); shot("30-first-e"); pin("482915"); Assert.assertFalse(has("Вітаю"))
    }

    /** Sends real transactions on the local fork by holding the button and entering the PIN. */
    @Test fun sendFlow() {
        val node = System.getenv("FORK"); Assume.assumeTrue(node != null && out != null && want("31-flow")); val w = setup(true) { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }
        runBlocking { Http.rpc(listOf(node!!), "anvil_setBalance", params(w.addresses[Family.EVM]!!, "0x29a2241af62c0000")) }
        show(SendPage(Net.ETHEREUM.native.id, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")); run(1500); tap("Далі"); for (k in "0,1") tap("$k", 150); tap("Далі", 4000); shot("31-flow-a")
        rule.onNodeWithText("Утримуй, щоб надіслати").performTouchInput { down(center) }; run(400); shot("31-flow-b"); run(900); rule.onNodeWithText("Утримуй, щоб надіслати").performTouchInput { up() }; run(800); Assert.assertTrue(has("Підтвердити платіж")); shot("31-flow-c"); pin("482915"); run(3000); shot("31-flow-d"); run(6000); shot("31-flow-e")
        Assert.assertTrue(repo.store.now.walletData.activity.any { it.local && it.status == TxStatus.OK && it.amount == Net.ETHEREUM.native.raw("0.1".toBigDecimal()) })
    }
    /** The seven cards with a long and a short sum, and their picker. */
    /** The sum is plain digits: no card, no address and no skins around it. */
    @Test fun plainSum() { Assume.assumeTrue(out != null && want("33-sum")); setup(settings = { it.copy(theme = ThemeMode.DARK) }); show(null); run(6000); shot("33-sum-dark"); rule.onNodeWithContentDescription("Скін картки").assertDoesNotExist(); Assert.assertFalse(has("0x5"))
        repo.store.settings { it.copy(theme = ThemeMode.LIGHT, hideBalances = true) }; run(1500); shot("33-sum-hidden") }
    @Test fun pickerMany() = page("32-many", null, 300, st = { it.copy(theme = ThemeMode.DARK) }, then = { for ((i, n) in listOf("Підтримка Dev", "Заощадження на велику подорож", "Мама", "Робота").withIndex()) repo.addWatch(n, Family.TRON, listOf("TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G", "TR7NHqjeKQxGTCi8q8ZY4pL8otSzgjLj6t")[i % 2]); repo.store.update { it.copy(currentId = it.wallets[0].id) }; run(3000); shot("32-many-top"); wallets(3500) })
    @Test fun picker() = page("32-picker", null, 3000, then = { wallets(4000) })
    @Test fun swapReview() { val node = System.getenv("FORK"); page("33-swapreview", null, 1000, then = { tap("Обмін", 1200); rule.onNodeWithContentDescription("Сума ETH").performTextInput("0,2"); run(7000); tap("Переглянути обмін", 5000) }) }
    @Test fun tokens() = page("34-tokens", null, 1000, then = { tap("Обмін", 1200); rule.onAllNodesWithText("USDT")[0].performClick(); run(6000) })
    private fun ask(name: String, then: () -> Unit = {}, make: (Wallet) -> Ask) { Assume.assumeTrue(out != null && (want(name))); val w = setup(); val a = make(w); rule.mainClock.autoAdvance = false
        rule.setContent { ua.skhovok.wallet.ui.theme.SkhovokTheme(Palette.OAK, ThemeMode.LIGHT) { androidx.compose.runtime.CompositionLocalProvider(LocalRepo provides repo, LocalAuth provides Auth()) { ua.skhovok.wallet.ui.screens.AskSheet(a, Net.ETHEREUM) } } }; run(5000); shot(name); then() }
    @Test fun askApprove() = ask("36-ask-approve") { w -> val t = Catalog.tokens[1]; val d = ua.skhovok.wallet.core.Abi.approve("0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE", ua.skhovok.wallet.core.Abi.MAX); Ask.Send("https://claim-airdrop.example", EvmAction(w, EvmCall(Net.ETHEREUM, t.address!!, BigInteger.ZERO, d), TxKind.APPROVE, t, ua.skhovok.wallet.core.Abi.MAX), ua.skhovok.wallet.core.Abi.describe(d), t) }
    /** A fake "USDC" asks for a small permission and takes a fortune in ether along with it. */
    @Test fun askTrap() = ask("36-ask-trap") { w -> val t = Asset(Net.ETHEREUM, "0x00000000219ab540356cBB839Cbe05303d7705Fa", "USDC", "USD Coin", 6); val d = ua.skhovok.wallet.core.Abi.approve("0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE", BigInteger.TEN)
        Ask.Send("https://claim-airdrop.example", EvmAction(w, EvmCall(Net.ETHEREUM, t.address!!, BigInteger.TEN.pow(18), d), TxKind.APPROVE, t, BigInteger.TEN), ua.skhovok.wallet.core.Abi.describe(d), t, false) }
    /** Vitalik's account wraps ether: one coin leaves, another comes. */
    @Test fun askWrap() = ask("36-ask-wrap") { w -> val rich = w.copy(addresses = w.addresses + (Family.EVM to "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")); val d = "0xd0e30db0"; Ask.Send("https://app.uniswap.org", EvmAction(rich, EvmCall(Net.ETHEREUM, "0xC02aaA39b223FE8D0A0e5C4F27eAD9083C756Cc2", BigInteger.TEN.pow(16), d.unhex()), TxKind.CONTRACT, Net.ETHEREUM.native, BigInteger.TEN.pow(16)), ua.skhovok.wallet.core.Abi.describe(d.unhex()), null).also { it.context = DappBridge.Context(it.origin, rich, Net.ETHEREUM, site, Trust.VERIFIED) } }
    @Test fun askMessage() = ask("37-ask-text", { tap("Показати все", 1500); Assert.assertTrue(has("Згорнути")); shot("37-ask-all") }) { w -> Ask.Message("https://app.uniswap.org", "Welcome to Uniswap!\n\nSign this message to prove that the wallet is yours. This does not cost anything and does not send a transaction.\n\nBy signing you accept the terms of service and the privacy policy.\n\nWallet: ${w.addresses[Family.EVM]}\nNonce: 8f2c41d07a", true).also { it.context = DappBridge.Context(it.origin, w, Net.BASE, site, Trust.VERIFIED) } }
    @Test fun askPermit() = ask("37-ask-permit") { val j = """{"types":{"EIP712Domain":[{"name":"chainId","type":"uint256"}],"Permit":[{"name":"spender","type":"address"},{"name":"value","type":"uint256"}]},"primaryType":"Permit","domain":{"chainId":1},"message":{"spender":"0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE","value":"1000000000"}}"""; Ask.Typed("https://app.uniswap.org", ua.skhovok.wallet.core.TypedData(j), "{\n  \"spender\": \"0x1231DEB6f5749EF6cE6943a275A1D3E7486F4EaE\",\n  \"value\": \"1000000000\"\n}") }
    /** A small phone with large text and system bars. */
    private fun tight(name: String, r: Route?, wait: Int = 4000, then: () -> Unit = {}) = page(name, r, 300, st = { it }, then = {
        val d = rule.activity.resources.displayMetrics.density; val v = rule.activity.window.decorView
        rule.runOnUiThread { androidx.core.view.ViewCompat.dispatchApplyWindowInsets(v, androidx.core.view.WindowInsetsCompat.Builder().setInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.of(0, (28 * d).toInt(), 0, 0)).setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, (48 * d).toInt())).build()) }
        run(wait); then() })
    @Before fun font() { if (org.robolectric.RuntimeEnvironment.getQualifiers().contains("w360dp")) org.robolectric.RuntimeEnvironment.setFontScale(1.3f) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun scanTight() = tight("47-s-scan", ScanPage(), 1500)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun mineTight() = tight("47-s-mine", ScanPage(mine = true), 3000)
    /** Choosing a contact by the camera has no place for the own code. */
    @Test fun scans() { Assume.assumeTrue(out != null && want("47-scan")); setup(settings = { it.copy(theme = ThemeMode.DARK) }); show(ScanPage(true)); run(1500); Assert.assertFalse(has("Мій QR-код")); shot("47-scan-send") }
    @Test fun scan() { Assume.assumeTrue(out != null && want("47-scan")); setup(settings = { it.copy(theme = ThemeMode.DARK) }); show(ScanPage()); run(1500); shot("47-scan-a"); tap("Мій QR-код", 2500); shot("47-scan-b"); tap("Сканувати", 1500); Assert.assertTrue(has("Галерея")) }
    /** With the camera allowed: the frame, the tools, a pasted address and a complaint that goes away. */
    @Test fun scanLive() { Assume.assumeTrue(out != null && want("47-live")); org.robolectric.Shadows.shadowOf(rule.activity.application).grantPermissions(android.Manifest.permission.CAMERA); setup(settings = { it.copy(theme = ThemeMode.DARK) }); show(ScanPage()); run(1500); Assert.assertTrue(has("Наведи камеру на QR-код")); shot("47-live-a")
        ua.skhovok.wallet.ui.copy(rule.activity, "hello"); tap("Вставити", 700); Assert.assertTrue(has("немає адреси гаманця")); shot("47-live-b"); run(5000); Assert.assertTrue(has("Наведи камеру на QR-код")); tap("Мій QR-код", 1500); shot("47-live-c"); tap("Сканувати", 1500)
        ua.skhovok.wallet.ui.copy(rule.activity, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045"); tap("Вставити", 200); shot("47-live-d"); run(3000); shot("47-live-e"); Assert.assertTrue(has("Копіювати адресу")); org.robolectric.Shadows.shadowOf(rule.activity.application).denyPermissions(android.Manifest.permission.CAMERA) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun liveTight() { org.robolectric.Shadows.shadowOf(rule.activity.application).grantPermissions(android.Manifest.permission.CAMERA); tight("47-s-live", ScanPage(), 1500) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s1() = tight("40-s-home", null, 7000)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s2() = tight("41-s-amount", SendPage(Net.ETHEREUM.native.id, "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045")) { tap("Далі"); for (k in "0,1") tap("$k", 200); run(500) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s3() = tight("42-s-lock", null, 500) { rule.runOnUiThread { repo.vault.lock() }; run(1500); tap("4") }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s4() = tight("43-s-swap", null, 500) { tap("Обмін", 1200); rule.onNodeWithContentDescription("Сума ETH").performTextInput("0,2"); run(6000) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s5() = tight("44-s-secret", null, 500) { run(1500); rule.onAllNodes(hasScrollAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, 700f) }; run(2500); Assert.assertTrue(has("Історія")) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s6() = tight("45-s-receive", ReceivePage(Catalog.tokens.last().id), 3000)
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s7() = tight("46-s-market", null, 500) { tap("Ринок", 6000) }

    /** Confirms a swap from its sheet with the PIN. The PIN pad must open above the sheet, or the user is stuck. */
    @Test fun swapFlow() {
        val node = System.getenv("FORK"); Assume.assumeTrue(node != null && out != null && want("50-swapflow")); val w = setup(true) { it.copy(customRpc = mapOf(Net.ETHEREUM to node!!)) }
        runBlocking { Http.rpc(listOf(node!!), "anvil_setBalance", params(w.addresses[Family.EVM]!!, "0x29a2241af62c0000")) }
        show(null); run(1000); tap("Обмін", 1200); rule.onNodeWithContentDescription("Сума ETH").performTextInput("0,2"); run(7000); tap("Переглянути обмін", 6000)
        fun top() = org.robolectric.shadows.ShadowDialog.getLatestDialog()!!
        val sheet = top(); shot("50-swapflow-a")
        rule.onNodeWithText("Утримуй", substring = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); run(1500)
        Assert.assertTrue(has("Перевір обмін")); Assert.assertTrue("the PIN pad is a newer window than the sheet", top() !== sheet && top().isShowing); shot("50-swapflow-b"); pin("482915"); run(9000); shot("50-swapflow-c")
        Assert.assertTrue(repo.store.now.walletData.activity.any { it.local && it.kind == TxKind.SWAP && it.asset.symbol == "ETH" && it.toAsset?.symbol == "USDT" && it.status != TxStatus.FAILED })
    }
    private fun wcAsk(name: String, content: @androidx.compose.runtime.Composable () -> Unit) { Assume.assumeTrue(out != null && want(name)); rule.mainClock.autoAdvance = false
        rule.setContent { ua.skhovok.wallet.ui.theme.SkhovokTheme(Palette.OAK, ThemeMode.LIGHT) { androidx.compose.runtime.CompositionLocalProvider(LocalRepo provides repo, LocalAuth provides Auth(), LocalNav provides Navigator(androidx.navigation3.runtime.NavBackStack(Main))) { content() } } }; run(5000); shot(name) }
    private val site = Peer("Uniswap", "https://app.uniswap.org", "https://coin-images.coingecko.com/coins/images/12504/large/uniswap-logo.png")
    @Test fun wcOk() { Assume.assumeTrue(want("51-wc-ok")); setup(); wcAsk("51-wc-ok") { ua.skhovok.wallet.ui.screens.ProposalSheet(Proposal(1, site, Trust.VERIFIED, listOf(Net.ETHEREUM, Net.BASE, Net.ARBITRUM), false)) } }
    @Test fun wcBad() { Assume.assumeTrue(want("52-wc-bad")); setup(); wcAsk("52-wc-bad") { ua.skhovok.wallet.ui.screens.ProposalSheet(Proposal(1, site, Trust.MISMATCH, listOf(Net.ETHEREUM), false)) } }
    @Test fun wcAdd() { Assume.assumeTrue(want("53-wc-add")); setup(); wcAsk("53-wc-add") { ua.skhovok.wallet.ui.screens.ConnectSheet {} } }
    @Test fun wcWait() { Assume.assumeTrue(want("54-wc-old")); setup(); wcAsk("54-wc-old") { ua.skhovok.wallet.ui.screens.PairingSheet(Pairing.EXPIRED) {} } }
    /** Puts active connections into the state directly: a real one needs a site (see WalletConnectTest). */
    private fun connect(vararg s: WcSession) {
        val f = WalletConnect::class.java.getDeclaredField("disk").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val disk = f.get(repo.wc) as kotlinx.coroutines.flow.MutableStateFlow<Any>
        val make = disk.value.javaClass.declaredConstructors.first { it.parameterCount == 4 && it.parameterTypes[0] == String::class.java }.apply { isAccessible = true }
        disk.value = make.newInstance("00".repeat(32), s.toList(), emptyMap<String, Any>(), emptyList<Long>())
    }
    @Test fun topUp() = page("57-topup", TopUpPage(), 3000)
    /** The rest of Mercuryo's coins; the address copied has to be of the coin's own network. */
    @Test fun topUpMore() {
        Assume.assumeTrue(out != null && want("57-more")); val w = setup(); show(TopUpPage()); run(5000); shot("57-more-a"); println("## off ${Mercuryo.off.value.buy} ${Mercuryo.off.value.sell}"); tap("Ще 16 монет", 1500); shot("57-more-b"); tap("LINK", 1500); Assert.assertTrue(has("Купити LINK")); shot("57-more-c")
        tap("Купити LINK", 1500); Assert.assertTrue(has("ERC-20")); shot("57-more-d"); tap("Зрозуміло, відкрити", 1500); Assert.assertEquals(w.address(Net.ETHEREUM), clip().primaryClip!!.getItemAt(0).text.toString())
    }
    /** A coin Mercuryo does not sell, all the way from the market to the filled exchange. */
    @Test fun buyAny() {
        Assume.assumeTrue(out != null && want("63-any")); val w = setup(rich = false); val usdc = AnyCoin.from.id; val eth = Net.BASE.native.id
        // The network honestly answers zero for this wallet, so the made-up balances have to be kept in place.
        var want = mapOf(usdc to BigInteger.ZERO, eth to BigInteger.ZERO); val keep = kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { repo.store.walletData(w.id) { d -> d.copy(balances = d.balances + want) }; try { Thread.sleep(20) } catch (e: InterruptedException) { break } } }
        show(CoinPage("aave")); await("Купити", 400); shot("63-any-a"); tap("Купити", 1000); await("USDC ≈", 400); run(1500); shot("63-any-b"); tap("Купити USDC", 2000); Assert.assertTrue(has("Купити USDC")); shot("63-any-c"); tap("Купити USDC", 1500); if (has("Поповнити без цього")) tap("Поповнити без цього", 1500); tap("Зрозуміло, відкрити", 1500); Assert.assertNotNull(opened())
        Assert.assertEquals(w.address(Net.BASE), clip().primaryClip!!.getItemAt(0).text.toString()); want = mapOf(usdc to BigInteger("30000000"), eth to BigInteger.ZERO); await("Далі"); shot("63-any-d"); tap("Далі", 2500); shot("63-any-x"); await("Обміняти на AAVE", 400); Assert.assertFalse("no fee coin to get first", has("Обміняти на ETH")); run(5000); shot("63-any-f"); tap("Обміняти на AAVE", 7000); shot("63-any-g"); Assert.assertTrue(has("Переглянути обмін")); Assert.assertTrue(repo.store.now.pinnedAssets.any { it.startsWith("BASE:") }); keep.interrupt()
        // The form outlives a screen, and the next test expects it untouched.
        openSwap(Net.ETHEREUM.native to Catalog.tokens.first { it.net == Net.ETHEREUM && it.symbol == "USDT" }); Jump.tab = null
    }
    /** Coins of other networks must not get the button. */
    @Test fun buyNever() = page("63-doge", CoinPage("dogecoin"), 12000) { Assert.assertFalse(has("Купити")) }
    @Test fun topUpDark() = page("58-topup-dark", TopUpPage(), 3000, st = { it.copy(theme = ThemeMode.DARK) }, then = { tap("USDT", 1500) })
    private fun clip() = rule.activity.getSystemService(android.content.ClipboardManager::class.java)
    private fun opened(): String? { val u = Browser.top?.let { org.robolectric.Shadows.shadowOf(it.view).lastLoadedUrl }; rule.runOnUiThread { Browser.close() }; run(1500); return u }
    /** A page folds into a strip and unfolds as the same page; the strip takes its own place and covers nothing. */
    @Test fun browser() {
        Assume.assumeTrue(out != null && want("70-web")); setup(settings = { it.copy(theme = ThemeMode.DARK) }); show(null); run(4000); tap("Поповнити", 2000); tap("Купити BTC", 2500); val v = Browser.top!!.view; Assert.assertTrue(Browser.open); Assert.assertTrue(has("exchange.mercuryo.io")); shot("70-web-open")
        rule.onNodeWithContentDescription("Ще").performClick(); run(800); shot("70-web-menu"); Assert.assertTrue(has("Відкрити в іншому браузері")); rule.onAllNodesWithText("Оновити")[0].performClick(); run(800)
        rule.onNodeWithContentDescription("Згорнути").performClick(); run(1500); Assert.assertFalse(Browser.open); strip().assertExists(); shot("70-web-strip"); rule.onNodeWithContentDescription("Назад").performClick(); run(1500); shot("70-web-home"); tap("Обмін", 1500); shot("70-web-swap")
        strip().performClick(); run(120); shot("70-web-grow"); run(100); shot("70-web-grow2"); run(1200); Assert.assertTrue(Browser.open); Assert.assertSame("the very same page", v, Browser.top!!.view); rule.activity.onBackPressedDispatcher.onBackPressed(); run(1500); Assert.assertFalse("back folds", Browser.open)
        rule.runOnUiThread { repo.vault.lock() }; run(1500); strip().assertDoesNotExist(); shot("70-web-lock"); Assert.assertSame(v, Browser.top!!.view); runBlocking { repo.vault.unlock("482915") }; for (i in 1..5) { run(110); shot("70-web-drop$i") }; run(1500)
        strip().performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(10 * density, 0f)) }; run(150); shot("70-web-held"); strip().performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(12 * density, 0f)); up() }; run(1200); Assert.assertNull("thrown into the edge", Browser.top); shot("70-web-gone")
    }
    /** Bitcoin opens at once; the address is copied, the arrival is noticed. */
    @Test fun buyBitcoin() {
        Assume.assumeTrue(out != null && want("60-buy")); val w = setup(); show(TopUpPage()); run(5000); tap("Купити BTC", 1500)
        Assert.assertEquals("https://exchange.mercuryo.io/", opened()); Assert.assertEquals(w.address(Net.BITCOIN), clip().primaryClip!!.getItemAt(0).text.toString()); Assert.assertTrue(has("Чекаю на BTC")); shot("60-buy-a"); run(4000)
        val id = Net.BITCOIN.native.id; repo.store.walletData(w.id) { it.copy(balances = it.balances + (id to (it.balances[id]!! + BigInteger("191000")))) }; run(1500); Assert.assertTrue(has("+0,00191 BTC")); shot("60-buy-b"); tap("Готово", 1500); Assert.assertTrue(has("Надіслати"))
    }
    /** Any other coin first says what to change on the site. */
    @Test fun buyTether() {
        Assume.assumeTrue(out != null && want("61-usdt")); val w = setup(); show(TopUpPage()); run(4000); tap("USDT", 1000); shot("61-usdt-a"); tap("Купити USDT", 1500); Assert.assertNull("nothing opens before the hint is read", opened()); Assert.assertTrue(has("TRC-20")); shot("61-usdt-b")
        tap("Зрозуміло, відкрити", 1500); Assert.assertNotNull(opened()); Assert.assertEquals(w.address(Net.TRON), clip().primaryClip!!.getItemAt(0).text.toString()); shot("61-usdt-c")
        clip().setPrimaryClip(android.content.ClipData.newPlainText("", "x")); tap("Копіювати адресу ще раз", 600); Assert.assertEquals(w.address(Net.TRON), clip().primaryClip!!.getItemAt(0).text.toString()); tap("Купити іншу монету", 1200); Assert.assertTrue(has("Купити BTC"))
    }
    @Test fun sellTether() {
        Assume.assumeTrue(out != null && want("62-sell")); val w = setup(); val fake = repo.store.now.walletData.balances
        // The network honestly answers zero for this wallet, so the made-up balances have to be kept in place.
        val keep = kotlin.concurrent.thread(isDaemon = true) { while (!Thread.interrupted()) { repo.store.walletData(w.id) { d -> d.copy(balances = fake) }; try { Thread.sleep(20) } catch (e: InterruptedException) { break } } }
        show(TopUpPage()); run(1500); tap("Продати", 800); shot("62-sell-a"); tap("USDT", 600); if (!has("Продати USDT")) { shot("62-sell-x"); tap("USDT", 600) }; await("Продати USDT"); tap("Продати USDT", 1500); Assert.assertTrue(has("TRC-20")); shot("62-sell-b"); val real = fake + (AppState.USDT_TRON to BigInteger.ZERO); keep.interrupt(); keep.join(); repo.store.walletData(w.id) { it.copy(balances = real) }; run(300)
        tap("Зрозуміло, відкрити", 1500); Assert.assertNotNull(opened()); Assert.assertTrue("the coin that was tapped stays, whatever the balance does meanwhile", has("Надіслати USDT")); shot("62-sell-c"); repo.store.walletData(w.id) { it.copy(balances = fake) }; run(200)
        tap("Надіслати USDT", 2500); Assert.assertTrue(has("Кому")); shot("62-sell-d")
    }
    @Test fun sites() = page("55-sites", SitesPage, 1500)
    @Test fun sitesLive() {
        Assume.assumeTrue(out != null && want("56-sites-live")); val w = setup(); val t = System.currentTimeMillis() / 1000
        connect(WcSession("aa", "00".repeat(32), "", site, w.id, listOf(1, 8453, 42161), t + 600_000, t - 7200, Trust.VERIFIED), WcSession("bb", "00".repeat(32), "", Peer("Невідомий сайт із довгою назвою", "https://swap.example.org", ""), w.id, listOf(1), t + 600_000, t - 200_000))
        show(SitesPage); run(3000); shot("56-sites-live-a"); Assert.assertTrue(has("app.uniswap.org"))
        rule.onAllNodesWithContentDescription("Відключити", substring = true)[0].performClick(); run(1500); shot("56-sites-live-b")
        Assert.assertEquals(listOf("bb"), repo.wc.sessions.value.map { it.topic })
    }

    // ---- breaks, updates, receipts
    private fun office(r: Release? = null, offered: Int = 99) = repo.store.update { it.copy(link = Link(r, offered = offered)) }
    private fun news(name: String, r: Route?, wait: Int, set: () -> Unit, st: (Settings) -> Settings = { it.copy(theme = ThemeMode.DARK) }, then: () -> Unit = {}) { Assume.assumeTrue(out != null && want(name)); setup(settings = st); set(); show(r); run(wait); then(); shot(name) }
    private val rel = Release(99, "1.8.1", "Квитанції стали чіткішими, виправлено дрібниці.", "x", 8_600_000, 1, mapOf("uk" to listOf("Нові налаштування плитками", "Подяка з повзунком", "Опис оновлення твоєю мовою"), "ru" to listOf("Новые настройки")))
    @Test fun updateCard() = news("75-update", null, 6000, { office(r = rel) }) { Assert.assertFalse(has("Що нового")); told(); Assert.assertTrue(has("Що нового") && has("Подяка з повзунком")); Assert.assertEquals(listOf("Новые настройки"), rel.lines("ru")); Assert.assertEquals(listOf("Квитанції стали чіткішими, виправлено дрібниці"), rel.copy(news = emptyMap()).lines("ru")) }
    @Test fun updateSheet() = news("76-update-sheet", null, 4000, { office(r = rel, offered = 0) }) { Assert.assertTrue(has("Пізніше")) }
    @Test fun aboutNew() = news("77-about", AboutPage, 2500, { office(r = rel) })
    @Test fun notices() = news("78-notices", NoticesPage, 2500, {})
    private fun ring() = org.robolectric.Shadows.shadowOf(rule.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    @Test fun noticesLive() = news("78-live", NoticesPage, 2500, { ring() }, { it.copy(theme = ThemeMode.DARK, live = true) }) { Assert.assertTrue(has("Одразу") && has("присипляє")) }
    @Test fun liveAsk() = news("78-ask", null, 5000, { ring(); repo.store.update { it.copy(asked = true) } }) { Assert.assertTrue(has("Казати про гроші одразу?")); shot("78-ask-open")
        rule.onNodeWithText("Не треба").performClick(); run(1500); Assert.assertTrue(repo.store.now.liveAsked && !repo.store.now.settings.live); Assert.assertFalse("asked only once", has("Казати про гроші одразу?")) }
    @Test fun liveYes() = news("78-yes", null, 5000, { ring(); repo.store.update { it.copy(asked = true) } }) { rule.onNodeWithText("Так, стежити").performClick(); run(1500); Assert.assertTrue(repo.store.now.liveAsked && repo.store.now.settings.live) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun liveAskTight() = news("78-s-ask", null, 5000, { ring(); repo.store.update { it.copy(asked = true) } }, { it.copy(theme = ThemeMode.DARK, tongue = Lang.DE) })
    @Test fun txDone() = news("80-tx", TxPage("TRON:c76356c959abebf27e128766349ce62849d8396e7f8b5e296c4d797f155b6be3:${AppState.USDT_TRON}:RECEIVE"), 2500, {}) { Assert.assertTrue(has("Квитанція")); Assert.assertFalse(has("оглядач")) }
    @Test fun receiptIn() = news("81-receipt", ReceiptPage("TRON:c76356c959abebf27e128766349ce62849d8396e7f8b5e296c4d797f155b6be3:${AppState.USDT_TRON}:RECEIVE"), 9000, {})
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun s9() = tight("48-s-receipt", ReceiptPage("TRON:c76356c959abebf27e128766349ce62849d8396e7f8b5e296c4d797f155b6be3:${AppState.USDT_TRON}:RECEIVE"), 7000) { office(r = rel) }
    /** The picture itself, for every kind of operation. */
    @Test fun slips() {
        Assume.assumeTrue(out != null && want("82-slip")); val w = setup(); val eth = Net.ETHEREUM.native; var pen: androidx.compose.ui.text.TextMeasurer? = null; var type: androidx.compose.material3.Typography? = null; rule.mainClock.autoAdvance = false
        rule.setContent { ua.skhovok.wallet.ui.theme.SkhovokTheme(Palette.OAK, ThemeMode.LIGHT) { pen = androidx.compose.ui.text.rememberTextMeasurer(); type = androidx.compose.material3.MaterialTheme.typography } }; run(500); out!!.mkdirs()
        val base = repo.store.now.walletData.activity; val more = listOf(base[0].copy(status = TxStatus.FAILED), base[0].copy(status = TxStatus.OK, amount = eth.raw("123456.789012".toBigDecimal())))
        (base + more).forEachIndexed { i, t -> val s = repo.store.now.let { st -> st.copy(data = mapOf(w.id to st.walletData.copy(activity = listOf(t)))) }; val slip = ua.skhovok.wallet.ui.screens.slipOf(s, t, if (t.toAsset == null) 412.5 else null)
            Assert.assertTrue(slip.lines.any { it.second == t.hash }); Assert.assertFalse("names of contacts stay private", slip.lines.any { it.second.contains("Оля") || it.second.contains("Андрій") })
            val b = runBlocking { ua.skhovok.wallet.ui.screens.slipPicture(rule.activity, pen!!, type!!, slip) }; File(out, "82-slip-$i.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
    /** NFTs on the market: the list, a collection, and buying one without leaving the app. SHOP is the site's own code with the real OpenSea, FORK a copy of the network. */
    private fun pics(name: String, st: (Settings) -> Settings = { it.copy(currency = "USD") }): Wallet { val shop = System.getenv("SHOP"); val node = System.getenv("FORK"); Assume.assumeTrue(shop != null && out != null && want(name)); var w = setup(settings = { st(it).copy(customRpc = if (node != null) mapOf(Net.ETHEREUM to node) else emptyMap()) }); /* The phrase from the books is on OpenSea's black list. */ if (node != null) w = runBlocking { val had = repo.store.now.walletData; repo.addMnemonic("Основний", ua.skhovok.wallet.core.Mnemonic.generate(), true).also { x -> repo.store.walletData(x.id) { had } } }; repo.pictures.base = shop!!
        // The bench does not draw the frames of a picture's fading in.
        coil3.SingletonImageLoader.setUnsafe(coil3.ImageLoader.Builder(rule.activity).components { add(coil3.network.okhttp.OkHttpNetworkFetcherFactory({ Http.client })) }.build())
        if (node != null) runBlocking { val me = w.addresses[Family.EVM]!!; ua.skhovok.wallet.data.Http.rpc(listOf(node), "anvil_setBalance", params(me, Net.ETHEREUM.native.raw("0.482".toBigDecimal()).toQuantity())); ua.skhovok.wallet.data.Http.rpc(listOf(node), "anvil_setCode", params(me, "0x")); ua.skhovok.wallet.data.Http.rpc(listOf(node), "anvil_setStorageAt", params("0xdAC17F958D2ee523a2206206994597C13D831ec7", keccak256(Abi.word(me) + Abi.word(BigInteger.TWO)).hex(true), Abi.word(BigInteger.valueOf(35_000_000)).hex(true))); val b = repo.balances(w, Net.ETHEREUM); repo.store.walletData(w.id) { it.copy(balances = it.balances + b) } }; return w }
    @Test fun nftFlow() { val w = pics("90-nft") { it.copy(currency = "USD", theme = ThemeMode.DARK, palette = Palette.SEA) }; show(null); run(3000); tap("Ринок", 2500); tap("NFT", 14000); shot("90-nft-a"); tap("Дешевші", 6000); shot("90-nft-low"); tap("Популярні", 800)
        rule.onNode(hasSetTextAction()).performTextInput("azuki"); run(9000); shot("90-nft-find"); Assert.assertTrue(has("Автори")); Assert.assertTrue("found outside the first page", has("Azuki Elementals")); tap("Azuki Elementals", 12000); Assert.assertTrue(has("Найнижча ціна")); shot("90-nft-set"); rule.onNodeWithContentDescription("Назад").performClick(); run(1500)
        val k = repo.pictures.list.value!!.filter { it.net == Net.ETHEREUM && it.usd > 2 }.minBy { it.usd }; rule.onNode(hasSetTextAction()).performTextReplacement(k.name); run(9000); shot("90-nft-find2")
        rule.onAllNodes(hasText("$", substring = true) and hasClickAction() and !hasText("від", substring = true))[0].performClick(); run(9000); Assert.assertTrue(has("Автор")); Assert.assertTrue(has(k.name)); shot("90-nft-look"); val sheet = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        rule.onNode(SemanticsMatcher("opens full screen") { val o = androidx.compose.ui.semantics.SemanticsActions.OnClick; o in it.config && it.config[o].label == "Відкрити на весь екран" }).performClick(); run(9000); Assert.assertTrue("the picture has a window of its own", org.robolectric.shadows.ShadowDialog.getLatestDialog() !== sheet); shot("90-nft-full"); rule.onNodeWithContentDescription("Закрити").performClick(); run(1500)
        rule.onAllNodes(hasText("Купити") and hasClickAction()).onLast().performClick(); run(2000); Assert.assertTrue(has("Купити NFT")); await("Комісія мережі", 200); run(1500); org.robolectric.shadows.ShadowDialog.getShownDialogs().last { it.isShowing }.show(); shot("90-nft-buy"); if (System.getenv("FORK") == null) return
        rule.onNodeWithText("Утримуй", substring = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); run(1500); for (k in "482915") { (rule.onAllNodes(hasText("$k") and hasClickAction()).onLast()).performClick(); run(200) }; run(1500); var n = 0; while (repo.store.now.data[w.id]!!.activity.none { it.kind == TxKind.BUY } && n++ < 80) run(500); run(4000); shot("90-nft-done")
        Assert.assertTrue(repo.store.now.data[w.id]!!.activity.any { it.kind == TxKind.BUY }); Assert.assertTrue(has("Куплено NFT")) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun nftSmall() { pics("91-s-nft"); show(null); run(2500); tap("Ринок", 2500); tap("NFT", 9000); shot("91-s-nft-a"); rule.onAllNodes(hasText("$", substring = true) and hasClickAction())[0].performClick(); run(7000); shot("91-s-nft-look") }
    @Test @Config(qualifiers = "w360dp-h1100dp-xhdpi") fun langNft() { pics("67-nft"); show(null); run(2500); tap("Ринок", 2500); tap("NFT", 5000); val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }
        for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(300); shot("67-nft-${l.tag}"); cut().distinct().forEach { println("## cut nft ${l.tag} $it") } } }
    /** Pictures of one's own. SITE is the site's own code with its memory here. */
    private fun art(name: String, dark: Boolean = true): Wallet { val site = System.getenv("SITE"); Assume.assumeTrue(site != null); val shop = System.getenv("SHOP"); Assume.assumeTrue(shop == site); return pics(name) { it.copy(currency = "USD", theme = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, palette = if (dark) Palette.SEA else Palette.OAK) } }
    private fun bring(n: Int, title: String, who: String, cents: Long, yes: Boolean = true): String = runBlocking { val b = ua.skhovok.wallet.data.Atelier.shrink(File("/tmp/own/p$n.jpg").readBytes())!!; Assert.assertTrue(b.size <= ua.skhovok.wallet.data.Atelier.MOST); val id = ua.skhovok.wallet.data.Atelier.send(repo, File(rule.activity.filesDir, "own"), b, title, who, cents); if (yes) { Http.text("${System.getenv("SITE")}/yes/$id"); ua.skhovok.wallet.data.Atelier.refresh(repo) }; id }
    @Test fun studioFlow() { val w = art("93-own"); show(null); run(2500); tap("Ринок", 2500); tap("NFT", 14000); Assert.assertTrue(has("Виклади свою картинку")); shot("93-own-door"); tap("Виклади свою картинку", 2500); Assert.assertTrue(has("Вибрати картинку")); shot("93-own-new"); rule.onNodeWithContentDescription("Назад").performClick(); run(1500)
        val a = bring(1, "Захід у горах", "Марта", 350); bring(2, "Бульбашки", "Марта", 120, false); run(1500); Assert.assertTrue(has("Мої картинки")); tap("Мої картинки", 4000); Assert.assertTrue(has("Схвалено, можна виставляти")); Assert.assertTrue(has("На перевірці")); shot("93-own-list"); tap("Захід у горах", 2500); shot("93-own-ok"); tap("Виставити на продаж", 1500); await("Комісія мережі", 200); run(1500); shot("93-own-fee"); if (System.getenv("FORK") == null) return
        rule.onAllNodes(hasText("Ethereum") and hasClickAction()).onLast().performClick(); run(1000); await("Комісія мережі", 200); run(2500)
        rule.onNodeWithText("Утримуй", substring = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); run(1500); for (k in "482915") { (rule.onAllNodes(hasText("$k") and hasClickAction()).onLast()).performClick(); run(200) }; run(1200); shot("93-own-step"); var n = 0; while (ua.skhovok.wallet.data.Atelier.piece(repo.store.now, a)!!.state != "live" && n++ < 120) run(500); run(2500); shot("93-own-live"); Assert.assertEquals("live", ua.skhovok.wallet.data.Atelier.piece(repo.store.now, a)!!.state)
        rule.onNodeWithContentDescription("Назад").performClick(); run(1000); runBlocking { repo.pictures.fresh(); repo.pictures.update() }; run(6000); Assert.assertTrue(has("Від людей зі Сховком")); shot("93-own-market"); tap("Захід у горах", 5000); Assert.assertTrue(has("Це твоя картинка.")); shot("93-own-mine"); Assert.assertTrue(repo.store.now.data[w.id]!!.activity.any { it.kind == TxKind.MINT }) }
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun studioSmall() { art("94-s-own", false); show(NewPicturePage); run(2500); shot("94-s-own-new"); down("Викладай лише те"); shot("94-s-own-rules") }
    @Test @Config(qualifiers = "w360dp-h1500dp-xhdpi") fun langStudio() { art("68-own", false); bring(3, "Вишня", "Олесь", 900); show(StudioPage); run(3000); tap("Вишня", 1500); tap("Виставити на продаж", 9000); val set = System.getenv("LANGS")?.split(",") ?: Lang.all.map { it.tag }
        for (l in Lang.all.filter { it.tag in set }) { repo.store.settings { it.copy(tongue = l) }; run(300); shot("68-own-${l.tag}"); cut().distinct().forEach { println("## cut own ${l.tag} $it") } } }
    @Test fun marketShut() { Assume.assumeTrue(out != null && want("92-shut")); setup(); repo.store.update { it.copy(voice = it.voice.copy(off = listOf("market"), offText = "Ринок відпочиває до вечора.")) }; show(null); run(2500); tap("Ринок", 2500); Assert.assertTrue(has("Ринок відпочиває до вечора.")); shot("92-shut-a") }
}
