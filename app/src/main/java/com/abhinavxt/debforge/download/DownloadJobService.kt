package com.abhinavxt.debforge.download

import android.app.job.JobParameters
import android.app.job.JobService
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresApi
import com.abhinavxt.debforge.data.local.DownloadDao
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * User-initiated data transfer (UIDT) job host for [DownloadQueueRunner] on
 * Android 14+. This is Google's recommended mechanism for large downloads the
 * user explicitly started: unlike a dataSync foreground service it has no
 * fixed 6-hour daily cap on Android 15.
 *
 * Lifecycle:
 *  - onStartJob: attach the progress notification (required for UIDT) and
 *    start the queue. Return true = work continues asynchronously.
 *  - Queue drains: jobFinished(reschedule = false).
 *  - onStopJob (network lost, system pressure, user stopped it in Task
 *    Manager): yield the active file back to QUEUED with progress saved.
 *    Reschedule unless the USER stopped it.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@AndroidEntryPoint
class DownloadJobService : JobService() {

    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var progressTracker: DownloadProgressTracker
    @Inject lateinit var scheduler: DownloadScheduler
    @Inject lateinit var downloadDao: DownloadDao

    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: DownloadQueueRunner.Session? = null
    private var observer: Job? = null
    private var reporter: Job? = null
    private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        DownloadNotifications.ensureChannel(this)
        setNotification(
            params,
            DownloadNotifications.ONGOING_ID,
            DownloadNotifications.ongoing(this, null, DownloadNotifications.title(this, runner.active.value)),
            JOB_END_NOTIFICATION_POLICY_REMOVE
        )
        val s = runner.start { cause ->
            scheduler.logSessionEnd(cause)
            hostScope.launch { onQueueIdle(params, cause) }
        } ?: return false // another host already runs the queue

        session = s
        observer = DownloadNotifications.observe(this, hostScope, runner, progressTracker)
        reporter?.cancel()
        reporter = reportBytes(params)
        return true
    }

    /** Tells JobScheduler how far the transfer is. Counts all of the app's traffic, which is close enough for a hint. */
    private fun reportBytes(params: JobParameters): Job = hostScope.launch {
        val atStart = TrafficStats.getUidRxBytes(Process.myUid())
        while (true) {
            delay(BYTES_INTERVAL_MS)
            val remaining = downloadDao.remainingPendingBytes()
            val (transferred, estimate) =
                networkBytes(atStart, TrafficStats.getUidRxBytes(Process.myUid()), remaining) ?: continue
            updateTransferredNetworkBytes(params, transferred, 0)
            estimate?.let { updateEstimatedNetworkBytes(params, it, 0) }
        }
    }

    private suspend fun onQueueIdle(params: JobParameters, cause: DownloadQueueRunner.StopCause) {
        session = null
        observer?.cancel()
        reporter?.cancel() // nothing may be reported after jobFinished
        if (stopped) return // onStopJob already told the system what to do
        jobFinished(params, false)
        // Deferred -> ensureRunning sets the schedule wake-up alarm.
        if (cause.recheck) scheduler.ensureRunning()
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        val userStop = params.stopReason == JobParameters.STOP_REASON_USER
        Log.i(TAG, "onStopJob reason=${params.stopReason} userStop=$userStop")
        session?.let(runner::stop)
        session = null
        observer?.cancel()
        reporter?.cancel()
        // Let the system retry (e.g. when the network returns) unless the user
        // deliberately stopped DebForge from the Task Manager.
        if (!userStop) scheduler.recoverAfterStop()
        return !userStop
    }

    private companion object {
        const val TAG = "DownloadJob"
        const val BYTES_INTERVAL_MS = 5_000L
    }

    override fun onDestroy() {
        hostScope.cancel()
        super.onDestroy()
    }
}

/**
 * Bytes received since the job started, and the expected total (null when the
 * queue's remaining size is unknown). Null altogether when the device does not
 * count traffic per app.
 */
internal fun networkBytes(atStart: Long, now: Long, remaining: Long): Pair<Long, Long?>? {
    val unsupported = TrafficStats.UNSUPPORTED.toLong()
    if (atStart == unsupported || now == unsupported) return null
    val transferred = (now - atStart).coerceAtLeast(0)
    return transferred to if (remaining > 0) transferred + remaining else null
}
