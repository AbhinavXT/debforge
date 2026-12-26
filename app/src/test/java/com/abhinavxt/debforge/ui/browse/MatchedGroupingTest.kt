package com.abhinavxt.debforge.ui.browse

import com.abhinavxt.debforge.data.metadata.MediaMeta
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.domain.TraktMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MatchedGroupingTest {

    private fun file(id: String, name: String) = DownloadItem(
        id = id, provider = ProviderId.TORBOX, filename = name, sourceRef = id, downloadUrl = null,
        host = "Torrent", filesize = 1, maxConnections = 1, addedAt = null, parentRef = "torrent:$id"
    )

    private val items = listOf(file("a", "Sunset.mp4"), file("b", "Sunset.mp4"), file("c", "Sunset.1950.1080p.mkv"))
    private val named = items.associate { it.id to ReleaseNameParser.parse(it.filename) }
    private val meta = mapOf<String, MediaMeta?>("video:sunset" to MediaMeta("Sunset", 1950, "url", null, null))

    @Test
    fun `a match shows as the movie but keeps its parsed key`() {
        val info = withMatches(named, meta).getValue("a")
        assertEquals(MediaKind.MOVIE, info.kind)
        assertEquals("Sunset (1950)", info.displayTitle)
        assertEquals("video:sunset", info.groupKey)
    }

    @Test
    fun `matched files stay apart from each other and from a real release`() {
        val groups = buildTitleGroups(items, withMatches(named, meta), "", SortOrder.NAME_ASC)
        assertEquals(setOf("file:a", "file:b", "movie:sunset:1950"), groups.map { it.key }.toSet())
    }

    @Test
    fun `a matched file's card gets the poster`() {
        val card = buildTitleGroups(items, withMatches(named, meta), "", SortOrder.NAME_ASC).first { it.key == "file:a" }
        assertEquals("url", card.artwork(meta)?.posterUrl)
    }

    @Test
    fun `a match has no Trakt key`() {
        assertNull(TraktMatch.keyOf(withMatches(named, meta).getValue("a")))
    }

    @Test
    fun `without a match nothing changes`() {
        assertEquals(named, withMatches(named, emptyMap()))
        assertEquals(named, withMatches(named, mapOf("video:sunset" to null)))
    }
}
