package com.abhinavxt.debforge.ui.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubePlaylistNamingTest {
    @Test fun prefixWidthFollowsTotalOrLoaded() {
        assertEquals("007 - ", playlistPrefix(7, 3))
        assertEquals("12 - ", playlistPrefix(12, 2))
        assertEquals(3, playlistNumberWidth(120, 50))
        assertEquals(3, playlistNumberWidth(-1, 120))
        assertEquals(1, playlistNumberWidth(-1, 0))
        assertEquals(2, playlistNumberWidth(9, 10))
    }

    @Test fun prefixComesOutOfByteBudget() {
        val long = "é".repeat(300)
        val prefix = "007 - "
        val name = fileNameFor(long, true, 0, "m4a", prefix = prefix)
        val stem = name.removeSuffix(".m4a")
        assertTrue(stem.startsWith(prefix))
        assertEquals(200, stem.toByteArray().size)
        // without prefix the title gets the whole budget
        assertEquals(200, fileNameFor(long, true, 0, "m4a").removeSuffix(".m4a").toByteArray().size)
    }

    @Test fun prefixedVideoName() {
        assertEquals("01 - A.mp4".replace(".mp4", " [720p].mp4"), fileNameFor("A", false, 720, "mp4", prefix = "01 - "))
        assertEquals("1 - A.m4a", fileNameFor("A", true, 0, "m4a", prefix = "1 - "))
    }

    @Test fun folderNameRules() {
        assertEquals("My Mix", playlistFolderName("My: Mix?", "PL1"))
        assertEquals("Wow", playlistFolderName("Wow...", "PL1"))
        assertEquals("Playlist PL9", playlistFolderName("  ///  ", "PL9"))
        assertEquals("Playlist PL9", playlistFolderName("...", "PL9"))
        val n = playlistFolderName("x".repeat(500), "PL1")
        assertEquals(100, n.toByteArray().size)
    }

    @Test fun folderNameNeverHidden() {
        assertEquals("hidden", playlistFolderName(".hidden", "PL1"))
        assertEquals("Playlist PL1", playlistFolderName("...", "PL1"))
        assertEquals("Playlist PL1", playlistFolderName(" . . ", "PL1"))
        assertEquals("Mix", playlistFolderName("Mix..", "PL1"))
    }
}
