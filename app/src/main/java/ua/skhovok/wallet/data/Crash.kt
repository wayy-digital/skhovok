package ua.skhovok.wallet.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.serialization.Serializable
import ua.skhovok.wallet.BuildConfig
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Remembers on the phone itself why the app closed. The author is told only the place in the code, and only if the person lets it; the report with the rest stays here to be shared by hand. */
object Crash {
    private lateinit var file: File
    /** True when the app closed by itself since the report was last looked at. */
    fun fresh(c: Context) = File(c.filesDir, "crash.new").exists()
    fun seen(c: Context) { File(c.filesDir, "crash.new").delete() }
    fun clear(c: Context) { seen(c); File(c.filesDir, "crash.txt").delete() }

    fun watch(c: Context) {
        file = File(c.filesDir, "crash.txt"); val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> runCatching { write("ЗБІЙ ${t.name}", e); File(c.filesDir, "crash.new").createNewFile() }; runCatching { keep(c, fall(e)) }; old?.uncaughtException(t, e) }
    }
    /** For work that belongs to the app and not to a screen: a failure there is noted down and must not close everything. */
    val guard = CoroutineExceptionHandler { _, e -> note("фон", e) }
    fun note(where: String, e: Throwable) { if (BuildConfig.DEBUG) android.util.Log.w("Skhovok", where, e); runCatching { write(where, e) } }

    @Synchronized private fun write(where: String, e: Throwable) {
        if (!::file.isInitialized) return
        val old = if (file.exists()) file.readText() else ""; writeAtomic(file, ("== ${stamp(System.currentTimeMillis())} ${BuildConfig.VERSION_NAME} $where\n${trace(e)}\n$old").take(40_000))
    }
    /** Kinds of errors and places in the code. The words of an error are kept only when they come from Android's own libraries: others might quote the wallet's data. */
    internal fun trace(e: Throwable): String = buildString { var x: Throwable? = e; var n = 0
        while (x != null && n++ < 4) { val top = x.stackTrace.firstOrNull()?.className.orEmpty(); val safe = top.startsWith("androidx.") || top.startsWith("android.") || top.startsWith("com.android.")
            append(if (n > 1) "через " else "").append(x.javaClass.name); if (safe) append(": ").append(clean(x.message.orEmpty())); append('\n'); x.stackTrace.take(18).forEach { append("  ").append(it.className).append('.').append(it.methodName).append(':').append(it.lineNumber).append('\n') }; x = x.cause } }
    internal fun clean(s: String) = s.replace(Regex("[A-Za-z0-9]{24,}"), "…").replace(Regex("\\d{5,}"), "…").take(240)
    /** The place where the app fell: names of errors and of the code. No words of the error, which might quote the wallet's data. */
    @Serializable data class Fall(val v: String, val os: String, val kind: String, val at: List<String> = emptyList())
    internal fun fall(e: Throwable): Fall { fun name(x: StackTraceElement) = "${x.className}.${x.methodName}:${x.lineNumber}"
        val at = ArrayList<String>(); var x: Throwable? = e; var n = 0
        while (x != null && n++ < 3) { if (n > 1) at += "via " + x.javaClass.name; val s = x.stackTrace.toList(); at += (s.take(5) + s.drop(5).filter { it.className.startsWith("ua.skhovok.") }.take(5)).map(::name); x = x.cause }
        return Fall(BuildConfig.VERSION_NAME, (Build.VERSION.RELEASE ?: "0").substringBefore('.'), e.javaClass.name, at.take(24)) }
    internal fun keep(c: Context, f: Fall) { val to = File(c.filesDir, "crash.told"); val l = if (to.exists()) to.readLines().takeLast(4) else emptyList(); writeAtomic(to, (l + json.encodeToString(f)).joinToString("\n")) }
    /** Falls that the author has not been told about. A frozen screen and a fall in Android's own part are known only to Android. */
    fun untold(c: Context): List<Fall> { val kept = File(c.filesDir, "crash.told").takeIf { it.exists() }?.readLines().orEmpty().mapNotNull { runCatching { json.decodeFromString<Fall>(it) }.getOrNull() }
        val mark = File(c.filesDir, "crash.asked"); val since = mark.takeIf { it.exists() }?.readText()?.toLongOrNull() ?: return kept; if (Build.VERSION.SDK_INT < 30) return kept
        return kept + runCatching { c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 16).filter { it.timestamp > since && (it.reason == ApplicationExitInfo.REASON_ANR || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) }.take(3).map { x ->
            Fall(BuildConfig.VERSION_NAME, (Build.VERSION.RELEASE ?: "0").substringBefore('.'), if (x.reason == ApplicationExitInfo.REASON_ANR) "ANR" else "NativeCrash", if (x.reason == ApplicationExitInfo.REASON_ANR) frozen(x).mapNotNull { l -> Regex("at ([\\w.$<>-]+)\\((?:.*:(\\d+))?").find(l)?.let { it.groupValues[1] + ":" + it.groupValues[2].ifEmpty { "0" } } } else emptyList()) } }.getOrDefault(emptyList()) }
    fun told(c: Context) { File(c.filesDir, "crash.told").delete(); runCatching { File(c.filesDir, "crash.asked").writeText(System.currentTimeMillis().toString()) } }
    /** Where the main thread stood when the screen froze. */
    private fun frozen(x: ApplicationExitInfo): List<String> = if (Build.VERSION.SDK_INT < 30) emptyList() else runCatching { x.traceInputStream?.bufferedReader()?.useLines { l -> l.dropWhile { !it.startsWith("\"main\"") }.drop(1).takeWhile { it.isNotBlank() }.filter { it.trim().startsWith("at ") }.take(18).toList() } }.getOrNull().orEmpty()
    private fun stamp(t: Long) = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss").format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))

    /** Android's own record of why the app ended, which also covers a frozen screen and a lack of memory. */
    private fun ends(c: Context): String = if (Build.VERSION.SDK_INT < 30) "" else runCatching { c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(c.packageName, 0, 16).joinToString("\n") { x ->
        val why = when (x.reason) { ApplicationExitInfo.REASON_CRASH -> "збій"; ApplicationExitInfo.REASON_CRASH_NATIVE -> "збій у системній частині"; ApplicationExitInfo.REASON_ANR -> "екран завис"; ApplicationExitInfo.REASON_LOW_MEMORY -> "бракувало пам'яті"; ApplicationExitInfo.REASON_SIGNALED -> "закрито сигналом ${x.status}"; ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "забагато ресурсів"; ApplicationExitInfo.REASON_USER_REQUESTED -> "закрито людиною або оновленням"; else -> "причина ${x.reason}" }
        val frozen = if (x.reason == ApplicationExitInfo.REASON_ANR) frozen(x).joinToString("") { "\n" + it } else ""
        "${stamp(x.timestamp)} $why${if (x.importance <= 125) ", на екрані" else ", у фоні"}: ${clean(x.description.orEmpty())}, ${x.rss / 1024} МБ$frozen" } }.getOrDefault("")

    fun report(c: Context): String = "Сховок ${BuildConfig.VERSION_NAME}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}\n\n" + ends(c).let { if (it.isEmpty()) "" else "Як закривався:\n$it\n\n" } + (File(c.filesDir, "crash.txt").takeIf { it.exists() }?.readText() ?: "Записаних збоїв немає.")
}
