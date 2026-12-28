package com.abhinavxt.debforge.player

import android.net.Uri
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.ui.browse.PlayRequest
import com.abhinavxt.debforge.ui.browse.YtStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class VideoPlaylistTest {
    private fun local(id: String) = PlayRequest(
        Uri.parse("file:///$id.mp4"), id,
        item = DownloadItem(id, ProviderId.DIRECT, "$id.mp4", "", "file:///$id.mp4", "", 0, 1, null)
    )
    private fun stream(videoId: String) = YouTubeOpen(
        PlayRequest(Uri.parse("https://v/$videoId"), videoId, youtube = YtStream("yt:$videoId", videoId, "https://a/$videoId", 720)),
        YouTubeVideo(videoId, videoId, "ch", 60, null, emptyList())
    )
    private fun yt(id: String) = QueueSource.YouTube(id, "t$id", "ch", 60)
    private fun ytIdOf(s: LazySource) = (s as LazySource.YouTube).videoId

    // --- order ---

    @Test fun inOrderStartsAtTheItemWithEarlierOnesBehind() {
        val o = queueOrder(5, 2, shuffle = false, random = Random(1))
        assertEquals(listOf(2, 3, 4), o.ahead)
        assertEquals(listOf(1, 0), o.behind)
    }

    @Test fun shuffleStartsWithTheChosenItemAndShufflesTheRest() {
        repeat(20) { seed ->
            val o = queueOrder(10, 4, shuffle = true, random = Random(seed))
            assertEquals(4, o.ahead.first())
            assertEquals((0 until 10).toSet(), o.ahead.toSet())
            assertEquals(10, o.ahead.size)
            assertTrue(o.behind.isEmpty())
        }
        // Not just the list in order.
        assertTrue((0 until 20).any { queueOrder(10, 0, true, Random(it)).ahead != (0 until 10).toList() })
    }

    @Test fun shuffleWithoutAStartPicksARandomFirst() {
        val firsts = (0 until 30).map { queueOrder(6, -1, shuffle = true, random = Random(it)).ahead.first() }.toSet()
        assertTrue(firsts.size > 1)
        assertEquals(listOf(0, 1, 2), queueOrder(3, -1, shuffle = false, random = Random(0)).ahead)
        assertTrue(queueOrder(0, 0, shuffle = true, random = Random(0)).ahead.isEmpty())
    }

    // --- building the queue ---

    @Test fun buildsAPlaylistQueueKeyedByTheStream() = runBlocking {
        val items = listOf(yt("a"), yt("b"), QueueSource.Local("d1", "Movie"), yt("c"))
        val built = buildPlaylist(items, 1, shuffle = false, random = Random(0)) { s ->
            if (s is LazySource.YouTube) ResolvedItem(stream(s.videoId).request, stream(s.videoId).video) else null
        }!!
        assertEquals("ytstream:b", built.key)
        assertEquals("b", built.started.video?.id)
        assertEquals(0, built.started.skipped)
        assertTrue(built.queue.playlist)
        assertEquals("ytstream:b", built.queue.current?.item?.id)
        assertEquals(listOf("d1", "ytstream:c"), built.queue.next.map { it.item.id })
        assertEquals(listOf("ytstream:a"), built.queue.previous.map { it.item.id })
        assertEquals(LazySource.Local("d1"), built.queue.next[0].lazy)
        assertEquals("https://i.ytimg.com/vi/c/hqdefault.jpg", built.queue.next[1].artworkUrl)
        assertEquals("tc", built.queue.next[1].title)
    }

    @Test fun aYouTubeItemFoundDownloadedIsKeyedByTheDownload() = runBlocking {
        val built = buildPlaylist(listOf(yt("a"), yt("b")), 0, shuffle = false, random = Random(0)) { ResolvedItem(local("dl-" + ytIdOf(it)), null) }!!
        assertEquals("dl-a", built.key)
        assertNull(built.started.video)
        assertEquals(listOf("ytstream:b"), built.queue.next.map { it.item.id })
    }

    @Test fun unavailableStartItemsAreSkippedAndLeftOut() = runBlocking {
        val items = listOf(yt("a"), yt("b"), yt("c"), yt("d"))
        val built = buildPlaylist(items, 0, shuffle = false, random = Random(0)) { s ->
            if (ytIdOf(s) in setOf("a", "b")) null else ResolvedItem(stream(ytIdOf(s)).request, null)
        }!!
        assertEquals(2, built.started.skipped)
        assertEquals("ytstream:c", built.queue.current?.item?.id)
        assertEquals(listOf("ytstream:d"), built.queue.next.map { it.item.id })
    }

    @Test fun nothingPlayableWithinThreeSkipsGivesNull() = runBlocking {
        val tried = mutableListOf<String>()
        val built = buildPlaylist((1..6).map { yt("v$it") }, 0, shuffle = false, random = Random(0)) { s ->
            tried += ytIdOf(s); null
        }
        assertNull(built)
        assertEquals(listOf("v1", "v2", "v3", "v4"), tried)
        assertNull(buildPlaylist(emptyList(), 0, false, Random(0)) { null })
    }

    @Test fun shuffledQueueHasEveryItemOnceAndNothingBehind() = runBlocking {
        val items = (0 until 8).map { yt("v$it") }
        val built = buildPlaylist(items, 3, shuffle = true, random = Random(7)) { ResolvedItem(stream(ytIdOf(it)).request, null) }!!
        assertEquals("ytstream:v3", built.queue.current?.item?.id)
        assertEquals(items.map { "ytstream:${it.videoId}" }.toSet() - "ytstream:v3", built.queue.next.map { it.item.id }.toSet())
        assertEquals(7, built.queue.next.size)
        assertTrue(built.queue.previous.isEmpty())
    }

    // --- resolving one item ---

    @Test fun youTubeItemPrefersALocalDownload() = runBlocking {
        var streamed = false
        val r = resolveLazy(LazySource.YouTube("vid"), local = { fail(); null }, localVideo = { local("dl1") }, stream = { streamed = true; stream(it) })!!
        assertEquals("dl1", r.request.item?.id)
        assertNull(r.video)
        assertTrue(!streamed)
    }

    @Test fun youTubeItemStreamsWithoutADownload() = runBlocking {
        val r = resolveLazy(LazySource.YouTube("vid"), local = { null }, localVideo = { null }, stream = { stream(it) })!!
        assertEquals("vid", r.request.youtube?.videoId)
        assertEquals("vid", r.video?.id)
        assertNull(resolveLazy(LazySource.YouTube("vid"), local = { null }, localVideo = { null }, stream = { null }))
    }

    @Test fun localItemPlaysTheDownload() = runBlocking {
        val r = resolveLazy(LazySource.Local("d9"), local = { local(it) }, localVideo = { fail(); null }, stream = { fail(); null })!!
        assertEquals("d9", r.request.item?.id)
        assertNull(resolveLazy(LazySource.Local("gone"), local = { null }, localVideo = { null }, stream = { null }))
    }

    @Test fun queueKeyMatchesWhatThePlayerLooksUp() {
        assertEquals("d1", queueKey(local("d1")))
        assertEquals("ytstream:x", queueKey(stream("x").request))
    }

    @Test fun cancellationIsNotASkip() = runBlocking {
        try {
            firstPlayable(listOf(1, 2), 3) { throw CancellationException("stop") }
            fail()
        } catch (e: CancellationException) {
            // went on up
        }
        Unit
    }
}
