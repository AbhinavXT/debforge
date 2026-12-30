package com.abhinavxt.debforge.download

import android.system.Os
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.Housekeeping
import com.abhinavxt.debforge.ui.browse.formatSize
import com.abhinavxt.debforge.data.local.ChunkDao
import com.abhinavxt.debforge.data.local.ChunkEntity
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.repository.DownloadsRepository
import com.abhinavxt.debforge.di.DownloadHttpClient
import com.abhinavxt.debforge.domain.DataResult
import com.abhinavxt.debforge.domain.DirectLinkParser
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.DownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import com.abhinavxt.debforge.download.conditions.DownloadConditions
import com.abhinavxt.debforge.download.conditions.RateLimiter
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.min

/** Terminal result of a single file download (cancellation is thrown, not returned). */
sealed interface DownloadOutcome {
    data object Success : DownloadOutcome
    /**
     * [permanent]: retrying cannot help, so the runner fails the row at once.
     * [refused]: YouTube answered a fresh link with 403; it gets more tries.
     */
    data class Failure(val message: String, val permanent: Boolean = false, val refused: Boolean = false) : DownloadOutcome

    /**
     * Not failed — a rule (e.g. the download schedule) says "not now". The
     * caller puts the file back in the queue with its progress intact.
     */
    data class Deferred(val reason: String) : DownloadOutcome

    /** Not failed either: YouTube is refusing requests. Back in the queue until [YouTubeGate] opens. */
    data object YouTubeBlocked : DownloadOutcome
}

/** The downloaded video has no audio the .m4a can take: [res] is the string resource to show. */
private class AudioRejected(val res: Int) : IOException()

/** Thrown inside an attempt when a download condition stops holding mid-file. */
private class ConditionLostException(message: String) : IOException(message)

/**
 * Downloads ONE file with parallel HTTP Range chunks, resume, integrity checks,
 * and a single-stream fallback. Cooperatively cancellable: chunk read loops
 * check the coroutine's active state every buffer, and progress is persisted in
 * a NonCancellable finally so a pause/cancel leaves a resumable .part file.
 *
 * Returns [DownloadOutcome.Success]/[DownloadOutcome.Failure] for terminal
 * states; rethrows [CancellationException] so the caller (service) can tell a
 * pause/cancel apart from a network failure.
 */
@Singleton
class ChunkedDownloader @Inject constructor(
    @DownloadHttpClient private val client: OkHttpClient,
    private val downloadDao: DownloadDao,
    private val chunkDao: ChunkDao,
    private val downloadsRepository: DownloadsRepository,
    private val progressTracker: DownloadProgressTracker,
    private val conditions: DownloadConditions,
    private val rateLimiter: RateLimiter,
    private val usage: com.abhinavxt.debforge.data.usage.UsageRecorder,
    private val hls: HlsDownloader,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context
) {
    private companion object {
        const val BUFFER = 256 * 1024
        const val PERSIST_INTERVAL = 4L * 1024 * 1024 // persist chunk progress every 4 MiB
        const val PROGRESS_PUSH_MS = 200L              // UI progress cadence
        val DEAD_LINK_CODES = setOf(401, 403, 404, 410)

        /**
         * Waits between tries, so there is one try more than waits. After the last, a real failure is
         * surfaced to the UI, where the user can hit Retry manually. These add at most 7s, so a short
         * Wi-Fi blip is invisible to the user while a sustained outage surfaces quickly.
         */
        val BACKOFF_MS = longArrayOf(2_000L, 5_000L)
        /**
         * For [DownloadOutcome.Failure.refused]: YouTube refuses requests of some fresh links, about as often
         * after a minute as after seconds, so it is more links that help, not longer waits.
         */
        val REFUSED_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 10_000L, 30_000L)
    }

    /** The wait between attempts, replaceable in tests. */
    internal var pause: suspend (Long) -> Unit = { delay(it) }

    /**
     * Public entry. Loop semantics:
     *  - If we don't have validated internet, we suspend on the network monitor
     *    instead of failing. The DB row stays DOWNLOADING but the live progress
     *    surfaces a "waitingForNetwork" flag so the UI can show "Waiting for
     *    network…" rather than a stuck progress bar.
     *  - The retry budget ([BACKOFF_MS], [REFUSED_BACKOFF_MS]) is consumed only by failures that
     *    happen WHILE online. Network recovery resets the counter — every time
     *    you come back online you get a fresh budget. This way a phone bouncing
     *    in and out of dead zones (commute, elevator, basement) never gives up.
     *  - Between attempts we evict the OkHttp connection pool so the retry
     *    doesn't pick up zombie sockets the OS killed during the outage.
     *
     * CancellationException always propagates — pause/cancel by the user must
     * not be confused with a network blip. `delay()` and `first { it }` are
     * cancellable, so pause-during-wait exits promptly.
     */
    suspend fun download(entity: DownloadEntity): DownloadOutcome {
        var consecutiveOnlineFailures = 0
        while (true) {
            // Re-read the row each attempt so a link resolved/refreshed by a
            // previous attempt is reused instead of re-probing the dead one.
            val current = downloadDao.getById(entity.id)
                ?: return DownloadOutcome.Failure("Download was removed")

            // Download conditions: network, Wi-Fi-only, charging-only, and
            // the schedule. Short-lived blockers are waited out in place (UI
            // shows the reason); the schedule hands the file back to the queue.
            conditions.currentBlock()?.let { block ->
                if (!block.waitInPlace) return DownloadOutcome.Deferred(block.message)
                progressTracker.update(
                    id = current.id,
                    bytesDownloaded = current.bytesDownloaded,
                    totalBytes = current.filesize,
                    state = DownloadState.DOWNLOADING,
                    waitingReasonRes = block.labelRes
                )
                val next = conditions.blocked.first { it == null || !it.waitInPlace }
                if (next != null) return DownloadOutcome.Deferred(next.message)
                // Brief settle so DNS/route stabilizes before we hammer.
                delay(500)
                // Conditions returning deserves a fresh retry budget.
                consecutiveOnlineFailures = 0
            }

            val outcome = try {
                attemptDownload(current)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                // Paused/cancelled mid-request: the error is just the call we
                // cancelled; leave as a cancellation, not a failed attempt.
                coroutineContext.ensureActive()
                DownloadOutcome.Failure(t.message ?: "Unexpected error")
            }

            when (outcome) {
                DownloadOutcome.Success, DownloadOutcome.YouTubeBlocked, is DownloadOutcome.Deferred -> return outcome
                is DownloadOutcome.Failure -> {
                    client.connectionPool.evictAll()
                    // If the failure happened because a condition stopped holding
                    // (network dropped, left Wi-Fi, unplugged, schedule ended),
                    // don't count it — loop back and wait/defer.
                    if (conditions.currentBlock() != null) continue
                    consecutiveOnlineFailures++
                    val waits = if (outcome.refused) REFUSED_BACKOFF_MS else BACKOFF_MS
                    if (outcome.permanent || consecutiveOnlineFailures > waits.size) return outcome
                    pause(waits[consecutiveOnlineFailures - 1])
                }
            }
        }
    }

    private suspend fun attemptDownload(entity: DownloadEntity): DownloadOutcome {
        val destPart = entity.partFilePath
        val finalPath = entity.finalFilePath
        if (destPart == null || finalPath == null) {
            return DownloadOutcome.Failure("Missing destination path")
        }
        // Audio taken from a video for a picked folder: downloaded and extracted in app-private storage,
        // then copied in one go (the muxer needs a plain file and is slow through the folder picker).
        val audio = DirectLinkParser.isAudioRef(entity.sourceRef)
        val partPath = if (audio && SafPaths.isSaf(finalPath)) DownloadFiles.pendingPathFor(entity.id) else destPart
        // Killed after the .m4a was moved into place but before the state was saved: nothing left to extract.
        if (audio && AudioFinish.alreadyExtracted(DownloadFiles.exists(finalPath), DownloadFiles.exists(partPath))) {
            val size = downloadDao.getById(entity.id)?.filesize ?: entity.filesize
            withContext(NonCancellable) {
                downloadDao.updateBytes(entity.id, size)
                downloadDao.updateState(entity.id, DownloadState.COMPLETED)
            }
            progressTracker.clear(entity.id)
            return DownloadOutcome.Success
        }
        if (partPath != destPart) {
            val rows = chunkDao.getForDownload(entity.id).sumOf { it.bytesWritten }
            val have = File(partPath).takeIf { it.exists() }?.length()
            if (AudioFinish.mustRestart(rows, have)) {
                chunkDao.deleteForDownload(entity.id)
                DownloadFiles.deletePart(destPart)
            }
        }
        // A stream is a playlist of small pieces joined in order: its own path.
        if (entity.sourceRef.startsWith(DirectLinkParser.HLS_PREFIX) || YouTubeLinks.isSourceRef(entity.sourceRef)) return hls.download(entity, partPath, finalPath)

        // 1) Resolve a working URL and learn whether ranges are supported.
        val probe = try {
            resolveAndProbe(entity)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return DownloadOutcome.Failure(e.message ?: "Could not start download")
        }
        val totalSize = probe.totalSize
        if (totalSize <= 0) {
            // Size unknown (e.g. a zip the service builds on the fly): no
            // preallocation or parallel chunks possible — stream it.
            return streamUnknownLength(entity, probe.url, partPath, destPart, finalPath)
        }
        // Keep the row's size authoritative (listings can omit or round it),
        // so the Active screen's progress fraction is correct.
        if (totalSize != entity.filesize) {
            downloadDao.updateLink(entity.id, probe.url, probe.maxConnections, totalSize)
        }

        // 2) Room for the rest of it? The .part file is sparse, so preallocating
        //    doesn't reserve space: without this, a full disk shows up as a
        //    write error halfway through. Stop now with a clear message and
        //    move on; the user frees space and taps Retry.
        val stillNeeded = AudioFinish.spaceNeeded((totalSize - entity.bytesDownloaded).coerceAtLeast(0), totalSize, audio)
        val free = withContext(Dispatchers.IO) { DownloadFiles.availableBytes(partPath) }
        if (Housekeeping.shortfall(stillNeeded, free) != null) {
            return DownloadOutcome.Failure(
                "Not enough space: needs ${formatSize(stillNeeded)}, ${formatSize(free ?: 0)} free. " +
                    "Free up space, then retry."
            )
        }

        // 3) Prepare the .part file (idempotent on resume).
        try {
            withContext(Dispatchers.IO) { DownloadFiles.preallocate(partPath, totalSize) }
        } catch (e: IOException) {
            return DownloadOutcome.Failure("Storage error: ${e.message}")
        }

        // 4) Build or restore the chunk plan.
        val ranges = if (probe.supportsRanges) {
            ChunkPlanner.plan(totalSize, probe.maxConnections)
        } else {
            listOf(ChunkRange(0, 0, totalSize - 1)) // single stream
        }
        val chunkRows = ensureChunkRows(entity.id, ranges, totalSize)

        // A non-range server can't resume — force a clean restart of the single
        // stream so on-disk bytes and the progress counter agree.
        if (!probe.supportsRanges) {
            withContext(Dispatchers.IO) { chunkDao.updateProgress(entity.id, 0, 0L) }
        }

        // Seed the aggregate counter with bytes already on disk (range resume only).
        val alreadyDownloaded = if (probe.supportsRanges) chunkRows.sumOf { it.bytesWritten } else 0L
        val totalDownloaded = AtomicLong(alreadyDownloaded)
        val lastPushMs = AtomicLong(0)

        fun reportDelta(delta: Int) {
            usage.add(entity.provider, delta)
            val now = totalDownloaded.addAndGet(delta.toLong())
            val prev = lastPushMs.get()
            val t = System.currentTimeMillis()
            if (t - prev >= PROGRESS_PUSH_MS && lastPushMs.compareAndSet(prev, t)) {
                progressTracker.update(entity.id, now, totalSize, DownloadState.DOWNLOADING)
            }
        }

        // 5) Download all chunks. coroutineScope (not supervisor): the first
        //    chunk failure cancels siblings, their finally persists progress,
        //    and the exception surfaces here as a Failure to be retried later.
        try {
            coroutineScope {
                // Stops all chunks (progress saved) the moment a download
                // condition stops holding, e.g. Wi-Fi-only and we fell back to
                // mobile data.
                val guard = launch {
                    val block = conditions.blocked.first { it != null }
                    throw ConditionLostException(block?.message ?: "Paused")
                }
                ranges.map { range ->
                    launch(Dispatchers.IO) {
                        downloadChunk(
                            entity = entity,
                            range = range,
                            url = probe.url,
                            supportsRange = probe.supportsRanges,
                            partPath = partPath,
                            onDelta = ::reportDelta
                        )
                    }
                }.joinAll()
                guard.cancel()
            }
        } catch (ce: CancellationException) {
            throw ce // pause/cancel from the service — leave .part for resume
        } catch (e: Exception) {
            coroutineContext.ensureActive() // a chunk's call cancelled by pause
            return DownloadOutcome.Failure(e.message ?: "Download interrupted")
        } finally {
            // Persist the running total so PAUSED/FAILED rows show real
            // progress in the Active tab once the live tracker entry is cleared
            // (previously this column was only written on completion, so a
            // paused download displayed 0%).
            withContext(NonCancellable) {
                downloadDao.updateBytes(entity.id, totalDownloaded.get())
            }
        }

        // 6) Verify size and atomically promote .part -> final.
        var doneSize = totalSize
        if (audio) {
            when (val r = finishAudioExtract(entity, partPath, destPart, finalPath, totalSize)) {
                is DownloadOutcome.Failure -> return r
                else -> doneSize = downloadDao.getById(entity.id)?.filesize ?: totalSize
            }
        } else {
            val promoted = try {
                withContext(Dispatchers.IO) {
                    DownloadFiles.verifyAndPromote(partPath, finalPath, totalSize)
                }
            } catch (e: IOException) {
                return DownloadOutcome.Failure("Finalize failed: ${e.message}")
            }
            if (!promoted) return DownloadOutcome.Failure("Size verification failed")
        }

        // 7) Mark complete (durable) and update the live view, then drop it.
        withContext(NonCancellable) {
            downloadDao.updateBytes(entity.id, doneSize)
            downloadDao.updateState(entity.id, DownloadState.COMPLETED)
        }
        progressTracker.update(entity.id, doneSize, doneSize, DownloadState.COMPLETED)
        progressTracker.clear(entity.id)
        return DownloadOutcome.Success
    }

    /**
     * Sequential download for responses whose length isn't known up front.
     * Can't resume mid-file (no size to plan ranges against), so a failure
     * restarts from zero on the next attempt — fine for the archives this is
     * used for. Conditions (Wi-Fi only, schedule...) and the speed limit
     * still apply.
     */
    private suspend fun streamUnknownLength(
        entity: DownloadEntity,
        url: String,
        partPath: String,
        destPart: String,
        finalPath: String
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val call = client.newCall(entity.request(url).build())
        cancellableCall(call) {
            val resp = call.execute()
            resp.use {
                if (resp.code != 200) return@cancellableCall DownloadOutcome.Failure("Server returned HTTP ${resp.code}")
                val body = resp.body ?: return@cancellableCall DownloadOutcome.Failure("Empty response body")
                val announced = body.contentLength().takeIf { it > 0 } ?: 0L
                val handle = try {
                    DownloadFiles.openTruncated(partPath)
                } catch (e: java.io.IOException) {
                    return@cancellableCall DownloadOutcome.Failure("Storage error: ${e.message}")
                }
                val source = body.source()
                var written = 0L
                var lastPush = 0L
                handle.use { h ->
                    val channel = h.channel
                    val buffer = ByteBuffer.allocateDirect(BUFFER)
                    while (true) {
                        coroutineContext.ensureActive()
                        conditions.currentBlock()?.let { throw ConditionLostException(it.message) }
                        buffer.clear()
                        val n = source.read(buffer)
                        if (n == -1) break
                        buffer.flip()
                        while (buffer.hasRemaining()) channel.write(buffer)
                        written += n
                        usage.add(entity.provider, n)
                        val throttleMs = rateLimiter.reserve(n)
                        if (throttleMs > 0) delay(throttleMs)
                        val now = System.currentTimeMillis()
                        if (now - lastPush >= PROGRESS_PUSH_MS) {
                            lastPush = now
                            progressTracker.update(entity.id, written, announced, DownloadState.DOWNLOADING)
                        }
                    }
                }
                if (announced > 0 && written != announced) {
                    return@cancellableCall DownloadOutcome.Failure("Truncated download: $written/$announced bytes")
                }
                if (written == 0L) return@cancellableCall DownloadOutcome.Failure("Server sent an empty file")
                var doneSize = written
                if (DirectLinkParser.isAudioRef(entity.sourceRef)) {
                    val r = finishAudioExtract(entity, partPath, destPart, finalPath, written)
                    if (r is DownloadOutcome.Failure) return@cancellableCall r
                    doneSize = downloadDao.getById(entity.id)?.filesize ?: written
                } else if (!DownloadFiles.verifyAndPromote(partPath, finalPath, written)) {
                    return@cancellableCall DownloadOutcome.Failure("Size verification failed")
                }
                withContext(NonCancellable) {
                    downloadDao.updateLink(entity.id, url, 1, doneSize)
                    downloadDao.updateBytes(entity.id, doneSize)
                    downloadDao.updateState(entity.id, DownloadState.COMPLETED)
                }
                progressTracker.update(entity.id, doneSize, doneSize, DownloadState.COMPLETED)
                progressTracker.clear(entity.id)
                DownloadOutcome.Success
            }
        }
    }

    // --- internals ---------------------------------------------------------

    /**
     * Turns the downloaded video in [partPath] into an .m4a at [finalPath]: the AAC track is copied out
     * (no re-encode) into ".mux", which is moved into place and replaces the video. For a picked folder
     * [partPath] is private and the result is copied into [destPart] first. On success the row's size
     * is the audio file's size. A video without AAC audio, or that isn't an MP4, fails for good.
     */
    private suspend fun finishAudioExtract(
        entity: DownloadEntity,
        partPath: String,
        destPart: String,
        finalPath: String,
        videoSize: Long
    ): DownloadOutcome {
        // The extraction can take a while with the bar at 100%: say so.
        progressTracker.update(entity.id, videoSize, videoSize, DownloadState.DOWNLOADING, finishing = true)
        val muxPath = "$partPath.mux"
        suspend fun giveUp(message: Int): DownloadOutcome {
            withContext(NonCancellable) {
                DownloadFiles.deletePart(partPath)
                if (destPart != partPath) DownloadFiles.deletePart(destPart)
                chunkDao.deleteForDownload(entity.id)
            }
            return DownloadOutcome.Failure(context.getString(message), permanent = true)
        }
        val size = try {
            withContext(Dispatchers.IO) {
                // Only a file the extractor can't read, or without AAC, is rejected for good; any other
                // failure (disk full, ...) is retried and keeps the downloaded video.
                val mime = DownloadFiles.openFd(partPath).use { fd ->
                    try {
                        AudioExtract.audioMime(fd.fileDescriptor)
                    } catch (e: IOException) {
                        throw AudioRejected(R.string.audio_err_not_mp4)
                    }
                }
                if (AudioFinish.isPermanent(readable = true, audioMime = mime)) throw AudioRejected(R.string.audio_err_no_aac)
                val muxed = try {
                    DownloadFiles.openFd(partPath).use { input ->
                        DownloadFiles.openFd(muxPath).use { out ->
                            // An extraction cut short last time leaves its bytes behind.
                            DownloadFiles.ioErrno { Os.ftruncate(out.fileDescriptor, 0) }
                            StreamMuxer.mux(null, input.fileDescriptor, out.fileDescriptor, StreamMuxer.Output.MP4)
                            out.statSize
                        }
                    }
                } catch (e: IOException) {
                    throw IOException("Finalize failed: ${e.message}", e)
                }
                if (destPart != partPath) {
                    try {
                        DownloadFiles.copyTo(File(muxPath), destPart) { coroutineContext.ensureActive() }
                    } catch (e: IOException) {
                        runCatching { DownloadFiles.deletePart(destPart) }
                        throw e
                    }
                    if (!DownloadFiles.verifyAndPromote(destPart, finalPath, muxed)) throw IOException("Size verification failed")
                } else if (!DownloadFiles.verifyAndPromote(muxPath, finalPath, muxed)) {
                    throw IOException("Size verification failed")
                }
                muxed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AudioRejected) {
            return giveUp(e.res)
        } catch (e: IOException) {
            return DownloadOutcome.Failure(e.message ?: "Finalize failed")
        }
        // Save the result first: a kill before the video is dropped must not leave a finished .m4a
        // with rows that still point at the video.
        withContext(NonCancellable) {
            val row = downloadDao.getById(entity.id)
            downloadDao.updateLink(entity.id, row?.downloadUrl ?: entity.downloadUrl, row?.chunksAllowed ?: 1, size)
            downloadDao.updateBytes(entity.id, size)
        }
        // The video is no longer needed (and the private copy of the result with it).
        runCatching { DownloadFiles.deletePart(partPath) }
        return DownloadOutcome.Success
    }

    private data class Probe(
        val url: String,
        val supportsRanges: Boolean,
        val totalSize: Long,
        val maxConnections: Int
    )

    /**
     * Makes sure we have a live direct URL, then probes it with a 1-byte ranged
     * request.
     *  - No stored URL yet (TorBox and other lazy providers): resolve first.
     *  - Stored URL answers 401/403/404/410 (expired): resolve once and retry.
     * Resolution always goes through the provider recorded on the row.
     */
    private suspend fun resolveAndProbe(entity: DownloadEntity): Probe = withContext(Dispatchers.IO) {
        var current = entity
        var refreshed = false
        if (current.downloadUrl.isBlank()) {
            current = refreshLink(current)
            refreshed = true
        }
        // At most two probes: the stored/just-resolved URL, then one refresh.
        repeat(2) {
            coroutineContext.ensureActive()
            val req = current.request(current.downloadUrl).header("Range", "bytes=0-0").build()
            val call = client.newCall(req)
            val resp = cancellableCall(call) { call.execute() }
            try {
                when {
                    // A direct link that now answers with a web page (Drive's
                    // confirmation page, an expired signed link's error page):
                    // never save that as the file. Rebuild the link once.
                    current.provider == ProviderId.DIRECT && resp.code in 200..299 &&
                        DirectLinkParser.isWebPage(resp.header("Content-Type")) -> {
                        if (refreshed) throw IOException("The link now opens a web page instead of the file (it may have expired)")
                    }
                    resp.code == 206 -> {
                        val total = parseContentRangeTotal(resp.header("Content-Range"))
                            ?: current.filesize
                        return@withContext Probe(current.downloadUrl, true, total, current.chunksAllowed)
                    }
                    resp.code == 200 -> {
                        val total = resp.body?.contentLength()?.takeIf { it > 0 } ?: current.filesize
                        return@withContext Probe(current.downloadUrl, false, total, current.chunksAllowed)
                    }
                    resp.code in DEAD_LINK_CODES && !refreshed -> {
                        // fall through to refresh below
                    }
                    else -> throw IOException("Server returned HTTP ${resp.code}")
                }
            } finally {
                resp.close()
            }
            current = refreshLink(current)
            refreshed = true
        }
        throw IOException("Could not obtain a working download link")
    }

    /**
     * Asks the owning provider for a fresh direct URL and persists ONLY the
     * link fields (see [DownloadDao.updateLink] for why not a full-row update).
     * Returns an updated in-memory copy for the caller to continue with.
     */
    private suspend fun refreshLink(entity: DownloadEntity): DownloadEntity {
        return when (val r = downloadsRepository.resolveLink(entity.provider, entity.sourceRef)) {
            is DataResult.Success -> {
                val updated = entity.copy(
                    downloadUrl = r.data.url,
                    chunksAllowed = r.data.maxConnections?.coerceAtLeast(1) ?: entity.chunksAllowed,
                    filesize = r.data.filesize?.takeIf { it > 0 } ?: entity.filesize
                )
                downloadDao.updateLink(updated.id, updated.downloadUrl, updated.chunksAllowed, updated.filesize)
                updated
            }
            is DataResult.Error -> throw IOException(r.message)
        }
    }

    /**
     * Loads persisted chunk rows; (re)creates them if absent or if their total
     * coverage no longer matches [totalSize] (e.g. size changed after refresh).
     */
    private suspend fun ensureChunkRows(
        downloadId: String,
        ranges: List<ChunkRange>,
        totalSize: Long
    ): List<ChunkEntity> = withContext(Dispatchers.IO) {
        val existing = chunkDao.getForDownload(downloadId)
        val coverageOk = existing.isNotEmpty() &&
            existing.sumOf { it.endByte - it.startByte + 1 } == totalSize
        if (coverageOk) return@withContext existing

        if (existing.isNotEmpty()) chunkDao.deleteForDownload(downloadId)
        val rows = ranges.map {
            ChunkEntity(
                downloadId = downloadId,
                index = it.index,
                startByte = it.startByte,
                endByte = it.endByte,
                bytesWritten = 0L,
                complete = false
            )
        }
        chunkDao.insertAll(rows)
        rows
    }

    /**
     * Streams one range to its absolute offset. Writes strictly within
     * [ChunkRange.startByte]..[ChunkRange.endByte] and never past it, even if the
     * stream yields more. Persists progress on a 4 MiB throttle and, critically,
     * in a NonCancellable finally so pause/cancel/failure all leave a resumable
     * offset on disk.
     */
    private suspend fun downloadChunk(
        entity: DownloadEntity,
        range: ChunkRange,
        url: String,
        supportsRange: Boolean,
        partPath: String,
        onDelta: (Int) -> Unit
    ) {
        // Resume: pick up where this chunk left off (range mode only — a
        // non-range server forces a restart from 0).
        val resumeFrom = if (supportsRange) {
            chunkDao.getForDownload(entity.id)
                .firstOrNull { it.index == range.index }
                ?.takeIf { !it.complete }
                ?.bytesWritten ?: 0L
        } else 0L

        if (supportsRange && resumeFrom >= range.size) {
            chunkDao.markComplete(entity.id, range.index, range.size)
            return
        }

        val writeOffset = range.startByte + resumeFrom
        val reqBuilder = entity.request(url)
        if (supportsRange) {
            reqBuilder.header("Range", "bytes=$writeOffset-${range.endByte}")
        }
        val call = client.newCall(reqBuilder.build())
        cancellableCall(call) {
            val resp = call.execute()

            var written = resumeFrom
            try {
                // In range mode the server MUST honor the range (206). A 200 here
                // would mean it's resending from byte 0 — writing that at our offset
                // would corrupt the file, so we reject it.
                if (supportsRange && resp.code != 206) {
                    throw IOException("Range not honored (HTTP ${resp.code})")
                }
                if (!supportsRange && resp.code != 200) {
                    throw IOException("Unexpected HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("Empty response body")
                // BufferedSource lets us read directly into a direct ByteBuffer,
                // skipping the byte[] intermediate that body.byteStream() forces.
                val source = body.source()
                val maxForChunk = range.size

                // A seekable FileChannel (plain file or folder-picker document);
                // writing through
                // the channel with a direct ByteBuffer keeps the bytes off the JVM
                // heap on the network → disk path. Per-chunk fsync removed — the
                // single fsync in verifyAndPromote (before rename) is the only one
                // that matters for the rename-atomic guarantee. Worst case on crash
                // is re-downloading a few MB of in-flight bytes from the page cache;
                // chunk OFFSETS are still persisted to Room every 4 MiB.
                DownloadFiles.openAt(partPath, writeOffset).use { handle ->
                    val channel = handle.channel
                    val buffer = ByteBuffer.allocateDirect(BUFFER)
                    var sincePersist = 0L
                    while (written < maxForChunk) {
                        coroutineContext.ensureActive() // cooperative cancel point
                        buffer.clear()
                        val remaining = maxForChunk - written
                        val cap = min(buffer.capacity().toLong(), remaining).toInt()
                        buffer.limit(cap)
                        val n = source.read(buffer)
                        if (n == -1) break
                        buffer.flip()
                        while (buffer.hasRemaining()) channel.write(buffer)
                        written += n
                        sincePersist += n
                        onDelta(n)
                        // Global speed limit (Settings → Downloads); 0 ms when off.
                        val throttleMs = rateLimiter.reserve(n)
                        if (throttleMs > 0) delay(throttleMs)
                        if (sincePersist >= PERSIST_INTERVAL) {
                            chunkDao.updateProgress(entity.id, range.index, written)
                            sincePersist = 0L
                        }
                    }
                }

                if (written >= maxForChunk) {
                    chunkDao.markComplete(entity.id, range.index, written)
                } else {
                    // Short read without hitting our boundary → the stream ended
                    // early; treat as failure so the whole download retries/resumes.
                    throw IOException("Truncated chunk ${range.index}: $written/${maxForChunk}")
                }
            } finally {
                // Persist the latest offset even under cancellation/failure.
                withContext(NonCancellable) {
                    chunkDao.updateProgress(entity.id, range.index, written)
                }
                resp.close()
            }
        }
    }

    /** Parses the total size from a "Content-Range: bytes 0-0/123456" header. */
    private fun parseContentRangeTotal(header: String?): Long? {
        val total = header?.substringAfter('/', "")?.trim()
        return total?.toLongOrNull()?.takeIf { it > 0 }
    }
}

/**
 * Runs a blocking OkHttp exchange ([block], on [call]) so that pause and
 * cancel stop it at once. OkHttp blocks the thread in execute() and in
 * every body read, and coroutine cancellation can't interrupt a blocked
 * thread: a pause used to wait for the next bytes, up to the 60 s read
 * timeout on a slow or stalled connection. Here a watcher cancels the
 * call itself the moment the coroutine is cancelled, so the blocked read
 * fails immediately (progress is still saved by the callers' finally).
 */
internal suspend fun <T> cancellableCall(call: Call, block: suspend () -> T): T = coroutineScope {
    val done = AtomicBoolean(false)
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!done.get()) call.cancel()
        }
    }
    try {
        block()
    } finally {
        done.set(true)
        watcher.cancel()
    }
}

/** A GET for this file, with the browser's Referer / User-Agent when it came from the Browser tab. */
internal fun DownloadEntity.request(url: String): Request.Builder =
    PrivateRequests.tag(Request.Builder().url(url).get(), PrivateRequests.isPrivate(id)).apply {
        referer?.let { header("Referer", it) }
        com.abhinavxt.debforge.domain.DirectLinkParser.crossOrigin(referer, url)?.let { header("Origin", it) }
        userAgent?.let { header("User-Agent", it) }
    }
