package com.abhinavxt.debforge.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMetadataFrameTest {
    @Test fun positionsFollowDuration() {
        assertEquals(listOf(1_000_000L), LocalMetadataLogic.framePositionsUs(0))
        assertEquals(listOf(60_000_000L, 150_000_000L, 300_000_000L), LocalMetadataLogic.framePositionsUs(600_000))
    }

    @Test fun shortClipsNeverGoBelowOneSecond() {
        assertEquals(listOf(1_000_000L, 1_250_000L, 2_500_000L), LocalMetadataLogic.framePositionsUs(5_000))
        assertEquals(listOf(1_000_000L), LocalMetadataLogic.framePositionsUs(1_000))
    }

    @Test fun darkDetection() {
        assertTrue(LocalMetadataLogic.isDark(IntArray(64) { 0xFF000000.toInt() }))
        assertFalse(LocalMetadataLogic.isDark(IntArray(64) { 0xFF808080.toInt() }))
        assertFalse(LocalMetadataLogic.isDark(IntArray(64) { 0xFFFFFFFF.toInt() }))
    }

    @Test fun frameOnlyForVideosWithoutRealArt() {
        assertTrue(LocalMetadataLogic.needsFrame(true, artExists = false, artDark = false))
        assertTrue(LocalMetadataLogic.needsFrame(true, artExists = true, artDark = true))
        assertFalse(LocalMetadataLogic.needsFrame(true, artExists = true, artDark = false))
        assertFalse(LocalMetadataLogic.needsFrame(false, artExists = false, artDark = false))
    }
}
