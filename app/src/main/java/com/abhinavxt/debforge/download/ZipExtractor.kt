package com.abhinavxt.debforge.download

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

/**
 * Unpacks a .zip, .rar or .7z download into a new folder beside it. Zip is streamed; rar and 7z need random access,
 * which a FileChannel over the file (or the folder-picker file descriptor) gives without loading the archive into
 * memory. Works for plain paths and folder-picker ("saf:") paths alike (see [ArchiveReaders] for rar and 7z).
 * Entries that would land outside the target folder are skipped, never written. Anything that goes wrong or is cancelled removes what was written.
 *
 * Stops with [NoSpaceException] once what was written would eat into free space less [SAFETY_MARGIN] (a zip bomb).
 * shortcut: empty folders in the archive are not recreated.
 */
object ZipExtractor {
    class NoSpaceException(cause: Throwable) : IOException("Not enough free space", cause)

    /** Where extracted files go; [open] gets a safe '/'-separated path below the target folder. */
    interface Sink {
        fun open(rel: String): OutputStream
        /** Removes everything written so far. */
        fun discard()
    }

    const val SAFETY_MARGIN = 50L * 1024 * 1024

    data class Result(val files: Int, val skipped: Int)

    /** [raw] cleaned to a relative '/'-path with no "." or empty parts, or null if it is absolute or climbs out ("..", drive letters). */
    fun safeName(raw: String): String? {
        val n = raw.replace('\\', '/')
        if (n.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(n)) return null
        val parts = n.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || ".." in parts || parts.any { '\u0000' in it }) return null
        return parts.joinToString("/")
    }

    /** Why an extraction failed, for the message shown. */
    enum class Failure { NO_SPACE, ENCRYPTED, UNSUPPORTED, MULTIPART, FAILED }

    /** The archive needs a password (or is otherwise encrypted); DebForge does not ask for one. */
    class EncryptedArchiveException(cause: Throwable? = null) : IOException("Archive is password protected", cause)

    /** A format variant the libraries cannot read (for example a RAR with a feature newer than the library). */
    class UnsupportedArchiveException(cause: Throwable? = null) : IOException("Unsupported archive", cause)

    /** The archive is one part of a multi-part set and another part is missing (or not followed). */
    class MultiPartArchiveException(cause: Throwable? = null) : IOException("Multi-part archive", cause)

    /** A [Writer.file] callback throws this to skip the entry it was about to write (counted as skipped). */
    object SkipEntry : RuntimeException("skip entry", null, false, false) {
        private fun readResolve(): Any = SkipEntry
    }

    fun failureOf(t: Throwable): Failure = when {
        t is NoSpaceException -> Failure.NO_SPACE
        t is EncryptedArchiveException -> Failure.ENCRYPTED
        t is UnsupportedArchiveException -> Failure.UNSUPPORTED
        t is MultiPartArchiveException -> Failure.MULTIPART
        else -> Failure.FAILED
    }

    private val EXTENSIONS = listOf(".zip", ".rar", ".7z")

    /** True for the archive types this can unpack (by file name). */
    fun isSupported(fileName: String): Boolean = EXTENSIONS.any { fileName.endsWith(it, ignoreCase = true) }

    /** The folder to extract [archivePath] into: its name without ".zip"/".rar"/".7z", then "name (2)", "name (3)"... until [exists] says free. */
    fun targetFolder(archivePath: String, exists: (String) -> Boolean): String {
        val file = archivePath.substringAfterLast('/')
        val ext = EXTENSIONS.firstOrNull { file.endsWith(it, ignoreCase = true) }
        val base = (if (ext != null) file.dropLast(ext.length) else file).ifEmpty { "extracted" }
        var i = 1
        while (true) {
            val name = if (i == 1) base else "$base ($i)"
            val path = if (SafPaths.isSaf(archivePath)) SafPaths.withName(archivePath, name)!!
            else File(File(archivePath).parentFile, name).path
            if (!exists(path)) return path
            i++
        }
    }

    /** What a format reader calls for each file it finds; [write] must fill the stream it is given. */
    fun interface Writer {
        fun file(rawName: String, write: (OutputStream) -> Unit)
    }

    /**
     * Streams a .zip from [input] into [sink]. [check] runs per buffer and may throw to cancel; [onProgress] gets the files written
     * so far. [freeBytes] is the free space at the target (null = unknown, no limit). A repeated name counts once (the later entry wins).
     */
    fun extract(
        input: InputStream, sink: Sink, check: () -> Unit = {}, onProgress: (Int) -> Unit = {}, freeBytes: () -> Long? = { null },
    ): Result = extractWith(sink, check, onProgress, freeBytes) { w ->
        val zip = ZipInputStream(input)
        val buf = ByteArray(64 * 1024)
        try {
            while (true) {
                check()
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                w.file(entry.name) { out ->
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: java.util.zip.ZipException) {
            if (e.message?.contains("encrypted", ignoreCase = true) == true) throw EncryptedArchiveException(e)
            throw e
        }
    }

    /**
     * Shared engine of every format: [walk] reports each file through the [Writer]; this makes names safe (unsafe ones are
     * skipped and counted), enforces the free-space budget, checks for cancellation per write, and removes everything on failure.
     */
    fun extractWith(
        sink: Sink, check: () -> Unit, onProgress: (Int) -> Unit, freeBytes: () -> Long?, walk: (Writer) -> Unit,
    ): Result {
        val names = HashSet<String>()
        var skipped = 0
        // A library may wrap what our stream threw (cancel, no space); the original is what callers must see.
        var raised: Throwable? = null
        try {
            val budget = freeBytes()?.minus(SAFETY_MARGIN)
            if (budget != null && budget <= 0) throw NoSpaceException(IOException("less than the safety margin free"))
            var written = 0L
            walk { raw, write ->
                val rel = safeName(raw)
                if (rel == null) { skipped++; return@walk }
                val target = sink.open(rel)
                val guarded = object : FilterOutputStream(BufferedOutputStream(target, 64 * 1024)) {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        try {
                            check()
                            written += len
                            if (budget != null && written > budget) throw NoSpaceException(IOException("out of free space"))
                        } catch (t: Throwable) { raised = t; throw t }
                        out.write(b, off, len)
                    }
                }
                try { guarded.use { write(it) } } catch (e: SkipEntry) { skipped++; return@walk }
                names.add(rel)
                onProgress(names.size)
            }
        } catch (t: Throwable) {
            runCatching { sink.discard() }
            val cause = raised ?: t
            throw if (cause is IOException && cause !is NoSpaceException && cause.isNoSpace()) NoSpaceException(cause) else cause
        }
        return Result(names.size, skipped)
    }

    private fun Throwable.isNoSpace(): Boolean =
        generateSequence(this) { it.cause }.take(6).any { it.message?.let { m -> "ENOSPC" in m || "No space left" in m } == true }

    /** Plain folder on disk. */
    class FileSink(private val root: File) : Sink {
        override fun open(rel: String): OutputStream {
            val f = File(root, rel)
            f.parentFile?.mkdirs()
            return FileOutputStream(f)
        }
        override fun discard() { root.deleteRecursively() }
    }

    /** Folder given as an app path string, plain or "saf:"; goes through [DownloadFiles]. */
    class DownloadSink(private val rootPath: String) : Sink {
        override fun open(rel: String): OutputStream {
            val path = SafPaths.parse(rootPath)?.let { SafPaths.join(it.treeUri, it.relativePath + "/" + rel) }
                ?: File(rootPath, rel).path
            val pfd = DownloadFiles.openFd(path)
            // A repeated name in the archive must not leave the earlier entry's tail behind.
            try { DownloadFiles.ioErrno { android.system.Os.ftruncate(pfd.fileDescriptor, 0) } } catch (e: IOException) { pfd.close(); throw e }
            return object : FilterOutputStream(FileOutputStream(pfd.fileDescriptor)) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() { try { super.close() } finally { pfd.close() } }
            }
        }
        override fun discard() = DownloadFiles.deleteTree(rootPath)
    }

    /** Extracts the .zip, .rar or .7z at [archivePath] (plain or "saf:") into a fresh sibling folder. */
    @Throws(IOException::class)
    fun extractArchive(archivePath: String, check: () -> Unit = {}, onProgress: (Int) -> Unit = {}): Result {
        val target = targetFolder(archivePath, DownloadFiles::exists)
        val sink = DownloadSink(target)
        val free = { DownloadFiles.availableBytes(target) }
        val pfd = if (SafPaths.isSaf(archivePath)) DownloadFiles.openFd(archivePath) else null
        try {
            val input = if (pfd != null) FileInputStream(pfd.fileDescriptor) else FileInputStream(archivePath)
            input.use {
                val name = archivePath.substringAfterLast('/')
                return when {
                    name.endsWith(".rar", ignoreCase = true) -> ArchiveReaders.extractRar(it.channel, sink, check, onProgress, free)
                    name.endsWith(".7z", ignoreCase = true) -> ArchiveReaders.extract7z(it.channel, sink, check, onProgress, free)
                    else -> extract(it, sink, check, onProgress, free)
                }
            }
        } finally {
            pfd?.close()
        }
    }
}
