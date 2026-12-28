package com.abhinavxt.debforge.ui.video

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.player.LazySource
import com.abhinavxt.debforge.player.QueuedEpisode
import com.abhinavxt.debforge.player.session.SwitchedVideo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayingVideoTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() = scope.cancel()

    private fun video(id: String) = YouTubeVideo(
        id, "title $id", "channel $id", 10, null, emptyList(), description = "about $id",
        related = listOf(YouTubeSearchResult("https://youtu.be/r$id", "related $id", null, 1, null)),
    )

    private class Page {
        var details = WatchDetails()
        val show: (YouTubeVideo?, Boolean) -> Unit = { v, loading -> details = WatchDetails(video = v, loading = loading) }
    }

    @Test fun afterASwitchThePageShowsThePlayingVideo() {
        val page = Page()
        val loader = WatchDetailsLoader(scope) { error("already known") }
        val first = video("a")
        loader.load("a", knownVideo("a", first, null), page.show)
        // The playlist went on: the opened video stays "a", the engine plays "b".
        val switched = SwitchedVideo("b", video("b"))
        loader.load("b", knownVideo("b", first, switched), page.show)
        assertEquals("title b", page.details.video?.title)
        assertEquals("about b", page.details.video?.description)
        assertEquals(listOf("related b"), page.details.related.map { it.title })
        // Previous, back to the opened one.
        loader.load("a", knownVideo("a", first, SwitchedVideo("a", null)), page.show)
        assertEquals("title a", page.details.video?.title)
    }

    @Test fun aDownloadInTheQueueClearsTheYouTubeDetails() {
        val page = Page()
        val loader = WatchDetailsLoader(scope) { error("not a stream") }
        loader.load("a", video("a"), page.show)
        loader.load(null, knownVideo(null, video("a"), SwitchedVideo("b", null)), page.show)
        assertNull(page.details.video)
    }

    @Test fun aLookupLeftBehindBySwitchingNeverShows() {
        val page = Page()
        val slow = CompletableDeferred<YouTubeVideo?>()
        val found = mutableListOf<String>()
        val loader = WatchDetailsLoader(scope) { slow.await() }
        loader.load("a", null, page.show) { found += it.id }
        assertEquals(true, page.details.loading)
        loader.load("b", video("b"), page.show)
        slow.complete(video("a"))
        assertEquals("b", page.details.video?.id)
        assertEquals(emptyList<String>(), found)
    }

    @Test fun anUnknownVideoIsLookedUp() {
        val page = Page()
        val found = mutableListOf<String>()
        WatchDetailsLoader(scope) { video(it) }.load("a", null, page.show) { found += it.id }
        assertEquals("a", page.details.video?.id)
        assertEquals(listOf("a"), found)
    }

    private fun item(id: String) = DownloadItem(id, ProviderId.DIRECT, "$id.mkv", "ref:$id", null, "", 0, 1, null)

    private fun queued(id: String, lazy: LazySource? = null, art: String? = null) =
        QueuedEpisode(item(id), "title $id", null, emptyList(), lazy, art)

    @Test fun upcomingRowsCarryThePictures() {
        assertEquals(
            listOf(EpisodeRow("a", "title a", "https://i/a.jpg"), EpisodeRow("b", "title b", null)),
            upcomingRows(listOf(queued("a", art = "https://i/a.jpg"), queued("b"))),
        )
    }

    @Test fun queueItemsKnowEpisodesButNotPlaylistStandIns() {
        val items = QueueItems()
        items.note(item("e1"), listOf(queued("e2"), queued("d", LazySource.Local("d"))))
        // e2 is playing now and has left the upcoming list.
        items.note(item("e1"), emptyList())
        assertEquals("e2", items["e2"]?.id)
        assertNull(items["d"])
        assertNull(items[null])
    }

    @Test fun aVideoInThePlaylistTwiceGetsTwoRowIds() {
        assertEquals(listOf("a", "a#2"), upcomingRows(listOf(queued("a"), queued("a"))).map { it.itemId })
    }

    @Test fun queueItemsKnowTheEpisodesBehindTheOpenedOne() {
        val items = QueueItems()
        // Opened episode 5: 4 is behind it and never upcoming, yet Previous goes there.
        items.note(item("e5"), listOf(queued("e4"), queued("e6")))
        assertEquals("e4", items["e4"]?.id)
    }

    @Test fun aPlaylistListsItsRestForStreamsAndDownloads() {
        val rows = listOf(EpisodeRow("x", "X"))
        val related = WatchDetails(video = video("a"))
        for (kind in listOf(VideoKind.YOUTUBE, VideoKind.DOWNLOAD)) {
            assertEquals(WatchListKind.PLAYLIST, listKindFor(VideoUiState(kind, "t", episodes = rows, playlist = true), related))
        }
        // At the last item only the related videos are left; single videos and episodes are as before.
        assertEquals(WatchListKind.RELATED, listKindFor(VideoUiState(VideoKind.YOUTUBE, "t", playlist = true), related))
        assertEquals(WatchListKind.RELATED, listKindFor(VideoUiState(VideoKind.YOUTUBE, "t"), related))
        assertEquals(WatchListKind.EPISODES, listKindFor(VideoUiState(VideoKind.DOWNLOAD, "t", episodes = rows), WatchDetails()))
    }
}
