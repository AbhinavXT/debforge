package com.abhinavxt.debforge.ui.discover

import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.SearchKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WatchlistSearchRequestTest {
    private fun row(kind: MediaKind, imdb: String?) = WatchlistEntity(
        profileId = 1, tmdbId = 42, kind = kind, title = "The Title", originalTitle = "Original",
        year = 2024, releaseDate = "2024-01-02", posterPath = "/p.jpg", imdbId = imdb,
        targetSeason = null, addedAt = 0
    )

    @Test fun `a movie row is searched as that title with its stored imdb id`() {
        val request = row(MediaKind.MOVIE, "tt123").searchRequest()
        assertEquals("The Title", request.query)
        assertEquals(SearchKind.MOVIE, request.kind)
        assertEquals("tt123", request.imdb)
        assertEquals(42L, request.title?.tmdbId)
        assertEquals("/p.jpg", request.title?.posterPath)
        assertEquals(2024, request.title?.year)
    }

    @Test fun `a show row without an imdb id still carries the title`() {
        val request = row(MediaKind.SHOW, null).searchRequest()
        assertEquals(SearchKind.SHOW, request.kind)
        assertEquals(MediaKind.SHOW, request.title?.kind)
        assertNull(request.imdb)
    }
}
