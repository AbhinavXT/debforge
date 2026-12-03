package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subscriptions.AutoDownload
import com.abhinavxt.debforge.data.subscriptions.FeedItemEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.download.youtube.EnqueueResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One entry of a channel feed. [publishedAt] is null when the source gave no date. */
data class FeedEntry(
    val key: String,
    val title: String,
    val url: String?,
    val publishedAt: Long?,
    val durationSec: Long? = null,
    val thumbUrl: String? = null,
)

/** A channel's filters decide which items may count as new. Pure. */
object ChannelFilter {
    /** A video of at most this long is a Short (only when its duration is known). */
    const val SHORT_MAX_SEC = 60L

    /** True when the item passes [sub]'s filters. An unknown duration (null or 0) is never a Short and passes the length limits. */
    fun allows(sub: SubscriptionEntity, title: String, url: String?, durationSec: Long?): Boolean {
        val d = durationSec?.takeIf { it > 0 }
        if (sub.hideShorts && ((url?.contains("/shorts/") == true) || (d != null && d <= SHORT_MAX_SEC))) return false
        if (d != null) {
            if (sub.minMinutes != null && d < sub.minMinutes * 60L) return false
            if (sub.maxMinutes != null && d > sub.maxMinutes * 60L) return false
        }
        val word = sub.titleContains?.trim().orEmpty()
        return word.isEmpty() || title.contains(word, ignoreCase = true)
    }
}

/** Helpers for turning a channel feed into [FeedEntry]s. */
object ChannelFeed {
    /** A Short keeps its /shorts/ link (the filter's signal); everything else is a plain watch link. */
    fun entryUrl(rawUrl: String?, id: String): String =
        if (rawUrl?.contains("/shorts/") == true) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id"

    /** Fills in the missing durations of [entries] from [durations] by video id (the feed itself has none). */
    fun withDurations(entries: List<FeedEntry>, durations: Map<String, Long>): List<FeedEntry> =
        entries.map { if (it.durationSec == null) it.copy(durationSec = durations[it.key]) else it }
}

/** Decides which feed entries are new and which of them to download. Pure. */
object FeedPlanner {
    /** Auto-downloads per subscription per check; the rest stay in the New row. */
    const val AUTO_CAP = 3

    /** Stored as publishedAt when the source gave no date; never overwrites a real date. */
    const val UNKNOWN_DATE = 0L

    class Plan(val items: List<FeedItemEntity>, val toDownload: List<FeedItemEntity>)

    /**
     * An entry is new when its key is not in [known] and it was published after [SubscriptionEntity.since]
     * (an entry with no date is never new: it is stored with [UNKNOWN_DATE], because a feed that lost its dates
     * would otherwise flood the New row and auto-download the back catalogue). [initial] (the first fetch right
     * after following) records everything as not new. An item stored without a date ([undated]) that now has one can still become new. At most [cap] new entries, newest first, are chosen for download.
     */
    fun plan(sub: SubscriptionEntity, known: Set<String>, entries: List<FeedEntry>, now: Long, initial: Boolean = false, cap: Int = AUTO_CAP, undated: Set<String> = emptySet()): Plan {
        val items = entries.distinctBy { it.key }.map {
            val published = it.publishedAt ?: UNKNOWN_DATE
            FeedItemEntity(
                subId = sub.id, itemKey = it.key, title = it.title, mediaUrl = it.url, publishedAt = published,
                durationSec = it.durationSec, thumbUrl = it.thumbUrl,
                isNew = !initial && (it.key !in known || it.key in undated) && published != UNKNOWN_DATE && published > sub.since &&
                    ChannelFilter.allows(sub, it.title, it.url, it.durationSec), queued = false,
            )
        }
        val download = if (sub.autoDownload == AutoDownload.OFF) emptyList()
        else items.filter { it.isNew }.sortedByDescending { it.publishedAt }.take(cap)
        return Plan(items, download)
    }
}

/** What the storage side of a check needs. */
interface FeedStore {
    suspend fun itemKeys(subId: Long): Set<String>
    suspend fun upsertItems(items: List<FeedItemEntity>)
    /** Items still marked new that were never queued, e.g. because an earlier enqueue failed. */
    suspend fun pendingItems(subId: Long): List<FeedItemEntity>
    suspend fun markQueued(subId: Long, itemKey: String)
    /** Clears an item's new flag. */
    suspend fun markSeen(subId: Long, itemKey: String) {}
    /** Keys of items stored without a date. */
    suspend fun undatedKeys(subId: Long): Set<String> = emptySet()
    /** Sets an item's new flag (an upsert keeps the stored one). */
    suspend fun markNew(subId: Long, itemKey: String) {}
    suspend fun markChecked(sub: SubscriptionEntity, checkedAt: Long)
    suspend fun trim(subId: Long, keep: Int)
}

/**
 * Checks subscriptions one by one. Only the short database sections (read known keys, write items, mark checked)
 * go through [guard]; fetching and enqueueing, which use the network, run outside it. A failing subscription is reported to [onError] and skipped; it never
 * stops the others. [fetch] returns null for a kind that is not handled yet (podcasts), which is skipped
 * without marking it checked.
 */
class SubscriptionRun(
    private val store: FeedStore,
    private val fetch: suspend (SubscriptionEntity) -> List<FeedEntry>?,
    private val enqueue: suspend (SubscriptionEntity, FeedItemEntity) -> EnqueueResult,
    private val now: () -> Long = System::currentTimeMillis,
    private val onError: (SubscriptionEntity, Throwable) -> Unit = { _, _ -> },
    private val keep: Int = KEEP_ITEMS,
    /** Runs a short database section exclusively. */
    private val guard: suspend (suspend () -> Unit) -> Unit = { it() },
    /** True for an enqueue error that retrying can never fix (video unavailable, private, members-only...). */
    private val isPermanent: (Throwable) -> Boolean = { false },
) {
    class Result(val newLabels: List<String>, val queued: Int)

    suspend fun run(subs: List<SubscriptionEntity>): Result {
        val labels = java.util.Collections.synchronizedList(mutableListOf<String>())
        val queued = java.util.concurrent.atomic.AtomicInteger()
        val gate = Semaphore(PARALLEL)
        // Bounded parallelism so hundreds of subscriptions don't take hours one by one; each failure stays its own.
        coroutineScope { subs.map { sub -> async { gate.withPermit {
            try {
                val entries = fetch(sub) ?: return@withPermit
                val t = now()
                var toDownload = emptyList<FeedItemEntity>()
                guard {
                    val undated = store.undatedKeys(sub.id)
                    val plan = FeedPlanner.plan(sub, store.itemKeys(sub.id), entries, t, undated = undated)
                    store.upsertItems(plan.items)
                    plan.items.filter { it.isNew && it.itemKey in undated }.forEach { store.markNew(sub.id, it.itemKey) }
                    // Upsert keeps an old item's isNew; one the filters reject now (e.g. its duration just arrived) stops being new.
                    plan.items.filter { !ChannelFilter.allows(sub, it.title, it.mediaUrl, it.durationSec) }.forEach { store.markSeen(sub.id, it.itemKey) }
                    labels += plan.items.filter { it.isNew }.sortedByDescending { it.publishedAt }.map { "${sub.title} · ${it.title}" }
                    // Newly found items plus earlier ones whose enqueue failed, within the cap, newest first.
                    toDownload = if (sub.autoDownload == AutoDownload.OFF) emptyList()
                    else store.pendingItems(sub.id).filter { it.publishedAt > sub.since }
                        .sortedByDescending { it.publishedAt }.take(FeedPlanner.AUTO_CAP)
                }
                for (item in toDownload) {
                    val r = try {
                        enqueue(sub, item)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onError(sub, e)
                        if (isPermanent(e)) EnqueueResult.NO_FORMAT else EnqueueResult.FAILED
                    }
                    // NO_FORMAT / permanent errors are marked handled so they stop crowding out older pending items.
                    if (r != EnqueueResult.FAILED) {
                        store.markQueued(sub.id, item.itemKey)
                        if (r == EnqueueResult.QUEUED) queued.incrementAndGet()
                    }
                }
                guard {
                    store.markChecked(sub, t)
                    // Podcasts keep (almost) everything: a trimmed old episode that is still in the feed would come back as new.
                    store.trim(sub.id, if (sub.kind == SubscriptionKind.PODCAST) maxOf(keep, PODCAST_KEEP_ITEMS) else keep)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(sub, e)
            }
        } } }.awaitAll() }
        return Result(labels.toList(), queued.get())
    }

    companion object {
        const val KEEP_ITEMS = 100
        const val PARALLEL = 4
        const val PODCAST_KEEP_ITEMS = 5000
    }
}
