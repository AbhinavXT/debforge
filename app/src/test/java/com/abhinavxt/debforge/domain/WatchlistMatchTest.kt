package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.domain.WatchlistMatch.Wanted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchlistMatchTest {

    private val gb = 1024L * 1024 * 1024

    private fun result(title: String, size: Long = 6 * gb, seeders: Int? = 10, cached: Boolean? = null, preferred: Int = 0) =
        SearchResult(title, title, "magnet:?$title", size, seeders, null, null, cached, null, preferred = preferred)

    private fun matches(wanted: Wanted, title: String, size: Long = 6 * gb) =
        WatchlistMatch.candidates(wanted, listOf(result(title, size))).isNotEmpty()

    private val dune = Wanted(MediaKind.MOVIE, "Dune: Part Two", year = 2024)
    private val bear = Wanted(MediaKind.SHOW, "The Bear", year = 2022)

    @Test
    fun movieByTitleAndYearWithinOne() {
        assertTrue(matches(dune, "Dune.Part.Two.2024.1080p.WEB-DL.x264-GRP"))
        assertTrue(matches(dune, "Dune Part Two (2025) 1080p"))
        assertTrue(matches(dune, "Dune.Part.Two.2023.2160p"))
        assertFalse(matches(dune, "Dune.Part.Two.2026.1080p"))
        assertFalse(matches(dune, "Dune.Part.Two.1080p.WEB-DL"))
        assertFalse(matches(dune, "Dune.2024.1080p"))
        assertFalse(matches(dune.copy(year = null), "Dune.Part.Two.2024.1080p"))
    }

    @Test
    fun remakeOfAnotherYearIsNotTaken() {
        val wanted = Wanted(MediaKind.MOVIE, "Nosferatu", year = 2024)
        assertFalse(matches(wanted, "Nosferatu.1922.1080p.BluRay"))
        assertFalse(matches(wanted, "Nosferatu.1979.1080p.BluRay"))
        assertTrue(matches(wanted, "Nosferatu.2024.1080p.BluRay"))
    }

    @Test
    fun originalTitleApostrophesAndWordsTheParserCutsAt() {
        val spirited = Wanted(MediaKind.MOVIE, "Spirited Away", "Sen to Chihiro no Kamikakushi", 2001)
        assertTrue(matches(spirited, "Sen.to.Chihiro.no.Kamikakushi.2001.1080p.BluRay"))
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Schindler's List", year = 1993), "Schindlers.List.1993.1080p"))
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Madame Web", year = 2024), "Madame.Web.2024.1080p"))
    }

    @Test
    fun andSignsAndAccentsDontMatter() {
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Fast & Furious", year = 2009), "Fast.and.Furious.2009.1080p"))
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Fast and Furious", year = 2009), "Fast.&.Furious.2009.1080p"))
        assertTrue(matches(Wanted(MediaKind.SHOW, "Shōgun", year = 2024), "Shogun.S01.1080p"))
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Amelie", year = 2001), "Amélie.2001.1080p"))
        assertFalse(matches(Wanted(MediaKind.MOVIE, "की", year = 2001), "का.2001.1080p"))
    }

    @Test
    fun aTitleTheParserCutsShortIsNotAnotherMovie() {
        assertFalse(matches(Wanted(MediaKind.MOVIE, "Madame", year = 2024), "Madame.Web.2024.1080p"))
    }

    @Test
    fun completeSeasonWordingAndExtras() {
        assertTrue(matches(bear, "The.Bear.Complete.Season.1.1080p"))
        assertFalse(matches(bear, "The.Bear.S01.Extras.1080p"))
        assertFalse(matches(bear, "The.Bear.Season.1.Featurettes.1080p"))
    }

    @Test
    fun editionTagsBeforeTheYear() {
        val oppenheimer = Wanted(MediaKind.MOVIE, "Oppenheimer", year = 2023)
        listOf(
            "IMAX", "Extended", "Extended.Cut", "Unrated", "PROPER", "REPACK", "Remastered", "Directors.Cut",
            "Director's.Cut", "Theatrical", "Theatrical.Cut", "Extended.Version", "Ultimate.Cut", "IMAX.Enhanced", "WEB-DL", "WEBRip", "IMAX.REPACK", "(Extended)"
        ).forEach { assertTrue(it, matches(oppenheimer, "Oppenheimer.$it.2023.2160p")) }
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Aliens", year = 1986), "Aliens.Extended.1986.1080p"))
        assertTrue(matches(dune, "Dune.Part.Two.IMAX.2024.1080p"))
        assertFalse(matches(Wanted(MediaKind.MOVIE, "Madame", year = 2024), "Madame.Web.2024.1080p"))
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Madame Web", year = 2024), "Madame.Web.IMAX.2024.1080p"))
    }

    @Test
    fun packsWithExtras() {
        assertTrue(matches(bear, "The.Bear.Complete+Extras.1080p"))
        assertTrue(matches(bear, "The Bear S01 1080p (BluRay + Extras)"))
        assertTrue(matches(bear, "The.Bear.S01.Complete.+.Extras.1080p"))
        assertFalse(matches(bear, "The.Bear.S01.Extras.1080p"))
        assertFalse(matches(bear, "The.Bear.Complete.Extras.Only.1080p"))
    }

    @Test
    fun packsOfOnlyExtrasAreNotTaken() {
        listOf("S01.Specials+Extras", "S01 Bloopers & Extras", "S01.Specials", "Complete.Bloopers.and.Extras").forEach {
            assertFalse(it, matches(bear, "The.Bear.$it.1080p"))
        }
        listOf("S01 (Extras Included)", "S01 + Specials + Extras", "Complete.Extras.Included").forEach {
            assertTrue(it, matches(bear, "The.Bear.$it.1080p"))
        }
    }

    @Test
    fun aBareWebBeforeTheYearIsPartOfTheName() {
        assertFalse(matches(Wanted(MediaKind.MOVIE, "Madame", year = 2024), "Madame.WEB.2024.1080p"))
        assertTrue(matches(Wanted(MediaKind.MOVIE, "Madame Web", year = 2024), "Madame.WEB.2024.1080p"))
    }

    @Test
    fun samplesAndSizes() {
        assertFalse(matches(dune, "Dune.Part.Two.2024.1080p.Sample"))
        assertFalse(matches(dune, "Dune.Part.Two.2024.1080p", size = 200L * 1024 * 1024))
        assertFalse(matches(dune.copy(maxBytes = 5 * gb), "Dune.Part.Two.2024.1080p"))
        assertTrue(matches(dune.copy(maxBytes = 7 * gb), "Dune.Part.Two.2024.1080p"))
    }

    @Test
    fun qualityFloor() {
        assertFalse(matches(dune, "Dune.Part.Two.2024.720p"))
        assertFalse(matches(dune, "Dune.Part.Two.2024.WEBRip"))
        assertTrue(matches(dune, "Dune.Part.Two.2024.2160p"))
        assertTrue(matches(dune.copy(minQuality = SearchQuality.ANY), "Dune.Part.Two.2024.WEBRip"))
    }

    @Test
    fun wholePacksOfTheWantedSeasonOnly() {
        assertTrue(matches(bear, "The.Bear.S01.1080p.WEB-DL"))
        assertTrue(matches(bear, "The Bear Season 1 1080p"))
        assertTrue(matches(bear, "The.Bear.2022.S01.COMPLETE.1080p"))
        assertTrue(matches(bear, "The.Bear.The.Complete.Series.1080p"))
        assertFalse(matches(bear, "The.Bear.S02.1080p"))
        assertFalse(matches(bear, "The.Bear.S02.COMPLETE.1080p"))
        assertFalse(matches(bear, "The.Bear.S01E01.1080p"))
        assertFalse(matches(bear, "The.Bear.S01.E01.1080p"))
        assertFalse(matches(bear, "The.Bear.1999.S01.1080p"))
        assertFalse(matches(bear, "The.Bear.and.the.Dragon.S01.1080p"))
        assertTrue(matches(bear.copy(season = 2), "The.Bear.S02.1080p"))
        assertTrue(WatchlistMatch.isCompletePack("The Bear Complete 1080p"))
        assertFalse(WatchlistMatch.isCompletePack("The.Bear.S02.Complete"))
    }

    @Test
    fun cachedThenWantedResolutionThenWordsThenSeeders() {
        val uhd = result("Dune.Part.Two.2024.2160p", seeders = 500)
        val plain = result("Dune.Part.Two.2024.1080p.A", seeders = 100)
        val liked = result("Dune.Part.Two.2024.1080p.B", seeders = 5, preferred = 1)
        val cached = result("Dune.Part.Two.2024.2160p.C", seeders = 0, cached = true)
        assertEquals(cached, WatchlistMatch.pick(dune, listOf(uhd, plain, liked, cached)))
        assertEquals(liked, WatchlistMatch.pick(dune, listOf(uhd, plain, liked)))
        assertEquals(plain, WatchlistMatch.pick(dune, listOf(uhd, plain)))
        assertNull(WatchlistMatch.pick(dune, listOf(result("Dune.Part.Two.2024.1080p", seeders = 0))))
    }
}
