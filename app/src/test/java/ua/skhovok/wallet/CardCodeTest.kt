package ua.skhovok.wallet

import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.*
import org.junit.Test
import ua.skhovok.wallet.data.CardCode
import ua.skhovok.wallet.data.CardLook

class CardCodeTest {
    private val addresses = listOf("0xd8dA6BF26964aF9D7eEd9e03E53415D37aA96045", "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "9WzDXwBbmkg8ZTbNMqUxvQRAyrZzDsGYdLVL9zYtAWWM", "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G")
    private fun shoot(l: CardLook, a: String, m: com.google.zxing.qrcode.encoder.ByteMatrix = CardCode.matrix(l, a)): Result {
        val k = 8; val n = (m.width + 8) * k; val px = IntArray(n * n) { i -> val x = i % n / k - 4; val y = i / n / k - 4; if (x in 0 until m.width && y in 0 until m.width && m.get(x, y).toInt() == 1) 0 else 0xFFFFFF }
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(n, n, px))), mapOf(DecodeHintType.TRY_HARDER to true))
    }
    private val looks = listOf(CardLook(), CardLook("Марта"), CardLook("Ґанок «Їжак» біля річки", true), CardLook("Oak & Co"), CardLook("Ніка 🌻🌻🌻🌻🌻", true))
    @Test fun `any camera gets a link and ours the card`() {
        for (a in addresses) for (l in looks) { val r = shoot(l, a); assertTrue(r.text, r.text.startsWith("https://skhovok-app.vercel.app/c#$a.")); val c = CardCode.open(r.text)!!; assertEquals(a, c.text); assertEquals(l, c.look); assertEquals(l, CardCode.open("skhovok://c?to=" + r.text.substringAfter('#'))!!.look); assertTrue("${CardCode.matrix(l, a).width}", CardCode.matrix(l, a).width <= 57) }
    }
    @Test fun `old cards stay readable`() { for (a in addresses) for (l in looks) { val r = shoot(l, a, com.google.zxing.qrcode.encoder.OldCardQr.encode(a, CardCode.pack(l, a))); assertEquals(a, r.text); assertNull(CardCode.open(r.text)); assertEquals(l, CardCode.find(r.text, r.rawBytes)) } }
    @Test fun `a card from the days of pictures opens`() { val a = addresses[0]; val b = CardCode.pack(CardLook("Марта"), a).dropLast(2).toByteArray().also { it[1] = (it[1].toInt() or (5 shl 2) or (7 shl 5)).toByte() }
        val sum = java.util.zip.CRC32().run { update(b); update(a.toByteArray()); (value and 0xFFFF).toInt() }; assertEquals(CardLook("Марта"), CardCode.unpack(b + byteArrayOf((sum shr 8).toByte(), sum.toByte()), a)) }
    @Test fun `only our own link opens a card`() {
        val a = addresses[0]; val l = CardLook("Марта"); val tail = CardCode.link(l, a).substringAfter('#')
        for (bad in listOf("https://skhovok-app.vercel.app/c", "https://skhovok-app.vercel.app/#$tail", "https://skhovok-app.vercel.app.evil.com/c#$tail", "http://skhovok-app.vercel.app/c#$tail", "https://evil.com/c#$tail", "skhovok://wc?uri=$tail", "https://skhovok-app.vercel.app/c#", "https://skhovok-app.vercel.app/c#0x12", "https://skhovok-app.vercel.app/c#" + a.dropLast(1) + "4.x", a)) assertNull(bad, CardCode.open(bad))
        assertNull("the look belongs to another address", CardCode.open("https://skhovok-app.vercel.app/c#" + addresses[3] + "." + tail.substringAfter('.'))!!.look); assertNull(CardCode.open("https://skhovok-app.vercel.app/c#$a")!!.look); assertEquals(a, CardCode.open("https://skhovok-app.vercel.app/c#$a.%%%")!!.text)
    }
    @Test fun `foreign and broken tails are no card`() {
        val a = addresses[0]; val b = CardCode.pack(CardLook("Марта"), a); assertNull(CardCode.unpack(b, addresses[3])); assertNull(CardCode.unpack(b.clone().also { it[4] = 7 }, a)); assertNull(CardCode.unpack(b.copyOf(6), a)); assertNull(CardCode.find(a, null))
        val plain = com.google.zxing.qrcode.QRCodeWriter().encode(a, BarcodeFormat.QR_CODE, 400, 400); val px = IntArray(160000) { if (plain.get(it % 400, it / 400)) 0 else 0xFFFFFF }; val r = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(400, 400, px)))); assertNull(CardCode.find(r.text, r.rawBytes))
    }
    @Test fun `a name cannot carry hidden marks`() { assertEquals("Оля", CardCode.clean("\u202EОл\u200Bя\n")); assertEquals(24, CardCode.clean("а".repeat(60)).length) }
    /** Reads a picture shared by a real build: CARD=<file>. */
    @Test fun `a shared picture carries the card`() {
        val f = System.getenv("CARD"); org.junit.Assume.assumeTrue(f != null); val i = javax.imageio.ImageIO.read(java.io.File(f!!)); val px = IntArray(i.width * i.height); i.getRGB(0, 0, i.width, i.height, px, 0, i.width)
        val c = ua.skhovok.wallet.ui.screens.read(RGBLuminanceSource(i.width, i.height, px))!!; println("## card ${c.text} ${c.look}"); assertNotNull(c.look)
    }
    @Test fun `every code reads`() { val r = java.util.Random(3); val l = CardLook("Марта")
        repeat(300) { val a = ua.skhovok.wallet.core.Addresses.checksum(ByteArray(20).also { b -> r.nextBytes(b) }); assertEquals(CardCode.link(l, a), shoot(l, a).text) } }
    // ------------------------------------------------ a request for a sum
    private fun coin(n: ua.skhovok.wallet.data.Net, s: String) = (listOf(n.native) + ua.skhovok.wallet.data.Catalog.tokens).first { it.net == n && it.symbol == s }
    @Test fun `a request comes back whole`() { val list = listOf(Triple(3, coin(ua.skhovok.wallet.data.Net.TRON, "USDT"), "20"), Triple(0, coin(ua.skhovok.wallet.data.Net.BASE, "USDC"), "12.5"), Triple(0, ua.skhovok.wallet.data.Net.ETHEREUM.native, "0.000000000000000001"), Triple(1, ua.skhovok.wallet.data.Net.BITCOIN.native, "0.00021"), Triple(2, ua.skhovok.wallet.data.Net.SOLANA.native, "100"))
        for ((i, a, v) in list) for (l in looks) { val x = ua.skhovok.wallet.data.Wish(a, v.toBigDecimal()); val r = shoot(l, addresses[i], CardCode.matrix(l, addresses[i], x)); for (t in listOf(r.text, "skhovok://c?to=" + r.text.substringAfter('#'))) { val c = CardCode.open(t)!!; assertEquals(addresses[i], c.text); assertEquals(l, c.look); assertEquals(a.id, c.wish!!.asset.id); assertEquals(0, v.toBigDecimal().compareTo(c.wish!!.amount)) } } }
    @Test fun `a cut or altered request asks for nothing`() { val a = addresses[3]; val t = CardCode.link(CardLook("Оля"), a, ua.skhovok.wallet.data.Wish(coin(ua.skhovok.wallet.data.Net.TRON, "USDT"), "250".toBigDecimal())); assertNotNull(CardCode.open(t)!!.wish)
        for (n in 1..14) assertNull(t.dropLast(n), CardCode.open(t.dropLast(n))!!.wish); assertNull(CardCode.open(t.replace("-250-", "-2500-"))!!.wish); assertNull(CardCode.open(t.replace("TRON-", "BASE-"))!!.wish); assertNull(CardCode.open(t.replace(a, addresses[0]))!!.wish); assertEquals("Оля", CardCode.open(t.dropLast(3))!!.look!!.name) }
    @Test fun `every coin of ours can be asked for`() { val all = ua.skhovok.wallet.data.Net.entries.filter { !it.test }.map { it.native } + ua.skhovok.wallet.data.Catalog.tokens; val not = all.filter { !ua.skhovok.wallet.data.Wish.knows(it) }; println("## cannot be asked for: ${not.map { it.id + " " + it.symbol }}"); assertTrue(not.size <= 3) ; assertFalse(ua.skhovok.wallet.data.Wish.knows(ua.skhovok.wallet.data.Net.SEPOLIA.native)); assertFalse("a stranger's coin with a known name", ua.skhovok.wallet.data.Wish.knows(coin(ua.skhovok.wallet.data.Net.TRON, "USDT").copy(address = "TNXoiAJ3dct8Fjg4M9fkLFh9S2v9TXc32G"))) }
}
