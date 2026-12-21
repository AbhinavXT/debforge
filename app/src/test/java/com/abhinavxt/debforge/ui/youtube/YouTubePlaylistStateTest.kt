package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.download.youtube.PlaylistVideoStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubePlaylistStateTest {
    private fun url(i: Int) = "https://www.youtube.com/watch?v=vid%08d".format(i).take(43)
    private fun v(i: Int, unavailable: Boolean = false) = PlaylistVideo(i, YouTubeSearchResult(url(i), "T$i", null, 10, null), unavailable)
    private fun list(range: IntRange, mix: Boolean = false, folder: Boolean = true) = YouTubeUi.Playlist(
        "My: List", range.map { v(it) }, range.map { url(it) }.toSet(), DefaultQuality.P720,
        listId = "PL1", total = 120, isMix = mix, toFolder = folder,
    )

    @Test fun appendJoinsSelectionWhenEverythingWasSelected() {
        val p = appendPlaylistPage(list(1..3), listOf(v(4), v(5, unavailable = true)), hasNext = true)
        assertEquals(5, p.items.size)
        assertTrue(url(4) in p.selected)
        assertFalse(url(5) in p.selected)
        assertTrue(p.hasMore)
    }

    @Test fun appendKeepsSelectionWhenUserNarrowedIt() {
        val p = appendPlaylistPage(list(1..3).let { it.copy(selected = setOf(url(1))) }, listOf(v(4)), true)
        assertEquals(setOf(url(1)), p.selected)
    }

    @Test fun appendSkipsRepeatsAndStopsWhenNothingNew() {
        val p = appendPlaylistPage(list(1..3), listOf(v(2), v(3)), hasNext = true)
        assertEquals(3, p.items.size)
        assertFalse(p.hasMore)
    }

    @Test fun mixStopsAtCap() {
        val p = appendPlaylistPage(list(1..199, mix = true), listOf(v(200), v(201)), true)
        assertEquals(MIX_CAP, p.items.size)
        assertFalse(p.hasMore)
    }

    @Test fun downloadedRowsDoNotJoinOnNewPage() {
        val id = "vid00000004"
        val base = list(1..3).copy(status = mapOf(id to PlaylistVideoStatus.DONE))
        val added = PlaylistVideo(4, YouTubeSearchResult("https://www.youtube.com/watch?v=$id", "d", null, 1, null), false)
        val p = appendPlaylistPage(base, listOf(added), false)
        assertFalse(added.result.url in p.selected)
    }

    @Test fun namingOnlyWithFolderSwitchAndNotMix() {
        val n = playlistNamingFor(list(1..3), v(2))!!
        assertEquals("My List", n.folder)
        assertEquals(2, n.index)
        assertEquals(3, n.width)
        assertEquals("My: List", n.album)
        assertNull(playlistNamingFor(list(1..3, folder = false), v(2)))
        assertNull(playlistNamingFor(list(1..3, mix = true), v(2)))
    }
}
