package com.abhinavxt.debforge.download

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.DownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.domain.AudioFolder
import com.abhinavxt.debforge.domain.filingNameFor
import com.abhinavxt.debforge.domain.isYouTubeSubtitleId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The app's entry point for download actions (called by the ViewModel in
 * Phase 3). It writes queue state to Room and asks [DownloadScheduler] to run
 * the queue (or talks to [DownloadQueueRunner] directly for pause/cancel); it
 * never touches the network or files directly beyond resolving a unique path.
 */
@Singleton
class DownloadController @Inject constructor(
    private val downloadDao: DownloadDao,
    private val chunkDao: com.abhinavxt.debforge.data.local.ChunkDao,
    private val settingsStore: SettingsStore,
    private val runner: DownloadQueueRunner,
    private val scheduler: DownloadScheduler,
    @ApplicationContext private val context: Context
) {
    /**
     * Serializes path resolution + insert. Without it, two quick enqueues of
     * same-named files (common with TorBox: many torrents contain "Sample.mkv"
     * or identically named episodes) could both pick the same free path.
     */
    private val enqueueLock = Mutex()

    /**
     * Queues an item for download. Resolves the destination path now (so it's
     * stable even if the user later changes the folder setting) and starts the
     * service. No-op if this id is already present. [foreground] = the call
     * comes from a visible UI action (see [DownloadScheduler.ensureRunning]);
     * watchers and other background callers leave it false.
     */
    suspend fun enqueue(item: DownloadItem, foreground: Boolean = false) {
        enqueueLock.withLock {
            if (downloadDao.getById(item.id) != null) {
                // Already tracked — just make sure the engine is running.
                scheduler.ensureRunning(foreground)
                return
            }
            val root = settingsStore.downloadDirFlow.first()
            val name = sanitizeFilename(item.filename)
            // Optional Plex/Jellyfin layout, decided from the release name.
            val sub = subfolderFor(item, settingsStore.organizeLibraryFlow.first()) { libraryFolderFor(item.filename, isYouTubeSubtitleId(item.id)) }
            val finalPath = uniquePath(root, sub, name)
            val partPath = DownloadFiles.partPathFor(finalPath)

            downloadDao.upsert(
                DownloadEntity(
                    id = item.id,
                    provider = item.provider,
                    filename = name,
                    sourceRef = item.sourceRef,
                    // Empty = resolve lazily in the engine (TorBox-style providers).
                    downloadUrl = item.downloadUrl.orEmpty(),
                    host = item.host,
                    filesize = item.filesize,
                    chunksAllowed = item.maxConnections.coerceAtLeast(1),
                    state = DownloadState.QUEUED,
                    partFilePath = partPath,
                    finalFilePath = finalPath,
                    referer = item.referer,
                    userAgent = item.userAgent,
                    audioUrl = item.audioUrl,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    trackNo = item.trackNo,
                )
            )
        }
        scheduler.ensureRunning(foreground)
    }

    /** Starts the queue if work is pending and nothing runs (Downloads screen opened). */
    suspend fun kick() { scheduler.ensureRunning(foreground = true) }

    fun pause(id: String) = runner.pause(id)

    fun cancel(id: String) = runner.cancel(id)

    /**
     * Deletes a finished download's file from storage and forgets it. The row
     * stays when the file couldn't be deleted (folder access revoked, file in
     * use), so it isn't lost track of. Returns false then.
     */
    suspend fun deleteFromDevice(id: String): Boolean = withContext(Dispatchers.IO) {
        val entity = downloadDao.getById(id) ?: return@withContext true
        val path = entity.finalFilePath
        if (path != null) {
            DownloadFiles.deleteFinal(path)
            if (DownloadFiles.exists(path)) return@withContext false
            DownloadFiles.pruneTitleFolders(path, settingsStore.downloadDirFlow.first())
        }
        artworkFile(context, id).delete()
        downloadDao.delete(id)
        if (!downloadDao.hasPendingWork()) DownloadNotifications.cancelStoppedBySystem(context)
        true
    }

    /**
     * Pauses everything queued or running (widget, Quick Settings tile).
     * Queued rows are marked first, so the runner can't pick the next one up
     * while the current download is being interrupted. Safe from the
     * background: it only stops work. Returns how many were paused.
     */
    suspend fun pauseAll(): Int {
        val queued = downloadDao.pauseQueued()
        val running = downloadDao.downloadingIds()
        running.forEach { runner.pause(it) }
        if (running.isEmpty() && !downloadDao.hasPendingWork()) DownloadNotifications.cancelStoppedBySystem(context)
        return queued + running.size
    }

    /** [pauseAll], returning the ids it put on hold (for the notification's Resume). */
    suspend fun pauseAllTracked(): List<String> {
        val ids = downloadDao.activeIds()
        pauseAll()
        return ids
    }

    /** Resume from the "paused" notification: only the rows that Pause paused, if still paused. */
    suspend fun resumeIds(marked: List<String>) {
        val ids = idsToResume(marked, marked.associateWith { downloadDao.getById(it)?.state })
        DownloadNotifications.cancelPausedByUser(context)
        if (ids.isEmpty()) return
        ids.forEach { downloadDao.updateState(it, DownloadState.QUEUED) }
        scheduler.ensureRunning(foreground = true)
    }

    /** (id, filename) of what is downloading now, for the notification's "Cancel?" question. */
    suspend fun running(): List<Pair<String, String>> =
        downloadDao.downloadingIds().mapNotNull { id -> downloadDao.getById(id)?.let { id to it.filename } }

    /**
     * Cancels the [asked] downloads that are still cancellable (notification
     * Yes). Finished, user-paused, or gone rows are left alone, and nothing
     * that started after the question is touched.
     */
    suspend fun cancelAsked(asked: List<String>): Int {
        val ids = idsToCancel(asked, asked.associateWith { downloadDao.getById(it)?.state })
        ids.forEach { runner.cancel(it) }
        return ids.size
    }

    /**
     * Re-queues every paused download and starts the engine. Android only
     * allows starting it while DebForge is visible, so callers outside the
     * app open MainActivity with [com.abhinavxt.debforge.AppActions.RESUME_ALL].
     */
    suspend fun resumeAll(): Int {
        val n = downloadDao.requeuePaused()
        DownloadNotifications.cancelPausedByUser(context)
        if (n > 0) scheduler.ensureRunning(foreground = true)
        return n
    }

    suspend fun resume(id: String) {
        DownloadNotifications.cancelPausedByUser(context)
        downloadDao.updateState(id, DownloadState.QUEUED)
        scheduler.ensureRunning(foreground = true)
    }

    /**
     * Retry a FAILED download: clear the error, re-queue, kick the engine. A row
     * created before v1.28.2 with no download folder chosen points at "/name"
     * (read-only); that target is recomputed from the current folder first and
     * the download restarts from zero. Returns false when that needs a folder
     * and none is usable (nothing is requeued then).
     */
    suspend fun retry(id: String): Boolean {
        val entity = downloadDao.getById(id)
        val root = settingsStore.downloadDirFlow.first()
        when (retryPlan(entity?.finalFilePath, StorageAccess.canWrite(context, root))) {
            RetryPlan.NEEDS_STORAGE -> return false
            RetryPlan.REPAIR -> if (entity != null) {
                enqueueLock.withLock {
                    val sub = repairSubfolder(entity.finalFilePath, root) ?: if (settingsStore.organizeLibraryFlow.first()) libraryFolderFor(entity.filename, isYouTubeSubtitleId(entity.id)) else ""
                    val finalPath = uniquePath(root, sub, sanitizeFilename(entity.filename))
                    chunkDao.deleteForDownload(id)
                    downloadDao.repathAndRequeue(id, DownloadFiles.partPathFor(finalPath), finalPath)
                }
            }
            RetryPlan.KEEP -> downloadDao.setFailed(id, message = null, state = DownloadState.QUEUED)
        }
        DownloadNotifications.cancelPausedByUser(context)
        scheduler.ensureRunning(foreground = true)
        return true
    }

    // --- helpers -----------------------------------------------------------

    /**
     * "Shows/The Bear/Season 02", "Movies/Oppenheimer (2023)", "Audio" for audio files, or "" for
     * anything unrecognised (stays in the root folder).
     */
    private fun libraryFolderFor(filename: String, youTubeSubtitle: Boolean): String {
        if (AudioFolder.isAudioName(filename)) return AudioFolder.NAME
        val info = ReleaseNameParser.parse(filingNameFor(filename, youTubeSubtitle))
        if (!info.isVideo) return ""
        return when (info.kind) {
            MediaKind.SHOW -> {
                val show = sanitizeFilename(info.title)
                if (info.season != null) "Shows/$show/Season %02d".format(Locale.ROOT, info.season)
                else "Shows/$show"
            }
            MediaKind.MOVIE -> "Movies/" + sanitizeFilename(if (info.year != null) "${info.title} (${info.year})" else info.title)
            MediaKind.OTHER -> ""
        }
    }

    /** Strip path separators and characters illegal on common filesystems. */
    private fun sanitizeFilename(raw: String): String {
        val cleaned = raw.replace(Regex("[/\\\\:*?\"<>|]"), "_").trim()
        return cleaned.ifBlank { "download_${System.currentTimeMillis()}" }
    }

    /**
     * If "dir/name" is taken, insert " (1)", " (2)", ... before the extension.
     * "Taken" means: a file (or its .part) exists on disk, OR another tracked
     * download already targets that path. The DB check matters because queued
     * items don't create their .part until they start — previously two queued
     * files with the same name got the same path and the second one to finish
     * silently replaced the first (verifyAndPromote deletes an existing final).
     *
     * [root] is a plain folder path or a folder picked with the system picker
     * (tree URI); [sub] is the optional library subfolder ("" for none).
     */
    private suspend fun uniquePath(root: String, sub: String, name: String): String {
        fun pathFor(fileName: String): String = downloadPathIn(root, sub, fileName)

        suspend fun taken(path: String): Boolean =
            withContext(Dispatchers.IO) {
                DownloadFiles.exists(path) || DownloadFiles.exists(DownloadFiles.partPathFor(path))
            } || downloadDao.isFinalPathClaimed(path)

        val base = pathFor(name)
        if (!taken(base)) return base
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = pathFor("$stem ($i)$ext")
            if (!taken(candidate)) return candidate
            i++
        }
    }
}

/** The folder under the download root: an explicit [DownloadItem.subfolder] wins over the organise-library layout. */
internal inline fun subfolderFor(item: DownloadItem, organize: Boolean, libraryFolder: () -> String): String =
    item.subfolder?.takeIf { it.isNotBlank() } ?: if (organize) libraryFolder() else ""

/** Where a download lands: [root] is a plain folder or a picked tree URI, [sub] an optional subfolder. Throws when no folder is chosen (blank would resolve to "/name"). */
internal fun downloadPathIn(root: String, sub: String, fileName: String): String {
    check(root.isNotBlank()) { "No download folder chosen" }
    return if (SafPaths.isTreeUri(root)) {
        SafPaths.join(root, listOf(sub, fileName).filter { it.isNotEmpty() }.joinToString("/"))
    } else {
        File(if (sub.isEmpty()) File(root) else File(root, sub), fileName).absolutePath
    }
}

/** The folder under [root] that [oldFinalPath] sat in (plain or picked-folder paths), or null when it was not under [root]. */
internal fun repairSubfolder(oldFinalPath: String?, root: String): String? {
    if (oldFinalPath.isNullOrBlank() || root.isBlank()) return null
    if (SafPaths.isTreeUri(root)) {
        val parsed = SafPaths.parse(oldFinalPath) ?: return null
        if (parsed.treeUri != root) return null
        return parsed.dirs.joinToString("/").takeIf { it.isNotEmpty() }
    }
    val base = root.trimEnd('/') + "/"
    val parent = oldFinalPath.substringBeforeLast('/', "")
    if (!(parent + "/").startsWith(base) || parent.length + 1 <= base.length) return null
    return (parent + "/").removePrefix(base).trim('/').takeIf { it.isNotEmpty() }
}

internal enum class RetryPlan { KEEP, REPAIR, NEEDS_STORAGE }

/** A stored plain target that sits outside any real storage root ("/name", "/Movies/x/name") can never be written. */
internal fun isBrokenTarget(finalPath: String?): Boolean {
    if (finalPath == null || SafPaths.isTreeUri(finalPath)) return false
    if (finalPath.isBlank() || !finalPath.startsWith("/")) return finalPath.isBlank()
    return finalPath.removePrefix("/").substringBefore('/') !in REAL_STORAGE_ROOTS
}

/** First path segments under which the app can really write: shared storage, app data, SD cards. A blank folder produced "/Movies/...", "/Shows/...", "/name". */
private val REAL_STORAGE_ROOTS = setOf("storage", "sdcard", "data", "mnt", "external_sd", "sdcard0", "sdcard1")

/** What Retry does: keep the stored path, recompute it from the folder setting, or refuse for want of a folder. */
internal fun retryPlan(finalPath: String?, folderUsable: Boolean): RetryPlan = when {
    !isBrokenTarget(finalPath) -> RetryPlan.KEEP
    folderUsable -> RetryPlan.REPAIR
    else -> RetryPlan.NEEDS_STORAGE
}
