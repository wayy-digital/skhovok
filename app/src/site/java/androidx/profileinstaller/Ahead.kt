package androidx.profileinstaller

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * A new version comes with a list of code worth turning into machine code. Installed on its own, Android would only get to it at night, while the
 * phone is charging, and until then every list would jerk. Handed over next to the APK, the same list is used during the installation.
 * This lives in the library's package because the library keeps its translator between formats to itself.
 */
object Ahead {
    /** Writes the companion of [apk] to [to]. Android 12 and later; false when the APK has no such list. */
    fun write(apk: File, to: File): Boolean = ZipFile(apk).use { z ->
        val prof = z.getEntry("assets/dexopt/baseline.prof") ?: return false; val meta = z.getEntry("assets/dexopt/baseline.profm") ?: return false
        val names = z.getInputStream(meta).use { it.readBytes() }; val want = ProfileVersion.V015_S
        val list = z.getInputStream(prof).use { i -> ProfileTranscoder.readProfile(i, ProfileTranscoder.readHeader(i, ProfileTranscoder.MAGIC_PROF), "") }
        val full = names.inputStream().use { i -> ProfileTranscoder.readMeta(i, ProfileTranscoder.readHeader(i, ProfileTranscoder.MAGIC_PROFM), want, list) }
        val out = ByteArrayOutputStream(); ProfileTranscoder.writeHeader(out, want); if (!ProfileTranscoder.transcodeAndWriteBody(out, want, full)) return false
        ZipOutputStream(to.outputStream()).use { o -> for ((n, b) in listOf("primary.prof" to out.toByteArray(), "primary.profm" to names)) {
            o.putNextEntry(ZipEntry(n).apply { method = ZipEntry.STORED; size = b.size.toLong(); compressedSize = size; crc = CRC32().apply { update(b) }.value }); o.write(b); o.closeEntry() } }
        true }
}
