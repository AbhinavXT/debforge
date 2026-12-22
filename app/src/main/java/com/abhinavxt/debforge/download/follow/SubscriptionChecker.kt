package com.abhinavxt.debforge.download.follow

import android.content.Context
import android.util.Log
import com.abhinavxt.debforge.data.podcast.PodcastFeeds
import com.abhinavxt.debforge.data.podcast.PodcastFetchException
import com.abhinavxt.debforge.data.podcast.PodcastFetchResult
import com.abhinavxt.debforge.data.podcast.PodcastFetcher
import com.abhinavxt.debforge.data.subscriptions.AutoDownload
import com.abhinavxt.debforge.data.subscriptions.FeedItemEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionDao
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.data.youtube.YouTubeException
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.FeedStore
import com.abhinavxt.debforge.domain.SubscriptionRun
import com.abhinavxt.debforge.download.DownloadNotifications
import com.abhinavxt.debforge.download.podcast.PodcastEnqueuer
import com.abhinavxt.debforge.data.youtube.PlaylistWalk
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.download.youtube.EnqueueResult
import com.abhinavxt.debforge.download.youtube.PlaylistNaming
import com.abhinavxt.debforge.ui.youtube.playlistFolderName
import com.abhinavxt.debforge.ui.youtube.playlistNumberWidth
import com.abhinavxt.debforge.download.youtube.EnqueueMode
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.data.subscriptions.CheckNowResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Background check of followed YouTube channels and podcasts (run by [FollowJobService]): records new
 * uploads as feed items and queues up to [com.abhinavxt.debforge.domain.FeedPlanner.AUTO_CAP] per channel
 * for download when the subscription's auto-download is on. Rules live in [SubscriptionRun].
 */
@Singleton
class SubscriptionChecker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: SubscriptionDao,
    private val resolver: YouTubeResolver,
    private val enqueuer: YouTubeEnqueuer,
    private val podcastFetcher: PodcastFetcher,
    private val podcastEnqueuer: PodcastEnqueuer,
) {
    /** Serialises whole checks, so two never enqueue the same item. Held across network calls. */
    private val checkLock = Mutex()

    /** Guards the short database sections only; [SubscriptionRepository.follow] takes it too, never for a network call. */
    private val dbLock = Mutex()

    /** Returns how many new uploads were found. */
    suspend fun check(fromBackground: Boolean): Int = checkLock.withLock {
        runChecks(exclusive { dao.all() }, fromBackground, ignoreInterval = false)
    }

    /**
     * Checks one source now ("Check now"): ignores its interval but not a pause or the 6 h back-off after YouTube
     * blocked us. Reports [CheckNowResult.Paused] / [CheckNowResult.Blocked] when skipped, else how many new items
     * were found (0 for an unknown id).
     */
    suspend fun checkOne(id: Long): CheckNowResult = checkLock.withLock {
        val sub = exclusive { dao.get(id) } ?: return@withLock CheckNowResult.Done(0)
        if (sub.paused) return@withLock CheckNowResult.Paused
        if (sub.kind != SubscriptionKind.PODCAST && isBackingOff()) return@withLock CheckNowResult.Blocked
        CheckNowResult.Done(runChecks(listOf(sub), fromBackground = false, ignoreInterval = true))
    }

    private fun isBackingOff(): Boolean =
        System.currentTimeMillis() < context.getSharedPreferences(BLOCK_PREFS, Context.MODE_PRIVATE).getLong(BLOCK_UNTIL, 0L)

    private suspend fun runChecks(all: List<SubscriptionEntity>, fromBackground: Boolean, ignoreInterval: Boolean): Int {
        if (all.isEmpty()) return 0
        val blockPrefs = context.getSharedPreferences(BLOCK_PREFS, Context.MODE_PRIVATE)
        val backingOff = isBackingOff()
        val subs = if (backingOff) all.filter { it.kind == SubscriptionKind.PODCAST } else all
        if (subs.isEmpty()) return 0
        val downloaded: Set<String> = if (subs.any { it.kind != SubscriptionKind.PODCAST }) enqueuer.downloadedVideoIds() else emptySet()
        // Playlist positions of the videos of this check, by subscription id and video id, and the number width per playlist.
        val positions = java.util.concurrent.ConcurrentHashMap<Pair<Long, String>, Int>()
        val widths = java.util.concurrent.ConcurrentHashMap<Long, Int>()
        // Validators of the feeds fetched in this check, stored with markChecked.
        val validators = java.util.concurrent.ConcurrentHashMap<Long, Pair<String?, String?>>()
        // Enclosure MIME types of the feeds fetched in this check, by subscription id and guid, for the file extension.
        val mimeTypes = java.util.concurrent.ConcurrentHashMap<Pair<Long, String>, String>()
        val run = SubscriptionRun(
            store = DaoFeedStore(dao, validators),
            fetch = { sub ->
                when (sub.kind) {
                    SubscriptionKind.YT_CHANNEL -> resolver.channelFeed(sub.url, needDurations = sub.minMinutes != null || sub.maxMinutes != null) { name ->
                        // An imported channel may only have its id as title; take the real name once the feed gives it.
                        if (name.isNotBlank() && (sub.title.isBlank() || sub.title == com.abhinavxt.debforge.domain.SubscriptionExport.channelId(sub.url))) exclusive { dao.setTitle(sub.id, name) }
                    }
                    SubscriptionKind.PODCAST -> fetchPodcast(sub, validators, mimeTypes)
                    SubscriptionKind.YT_PLAYLIST -> fetchPlaylist(sub, positions, widths)
                }
            },
            enqueue = { sub, item ->
                if (sub.kind == SubscriptionKind.PODCAST) podcastEnqueuer.enqueue(sub, item, mimeTypes[sub.id to item.itemKey])
                else if (item.itemKey in downloaded) EnqueueResult.ALREADY_QUEUED
                else enqueuer.enqueue(
                    YouTubeLinks.watchUrl(item.itemKey, item.mediaUrl), modeFor(sub), qualityFor(sub), foreground = false,
                    naming = namingFor(sub, positions[sub.id to item.itemKey], widths[sub.id] ?: 1),
                )
            },
            onError = { sub, e -> Log.w("SubscriptionCheck", "Check of ${sub.url} failed", e) },
            guard = { block -> exclusive { block() } },
            isPermanent = { it is YouTubeException.Unavailable || (it is PodcastFetchException && it.permanent) },
            onOutcome = { sub, e ->
                if (sub.kind != SubscriptionKind.PODCAST) {
                    val msg = e?.let { it.message ?: it.javaClass.simpleName }
                    if (msg != sub.lastError) exclusive { dao.setLastError(sub.id, msg) }
                }
            },
            ignoreInterval = ignoreInterval,
        )
        val result = run.run(subs)
        if (result.blocked) {
            blockPrefs.edit().putLong(BLOCK_UNTIL, System.currentTimeMillis() + BLOCK_BACKOFF_MS).apply()
            if (fromBackground && !isAppInForeground()) DownloadNotifications.notifyYouTubeBlocked(context)
        }
        if (fromBackground && result.newLabels.isNotEmpty() && !isAppInForeground()) DownloadNotifications.notifyNewUploads(context, result.newLabels)
        return result.newLabels.size
    }

    private suspend fun fetchPlaylist(
        sub: SubscriptionEntity,
        positions: MutableMap<Pair<Long, String>, Int>,
        widths: MutableMap<Long, Int>,
    ): List<com.abhinavxt.debforge.domain.FeedEntry> {
        val walked = PlaylistWalk(resolver).walk(sub.url)
        widths[sub.id] = playlistNumberWidth(walked.videos.size.toLong(), walked.videos.size)
        val entries = ArrayList<com.abhinavxt.debforge.domain.FeedEntry>()
        for (v in walked.videos) {
            val id = YouTubeLinks.videoId(v.result.url) ?: continue
            if (v.unavailable) continue
            positions[sub.id to id] = v.index
            entries += com.abhinavxt.debforge.domain.FeedEntry(
                id, v.result.title, YouTubeLinks.watchUrl(id, null), null, v.result.durationSec.takeIf { it > 0 }, v.result.thumbnailUrl, v.index,
            )
        }
        return entries
    }

    /**
     * Failures that can never fix themselves (404 / 410 / not a feed) are counted per subscription in a small
     * SharedPreferences file (no database change). After [GONE_AFTER] in a row the user is told once, and the feed is
     * then retried at most daily. A success clears the count. Null means skipped this time, not marked checked.
     */
    private suspend fun fetchPodcast(
        sub: SubscriptionEntity,
        validators: MutableMap<Long, Pair<String?, String?>>,
        mimeTypes: MutableMap<Pair<Long, String>, String>,
    ): List<com.abhinavxt.debforge.domain.FeedEntry>? {
        val prefs = context.getSharedPreferences(FAILURE_PREFS, Context.MODE_PRIVATE)
        val count = prefs.getInt("n${sub.id}", 0)
        val now = System.currentTimeMillis()
        if (count >= GONE_AFTER && now - prefs.getLong("t${sub.id}", 0L) < DAY_MS) return null
        try {
            val r = podcastFetcher.fetch(sub.url, sub.etag, sub.lastModified)
            if (count > 0) prefs.edit().remove("n${sub.id}").remove("t${sub.id}").apply()
            return when (r) {
                // Unchanged: nothing new, but earlier failed enqueues are still retried.
                PodcastFetchResult.NotModified -> emptyList()
                is PodcastFetchResult.Fresh -> {
                    validators[sub.id] = r.etag to r.lastModified
                    // Imported podcasts start without artwork and with the OPML (or host) title.
                    if (sub.artworkUrl.isNullOrBlank() && !r.feed.imageUrl.isNullOrBlank()) exclusive { dao.setArtwork(sub.id, r.feed.imageUrl) }
                    if (PodcastFeeds.shouldFillTitle(sub.url, sub.title, r.feed.title)) exclusive { dao.setTitle(sub.id, r.feed.title) }
                    r.feed.episodes.forEach { e -> e.enclosureType?.let { mimeTypes[sub.id to e.guid] = it } }
                    PodcastFeeds.entries(r.feed)
                }
            }
        } catch (e: PodcastFetchException) {
            if (e.permanent) {
                prefs.edit().putInt("n${sub.id}", count + 1).putLong("t${sub.id}", now).apply()
                if (count + 1 == GONE_AFTER) DownloadNotifications.notifyFeedGone(context, sub.title)
            }
            throw e
        }
    }

    private fun isAppInForeground(): Boolean {
        val info = android.app.ActivityManager.RunningAppProcessInfo()
        android.app.ActivityManager.getMyMemoryState(info)
        return info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** Run a short database [block] with the lock held, so a check never sees a half-written follow. No network inside. */
    suspend fun <T> exclusive(block: suspend () -> T): T = dbLock.withLock { block() }

    private companion object {
        const val FAILURE_PREFS = "podcast_feed_failures"
        const val BLOCK_PREFS = "youtube_block"
        const val BLOCK_UNTIL = "until"
        const val BLOCK_BACKOFF_MS = 6L * 60 * 60 * 1000
        const val GONE_AFTER = 3
        const val DAY_MS = 24L * 60 * 60 * 1000
    }

    private fun modeFor(sub: SubscriptionEntity) = if (sub.autoDownload == AutoDownload.VIDEO) EnqueueMode.VIDEO else EnqueueMode.AUDIO

    private fun qualityFor(sub: SubscriptionEntity) = sub.quality?.let { q -> DefaultQuality.entries.firstOrNull { it.name == q } }
}

/**
 * Where an auto-download goes. Folder off: nowhere special (null). Playlist: its folder, numbered by [index] with
 * [width] digits. Channel: a folder named after it, no number prefix and no track number.
 */
internal fun namingFor(sub: SubscriptionEntity, index: Int?, width: Int): PlaylistNaming? {
    if (!sub.folder) return null
    return when (sub.kind) {
        SubscriptionKind.YT_PLAYLIST -> PlaylistNaming(playlistFolderName(sub.title, ""), index, width, sub.title)
        SubscriptionKind.YT_CHANNEL -> PlaylistNaming(playlistFolderName(sub.title, "channel"), null, width, sub.title)
        SubscriptionKind.PODCAST -> null
    }
}

internal class DaoFeedStore(
    private val dao: SubscriptionDao,
    /** Fresh etag / last-modified by subscription id; a subscription without an entry keeps its stored ones. */
    private val validators: Map<Long, Pair<String?, String?>> = emptyMap(),
) : FeedStore {
    override suspend fun itemKeys(subId: Long) = dao.itemKeys(subId).toHashSet()
    override suspend fun upsertItems(items: List<FeedItemEntity>) = dao.upsertItems(items)
    override suspend fun pendingItems(subId: Long) = dao.pendingItems(subId)
    override suspend fun markQueued(subId: Long, itemKey: String) = dao.markQueued(subId, itemKey)
    override suspend fun markSeen(subId: Long, itemKey: String) = dao.markSeen(subId, itemKey)
    override suspend fun undatedKeys(subId: Long) = dao.undatedKeys(subId).toHashSet()
    override suspend fun markNew(subId: Long, itemKey: String) = dao.markNew(subId, itemKey)
    override suspend fun markChecked(sub: SubscriptionEntity, checkedAt: Long) = dao.markChecked(sub.id, validators[sub.id]?.first ?: sub.etag, validators[sub.id]?.second ?: sub.lastModified, checkedAt)
    override suspend fun trim(subId: Long, keep: Int) = dao.trimItems(subId, keep)
}
