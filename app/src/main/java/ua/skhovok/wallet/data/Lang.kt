package ua.skhovok.wallet.data

import java.util.Locale

/** Languages of the interface. [title] is the language's own name for itself; [comma] says how it writes 1,5. The dictionaries are written by tools/words.py. */
enum class Lang(val tag: String, val title: String, val comma: Boolean = true, val day: String = "d MMMM", val dayYear: String = "d MMMM yyyy") {
    AUTO("", ""), UK("uk", "Українська"), EN("en", "English", false), RU("ru", "Русский"), PL("pl", "Polski"), DE("de", "Deutsch", day = "d. MMMM", dayYear = "d. MMMM yyyy"), FR("fr", "Français"), ES("es", "Español", day = "d 'de' MMMM", dayYear = "d 'de' MMMM 'de' yyyy"),
    PT("pt", "Português", day = "d 'de' MMMM", dayYear = "d 'de' MMMM 'de' yyyy"), IT("it", "Italiano"), NL("nl", "Nederlands"), CS("cs", "Čeština", day = "d. MMMM", dayYear = "d. MMMM yyyy"), SK("sk", "Slovenčina", day = "d. MMMM", dayYear = "d. MMMM yyyy"), RO("ro", "Română"), BG("bg", "Български"),
    HU("hu", "Magyar", day = "MMMM d.", dayYear = "yyyy. MMMM d."), LT("lt", "Lietuvių", day = "MMMM d", dayYear = "yyyy MMMM d"), EL("el", "Ελληνικά"), TR("tr", "Türkçe"), SV("sv", "Svenska"), KK("kk", "Қазақша"), ID("id", "Indonesia"), VI("vi", "Tiếng Việt"),
    ZH("zh", "简体中文", false, "M月d日", "yyyy年M月d日"), JA("ja", "日本語", false, "M月d日", "yyyy年M月d日"), KO("ko", "한국어", false, "M월 d일", "yyyy년 M월 d일");

    val locale: Locale get() = Locale.forLanguageTag(tag)
    /** What is really shown: for [AUTO] the first of the phone's languages that is here, or else English. */
    fun real(phone: List<String> = phone()): Lang = if (this != AUTO) this else phone.firstNotNullOfOrNull { t -> all.firstOrNull { it.tag == t } } ?: EN

    companion object {
        val all get() = entries.drop(1)
        /** Old codes Java still uses for Indonesian. */
        private fun phone(): List<String> = android.content.res.Resources.getSystem().configuration.locales.let { l -> (0 until l.size()).map { l[it].language.let { c -> if (c == "in") "id" else c } } }
    }
}

/** The dictionaries: one file with the English texts and one for every language, line by line. */
object Words {
    private val made = java.util.concurrent.ConcurrentHashMap<Lang, Map<String, String>>()
    internal val keys: List<String> by lazy { lines("en") }
    fun of(l: Lang): Map<String, String> = made.getOrPut(l) { val w = lines(l.tag); if (w.size == keys.size) keys.zip(w).toMap() else emptyMap() }
    internal fun lines(tag: String): List<String> = Words::class.java.getResourceAsStream("/words/$tag.txt")?.bufferedReader()?.use { r -> r.readLines().map { it.replace("\\n", "\n") } } ?: emptyList()
}
