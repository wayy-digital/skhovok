package ua.skhovok.wallet.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.core.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/** Who uses this phone. The keys have nothing to do with it: signing in brings back a name and a photo, never a wallet. */
@Serializable data class Me(
    /** The terms the person has accepted, and when to ask again after "not now". */ val agreed: Int = 0, val later: Long = 0,
    /** "here": on this phone only; "google"; empty before the choice. */ val way: String = "", val name: String = "",
    /** What the site knows this person by, and the number by which others see the photo. */ val pass: String = "", val id: String = "",
    /** The accepted photo, the one that is being looked at, and the one that lies on this phone. */ val pic: String = "", val wait: String = "", val have: String = "",
    /** Why the last photo was turned down, and whether photos are forbidden. */ val no: String = "", val barred: Boolean = false,
    /** Opens the ticket that the browser brings back after Google. */ val secret: String = "", val asked: Long = 0,
) { val google get() = way == "google" }

/** The name and the photo. On this phone only, or also on the site when the person has signed in with Google. */
object People {
    /** Raised when the terms change in substance: everybody is asked again. */
    const val TERMS = 1
    const val HERE = "here"; const val GOOGLE = "google"; private const val SIDE = 400
    fun due(s: AppState, now: Long = System.currentTimeMillis()) = s.me.way.isEmpty() && (s.wallets.isEmpty() || now >= s.me.later) || s.me.way.isNotEmpty() && s.me.agreed < TERMS && now >= s.me.later
    /** What went wrong on the way back from Google, and whether it is being checked right now. */
    val err = MutableStateFlow<String?>(null); val busy = MutableStateFlow(false)
    fun file(dir: File) = File(dir, "me.jpg")
    fun url(id: String) = "${BuildConfig.SITE}/api/people?pic=$id"
    val ID = Regex("[0-9a-f]{12}")

    private fun set(repo: Repo, f: (Me) -> Me) = repo.store.update { it.copy(me = f(it.me)) }
    fun agree(repo: Repo) = set(repo) { it.copy(agreed = TERMS) }
    fun later(repo: Repo) = set(repo) { it.copy(later = System.currentTimeMillis() + 86_400_000L) }
    fun here(repo: Repo) { err.value = null; set(repo) { if (it.way.isEmpty()) it.copy(way = HERE) else it } }

    /** The page that leads to Google. Only this phone can use what comes back: the page gets a digest of a secret, and the secret itself stays here. */
    fun door(repo: Repo, lang: String): String { err.value = null; val s = WcCrypto.random(24).hex(); set(repo) { it.copy(secret = s) }; return "${repo.feed.base}/in?l=$lang&app=" + MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).hex().take(40) }
    fun ticket(link: String): String? = Regex("skhovok://in/?\\?t=([0-9a-f.]{20,200})").matchEntire(link)?.groupValues?.get(1)

    class Refused(val why: String) : java.io.IOException(why)
    private suspend fun ask(repo: Repo, what: String, f: JsonObjectBuilder.() -> Unit = {}): JsonElement { val m = repo.store.now.me
        val t = try { Http.text("${repo.feed.base}/api/people", buildJsonObject { put("do", what); if (what != "enter") put("pass", m.pass); f() }.toString()) } catch (e: HttpError) { throw if (e.code == 409) Refused(Regex("\"error\":\"(\\w+)\"").find(e.body)?.groupValues?.get(1).orEmpty()) else e }
        return json.parseToJsonElement(t) }
    /** The site is believed no more than anyone else. */
    private fun keep(repo: Repo, r: JsonElement) { val x = r["me"]; val one = { k: String -> x[k].str.orEmpty() }; val id = one("id").takeIf { ID.matches(it) } ?: return; val mark = { k: String -> one(k).takeIf { Regex("[0-9a-f]{8}").matches(it) }.orEmpty() }
        set(repo) { if (!it.google) it else it.copy(id = id, name = CardCode.clean(Owner.safe(one("name"), 24)).ifEmpty { it.name }, pic = mark("pic"), wait = mark("wait"), no = Owner.safe(one("no"), 120), barred = x["barred"].toString() == "true", asked = System.currentTimeMillis()) } }

    suspend fun enter(repo: Repo, dir: File, ticket: String) { busy.value = true; err.value = null
        try { val m = repo.store.now.me; if (m.secret.isEmpty()) throw Refused("ticket"); val r = ask(repo, "enter") { put("ticket", ticket); put("secret", m.secret) }; val pass = r["pass"].str ?: throw Refused("ticket"); val named = r["me"]["name"].str.orEmpty()
            set(repo) { it.copy(way = GOOGLE, pass = pass, secret = "", have = "") }; keep(repo, r); if (named.isBlank() && m.name.isNotBlank()) runCatching { name(repo, m.name) }; fetch(repo, dir)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { err.value = (e as? Refused)?.why ?: "net" } finally { busy.value = false } }
    /** What the site says now: the photo may have been looked at meanwhile. */
    suspend fun look(repo: Repo, dir: File) { if (!repo.store.now.me.google) return; try { keep(repo, ask(repo, "me")) } catch (e: Refused) { if (e.why == "pass") leave(repo, dir) else throw e }; fetch(repo, dir) }
    /** Now and then when the app is opened: often while a photo waits, seldom otherwise. */
    suspend fun tick(repo: Repo, dir: File) { val m = repo.store.now.me; if (m.google && System.currentTimeMillis() - m.asked > (if (m.wait.isNotEmpty()) 1_800_000L else 7 * 86_400_000L)) look(repo, dir) }
    private suspend fun fetch(repo: Repo, dir: File) { val m = repo.store.now.me; val want = m.wait.ifEmpty { m.pic }; if (want == m.have && (want.isEmpty() || file(dir).exists())) return
        if (want.isEmpty()) { file(dir).delete(); set(repo) { it.copy(have = "") }; return }
        val b = Base64.getDecoder().decode(ask(repo, "back")["pic"].str.orEmpty()); if (b.size > 64) { write(dir, b); set(repo) { it.copy(have = want) } } }
    private suspend fun write(dir: File, b: ByteArray) = withContext(Dispatchers.IO) { val t = File(dir, "me.tmp"); t.writeBytes(b); if (!t.renameTo(file(dir))) { file(dir).writeBytes(b); t.delete() } }

    suspend fun name(repo: Repo, name: String) { val n = CardCode.clean(name); if (repo.store.now.me.google) keep(repo, ask(repo, "name") { put("name", n) }); set(repo) { it.copy(name = n) } }
    suspend fun face(repo: Repo, dir: File, pic: ByteArray) { val r = ask(repo, "face") { put("pic", Base64.getEncoder().encodeToString(pic)) }; write(dir, pic); keep(repo, r); set(repo) { it.copy(have = it.wait) } }
    suspend fun bare(repo: Repo, dir: File) { keep(repo, ask(repo, "bare")); fetch(repo, dir) }
    /** The photo goes, since without Google there is nobody to look at it; the name stays. */
    fun leave(repo: Repo, dir: File) { file(dir).delete(); set(repo) { Me(agreed = it.agreed, way = HERE, name = it.name) } }
    suspend fun gone(repo: Repo, dir: File) { ask(repo, "gone"); file(dir).delete(); set(repo) { Me(agreed = it.agreed, way = HERE) } }

    /** A square of moderate size, written anew, so that nothing of where and when it was taken remains. */
    fun shrink(b: ByteArray): ByteArray? { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(b, 0, b.size, o); val side = minOf(o.outWidth, o.outHeight); if (side < 32) return null
        val x = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((side / SIDE).coerceAtLeast(1)) }) ?: return null
        val s = minOf(x.width, x.height); val k = SIDE.toFloat() / s; val turn = when (runCatching { android.media.ExifInterface(b.inputStream()).getAttributeInt("Orientation", 1) }.getOrDefault(1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        val y = Bitmap.createBitmap(x, (x.width - s) / 2, (x.height - s) / 2, s, s, Matrix().apply { postScale(k, k); if (turn != 0f) postRotate(turn) }, true)
        val flat = Bitmap.createBitmap(y.width, y.height, Bitmap.Config.ARGB_8888); android.graphics.Canvas(flat).apply { drawColor(-1); drawBitmap(y, 0f, 0f, null) }; return ByteArrayOutputStream().also { flat.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray() }
}

/** What the card of [w] says: its own name or else the person's, and the photo once it is accepted. */
fun AppState.card(w: Wallet): CardLook = (cards[w.id] ?: CardLook()).let { l -> l.copy(name = l.name.ifBlank { me.name }, pic = if (l.face && me.google && me.pic.isNotEmpty()) me.id else "") }
