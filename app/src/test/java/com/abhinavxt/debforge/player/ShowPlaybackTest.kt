package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.data.podcast.ShowPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowPlaybackTest {
    private val hour = 3_600_000L

    @Test fun showSpeedWinsOtherwiseUsersSpeed() {
        assertEquals(1.5f, speedAtItemStart(ShowPrefs(speed = 1.5f), 1f))
        assertEquals(1.25f, speedAtItemStart(ShowPrefs(introSec = 30), 1.25f))
        assertEquals(1.25f, speedAtItemStart(null, 1.25f))
    }

    @Test fun introSeeksFromTheStart() {
        assertEquals(30_000L, introSeekMs(ShowPrefs(introSec = 30), 0, hour))
        assertEquals(30_000L, introSeekMs(ShowPrefs(introSec = 30), 10_000, hour))
    }

    @Test fun introNotWhenResumedPastItOrOff() {
        assertNull(introSeekMs(ShowPrefs(introSec = 30), 30_000, hour))
        assertNull(introSeekMs(ShowPrefs(introSec = 30), 5 * 60_000, hour))
        assertNull(introSeekMs(ShowPrefs(introSec = 0), 0, hour))
        assertNull(introSeekMs(null, 0, hour))
    }

    @Test fun introWithUnknownLengthStillSeeks() {
        assertEquals(30_000L, introSeekMs(ShowPrefs(introSec = 30), 0, 0))
    }

    @Test fun shortEpisodeIgnoresBoth() {
        val p = ShowPrefs(introSec = 30, outroSec = 30)
        assertNull(introSeekMs(p, 0, 60_000))
        assertNull(introSeekMs(p, 0, 50_000))
        assertFalse(inOutro(p, 59_000, 60_000))
        assertFalse(skipsApply(p, 60_000))
        assertTrue(skipsApply(p, 61_000))
    }

    @Test fun outroEndsBeforeTheEnd() {
        val p = ShowPrefs(outroSec = 20)
        assertFalse(inOutro(p, 0, hour))
        assertFalse(inOutro(p, hour - 20_001, hour))
        assertTrue(inOutro(p, hour - 20_000, hour))
        assertTrue(inOutro(p, hour - 1, hour))
    }

    @Test fun outroNeedsLengthAndSetting() {
        assertFalse(inOutro(ShowPrefs(outroSec = 20), 100, 0))
        assertFalse(inOutro(ShowPrefs(), hour - 1, hour))
        assertFalse(inOutro(null, hour - 1, hour))
    }

    @Test fun outroOnlyOnNaturalCrossing() {
        val p = ShowPrefs(outroSec = 20)
        val start = hour - 20_000
        assertTrue(outroCrossed(p, start - 500, start + 100, hour))
        assertFalse(outroCrossed(p, -1, start + 100, hour)) // opened inside the outro
        assertFalse(outroCrossed(p, start - 60_000, start + 100, hour)) // scrubbed into it
        assertFalse(outroCrossed(p, start + 100, start + 600, hour)) // already inside
        assertFalse(outroCrossed(p, start + 5_000, start + 4_000, hour)) // backwards
    }
}
