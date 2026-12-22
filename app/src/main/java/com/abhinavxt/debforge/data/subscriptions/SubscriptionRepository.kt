package com.abhinavxt.debforge.data.subscriptions

import android.content.Context
import com.abhinavxt.debforge.data.follow.FollowStore
import com.abhinavxt.debforge.data.podcast.PodcastFeeds
import com.abhinavxt.debforge.data.podcast.PodcastFetchException
import com.abhinavxt.debforge.data.podcast.PodcastFetchResult
import com.abhinavxt.debforge.data.podcast.PodcastFetcher
import com.abhinavxt.debforge.data.youtube.PlaylistWalk
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.ChannelFilter
import com.abhinavxt.debforge.domain.FeedPlanner
import com.abhinavxt.debforge.domain.ImportedChannel
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.OpmlFeed
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.isMixListId
import com.abhinavxt.debforge.domain.YouTubeChannelLinks
import com.abhinavxt.debforge.download.follow.FollowJobService
import com.abhinavxt.debforge.download.follow.SubscriptionChecker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** Following and unfollowing YouTube channels and podcast feeds. */
@Singleton
class SubscriptionRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: SubscriptionDao,
    private val resolver: YouTubeResolver,
    private val followStore: FollowStore,
    private val checker: SubscriptionChecker,
    private val podcastFetcher: PodcastFetcher,
) {
    sealed class FollowResult {
        class Followed(val sub: SubscriptionEntity) : FollowResult()
        class AlreadyFollowing(val sub: SubscriptionEntity) : FollowResult()
    }

    val subscriptions: Flow<List<SubscriptionEntity>> get() = dao.observeAll()
    val channels: Flow<List<ChannelWithUpload>> get() = dao.observeChannels()
    suspend fun setPinned(id: Long, pinned: Boolean) = dao.setPinned(id, pinned)
    fun newItems(limit: Int = 30): Flow<List<NewFeedItem>> = dao.observeNew(limit)
    val unseenCount: Flow<Int> get() = dao.observeUnseenCount()

    suspend fun isFollowing(channelUrl: String): Boolean {
        val url = YouTubeChannelLinks.canonicalUrl(channelUrl) ?: return false
        return dao.getByUrl(url) != null
    }

    /**
     * Follows the channel at [channelInput] (a channel link, @handle, /c/ or /user/ link, or a bare UC… id),
     * stored under its canonical url so the same channel is never followed twice. Records the existing uploads as
     * already seen, so only later uploads are new or auto-downloaded. Throws if the channel or its feed cannot be read.
     */
    suspend fun follow(channelInput: String, autoDownload: AutoDownload = AutoDownload.OFF, now: Long = System.currentTimeMillis()): FollowResult {
        // Skip the network when a plain channel link already names a followed channel.
        YouTubeChannelLinks.canonicalUrl(channelInput)?.let { url -> dao.getByUrl(url)?.let { return FollowResult.AlreadyFollowing(it) } }
        val target = YouTubeChannelLinks.resolvable(channelInput)
            ?: throw IllegalArgumentException("Not a YouTube channel link")
        val ref = resolver.channelRef(target)
        dao.getByUrl(ref.url)?.let { return FollowResult.AlreadyFollowing(it) }
        val entries = resolver.channelFeed(ref.url)
        // Under the checker's short database lock (never held across its network calls) so a running check never sees the subscription without its initial items.
        val sub = checker.exclusive {
            val id = dao.insert(
                SubscriptionEntity(
                    kind = SubscriptionKind.YT_CHANNEL, url = ref.url, title = ref.title, artworkUrl = ref.artworkUrl,
                    autoDownload = autoDownload, since = now, lastChecked = now,
                )
            )
            if (id < 0) return@exclusive null
            val created = checkNotNull(dao.get(id))
            dao.upsertItems(FeedPlanner.plan(created, emptySet(), entries, now, initial = true).items)
            created
        } ?: return FollowResult.AlreadyFollowing(checkNotNull(dao.getByUrl(ref.url)))
        syncJob()
        return FollowResult.Followed(sub)
    }

    /**
     * Follows [channels] (from an export file) in one database transaction with no network. [SubscriptionEntity.since]
     * is [now], so uploads from before the import never count as new; the next check fills in their feeds.
     * Returns (added, already followed).
     */
    suspend fun importChannels(channels: List<ImportedChannel>, now: Long = System.currentTimeMillis()): Pair<Int, Int> {
        val added = checker.exclusive { dao.insertAll(importEntities(channels, now)) }.count { it >= 0 }
        syncJob()
        return added to channels.size - added
    }

    /** Follows podcast [feeds] from an OPML file in one transaction with no network; `since` is [now] so old episodes never count as new. Returns (added, already followed). */
    suspend fun importPodcasts(feeds: List<OpmlFeed>, now: Long = System.currentTimeMillis()): Pair<Int, Int> {
        val rows = feeds.map { SubscriptionEntity(kind = SubscriptionKind.PODCAST, url = it.url, title = it.title, since = now) }
        val added = checker.exclusive { dao.insertAll(rows) }.count { it >= 0 }
        syncJob()
        return added to feeds.size - added
    }

    /** Runs a subscription check now. */
    suspend fun checkNow() = checker.check(fromBackground = false)

    /** The canonical url of the channel at [channelInput] (any channel link form): read from the link, or looked up for @handle, /c/ and /user/ links. Null when it cannot be resolved. */
    suspend fun canonicalChannelUrl(channelInput: String): String? {
        YouTubeChannelLinks.canonicalUrl(channelInput)?.let { return it }
        val target = YouTubeChannelLinks.resolvable(channelInput) ?: return null
        return try {
            resolver.channelRef(target).url
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** The followed channel stored under the canonical [url], if any. */
    suspend fun followedChannel(url: String): SubscriptionEntity? = dao.getByUrl(url)

    suspend fun markSeen(subId: Long, itemKey: String) = dao.markSeen(subId, itemKey)

    suspend fun setPlayed(subId: Long, itemKey: String, played: Boolean) =
        if (played) dao.markPlayed(subId, itemKey) else dao.markUnplayed(subId, itemKey)

    suspend fun markAllSeen() = dao.markEverythingSeen()

    /** The episodes (or videos) of one subscription, newest first. */
    fun itemsOf(subId: Long): Flow<List<FeedItemEntity>> = dao.observeItems(subId)

    /** New-item counts per subscription id. */
    val unseenBySub: Flow<Map<Long, Int>> get() = dao.observeUnseenBySub().map { l -> l.associate { it.subId to it.count } }

    suspend fun markAllSeen(subId: Long) = dao.markAllSeen(subId)

    suspend fun subscription(id: Long): SubscriptionEntity? = dao.get(id)

    /**
     * Follows the podcast feed at [feedUrl] (normalised by [PodcastFeeds.normalizeUrl]); the episodes already in the
     * feed are recorded as seen, so only later ones are new or auto-downloaded. Throws [PodcastFetchException]
     * (with a user message) when the feed cannot be read.
     */
    suspend fun followPodcast(feedUrl: String, autoDownload: AutoDownload = AutoDownload.OFF, now: Long = System.currentTimeMillis()): FollowResult {
        val url = PodcastFeeds.normalizeUrl(feedUrl) ?: throw PodcastFetchException(PodcastFetchException.Kind.NOT_A_FEED)
        dao.getByUrl(url)?.let { return FollowResult.AlreadyFollowing(it) }
        val fetched = podcastFetcher.fetch(url) as? PodcastFetchResult.Fresh
            ?: throw PodcastFetchException(PodcastFetchException.Kind.NOT_A_FEED)
        val feed = fetched.feed
        val sub = checker.exclusive {
            val id = dao.insert(
                SubscriptionEntity(
                    kind = SubscriptionKind.PODCAST, url = url, title = feed.title.ifBlank { url.substringAfter("://").substringBefore('/') },
                    artworkUrl = feed.imageUrl, autoDownload = autoDownload, since = now,
                    etag = fetched.etag, lastModified = fetched.lastModified, lastChecked = now,
                )
            )
            if (id < 0) return@exclusive null
            val created = checkNotNull(dao.get(id))
            dao.upsertItems(FeedPlanner.plan(created, emptySet(), PodcastFeeds.entries(feed), now, initial = true).items)
            created
        } ?: return FollowResult.AlreadyFollowing(checkNotNull(dao.getByUrl(url)))
        syncJob()
        return FollowResult.Followed(sub)
    }

    suspend fun unfollow(id: Long) {
        dao.delete(id)
        syncJob()
    }

    /** Saves the channel's filters; unseen items they now reject are marked seen, so they leave the New row and the badges. */
    suspend fun setFilters(id: Long, hideShorts: Boolean, min: Int?, max: Int?, contains: String?) {
        dao.setFilters(id, hideShorts, min, max, contains?.trim()?.ifEmpty { null })
        val sub = dao.get(id) ?: return
        dao.items(id).filter { it.isNew && !ChannelFilter.allows(sub, it.title, it.mediaUrl, it.durationSec) }
            .forEach { dao.markSeen(id, it.itemKey) }
    }

    suspend fun setAutoDownload(id: Long, mode: AutoDownload) = dao.setAutoDownload(id, mode)

    private val playlistWalk by lazy { PlaylistWalk(resolver) }

    /** Canonical url of the playlist named by [urlOrListId] (a playlist/watch link or a bare list id), or null for none / a Mix (endless, not observable). */
    fun playlistKey(urlOrListId: String): String? {
        val text = urlOrListId.trim()
        val url = YouTubeLinks.playlistUrl(if (Regex("[A-Za-z0-9_-]+").matches(text)) "?list=$text" else text) ?: return null
        return url.takeUnless { isMixListId(it.substringAfter("list=")) }
    }

    /** The observed playlist stored under [urlOrListId], if any. */
    suspend fun observedPlaylist(urlOrListId: String): SubscriptionEntity? = playlistKey(urlOrListId)?.let { dao.getByUrl(it) }

    /**
     * Starts observing a playlist: walks it (up to [PlaylistWalk.MAX_IDS] videos) and records every current video
     * as handled, so only videos added later are auto-downloaded. When the playlist is already observed its settings
     * are replaced and nothing is walked. Throws when the playlist cannot be read (incl. YouTubeException.Blocked).
     */
    suspend fun observePlaylist(
        urlOrListId: String, title: String, settings: ObserveSettings, now: Long = System.currentTimeMillis()
    ): SubscriptionEntity {
        val url = playlistKey(urlOrListId) ?: throw IllegalArgumentException("Not an observable YouTube playlist")
        dao.getByUrl(url)?.let { existing ->
            applySettings(existing, settings, now)
            return checkNotNull(dao.get(existing.id))
        }
        val walked = playlistWalk.walk(url)
        val sub = checker.exclusive {
            val id = dao.insertWithItems(
                SubscriptionEntity(
                    kind = SubscriptionKind.YT_PLAYLIST, url = url, title = title.ifBlank { walked.title.ifBlank { url } },
                    autoDownload = settings.mode, since = now, lastChecked = now, folder = settings.folder,
                    quality = settings.quality?.name, intervalHours = settings.intervalHours,
                )
            ) { handledItems(it, walked, now) }
            if (id < 0) return@exclusive null
            checkNotNull(dao.get(id))
        } ?: return checkNotNull(dao.getByUrl(url)).also { applySettings(it, settings, now) }.let { checkNotNull(dao.get(it.id)) }
        syncJob()
        return sub
    }

    /**
     * Changes auto-download settings of a followed channel or observed playlist. Turning it on (from OFF) marks the
     * existing items handled and moves `since` to [now], so the backlog is never downloaded.
     */
    suspend fun setObserve(id: Long, settings: ObserveSettings, now: Long = System.currentTimeMillis()) {
        val sub = dao.get(id) ?: return
        applySettings(sub, settings, now)
    }

    private suspend fun applySettings(sub: SubscriptionEntity, s: ObserveSettings, now: Long) {
        checker.exclusive {
            if (sub.autoDownload == AutoDownload.OFF && s.mode != AutoDownload.OFF) {
                dao.markAllHandled(sub.id)
                dao.setSince(sub.id, now)
            }
            dao.setObserveSettings(sub.id, s.mode, s.quality?.name, s.folder, s.intervalHours)
        }
    }

    suspend fun pause(id: Long) = dao.setPaused(id, true)

    /**
     * Resumes a paused source. What came out while it was paused is not downloaded: a channel's existing items are
     * marked handled and `since` moves to [now]; a playlist is walked again and every video recorded as handled
     * (throws, staying paused, if that fails).
     */
    suspend fun resume(id: Long, now: Long = System.currentTimeMillis()) {
        val sub = dao.get(id) ?: return
        val walked = if (sub.kind == SubscriptionKind.YT_PLAYLIST) playlistWalk.walk(sub.url) else null
        checker.exclusive {
            val items = walked?.let { handledItems(id, it, now, skip = dao.itemKeys(id).toSet()) }.orEmpty()
            dao.resumeSource(id, items, now)
        }
    }

    /** Stops observing: a playlist row is deleted (its items with it); a channel keeps being followed with auto-download OFF. */
    suspend fun removeObserve(id: Long) {
        val sub = dao.get(id) ?: return
        if (sub.kind == SubscriptionKind.YT_PLAYLIST) {
            dao.delete(id)
            syncJob()
        } else {
            // Back to a plain follow: no auto-download, and none of the per-source settings left behind.
            dao.setObserveSettings(id, AutoDownload.OFF, null, false, 0)
            dao.setPaused(id, false)
            dao.setLastError(id, null)
        }
    }

    suspend fun setIntervalHours(id: Long, hours: Int) = dao.setIntervalHours(id, hours)

    /** Schedules or cancels the periodic check for the current set of follows. */
    suspend fun syncJob() {
        FollowJobService.sync(context, followStore.all().isNotEmpty())
    }
}

/** Auto-download settings of a followed channel or observed playlist. [quality] null = the app default; [intervalHours] 0 = every job run. */
data class ObserveSettings(
    val mode: AutoDownload,
    val quality: DefaultQuality? = null,
    val folder: Boolean = false,
    val intervalHours: Int = 0,
)

/** Items for every video of [walked] (not in [skip]) recorded as already handled: not new, never queued by auto-download. */
internal fun handledItems(subId: Long, walked: PlaylistWalk.Result, now: Long, skip: Set<String> = emptySet()): List<FeedItemEntity> =
    walked.videos.mapNotNull { v ->
        val id = YouTubeLinks.videoId(v.result.url) ?: return@mapNotNull null
        if (id in skip) return@mapNotNull null
        FeedItemEntity(
            subId, id, v.result.title, YouTubeLinks.watchUrl(id, null), now, v.result.durationSec.takeIf { it > 0 },
            v.result.thumbnailUrl, isNew = false, queued = true,
        )
    }.distinctBy { it.itemKey }

/** The subscriptions an import creates: canonical url (as [SubscriptionRepository.follow] stores), the file's title, no artwork yet, nothing old counts as new. */
internal fun importEntities(channels: List<ImportedChannel>, now: Long): List<SubscriptionEntity> =
    channels.distinctBy { it.id }.map {
        SubscriptionEntity(kind = SubscriptionKind.YT_CHANNEL, url = YouTubeChannelLinks.canonical(it.id), title = it.title, since = now)
    }
