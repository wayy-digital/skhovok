package com.google.zxing.qrcode.encoder

/**
 * Codes of cards shared before 1.17.0. After its text a code is filled up with meaningless bytes, which every reader skips;
 * the look of the card went in their place. Such pictures are still around, so they have to be readable.
 */
object CardQr {
    /** The bytes after the text, given everything a reader found in the code. The length of the text takes one byte in small codes and two in large ones. */
    fun tails(raw: ByteArray): List<ByteArray> {
        fun u(i: Int) = raw.getOrElse(i) { 0 }.toInt() and 0xFF
        if (u(0) shr 4 != 4) return emptyList()
        val small = ((u(0) and 15) shl 4) or (u(1) shr 4); val large = ((u(0) and 15) shl 12) or (u(1) shl 4) or (u(2) shr 4)
        return listOf(small + 2, large + 3).filter { it < raw.size }.map { raw.copyOfRange(it, raw.size) }
    }
}
