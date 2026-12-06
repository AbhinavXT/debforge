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

    @Test fun askResultIsListedWithoutDownloading() =
        assertEquals(AutoSubsAction.ListEntry(sub), AutoSubsRules.decide(AutoPickResult.Offer(sub), isYoutube = false))

    @Test fun exactMatchIsAddedQuietly() =
        assertEquals(AutoSubsAction.AddQuietly(sub), AutoSubsRules.decide(AutoPickResult.Add(sub), isYoutube = false))

    @Test fun youtubeNeverAddsQuietlyBecauseSideLoadsWouldSwitchOn() {
        assertEquals(AutoSubsAction.ListEntry(sub), AutoSubsRules.decide(AutoPickResult.Add(sub), isYoutube = true))
        assertEquals(AutoSubsAction.ListEntry(sub), AutoSubsRules.decide(AutoPickResult.Offer(sub), isYoutube = true))
    }

    @Test fun nothingFoundDoesNothing() =
        assertEquals(AutoSubsAction.None, AutoSubsRules.decide(AutoPickResult.Nothing, isYoutube = false))

    @Test fun askModeNeverAddsQuietlyEvenForAnExactMatch() {
        val pick = SubtitleAutoPick.pick(listOf(sub), en, OnlineSubsWhenNone.ASK, SubtitleAutoPick.Context.PLAYER_START)
        assertEquals(AutoSubsAction.ListEntry(sub), AutoSubsRules.decide(pick, isYoutube = false))
    }

    @Test fun exactModeAddsOnlyHashMatchesAndListsTheRest() {
        val other = sub.copy(hashMatch = false)
        val exact = SubtitleAutoPick.pick(listOf(sub), en, OnlineSubsWhenNone.EXACT, SubtitleAutoPick.Context.PLAYER_START)
        assertEquals(AutoSubsAction.AddQuietly(sub), AutoSubsRules.decide(exact, isYoutube = false))
        val loose = SubtitleAutoPick.pick(listOf(other), en, OnlineSubsWhenNone.EXACT, SubtitleAutoPick.Context.PLAYER_START)
        assertEquals(AutoSubsAction.ListEntry(other), AutoSubsRules.decide(loose, isYoutube = false))
    }
}
