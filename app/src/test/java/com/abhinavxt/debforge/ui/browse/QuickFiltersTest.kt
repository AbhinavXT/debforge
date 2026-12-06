package com.abhinavxt.debforge.ui.browse

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.ui.browse.QuickFilter.MOVIES
import com.abhinavxt.debforge.ui.browse.QuickFilter.SHOWS
import com.abhinavxt.debforge.ui.browse.QuickFilter.UHD
import com.abhinavxt.debforge.ui.browse.QuickFilter.UNWATCHED
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickFiltersTest {
    private fun item(name: String) = DownloadItem(
        id = name, provider = ProviderId.TORBOX, filename = name, sourceRef = name, downloadUrl = null,
        host = "", filesize = 1, maxConnections = 1, addedAt = null
    )

    private val movie4k = item("Dune.2021.2160p.BluRay.mkv")
    private val movieHd = item("Heat.1995.1080p.BluRay.mkv")
    private val ep1 = item("The.Bear.S01E01.1080p.WEB-DL.mkv")
    private val ep24k = item("The.Bear.S01E02.2160p.WEB-DL.mkv")
    private val doc = item("notes.txt")
    private val all = listOf(movie4k, movieHd, ep1, ep24k, doc)
    private val parsed = all.associate { it.id to ReleaseNameParser.parse(it.filename) }

    private fun run(filters: Set<QuickFilter>, watched: Set<String> = emptySet()) =
        applyQuickFilters(all, parsed, filters) { i, _ -> i.id in watched }

    @Test fun noFiltersKeepsEverything() = assertEquals(all, run(emptySet()))

    @Test fun moviesOnly() = assertEquals(listOf(movie4k, movieHd), run(setOf(MOVIES)))

    @Test fun showsOnly() = assertEquals(listOf(ep1, ep24k), run(setOf(SHOWS)))

    @Test fun fourKCombinesWithAnd() {
        assertEquals(listOf(movie4k, ep24k), run(setOf(UHD)))
        assertEquals(listOf(ep24k), run(setOf(SHOWS, UHD)))
    }

    @Test fun unwatchedDropsWatchedFiles() =
        assertEquals(listOf(ep24k), run(setOf(SHOWS, UNWATCHED), watched = setOf(ep1.id)))

    @Test fun moviesAndShowsExcludeEachOther() {
        assertEquals(setOf(SHOWS), setOf(MOVIES).toggled(SHOWS))
        assertEquals(setOf(MOVIES, UHD), setOf(SHOWS, UHD).toggled(MOVIES))
    }

    @Test fun togglingTwiceClears() = assertEquals(emptySet<QuickFilter>(), emptySet<QuickFilter>().toggled(UHD).toggled(UHD))

    @Test fun nothingMatchingGivesEmpty() = assertEquals(emptyList<DownloadItem>(), run(setOf(MOVIES, SHOWS)))

    // A 24-episode show is one tile: many files must not count as a filled screen.
    @Test fun fillCountsTilesNotFiles() {
        assertEquals(true, needsFillPage(hasItems = true, canLoadMore = true, visibleEmpty = false, filtering = true, tiles = 1))
        assertEquals(false, needsFillPage(true, true, false, true, FILTER_FILL_TILES))
    }

    @Test fun fillStopsAtEndErrorOrWhileLoading() =
        assertEquals(false, needsFillPage(true, canLoadMore = false, visibleEmpty = true, filtering = true, tiles = 0))

    @Test fun noFilterOnlyFillsWhenEmpty() {
        assertEquals(false, needsFillPage(true, true, false, false, 2))
        assertEquals(true, needsFillPage(true, true, true, false, 0))
    }

    @Test fun fileTypeByExtension() {
        assertEquals(QuickFilter.VIDEO, fileTypeOf("A.B.MKV"))
        assertEquals(QuickFilter.AUDIO, fileTypeOf("song.flac"))
        assertEquals(QuickFilter.ARCHIVES, fileTypeOf("pack.part.rar"))
        assertEquals(QuickFilter.OTHER, fileTypeOf("notes.txt"))
        assertEquals(null, fileTypeOf("noext"))
        assertEquals(null, fileTypeOf("Movie.2024.1080p"))
        assertEquals(null, fileTypeOf("Show.S01.x264-GRP"))
        assertEquals(null, fileTypeOf("Show.S01"))
        assertEquals(QuickFilter.VIDEO, fileTypeOf("Movie.2024.1080p.MKV"))
        assertEquals(QuickFilter.ARCHIVES, fileTypeOf("pack.r00"))
        assertEquals(QuickFilter.ARCHIVES, fileTypeOf("pack.R42"))
        assertEquals(QuickFilter.ARCHIVES, fileTypeOf("pack.7z.001"))
    }

    @Test fun typeChipsFilterAndWiden() {
        val song = item("a.mp3")
        val zip = item("b.zip")
        val mixed = listOf(movie4k, song, zip, doc)
        val p = mixed.associate { it.id to ReleaseNameParser.parse(it.filename) }
        fun go(f: Set<QuickFilter>) = applyQuickFilters(mixed, p, f) { _, _ -> false }
        assertEquals(listOf(movie4k), go(setOf(QuickFilter.VIDEO)))
        assertEquals(listOf(song), go(setOf(QuickFilter.AUDIO)))
        assertEquals(listOf(zip), go(setOf(QuickFilter.ARCHIVES)))
        assertEquals(listOf(doc), go(setOf(QuickFilter.OTHER)))
        assertEquals(listOf(movie4k, song), go(setOf(QuickFilter.VIDEO, QuickFilter.AUDIO)))
        assertEquals(listOf(movie4k), go(setOf(QuickFilter.VIDEO, MOVIES, UHD)))
        assertEquals(emptyList<DownloadItem>(), go(setOf(QuickFilter.AUDIO, MOVIES)))
        val unknown = item("Some.Torrent.2024.1080p")
        val q = listOf(unknown, song).associate { it.id to ReleaseNameParser.parse(it.filename) }
        assertEquals(listOf(unknown, song), applyQuickFilters(listOf(unknown, song), q, setOf(QuickFilter.AUDIO)) { _, _ -> false })
        assertEquals(listOf(unknown), applyQuickFilters(listOf(unknown, song), q, setOf(QuickFilter.VIDEO)) { _, _ -> false })
    }
}
