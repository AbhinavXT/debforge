package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AutoplayTest {
    private fun r(id: String, dur: Long = 200) =
        YouTubeSearchResult("https://www.youtube.com/watch?v=$id", "t$id", "ch", dur, null)

    @Test fun picksFirstRelated() {
        assertEquals("aaaaaaaaaaa", pickAutoplay(listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb")), emptySet(), emptySet())?.url?.substringAfter("v="))
    }

    @Test fun skipsPlayedThisSession() {
        val pick = pickAutoplay(listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb")), setOf("aaaaaaaaaaa"), emptySet())
        assertEquals("bbbbbbbbbbb", pick?.url?.substringAfter("v="))
    }

    @Test fun skipsAlreadyQueued() {
        val pick = pickAutoplay(listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb")), emptySet(), setOf("aaaaaaaaaaa"))
        assertEquals("bbbbbbbbbbb", pick?.url?.substringAfter("v="))
    }

    @Test fun skipsLiveStreams() {
        val pick = pickAutoplay(listOf(r("aaaaaaaaaaa", 0), r("bbbbbbbbbbb")), emptySet(), emptySet())
        assertEquals("bbbbbbbbbbb", pick?.url?.substringAfter("v="))
    }

    @Test fun nothingFitsGivesNull() {
        assertNull(pickAutoplay(emptyList(), emptySet(), emptySet()))
        assertNull(pickAutoplay(listOf(r("aaaaaaaaaaa", 0), r("bbbbbbbbbbb")), setOf("bbbbbbbbbbb"), emptySet()))
        assertNull(pickAutoplay(listOf(YouTubeSearchResult("https://example.com/x", "t", null, 10, null)), emptySet(), emptySet()))
    }

    @Test fun triggersOnLastYouTubeItemWithRepeatOff() {
        assertTrue(shouldAutoplay(0, true, AudioRepeat.OFF, true, false))
    }

    @Test fun noTriggerWhenNotLast() = assertFalse(shouldAutoplay(AUTOPLAY_AHEAD, true, AudioRepeat.OFF, true, false))

    @Test fun noTriggerWithRepeatAllOrOne() {
        assertFalse(shouldAutoplay(0, true, AudioRepeat.ALL, true, false))
        assertFalse(shouldAutoplay(0, true, AudioRepeat.ONE, true, false))
    }

    @Test fun noTriggerWhenSettingOff() = assertFalse(shouldAutoplay(0, true, AudioRepeat.OFF, false, false))

    @Test fun noTriggerWhenSleepAtEndArmed() = assertFalse(shouldAutoplay(0, true, AudioRepeat.OFF, true, true))

    @Test fun noTriggerForNonYouTubeLastItem() = assertFalse(shouldAutoplay(0, false, AudioRepeat.OFF, true, false))

    @Test fun appendPutsNewItemLastInPlayOrder() {
        assertEquals(listOf(2, 0, 1, 3), orderWithAppend(listOf(2, 0, 1), 3))
        assertEquals(listOf(0), orderWithAppend(emptyList(), 0))
    }

    @Test fun pickedIdIsMarkedTried() {
        val played = HashSet<String>()
        val first = pickAutoplayMarked(listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb")), played, emptySet())
        assertEquals("aaaaaaaaaaa", first?.url?.substringAfter("v="))
        assertTrue("aaaaaaaaaaa" in played)
        // Dropped as unavailable (never queued): the next pick moves on instead of looping.
        val second = pickAutoplayMarked(listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb")), played, emptySet())
        assertEquals("bbbbbbbbbbb", second?.url?.substringAfter("v="))
        assertNull(pickAutoplayMarked(listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb")), played.also { it.add("bbbbbbbbbbb") }, emptySet()))
    }

    @Test fun noTriggerWhenSleepCancelledOnlyAfterwards() {
        assertFalse(shouldAutoplay(0, true, AudioRepeat.OFF, true, true))
        assertTrue(shouldAutoplay(0, true, AudioRepeat.OFF, true, false)) // re-evaluated once the timer is off
    }

    @Test fun triggersWhileFewerThanFiveRemain() {
        assertTrue(shouldAutoplay(AUTOPLAY_AHEAD - 1, true, AudioRepeat.OFF, true, false))
        assertFalse(shouldAutoplay(AUTOPLAY_AHEAD, true, AudioRepeat.OFF, true, false))
        assertFalse(shouldAutoplay(AUTOPLAY_AHEAD + 3, true, AudioRepeat.OFF, true, false))
    }

    @Test fun multiPickSkipsPlayedQueuedLiveAndNeverDuplicates() {
        val related = listOf(r("aaaaaaaaaaa"), r("bbbbbbbbbbb"), r("ccccccccccc", 0), r("ddddddddddd"), r("eeeeeeeeeee"))
        val played = HashSet(setOf("aaaaaaaaaaa"))
        val queued = HashSet(setOf("bbbbbbbbbbb"))
        val ids = generateSequence { pickAutoplayMarked(related, played, queued) }.take(5)
            .map { YouTubeLinks.videoId(it.url)!!.also { id -> queued.add(id) } }.toList()
        assertEquals(listOf("ddddddddddd", "eeeeeeeeeee"), ids)
    }

    @Test fun explicitAddGoesBeforeAutoplayTail() {
        assertEquals(3, insertIndexBeforeAutoplay(listOf("a", "b", "c"), emptySet()))
        assertEquals(2, insertIndexBeforeAutoplay(listOf("a", "b", "x", "y", "z"), setOf("x", "y", "z")))
        assertEquals(5, insertIndexBeforeAutoplay(listOf("a", "x", "b", "c", "d"), setOf("x"))) // not a tail
        assertEquals(0, insertIndexBeforeAutoplay(listOf("x"), setOf("x")))
    }

    @Test fun shuffleInsertAtPosition() {
        assertEquals(listOf(2, 0, 3, 1), orderWithInsertAt(listOf(2, 0, 1), 3, 2))
    }

    @Test fun explicitAddNeverLandsBehindPlayhead() {
        // [A,x1..x5] playing x3 (index 3): the tail starts at 1, but the add goes after the current item.
        val ids = listOf("A", "x1", "x2", "x3", "x4", "x5")
        assertEquals(4, insertIndexBeforeAutoplay(ids, setOf("x1", "x2", "x3", "x4", "x5"), 4))
        // shuffle play order [A,x1,x2,x3,x4,x5], current x3 at position 3: not before position 4
        assertEquals(4, insertIndexBeforeAutoplay(ids, setOf("x1", "x2", "x3", "x4", "x5"), ids.indexOf("x3") + 1))
    }

    @Test fun downloadedYouTubeFileCountsAsYouTubeForAutoplay() {
        val t = { yt: YouTubeAudio?, src: String? -> AudioTrack("i", android.net.Uri.parse("file:///i"), "t", null, null, youtube = yt, sourceVideoId = src) }
        assertEquals("a", t(YouTubeAudio("a", 140), null).videoId)
        assertEquals("b", t(null, "b").videoId)
        assertEquals(null, t(null, null).videoId)
    }
}
