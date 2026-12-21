package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.domain.ChannelTab
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeChannelTabsTest {
    private val all = listOf(ChannelTab.VIDEOS, ChannelTab.SHORTS, ChannelTab.LIVE, ChannelTab.PLAYLISTS)

    @Test fun tabsAreOrderedAndFiltered() {
        assertEquals(listOf(ChannelTab.VIDEOS, ChannelTab.PLAYLISTS), orderedChannelTabs(setOf(ChannelTab.PLAYLISTS, ChannelTab.VIDEOS)))
        assertEquals(emptyList<ChannelTab>(), orderedChannelTabs(emptySet()))
    }

    @Test fun startsOnVideosUnlessMissing() {
        assertEquals(ChannelTab.VIDEOS, startChannelTab(all))
        assertEquals(ChannelTab.VIDEOS, startChannelTab(emptyList()))
        assertEquals(ChannelTab.SHORTS, startChannelTab(listOf(ChannelTab.SHORTS, ChannelTab.LIVE)))
    }

    @Test fun cacheKeepsRowsAndNextPagePerTab() {
        val cache = ChannelTabCache<String, Int>()
        val videos = listOf("a", "b")
        cache.save(ChannelTab.VIDEOS, videos, 7)
        cache.save(ChannelTab.SHORTS, listOf("s"), null)
        assertSame(videos, cache.get(ChannelTab.VIDEOS)!!.items)
        assertEquals(7, cache.get(ChannelTab.VIDEOS)!!.next)
        assertNull(cache.get(ChannelTab.SHORTS)!!.next)
        assertNull(cache.get(ChannelTab.LIVE))
        cache.save(ChannelTab.VIDEOS, videos + "c", 9) // paging further and leaving again replaces the entry
        assertEquals(3, cache.get(ChannelTab.VIDEOS)!!.items.size)
        assertEquals(9, cache.get(ChannelTab.VIDEOS)!!.next)
    }

    @Test fun switchingRules() {
        assertTrue(shouldSwitchChannelTab(ChannelTab.VIDEOS, ChannelTab.SHORTS, all, currentEmpty = false, loading = false))
        assertFalse(shouldSwitchChannelTab(ChannelTab.VIDEOS, ChannelTab.VIDEOS, all, currentEmpty = false, loading = false))
        assertTrue(shouldSwitchChannelTab(ChannelTab.LIVE, ChannelTab.LIVE, all, currentEmpty = true, loading = false)) // retry an empty or failed tab
        assertFalse(shouldSwitchChannelTab(ChannelTab.VIDEOS, ChannelTab.LIVE, listOf(ChannelTab.VIDEOS), currentEmpty = false, loading = false))
        assertFalse(shouldSwitchChannelTab(ChannelTab.LIVE, ChannelTab.LIVE, all, currentEmpty = true, loading = true))
    }

    @Test fun backKeepsTheTab() {
        // Opening a playlist from a channel keeps a copy of the channel's results; Back shows that copy again.
        val shown = YouTubeUi.Results("Chan", listOf(YouTubeSearchResult("u", "t", null, 0, null, null)), channelUrl = "c", tabs = all, tab = ChannelTab.PLAYLISTS, loadingMore = true)
        val saved = shown.copy(loadingMore = false)
        assertEquals(ChannelTab.PLAYLISTS, saved.tab)
        assertEquals(all, saved.tabs)
    }
}
