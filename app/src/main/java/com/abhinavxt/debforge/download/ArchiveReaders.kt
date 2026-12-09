package com.abhinavxt.debforge.download

import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile

/**
 * The .rar (libarchive, RAR4 and RAR5) and .7z (commons-compress + xz) readers behind [ZipExtractor]. Both read through a
 * seekable channel over the archive file, so nothing is loaded whole. Password-protected archives end in
 * [ZipExtractor.EncryptedArchiveException]; multi-volume RARs are not followed ([ZipExtractor.MultiPartArchiveException]).
 * Archives needing more memory than is safe to give them end in [ZipExtractor.UnsupportedArchiveException].
 */
internal object ArchiveReaders {
    /** Most memory a 7z may ask for (decoder dictionaries): 128 MiB, and at most a third of the heap; beyond that the archive is refused. */
    private fun sevenZMemoryKiB(): Int = minOf(128L * 1024, Runtime.getRuntime().maxMemory() / 3 / 1024).toInt()

    fun extract7z(
        channel: SeekableByteChannel, sink: ZipExtractor.Sink, check: () -> Unit, onProgress: (Int) -> Unit, freeBytes: () -> Long?,
    ): ZipExtractor.Result = guard {
        ZipExtractor.extractWith(sink, check, onProgress, freeBytes) { w ->
            SevenZFile.builder().setSeekableByteChannel(channel).setMaxMemoryLimitKiB(sevenZMemoryKiB()).get().use { sz ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    check()
                    val entry = sz.nextEntry ?: break
                    if (entry.isDirectory || entry.isAntiItem) continue
                    w.file(entry.name ?: "") { out ->
                        while (true) {
                            val n = sz.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
        }
    }

    fun extractRar(
        channel: SeekableByteChannel, sink: ZipExtractor.Sink, check: () -> Unit, onProgress: (Int) -> Unit, freeBytes: () -> Long?,
    ): ZipExtractor.Result = guard {
        ZipExtractor.extractWith(sink, check, onProgress, freeBytes) { w ->
            if (isVolume(channel)) throw ZipExtractor.MultiPartArchiveException()
            val a = Archive.readNew()
            try {
                // Only the two RAR formats: nothing else is ever probed in a file named .rar.
                Archive.readSupportFormatRar(a)
                Archive.readSupportFormatRar5(a)
                val src = ChannelSource(channel)
                Archive.readSetCallbackData(a, src)
                Archive.readSetReadCallback(a, Archive.ReadCallback<ChannelSource> { _, s -> s.read() })
                Archive.readSetSkipCallback(a, Archive.SkipCallback<ChannelSource> { _, s, n -> s.skip(n) })
                Archive.readSetSeekCallback(a, Archive.SeekCallback<ChannelSource> { _, s, off, whence -> s.seek(off, whence) })
                Archive.readOpen1(a)
                val buf = ByteBuffer.allocateDirect(64 * 1024)
                while (true) {
                    check()
                    val entry = Archive.readNextHeader(a)
                    if (entry == 0L) break
                    // Folders, symlinks and devices are not files (written out they would be empty ones); an unset type counts as a file.
                    val type = ArchiveEntry.filetype(entry)
                    if (type != 0 && type != ArchiveEntry.AE_IFREG) continue
                    if (ArchiveEntry.isEncrypted(entry)) throw ZipExtractor.EncryptedArchiveException()
                    w.file(ArchiveEntry.pathnameUtf8(entry) ?: "") { out ->
                        val bytes = ByteArray(buf.capacity())
                        while (true) {
                            buf.clear()
                            Archive.readData(a, buf)
                            val n = buf.position() // readData advances the position by what it wrote; 0 means end of entry
                            if (n == 0) break
                            buf.flip()
                            buf.get(bytes, 0, n)
                            out.write(bytes, 0, n)
                        }
                    }
                }
            } catch (e: ArchiveException) {
                // libarchive cannot read encrypted RAR content and often reports that without a message.
                if (Archive.readHasEncryptedEntries(a) > 0) throw ZipExtractor.EncryptedArchiveException(e)
                throw e
            } finally {
                runCatching { Archive.readClose(a) }
                runCatching { Archive.readFree(a) }
            }
        }
    }

    /**
     * True when the archive's main header says it is one volume of a set (RAR4 flag 0x01, RAR5 archive flag 0x01). libarchive
     * would only fail with "truncated" on the first split file, so this is checked up front.
     */
    private fun isVolume(ch: SeekableByteChannel): Boolean {
        val head = ByteBuffer.allocate(64)
        ch.position(0)
        while (head.hasRemaining() && ch.read(head) > 0) { /* fill */ }
        ch.position(0)
        return isVolumeHeader(head.array(), head.position())
    }

    /** [b] holds the first [n] bytes of the file. */
    internal fun isVolumeHeader(b: ByteArray, n: Int): Boolean {
        val magic = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07)
        if (n < 8 || !magic.indices.all { b[it] == magic[it] }) return false
        fun u(i: Int) = if (i < n) b[i].toInt() and 0xff else 0
        if (n >= 12 && b[6].toInt() == 0) return u(10) and 0x01 != 0 // RAR4: marker, crc16, type, flags
        if (n < 8 || b[6].toInt() != 1) return false
        var i = 12 // RAR5: marker (8), crc32 (4), then vints
        fun vint(): Int { var r = 0; var sh = 0; while (i < n) { val x = u(i++); r = r or ((x and 0x7f) shl sh); sh += 7; if (x < 0x80) break }; return r }
        vint() // header size
        if (vint() != 1) return false // main archive header
        val hf = vint()
        if (hf and 1 != 0) vint() // extra size
        if (hf and 2 != 0) vint() // data size
        return vint() and 1 != 0
    }

    /** Maps the libraries' own exceptions (also when wrapped by them) to the extractor's; anything else passes through. */
    private fun <T> guard(block: () -> T): T = try {
        block()
    } catch (t: OutOfMemoryError) {
        throw ZipExtractor.UnsupportedArchiveException(t)
    } catch (t: Exception) {
        throw mapped(t) ?: if (t is ArchiveException) IOException("Could not read the rar archive", t) else t
    }

    private fun mapped(t: Throwable): IOException? {
        for (c in generateSequence(t) { it.cause }.take(6)) when {
            c is PasswordRequiredException -> return ZipExtractor.EncryptedArchiveException(c)
            c is MemoryLimitException || c is OutOfMemoryError -> return ZipExtractor.UnsupportedArchiveException(c)
            c is ArchiveException -> rarMessage(c.message)?.let { return it(c) }
        }
        return null
    }

    // libarchive reports these only as text; match on its wording (see rar.c / rar5.c).
    private fun rarMessage(m: String?): ((Throwable) -> IOException)? {
        val s = m?.lowercase() ?: return null
        return when {
            "passphrase" in s || "encrypt" in s || "password" in s -> { c -> ZipExtractor.EncryptedArchiveException(c) }
            "volume" in s || "multivolume" in s || "multi-volume" in s -> { c -> ZipExtractor.MultiPartArchiveException(c) }
            "unsupported" in s || "not supported" in s || "unavailable" in s -> { c -> ZipExtractor.UnsupportedArchiveException(c) }
            else -> null
        }
    }

    /** The archive file as libarchive's read/skip/seek callbacks see it; the channel belongs to the caller, which closes it. */
    private class ChannelSource(private val ch: SeekableByteChannel) {
        private val buf = ByteBuffer.allocateDirect(64 * 1024)
        private val size = ch.size()

        fun read(): ByteBuffer? = try {
            buf.clear()
            val n = ch.read(buf)
            if (n <= 0) null else buf.also { it.flip() }
        } catch (e: IOException) { throw ArchiveException(Archive.ERRNO_FATAL, e.message, e) }

        fun skip(n: Long): Long = try {
            val to = minOf(ch.position() + n, size)
            (to - ch.position()).also { ch.position(to) }
        } catch (e: IOException) { throw ArchiveException(Archive.ERRNO_FATAL, e.message, e) }

        fun seek(offset: Long, whence: Int): Long = try {
            val to = when (whence) { 1 -> ch.position() + offset; 2 -> size + offset; else -> offset }
            if (to < 0) throw ArchiveException(Archive.ERRNO_FATAL, "seek before the start")
            ch.position(to)
            to
        } catch (e: IOException) { throw ArchiveException(Archive.ERRNO_FATAL, e.message, e) }
    }
}
