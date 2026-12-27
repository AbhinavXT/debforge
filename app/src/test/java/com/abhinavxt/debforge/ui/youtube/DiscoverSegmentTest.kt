package com.abhinavxt.debforge.ui.youtube

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverSegmentTest {
    @Test fun `the three segments are kept`() {
        listOf(SEG_YOUTUBE, SEG_PODCASTS, SEG_WEB).forEach { assertEquals(it, knownSegment(it)) }
    }

    @Test fun `a restored movies and tv segment opens youtube`() {
        assertEquals(SEG_YOUTUBE, knownSegment(3))
        assertEquals(SEG_YOUTUBE, knownSegment(-1))
    }
}
