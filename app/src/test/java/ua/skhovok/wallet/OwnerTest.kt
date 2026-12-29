package ua.skhovok.wallet

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import ua.skhovok.wallet.core.*
import ua.skhovok.wallet.data.*
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** The app and the control website together. The second part needs CTL=<address and set-up token of /tmp/ctl.mjs, split by a space>. */
class OwnerTest {
    private fun repo(): Repo { val d = Files.createTempDirectory("own").toFile(); val k = MemoryKeys(); val s = CoroutineScope(SupervisorJob()); return Repo(File(d, "l"), Store(File(d, "s"), s), Vault(File(d, "v"), k), s, File(d, "w"), k) }

    @Test fun `words that lead somewhere are not shown`() {
        for (t in listOf("Зайди на https://evil.com", "evil.com", "www.evil", "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G")) { assertNull(t, Owner.safe(Notice("1", text = t))); assertNull(Owner.safe(Notice("1", title = "а", en = Notice.Said("b", t)))); assertEquals("", Owner.safe(t)) }
        assertNotNull(Owner.safe(Notice("1", title = "Обережно, шахраї!", text = "Ми ніколи не просимо фразу. Обмін повернеться о 18:30, версія 1.24.0 вже готова."))) }
    @Test fun `each reads his own language`() { val n = Notice("1", title = "Увага", text = "Текст", en = Notice.Said("Mind", "Text")); assertEquals("Увага", n.said(Lang.UK).title); assertEquals("Увага", n.said(Lang.RU).title); assertEquals("Mind", n.said(Lang.PL).title); assertEquals("Увага", n.copy(en = null).said(Lang.PL).title) }
    @Test fun `a question that leads somewhere or makes no sense is not shown`() { val p = Poll("1", q = "Що далі?", options = listOf("Одне", "Друге"), until = 9); assertNotNull(Owner.safe(p)); assertNull(Owner.safe(p.copy(options = listOf("Одне")))); assertNull(Owner.safe(p.copy(options = listOf("Одне", "evil.com")))); assertNull(Owner.safe(p.copy(q = "Зайди на evil.com"))); assertNull(Owner.safe(p.copy(en = Poll.Said("Go", listOf("a", "https://x.y"))))); assertNull(Owner.safe(p.copy(options = listOf("", "Друге"))))
        val e = p.copy(en = Poll.Said("What next?", listOf("One", "Two"))); assertEquals("One", e.said(Lang.PL).options[0]); assertEquals("Одне", e.said(Lang.RU).options[0]); assertEquals("a short translation is not used", "Одне", p.copy(en = Poll.Said("What?", listOf("One"))).said(Lang.PL).options[0]); assertTrue(p.live(8)); assertFalse(p.live(9)) }
    @Test fun `a phrase or a key never leaves in a letter`() { val m = Mnemonic.generate(); assertTrue(Owner.secret(m.joinToString(" "))); assertTrue(Owner.secret("моя фраза: " + m.mapIndexed { i, w -> "${i + 1}. ${w.uppercase()}" }.joinToString("\n"))); assertTrue(Owner.secret("0x" + "ab12".repeat(16))); assertTrue(Owner.secret("L1aW4aubDFB7yfras2S1mN3bqg9nwySY8nkoLmJebSLD5BWv3ENZ"))
        for (t in listOf("Чому обмін такий довгий?", "I can not find my balance, please add more color to the page", "0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM", "")) assertFalse(t, Owner.secret(t)) }
    @Test fun `a fall says where and not what`() { val f = Crash.fall(IllegalStateException("legal winner thank year 0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", RuntimeException("секрет"))); val t = json.encodeToString(f); assertEquals("java.lang.IllegalStateException", f.kind); assertTrue(t.contains("via java.lang.RuntimeException")); assertTrue(t, f.at.any { it.startsWith("ua.skhovok.wallet.OwnerTest.") }); for (x in listOf("winner", "секрет", "d8dA")) assertFalse(t.contains(x)); assertTrue(f.at.size <= 24) }
    @Test fun `an old version can still write to the author`() { val old = AppState(voice = Voice(min = Least(9999, "9"))); assertNull(old.closed(Part.TALK)); assertNotNull(old.closed(Part.SWAP)); assertNotNull(AppState(voice = Voice(barred = Barred(listOf("talk")))).closed(Part.TALK)) }
    @Test fun `closing and opening`() { val s = AppState(); assertTrue(Part.entries.all { s.closed(it) == null }); val v = s.copy(voice = Voice(off = listOf("swap", "send"), offText = "Лагодимо")); assertEquals("Лагодимо", v.closed(Part.SWAP)); assertNull(v.closed(Part.BUY))
        val old = s.copy(voice = Voice(min = Least(BuildConfig.VERSION_CODE + 1, "9.9"))); assertTrue(old.stale); assertTrue(Part.entries.all { it == Part.TALK || old.closed(it) != null }); assertFalse(s.copy(voice = Voice(min = Least(BuildConfig.VERSION_CODE, "1"))).stale)
        assertNull("sending is no part that can be named", Part.entries.firstOrNull { it.key in listOf("send", "receive", "phrase", "withdraw") }) }

    @Test fun `the site and the phone understand each other`() { runBlocking {
        val ctl = System.getenv("CTL"); Assume.assumeTrue(ctl != null); val (base, token) = ctl!!.split(' '); var jar = ""
        fun post(b: String): JsonElement { val q = okhttp3.Request.Builder().url("$base/api/admin").header("Origin", base).header("Content-Type", "application/json").header("Cookie", jar).post(b.toByteArray().let { okhttp3.RequestBody.create(null, it) }).build()
            Http.client.newCall(q).execute().use { r -> val t = r.body.string(); r.header("Set-Cookie")?.let { jar = it.substringBefore(';') }; assertTrue("$b: $t", r.code == 200); return Json.parseToJsonElement(t) } }
        post("""{"do":"setup","token":"$token","password":"довгий пароль 1"}""")
        val r = repo(); r.vault.create("482915"); val w = r.addMnemonic("Мій", Mnemonic.generate(), true); r.feed.base = base; r.feed.pull(); assertNull(r.store.now.voice.notice)
        // A warning and a pause.
        post("""{"do":"notice","level":"danger","title":"Увага","text":"Шахраї просять фразу","hours":24,"push":true}"""); post("""{"do":"off","off":["swap"],"text":"Лагодимо обмін"}"""); r.feed.pull(); assertEquals("Увага", r.store.now.voice.notice!!.title); assertTrue(r.store.now.voice.notice!!.push); assertEquals("Лагодимо обмін", r.store.now.closed(Part.SWAP)); assertNull(r.store.now.closed(Part.BUY))
        post("""{"do":"min","on":true,"text":""}"""); r.feed.pull(); assertEquals(34 > BuildConfig.VERSION_CODE, r.store.now.stale); post("""{"do":"min"}"""); post("""{"do":"off","off":[]}"""); post("""{"do":"hush"}"""); r.feed.pull(); assertNull(r.store.now.voice.notice); assertTrue(Part.entries.all { r.store.now.closed(it) == null })
        // Only this phone is limited, by the code it shows.
        val code = Owner.pretty(Owner.number(Owner.key(r.store))); println("## code $code"); val other = repo(); other.feed.base = base; Owner.key(other.store); post("""{"do":"person","on":true,"num":"$code","block":["reward","buy"],"text":"Забагато заявок"}"""); r.feed.pull(); other.feed.pull(); assertEquals("Забагато заявок", r.store.now.closed(Part.BUY)); assertNull(other.store.now.closed(Part.BUY))
        val coin = Catalog.tokens.first { it.net == Net.SOLANA && it.symbol == "USDC" }; val to = w.address(Net.SOLANA)!!; assertEquals("barred", assertThrows(Owner.Refused::class.java) { runBlocking { Owner.reward(r, "Допоміг", coin, to) } }.why); post("""{"do":"person","num":"$code"}"""); r.feed.pull(); assertNull(r.store.now.closed(Part.BUY))
        // A reward, from the request to the money.
        assertEquals("new", Owner.reward(r, "Переклав \"сайт\"\nпольською", coin, to).state); assertEquals("open", assertThrows(Owner.Refused::class.java) { runBlocking { Owner.reward(r, "ще", coin, to) } }.why); assertTrue(Owner.reward(r).told)
        val x = post("""{"do":"cap","limit":100}""")["rewards"]["list"][0]; assertEquals(code.replace("-", ""), x["num"].str); assertEquals(to, x["to"].str); post("""{"do":"reward","id":"${x["id"].str}","to":"ok","sum":7.5,"reply":"Дякую"}"""); val ok = Owner.reward(r); assertEquals("ok", ok.state); assertEquals(7.5, ok.sum, 0.0); assertEquals("Дякую", ok.reply); assertFalse("still to be announced", ok.told); assertFalse(ok.again(System.currentTimeMillis())); post("""{"do":"reward","id":"${x["id"].str}","to":"paid"}"""); assertEquals("paid", Owner.reward(r).state)
        // A question, a letter and a fall.
        post("""{"do":"poll","q":"Що далі?","options":["Одне","Друге"],"days":7,"en":null}"""); r.feed.pull(); val p = r.store.now.voice.poll!!; Owner.vote(r, p, 1); assertEquals(Vote(p.id, 1, listOf(0, 1), told = true), r.store.now.voice.vote); val later = System.currentTimeMillis() + 3600_000; post("""{"do":"notice","level":"info","title":"Потім","text":"Текст","hours":24,"from":$later}"""); r.feed.pull(); assertNull("not yet", r.store.now.voice.notice)
        post("""{"do":"pollend"}"""); r.feed.pull(); assertNull(r.store.now.voice.poll); assertEquals("over", assertThrows(Owner.Refused::class.java) { runBlocking { Owner.vote(r, p, 0) } }.why)
        Owner.write(r, "Чому \"так\"\nдовго?"); val m = r.store.now.voice.letters.single(); assertEquals("Чому \"так\"\nдовго?", m.text); assertEquals("", m.reply); post("""{"do":"talk","id":"${m.id}","to":"reply","reply":"Мережа була зайнята"}"""); Owner.write(r); assertEquals("Мережа була зайнята", r.store.now.voice.letters.single().reply)
        Owner.falls(r, listOf(Crash.fall(IllegalStateException("x")), Crash.Fall("1.24.0", "13", "ANR"), Crash.Fall("погано", "13", "ANR"))); val v = post("""{"do":"cap","limit":100}"""); assertEquals(setOf("ANR", "java.lang.IllegalStateException"), v["crashes"].list.map { it["kind"].str }.toSet()); assertFalse(v["crashes"].toString().contains("погано"))
        // The link that the site makes opens as a filled-in transfer.
        System.getenv("PAY")?.let { val c = CardCode.open("skhovok://c?to=$it")!!; println("## pay ${c.text} ${c.look} ${c.wish}"); assertEquals("Винагорода", c.look!!.name); assertEquals("SOLANA", c.wish!!.asset.net.name); assertEquals("USDC", c.wish!!.asset.symbol); assertEquals(0, "15".toBigDecimal().compareTo(c.wish!!.amount)) }
        // Counting: once a day, the first time in a week and a month is said, and a refusal is a refusal.
        val d = LocalDate.of(2027, 1, 2); Owner.hello(r, d); Owner.hello(r, d); assertEquals("2026-53", r.store.now.voice.week); Owner.hello(r, d.plusDays(1)); r.store.settings { it.copy(count = false) }; Owner.hello(r, d.plusDays(2)); delay(300)
        val today = post("""{"do":"cap","limit":100}""")["days"].let { (it as JsonObject).values.last() }; println("## $today"); assertEquals(2L, today["on"].long); assertEquals(1L, today["wk"].long); assertEquals(1L, today["mo"].long); assertEquals(1L, today["nw"].long)
    } }
}
