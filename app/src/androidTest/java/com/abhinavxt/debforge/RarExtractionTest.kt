package com.abhinavxt.debforge

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abhinavxt.debforge.download.ArchiveReaders
import com.abhinavxt.debforge.download.ZipExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the libarchive-backed RAR reader on a device (the native library cannot load on the JVM). The fixtures in
 * assets/rar are small hand-assembled archives (stored, no compression; no rar tool was available): RAR4 and RAR5 with a nested
 * file, "../" name pairs, plus password-protected, multi-volume and damaged ones.
 */
@RunWith(AndroidJUnit4::class)
internal class RarExtractionTest {
    private class MemSink : ZipExtractor.Sink {
        val files = LinkedHashMap<String, ByteArrayOutputStream>()
        var discarded = false
        override fun open(rel: String): OutputStream = ByteArrayOutputStream().also { files[rel] = it }
        override fun discard() { discarded = true; files.clear() }
    }

    private fun run(name: String, sink: ZipExtractor.Sink = MemSink(), check: () -> Unit = {}): ZipExtractor.Result {
        val ctx = InstrumentationRegistry.getInstrumentation()
        val f = File(ctx.targetContext.cacheDir, name).also { it.writeBytes(ctx.context.assets.open("rar/$name").readBytes()) }
        FileChannel.open(f.toPath(), StandardOpenOption.READ).use {
            return ArchiveReaders.extractRar(it, sink, check, {}, { null })
        }
    }

    private fun assertExtracts(name: String) {
        val sink = MemSink()
        val r = run(name, sink)
        assertEquals(setOf("hello.txt", "sub/dir/deep.txt"), sink.files.keys)
        assertEquals("hello rar", sink.files["hello.txt"].toString())
        assertEquals("deep file", sink.files["sub/dir/deep.txt"].toString())
        assertEquals(ZipExtractor.Result(2, 0), r)
    }

    @Test fun rar4Extracts() { assertExtracts("rar4.rar") }
    @Test fun rar5Extracts() { assertExtracts("rar5.rar") }

    @Test fun traversalNamesAreSkipped() {
        for (n in listOf("rar4-traversal.rar", "rar5-traversal.rar")) {
            val sink = MemSink()
            assertEquals(ZipExtractor.Result(1, 1), run(n, sink))
            assertEquals(setOf("good.txt"), sink.files.keys)
        }
    }

    @Test fun symlinksAreNotWrittenAsFiles() {
        val sink = MemSink()
        run("rar4_symlink.rar", sink)
        assertEquals(setOf("a.txt"), sink.files.keys)
    }

    @Test fun nonRarNamedRarIsCorruptNotMultiPart() {
        val e = assertThrows(IOException::class.java) { run("not_rar.rar") }
        assertTrue(e.toString(), e !is ZipExtractor.MultiPartArchiveException)
    }

    @Test fun encryptedRar4() { assertThrows(ZipExtractor.EncryptedArchiveException::class.java) { run("rar4_encrypted.rar") } }
    @Test fun encryptedRar5() { assertThrows(ZipExtractor.EncryptedArchiveException::class.java) { run("rar5_encrypted.rar") } }
    @Test fun multiVolumeRar4() { assertThrows(ZipExtractor.MultiPartArchiveException::class.java) { run("rar4_multivolume.rar") } }
    @Test fun multiVolumeRar5() { assertThrows(ZipExtractor.MultiPartArchiveException::class.java) { run("rar5_multivolume.rar") } }

    @Test fun corruptFailsCleanly() {
        val sink = MemSink()
        val e = assertThrows(IOException::class.java) { run("corrupt.rar", sink) }
        assertTrue(e.toString(), ZipExtractor.failureOf(e) != ZipExtractor.Failure.NO_SPACE)
        assertTrue(sink.discarded)
    }

    @Test fun cancelStops() {
        val e = assertThrows(IllegalStateException::class.java) { run("rar5.rar", check = { throw IllegalStateException("cancelled") }) }
        assertEquals("cancelled", e.message)
    }
}
