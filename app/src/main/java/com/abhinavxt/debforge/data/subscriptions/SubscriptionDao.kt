package com.abhinavxt.debforge.data.subscriptions

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY title COLLATE NOCASE")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    /** Least recently checked first, so a check cut short (job time limit, Doze) leaves the freshest ones, not the alphabet tail, unchecked. */
    @Query("SELECT * FROM subscriptions ORDER BY lastChecked ASC")
    suspend fun all(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id")
    suspend fun get(id: Long): SubscriptionEntity?

    @Query("SELECT * FROM subscriptions WHERE url = :url")
    suspend fun getByUrl(url: String): SubscriptionEntity?

    /** Returns -1 if the url is already followed. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(sub: SubscriptionEntity): Long

    /** One transaction; -1 marks a url that is already followed. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(subs: List<SubscriptionEntity>): List<Long>

    @Update
    suspend fun update(sub: SubscriptionEntity)

    @Query("UPDATE subscriptions SET autoDownload = :mode WHERE id = :id")
    suspend fun setAutoDownload(id: Long, mode: AutoDownload)

    @Query("UPDATE subscriptions SET hideShorts = :hideShorts, minMinutes = :min, maxMinutes = :max, titleContains = :contains WHERE id = :id")
    suspend fun setFilters(id: Long, hideShorts: Boolean, min: Int?, max: Int?, contains: String?)

    /** Inserts [sub] and its [items] (built from the new id) in one transaction, so a kill never leaves the row without them. -1 when the url exists. */
    @Transaction
    suspend fun insertWithItems(sub: SubscriptionEntity, items: (Long) -> List<FeedItemEntity>): Long {
        val id = insert(sub)
        if (id >= 0) upsertItems(items(id))
        return id
    }

    /** Resume in one transaction: [items] recorded, everything handled, `since` moved, error cleared, unpaused. */
    @Transaction
    suspend fun resumeSource(id: Long, items: List<FeedItemEntity>, now: Long) {
        upsertItems(items)
        markAllHandled(id)
        setSince(id, now)
        setLastError(id, null)
        setPaused(id, false)
    }

    /** Auto-download has handled every item of the source (backlog never downloads). */
    @Query("UPDATE feed_items SET queued = 1 WHERE subId = :subId AND queued = 0")
    suspend fun markAllHandled(subId: Long)

    @Query("UPDATE subscriptions SET autoDownload = :mode, quality = :quality, folder = :folder, intervalHours = :intervalHours WHERE id = :id")
    suspend fun setObserveSettings(id: Long, mode: AutoDownload, quality: String?, folder: Boolean, intervalHours: Int)

    @Query("UPDATE subscriptions SET paused = :paused WHERE id = :id")
    suspend fun setPaused(id: Long, paused: Boolean)

    @Query("UPDATE subscriptions SET intervalHours = :hours WHERE id = :id")
    suspend fun setIntervalHours(id: Long, hours: Int)

    /** Null clears the error. */
    @Query("UPDATE subscriptions SET lastError = :error WHERE id = :id")
    suspend fun setLastError(id: Long, error: String?)

    @Query("UPDATE subscriptions SET since = :since WHERE id = :id")
    suspend fun setSince(id: Long, since: Long)

    @Query("UPDATE subscriptions SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query(
        "SELECT s.*, (SELECT MAX(publishedAt) FROM feed_items WHERE subId = s.id) AS latestUpload " +
            "FROM subscriptions s WHERE s.kind = :kind"
    )
    fun observeChannels(kind: SubscriptionKind = SubscriptionKind.YT_CHANNEL): Flow<List<ChannelWithUpload>>

    @Query("UPDATE subscriptions SET etag = :etag, lastModified = :lastModified, lastChecked = :checkedAt WHERE id = :id")
    suspend fun markChecked(id: Long, etag: String?, lastModified: String?, checkedAt: Long)

    /** Feed items go with it (ON DELETE CASCADE). */
    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun delete(id: Long)

    // --- feed items ---

    @Query("SELECT * FROM feed_items WHERE subId = :subId ORDER BY publishedAt DESC")
    fun observeItems(subId: Long): Flow<List<FeedItemEntity>>

    @Query("SELECT * FROM feed_items WHERE subId = :subId")
    suspend fun items(subId: Long): List<FeedItemEntity>

    /** The episode a streamed podcast track plays (its uri is the enclosure url). */
    @Query("SELECT * FROM feed_items WHERE mediaUrl = :url LIMIT 1")
    suspend fun itemByMediaUrl(url: String): FeedItemEntity?

    /**
     * Items auto-download still has to handle: new, not yet [FeedItemEntity.queued] (handled), dated after the
     * subscription's `since`, and only while the subscription's auto-download is on. Newest first.
     */
    @Query(
        "SELECT f.* FROM feed_items f INNER JOIN subscriptions s ON s.id = f.subId " +
            "WHERE f.subId = :subId AND f.isNew = 1 AND f.queued = 0 AND f.publishedAt > 0 AND f.publishedAt > s.since " +
            "AND s.autoDownload != 'OFF' ORDER BY f.publishedAt DESC"
    )
    suspend fun pendingItems(subId: Long): List<FeedItemEntity>

    @Query("SELECT itemKey FROM feed_items WHERE subId = :subId")
    suspend fun itemKeys(subId: Long): List<String>

    @Query(
        "SELECT f.subId AS subId, f.itemKey AS itemKey, f.title AS title, f.mediaUrl AS mediaUrl, " +
            "f.publishedAt AS publishedAt, f.durationSec AS durationSec, f.thumbUrl AS thumbUrl, " +
            "s.title AS subTitle, s.kind AS kind " +
            "FROM feed_items f INNER JOIN subscriptions s ON s.id = f.subId " +
            "WHERE f.isNew = 1 AND s.kind = :kind ORDER BY f.publishedAt DESC LIMIT :limit"
    )
    fun observeNew(limit: Int = 30, kind: SubscriptionKind = SubscriptionKind.YT_CHANNEL): Flow<List<NewFeedItem>>

    /** Observed playlists never count: their items are not "new uploads" to browse. */
    @Query("SELECT COUNT(*) FROM feed_items WHERE isNew = 1 AND subId NOT IN (SELECT id FROM subscriptions WHERE kind = 'YT_PLAYLIST')")
    fun observeUnseenCount(): Flow<Int>

    /** New-item count per subscription (only subscriptions with some). */
    @Query("SELECT subId AS subId, COUNT(*) AS count FROM feed_items WHERE isNew = 1 AND subId NOT IN (SELECT id FROM subscriptions WHERE kind = 'YT_PLAYLIST') GROUP BY subId")
    fun observeUnseenBySub(): Flow<List<UnseenCount>>

    @Query("SELECT COUNT(*) FROM feed_items WHERE subId = :subId AND isNew = 1")
    fun observeUnseenCount(subId: Long): Flow<Int>

    /** Insert new items; existing ones (same subId + itemKey) keep their isNew / queued flags. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItems(items: List<FeedItemEntity>)

    /** Refresh an existing item's metadata; isNew / queued are left alone, and a publishedAt of 0 (unknown) keeps the stored date. */
    @Query(
        "UPDATE feed_items SET title = :title, mediaUrl = :mediaUrl, thumbUrl = :thumbUrl, " +
            "durationSec = :durationSec, publishedAt = CASE WHEN :publishedAt > 0 THEN :publishedAt ELSE publishedAt END " +
            "WHERE subId = :subId AND itemKey = :itemKey"
    )
    suspend fun updateItemMetadata(
        subId: Long, itemKey: String, title: String, mediaUrl: String?, thumbUrl: String?, durationSec: Long?, publishedAt: Long
    )

    /** Inserts new items and refreshes metadata of existing ones, keeping their isNew / queued flags. */
    @Transaction
    suspend fun upsertItems(items: List<FeedItemEntity>) {
        insertItems(items)
        items.forEach { updateItemMetadata(it.subId, it.itemKey, it.title, it.mediaUrl, it.thumbUrl, it.durationSec, it.publishedAt) }
    }

    /** Keys of items stored without a date. */
    @Query("SELECT itemKey FROM feed_items WHERE subId = :subId AND publishedAt = 0")
    suspend fun undatedKeys(subId: Long): List<String>

    @Query("UPDATE feed_items SET isNew = 1 WHERE subId = :subId AND itemKey = :itemKey")
    suspend fun markNew(subId: Long, itemKey: String)

    @Query("UPDATE subscriptions SET title = :title WHERE id = :id")
    suspend fun setTitle(id: Long, title: String)

    @Query("UPDATE feed_items SET isNew = 0 WHERE subId = :subId AND itemKey = :itemKey")
    suspend fun markSeen(subId: Long, itemKey: String)

    @Query("UPDATE feed_items SET isNew = 0 WHERE subId = :subId")
    suspend fun markAllSeen(subId: Long)

    @Query("UPDATE feed_items SET isNew = 0 WHERE subId IN (SELECT id FROM subscriptions WHERE kind = :kind)")
    suspend fun markEverythingSeen(kind: SubscriptionKind = SubscriptionKind.YT_CHANNEL)

    @Query("UPDATE feed_items SET queued = 1 WHERE subId = :subId AND itemKey = :itemKey")
    suspend fun markQueued(subId: Long, itemKey: String)

    /** Marking played also clears isNew. */
    @Query("UPDATE feed_items SET played = 1, isNew = 0 WHERE subId = :subId AND itemKey = :itemKey")
    suspend fun markPlayed(subId: Long, itemKey: String)

    @Query("UPDATE feed_items SET played = 0 WHERE subId = :subId AND itemKey = :itemKey")
    suspend fun markUnplayed(subId: Long, itemKey: String)

    /** Unplayed podcast episodes with a stream url, to match a finished track against. */
    @Query(
        "SELECT f.* FROM feed_items f INNER JOIN subscriptions s ON s.id = f.subId " +
            "WHERE s.kind = 'PODCAST' AND f.played = 0 AND f.mediaUrl IS NOT NULL"
    )
    suspend fun unplayedPodcastItems(): List<FeedItemEntity>

    /** Stream url and feed url of every podcast episode, to find the show a playing track belongs to. */
    @Query(
        "SELECT f.mediaUrl AS mediaUrl, s.url AS feedUrl FROM feed_items f INNER JOIN subscriptions s ON s.id = f.subId " +
            "WHERE s.kind = 'PODCAST' AND f.mediaUrl IS NOT NULL"
    )
    suspend fun podcastEpisodeFeeds(): List<EpisodeFeed>

    /**
     * Keep the newest [keep] items of a subscription so podcasts with hundreds of episodes stay small.
     * Items still marked new or queued are never deleted. Observed playlists keep every item (it is how new ones are told apart).
     */
    @Query(
        "DELETE FROM feed_items WHERE subId = :subId AND isNew = 0 AND queued = 0 " +
            "AND subId NOT IN (SELECT id FROM subscriptions WHERE kind = 'YT_PLAYLIST') AND itemKey NOT IN " +
            "(SELECT itemKey FROM feed_items WHERE subId = :subId ORDER BY publishedAt DESC LIMIT :keep)"
    )
    suspend fun trimItems(subId: Long, keep: Int)

    @Query("UPDATE subscriptions SET artworkUrl = :url WHERE id = :id")
    suspend fun setArtwork(id: Long, url: String)
}

data class UnseenCount(val subId: Long, val count: Int)

/** An episode's stream url and the url of the feed it is in. */
data class EpisodeFeed(val mediaUrl: String, val feedUrl: String)
