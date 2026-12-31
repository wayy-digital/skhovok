package ua.skhovok.wallet.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ua.skhovok.wallet.data.Lang
import ua.skhovok.wallet.data.Words
import ua.skhovok.wallet.data.WalletError
import ua.skhovok.wallet.data.HttpError
import ua.skhovok.wallet.data.NoRoute
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Interface language. Compose reads it as state, so a change redraws every screen at once. Never [Lang.AUTO]. */
var appLang by mutableStateOf(Lang.UK)

/** The text in the language of the interface. Ukrainian and English stand in the code; the others are looked up by the English text. {0}, {1}… are replaced by [a]. */
fun tr(uk: String, en: String, vararg a: Any?): String {
    val t = when (appLang) { Lang.UK -> uk; Lang.EN -> en; else -> Words.of(appLang)[en] ?: en }
    return if (a.isEmpty()) t else SLOT.replace(t) { m -> a.getOrNull(m.groupValues[1].toInt()).toString() }
}
private val SLOT = Regex("\\{(\\d)\\}")

/** A number with its noun: 1 гаманець, 2 гаманці, 5 гаманців. */
fun plural(n: Int, one: String, few: String, many: String, en: String): String = when (appLang) {
    Lang.EN -> "$n " + if (n == 1) en else if (en.endsWith("s")) en + "es" else en + "s"
    Lang.UK -> "$n " + listOf(one, few, many)[slavic(n)]
    // A dictionary keeps the forms of a noun in one line, split by bars; a language needs one, two or three of them.
    else -> Words.of(appLang)["#$en"]?.split('|')?.let { f -> "$n " + f[form(appLang, n).coerceAtMost(f.lastIndex)] } ?: "$n $en"
}
/** A button that does something to a coin: "Buy BTC". Some languages put the coin first: "BTC satın al". */
fun act(verb: String, what: String): String = when (appLang) { Lang.JA, Lang.KO, Lang.TR, Lang.KK, Lang.HU -> "$what " + verb.replaceFirstChar { it.lowercase(appLang.locale) }; else -> "$verb $what" }
private fun slavic(n: Int) = if (n % 10 == 1 && n % 100 != 11) 0 else if (n % 10 in 2..4 && n % 100 !in 12..14) 1 else 2
private fun form(l: Lang, n: Int): Int = when (l) {
    Lang.RU -> slavic(n); Lang.PL -> if (n == 1) 0 else if (slavic(n) == 1) 1 else 2; Lang.CS, Lang.SK -> if (n == 1) 0 else if (n in 2..4) 1 else 2
    Lang.LT -> if (n % 10 == 1 && n % 100 != 11) 0 else if (n % 10 in 2..9 && n % 100 !in 12..19) 1 else 2; Lang.RO -> if (n == 1) 0 else if (n == 0 || n % 100 in 1..19) 1 else 2
    Lang.FR -> if (n < 2) 0 else 1; else -> if (n == 1) 0 else 1
}

object Fmt {
    val currencies = listOf("UAH", "USD", "EUR", "PLN", "GBP", "CZK", "CAD", "CHF", "JPY")
    fun sign(c: String) = when (c) { "UAH" -> "₴"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; "PLN" -> "zł"; "CZK" -> "Kč"; "JPY" -> "¥"; "CAD" -> "C$"; else -> c }
    private val sym get() = DecimalFormatSymbols(Locale.ROOT).apply { groupingSeparator = if (appLang.comma) '\u00A0' else ','; decimalSeparator = if (appLang.comma) ',' else '.' }
    val decimal: Char get() = sym.decimalSeparator
    // A list scrolls past dozens of numbers and dates, and making the tool that writes one takes far longer than using it. The number ones may not be shared between threads.
    private val tools = object : ThreadLocal<HashMap<Int, DecimalFormat>>() { override fun initialValue() = HashMap<Int, DecimalFormat>() }
    private fun num(v: BigDecimal, min: Int, max: Int): String { val comma = appLang.comma
        return tools.get()!!.getOrPut(min * 200 + max * 2 + (if (comma) 1 else 0)) { DecimalFormat().apply { decimalFormatSymbols = sym; minimumFractionDigits = min; maximumFractionDigits = max; roundingMode = RoundingMode.HALF_UP; groupingSize = 3; isGroupingUsed = true } }.format(v) }
    private val dates = java.util.concurrent.ConcurrentHashMap<String, DateTimeFormatter>()
    private fun date(pattern: String): DateTimeFormatter { val l = loc; return dates.getOrPut("${l.toLanguageTag()} $pattern") { DateTimeFormatter.ofPattern(pattern, l) } }
    private val ZEROS = Regex("[.,]00(?=\\D|$)")

    fun money(v: Double, c: String): String {
        if (!v.isFinite()) return "—"
        val a = abs(v)
        val digits = when { a == 0.0 || a >= 1 -> 2; a >= 0.01 -> 4; else -> (2 - Math.floor(Math.log10(a)).toInt()).coerceAtMost(12) }
        val s = num(BigDecimal(a), if (a in 0.0..<0.01 && a > 0) 0 else 2, digits)
        val body = if (c == "UAH" || c == "PLN" || c == "CZK" || appLang.comma) "$s\u00A0${sign(c)}" else "${sign(c)}$s"
        return if (v < 0) "\u2212$body" else body
    }
    /** A coin's price: kopecks matter only while it is cheap. */
    fun price(v: Double, c: String) = if (v.isFinite() && v >= 1000) money(Math.rint(v), c).replace(ZEROS, "") else money(v, c)
    fun compact(v: Double, c: String): String {
        if (!v.isFinite()) return "—"
        val (d, u) = when { v >= 1e12 -> 1e12 to tr("трлн", "T"); v >= 1e9 -> 1e9 to tr("млрд", "B"); v >= 1e6 -> 1e6 to tr("млн", "M"); else -> return money(v, c) }
        val s = num(BigDecimal(v / d), 0, 2)
        return if (appLang.comma) "$s\u00A0$u\u00A0${sign(c)}" else "${sign(c)}$s$u"
    }
    /** Token amount: enough digits to be useful, never rounded up past what the user has. */
    fun amount(v: BigDecimal, max: Int? = null): String {
        if (v.signum() == 0) return "0"
        val a = v.abs(); val lead = a.precision() - a.scale()
        val d = max ?: when { lead > 5 -> 2; lead > 2 -> 3; lead > 0 -> 5; else -> minOf(4 - lead, 10) }
        val r = v.setScale(d, RoundingMode.DOWN)
        return if (r.signum() == 0) "<" + num(BigDecimal.ONE.movePointLeft(d), 0, d) else num(r, 0, d)
    }
    fun full(v: BigDecimal): String = num(v, 0, 18)
    fun percent(v: Double) = if (!v.isFinite()) "—" else (if (v > 0.004) "+" else if (v < -0.004) "\u2212" else "") + num(BigDecimal(abs(v)), 2, 2) + "%"
    fun rate(v: Double) = if (!v.isFinite()) "—" else num(BigDecimal(v), 0, 2) + "%"
    fun short(a: String, head: Int = 6, tail: Int = 5) = if (a.length <= head + tail + 1) a else a.take(head) + "…" + a.takeLast(tail)
    fun duration(s: Int) = when { s < 60 -> tr("~{0} с", "~{0} s", s); s < 3600 -> tr("~{0} хв", "~{0} min", (s + 30) / 60); else -> tr("~{0} год", "~{0} h", (s + 1800) / 3600) }

    private val loc get() = appLang.locale
    fun time(ms: Long): String = date("HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    fun day(ms: Long): String {
        val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate(); val now = LocalDate.now()
        return when { d == now -> tr("Сьогодні", "Today"); d == now.minusDays(1) -> tr("Учора", "Yesterday"); d.year == now.year -> date(appLang.day).format(d); else -> date(appLang.dayYear).format(d) }
    }
    fun dateTime(ms: Long) = "${day(ms)}, ${time(ms)}"
    fun chartTime(ms: Long, days: Int): String = date(if (days <= 1) "HH:mm" else if (days <= 30) appLang.day.replace("MMMM", "MMM") + ", HH:mm" else appLang.dayYear.replace("MMMM", "MMM")).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    /** Reads what the user typed, whichever decimal separator they used. */
    fun parse(s: String): BigDecimal? = s.replace("\u00A0", "").replace(" ", "").replace(',', '.').takeIf { PLAIN.matches(it) }?.toBigDecimalOrNull()
    /** Digits only: "1e999999999" is a number too, and writing it out would take all the memory there is. */ private val PLAIN = Regex("\\d{0,40}(\\.\\d{0,40})?")
}

fun explain(e: Throwable): String = when (e) {
    is WalletError.NoGas -> tr("Не вистачає {0} на комісію мережі {1}. Поповни баланс {0} і спробуй ще раз.", "Not enough {0} for the {1} network fee. Top up {0} and try again.", e.net.symbol, e.net.title)
    is WalletError.NotEnough -> tr("На балансі менше, ніж потрібно разом із комісією.", "The balance does not cover the amount and the fee.")
    is WalletError.NoPayer -> tr("Сервіс, що бере комісію з {0}, зараз не відповідає. Гроші на місці, спробуй трохи пізніше.", "The service that takes the fee in {0} does not answer right now. Your money is safe, try a little later.", e.coin.symbol)
    is WalletError.Sold -> tr("Цю картинку вже купили або зняли з продажу. Вибери іншу.", "This one has been bought or taken off sale. Choose another.")
    is WalletError.Unwelcome -> tr("OpenSea не продає NFT на цю адресу. Гроші на місці.", "OpenSea does not sell NFTs to this address. Your money is safe.")
    is WalletError.Unclear -> tr("Сховок не зміг перевірити цю купівлю, тому не підписав її. Гроші на місці.", "Skhovok could not check this purchase, so it was not signed. Your money is safe.")
    is WalletError.Wait -> tr("Попередня операція ще в дорозі. Дочекайся її й спробуй знову.", "The one before is still on its way. Wait for it and try again.")
    is WalletError.FeeOverSum -> tr("Комісія мережі {0} більша за цю суму. Надішли більше.", "The {0} network fee is larger than this sum. Send more.", e.net.title)
    is WalletError.InSafe -> tr("{0} лежить у сейфі, тому цю операцію зупинено.", "{0} is in the safe, so this was stopped.", e.asset.symbol)
    is WalletError.Reverted -> tr("Контракт відхилить цю операцію", "The contract would reject this") + (e.reason?.let { ": $it" } ?: ".")
    is WalletError.TooSmall -> tr("Замала сума. Мінімум для цієї мережі: {0}.", "Too small. This network's minimum is {0}.", e.min)
    is WalletError.MustLeave -> tr("Залиш на рахунку щонайменше {0} або надішли все.", "Leave at least {0} on the account or send everything.", e.min)
    is WalletError.NoMemo -> tr("Це адреса біржі. Без коментаря (Memo) вона не дізнається, чиї це гроші. Повернись і впиши його.", "This address belongs to an exchange. Without a comment (memo) it cannot tell whose money this is. Go back and add it.")
    is WalletError.BadRecipient -> tr("На цю адресу не можна надіслати цей токен.", "This token cannot be sent to that address.")
    is WalletError.FeeJumped -> tr("Комісія мережі зросла в кілька разів, тому нічого не підписано. Спробуй ще раз.", "The network fee jumped several times, so nothing was signed. Try again.")
    is WalletError.Rejected -> tr("Мережа не прийняла операцію", "The network did not accept it") + (e.reason?.take(140)?.let { ": $it" } ?: ".")
    is NoRoute -> tr("Для цієї пари й суми зараз немає маршруту. Зміни суму або токен.", "No route for this pair and amount right now. Try another amount or token.")
    is HttpError -> if (e.code == 429) tr("Сервіс просить зачекати. Спробуй за хвилину.", "The service is busy. Try again in a minute.") else tr("Сервіс відповів помилкою {0}. Спробуй ще раз.", "The service answered with error {0}. Try again.", e.code)
    is IllegalStateException -> tr("Відповідь сервісу не пройшла перевірку, тому операцію зупинено.", "The service's answer failed a safety check, so this was stopped.")
    is java.io.IOException -> tr("Немає зв'язку з мережею. Перевір інтернет і спробуй ще раз.", "No connection. Check the internet and try again.")
    else -> tr("Щось пішло не так. Спробуй ще раз.", "Something went wrong. Try again.")
}
