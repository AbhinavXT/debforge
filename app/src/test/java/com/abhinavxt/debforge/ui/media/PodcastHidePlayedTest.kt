package com.abhinavxt.debforge.ui.media

import com.abhinavxt.debforge.data.subscriptions.FeedItemEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class PodcastHidePlayedTest {
    private fun ep(key: String, played: Boolean) = EpisodeRow(
        FeedItemEntity(subId = 1, itemKey = key, title = key, mediaUrl = null, publishedAt = 0, isNew = false, queued = false, played = played),
        EpisodeDownload.NONE
    )

    private val rows = listOf(ep("a", true), ep("b", false), ep("c", true))

    @Test fun hidingDropsPlayedKeepsOrder() =
        assertEquals(listOf("b"), visibleEpisodes(rows, true).map { it.item.itemKey })

    @Test fun showingKeepsAll() =
        assertEquals(listOf("a", "b", "c"), visibleEpisodes(rows, false).map { it.item.itemKey })
}
