package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubeChannelLinkTest {
    private val uc = "UCHnyfMqiRRG1u-2MsSQLbXA"
    private fun link(s: String) = YouTubeLinks.channelLink(s)

    @Test fun handleForms() {
        for (u in listOf("https://www.youtube.com/@veritasium", "youtube.com/@veritasium", "http://m.youtube.com/@veritasium",
            "https://music.youtube.com/@veritasium", "  https://www.youtube.com/@veritasium?si=abc&feature=share  ", "https://youtube.com/@veritasium#x")) {
            val l = link(u)!!
            assertEquals(u, "https://www.youtube.com/@veritasium", l.url)
            assertNull(u, l.tab)
        }
    }

    @Test fun tabs() {
        assertEquals(ChannelTab.VIDEOS, link("youtube.com/@v/videos")!!.tab)
        assertEquals(ChannelTab.SHORTS, link("https://www.youtube.com/@v/shorts?si=1")!!.tab)
        assertEquals(ChannelTab.LIVE, link("https://www.youtube.com/@v/streams")!!.tab)
        assertEquals(ChannelTab.PLAYLISTS, link("https://youtube.com/@v/playlists")!!.tab)
        assertNull(link("https://youtube.com/@v/about")!!.tab)
        assertEquals("https://www.youtube.com/@v", link("https://youtube.com/@v/playlists")!!.url)
    }

    @Test fun otherChannelForms() {
        assertEquals("https://www.youtube.com/channel/$uc", link("https://www.youtube.com/channel/$uc")!!.url)
        assertEquals("", link("https://www.youtube.com/channel/$uc")!!.name)
        assertEquals("@veritasium", link("youtube.com/@veritasium")!!.name)
        assertEquals(ChannelTab.SHORTS, link("m.youtube.com/channel/$uc/shorts")!!.tab)
        assertEquals("https://www.youtube.com/c/Veritasium", link("https://www.youtube.com/c/Veritasium")!!.url)
        assertEquals("https://www.youtube.com/user/1veritasium", link("https://youtube.com/user/1veritasium/videos")!!.url)
    }

    @Test fun notChannels() {
        for (u in listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtube.com/shorts/dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/playlist?list=PL123", "https://www.youtube.com/channel/short", "https://www.youtube.com/c",
            "https://www.youtube.com/", "https://www.youtube.com/results?search_query=@x", "https://example.com/@veritasium",
            "https://evil.com/?u=youtube.com/@x", "@", "veritasium", "https://www.youtube.com/@a b", "")) {
            assertNull(u, link(u))
        }
    }
}
