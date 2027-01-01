package ua.skhovok.wallet.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.core.Mnemonic
import ua.skhovok.wallet.ui.appLang
import ua.skhovok.wallet.ui.tr
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.UUID

/** Words from the author to everybody who has the app. */
@Serializable data class Notice(val id: String, val at: Long = 0, val until: Long = 0, val level: String = "info", val title: String = "", val text: String = "", val en: Said? = null, val push: Boolean = false) {
    @Serializable data class Said(val title: String = "", val text: String = "")
    /** In Ukrainian or Russian as it was written, in the other languages in English when there is one. */
    fun said(l: Lang = appLang): Said = en?.takeIf { l != Lang.UK && l != Lang.RU && it.title.isNotBlank() && it.text.isNotBlank() } ?: Said(title, text)
    fun live(now: Long) = until == 0L || until > now
}
/** A question from the author with a few answers to choose from. */
@Serializable data class Poll(val id: String, val at: Long = 0, val until: Long = 0, val q: String = "", val options: List<String> = emptyList(), val en: Said? = null, val push: Boolean = false) {
    @Serializable data class Said(val q: String = "", val options: List<String> = emptyList())
    fun said(l: Lang = appLang): Said = en?.takeIf { l != Lang.UK && l != Lang.RU && it.q.isNotBlank() && it.options.size == options.size } ?: Said(q, options)
    fun live(now: Long) = until > now
}
/** What this phone has done with a question: the answer it gave, how everyone has answered, and whether the card is put away. */
@Serializable data class Vote(val id: String = "", val pick: Int = -1, val all: List<Int> = emptyList(), val shut: Boolean = false, /** The question has been announced. */ val told: Boolean = false)
/** A message to the author and his answer. */
@Serializable data class Letter(val id: String, val at: Long = 0, val text: String = "", val reply: String = "", val done: Long = 0)
/** The oldest version that still does everything. */
@Serializable data class Least(val code: Int = 0, val version: String = "", val text: String = "")
@Serializable data class Barred(val block: List<String> = emptyList(), val text: String = "")
/** A request for a reward and what came of it: new, ok, paid, no; "none" when there was no request. */
@Serializable data class Reward(val state: String = "none", val sum: Double = 0.0, val reply: String = "", val at: Long = 0, val done: Long = 0, /** Its answer has been announced. */ val told: Boolean = false, val asked: Long = 0) {
    /** A week after the last request one more may be made. */
    fun again(now: Long) = state == "none" || state != "new" && state != "ok" && now - at > 7 * 86_400_000L
}

/** What the author may switch off when something is broken. Seeing the money, receiving it, sending it and the phrase are not here, so nothing on the site can reach them. */
enum class Part(val key: String) { BUY("buy"), SWAP("swap"), MARKET("market"), OWN("own"), EARN("earn"), SITES("sites"), REWARD("reward"), TALK("talk") }

/** What the site has told this phone, and what this phone has told the site. */
@Serializable data class Voice(
    val notice: Notice? = null, val off: List<String> = emptyList(), val offText: String = "", val min: Least? = null, val barred: Barred? = null,
    /** The notice that was announced, and the one put away by hand. */ val told: String = "", val shut: String = "",
    /** A secret made on this phone. Only its digest is ever shown, and only a request for a reward sends it. */ val key: String? = null,
    /** The last day, week and month in which this phone was counted. */ val day: String = "", val week: String = "", val month: String = "",
    val reward: Reward = Reward(),
    val poll: Poll? = null, val vote: Vote = Vote(),
    /** Messages to the author, when their answers were last asked for, and the newest answer the person knows about. */ val letters: List<Letter> = emptyList(), val lettersAsked: Long = 0, val heard: Long = 0,
)

object Owner {
    private fun sha(t: String) = MessageDigest.getInstance("SHA-256").digest(t.toByteArray()).joinToString("") { "%02x".format(it) }
    /** What the person can read out to the author. */
    fun number(key: String) = sha(key).take(12).uppercase()
    fun pretty(number: String) = number.chunked(4).joinToString("-")
    fun digest(number: String) = sha("skhovok:$number").take(24)
    /** The names under which Google's push service knows whom to knock for: everybody, this phone once it has asked the author for something, and this profile. They say nothing about the wallets. */
    fun doors(s: AppState): Set<String> = if (!s.settings.tellNews || s.wallets.isEmpty()) emptySet() else setOfNotNull("news", s.voice.key?.takeIf { s.voice.letters.isNotEmpty() || s.voice.reward.state != "none" || s.studio.list.isNotEmpty() }?.let { "m-" + sha("skhovok:push:" + number(it)).take(32) }, s.me.id.takeIf { s.me.google && it.isNotEmpty() }?.let { "f-" + sha("skhovok:face:$it").take(32) })
    /** Words inside a wallet are believed, so they must not lead anywhere, even if somebody gets hold of the site. */
    fun plain(t: String) = t.isBlank() || !Regex("://|www\\.|\\b[a-z0-9-]+\\.(com|app|org|net|io|xyz|me|ru|ua)\\b|[A-Za-z0-9]{24,}", RegexOption.IGNORE_CASE).containsMatchIn(t)
    fun safe(n: Notice?) = n?.takeIf { plain(it.title) && plain(it.text) && plain(it.en?.title.orEmpty()) && plain(it.en?.text.orEmpty()) }?.let { it.copy(title = it.title.take(80), text = it.text.take(500)) }
    fun safe(t: String, most: Int = 300) = if (plain(t)) t.take(most) else ""

    fun safe(p: Poll?) = p?.takeIf { x -> x.options.size in 2..5 && (listOf(x.q) + x.options + listOfNotNull(x.en?.q) + x.en?.options.orEmpty()).all { it.length <= 200 && plain(it) } && x.q.isNotBlank() && x.options.none { it.isBlank() } }
    /** Eight words of the recovery list in a row, or a long key: somebody is about to give his money away. */
    fun secret(t: String): Boolean { val words = Mnemonic.words.toHashSet(); var run = 0; for (w in t.lowercase().split(Regex("[^\\p{L}]+"))) { if (w.isEmpty()) continue; run = if (w in words) run + 1 else 0; if (run >= 8) return true }
        return Regex("[0-9a-fA-F]{64}|\\b[1-9A-HJ-NP-Za-km-z]{85,}\\b|\\b[KL5][1-9A-HJ-NP-Za-km-z]{50,51}\\b").containsMatchIn(t) }

    fun key(store: Store): String { store.now.voice.key?.let { return it }; store.update { s -> if (s.voice.key != null) s else s.copy(voice = s.voice.copy(key = UUID.randomUUID().toString())) }; return store.now.voice.key!! }

    /** Once a day, when the app is opened: "Skhovok is in use", with the version and the language. Nothing that would tell this phone from another. */
    suspend fun hello(repo: Repo, day: LocalDate = LocalDate.now()) { val s = repo.store.now; val v = s.voice; if (!s.settings.count || s.wallets.isEmpty() || v.day == day.toString()) return
        val week = "${day.get(IsoFields.WEEK_BASED_YEAR)}-${day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}"; val month = day.toString().take(7); val now = System.currentTimeMillis()
        Http.text("${repo.feed.base}/api/hello", buildJsonObject { put("v", BuildConfig.VERSION_NAME); put("l", appLang.tag.take(2)); put("w", v.week != week); put("m", v.month != month); put("n", v.day.isEmpty() && s.wallets.all { now - it.createdAt < 2 * 86_400_000L }) }.toString())
        repo.store.update { it.copy(voice = it.voice.copy(day = day.toString(), week = week, month = month)) } }

    class Refused(val why: String) : java.io.IOException(why)
    private suspend fun ask(repo: Repo, path: String, body: String): String = try { Http.text("${repo.feed.base}/api/$path", body) } catch (e: HttpError) { throw if (e.code == 409) Refused(Regex("\"error\":\"(\\w+)\"").find(e.body)?.groupValues?.get(1).orEmpty()) else e }

    @Serializable private data class Counted(val n: List<Int> = emptyList())
    /** Answers the author's question. It says which question and which answer, nothing about this phone. */
    suspend fun vote(repo: Repo, p: Poll, pick: Int) { val all = json.decodeFromString<Counted>(ask(repo, "vote", buildJsonObject { put("id", p.id); put("pick", pick) }.toString())).n; repo.store.update { it.copy(voice = it.voice.copy(vote = Vote(p.id, pick, all, told = true))) } }

    @Serializable private data class Letters(val list: List<Letter> = emptyList())
    /** Writes to the author, or asks whether he has answered. */
    suspend fun write(repo: Repo, text: String? = null) {
        val key = if (text == null) repo.store.now.voice.key ?: return else key(repo.store)
        val l = json.decodeFromString<Letters>(ask(repo, "talk", buildJsonObject { put("key", key); if (text != null) { put("text", text); put("v", BuildConfig.VERSION_NAME); put("l", appLang.tag.take(2)) } }.toString())).list.map { it.copy(reply = safe(it.reply, 400)) }
        repo.store.update { it.copy(voice = it.voice.copy(letters = l, lettersAsked = System.currentTimeMillis())) } }

    /** Tells where the app has fallen since the last time, if the person lets it. */
    suspend fun falls(repo: Repo, falls: List<Crash.Fall>) { for (f in falls) try { Http.text("${repo.feed.base}/api/crash", json.encodeToString(f)) } catch (e: HttpError) { if (e.code != 400) throw e } }

    /** Asks for a reward, or how the last request is doing. */
    suspend fun reward(repo: Repo, text: String? = null, asset: Asset? = null, to: String? = null): Reward {
        val key = if (text == null) repo.store.now.voice.key ?: return Reward() else key(repo.store)
        val r = json.decodeFromString<Reward>(ask(repo, "reward", buildJsonObject { put("key", key); if (text != null) { put("text", text); put("coin", "${asset!!.net.name}-${asset.symbol}"); put("to", to) } }.toString()))
        repo.store.update { s -> val was = s.voice.reward; s.copy(voice = s.voice.copy(reward = r.copy(reply = safe(r.reply), told = text != null || was.state == r.state && was.told, asked = System.currentTimeMillis()))) }; return repo.store.now.voice.reward }
}

val AppState.stale: Boolean get() = voice.min?.let { it.code > BuildConfig.VERSION_CODE } == true
/** Why a part of the app is closed right now; null when it is open. An old version can still write to the author. */
fun AppState.closed(p: Part): String? = when {
    stale && p != Part.TALK -> voice.min!!.text.ifBlank { tr("Ця версія застаріла. Онови Сховок до {0}, і все запрацює. Перекази й отримання працюють і зараз.", "This version is out of date. Update Skhovok to {0} and everything will work. Sending and receiving work even now.", voice.min.version) }
    p.key in voice.off -> voice.offText.ifBlank { tr("Розробник тимчасово вимкнув це, бо щось лагодить. Гроші в безпеці, перекази працюють.", "The developer has switched this off for now while fixing something. The money is safe and sending works.") }
    voice.barred?.block?.contains(p.key) == true -> voice.barred.text.ifBlank { tr("Розробник закрив це для твого телефона. Свої гроші ти можеш надіслати будь-коли.", "The developer has closed this for your phone. You can send your money at any time.") }
    else -> null
}
