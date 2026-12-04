package com.abhinavxt.debforge.player

import org.junit.Assert.assertEquals
import org.junit.Test

class EqSettingsTest {
    private val info = EqInfo(-1500, 1500, listOf(60, 230, 910), listOf("Flat", "Rock"), listOf(listOf(0, 0, 0), listOf(300, -200, 900)), true)

    @Test fun presetCopiesLevels() {
        val s = EqSettings().withPreset(1, info)
        assertEquals(1, s.preset); assertEquals(listOf(300, -200, 900), s.levels)
    }

    @Test fun movingSliderSwitchesToCustomAndClamps() {
        val s = EqSettings().withPreset(1, info).withBand(0, 9999, info)
        assertEquals(EqSettings.CUSTOM, s.preset); assertEquals(listOf(1500, -200, 900), s.levels)
    }

    @Test fun savedLevelsFitDeviceBandCount() {
        assertEquals(listOf(100, 0, 0), EqSettings(levels = listOf(100)).levelsFor(info))
        assertEquals(listOf(-1500, 5, 6), EqSettings(levels = listOf(-9000, 5, 6, 7, 8)).levelsFor(info))
    }

    @Test fun levelsRoundTripAndTolerateJunk() {
        assertEquals(listOf(1, -2, 3), EqSettings.decodeLevels(EqSettings(levels = listOf(1, -2, 3)).encodeLevels()))
        assertEquals(listOf(4), EqSettings.decodeLevels("x,4"))
        assertEquals(emptyList<Int>(), EqSettings.decodeLevels(null))
    }

    @Test fun presetResolvedByNameElseCustom() {
        val s = EqSettings(preset = 0, presetName = "Rock", levels = listOf(1, 2, 3))
        assertEquals(1, s.resolved(info).preset)
        val gone = s.copy(presetName = "Jazz").resolved(info)
        assertEquals(EqSettings.CUSTOM, gone.preset); assertEquals(listOf(1, 2, 3), gone.levels)
    }
}
