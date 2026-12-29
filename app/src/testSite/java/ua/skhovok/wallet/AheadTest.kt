package ua.skhovok.wallet

import org.junit.*
import org.junit.Assert.*
import java.io.File

/** Only the build that installs its own updates makes the list of code. */
class AheadTest {
    /** The companion made on the phone has to be the one the build tools make. DM=<their file>, APK=<the APK>. */
    @Test fun `the code list is translated the way Android expects`() { val apk = System.getenv("APK"); Assume.assumeTrue(apk != null); val to = File.createTempFile("code", ".dm"); assertTrue(androidx.profileinstaller.Ahead.write(File(apk!!), to)); fun all(f: File) = java.util.zip.ZipFile(f).use { z -> z.entries().asSequence().associate { it.name to z.getInputStream(it).readBytes().toList() } }
        System.getenv("OUT")?.let { to.copyTo(File(it), true) }; val mine = all(to); val theirs = all(File(System.getenv("DM")!!)); println("## code list ${mine.mapValues { it.value.size }}"); assertEquals(theirs.keys, mine.keys); for (k in theirs.keys) assertEquals(k, theirs[k], mine[k]) }
}
