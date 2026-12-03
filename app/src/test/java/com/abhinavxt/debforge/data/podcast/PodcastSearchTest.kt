package com.abhinavxt.debforge.data.podcast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PodcastSearchTest {
    @Test fun parsesHitsAndDropsRowsWithoutFeed() {
        val json = """{"resultCount":3,"results":[
            {"collectionName":"Show","artistName":"Me","artworkUrl100":"https://a.test/i.jpg","feedUrl":"https://f.test/rss"},
            {"collectionName":"No feed","artistName":"X"},
            {"artistName":"Y","feedUrl":"https://g.test/rss"}]}"""
        val hits = PodcastSearch.parseResults(json)
        assertEquals(2, hits.size)
        assertEquals(PodcastHit("Show", "Me", "https://a.test/i.jpg", "https://f.test/rss"), hits[0])
        assertEquals("https://g.test/rss", hits[1].name)
        assertNull(hits[1].artworkUrl)
    }

    @Test fun emptyAndMalformed() {
        assertTrue(PodcastSearch.parseResults("""{"resultCount":0,"results":[]}""").isEmpty())
        assertThrows(IOException::class.java) { PodcastSearch.parseResults("<html>") }
    }

    @Test fun urlOrSearchTerm() {
        assertTrue(PodcastSearch.isFeedInput("https://x.test/feed"))
        assertTrue(PodcastSearch.isFeedInput("feed:x.test/rss"))
        assertTrue(PodcastSearch.isFeedInput("x.test/rss.xml"))
        assertFalse(PodcastSearch.isFeedInput("hardcore history"))
        assertFalse(PodcastSearch.isFeedInput("this is it. really"))
        assertFalse(PodcastSearch.isFeedInput("serial"))
    }
}
