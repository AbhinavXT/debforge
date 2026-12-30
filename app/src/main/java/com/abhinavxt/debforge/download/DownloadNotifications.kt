package com.abhinavxt.debforge.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.abhinavxt.debforge.AppActions
import com.abhinavxt.debforge.MainActivity
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.watchlist.WatchlistLinks
import com.abhinavxt.debforge.download.follow.WatchlistNotice
import com.abhinavxt.debforge.domain.DownloadProgress
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Notification building shared by both queue hosts ([DownloadJobService] and
 * [DownloadService]) so the user sees the same thing whichever one runs.
 */
/** What the ongoing notification is asking to cancel: ids captured at the tap, and their names for the title. */
data class CancelAsk(val ids: List<String>, val names: List<String>)

object DownloadNotifications {

    const val CHANNEL_ID = "debforge_downloads"
    const val ONGOING_ID = 1001
    const val EXTRA_PROVIDER = "com.abhinavxt.debforge.extra.PROVIDER"
    const val EXTRA_JOB_REF = "com.abhinavxt.debforge.extra.JOB_REF"
    private const val INFO_ID = 1002
    private const val READY_ID = 1003
    private const val FOLLOW_ID = 1004
    private const val SUBSCRIPTION_ID = 1010
    private const val BLOCKED_ID = 1011
    const val WATCHLIST_CHANNEL_ID = "debforge_watchlist"
    private const val WATCHLIST_TAG = "watchlist"
    private const val WATCHLIST_OPEN_REQUEST = 1020
    /** More finds than this in one check are summed up in one notification. */
    private const val WATCHLIST_MAX_SEPARATE = 3
    private const val WATCHLIST_HIDDEN_ID = -1
    private const val FEED_GONE_BASE = 20000
    private const val STOPPED_ID = 1005
    private const val STORAGE_ID = 1006
    private const val PAUSED_ID = 1007
    private const val CANCEL_ASK_TIMEOUT_MS = 30_000L

    // Built once: ongoing() runs on every progress update.
    @Volatile private var pauseIntent: PendingIntent? = null
    @Volatile private var cancelAskIntent: PendingIntent? = null

    /** Set by Cancel on the ongoing notification; [observe] turns the notification into the question while it is set. */
    val cancelAsk = MutableStateFlow<CancelAsk?>(null)

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { description = context.getString(R.string.notif_channel_desc) }
        )
    }

    /**
     * Ongoing progress notification. Filename as title; body is percent +
     * speed, "Waiting for network", or "Preparing" before the first file.
     */
    fun ongoing(context: Context, progress: DownloadProgress?, filename: String?, ask: CancelAsk? = null, cancellable: Boolean = true): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent(context))
            .setContentTitle(filename ?: "DebForge")
        if (ask == null) {
            builder
                .addAction(0, context.getString(R.string.notif_act_pause), pauseIntent ?: actionIntent(context, DownloadActionReceiver.ACTION_PAUSE, 10).also { pauseIntent = it })
            // Cancel asks about running files; with none it would do nothing.
            if (cancellable) builder.addAction(0, context.getString(R.string.notif_act_cancel), cancelAskIntent ?: actionIntent(context, DownloadActionReceiver.ACTION_CANCEL_ASK, 11).also { cancelAskIntent = it })
        } else {
            // Yes carries only the ids captured when Cancel was tapped.
            builder
                .setContentTitle(
                    if (ask.names.size == 1) context.getString(R.string.notif_cancel_title_one, ask.names.first())
                    else context.resources.getQuantityString(R.plurals.notif_cancel_title_many, ask.names.size, ask.names.size)
                )
                .addAction(0, context.getString(R.string.notif_act_yes), actionIntent(context, DownloadActionReceiver.ACTION_CANCEL_YES, 12, ask.ids))
                .addAction(0, context.getString(R.string.notif_act_keep), actionIntent(context, DownloadActionReceiver.ACTION_KEEP, 13))
        }

        var percent: Int? = null
        when {
            progress == null -> builder
                .setContentText(context.getString(R.string.notif_preparing))
                .setProgress(0, 0, true)
            progress.finishing -> builder
                .setContentText(context.getString(R.string.dl_finishing))
                .setProgress(0, 0, true)
            progress.waitingReasonRes != null -> builder
                .setContentText(
                    context.getString(R.string.notif_waiting_resume, context.getString(progress.waitingReasonRes))
                )
                .setProgress(0, 0, true)
            // Some file's size isn't known yet: no percent can be right.
            progress.totalBytes <= 0 -> builder
                .setContentText(formatSpeed(progress.bytesPerSecond))
                .setProgress(0, 0, true)
            else -> {
                val pct = (progress.fraction * 100).toInt()
                percent = pct
                builder
                    .setContentText("$pct%  •  ${formatSpeed(progress.bytesPerSecond)}")
                    .setProgress(100, pct, false)
            }
        }
        if (ask != null) builder.setContentText(context.getString(R.string.notif_cancel_body))
        val n = builder.build()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return n
        // Never let a missing or changed API on some 16.x build take the download down: fall back to the plain one.
        return try { liveUpdate(context, n, percent) } catch (_: Throwable) { n }
    }

    /**
     * Android 16 Live Update: the same notification, promoted, with the system
     * progress style and the percent as the short chip text. Needs
     * POST_PROMOTED_NOTIFICATIONS (manifest); if the system declines to promote
     * it, it stays an ordinary ongoing notification. Built from the compat
     * result because the pinned androidx.core predates these APIs.
     */
    @RequiresApi(Build.VERSION_CODES.BAKLAVA)
    private fun liveUpdate(context: Context, n: Notification, percent: Int?): Notification {
        val style = Notification.ProgressStyle()
        if (percent == null) style.setProgressIndeterminate(true) else style.setProgress(percent)
        // ProgressStyle and setShortCriticalText are API 36.0; setRequestPromotedOngoing is 36.1.
        val b = Notification.Builder.recoverBuilder(context, n)
            .setStyle(style)
            .setShortCriticalText(percent?.let { "$it%" })
        if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) b.setRequestPromotedOngoing(true)
        return b.build()
    }

    /** Everything was paused from the notification: a dismissible one with Resume (opens the app, the only place downloads may restart). */
    fun notifyPausedByUser(context: Context, pausedIds: List<String>) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_paused_title))
            .setContentText(context.getString(R.string.notif_paused_all_body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .addAction(0, context.getString(R.string.notif_act_resume), resumeIdsIntent(context, pausedIds))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(PAUSED_ID, n) }
    }

    fun cancelPausedByUser(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(PAUSED_ID) }
    }

    /** Resume restarts only the rows this Pause paused; the ids ride in the PendingIntent, so they survive process death. */
    private fun resumeIdsIntent(context: Context, ids: List<String>): PendingIntent =
        PendingIntent.getActivity(
            context,
            14,
            AppActions.intent(context, AppActions.RESUME_IDS).putExtra(AppActions.EXTRA_IDS, ids.toTypedArray()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /** Broadcast to our own non-exported receiver; the request code keeps one PendingIntent per button. */
    private fun actionIntent(context: Context, action: String, requestCode: Int, ids: List<String>? = null): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, DownloadActionReceiver::class.java).setAction(action)
                .apply { if (ids != null) putExtra(DownloadActionReceiver.EXTRA_IDS, ids.toTypedArray()) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /**
     * Shown when Android stops the foreground-service host at its daily time
     * limit. Tapping opens the app, which resumes the queue (the limit resets
     * once the app is in the foreground).
     */
    fun notifyTimeLimitReached(context: Context) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_paused_title))
            .setContentText(context.getString(R.string.notif_paused_body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .addAction(0, context.getString(R.string.notif_act_retry), openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(INFO_ID, n) }
    }

    /**
     * Android stopped the downloads and nothing could restart them from the
     * background. One notification, updated in place; cancelled when the queue
     * runs again. Tapping opens the app, which resumes the queue.
     */
    fun notifyStoppedBySystem(context: Context) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_stopped_title))
            .setContentText(context.getString(R.string.notif_stopped_body))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .addAction(0, context.getString(R.string.notif_act_retry), openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(STOPPED_ID, n) }
    }

    fun cancelStoppedBySystem(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(STOPPED_ID) }
    }

    /** The queue gave up waiting for YouTube. Same id as "stopped by the system": opening the app restarts both. */
    fun notifyYouTubeGaveUp(context: Context) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_youtube_blocked))
            .setContentText(context.getString(R.string.notif_stopped_body))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(STOPPED_ID, n) }
    }

    /** The storage limit is holding the queue. One notification, updated in place. */
    fun notifyStorageLimit(context: Context) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_storage_title))
            .setContentText(context.getString(R.string.notif_storage_text))
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .addAction(0, context.getString(R.string.notif_act_free_space), AppActions.pending(context, AppActions.FREE_SPACE))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(STORAGE_ID, n) }
    }

    fun cancelStorageLimit(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(STORAGE_ID) }
    }

    /** Schedule window opened but Android didn't let us start in the background. */
    fun notifyScheduledWaiting(context: Context) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_sched_title))
            .setContentText(context.getString(R.string.notif_sched_body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(INFO_ID, n) }
    }

    /** "Your torrent is ready" after a background check queued its files. */
    fun notifyReady(context: Context, names: List<String>) {
        ensureChannel(context)
        val title = if (names.size == 1) {
            context.getString(R.string.notif_ready_one, names.first())
        } else {
            context.resources.getQuantityString(R.plurals.notif_ready_many, names.size, names.size)
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_ready_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(names.joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(READY_ID, n) }
    }

    /** A cloud download finished on the service (notify-only watch). The tap carries the job; routing is up to the UI. */
    fun notifyCloudReady(context: Context, name: String, provider: ProviderId, jobRef: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(context)
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_PROVIDER, provider.name)
            .putExtra(EXTRA_JOB_REF, jobRef)
        val id = "${provider.name}/$jobRef".hashCode()
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.cloud_ready_title, name))
            .setContentText(context.getString(R.string.cloud_ready_body))
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching { nm.notify(id, n) }
    }

    /** New episodes of followed shows were queued in the background. */
    fun notifyFollowed(context: Context, labels: List<String>) {
        ensureChannel(context)
        val title = if (labels.size == 1) {
            context.getString(R.string.notif_follow_one, labels.first())
        } else {
            context.resources.getQuantityString(R.plurals.notif_follow_many, labels.size, labels.size)
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_follow_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(labels.joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(FOLLOW_ID, n) }
    }

    /** A followed podcast feed keeps failing for good (gone or not a feed any more). */
    fun notifyFeedGone(context: Context, title: String) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_feed_gone, title))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(FEED_GONE_BASE + (title.hashCode() and 0xFFFF), n) }
    }

    /** New uploads from followed channels were found in the background. */
    fun notifyNewUploads(context: Context, labels: List<String>) {
        ensureChannel(context)
        val title = if (labels.size == 1) {
            context.getString(R.string.notif_sub_one, labels.first())
        } else {
            context.resources.getQuantityString(R.plurals.notif_sub_many, labels.size, labels.size)
        }
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_sub_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(labels.take(8).joinToString("\n")))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(SUBSCRIPTION_ID, n) }
    }

    /** YouTube is blocking requests; automatic downloads of channels and playlists pause for a few hours. */
    fun notifyYouTubeBlocked(context: Context) {
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setContentTitle(context.getString(R.string.notif_youtube_blocked))
            .setContentText(context.getString(R.string.notif_youtube_blocked_body))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(BLOCKED_ID, n) }
    }

    /** Releases found for watchlist titles: one notification each, or a summary when there are many. */
    fun notifyWatchlist(context: Context, all: List<WatchlistNotice>) {
        val (hidden, notices) = all.partition { it.hidden }
        if (hidden.isNotEmpty()) notifyWatchlistHidden(context, hidden.size)
        if (notices.size <= WATCHLIST_MAX_SEPARATE) {
            notices.forEach { notifyWatchlistTitle(context, it) }
            return
        }
        val title = context.resources.getQuantityString(R.plurals.watchlist_bg_found_many, notices.size, notices.size)
        val names = notices.joinToString("\n") { it.name }
        postWatchlist(
            context, 0,
            watchlistBuilder(context)
                .setContentTitle(title)
                .setContentText(notices.joinToString { it.name })
                .setStyle(NotificationCompat.BigTextStyle().bigText(names))
        )
    }

    /** One found title; also replaces its notification after the Add button. */
    fun notifyWatchlistTitle(context: Context, notice: WatchlistNotice) {
        if (notice.hidden) {
            // Locked since it was posted: the old one names it.
            cancelWatchlistTitle(context, notice.rowId)
            notifyWatchlistHidden(context, 1)
            return
        }
        val state = when {
            notice.addedTo != null -> context.getString(R.string.watchlist_bg_added_to, notice.addedTo)
            notice.cachedOn != null -> context.getString(R.string.watchlist_bg_cached_on, notice.cachedOn)
            notice.cached -> context.getString(R.string.watchlist_bg_cached)
            else -> null
        }
        val size = notice.size?.takeIf { it > 0 }?.let { android.text.format.Formatter.formatShortFileSize(context, it) }
        val details = listOfNotNull(notice.resolution, size, state).joinToString(" · ")
        val text = listOfNotNull(details.ifEmpty { null }, notice.error).joinToString("\n")
        val builder = watchlistBuilder(context)
            .setContentTitle(context.getString(R.string.watchlist_bg_found, notice.name))
            .setContentText(notice.error ?: details)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        if (notice.addedTo == null && notice.canAdd) {
            val add = Intent(context, WatchlistActionReceiver::class.java)
                .setAction(WatchlistActionReceiver.ACTION_ADD)
                // Extras don't tell PendingIntents apart; the data does.
                .setData(android.net.Uri.parse("debforge://watchlist/${notice.rowId}"))
                .putExtra(WatchlistActionReceiver.EXTRA_ROW_ID, notice.rowId)
            builder.addAction(
                0, context.getString(R.string.watchlist_bg_add),
                PendingIntent.getBroadcast(context, 0, add, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        }
        postWatchlist(context, notice.rowId.toInt(), builder)
    }

    /** Finds of locked profiles: how many, never which. */
    private fun notifyWatchlistHidden(context: Context, count: Int) = postWatchlist(
        context, WATCHLIST_HIDDEN_ID,
        watchlistBuilder(context).setContentTitle(context.resources.getQuantityString(R.plurals.watchlist_bg_found_many, count, count))
    )

    fun cancelWatchlistTitle(context: Context, rowId: Long) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(WATCHLIST_TAG, rowId.toInt()) }
    }

    private fun watchlistBuilder(context: Context): NotificationCompat.Builder {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(WATCHLIST_CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(WATCHLIST_CHANNEL_ID, context.getString(R.string.watchlist_bg_channel), NotificationManager.IMPORTANCE_DEFAULT)
                    .apply { description = context.getString(R.string.watchlist_bg_channel_desc) }
            )
        }
        val open = PendingIntent.getActivity(
            context, WATCHLIST_OPEN_REQUEST, WatchlistLinks.openIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(context, WATCHLIST_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_download)
            .setAutoCancel(true)
            // Replacing a title's notification (after Add) stays quiet.
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
    }

    private fun postWatchlist(context: Context, id: Int, builder: NotificationCompat.Builder) {
        runCatching { context.getSystemService(NotificationManager::class.java).notify(WATCHLIST_TAG, id, builder.build()) }
    }

    /**
     * Keeps [ONGOING_ID] in sync with the runner's active file + live progress
     * until [scope] is cancelled.
     */
    fun observe(
        context: Context,
        scope: CoroutineScope,
        runner: DownloadQueueRunner,
        tracker: DownloadProgressTracker
    ): Job = scope.launch {
        val nm = context.getSystemService(NotificationManager::class.java)
        // A host is running again: the "stopped" / "time limit" / "ready to start" notices are done.
        runCatching { nm.cancel(STOPPED_ID); nm.cancel(INFO_ID) }
        var lastIds = emptySet<String>()
        var lastAt = 0L
        var lastAsk: CancelAsk? = null
        cancelAsk.value = null
        // The question lapses by itself after a while.
        launch { cancelAsk.collectLatest { if (it != null) { delay(CANCEL_ASK_TIMEOUT_MS); cancelAsk.compareAndSet(it, null) } } }
        try {
            combine(runner.active, tracker.progress, cancelAsk, runner.waitingOnYouTube) { active, map, ask, waiting ->
                if (active.isEmpty() && waiting) null else Triple(active, map, ask)
            }
                .collect { shown ->
                    if (shown == null) {
                        lastIds = emptySet() // the next file posts at once
                        val wait = DownloadProgress("", 0, 0, 0, DownloadState.DOWNLOADING, R.string.notif_youtube_blocked)
                        runCatching { nm.notify(ONGOING_ID, ongoing(context, wait, null, cancellable = false)) }
                        return@collect
                    }
                    val (active, map, askRaw) = shown
                    // The question is about specific downloads: once they are gone it must not apply to the next one.
                    val ids = active.mapTo(mutableSetOf()) { it.id }
                    val held = effectiveAsk(askRaw, ids)
                    if (askRaw != null && held == null) cancelAsk.compareAndSet(askRaw, null)
                    // A file's name can change on its first run: ask with the current one.
                    val ask = held?.let { a -> a.copy(names = a.ids.mapIndexed { i, id -> active.firstOrNull { it.id == id }?.filename ?: a.names.getOrElse(i) { id } }) }
                    if (active.isEmpty()) return@collect
                    val files = active.mapNotNull { map[it.id] }
                    val p = combined(files, missing = files.size < active.size)
                    val askChanged = ask != lastAsk
                    if (askChanged || p == null || p.state == DownloadState.DOWNLOADING) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (!askChanged && !shouldPost(if (ids == lastIds) lastAt else null, now, p)) return@collect
                        lastIds = ids
                        lastAt = now
                        lastAsk = ask
                        // notify() can throw SecurityException if the user revoked
                        // notifications mid-run; the download must not die for it.
                        runCatching { nm.notify(ONGOING_ID, ongoing(context, p, title(context, active), ask)) }
                    }
                }
        } finally {
            cancelAsk.value = null
        }
    }

    /** The file's name when one is downloading, "3 downloading" for several, null when none. */
    internal fun title(context: Context, active: List<DownloadQueueRunner.ActiveFile>): String? =
        if (active.size <= 1) active.firstOrNull()?.filename
        else context.resources.getQuantityString(R.plurals.widget_n_downloading, active.size, active.size)

    /** Several files' progress as one; "Finishing" or a waiting reason only when all of them say so. */
    internal fun combined(files: List<DownloadProgress>, missing: Boolean = false): DownloadProgress? {
        // The total is unknown (0) while any active file's is, including one with no progress yet ([missing]).
        val unknown = missing || files.any { it.totalBytes <= 0 }
        if (files.size <= 1) return files.firstOrNull()?.let { if (unknown) it.copy(totalBytes = 0) else it }
        val live = files.filter { it.state == DownloadState.DOWNLOADING }
        if (live.isEmpty()) return files.first()
        val sized = files.filter { it.totalBytes > 0 }
        return DownloadProgress(
            id = files.first().id,
            bytesDownloaded = sized.sumOf { it.bytesDownloaded },
            totalBytes = if (unknown) 0 else sized.sumOf { it.totalBytes },
            bytesPerSecond = live.sumOf { it.bytesPerSecond },
            state = DownloadState.DOWNLOADING,
            waitingReasonRes = files.first().waitingReasonRes.takeIf { files.all { it.waitingForNetwork } },
            finishing = files.all { it.finishing }
        )
    }

    /** The asked-about downloads, as long as one of them is still downloading. */
    internal fun effectiveAsk(ask: CancelAsk?, activeIds: Set<String>): CancelAsk? =
        ask?.takeIf { it.ids.any(activeIds::contains) }

    /** Progress ticks are throttled to ~1/s; the first update, the end, and state changes always go through. */
    internal fun shouldPost(lastAtMs: Long?, nowMs: Long, p: DownloadProgress?): Boolean =
        lastAtMs == null || p == null || p.finishing || p.waitingReasonRes != null ||
            p.fraction >= 1f || nowMs - lastAtMs >= 1000L

    internal fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun formatSpeed(bps: Long): String = when {
        bps <= 0 -> "—"
        bps < 1024 -> "$bps B/s"
        bps < 1024 * 1024 -> "${bps / 1024} KB/s"
        else -> String.format("%.1f MB/s", bps / (1024.0 * 1024.0))
    }
}
