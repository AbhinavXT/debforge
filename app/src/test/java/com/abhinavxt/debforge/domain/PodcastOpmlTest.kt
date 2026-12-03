package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PodcastOpmlTest {
    private fun parse(s: String) = PodcastOpml.parse(s.byteInputStream())

    @Test fun nestedDuplicatesMissingUrlAndTitleFallback() {
        val feeds = parse(
            """<opml version="2.0"><body>
            <outline text="Tech"><outline type="rss" text="A" title="Alpha" xmlUrl="https://a.example/feed.xml"/>
              <outline type="rss" text="B only text" xmlUrl="https://b.example/rss"/></outline>
            <outline text="no url"/>
            <outline xmlUrl="https://c.example/rss"/>
            <outline title="dup" xmlUrl="https://a.example/feed.xml"/>
            <outline xmlUrl="not a url"/>
            </body></opml>"""
        )
        assertEquals(
            listOf(
                OpmlFeed("https://a.example/feed.xml", "Alpha"),
                OpmlFeed("https://b.example/rss", "B only text"),
                OpmlFeed("https://c.example/rss", "c.example"),
            ),
            feeds,
        )
    }

    @Test fun roundTripWithSpecialCharacters() {
        val rows = listOf("https://x.example/f?a=1&b=2" to "Tom & \"Jerry\" <live> it's", "https://y.example/rss" to "Plain")
        assertEquals(rows.map { OpmlFeed(it.first, it.second) }, parse(PodcastOpml.export(rows)))
    }

    @Test(expected = Exception::class) fun malformedThrows() { parse("<opml><body>") }
}
