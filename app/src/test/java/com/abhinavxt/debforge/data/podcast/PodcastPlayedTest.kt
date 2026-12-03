package com.abhinavxt.debforge.data.podcast

import org.junit.Assert.assertEquals
import org.junit.Test

class PodcastPlayedTest {
    private val hour = 3_600_000L

    @Test
    fun endedAlwaysCounts() {
        assertEquals(true, isFinished(0, 0, ended = true))
        assertEquals(true, isFinished(1000, hour, ended = true))
    }

    @Test
    fun unknownLengthNeedsEnded() {
        assertEquals(false, isFinished(5 * hour, 0, ended = false))
        assertEquals(false, isFinished(5 * hour, -1, ended = false))
    }

    @Test
    fun ninetyFivePercentCounts() {
        assertEquals(false, isFinished(hour * 94 / 100, hour, ended = false))
        assertEquals(true, isFinished(hour * 95 / 100, hour, ended = false))
    }

    @Test
    fun lastThirtySecondsCount() {
        val long = 300_000L // 5 min: the 30 s edge comes before 95% (285 s)
        assertEquals(false, isFinished(long - 31_000, long, ended = false))
        assertEquals(true, isFinished(long - 30_000, long, ended = false))
    }
}
