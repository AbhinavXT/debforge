package com.abhinavxt.debforge.download

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.abhinavxt.debforge.data.local.ChunkDao
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.download.conditions.DownloadConditions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs the download queue, independent of WHICH Android component keeps the
 * process alive. Two hosts exist:
 *  - [DownloadJobService]: a user-initiated data transfer job (Android 14+),
 *    which is not subject to Android 15's 6-hour dataSync limit.
 *  - [DownloadService]: a dataSync foreground service, used on Android 11-13
 *    and as a fallback when the job can't be scheduled.
 *
 * A host calls [start] and gets a [Session]; the runner calls the session's
 * `onIdle` when the queue drains or the host asked it to [stop], and only after
 * every running file has finished its cleanup. The runner owns its own scope,
 * so a host being destroyed never interrupts cleanup.
 *
 * Concurrency model:
 *  - One loop is the only thing that claims rows: oldest QUEUED -> publish in
 *    [running] -> mark DOWNLOADING -> run in its own coroutine. Up to
 *    [maxFiles] YouTube files run together; any other file runs alone
 *    ([canJoin]). The order is strict, nothing is skipped.
 *  - Pause/cancel/yield of a RUNNING file cancels only its download job; the
 *    entry's `interrupt` tells what the cancellation meant.
 *  - Non-active pause/cancel is a direct DB edit.
 *  - The download job is created LAZY and published whole, so a pause or cancel
 *    that finds the id always finds a cancellable job.
 */
@Singleton
class DownloadQueueRunner @Inject constructor(
    private val downloader: ChunkedDownloader,
    private val downloadDao: DownloadDao,
    private val chunkDao: ChunkDao,
    private val progressTracker: DownloadProgressTracker,
    private val conditions: DownloadConditions,
    private val completionNotifier: CompletionNotifier,
    private val serviceCleaner: ServiceCleaner,
    private val sponsorSegments: com.abhinavxt.debforge.data.sponsor.SponsorSegmentRepository,
    private val subtitleFetcher: SubtitleFetcher,
    private val localMetadata: LocalMetadata,
    private val settings: com.abhinavxt.debforge.data.prefs.SettingsStore,
    private val gate: YouTubeGate,
    @ApplicationContext private val context: Context
) {
    /**
     * Why a session ended. DEFERRED = a rule (the schedule) says "not now";
     * the host should shut down and let [DownloadScheduler] set a wake-up.
     */
    enum class StopCause(
        /** Should the host ask the scheduler to look at the queue again? */
        val recheck: Boolean = true
    ) {
        QUEUE_EMPTY, DEFERRED, HOST_STOPPED(recheck = false),
        /** The next file would go over the storage limit; it stays QUEUED. */
        STORAGE_FULL,
        /** YouTube kept refusing; its rows stay QUEUED until the app is opened again. */
        YOUTUBE_BLOCKED(recheck = false)
    }

    /** A host's handle on the running queue. */
    class Session internal constructor(internal val onIdle: (StopCause) -> Unit) {
        @Volatile internal var stopRequested = false
        internal var loop: Job? = null
        /** Poked when a file ends or work changes, so the loop looks again. */
        internal val wake = Channel<Unit>(Channel.CONFLATED)
        /** A file was put back because a rule says "not now". */
        @Volatile internal var deferred = false
    }

    /** A file downloading now; [active] holds them in start order. */
    data class ActiveFile(val id: String, val filename: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val lock = Any()
    private var session: Session? = null   // guarded by lock
    private var kicked = false             // guarded by lock

    private class Running(val entity: DownloadEntity, val job: Job) {
        @Volatile var interrupt: Interrupt? = null
        /** Counts taps, so pause, resume, pause is seen as a new pause. */
        @Volatile var taps = 0
        /** The completion steps have started: too late to cancel. */
        var completing = false
        /** Can change on the first run, when the format is picked. */
        @Volatile var filename = entity.filename
    }

    private val running = LinkedHashMap<String, Running>() // guarded by switchLock
    /** Makes "is [id] running? then interrupt" atomic with entries coming and going. */
    private val switchLock = Any()

    // shortcut: pieces are buffered whole (about 32 MB a file), stream them to disk to allow more files.
    internal var maxFiles: Int = context.getSystemService(ActivityManager::class.java)
        .let { if (it.isLowRamDevice || it.memoryClass < 192) 1 else MAX_FILES }

    /** Points where tests hold the runner to make a race happen. */
    internal enum class Step { DRAINED, CLAIMING, SETTLED, DELETING }
    internal var onStep: suspend (Step, String) -> Unit = { _, _ -> }

    /** The engine call, replaceable in tests. */
    internal var download: suspend (DownloadEntity) -> DownloadOutcome = { downloader.download(it) }

    /**
     * PAUSE / CANCEL come from the user. YIELD means the host is going away
     * (job stopped, foreground-service time limit): the file goes back to
     * QUEUED so it resumes automatically next time.
     */
    private enum class Interrupt { PAUSE, CANCEL, YIELD }

    private val _active = MutableStateFlow<List<ActiveFile>>(emptyList())
    val active: StateFlow<List<ActiveFile>> = _active.asStateFlow()

    private val _waitingOnYouTube = MutableStateFlow(false)
    /** True while the queue has nothing to do but wait for [YouTubeGate]. */
    val waitingOnYouTube: StateFlow<Boolean> = _waitingOnYouTube.asStateFlow()

    /**
     * Starts the queue loop for a host. Returns null if a live session is
     * already running (the host should then stand down). If the previous
     * session is still winding down after [stop], the new loop waits for it.
     */
    fun start(onIdle: (StopCause) -> Unit): Session? = synchronized(lock) {
        val prev = session
        if (prev != null && !prev.stopRequested) return null
        val s = Session(onIdle)
        session = s
        gate.allowProbe()
        DownloadNotifications.cancelStoppedBySystem(context)
        kicked = false
        s.loop = scope.launch {
            prev?.loop?.join()
            runLoop(s)
        }
        s
    }

    /**
     * Called after new work is queued. If a live session exists, it's told to
     * look again before exiting (so an enqueue racing with "queue empty" is
     * never lost) and this returns true. False means a host must be started.
     */
    fun offerWork(): Boolean = synchronized(lock) {
        val s = session
        if (s != null && !s.stopRequested) {
            kicked = true
            s.wake.trySend(Unit)
            true
        } else {
            false
        }
    }

    /** True while a session exists that has not been asked to stop. */
    fun hasLiveSession(): Boolean = synchronized(lock) { session?.let { !it.stopRequested } == true }

    /**
     * Host is going away. Running files are interrupted with progress saved
     * and left QUEUED; the loop exits and calls onIdle(HOST_STOPPED). Returns
     * immediately — cleanup continues on the runner's own scope.
     */
    fun stop(s: Session) {
        synchronized(lock) {
            if (session !== s || s.stopRequested) return
            s.stopRequested = true
        }
        s.wake.trySend(Unit) // a wait for YouTube has no file whose end would wake it
        synchronized(switchLock) {
            running.values.forEach {
                // A user's PAUSE / CANCEL that just landed must survive: YIELD
                // would send a paused file back to QUEUED.
                if (it.interrupt == null) it.interrupt = Interrupt.YIELD
                it.job.cancel()
            }
        }
    }

    fun pause(id: String) {
        if (interruptIfActive(id, Interrupt.PAUSE)) return
        scope.launch {
            // It may have finished since the tap (Pause all works from a list taken earlier).
            if (downloadDao.pauseUnlessCompleted(id) == 0) return@launch
            clearStoppedNoticeIfIdle()
            wake() // the head of the queue may have changed
            // The loop may have picked this file up while the write was in
            // flight (after its "was it paused?" check): stop it now rather
            // than let it download until the next tap.
            interruptIfActive(id, Interrupt.PAUSE)
        }
    }

    fun cancel(id: String) {
        if (interruptIfActive(id, Interrupt.CANCEL)) return
        scope.launch {
            // Out of QUEUED before the (slow) deletes, so the loop can't claim it; if it just did, it cancels.
            // No row changed: a file that finished meanwhile belongs to Media now, deleting its row would orphan it.
            if (downloadDao.pauseUnlessCompleted(id) == 0) return@launch
            if (interruptIfActive(id, Interrupt.CANCEL)) return@launch
            val entity = downloadDao.getById(id)
            onStep(Step.DELETING, id)
            chunkDao.deleteForDownload(id)
            // Files first, row last: while the row exists, no other file can be given this path.
            DownloadFiles.deletePart(entity?.partFilePath)
            DownloadFiles.pruneTitleFolders(entity?.finalFilePath, settings.downloadDirFlow.first())
            DownloadFiles.deletePending(id)
            artworkFile(context, id).delete()
            downloadDao.delete(id)
            // A Resume during the deletes can have let the loop claim it.
            interruptIfActive(id, Interrupt.CANCEL)
            progressTracker.clear(id)
            clearStoppedNoticeIfIdle()
            wake()
        }
    }

    /** "Paused by the system" has nothing to offer once no work is left. */
    private suspend fun clearStoppedNoticeIfIdle() {
        if (!downloadDao.hasPendingWork()) DownloadNotifications.cancelStoppedBySystem(context)
    }

    /** Makes the loop look at the queue again, after an edit made around the runner. */
    internal fun wake() {
        synchronized(lock) { session?.wake?.trySend(Unit) }
    }

    /** Interrupts [id] if it's downloading now. */
    private fun interruptIfActive(id: String, why: Interrupt): Boolean {
        synchronized(switchLock) {
            val entry = running[id] ?: return false
            if (why == Interrupt.CANCEL && entry.completing) return true
            // A cancel is never downgraded (Pause all can land after it).
            if (entry.interrupt != Interrupt.CANCEL) {
                entry.interrupt = why
                entry.taps++
            }
            entry.job.cancel()
            return true
        }
    }

    // --- loop --------------------------------------------------------------

    private suspend fun runLoop(s: Session) {
        var cause = StopCause.QUEUE_EMPTY
        val files = mutableListOf<Job>()
        try {
            // Recover items interrupted by process death / a previous host.
            downloadDao.requeueOrphans()
            while (true) {
                // Taken first: a file that ends after this leaves a wake that the receives below see.
                val busy = synchronized(switchLock) { running.values.map { it.entity } }
                if (s.stopRequested) {
                    cause = StopCause.HOST_STOPPED
                    break
                }
                // Outside the download schedule: don't start the next file.
                if (s.deferred || conditions.currentBlock()?.waitInPlace == false) {
                    cause = StopCause.DEFERRED
                    break
                }
                val head = downloadDao.nextInState(DownloadState.QUEUED)
                // YouTube is refusing requests: its rows wait, anything else goes ahead.
                val hold = if (head != null && isYouTube(head)) gate.waitMs() else 0L
                val next = if (hold > 0) downloadDao.nextQueuedNotYouTube() else head
                if (next == null) {
                    if (busy.isNotEmpty() || (hold > 0 && !gate.exhausted)) {
                        _waitingOnYouTube.value = hold > 0 && busy.isEmpty()
                        s.doze(hold)
                        continue
                    }
                    if (!close(s)) continue
                    if (head != null) cause = StopCause.YOUTUBE_BLOCKED
                    break
                }
                // A requeued row whose old run is still cleaning up must not start twice.
                if (busy.any { it.id == next.id } || !canJoin(next, busy, maxFiles)) {
                    s.doze(hold)
                    continue
                }
                // Storage limit: a file that has not started waits (row stays
                // QUEUED, nothing is deleted). Only gates starts, so a running
                // file is never interrupted.
                if (conditions.freshStorageBlocks(next)) {
                    // Space may be freed. Held YouTube rows are still waiting too: ending with
                    // STORAGE_FULL would restart the queue at once and ask YouTube again.
                    if (busy.isNotEmpty() || (hold > 0 && !gate.exhausted)) {
                        s.doze(hold)
                        continue
                    }
                    // Giving up on YouTube doesn't recheck, so work offered meanwhile must be seen here.
                    if (hold > 0 && !close(s)) continue
                    cause = if (hold > 0) StopCause.YOUTUBE_BLOCKED else StopCause.STORAGE_FULL
                    break
                }
                _waitingOnYouTube.value = false
                files.removeAll { it.isCompleted }
                startFile(s, next)?.let(files::add)
            }
        } finally {
            withContext(NonCancellable) {
                // The next session requeues DOWNLOADING rows, so every file's cleanup has to be over first.
                files.joinAll()
                synchronized(lock) { if (session === s) session = null }
                if (s.stopRequested) cause = StopCause.HOST_STOPPED
                _waitingOnYouTube.value = false
                if (cause == StopCause.YOUTUBE_BLOCKED) DownloadNotifications.notifyYouTubeGaveUp(context)
                s.onIdle(cause)
            }
        }
    }

    /** Ends [s] as the live session, unless work was offered since the loop last looked: then false. */
    private suspend fun close(s: Session): Boolean {
        onStep(Step.DRAINED, "")
        return synchronized(lock) {
            if (kicked) {
                kicked = false
                false
            } else {
                if (session === s) session = null
                true
            }
        }
    }

    /** Until something changes, or for [hold] ms when the gate reopening is a change too. */
    private suspend fun Session.doze(hold: Long) {
        if (hold > 0) withTimeoutOrNull(hold) { wake.receive() } else wake.receive()
    }

    /** Claims [entity] and runs it; null if it was not started after all. */
    private suspend fun startFile(s: Session, entity: DownloadEntity): Job? {
        val result = arrayOfNulls<DownloadOutcome>(1)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            result[0] = try {
                download(entity)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                DownloadOutcome.Failure(t.message ?: "Unexpected error")
            }
        }
        val entry = Running(entity, job)
        synchronized(switchLock) {
            running[entity.id] = entry
            publishActive()
        }
        var handedOff = false
        try {
            // Guards: a non-active cancel/pause may have raced ahead and deleted
            // or paused this row, or the host may have asked us to stop.
            val fresh = downloadDao.getById(entity.id)
            onStep(Step.CLAIMING, entity.id)
            // markDownloading is a compare-and-set: a pause between the read above and this write wins.
            if (fresh == null || fresh.state == DownloadState.PAUSED || s.stopRequested || downloadDao.markDownloading(entity.id) == 0) {
                job.cancel()
                finish(s, entry, started = false, outcome = null)
                return null
            }

            progressTracker.update(
                entity.id, entity.bytesDownloaded, entity.filesize, DownloadState.DOWNLOADING
            )

            return scope.launch {
                val names = launch {
                    downloadDao.observeById(entity.id).collect { row ->
                        if (row != null && row.filename != entry.filename) {
                            entry.filename = row.filename
                            synchronized(switchLock) { publishActive() }
                        }
                    }
                }
                try {
                    job.start()
                    job.join()
                    finish(s, entry, started = true, outcome = result[0])
                } finally {
                    names.cancel()
                    unpublish(entry)
                    s.wake.trySend(Unit)
                }
            }.also { handedOff = true }
        } finally {
            if (!handedOff) {
                job.cancel()
                unpublish(entry)
            }
        }
    }

    /**
     * Applies what happened to a file that has stopped running (or, not [started], was never claimed), then
     * unpublishes it. A pause or cancel that arrives while this is busy is applied before the entry goes.
     */
    private suspend fun finish(s: Session, entry: Running, started: Boolean, outcome: DownloadOutcome?) {
        var first = true
        var applied = 0
        while (true) {
            val why = synchronized(switchLock) {
                // Checked and removed in one step: after this, pause and cancel edit the database themselves.
                if (!first && entry.taps == applied) {
                    running.remove(entry.entity.id, entry)
                    publishActive()
                    return
                }
                applied = entry.taps
                entry.interrupt
            }
            // Later rounds, and rows never claimed, only have a user's tap left to honour.
            if ((first && started) || why == Interrupt.PAUSE || why == Interrupt.CANCEL) {
                apply(s, entry, why, first && started, outcome)
            }
            first = false
            onStep(Step.SETTLED, entry.entity.id)
        }
    }

    private suspend fun apply(s: Session, entry: Running, why: Interrupt?, justRan: Boolean, outcome: DownloadOutcome?) {
        val id = entry.entity.id
        // Name and paths may have changed during the run.
        val entity = downloadDao.getById(id) ?: entry.entity
        // An interrupt during the last steps throws the engine's Success away; the row still says it finished.
        val completed = outcome is DownloadOutcome.Success || entity.state == DownloadState.COMPLETED
        when {
            why == Interrupt.CANCEL -> {
                chunkDao.deleteForDownload(id)
                // Files first, row last: while the row exists, no other file can be given this path.
                DownloadFiles.deletePart(entity.partFilePath)
                DownloadFiles.deletePending(id)
                artworkFile(context, id).delete()
                // Honour an explicit cancel even if the file was already promoted.
                if (completed) DownloadFiles.deleteFinal(entity.finalFilePath)
                DownloadFiles.pruneTitleFolders(entity.finalFilePath, settings.downloadDirFlow.first())
                downloadDao.delete(id)
            }
            // Nothing puts a finished file back; its completion steps run once, right after the run.
            // A cancel that got in just before is left to the next round, which deletes the file.
            completed -> if (justRan && synchronized(switchLock) { (entry.interrupt != Interrupt.CANCEL).also { entry.completing = it } }) {
                completionNotifier.notifyCompleted(entity)
                serviceCleaner.onCompleted(entity)
                prefetchSponsorSegments(entity)
                scope.launch { subtitleFetcher.fetchFor(entity) }
                scope.launch { runCatching { localMetadata.fillFrame(entity) } }
            }
            why == Interrupt.PAUSE -> downloadDao.updateState(id, DownloadState.PAUSED)
            why == Interrupt.YIELD -> {
                Log.i("DownloadQueue", "Requeued $id: host stopped (yield)")
                downloadDao.updateState(id, DownloadState.QUEUED)
            }
            outcome is DownloadOutcome.Failure -> downloadDao.setFailed(id, outcome.message)
            // Back in line with its pieces; the gate decides when it runs again.
            outcome is DownloadOutcome.YouTubeBlocked -> downloadDao.updateState(id, DownloadState.QUEUED)
            // Not an error: back in line, resumes in the next window.
            outcome is DownloadOutcome.Deferred -> {
                downloadDao.updateState(id, DownloadState.QUEUED)
                s.deferred = true
            }
        }
        progressTracker.clear(id)
    }

    /** A finished YouTube download gets its SponsorBlock segments cached so it skips offline. Best effort, off the queue. */
    private fun prefetchSponsorSegments(entity: DownloadEntity) {
        val videoId = com.abhinavxt.debforge.domain.YouTubeLinks.parseSourceRef(entity.sourceRef)?.videoId ?: return
        scope.launch { sponsorSegments.prefetch(videoId) }
    }

    private fun unpublish(entry: Running) {
        synchronized(switchLock) {
            running.remove(entry.entity.id, entry)
            publishActive()
        }
    }

    /** Call with [switchLock] held. */
    private fun publishActive() {
        _active.value = running.values.map { ActiveFile(it.entity.id, it.filename) }
    }
}

private const val MAX_FILES = 3

/** May [next] start beside [running]? Only YouTube files share the queue; anything else runs alone. */
internal fun canJoin(next: DownloadEntity, running: Collection<DownloadEntity>, max: Int): Boolean {
    return running.isEmpty() || (running.size < max && isYouTube(next) && running.all(::isYouTube))
}

private fun isYouTube(e: DownloadEntity) = e.sourceRef.startsWith("yt:")
