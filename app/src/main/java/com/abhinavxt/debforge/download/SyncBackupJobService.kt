package com.abhinavxt.debforge.download

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.abhinavxt.debforge.data.backup.SyncFolder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Once a day: writes this device's backup into the folder chosen for syncing. */
@AndroidEntryPoint
class SyncBackupJobService : JobService() {

    @Inject lateinit var sync: SyncFolder

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            try {
                if (sync.folder != null) {
                    // The error is recorded for the settings screen. Without access, stop until a folder is chosen again.
                    runCatching { sync.backUp() }.onFailure {
                        if (it is SyncFolder.AccessLostException) SyncBackupJobService.sync(this@SyncBackupJobService, false)
                    }
                }
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 4205

        /** Scheduled exactly while a folder is chosen. */
        fun sync(context: Context, enabled: Boolean) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!enabled) { js.cancel(JOB_ID); return }
            if (js.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, SyncBackupJobService::class.java))
                .setPeriodic(TimeUnit.HOURS.toMillis(24))
                .setRequiresBatteryNotLow(true)
                .setPersisted(true)
                .build()
            runCatching { js.schedule(job) }
        }
    }
}
