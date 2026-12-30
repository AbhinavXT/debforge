package com.abhinavxt.debforge.download

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground-service host for [DownloadQueueRunner]. Used on Android 11-13
 * (no user-initiated jobs there) and as a fallback on 14+ when the job can't
 * be scheduled (see [DownloadScheduler]).
 *
 * Android 15+ gives dataSync foreground services ~6 hours per 24h while the
 * app is in the background. When that runs out the system calls [onTimeout]
 * and we MUST stop within seconds or the app is crashed. We yield: the active
 * file keeps its progress and goes back to QUEUED, the user gets a
 * notification, and the queue resumes when the app is next opened.
 */
@AndroidEntryPoint
class DownloadService : Service() {

    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var progressTracker: DownloadProgressTracker
    @Inject lateinit var scheduler: DownloadScheduler

    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var session: DownloadQueueRunner.Session? = null

    /** Held while a session is live: without it the CPU sleeps with the screen off. */
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "debforge:downloads")
            .apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadNotifications.ensureChannel(this)
        DownloadNotifications.observe(this, hostScope, runner, progressTracker)
    }

    // No timeout: a queue has no known length, and every way out releases it.
    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must promote to foreground promptly after startForegroundService().
        // minSdk 30, so the typed overload (API 29) is always available.
        Log.i(TAG, "Service start (sticky restart: ${intent == null})")
        try {
            startForeground(
                DownloadNotifications.ONGOING_ID,
                DownloadNotifications.ongoing(this, null, DownloadNotifications.title(this, runner.active.value)),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: IllegalStateException) {
            // Refused, typically on a sticky restart from the background.
            Log.w(TAG, "startForeground refused", e)
            DownloadNotifications.notifyStoppedBySystem(this)
            shutdown()
            return START_NOT_STICKY
        }
        if (session == null) {
            session = runner.start { cause ->
                scheduler.logSessionEnd(cause)
                hostScope.launch { onQueueIdle(cause) }
            }
            // Another host (the job) already runs the queue — nothing to do.
            if (session == null) shutdown() else wakeLock.acquire()
        }
        return START_STICKY
    }

    private suspend fun onQueueIdle(cause: DownloadQueueRunner.StopCause) {
        session = null
        shutdown()
        // Close the tiny window where an enqueue saw "running" just as the
        // loop decided to exit.
        // Deferred -> ensureRunning sets the schedule wake-up alarm.
        if (cause.recheck) scheduler.ensureRunning()
    }

    /** Android 15+: daily dataSync budget exhausted while in the background. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(TAG, "Service timeout (type $fgsType)")
        session?.let(runner::stop)
        session = null
        DownloadNotifications.notifyTimeLimitReached(this)
        shutdown()
    }

    private fun shutdown() {
        wakeLock.release() // no-op when not held
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // If the system destroys us without onTimeout (rare), still hand the
        // active file back to the queue instead of leaving it DOWNLOADING.
        // onTimeout clears the session first, so a timed-out service is not restarted from here.
        Log.i(TAG, "Service destroy (session live: ${session != null})")
        session?.let {
            runner.stop(it)
            scheduler.recoverAfterStop()
        }
        session = null
        wakeLock.release()
        hostScope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "DownloadService"
    }
}
