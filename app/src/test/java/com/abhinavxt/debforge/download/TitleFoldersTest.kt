package com.abhinavxt.debforge.download

import org.junit.Assert.assertEquals
import org.junit.Test

class TitleFoldersTest {
    @Test fun movieFolderIsRemovable() =
        assertEquals(listOf(4), TitleFolders.removableDepths(listOf("storage", "DebForge", "Movies", "Dune (2021)")))

    @Test fun seasonThenShowFolder() =
        assertEquals(listOf(4, 3), TitleFolders.removableDepths(listOf("DebForge", "Shows", "The Bear", "Season 02")))

    @Test fun downloadFolderNamedMoviesIsKept() {
        // old default /sdcard/Movies/DebForge with organise off: DebForge itself must not look like a title folder
        val dirs = listOf("sdcard", "Movies", "DebForge")
        assertEquals(listOf(3), TitleFolders.removableDepths(dirs))
        assertEquals(emptyList<Int>(), TitleFolders.removableDepths(dirs, rootDepth = 3))
        assertEquals(listOf(5), TitleFolders.removableDepths(dirs + "Movies" + "Dune", rootDepth = 3))
    }

    @Test fun categoryAndRootAreKept() {
        assertEquals(emptyList<Int>(), TitleFolders.removableDepths(listOf("DebForge", "Movies")))
        assertEquals(emptyList<Int>(), TitleFolders.removableDepths(listOf("DebForge")))
        assertEquals(emptyList<Int>(), TitleFolders.removableDepths(listOf("DebForge", "Audio")))
        assertEquals(emptyList<Int>(), TitleFolders.removableDepths(emptyList()))
    }
}
