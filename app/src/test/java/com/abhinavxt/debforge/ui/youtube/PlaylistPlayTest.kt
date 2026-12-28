package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.download.youtube.PlaylistVideoStatus
import com.abhinavxt.debforge.player.MixedEntry
import com.abhinavxt.debforge.player.QueueSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PlaylistPlayTest {
    private fun id(i: Int) = "vid%08d".format(i)
    private fun url(i: Int) = "https://www.youtube.com/watch?v=${id(i)}"
    private fun v(i: Int, unavailable: Boolean = false) = PlaylistVideo(i, YouTubeSearchResult(url(i), "T$i", "C", 10, null), unavailable)
    private fun list(range: IntRange, ticked: Iterable<Int> = range, hasMore: Boolean = false, mix: Boolean = false, audio: Boolean = false) =
        YouTubeUi.Playlist(
            "L", range.map { v(it) }, ticked.map { url(it) }.toSet(), DefaultQuality.P720,
            listId = "PL1", hasMore = hasMore, isMix = mix, audioOnly = audio,
        )

    private var page: YouTubeUi.Playlist? = null
    private var loads = 0
    private var onLoad: (YouTubeUi.Playlist) -> YouTubeUi.Playlist? = { it }
    private var video: List<QueueSource>? = null
    private var start = 99
    private var shuffled = false
    private var audio: List<MixedEntry>? = null
    private var onStart: () -> Unit = {}

    private fun play(p: YouTubeUi.Playlist, shuffle: Boolean = false): PlaylistPlayResult {
        page = p
        val player = PlaylistPlayer(
            current = { page },
            loadAll = { loads++; page = onLoad(page!!) },
            startVideo = { items, at, s -> video = items; start = at; shuffled = s; onStart(); null },
            playAudio = { audio = it },
            random = Random(1),
        )
        return runBlocking { player.play(shuffle) }
    }

    private fun videoIds() = video!!.map { (it as QueueSource.YouTube).videoId }
    private fun audioIds() = audio!!.map { (it as MixedEntry.YouTube).videoId }

    @Test fun tickedItemsPlayInListOrder() {
        play(list(1..5, ticked = listOf(4, 2)))
        assertEquals(listOf(id(2), id(4)), videoIds())
        assertEquals(0, start)
        assertFalse(shuffled)
        assertNull(audio)
        assertEquals(QueueSource.YouTube(id(2), "T2", "C", 10), video!![0])
    }

    @Test fun unavailableRowsAreDropped() {
        val p = list(1..3).let { it.copy(items = listOf(v(1), v(2, unavailable = true), v(3))) }
        play(p)
        assertEquals(listOf(id(1), id(3)), videoIds())
    }

    @Test fun shuffleIsPassedOnWithARandomStart() {
        play(list(1..3), shuffle = true)
        assertTrue(shuffled)
        assertEquals(-1, start)
    }

    @Test fun audioOnlyPlaysTheAudioQueueInOrder() {
        play(list(1..4, ticked = listOf(3, 1, 4), audio = true))
        assertEquals(listOf(id(1), id(3), id(4)), audioIds())
        assertNull(video)
    }

    @Test fun audioShuffleReorders() {
        play(list(1..20, audio = true), shuffle = true)
        assertEquals((1..20).map { id(it) }.toSet(), audioIds().toSet())
        assertFalse(audioIds() == (1..20).map { id(it) })
    }

    @Test fun everythingTickedWithMorePagesLoadsAllFirst() {
        onLoad = { list(1..6, ticked = 1..3) } // the new rows count even when they did not join the selection
        play(list(1..3, hasMore = true))
        assertEquals(1, loads)
        assertEquals((1..6).map { id(it) }, videoIds())
    }

    @Test fun rowsUntickedWhileLoadingStayOut() {
        onLoad = { list(1..5, ticked = listOf(1, 3, 4, 5)) }
        play(list(1..3, hasMore = true))
        assertEquals(listOf(1, 3, 4, 5).map { id(it) }, videoIds())
    }

    @Test fun aNarrowedSelectionOrAMixDoesNotLoad() {
        play(list(1..3, ticked = listOf(1), hasMore = true))
        play(list(1..3, hasMore = true, mix = true))
        assertEquals(0, loads)
    }

    @Test fun cappedAtOneThousand() {
        onLoad = { list(1..1100, hasMore = true) }
        val r = play(list(1..100, hasMore = true))
        assertEquals(PLAY_CAP, video!!.size)
        assertEquals(PlaylistPlayResult.Video(null, capped = true), r)
    }

    @Test fun exactlyAtTheCapWithNothingMoreIsNotCapped() {
        assertEquals(PlaylistPlayResult.Video(null, capped = false), play(list(1..PLAY_CAP)))
    }

    @Test fun nothingTickedPlaysNothing() {
        assertEquals(PlaylistPlayResult.Dropped, play(list(1..3, ticked = emptyList(), hasMore = true)))
        assertNull(video)
        assertNull(audio)
        assertEquals(0, loads)
    }

    private fun YouTubeUi.Playlist.have(vararg rows: Int) = copy(status = rows.associate { id(it) to PlaylistVideoStatus.DONE })

    @Test fun downloadedRowsPlayWithTheWholeListInTheirPlace() {
        play(list(1..4, ticked = listOf(1, 3)).have(2, 4))
        assertEquals((1..4).map { id(it) }, videoIds())
    }

    @Test fun downloadedRowsAreInTheAudioQueueToo() {
        play(list(1..3, ticked = listOf(2), audio = true).have(1, 3))
        assertEquals((1..3).map { id(it) }, audioIds())
    }

    @Test fun aFullyDownloadedPlaylistPlaysWithNothingTicked() {
        val p = list(1..3, ticked = emptyList()).have(1, 2, 3)
        assertTrue(canPlay(p))
        play(p)
        assertEquals((1..3).map { id(it) }, videoIds())
    }

    @Test fun aNarrowedSelectionLeavesDownloadedRowsOut() {
        play(list(1..4, ticked = listOf(3), hasMore = true).have(1))
        assertEquals(listOf(id(3)), videoIds())
        assertEquals(0, loads)
    }

    @Test fun downloadedRowsDoNotStopTheRestBeingLoaded() {
        onLoad = { list(1..5, ticked = listOf(1, 3, 4, 5)).have(2) }
        play(list(1..3, ticked = listOf(1, 3), hasMore = true).have(2))
        assertEquals(1, loads)
        assertEquals((1..5).map { id(it) }, videoIds())
    }

    @Test fun aPageThatFailsToLoadIsReportedAndTheLoadedPartPlays() {
        onLoad = { list(1..5, hasMore = true, audio = it.audioOnly).copy(moreFailed = true) }
        val r = play(list(1..3, hasMore = true))
        assertEquals((1..5).map { id(it) }, videoIds())
        assertEquals(PlaylistPlayResult.Video(null, capped = false, loadedOnly = 5), r)
        assertEquals(PlaylistPlayResult.Audio(capped = false, loadedOnly = 5), play(list(1..3, hasMore = true, audio = true)))
    }

    @Test fun anOldFailureDoesNotCountWhenNothingHadToBeLoaded() {
        val r = play(list(1..3, ticked = listOf(1), hasMore = true).copy(moreFailed = true))
        assertEquals(PlaylistPlayResult.Video(null, capped = false), r)
    }

    @Test fun leavingThePageWhileTheFirstVideoIsLookedUpDropsThePlay() {
        onStart = { page = null }
        assertEquals(PlaylistPlayResult.Dropped, play(list(1..3)))
    }

    @Test fun leavingThePageWhileLoadingDropsThePlay() {
        onLoad = { null }
        assertEquals(PlaylistPlayResult.Dropped, play(list(1..3, hasMore = true)))
        assertNull(video)
    }
}
