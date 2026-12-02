package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SubscriptionExportTest {
    private val a = "UCaaaaaaaaaaaaaaaaaaaaaa"
    private val b = "UCbbbbbbbbbbbbbbbbbbbbbb"

    @Test fun roundTripsThroughImport() {
        val csv = SubscriptionExport.csv(
            listOf(
                YouTubeChannelLinks.canonical(a) to "Foo, \"Bar\" Channel",
                YouTubeChannelLinks.canonical(b) to "Plain",
                "https://example.com/feed.xml" to "Not a channel",
            )
        )
        assertEquals(listOf(a, b), SubscriptionImport.parseText(csv))
        assertEquals("Channel Id,Channel Url,Channel Title", csv.lines().first())
        assertEquals("$a,https://www.youtube.com/channel/$a,\"Foo, \"\"Bar\"\" Channel\"", csv.lines()[1])
    }
}
