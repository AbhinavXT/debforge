package com.abhinavxt.debforge.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.abhinavxt.debforge.download.follow.WatchlistChecker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** "Add" on a watchlist notification: sends the found release to the service. Not exported. */
@AndroidEntryPoint
class WatchlistActionReceiver : BroadcastReceiver() {

    @Inject lateinit var checker: WatchlistChecker

    override fun onReceive(context: Context, intent: Intent) {
        val rowId = intent.getLongExtra(EXTRA_ROW_ID, -1)
        if (intent.action != ACTION_ADD || rowId < 0) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (val added = checker.add(rowId, ADD_TIMEOUT_MS)) {
                    is WatchlistChecker.Added.Done -> DownloadNotifications.notifyWatchlistTitle(context, added.notice)
                    is WatchlistChecker.Added.Failed -> DownloadNotifications.notifyWatchlistTitle(context, added.notice)
                    WatchlistChecker.Added.Gone -> DownloadNotifications.cancelWatchlistTitle(context, rowId)
                }
            } catch (e: Exception) {
                android.util.Log.w("WatchlistAdd", "Add failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Under the time a broadcast may take, with room to post the result. */
        private const val ADD_TIMEOUT_MS = 8_000L
        const val ACTION_ADD = "com.abhinavxt.debforge.action.WATCHLIST_ADD"
        const val EXTRA_ROW_ID = "com.abhinavxt.debforge.extra.WATCHLIST_ID"
    }
}
