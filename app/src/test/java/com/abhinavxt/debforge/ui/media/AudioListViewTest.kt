package com.abhinavxt.debforge.ui.media

import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioListsState
import com.abhinavxt.debforge.data.playback.Playlist
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioListViewTest {
    private fun row(id: String) = DownloadEntity(
        id = id, provider = ProviderId.REAL_DEBRID, filename = "$id.m4a", sourceRef = "", downloadUrl = "", host = "",
        filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED
    )

    private val rows = listOf(row("a"), row("b"), row("c"))
    private val lists = AudioListsState(setOf("c", "a", "gone"), listOf(Playlist("p", "P", listOf("c", "gone", "a"))))
    private fun ids(l: List<DownloadEntity>) = l.map { it.id }

    @Test fun nullReturnsAll() = assertEquals(ids(rows), ids(audioListView(rows, lists, null)))
    @Test fun favouritesKeepRowOrder() = assertEquals(listOf("a", "c"), ids(audioListView(rows, lists, "fav")))
    @Test fun playlistOrderWinsAndMissingHidden() = assertEquals(listOf("c", "a"), ids(audioListView(rows, lists, "p")))
    @Test fun playlistOrderIndependentOfRowOrder() =
        assertEquals(listOf("c", "a"), ids(audioListView(rows.reversed(), lists, "p")))
    @Test fun unknownPlaylistFallsBackToAll() = assertEquals(ids(rows), ids(audioListView(rows, lists, "zzz")))

    private fun at(id: String, t: Long) = row(id).copy(createdAt = t)

    @Test fun mostPlayedOrdersByCountAndSkipsUnplayed() =
        assertEquals(listOf("c", "a"), ids(audioListView(rows, lists, SMART_MOST, mapOf("a" to 2, "c" to 5, "gone" to 9))))
    @Test fun recentlyAddedIsNewestFirst() =
        assertEquals(listOf("b", "c", "a"), ids(audioListView(listOf(at("a", 1), at("b", 9), at("c", 5)), lists, SMART_RECENT)))
    @Test fun neverPlayedSkipsPlayedAndIsNewestFirst() =
        assertEquals(listOf("c", "a"), ids(audioListView(listOf(at("a", 1), at("b", 3), at("c", 5)), lists, SMART_NEVER, mapOf("b" to 1))))
    @Test fun smartListsAreCapped() {
        val many = (1..200).map { at("t$it", it.toLong()) }
        assertEquals(SMART_RECENT_LIMIT, audioListView(many, lists, SMART_RECENT).size)
        assertEquals(SMART_MOST_LIMIT, audioListView(many, lists, SMART_MOST, many.associate { it.id to 1 }).size)
    }
}
