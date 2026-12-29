package ua.skhovok.wallet.data

import kotlinx.serialization.Serializable
import ua.skhovok.wallet.BuildConfig

/** The newest version there is. */
@Serializable data class Release(val code: Int, val version: String, val notes: String = "", val sha256: String = "", val size: Long = 0, val at: Long = 0, /** What is new, line by line, in every language there is a translation for. */ val news: Map<String, List<String>> = emptyMap()) {
    /** The lines in the language of the app. Without a translation English comes first, then the author's own words cut into sentences. */
    fun lines(tag: String): List<String> = (news[tag] ?: news["en"] ?: notes.split(Regex("(?<=[.!?])\\s+")).map { it.trim().removeSuffix(".") }).filter { it.isNotBlank() }.take(6)
}

/** The newest version known to this phone, and what the person has already been told about it. */
@Serializable data class Link(
    val release: Release? = null, /** The release in the last notice, and the one shown in a sheet. */ val told: Int = 0, val offered: Int = 0, /** The last silent attempt, as release and hour. */ val tried: String = "",
) {
    /** A newer version than this one, if there is any. */
    fun newer(code: Int = BuildConfig.VERSION_CODE) = release?.takeIf { !BuildConfig.PLAY && it.code > code }
}

/** Asks for the same public file as everyone: the newest version and the author's word. It tells nothing about the phone or its wallets; whether this phone is limited it finds out by itself. */
class Feed(private val store: Store) {
    var base = BuildConfig.SITE
    @Serializable private data class Answer(val release: Release? = null, val notice: Notice? = null, val poll: Poll? = null, val off: List<String> = emptyList(), val offText: String = "", val min: Least? = null, val people: Map<String, Barred> = emptyMap())
    suspend fun pull() { val a = json.decodeFromString<Answer>(Http.text("$base/api/app")); val s = store.now
        val me = if (a.people.isEmpty()) null else s.voice.key?.let { a.people[Owner.digest(Owner.number(it))] }?.let { it.copy(text = Owner.safe(it.text)) }
        fun heard(v: Voice) = v.copy(notice = Owner.safe(a.notice), poll = Owner.safe(a.poll), off = a.off, offText = Owner.safe(a.offText), min = a.min?.copy(text = Owner.safe(a.min.text)), barred = me)
        if (a.release != s.link.release || heard(s.voice) != s.voice) store.update { it.copy(link = it.link.copy(release = a.release), voice = heard(it.voice)) } }
}

/** Goals that have just been reached, and the state that remembers they were told about and puts them in the archive. What was reached stays reached, whatever the prices do later. */
fun AppState.goalNews(now: Long = System.currentTimeMillis()): Pair<AppState, List<Goal>> {
    val going = goals.filter { it.done == null }; val full = going.filter { g -> saved(g)?.let { it >= g.amount } == true }; val low = going.filter { g -> saved(g)?.let { it < g.amount * .95 } == true }.map { it.id }.toSet()
    val was = reached ?: full.map { it.id }.toSet(); val next = (was + full.map { it.id } - low) intersect goals.map { it.id }.toSet()
    val ids = full.map { it.id }.toSet(); return (if (next == reached && full.isEmpty()) this else copy(reached = next, goals = if (full.isEmpty()) goals else goals.map { if (it.id in ids) it.copy(done = now) else it })) to full.filter { it.id !in was }
}
