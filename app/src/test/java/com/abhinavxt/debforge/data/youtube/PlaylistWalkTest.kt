package com.abhinavxt.debforge.data.youtube

import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.Page

class PlaylistWalkTest {
    private fun id(n: Int) = "v" + n.toString().padStart(10, '0')
    private fun video(n: Int) =
        PlaylistVideo(n, YouTubeSearchResult("https://www.youtube.com/watch?v=${id(n)}", "T$n", null, 60, "t", null), false)
    private fun page(range: IntRange, next: Boolean) =
        YouTubeResolver.PlaylistPage("Title", "PLx", -1, false, range.map(::video), if (next) Page("n") else null)

    @Test fun readsAllPagesInOrderWithTheFirstPagesTitle() = runBlocking {
        val walk = PlaylistWalk(
            first = { page(1..3, true) },
            more = { _, _, start -> assertEquals(4, start); page(4..5, false) },
        )
        val r = walk.walk("https://www.youtube.com/playlist?list=PLx")
        assertEquals("Title", r.title)
        assertEquals((1..5).map(::id), r.ids)
    }

    @Test fun capsAndStopsOnRepeatedOrEmptyPages() = runBlocking {
        val capped = PlaylistWalk({ page(1..3, true) }, { _, _, _ -> page(4..6, true) }).walk("u", max = 5)
        assertEquals(5, capped.ids.size)
        val looping = PlaylistWalk({ page(1..3, true) }, { _, _, _ -> page(1..3, true) }).walk("u")
        assertEquals(3, looping.ids.size)
        val empty = PlaylistWalk({ page(1..2, true) }, { _, _, _ -> page(1..0, true) }).walk("u")
        assertEquals(2, empty.ids.size)
    }

    @Test fun failuresAndBlockPropagateInsteadOfReturningAPartialList() {
        val walk = PlaylistWalk({ page(1..3, true) }, { _, _, _ -> throw YouTubeException.Blocked() })
        try {
            runBlocking { walk.walk("u") }
            fail("expected Blocked")
        } catch (e: YouTubeException.Blocked) {
            assertTrue(true)
        }
    }
}
