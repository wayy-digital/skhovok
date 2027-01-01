package ua.skhovok.wallet.data

import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.CardQr
import com.google.zxing.qrcode.encoder.Encoder
import ua.skhovok.wallet.core.Addresses
import ua.skhovok.wallet.core.Family
import ua.skhovok.wallet.core.hex
import ua.skhovok.wallet.core.unhex
import java.math.BigDecimal
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.CRC32

/** What a scanner found: the text, the visiting card when the code came from Skhovok, and the sum it asks for. */
class Code(val text: String, val look: CardLook?, val wish: Wish? = null, /** The addresses of a card for several networks, the first one is [text]. */ val all: List<String> = emptyList())

/** A request for money: this much of this coin. Only coins that every Skhovok knows by itself can be asked for. */
data class Wish(val asset: Asset, val amount: BigDecimal) {
    /** NETWORK-COIN-SUM and a check, so that a link cut short by a messenger does not ask for another sum. */
    fun pack(address: String): String { val t = "${asset.net.name}-${asset.symbol}-${amount.stripTrailingZeros().toPlainString()}"; return "$t-" + sum(t, address) }
    companion object {
        private val SUM = Regex("\\d{1,15}(\\.\\d{1,18})?")
        private fun sum(t: String, address: String) = "%04x".format(CRC32().run { update("$t@$address".toByteArray()); value and 0xFFFF })
        fun knows(a: Asset) = coin(a.net, a.symbol)?.id == a.id
        private fun coin(n: Net, symbol: String) = if (n.test) null else n.native.takeIf { it.symbol == symbol } ?: Catalog.tokens.filter { it.net == n && it.symbol == symbol }.singleOrNull()
        fun open(t: String, address: String): Wish? { val p = t.split('-'); if (p.size != 4 || sum(t.substringBeforeLast('-'), address) != p[3] || !SUM.matches(p[2])) return null
            val net = Net.entries.firstOrNull { it.name == p[0] && it.family == Addresses.detect(address) } ?: return null; val a = coin(net, p[1]) ?: return null
            return Wish(a, p[2].toBigDecimal()).takeIf { it.amount.stripTrailingZeros().scale() <= a.decimals && it.amount.signum() > 0 } }
    }
}

/** Turns a card's look into a few bytes and back: a mark, the settings, the name, and a check tied to the address. */
object CardCode {
    private const val MARK = 0x5B
    private val short: Charset = Charset.forName("windows-1251")

    private fun sum(b: ByteArray, address: String): Int = CRC32().run { update(b); update(address.toByteArray()); (value and 0xFFFF).toInt() }
    /** Letters only: marks that turn or hide text could make one name look like another. */
    fun clean(name: String) = name.filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }.trim().take(24)

    fun pack(l: CardLook, address: String): ByteArray {
        var name = clean(l.name); val plain = short.newEncoder().canEncode(name); while (name.toByteArray().size > 48) name = name.dropLast(1)
        val n = name.toByteArray(if (plain) short else Charsets.UTF_8); val set = (if (l.hide) 1 else 0) or (if (plain) 0 else 2)
        val b = byteArrayOf(MARK.toByte(), set.toByte(), n.size.toByte()) + n; val c = sum(b, address); val one = b + byteArrayOf((c shr 8).toByte(), c.toByte()); if (!People.ID.matches(l.pic)) return one
        // The number of the photo stands after the check, where versions before 1.36.0 do not look.
        val id = l.pic.unhex(); val k = sum(id, address); return one + id + byteArrayOf((k shr 8).toByte(), k.toByte())
    }
    /** Until 1.20.0 the upper bits of the settings held the picture of the card; they are passed over. */
    fun unpack(b: ByteArray, address: String): CardLook? {
        if (b.size < 5 || b[0].toInt() != MARK) return null
        val n = b[2].toInt() and 0xFF; if (b.size < n + 5) return null
        val c = ((b[n + 3].toInt() and 0xFF) shl 8) or (b[n + 4].toInt() and 0xFF); if (c != sum(b.copyOf(n + 3), address)) return null
        val set = b[1].toInt() and 0xFF
        val id = if (b.size == n + 13) b.copyOfRange(n + 5, n + 11).takeIf { sum(it, address) == (((b[n + 11].toInt() and 0xFF) shl 8) or (b[n + 12].toInt() and 0xFF)) } else null
        return CardLook(clean(String(b, 3, n, if (set and 2 == 0) short else Charsets.UTF_8)), set and 1 == 1, pic = id?.hex().orEmpty())
    }
    /**
     * What the code on a card says: a link that any phone camera opens. With Skhovok on the phone Android hands it to the app, otherwise a page
     * offers to download it. The address and the look follow the "#", and that part of a link never leaves the phone.
     */
    fun link(l: CardLook, address: String, wish: Wish? = null) = "$PAGE#$address." + Base64.getUrlEncoder().withoutPadding().encodeToString(pack(l, address)) + (wish?.let { "." + it.pack(address) } ?: "")
    /** One link for all the networks of a wallet: "all", the look, the addresses and a check, so that a cut link shows nothing instead of half. */
    fun link(l: CardLook, all: Map<Family, String>): String { val list = ORDER.mapNotNull { all[it] }; if (list.size == 1) return link(l, list[0])
        val t = Base64.getUrlEncoder().withoutPadding().encodeToString(pack(l, list[0])) + "." + list.joinToString("~"); return "$PAGE#all.$t.${"%04x".format(sum(t.toByteArray(), "all"))}" }
    private val ORDER = listOf(Family.TRON, Family.EVM, Family.SOL, Family.BTC, Family.LTC, Family.DOGE, Family.TON)
    private fun openAll(rest: String): Code? { val p = rest.take(600).split('.'); if (p.size != 4 || "%04x".format(sum("${p[1]}.${p[2]}".toByteArray(), "all")) != p[3]) return null
        val list = p[2].split('~').map { r -> Addresses.detect(r)?.let { Addresses.normalize(it, r) } ?: return null }; if (list.size !in 2..ORDER.size || list.distinctBy { Addresses.detect(it) }.size < list.size) return null
        return Code(list[0], runCatching { unpack(Base64.getUrlDecoder().decode(p[1]), list[0]) }.getOrNull(), null, list) }
    /** Reads a card out of its link, or out of the one that the page opens the app with. Null for anything else. */
    fun open(text: String): Code? { val t = text.trim(); val rest = STARTS.firstOrNull { t.startsWith(it, true) }?.let { t.substring(it.length) } ?: return null
        if (rest.startsWith("all.")) return openAll(rest)
        val raw = rest.substringBefore('.').take(100); val a = Addresses.detect(raw)?.let { Addresses.normalize(it, raw) } ?: return null
        val part = rest.take(400).split('.', limit = 3)
        return Code(a, runCatching { unpack(Base64.getUrlDecoder().decode(part.getOrElse(1) { "" }.take(120)), a) }.getOrNull(), part.getOrNull(2)?.let { Wish.open(it, a) }) }
    const val PAGE = "https://skhovok-app.vercel.app/c"
    private val STARTS = listOf("$PAGE#", "skhovok://c?to=")

    /** About one code in seventy happens to hold a pattern that confuses readers. The same text can be masked in eight ways, so the first one that reads well is taken. */
    fun matrix(l: CardLook, address: String, wish: Wish? = null): ByteMatrix { val t = link(l, address, wish); val first = Encoder.encode(t, ErrorCorrectionLevel.Q).matrix
        return if (reads(first, t)) first else (0..7).asSequence().map { Encoder.encode(t, ErrorCorrectionLevel.Q, mapOf(EncodeHintType.QR_MASK_PATTERN to it)).matrix }.firstOrNull { reads(it, t) } ?: first }
    private fun reads(m: ByteMatrix, text: String): Boolean { val k = 6; val n = (m.width + 8) * k
        val px = IntArray(n * n) { i -> val x = i % n / k - 4; val y = i / n / k - 4; if (x in 0 until m.width && y in 0 until m.width && m.get(x, y).toInt() == 1) 0 else 0xFFFFFF }
        return runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(n, n, px)))).text == text }.getOrDefault(false) }
    /** Before 1.17.0 the code held a bare address and the look was hidden behind it. */
    fun find(text: String, raw: ByteArray?): CardLook? = raw?.let { r -> CardQr.tails(r).firstNotNullOfOrNull { unpack(it, text) } }
}
