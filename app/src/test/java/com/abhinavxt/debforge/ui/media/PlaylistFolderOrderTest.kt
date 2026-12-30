package com.abhinavxt.debforge.ui.media

import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistFolderOrderTest {
    private fun row(id: String, trackNo: Int?, album: String? = "Course") = DownloadEntity(
        id = id, provider = ProviderId.DIRECT, filename = "$id.mp4", sourceRef = "", downloadUrl = "", host = "",
        filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED, album = album, trackNo = trackNo,
    )

    private val byDate = listOf(row("c", 3), row("x", null), row("a", 1), row("b", 2))

    @Test fun aPlaylistFolderIsInPlaylistOrderWithUnnumberedLast() {
        assertTrue(isPlaylistFolder(byDate))
        assertEquals(listOf("a", "b", "c", "x"), playlistFolderOrder(byDate, userSorted = false).map { it.id })
        assertTrue(isPlaylistFolder(listOf(row("a", 1), row("x", null, album = null))))
    }

    @Test fun aPickedSortWins() {
        assertEquals(byDate, playlistFolderOrder(byDate, userSorted = true))
    }

    @Test fun otherFoldersAreNotPlaylists() {
        assertFalse(isPlaylistFolder(listOf(row("a", 1), row("b", 2, "Other"))))
        assertFalse(isPlaylistFolder(listOf(row("a", 1), row("x", null, "Other"))))
        assertFalse(isPlaylistFolder(listOf(row("a", 1, null), row("b", 2, null))))
        assertFalse(isPlaylistFolder(listOf(row("x", null), row("y", null))))
    }
}
