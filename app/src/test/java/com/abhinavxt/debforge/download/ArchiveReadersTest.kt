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
 * The .rar fixtures under resources/archives are stored (uncompressed) archives written by hand to the RAR4 and RAR5
 * specs, since no rar tool is available: hello.txt + sub/dir/deep.txt, and a "../evil.txt" + good.txt traversal pair.
 */
class ArchiveReadersTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun resource(name: String): File {
        val f = tmp.newFile(name)
        f.writeBytes(javaClass.getResourceAsStream("/archives/$name")!!.readBytes())
        return f
    }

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

    private fun rar(f: File, root: File, check: () -> Unit = {}) =
        FileChannel.open(f.toPath(), StandardOpenOption.READ).use { ArchiveReaders.extractRar(it, ZipExtractor.FileSink(root), check, {}, { null }) }

    private fun sz(f: File, root: File, check: () -> Unit = {}) =
        FileChannel.open(f.toPath(), StandardOpenOption.READ).use { ArchiveReaders.extract7z(it, ZipExtractor.FileSink(root), check, {}, { null }) }

    @Test fun extractsRar4() {
        val root = File(tmp.root, "o4")
        assertEquals(ZipExtractor.Result(2, 0), rar(resource("rar4.rar"), root))
        assertEquals("hello rar", File(root, "hello.txt").readText())
        assertEquals("deep file", File(root, "sub/dir/deep.txt").readText())
    }

    @Test fun extractsRar5() {
        val root = File(tmp.root, "o5")
        assertEquals(ZipExtractor.Result(2, 0), rar(resource("rar5.rar"), root))
        assertEquals("hello rar", File(root, "hello.txt").readText())
        assertEquals("deep file", File(root, "sub/dir/deep.txt").readText())
    }

    @Test fun rarTraversalIsSkipped() {
        for (n in listOf("rar4-traversal.rar", "rar5-traversal.rar")) {
            val root = File(tmp.newFolder(), "out")
            assertEquals(ZipExtractor.Result(1, 1), rar(resource(n), root))
            assertTrue(File(root, "good.txt").exists())
            assertFalse(File(root.parentFile, "evil.txt").exists())
        }
    }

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
        val rroot = File(tmp.root, "orc")
        n = 0
        try {
            rar(resource("rar4.rar"), rroot) { if (++n > 2) throw IllegalStateException("cancel") }
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("cancel", e.message)
            assertFalse(rroot.exists())
        }
    }

    @Test fun damagedArchivesFailAndCleanUp() {
        val bad = tmp.newFile("bad.7z").apply { writeBytes(ByteArray(200) { 7 }) }
        val root = File(tmp.root, "ob")
        try { sz(bad, root); fail() } catch (e: IOException) { assertFalse(root.exists()) }
        val badRar = tmp.newFile("bad.rar").apply { writeBytes(ByteArray(200) { 7 }) }
        try { rar(badRar, root); fail() } catch (e: Exception) { assertFalse(root.exists()) }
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
}
