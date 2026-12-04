package com.abhinavxt.debforge.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.AudioFolder
import com.abhinavxt.debforge.domain.ExtraFiles
import com.abhinavxt.debforge.ui.components.releaseLabels
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** Pure decisions of the metadata pass (unit-tested). */
object LocalMetadataLogic {
    /** Files checked per batch; a run keeps taking batches until none are left. */
    const val MAX_PER_PASS = 60

    /** Longest side of a saved picture, in pixels. */
    const val ART_SIZE = 512

    /** How long one file may take before the pass moves on. */
    const val FILE_TIMEOUT_MS = 15_000L

    /**
     * A LOCAL row is inserted with a blank title (and no artist), so a blank title means "not checked yet".
     * A file that opened but has no tags gets the cleaned file name; one that failed to open stays blank
     * (retried on a later scan, skipped for the rest of the current run).
     */
    fun needsCheck(title: String?, album: String? = ""): Boolean = title.isNullOrBlank() || album == null

    /** A blank title means the full read (title, artist, artwork); otherwise only the album fields are missing. */
    fun needsFullRead(title: String?): Boolean = title.isNullOrBlank()

    /** Non-audio files have no album: stored as "" without opening the file (when the title is already set). */
    fun skipsFileOpen(filename: String, title: String?): Boolean =
        !needsFullRead(title) && !AudioFolder.isAudioName(filename)

    /** The album to store: the tag when it has text, else "" (read, none). */
    fun albumFor(tag: String?): String = tag?.trim().orEmpty()

    /** "3/12" -> 3, " 7 " -> 7; anything else (or below 1) -> null. */
    fun trackNoFor(tag: String?): Int? =
        tag?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }

    /** The title to store: the tag when it has text, else [fallback]. */
    fun titleFor(tag: String?, fallback: String): String =
        tag?.trim()?.takeIf { it.isNotEmpty() } ?: fallback.ifBlank { "-" }

    /** Title to store after a read: null (leave blank) when the file could not be opened. */
    fun titleToStore(opened: Boolean, tag: String?, fallback: String): String? =
        if (opened) titleFor(tag, fallback) else null

    fun artistFor(tag: String?): String? = tag?.trim()?.takeIf { it.isNotEmpty() }

    /** Rows to look at next, in order, never more than [MAX_PER_PASS], without those in [skipped]. Empty means the run is done. */
    fun <T> batch(unchecked: List<T>, skipped: Set<T> = emptySet()): List<T> =
        unchecked.filter { it !in skipped }.take(MAX_PER_PASS)

    /** Rows to ask the database for so skipped ones can't crowd out the rest. */
    fun fetchLimit(skippedCount: Int): Int = MAX_PER_PASS + skippedCount

    /** Mean luminance (0..255) under which a frame counts as black (fades, studio logos). */
    const val DARK_LUMA = 24

    /** Where to try frames, in microseconds: 10%, 25%, 50% of the duration, the first of them at least 1 s in. */
    fun framePositionsUs(durationMs: Long): List<Long> {
        if (durationMs <= 0) return listOf(1_000_000L)
        return listOf(10L, 25L, 50L).map { maxOf(1_000_000L, durationMs * 1000 * it / 100) }.distinct()
    }

    /** Mean luminance of ARGB pixels (Rec. 601 weights). */
    fun meanLuma(argb: IntArray): Int {
        if (argb.isEmpty()) return 0
        var sum = 0L
        for (p in argb) sum += (299 * ((p shr 16) and 0xFF) + 587 * ((p shr 8) and 0xFF) + 114 * (p and 0xFF)) / 1000
        return (sum / argb.size).toInt()
    }

    fun isDark(argb: IntArray): Boolean = meanLuma(argb) < DARK_LUMA

    /** A video whose artwork is missing or near-black gets a frame; anything with real artwork is left alone. */
    fun needsFrame(isVideo: Boolean, artExists: Boolean, artDark: Boolean): Boolean = isVideo && (!artExists || artDark)

    /** Sample size so a decoded picture isn't much larger than [ART_SIZE]. */
    fun sampleSize(width: Int, height: Int): Int {
        var s = 1
        val longest = maxOf(width, height)
        while (longest / (s * 2) >= ART_SIZE) s *= 2
        return s
    }
}

/**
 * Reads title, artist and artwork of imported files in the background. Never blocks a scan:
 * [kick] returns at once and at most one pass runs at a time.
 */
@Singleton
class LocalMetadata @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val pending = AtomicBoolean(false)

    /** Returns at once. A kick during a run makes the run look again before it ends. */
    fun kick() {
        pending.set(true)
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                val skipped = HashSet<String>() // failed to open: not retried until the next run
                while (pending.getAndSet(false)) runBatches(skipped)
                refreshDarkFrames()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                Log.w(TAG, "Metadata pass failed", e)
            } finally {
                running.set(false)
                if (pending.get()) kick() // a kick landed between the last check and the reset
            }
        }
    }

    private suspend fun runBatches(skipped: MutableSet<String>) {
        while (true) {
            val unchecked = dao.localUnchecked(LocalMetadataLogic.fetchLimit(skipped.size))
            val todo = LocalMetadataLogic.batch(unchecked.map { it.id }, skipped)
            if (todo.isEmpty()) return
            val byId = unchecked.associateBy { it.id }
            for (id in todo) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val row = byId.getValue(id)
                if (LocalMetadataLogic.skipsFileOpen(row.filename, row.title)) {
                    dao.setLocalAlbum(id, "", null, null)
                    continue
                }
                val full = LocalMetadataLogic.needsFullRead(row.title)
                val read = readWithTimeout(row, full)
                if (read == null) { skipped += id; continue }
                val album = LocalMetadataLogic.albumFor(read.album)
                val albumArtist = LocalMetadataLogic.artistFor(read.albumArtist)
                val trackNo = LocalMetadataLogic.trackNoFor(read.trackNo)
                if (full) {
                    val fallback = releaseLabels(row.filename).title
                    val title = LocalMetadataLogic.titleFor(read.title, fallback)
                    dao.setLocalFull(id, title, LocalMetadataLogic.artistFor(read.artist), album, albumArtist, trackNo)
                } else {
                    dao.setLocalAlbum(id, album, albumArtist, trackNo)
                }
                // The row may have been removed while the picture was written: don't leave it behind.
                if (dao.getById(id) == null) artworkFile(context, id).delete()
            }
        }
    }

    /**
     * Reads on its own coroutine so a file that hangs can't block the pass. The retriever call can't be
     * interrupted: on timeout the pass moves on and that thread finishes (and releases the retriever) on its own.
     */
    private suspend fun readWithTimeout(row: DownloadEntity, full: Boolean): Tags? {
        val job = scope.async { runCatching { read(row, full) }.getOrNull() }
        val result = withTimeoutOrNull(LocalMetadataLogic.FILE_TIMEOUT_MS) { job.await() }
        if (result == null) job.cancel()
        return result
    }

    private class Tags(val title: String?, val artist: String?, val album: String?, val albumArtist: String?, val trackNo: String?)

    /** Tags of the file, also saving the artwork. Null when the file can't be opened. */
    private fun read(row: DownloadEntity, full: Boolean): Tags? {
        val path = row.finalFilePath ?: row.sourceRef
        val retriever = MediaMetadataRetriever()
        try {
            if (SafPaths.isSaf(path)) {
                val uri: Uri = LocalFiles.uriFor(context, path) ?: return null
                retriever.setDataSource(context, uri)
            } else {
                retriever.setDataSource(path)
            }
            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            val trackNo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            if (full) { // album-only backfill never re-decodes artwork
                val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                val bitmap = runCatching { picture(retriever, hasVideo) }.getOrNull()
                if (bitmap != null) saveArtwork(row.id, bitmap)
            }
            return Tags(title, artist, album, albumArtist, trackNo)
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun picture(r: MediaMetadataRetriever, hasVideo: Boolean): Bitmap? {
        val max = LocalMetadataLogic.ART_SIZE
        val bytes = r.embeddedPicture
        if (bytes != null) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply { inSampleSize = LocalMetadataLogic.sampleSize(bounds.outWidth, bounds.outHeight) }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
        if (!hasVideo) return null
        return brightFrame(r)
    }

    /** First frame at the tried positions that isn't near-black, else the brightest one. */
    private fun brightFrame(r: MediaMetadataRetriever): Bitmap? {
        val max = LocalMetadataLogic.ART_SIZE
        val durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        var best: Bitmap? = null
        var bestLuma = -1
        for (us in LocalMetadataLogic.framePositionsUs(durationMs)) {
            // minSdk 30, so the scaled variant (API 27) is always there: no full-size frame is decoded.
            val frame = runCatching { r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, max, max) }.getOrNull() ?: continue
            val luma = LocalMetadataLogic.meanLuma(samplePixels(frame))
            if (luma >= LocalMetadataLogic.DARK_LUMA) { best?.recycle(); return frame }
            if (luma > bestLuma) { best?.recycle(); best = frame; bestLuma = luma } else frame.recycle()
        }
        return best
    }

    /** An 8x8 grid of pixels. */
    private fun samplePixels(b: Bitmap): IntArray =
        IntArray(64) { b.getPixel((b.width - 1) * (it % 8) / 7, (b.height - 1) * (it / 8) / 7) }

    private fun isDarkArtwork(file: File): Boolean {
        val b = BitmapFactory.decodeFile(file.path) ?: return true
        return try { LocalMetadataLogic.isDark(samplePixels(b)) } finally { b.recycle() }
    }

    /** Saves a frame for a video row (any provider) unless it already has real artwork. Best effort; blocking, call off Main. */
    suspend fun fillFrame(row: DownloadEntity) {
        val art = artworkFile(context, row.id)
        val exists = art.exists()
        if (!LocalMetadataLogic.needsFrame(ExtraFiles.isVideoName(row.filename), exists, exists && isDarkArtwork(art))) return
        val job = scope.async { runCatching { regenerateFrame(row) } }
        withTimeoutOrNull(LocalMetadataLogic.FILE_TIMEOUT_MS) { job.await() } ?: job.cancel()
    }

    /** Once per install: redo saved video frames that are near-black or missing, for imported and downloaded rows. */
    private suspend fun refreshDarkFrames() {
        val prefs = context.getSharedPreferences("local_metadata", Context.MODE_PRIVATE)
        if (prefs.getBoolean(FRAMES_V3, false)) return
        for (row in (dao.localRows() + dao.completed()).distinctBy { it.id }) {
            kotlin.coroutines.coroutineContext.ensureActive()
            fillFrame(row)
        }
        prefs.edit().putBoolean(FRAMES_V3, true).apply()
    }

    private fun regenerateFrame(row: DownloadEntity) {
        val path = row.finalFilePath ?: row.sourceRef
        val retriever = MediaMetadataRetriever()
        try {
            if (SafPaths.isSaf(path)) retriever.setDataSource(context, LocalFiles.uriFor(context, path) ?: return)
            else retriever.setDataSource(path)
            if (retriever.embeddedPicture != null) return
            val bitmap = brightFrame(retriever) ?: return
            saveArtwork(row.id, bitmap)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun saveArtwork(id: String, bitmap: Bitmap) {
        val file = artworkFile(context, id).also { it.parentFile?.mkdirs() }
        val tmp = File(file.path + ".tmp")
        try {
            val max = LocalMetadataLogic.ART_SIZE
            val scale = minOf(1f, max.toFloat() / maxOf(bitmap.width, bitmap.height))
            val out = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true) else bitmap
            try {
                tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            } finally {
                if (out !== bitmap) out.recycle()
            }
            if (!tmp.renameTo(file)) tmp.delete()
        } finally {
            bitmap.recycle()
            tmp.delete()
        }
    }

    private companion object { const val TAG = "LocalMetadata"; const val FRAMES_V3 = "frames_v3" }
}
