package com.abhinavxt.debforge.download

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The .rar path needs libarchive's native library, which does not load on the JVM; it is covered by the instrumented
 * RarExtractionTest in androidTest.
 */
class ArchiveReadersTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sevenZ(vararg entries: Pair<String, String>): File {
        val f = tmp.newFile("t.7z")
        f.delete()
        SevenZOutputFile(f).use { z ->
            entries.forEach { (n, c) ->
                val e = SevenZArchiveEntry().apply { name = n; isDirectory = n.endsWith("/") }
                z.putArchiveEntry(e)
                if (!e.isDirectory) z.write(c.toByteArray())
                z.closeArchiveEntry()
            }
        }
        return f
    }

    private fun sz(f: File, root: File, check: () -> Unit = {}) =
        FileChannel.open(f.toPath(), StandardOpenOption.READ).use { ArchiveReaders.extract7z(it, ZipExtractor.FileSink(root), check, {}, { null }) }

    @Test fun extracts7zWithNestedFolders() {
        val root = File(tmp.root, "o7")
        val r = sz(sevenZ("a.txt" to "hi", "d/e/b.txt" to "yo", "dir/" to ""), root)
        assertEquals(ZipExtractor.Result(2, 0), r)
        assertEquals("hi", File(root, "a.txt").readText())
        assertEquals("yo", File(root, "d/e/b.txt").readText())
    }

    @Test fun sevenZTraversalIsSkipped() {
        val root = File(tmp.newFolder(), "out")
        val r = sz(sevenZ("../evil.txt" to "x", "/abs.txt" to "x", "ok.txt" to "y"), root)
        assertEquals(ZipExtractor.Result(1, 2), r)
        assertTrue(File(root, "ok.txt").exists())
        assertFalse(File(root.parentFile, "evil.txt").exists())
    }

    @Test fun cancelStopsAndCleansUp() {
        val root = File(tmp.root, "oc")
        val src = sevenZ("a" to "1", "b" to "2", "c" to "3")
        var n = 0
        try {
            sz(src, root) { if (++n > 3) throw IllegalStateException("cancel") }
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("cancel", e.message)
            assertFalse(root.exists())
        }
    }

    @Test fun damagedArchivesFailAndCleanUp() {
        val bad = tmp.newFile("bad.7z").apply { writeBytes(ByteArray(200) { 7 }) }
        val root = File(tmp.root, "ob")
        try { sz(bad, root); fail() } catch (e: IOException) { assertFalse(root.exists()) }
    }

    @Test fun supportedNamesAndTargetFolder() {
        assertTrue(ZipExtractor.isSupported("A.RAR") && ZipExtractor.isSupported("a.7z") && ZipExtractor.isSupported("a.zip"))
        assertFalse(ZipExtractor.isSupported("a.tar"))
        assertEquals(File(tmp.root, "Show").path, ZipExtractor.targetFolder(File(tmp.root, "Show.7z").path) { false })
        assertEquals(File(tmp.root, "Show").path, ZipExtractor.targetFolder(File(tmp.root, "Show.rar").path) { false })
    }

    @Test fun skippedEntryIsCountedAndNotKept() {
        val root = File(tmp.root, "osk")
        val r = ZipExtractor.extractWith(ZipExtractor.FileSink(root), {}, {}, { null }) { w ->
            w.file("a.txt") { it.write(1) }
            w.file("link") { throw ZipExtractor.SkipEntry }
        }
        assertEquals(ZipExtractor.Result(1, 1), r)
        assertEquals(ZipExtractor.Failure.MULTIPART, ZipExtractor.failureOf(ZipExtractor.MultiPartArchiveException()))
    }

    @Test fun isVolumeNeedsRarMagic() {
        fun head(vararg b: Int) = ByteArray(64).also { h -> b.forEachIndexed { i, v -> h[i] = v.toByte() } }
        val magic = intArrayOf(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07)
        // RAR4: marker, crc16, type, flags (0x01 = volume).
        assertTrue(ArchiveReaders.isVolumeHeader(head(*magic, 0, 0, 0, 0x73, 1, 0), 64))
        assertFalse(ArchiveReaders.isVolumeHeader(head(*magic, 0, 0, 0, 0x73, 0, 0), 64))
        // Not a RAR, but byte 6 is 0 and byte 10 is odd.
        assertFalse(ArchiveReaders.isVolumeHeader(head(0x50, 0x4b, 3, 4, 5, 6, 0, 0, 0, 0, 1, 0), 64))
        assertFalse(ArchiveReaders.isVolumeHeader(ByteArray(64), 4))
    }
}
