package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistSelectionTest {
    private fun v(i: Int, unavailable: Boolean = false) =
        PlaylistVideo(i, YouTubeSearchResult("u$i", "t$i", null, 10, null), unavailable)

    private val items = listOf(v(1), v(2), v(3, true), v(4), v(5))

    @Test fun rangeSkipsUnavailableAndAcceptsEitherOrder() {
        assertEquals(setOf("u2", "u4"), PlaylistSelection.range(items, "u2", "u4"))
        assertEquals(setOf("u2", "u4"), PlaylistSelection.range(items, "u4", "u2"))
        assertEquals(setOf("u1"), PlaylistSelection.range(items, "u1", "u1"))
        assertEquals(emptySet<String>(), PlaylistSelection.range(items, "u1", "nope"))
    }

    @Test fun selectBetweenFillsFirstToLast() {
        assertEquals(setOf("u1", "u2", "u4"), PlaylistSelection.selectBetween(items, setOf("u1", "u4")))
        assertEquals(setOf("u2"), PlaylistSelection.selectBetween(items, setOf("u2")))
        assertEquals(emptySet<String>(), PlaylistSelection.selectBetween(items, emptySet()))
    }

    @Test fun invertSwapsSelectableRowsOnly() {
        assertEquals(setOf("u2", "u4", "u5"), PlaylistSelection.invert(items, setOf("u1")))
        assertEquals(setOf("u1", "u2", "u4", "u5"), PlaylistSelection.invert(items, emptySet()))
    }

    @Test fun newPageInheritsOnlyWhenEverythingWasSelected() {
        val loaded = listOf(v(1), v(2, true), v(3))
        val added = listOf(v(4), v(5, true))
        assertEquals(setOf("u1", "u3", "u4"), PlaylistSelection.inheritOnNewPage(loaded, added, setOf("u1", "u3")))
        assertEquals(setOf("u1"), PlaylistSelection.inheritOnNewPage(loaded, added, setOf("u1")))
        assertEquals(emptySet<String>(), PlaylistSelection.inheritOnNewPage(loaded, added, emptySet()))
    }

    @Test fun downloadedRowsDoNotBlockOrJoinInheritance() {
        val loaded = listOf(v(1), v(2))
        val added = listOf(v(3), v(4))
        assertEquals(setOf("u1", "u4"), PlaylistSelection.inheritOnNewPage(loaded, added, setOf("u1"), setOf("u2", "u3")))
    }

    @Test fun initialSelectionExcludesDownloadedAndUnavailable() {
        assertEquals(setOf("u1", "u5"), PlaylistSelection.initialSelection(items, setOf("u2", "u4")))
    }

    @Test fun unavailableDetection() {
        assertTrue(isUnavailablePlaylistItem("[Private video]", 100, "t"))
        assertTrue(isUnavailablePlaylistItem("[Deleted video]", 100, "t"))
        assertTrue(isUnavailablePlaylistItem("Something", 0, null))
        assertTrue(isUnavailablePlaylistItem("Something", -1, ""))
        assertFalse(isUnavailablePlaylistItem("Something", 0, "thumb"))
        assertFalse(isUnavailablePlaylistItem("Something", 60, null))
    }

    @Test fun mixDetection() {
        assertTrue(isMixListId("RDabc"))
        assertFalse(isMixListId("PLabc"))
        assertFalse(isMixListId(""))
    }
}
