package com.google.zxing.qrcode.encoder

import com.google.zxing.common.BitArray
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.decoder.Version

/** Draws a card's code the way it was before 1.17.0. */
object OldCardQr {
    private val level = ErrorCorrectionLevel.Q

    fun encode(text: String, extra: ByteArray): ByteMatrix {
        val body = text.toByteArray(Charsets.ISO_8859_1)
        for (n in 1..20) {
            val v = Version.getVersionForNumber(n); val blocks = v.getECBlocksForLevel(level); val room = v.totalCodewords - blocks.totalECCodewords; val head = if (n < 10) 8 else 16
            if (body.size + 1 + head / 8 + extra.size > room) continue
            val bits = BitArray(); bits.appendBits(4, 4); bits.appendBits(body.size, head); body.forEach { bits.appendBits(it.toInt() and 0xFF, 8) }; bits.appendBits(0, 4)
            extra.forEach { bits.appendBits(it.toInt() and 0xFF, 8) }; var pad = 0; while (bits.sizeInBytes < room) bits.appendBits(if (pad++ % 2 == 0) 0xEC else 0x11, 8)
            val all = Encoder.interleaveWithECBytes(bits, v.totalCodewords, room, blocks.numBlocks); val m = ByteMatrix(v.dimensionForVersion, v.dimensionForVersion)
            val mask = (0..7).minBy { k -> MatrixUtil.buildMatrix(all, level, v, k, m); MaskUtil.applyMaskPenaltyRule1(m) + MaskUtil.applyMaskPenaltyRule2(m) + MaskUtil.applyMaskPenaltyRule3(m) + MaskUtil.applyMaskPenaltyRule4(m) }
            MatrixUtil.buildMatrix(all, level, v, mask, m); return m
        }
        throw IllegalArgumentException("too long")
    }
}
