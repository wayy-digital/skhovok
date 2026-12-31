package ua.skhovok.wallet

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.core.*
import java.math.BigInteger

/** Litecoin, Dogecoin and TON. The addresses come from Trust Wallet's own library, the signatures from bitcoinjs-lib and @ton/core. */
class NetsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/nets.json")!!.readText())
    private fun s(a: String, b: String) = v.jsonObject[a]!!.jsonObject[b]!!.jsonPrimitive.content
    private val abandon = Mnemonic.split("abandon ".repeat(11) + "about"); private val keys = KeySet.fromMnemonic(abandon)

    @Test fun `the same phrase gives the same addresses as in Trust Wallet`() {
        val a = keys.addresses(); assertEquals("ltc1qjmxnz78nmc8nq77wuxh25n2es7rzm5c2rkk4wh", a[Family.LTC]); assertEquals("DBus3bamQjgJULBJtYXpEzDWQRwF5iwxgC", a[Family.DOGE]); assertEquals("UQAzWZa6nM5mJev91wGc7VCSfBoIsYRqKJpV78N8Add9-RKY", a[Family.TON])
        val b = KeySet.fromMnemonic(Mnemonic.split("legal winner thank year wave sausage worth useful legal winner thank yellow")).addresses()
        assertEquals("ltc1qg0457yp54vvw74mdkrqhkvp2fyu387x2c8zs43", b[Family.LTC]); assertEquals("DMM78DyiwEPzWmykiQQUFcPcUv13YPe2ZK", b[Family.DOGE]); assertEquals("UQAT3OD7z1oIW9VfKvYxjBe5FHytgET5pnlf88Ed-bCnVflu", b[Family.TON])
        for (x in listOf(a, b)) { assertEquals(Family.entries.toSet(), x.keys); x.forEach { (f, t) -> assertEquals(t, Addresses.normalize(f, t)); assertEquals(f, Addresses.detect(t)); Family.entries.filter { it != f }.forEach { g -> assertNull("$t is not $g", Addresses.normalize(g, t)) } } }
    }

    @Test fun `keys come in from other wallets`() {
        val a = keys.addresses(); assertEquals(a[Family.LTC], KeySet.fromPrivateKey(Family.LTC, s("ltc", "wif")).addresses()[Family.LTC]); assertEquals(a[Family.DOGE], KeySet.fromPrivateKey(Family.DOGE, s("doge", "wif")).addresses()[Family.DOGE])
        assertEquals(a[Family.TON], KeySet.fromPrivateKey(Family.TON, keys.key(Family.TON).hex()).addresses()[Family.TON])
        assertTrue(runCatching { KeySet.fromPrivateKey(Family.BTC, s("ltc", "wif")) }.isFailure); assertTrue(runCatching { KeySet.fromPrivateKey(Family.DOGE, s("ltc", "wif")) }.isFailure)
    }

    @Test fun `every spelling of an address is known and foreign ones are not`() {
        for (k in listOf("m", "old", "tap", "from")) assertNotNull(k, Addresses.normalize(Family.LTC, s("ltc", k))); assertNotNull(Addresses.normalize(Family.LTC, s("ltc", "from").uppercase())); assertNotNull(Addresses.normalize(Family.DOGE, s("doge", "p2sh")))
        // This one is written the same way in Bitcoin and in old Litecoin.
        assertNull(Addresses.normalize(Family.LTC, "3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy")); assertEquals(Family.BTC, Addresses.detect("3J98t1WpEZ73CNmQviecrnyiWrnqRhWNLy"))
        val uq = s("ton", "uq"); for (k in listOf("eq", "uq", "std", "raw")) assertEquals(k, uq, Addresses.normalize(Family.TON, s("ton", k))); assertNull(Addresses.normalize(Family.TON, s("ton", "test")))
        for (i in uq.indices) { val x = uq.toCharArray().also { it[i] = if (it[i] == 'B') 'C' else 'B' }.concatToString(); assertNull(x, Addresses.normalize(Family.TON, x)) }
        val l = s("ltc", "from"); assertNull(Addresses.normalize(Family.LTC, l.dropLast(1) + "q")); assertNull(Addresses.normalize(Family.LTC, l.dropLast(1)))
        // Extension blocks and versions yet to come are not supported.
        assertNull(Addresses.normalize(Family.LTC, "ltcmweb1qqwzfxyn4rfjzz8vj4qv8yq2pqwsk0t4r0ckx8m3syz3t8dpmyw0t2qm2p6kzv2aw84hfsdjc"))
    }

    @Test fun `Litecoin and Dogecoin signatures match bitcoinjs-lib`() {
        fun coins(v: Long) = listOf(Utxo("aa".repeat(31) + "01", 0, v, true), Utxo("bb".repeat(31) + "02", 1, v, true))
        val l = Btc.sign(BtcPlan(coins(500_000), 700_000, 5_000, 295_000), s("ltc", "to"), s("ltc", "from"), keys.key(Family.LTC), Btc.Kind.LTC); assertEquals(s("ltc", "hex"), fr.acinq.bitcoin.Transaction.write(l).hex()); assertEquals(s("ltc", "id"), l.txid.toString())
        val d = Btc.sign(BtcPlan(coins(500_000_000), 700_000_000, 5_000_000, 295_000_000), s("doge", "to"), s("doge", "from"), keys.key(Family.DOGE), Btc.Kind.DOGE); assertEquals(s("doge", "hex"), fr.acinq.bitcoin.Transaction.write(d).hex()); assertEquals(s("doge", "id"), d.txid.toString())
    }

    @Test fun `the fee covers the real size and crumbs are not left behind`() {
        for (k in listOf(Btc.Kind.LTC to Family.LTC, Btc.Kind.DOGE to Family.DOGE)) { val name = k.second.name.lowercase(); val coins = List(3) { Utxo("0$it".repeat(32), it.toLong(), 400_000_000, true) }; val rate = if (k.first == Btc.Kind.DOGE) 1000.0 else 2.0
            for ((sum, all) in listOf(500_000_000L to false, 0L to true)) { val p = Btc.plan(coins, s(name, "to"), s(name, "from"), sum, rate, all, k.first); val t = Btc.sign(p, s(name, "to"), s(name, "from"), keys.key(k.second), k.first); val size = t.weight() / 4.0
                assertTrue("${p.fee} for $size", p.fee >= size * rate && p.fee <= (size + 12) * rate); assertEquals(p.inputs.sumOf { it.value }, p.amount + p.fee + p.change) }
            val tight = Btc.plan(coins.take(1), s(name, "to"), s(name, "from"), 400_000_000 - (if (k.first == Btc.Kind.DOGE) 900_000L else 3_000L), rate, false, k.first); assertEquals(0L, tight.change)
            assertTrue(runCatching { Btc.plan(coins, s(name, "to"), s(name, "from"), k.first.dust, rate, false, k.first) }.isFailure) }
    }

    @Test fun `TON messages match the official library`() {
        val seed = keys.key(Family.TON); val to = TonAddress.parse("UQAT3OD7z1oIW9VfKvYxjBe5FHytgET5pnlf88Ed-bCnVflu")!!; val pot = TonAddress.parse("EQBFItk-aXyl6C4lzES_XcYLHOdgeQUL_6M7WVZXPD3ZjQha")!!; val me = TonAddress.parse(s("ton", "uq"))!!; val until = 1_800_000_000L; fun n(x: Long) = BigInteger.valueOf(x)
        fun same(k: String, x: Ton.Signed) { val w = v.jsonObject["ton"]!!.jsonObject[k]!!.jsonObject; assertEquals(k, w["hash"]!!.jsonPrimitive.content, x.hash); assertEquals(k, w["root"]!!.jsonPrimitive.content, Cell.read(x.boc).hash.hex()) }
        same("plain", Ton.sign(Ton.Order(to, n(1_234_567_890), null, true), seed, 7, until, false)); same("first", Ton.sign(Ton.Order(to, n(5), Ton.comment("Memo 42"), false), seed, 0, until, true))
        same("all", Ton.sign(Ton.Order(to, n(0), null, true, true), seed, 9, until, false)); same("long", Ton.sign(Ton.Order(to, n(1), Ton.comment("Привіт ".repeat(30)), true), seed, 1, until, false))
        same("jetton", Ton.sign(Ton.Order(pot, n(50_000_000), Ton.jetton(to, me, n(2_500_000), "Дякую"), true), seed, 12, until, false))
        for (cut in listOf(0, 5, 11, 40)) assertTrue(runCatching { Cell.read(Ton.sign(Ton.Order(to, n(1), null, true), seed, 1, until, false).boc.copyOf(cut)) }.isFailure)
    }

    @Test fun `wallets made before get the new addresses and an old backup adds no twins`() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("nets").toFile(); val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default); fun f(n: String) = java.io.File(dir, n)
        val r = ua.skhovok.wallet.data.Repo(f("l"), ua.skhovok.wallet.data.Store(f("s"), scope), ua.skhovok.wallet.data.Vault(f("v"), MemoryKeys()), scope, f("w"), MemoryKeys()); r.vault.create("482915"); val w = r.addMnemonic("t", abandon, true); val full = w.addresses; assertEquals(7, full.size)
        val old = full - setOf(Family.LTC, Family.DOGE, Family.TON); r.editWallet(w.id) { it.copy(addresses = old) }; val key = r.addKey("k", Family.EVM, "11".repeat(32)); r.addWatch("eye", Family.BTC, full.getValue(Family.BTC))
        assertEquals(1, r.widen()); assertEquals(full, r.store.now.wallets.first { it.id == w.id }.addresses); assertEquals(0, r.widen()); assertEquals(1, r.store.now.wallets.first { it.id == key.id }.addresses.size)
        assertEquals(0, r.restore(ua.skhovok.wallet.data.Backup.Content(listOf(ua.skhovok.wallet.data.Backup.Item(w.copy(addresses = old), ua.skhovok.wallet.data.Secret(words = abandon)))))); assertEquals(3, r.store.now.wallets.size)
        // A phrase that does not match the addresses already shown changes nothing.
        r.editWallet(w.id) { it.copy(addresses = mapOf(Family.EVM to "0x1111111111111111111111111111111111111111")) }; assertEquals(0, r.widen()); scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
    }

    @Test fun `one code carries all seven addresses and old codes still open`() {
        val a = keys.addresses(); val look = ua.skhovok.wallet.data.CardLook("Марта"); val t = ua.skhovok.wallet.data.CardCode.link(look, a); val c = ua.skhovok.wallet.data.CardCode.open(t)!!; assertEquals(a.values.toSet(), c.all.toSet()); assertEquals(look, c.look); assertTrue("${t.length}", t.length < 420)
        val four = a.filterKeys { it in listOf(Family.BTC, Family.EVM, Family.SOL, Family.TRON) }; assertEquals(4, ua.skhovok.wallet.data.CardCode.open(ua.skhovok.wallet.data.CardCode.link(look, four))!!.all.size); println("## link " + t)
    }

    @Test fun `payment links are read`() {
        val uq = s("ton", "uq"); val p = PaymentLink.parse("ton://transfer/${s("ton", "eq")}?amount=1500000000&text=Order%20%E2%84%96%207")!!; assertEquals(Family.TON, p.family); assertEquals("1.5", p.amount); assertEquals("Order № 7", p.memo); assertEquals(uq, Addresses.normalize(Family.TON, p.address))
        assertNull(PaymentLink.parse("ton://transfer/$uq?jetton=$uq&amount=5&text=x")!!.amount); assertNull(PaymentLink.parse("ton://transfer/nope")); assertEquals("0.5", PaymentLink.parse("litecoin:${s("ltc", "to")}?amount=0.5")!!.amount); assertEquals(Family.DOGE, PaymentLink.parse("dogecoin:${s("doge", "to")}")!!.family); assertEquals(Family.TON, PaymentLink.parse(uq)!!.family)
    }
}
