package com.abhinavxt.debforge.download

import com.github.junrar.Archive
import com.github.junrar.ArchiveOptions
import com.github.junrar.exception.InitDeciphererFailedException
import com.github.junrar.exception.MissingNextVolumeException
import com.github.junrar.exception.MissingPreviousVolumeException
import com.github.junrar.exception.RarException
import com.github.junrar.exception.UnsafeLinkException
import com.github.junrar.exception.UnsupportedDictionarySizeException
import com.github.junrar.exception.UnsupportedRarEncryptedException
import com.github.junrar.exception.UnsupportedRarMethodException
import com.github.junrar.exception.UnsupportedRarVersionException
import com.github.junrar.exception.WrongPasswordException
import com.github.junrar.io.SeekableReadOnlyByteChannel
import com.github.junrar.volume.Volume
import com.github.junrar.volume.VolumeManager
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile

/**
 * The .rar (junrar, RAR4 and RAR5) and .7z (commons-compress + xz) readers behind [ZipExtractor]. Both read through a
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
            val manager = object : VolumeManager {
                override fun nextVolume(archive: Archive, last: Volume?): Volume? =
                    if (last == null) ChannelVolume(archive, channel) else null
            }
            Archive(manager, ArchiveOptions.builder().build()).use { rar ->
                if (rar.isEncrypted) throw ZipExtractor.EncryptedArchiveException()
                while (true) {
                    check()
                    val header = rar.nextFileHeader() ?: break
                    if (header.isDirectory) continue
                    if (header.isEncrypted) throw ZipExtractor.EncryptedArchiveException()
                    if (header.isSplitAfter || header.isSplitBefore) throw ZipExtractor.MultiPartArchiveException()
                    w.file(header.fileName ?: "") { out ->
                        try { rar.extractFile(header, out) } catch (e: UnsafeLinkException) { throw ZipExtractor.SkipEntry }
                    }
                }
            }
        }
    }

    /** Maps the libraries' own exceptions (also when wrapped by them) to the extractor's; anything else passes through. */
    private fun <T> guard(block: () -> T): T = try {
        block()
    } catch (t: OutOfMemoryError) {
        throw ZipExtractor.UnsupportedArchiveException(t)
    } catch (t: Exception) {
        throw mapped(t) ?: if (t is RarException) IOException("Could not read the rar archive", t) else t
    }

    private fun mapped(t: Throwable): IOException? {
        for (c in generateSequence(t) { it.cause }.take(6)) when (c) {
            is PasswordRequiredException, is UnsupportedRarEncryptedException, is WrongPasswordException,
            is InitDeciphererFailedException -> return ZipExtractor.EncryptedArchiveException(c)
            is MissingNextVolumeException, is MissingPreviousVolumeException -> return ZipExtractor.MultiPartArchiveException(c)
            is MemoryLimitException, is OutOfMemoryError, is UnsupportedRarVersionException, is UnsupportedRarMethodException,
            is UnsupportedDictionarySizeException -> return ZipExtractor.UnsupportedArchiveException(c)
        }
        return null
    }

    /** One RAR volume over a file channel, with a read-ahead buffer (junrar reads headers a few bytes at a time). */
    private class ChannelVolume(private val owner: Archive, private val ch: SeekableByteChannel) : Volume {
        private val length = ch.size()
        override fun getLength() = length
        override fun getArchive() = owner
        override fun getChannel(): SeekableReadOnlyByteChannel = object : SeekableReadOnlyByteChannel {
            private val buf = ByteBuffer.allocate(64 * 1024).also { it.limit(0) }
            private var bufStart = 0L // file position of buf[0]
            private var pos = 0L

            private fun fill(): Boolean {
                if (pos >= length) return false
                if (pos < bufStart || pos >= bufStart + buf.limit()) {
                    ch.position(pos)
                    buf.clear()
                    var n = 0
                    while (n == 0) n = ch.read(buf)
                    if (n < 0) { buf.limit(0); return false }
                    buf.flip()
                    bufStart = pos
                }
                return true
            }

            override fun getPosition() = pos
            override fun setPosition(newPosition: Long) { pos = newPosition }
            override fun read(): Int {
                if (!fill()) return -1
                return buf.get((pos++ - bufStart).toInt()).toInt() and 0xff
            }
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val at = (pos - bufStart).toInt()
                val n = minOf(len, buf.limit() - at)
                buf.get(at, buffer, off, n)
                pos += n
                return n
            }
            override fun readFully(buffer: ByteArray, count: Int): Int {
                var got = 0
                while (got < count) {
                    val n = read(buffer, got, count - got)
                    if (n < 0) break
                    got += n
                }
                return got
            }
            // The channel belongs to the caller, which closes it.
            override fun close() {}
        }
    }
}
