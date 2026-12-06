package com.abhinavxt.debforge.ui.youtube

import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelSegmentTest {
    @Test fun restoresPodcastsSegment() {
        val saved = segmentBeforeChannel(null, SEG_PODCASTS)
        assertEquals(SEG_PODCASTS, segmentAfterChannel(saved, SEG_YOUTUBE))
    }

    @Test fun nestedChannelKeepsFirstSegment() {
        val first = segmentBeforeChannel(null, SEG_PODCASTS)
        assertEquals(SEG_PODCASTS, segmentBeforeChannel(first, SEG_YOUTUBE))
    }

    @Test fun fallsBackToCurrentWhenNothingRemembered() {
        assertEquals(SEG_YOUTUBE, segmentAfterChannel(null, SEG_YOUTUBE))
    }
}
