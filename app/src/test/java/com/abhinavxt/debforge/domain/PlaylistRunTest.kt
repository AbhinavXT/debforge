package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subscriptions.AutoDownload
import com.abhinavxt.debforge.data.subscriptions.FeedItemEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.data.youtube.YouTubeException
import com.abhinavxt.debforge.download.follow.namingFor
import com.abhinavxt.debforge.download.youtube.EnqueueResult
import com.abhinavxt.debforge.download.youtube.PlaylistNaming
import com.abhinavxt.debforge.download.youtube.PlaylistVideoStatus
import com.abhinavxt.debforge.download.youtube.playlistStatusMap
import com.abhinavxt.debforge.ui.youtube.playlistPrefix
import com.abhinavxt.debforge.ui.youtube.youTubeDownloadItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class Store : FeedStore {
    val items = mutableMapOf<Long, MutableMap<String, FeedItemEntity>>()
    val subs = mutableMapOf<Long, SubscriptionEntity>()
    val checked = mutableMapOf<Long, Long>()
    override suspend fun itemKeys(subId: Long) = items[subId].orEmpty().keys.toSet()
    override suspend fun upsertItems(items: List<FeedItemEntity>) {
        items.forEach { this.items.getOrPut(it.subId) { mutableMapOf() }.putIfAbsent(it.itemKey, it) }
    }
    override suspend fun pendingItems(subId: Long) = items[subId].orEmpty().values.filter {
        val s = subs[subId]
        it.isNew && !it.queued && it.publishedAt > 0 && (s == null || (s.autoDownload != AutoDownload.OFF && it.publishedAt > s.since))
    }
    override suspend fun markQueued(subId: Long, itemKey: String) {
        val m = items[subId]!!; m[itemKey] = m[itemKey]!!.copy(queued = true)
    }
    override suspend fun markChecked(sub: SubscriptionEntity, checkedAt: Long) { checked[sub.id] = checkedAt }
    override suspend fun trim(subId: Long, keep: Int) {}
}

class PlaylistRunTest {
    private fun pl(id: Long = 1, auto: AutoDownload = AutoDownload.AUDIO, last: Long = 100, interval: Int = 0, paused: Boolean = false) = SubscriptionEntity(
        id = id, kind = SubscriptionKind.YT_PLAYLIST, url = "https://www.youtube.com/playlist?list=PL$id", title = "PL$id",
        autoDownload = auto, since = 1000, lastChecked = last, intervalHours = interval, paused = paused,
    )

    private fun ch(id: Long) = SubscriptionEntity(
        id = id, kind = SubscriptionKind.YT_CHANNEL, url = "https://www.youtube.com/channel/UC$id", title = "Chan$id",
        autoDownload = AutoDownload.AUDIO, since = 1000,
    )

    /** Entries in the given order; index = position (1-based). */
    private fun list(vararg ids: String) = ids.mapIndexed { i, id -> FeedEntry(id, "T$id", "u$id", null, index = i + 1) }

    private class Env(val store: Store = Store()) {
        val enqueued = mutableListOf<String>()
        fun run(feeds: Map<Long, List<FeedEntry>>, subs: List<SubscriptionEntity>, now: Long = 50_000_000, force: Boolean = false,
                result: (FeedItemEntity) -> EnqueueResult = { EnqueueResult.QUEUED },
                fetchThrows: Throwable? = null, enqueueThrows: Throwable? = null, errors: MutableMap<Long, Throwable?> = mutableMapOf()) = runBlocking {
            subs.forEach { store.subs[it.id] = it }
            SubscriptionRun(
                store, { if (fetchThrows != null && it.kind == SubscriptionKind.YT_PLAYLIST) throw fetchThrows; feeds[it.id].orEmpty() },
                { _, i -> enqueueThrows?.let { t -> throw t }; enqueued += i.itemKey; result(i) },
                now = { now }, onOutcome = { s, e -> errors[s.id] = e }, ignoreInterval = force,
            ).run(subs)
        }
    }

    @Test fun firstWalkOfARowWithoutItemsDownloadsNothing() {
        val env = Env()
        env.run(mapOf(1L to list("a", "b", "c")), listOf(pl(last = 5)))
        assertTrue(env.enqueued.isEmpty())
        assertEquals(3, env.store.items[1]!!.size)
        assertTrue(env.store.items[1]!!.values.all { it.queued && !it.isNew })
    }

    @Test fun newVideoIsDownloadedAndKnownOnesAreNot() {
        val env = Env()
        env.run(mapOf(1L to list("a", "b")), listOf(pl()))
        val r = env.run(mapOf(1L to list("a", "b", "c")), listOf(pl()))
        assertEquals(listOf("c"), env.enqueued)
        assertEquals(1, r.queued)
        assertEquals(50_000_000L, env.store.items[1]!!["c"]!!.publishedAt)
    }

    @Test fun reorderCreatesNothing() {
        val env = Env()
        env.run(mapOf(1L to list("a", "b", "c")), listOf(pl()))
        val r = env.run(mapOf(1L to list("c", "a", "b")), listOf(pl()))
        assertTrue(env.enqueued.isEmpty())
        assertTrue(r.newLabels.isEmpty())
    }

    @Test fun pendingOrderFollowsPlaylistPositionAndCapsAtTen() {
        val env = Env()
        env.run(mapOf(1L to list("x")), listOf(pl()))
        val ids = (1..15).map { "v$it" }
        // new videos listed in reverse position order of their ids; positions come from the list order
        env.run(mapOf(1L to list("x", *ids.reversed().toTypedArray())), listOf(pl()))
        assertEquals(ids.reversed().take(10), env.enqueued)
        // the remaining five come next check
        env.enqueued.clear()
        env.run(mapOf(1L to list("x", *ids.reversed().toTypedArray())), listOf(pl()))
        assertEquals(ids.reversed().drop(10), env.enqueued)
    }

    @Test fun channelCapStaysThree() {
        val env = Env()
        val s = ch(2)
        env.run(mapOf(2L to emptyList()), listOf(s))
        env.run(mapOf(2L to (1..6).map { FeedEntry("v$it", "T", "u", 2000L + it) }), listOf(s))
        assertEquals(3, env.enqueued.size)
    }

    @Test fun pausedAndIntervalSkip() {
        val env = Env()
        env.run(mapOf(1L to list("a")), listOf(pl()))
        env.run(mapOf(1L to list("a", "b")), listOf(pl(paused = true)))
        assertTrue(env.enqueued.isEmpty())
        // checked 1h ago, interval 6h: skipped
        val recent = 50_000_000L - 3_600_000L
        env.run(mapOf(1L to list("a", "b")), listOf(pl(last = recent, interval = 6)))
        assertTrue(env.enqueued.isEmpty())
        // check now ignores the interval
        env.run(mapOf(1L to list("a", "b")), listOf(pl(last = recent, interval = 6)), force = true)
        assertEquals(listOf("b"), env.enqueued)
    }

    @Test fun intervalElapsedRuns() {
        val env = Env()
        env.run(mapOf(1L to list("a")), listOf(pl()))
        env.run(mapOf(1L to list("a", "b")), listOf(pl(last = 50_000_000L - 7 * 3_600_000L, interval = 6)))
        assertEquals(listOf("b"), env.enqueued)
    }

    @Test fun blockedStopsRunAndReportsIt() {
        val env = Env()
        val errors = mutableMapOf<Long, Throwable?>()
        val r = env.run(mapOf(2L to emptyList()), listOf(pl(1), pl(2), pl(3)), fetchThrows = YouTubeException.Blocked(), errors = errors)
        assertTrue(r.blocked)
        assertTrue(errors.values.any { it is YouTubeException.Blocked })
        assertTrue(env.store.checked.isEmpty())
    }

    @Test fun blockedDuringEnqueueStopsAndLeavesItemPending() {
        val env = Env()
        env.run(mapOf(1L to list("a")), listOf(pl()), now = 40_000_000)
        val r = env.run(mapOf(1L to list("a", "b", "c")), listOf(pl()), enqueueThrows = YouTubeException.Blocked())
        assertTrue(r.blocked)
        assertTrue(!env.store.items[1]!!["b"]!!.queued)
        assertEquals(40_000_000L, env.store.checked[1])
    }

    @Test fun successReportsNoError() {
        val env = Env()
        val errors = mutableMapOf<Long, Throwable?>(1L to RuntimeException())
        env.run(mapOf(1L to list("a")), listOf(pl()), errors = errors)
        assertNull(errors[1L])
    }

    @Test fun alreadyDownloadedIsMarkedHandledNotCounted() {
        val env = Env()
        env.run(mapOf(1L to list("a")), listOf(pl()))
        val r = env.run(mapOf(1L to list("a", "b")), listOf(pl()), result = { EnqueueResult.ALREADY_QUEUED })
        assertEquals(0, r.queued)
        assertTrue(env.store.items[1]!!["b"]!!.queued)
    }

    @Test fun downloadedInAnyQualityIsRecognised() {
        val rows = listOf(com.abhinavxt.debforge.data.local.YouTubeRefState(YouTubeLinks.sourceRef("abc", 137, 140), DownloadState.COMPLETED))
        assertEquals(PlaylistVideoStatus.DONE, playlistStatusMap(rows)["abc"])
    }

    @Test fun liveVideoIsRetriedFor48hThenHandled() {
        val env = Env()
        env.run(mapOf(1L to list("a")), listOf(pl()))
        val first = 50_000_000L
        env.run(mapOf(1L to list("a", "live")), listOf(pl()), now = first, result = { EnqueueResult.NO_FORMAT })
        assertTrue(!env.store.items[1]!!["live"]!!.queued)
        env.run(mapOf(1L to list("a", "live")), listOf(pl()), now = first + 47 * 3_600_000L, result = { EnqueueResult.NO_FORMAT })
        assertTrue(!env.store.items[1]!!["live"]!!.queued)
        env.run(mapOf(1L to list("a", "live")), listOf(pl()), now = first + 49 * 3_600_000L, result = { EnqueueResult.NO_FORMAT })
        assertTrue(env.store.items[1]!!["live"]!!.queued)
    }

    @Test fun pendingVideoRemovedFromPlaylistIsDroppedNotDownloaded() {
        val env = Env()
        env.run(mapOf(1L to list("a")), listOf(pl()))
        env.run(mapOf(1L to list("a", "b")), listOf(pl()), result = { EnqueueResult.FAILED })
        env.enqueued.clear()
        env.run(mapOf(1L to list("a")), listOf(pl()))
        assertTrue(env.enqueued.isEmpty())
        assertTrue(env.store.items[1]!!["b"]!!.queued)
    }

    @Test fun channelNamingHasFolderButNoPrefixOrTrack() {
        val naming = namingFor(ch(2).copy(folder = true), null, 3)!!
        assertEquals("Chan2", naming.folder)
        assertNull(naming.index)
        val i = youTubeDownloadItem("vid", "Song", null, null, 140, "m4a", 0, 10, null,
            subfolder = naming.folder, album = naming.album, trackNo = naming.index, namePrefix = naming.index?.let { playlistPrefix(it, naming.width) }.orEmpty())
        assertEquals("Song.m4a", i.filename)
        assertNull(i.trackNo)
        assertEquals("Chan2", i.subfolder)
    }

    @Test fun folderOffMeansNoNaming() {
        assertNull(namingFor(ch(2), null, 3))
        assertNull(namingFor(pl(), 4, 3))
    }

    @Test fun playlistNamingNumbersWithWidth() {
        val n = namingFor(pl().copy(folder = true), 7, 3)!!
        assertEquals(PlaylistNaming("PL1", 7, 3, "PL1"), n)
    }
}
