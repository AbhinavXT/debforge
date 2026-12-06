package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subtitles.OnlineSubtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSubsTest {
    private val sub = OnlineSubtitle(fileId = 7, language = "en", release = "Movie.2020", downloads = 10, hearingImpaired = false, hashMatch = true)
    private val en = listOf("en")

    private fun search(
        mode: OnlineSubsWhenNone = OnlineSubsWhenNone.ASK,
        hasKey: Boolean = true,
        isTv: Boolean = false,
        off: Boolean = false,
        tracks: List<TextTrackInfo> = emptyList()
    ) = AutoSubsRules.shouldSearch(mode, hasKey, isTv, off, tracks, en)

    @Test fun searchesWhenNoTrackInTheLanguage() {
        assertTrue(search())
        assertTrue(search(tracks = listOf(TextTrackInfo("fr"))))
        assertTrue(search(mode = OnlineSubsWhenNone.EXACT))
    }

    @Test fun forcedOnlyTrackDoesNotCount() = assertTrue(search(tracks = listOf(TextTrackInfo("en", forced = true))))

    @Test fun doesNotSearchWhenCovered() = assertFalse(search(tracks = listOf(TextTrackInfo("en"))))

    @Test fun doesNotSearchWhenOffNoKeyTvOrUserTurnedSubtitlesOff() {
        assertFalse(search(mode = OnlineSubsWhenNone.OFF))
        assertFalse(search(hasKey = false))
        assertFalse(search(isTv = true))
        assertFalse(search(off = true))
    }

    @Test fun unknownLanguageTrackMayBeTheUsersSoNoSearch() {
        assertFalse(search(tracks = listOf(TextTrackInfo(null))))
        assertTrue(search(tracks = listOf(TextTrackInfo(null, forced = true))))
    }

    @Test fun foundSubtitleIsAddedWhetherExactOrOffered() {
        assertEquals(sub, AutoSubsRules.subtitleToAdd(AutoPickResult.Add(sub)))
        assertEquals(sub, AutoSubsRules.subtitleToAdd(AutoPickResult.Offer(sub)))
    }

    @Test fun nothingFoundAddsNothing() = assertNull(AutoSubsRules.subtitleToAdd(AutoPickResult.Nothing))
}
