package ua.skhovok.wallet.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import ua.skhovok.wallet.App
import ua.skhovok.wallet.BuildConfig
import ua.skhovok.wallet.ui.tr
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Gets a new version from the app's site and hands it to Android, which installs it only when the signature is the same. */
object Updater {
    sealed interface State { data object Idle : State; data class Loading(val part: Float) : State; data object Installing : State; data class Failed(val text: String) : State }
    val state = MutableStateFlow<State>(State.Idle)
    private val lock = Mutex()
    class Refused(message: String) : IOException(message)

    /** From Android 12 on an app may replace itself without asking, once the person has allowed it to install at all. */
    fun silent(ctx: Context) = Build.VERSION.SDK_INT >= 31 && ctx.packageManager.canRequestPackageInstalls()

    suspend fun load(ctx: Context, base: String, r: Release, progress: (Float) -> Unit = {}): File = lock.withLock { withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "update").apply { mkdirs() }; val f = File(dir, "${r.code}.apk"); dir.listFiles()?.filter { it != f }?.forEach { it.delete() }
        if (f.exists() && f.length() == r.size && digest(f) == r.sha256) return@withContext f
        val part = File(dir, "part"); val md = MessageDigest.getInstance("SHA-256")
        Http.client.newCall(Request.Builder().url("$base/apk?v=${r.code}").build()).execute().use { a -> if (!a.isSuccessful) throw HttpError(a.code, "")
            a.body.byteStream().use { i -> part.outputStream().use { o -> val b = ByteArray(65_536); var n = 0L
                while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; n += k; if (n > r.size) throw Refused("size"); md.update(b, 0, k); o.write(b, 0, k); progress(n.toFloat() / r.size) } } } }
        if (hex(md.digest()) != r.sha256) { part.delete(); throw Refused("digest") }
        if (!ours(ctx, part, r.code)) { part.delete(); throw Refused("signature") }
        if (!part.renameTo(f)) throw IOException("rename"); f
    } }

    /** The same app, a higher version and the same signing key. Android checks this again by itself. */
    private fun ours(ctx: Context, f: File, code: Int): Boolean {
        val flags = @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val i = ctx.packageManager.getPackageArchiveInfo(f.path, flags) ?: return false; val me = ctx.packageManager.getPackageInfo(ctx.packageName, flags)
        return i.packageName == ctx.packageName && PackageInfoCompat.getLongVersionCode(i) == code.toLong() && code > BuildConfig.VERSION_CODE && signers(me).let { it.isNotEmpty() && it == signers(i) }
    }
    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun digest(f: File): String { val md = MessageDigest.getInstance("SHA-256"); f.inputStream().use { i -> val b = ByteArray(65_536); while (true) { val k = i.read(b); if (k < 0) break; md.update(b, 0, k) } }; return hex(md.digest()) }

    suspend fun install(ctx: Context, f: File, r: Release, byHand: Boolean) = withContext(Dispatchers.IO) {
        // Should a phone ever refuse the pair, the next attempt brings the APK alone.
        val ahead = File(f.path + ".dm").takeIf { d -> Build.VERSION.SDK_INT >= 31 && !File(ctx.filesDir, PLAIN).exists() && runCatching { androidx.profileinstaller.Ahead.write(f, d) }.getOrDefault(false) }
        val pi = ctx.packageManager.packageInstaller; pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(ctx.packageName); setSize(f.length() + (ahead?.length() ?: 0)); if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
        val id = pi.createSession(p)
        pi.openSession(id).use { s -> for ((name, x) in listOfNotNull("skhovok.apk" to f, ahead?.let { "skhovok.dm" to it })) s.openWrite(name, 0, x.length()).use { o -> x.inputStream().use { it.copyTo(o, 65_536) }; s.fsync(o) }
            // Android fills the answer in, so this one intent has to stay changeable; it names the receiver and cannot go elsewhere.
            val back = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java).setAction(UpdateReceiver.RESULT).putExtra("hand", byHand).putExtra("version", r.version).putExtra("pair", ahead != null), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(back.intentSender) }
    }

    internal const val PLAIN = "update.plain"
    /** The whole way from the button: download, check, install. */
    suspend fun run(ctx: Context, base: String, r: Release) {
        if (state.value is State.Loading || state.value is State.Installing) return
        state.value = State.Loading(0f)
        try { val f = load(ctx, base, r) { p -> state.value = State.Loading(p) }; state.value = State.Installing; install(ctx, f, r, byHand = true) }
        catch (e: CancellationException) { state.value = State.Idle; throw e }
        catch (e: Refused) { state.value = State.Failed(tr("Файл оновлення не пройшов перевірку, тому його не встановлено.", "The update did not pass the check, so it was not installed.")) }
        catch (e: Exception) { state.value = State.Failed(tr("Не вдалося завантажити. Перевір інтернет і спробуй ще раз.", "The download failed. Check the internet and try again.")) }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            App.repo(ctx) // Brings the language that the person has chosen.
            File(ctx.cacheDir, "update").deleteRecursively(); File(ctx.filesDir, Updater.PLAIN).delete()
            Notices.show(ctx, Notices.UPDATE_ID, Notices.NEWS, tr("Сховок оновлено", "Skhovok is updated"), tr("Тепер у тебе версія {0}. Торкнись, щоб відкрити.", "You now have version {0}. Tap to open.", BuildConfig.VERSION_NAME)); return
        }
        if (i.action != RESULT) return
        when (val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
                if (i.getBooleanExtra("hand", false) && Herald.visible()) runCatching { ctx.startActivity(ask) }.onFailure { Updater.state.value = Updater.State.Idle }
                else { val v = i.getStringExtra("version").orEmpty(); Notices.show(ctx, Notices.UPDATE_ID, Notices.NEWS, tr("Версію {0} завантажено", "Version {0} is ready", v), tr("У тебе {0}. Торкнись, щоб встановити.", "You have {0}. Tap to install.", BuildConfig.VERSION_NAME), tap = PendingIntent.getActivity(ctx, 78, ask, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.state.value = Updater.State.Idle
            else -> { if (i.getBooleanExtra("pair", false) && st != PackageInstaller.STATUS_FAILURE_STORAGE) runCatching { File(ctx.filesDir, Updater.PLAIN).createNewFile() }; Updater.state.value = Updater.State.Failed(if (st == PackageInstaller.STATUS_FAILURE_STORAGE) tr("Не вистачає місця на телефоні.", "There is not enough space on the phone.") else tr("Телефон не прийняв оновлення. Спробуй ще раз.", "The phone did not accept the update. Try again.")) }
        }
    }
    companion object { const val RESULT = "ua.skhovok.wallet.UPDATE" }
}

/** Tells about a new version, and puts it in place by itself when that is allowed and nobody is using the app. */
suspend fun Herald.update(ctx: Context, repo: Repo) {
    val s = repo.store.now; val r = s.link.newer() ?: return; val hour = "${r.code}:${System.currentTimeMillis() / 21_600_000}"
    if (s.settings.autoUpdate) {
        val f = Updater.load(ctx, repo.feed.base, r)
        if (Updater.silent(ctx) && s.link.tried != hour && quiet() && repo.working.get() == 0 && !repo.waiting) {
            repo.store.update { it.copy(link = it.link.copy(tried = hour)) }; repo.store.save(); Updater.install(ctx, f, r, byHand = false); return
        }
    }
    if (s.link.told != r.code && s.settings.tellNews) { Notices.show(ctx, Notices.UPDATE_ID, Notices.NEWS, tr("Вийшла версія {0}", "Version {0} is out", r.version), tr("У тебе {0}. Торкнись, щоб оновити.", "You have {0}. Tap to update.", BuildConfig.VERSION_NAME)); repo.store.update { it.copy(link = it.link.copy(told = r.code)) } }
}
