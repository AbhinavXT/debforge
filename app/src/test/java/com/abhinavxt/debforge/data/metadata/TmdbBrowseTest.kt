package com.abhinavxt.debforge.data.metadata

import com.abhinavxt.debforge.domain.MediaKind
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Locale

class TmdbBrowseTest {
    private val moshi = Moshi.Builder().build()

    private fun fixture(name: String) = javaClass.getResource("/tmdb/$name")!!.readText()

    private val multi: TmdbSearchResponse<TmdbListItem> = moshi.adapter<TmdbSearchResponse<TmdbListItem>>(
        Types.newParameterizedType(TmdbSearchResponse::class.java, TmdbListItem::class.java)
    ).fromJson(fixture("multi.json"))!!

    @Test fun listEntriesBecomeTitlesAndPeopleAreDropped() {
        assertEquals(3, multi.totalPages)
        val titles = multi.results!!.mapNotNull { TmdbTitle.of(it) }
        assertEquals(listOf("Dune: Part Two", "The Bear", "Unannounced"), titles.map { it.title })
        val (dune, bear, unannounced) = titles
        assertEquals(listOf(MediaKind.MOVIE, 2024, "2024-02-27", "/dune.jpg"), listOf(dune.kind, dune.year, dune.releaseDate, dune.posterPath))
        assertEquals(listOf(MediaKind.SHOW, 2022, "2022-06-23"), listOf(bear.kind, bear.year, bear.releaseDate))
        assertNull(bear.overview)
        assertNull(unannounced.releaseDate)
        assertNull(unannounced.year)
    }

    @Test fun detailsParse() {
        val movie = moshi.adapter(TmdbMovieDetails::class.java).fromJson(fixture("movie.json"))!!
        assertEquals(listOf("tt15239678", "2024-02-27", 167), listOf(movie.imdbId, movie.releaseDate, movie.runtime))
        val tv = moshi.adapter(TmdbTvDetails::class.java).fromJson(fixture("tv.json"))!!
        assertEquals(listOf("The Bear", "2022-06-23", "Returning Series", 4), listOf(tv.name, tv.firstAirDate, tv.status, tv.numberOfSeasons))
        assertNull(tv.nextEpisode)
    }

    private val calls = mutableListOf<String>()

    // A suspend function may simply return its value, so a proxy is enough of a TmdbApi.
    private val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TmdbApi::class.java)) { _, method, _ ->
        calls += method.name
        multi
    } as TmdbApi

    @Test fun noKeyMeansNoRequests() = runBlocking {
        val repo = TmdbBrowseRepository(api, flowOf(false), { Locale.US }, { 0L })
        assertEquals(TmdbPage.EMPTY, repo.page(TmdbList.POPULAR_MOVIES))
        assertEquals(TmdbPage.EMPTY, repo.search("dune"))
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun pagesAreCachedForSixHours() = runBlocking {
        var now = 0L
        val repo = TmdbBrowseRepository(api, flowOf(true), { Locale.US }, { now })
        repo.page(TmdbList.POPULAR_MOVIES)
        now = 6L * 60 * 60 * 1000 - 1
        repo.page(TmdbList.POPULAR_MOVIES)
        assertEquals(1, calls.size)
        repo.page(TmdbList.POPULAR_MOVIES, 2)
        now += 1
        repo.page(TmdbList.POPULAR_MOVIES)
        assertEquals(3, calls.size)
    }
}
