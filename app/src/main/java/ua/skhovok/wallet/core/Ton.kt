package ua.skhovok.wallet.core

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.util.Base64

/** TON keeps everything in cells: up to 1023 bits and four references to other cells. The bits after [size] in the last byte are zero. */
class Cell(val bits: ByteArray, val size: Int, val refs: List<Cell> = emptyList()) {
    init { require(size in 0..1023 && refs.size <= 4 && bits.size == (size + 7) / 8) { "bad cell" } }
    val depth: Int = if (refs.isEmpty()) 0 else 1 + refs.maxOf { it.depth }

    /** Two describing bytes and the data; a one marks where unfinished bytes end. */
    internal fun body(): ByteArray { val b = bits.copyOf(); if (size % 8 != 0) b[size / 8] = (b[size / 8].toInt() or (0x80 shr (size % 8))).toByte()
        return byteArrayOf(refs.size.toByte(), (size / 8 + (size + 7) / 8).toByte()) + b }
    val hash: ByteArray by lazy { val w = ByteArrayOutputStream(); w.write(body()); refs.forEach { w.write(it.depth shr 8); w.write(it.depth) }; refs.forEach { w.write(it.hash) }; sha256(w.toByteArray()) }

    /** The cell with everything under it as a "bag of cells", the form in which nodes take messages. */
    fun boc(): ByteArray {
        // Whoever refers to a cell has to come before it; the same cell is written once.
        val order = ArrayList<Cell>(); val seen = HashSet<String>(); fun walk(c: Cell) { if (!seen.add(c.hash.hex())) return; c.refs.asReversed().forEach(::walk); order += c }; walk(this); order.reverse()
        val at = order.withIndex().associate { (i, c) -> c.hash.hex() to i }; check(order.size < 256) { "too many cells" }
        val data = ByteArrayOutputStream(); order.forEach { c -> data.write(c.body()); c.refs.forEach { data.write(at.getValue(it.hash.hex())) } }
        val d = data.toByteArray(); check(d.size < 65536) { "too long" }
        return ByteWriter().bytes("b5ee9c72".unhex()).u8(1).u8(2).u8(order.size).u8(1).u8(0).u8(d.size shr 8).u8(d.size and 0xff).u8(0).bytes(d).done()
    }

    companion object {
        /** Reads a bag with one root. Anything unusual in it is an error. */
        fun read(b: ByteArray): Cell {
            var p = 0; fun u(n: Int): Int { require(n in 1..4 && p + n <= b.size) { "short" }; var v = 0; repeat(n) { v = (v shl 8) or (b[p++].toInt() and 0xff) }; require(v >= 0) { "size" }; return v }
            require(b.size > 10 && b.copyOf(4).hex() == "b5ee9c72") { "not a bag of cells" }; p = 4
            val flags = u(1); val s = flags and 7; val o = u(1); require(s in 1..2 && o in 1..3) { "size" }; val n = u(s); val roots = u(s); u(s); u(o); require(roots == 1 && n in 1..4096) { "roots" }; val root = u(s); if (flags and 0x80 != 0) { require(p + n * o <= b.size); p += n * o }
            class Raw(val bits: ByteArray, val size: Int, val refs: List<Int>)
            val raw = List(n) { i -> val d1 = u(1); val d2 = u(1); require(d1 <= 4) { "special cell" }; val len = (d2 + 1) / 2; require(p + len <= b.size) { "short" }; val x = b.copyOfRange(p, p + len); p += len
                var size = len * 8; if (d2 % 2 == 1) { val last = x[len - 1].toInt() and 0xff; require(last != 0) { "no end" }; val z = Integer.numberOfTrailingZeros(last); size -= z + 1; x[len - 1] = (last and (last - 1)).toByte() }
                Raw(x.copyOf((size + 7) / 8), size, List(d1) { u(s).also { r -> require(r in i + 1 until n) { "order" } } }) }
            val made = arrayOfNulls<Cell>(n); for (i in n - 1 downTo 0) made[i] = raw[i].let { r -> Cell(r.bits, r.size, r.refs.map { made[it]!! }) }
            return made[root]!!
        }
    }
}

class CellBuilder {
    private val b = ByteArray(128); private var n = 0; private val refs = ArrayList<Cell>()
    fun bit(v: Boolean) = apply { check(n < 1023) { "full" }; if (v) b[n / 8] = (b[n / 8].toInt() or (0x80 shr (n % 8))).toByte(); n++ }
    fun uint(v: Long, bits: Int) = apply { require(v >= 0 && (bits >= 63 || v shr bits == 0L)) { "too large" }; for (i in bits - 1 downTo 0) bit(i < 63 && (v shr i) and 1L == 1L) }
    fun bytes(x: ByteArray) = apply { x.forEach { uint(it.toLong() and 0xff, 8) } }
    /** A sum: how many bytes it takes and the bytes. */
    fun coins(v: BigInteger) = apply { require(v.signum() >= 0 && v.bitLength() <= 120) { "bad sum" }; val len = (v.bitLength() + 7) / 8; uint(len.toLong(), 4); for (i in len * 8 - 1 downTo 0) bit(v.testBit(i)) }
    fun address(a: TonAddress?) = apply { if (a == null) uint(0, 2) else { uint(4, 3); uint(a.chain.toLong() and 0xff, 8); bytes(a.hash) } }
    fun ref(c: Cell) = apply { check(refs.size < 4) { "full" }; refs += c }
    fun cell(c: Cell) = apply { for (i in 0 until c.size) bit(c.bits[i / 8].toInt() and (0x80 shr (i % 8)) != 0); c.refs.forEach { ref(it) } }
    fun done() = Cell(b.copyOf((n + 7) / 8), n, refs.toList())
}

/** An address in TON has several spellings: raw, and two short ones that differ only in whether money sent to an empty place comes back. */
class TonAddress(val chain: Int, val hash: ByteArray) {
    init { require(chain in -1..0 && hash.size == 32) { "bad address" } }
    val raw get() = "$chain:${hash.hex()}"
    fun text(bounce: Boolean): String { val x = byteArrayOf(if (bounce) 0x11 else 0x51, chain.toByte()) + hash; return Base64.getUrlEncoder().encodeToString(x + crc16(x)) }
    override fun equals(other: Any?) = other is TonAddress && other.chain == chain && other.hash.contentEquals(hash)
    override fun hashCode() = hash.contentHashCode()

    companion object {
        private val RAW = Regex("(-1|0):[0-9a-fA-F]{64}")
        /** Null for anything that is not an address of the main network. */
        fun parse(t: String): TonAddress? {
            if (RAW.matches(t)) return TonAddress(t.substringBefore(':').toInt(), t.substringAfter(':').unhex())
            if (t.length != 48) return null; val b = runCatching { Base64.getUrlDecoder().decode(t.replace('+', '-').replace('/', '_')) }.getOrNull() ?: return null
            // 0x80 on top of the first byte marks the test network.
            if (b.size != 36 || b[0].toInt() !in listOf(0x11, 0x51) || b[1].toInt() !in -1..0 || !crc16(b.copyOf(34)).contentEquals(b.copyOfRange(34, 36))) return null
            return TonAddress(b[1].toInt(), b.copyOfRange(2, 34))
        }
        private fun crc16(b: ByteArray): ByteArray { var c = 0; for (x in b) { c = c xor ((x.toInt() and 0xff) shl 8); repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1 }; c = c and 0xffff }; return byteArrayOf((c shr 8).toByte(), c.toByte()) }
    }
}

/** The usual fourth wallet contract, the same that other wallets make from the same phrase. */
object Ton {
    private const val WALLET = 698_983_191L
    private val code by lazy { Cell.read(CODE.unhex()) }

    private fun state(pub: ByteArray): Cell { val data = CellBuilder().uint(0, 32).uint(WALLET, 32).bytes(pub).bit(false).done(); return CellBuilder().uint(6, 5).ref(code).ref(data).done() }
    fun address(pub: ByteArray) = TonAddress(0, state(pub).hash)

    /** Words for the recipient. Exchanges tell by them whose money has come. */
    fun comment(t: String): Cell { val all = ByteArray(4) + t.toByteArray(); var next: Cell? = null
        for (part in all.toList().chunked(123).asReversed()) next = CellBuilder().bytes(part.toByteArray()).apply { next?.let { ref(it) } }.done(); return next!! }
    fun jetton(to: TonAddress, me: TonAddress, amount: BigInteger, note: String?): Cell = CellBuilder().uint(0x0f8a7ea5, 32).uint(0, 64).coins(amount).address(to).address(me).bit(false).coins(BigInteger.ONE)
        .apply { if (note.isNullOrEmpty()) bit(false) else bit(true).ref(comment(note)) }.done()

    /** What the wallet is told to send. [all] sends whatever is left on it. */
    class Order(val to: TonAddress, val value: BigInteger, val body: Cell?, /** Money for a contract that is not there or refuses it comes back. */ val bounce: Boolean, val all: Boolean = false)
    /** A signed request to the wallet: [boc] is for a node, [hash] is the number under which explorers show it. */
    class Signed(val boc: ByteArray, val hash: String)

    fun sign(o: Order, seed: ByteArray, seqno: Long, until: Long, /** The first payment also puts the wallet's own contract in place. */ fresh: Boolean): Signed = seal(o, ed25519Public(seed), seqno, until, fresh) { ed25519Sign(seed, it) }
    internal fun seal(o: Order, pub: ByteArray, seqno: Long, until: Long, fresh: Boolean, sign: (ByteArray) -> ByteArray): Signed {
        val out = CellBuilder().bit(false).bit(true).bit(o.bounce).bit(false).address(null).address(o.to).coins(o.value).bit(false).coins(BigInteger.ZERO).coins(BigInteger.ZERO).uint(0, 64).uint(0, 32).bit(false)
            .apply { if (o.body == null) bit(false) else bit(true).ref(o.body) }.done()
        // 3: the fee is paid on top and a refused step does not hold the wallet up; 130: the same, and all that is left goes along.
        val order = CellBuilder().uint(WALLET, 32).uint(until, 32).uint(seqno, 32).uint(0, 8).uint(if (o.all) 130 else 3, 8).ref(out).done()
        val body = CellBuilder().bytes(sign(order.hash)).cell(order).done(); val me = address(pub)
        fun message(init: Cell?) = CellBuilder().uint(2, 2).address(null).address(me).coins(BigInteger.ZERO).apply { if (init == null) bit(false) else bit(true).bit(true).ref(init) }.bit(true).ref(body).done()
        return Signed(message(if (fresh) state(pub) else null).boc(), message(null).hash.hex())
    }

    private const val CODE = "b5ee9c72010214010002d4000114ff00f4a413f4bcf2c80b01020120020f020148030602e6d001d0d3032171b0925f04e022d749c120925f04e002d31f218210706c7567bd22821064737472bdb0925f05e003fa403020fa4401c8ca07cbffc9d0ed44d0810140d721f404305c810108f40a6fa131b3925f07e005d33fc8258210706c7567ba923830e30d03821064737472ba925f06e30d0405007801fa00f40430f8276f2230500aa121bef2e0508210706c7567831eb17080185004cb0526cf1658fa0219f400cb6917cb1f5260cb3f20c98040fb0006008a5004810108f45930ed44d0810140d720c801cf16f400c9ed540172b08e23821064737472831eb17080185005cb055003cf1623fa0213cb6acb1fcb3fc98040fb00925f03e2020120070e020120080d020158090a003db29dfb513420405035c87d010c00b23281f2fff274006040423d029be84c600201200b0c0019adce76a26840206b90eb85ffc00019af1df6a26840106b90eb858fc00011b8c97ed44d0d70b1f80059bd242b6f6a2684080a06b90fa0218470d4080847a4937d29910ce6903e9ff9837812801b7810148987159f318404f8f28308d71820d31fd31fd31f02f823bbf264ed44d0d31fd31fd3fff404d15143baf2a15151baf2a205f901541064f910f2a3f80024a4c8cb1f5240cb1f5230cbff5210f400c9ed54f80f01d30721c0009f6c519320d74a96d307d402fb00e830e021c001e30021c002e30001c0039130e30d03a4c8cb1f12cb1fcbff10111213006ed207fa00d4d422f90005c8ca0715cbffc9d077748018c8cb05cb0222cf165005fa0214cb6b12ccccc973fb00c84014810108f451f2a7020070810108d718fa00d33fc8542047810108f451f2a782106e6f746570748018c8cb05cb025006cf165004fa0214cb6a12cb1fcb3fc973fb0002006c810108d718fa00d33f305224810108f459f2a782106473747270748018c8cb05cb025005cf165003fa0213cb6acb1f12cb3fc973fb00000af400c9ed54"
}
