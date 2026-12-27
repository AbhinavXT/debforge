package com.abhinavxt.debforge.data.metadata

import com.abhinavxt.debforge.domain.MediaKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** A movie or show as TMDB lists it. Image fields are TMDB paths: see [TmdbApi.posterUrl]. */
data class TmdbTitle(
    val tmdbId: Long,
    /** MOVIE or SHOW. */
    val kind: MediaKind,
    val title: String,
    val originalTitle: String?,
    val year: Int?,
    val releaseDate: String?,
    val posterPath: String?,
    val backdropPath: String?,
    val overview: String?
) {
    companion object {
        /** Null for people and nameless entries. [fallback] is the kind for lists that send no `media_type`. */
        fun of(item: TmdbListItem, fallback: MediaKind? = null): TmdbTitle? {
            val kind = when (item.mediaType) {
                "movie" -> MediaKind.MOVIE
                "tv" -> MediaKind.SHOW
                null -> fallback ?: return null
                else -> return null
            }
            val movie = kind == MediaKind.MOVIE
            val title = (if (movie) item.title else item.name)?.takeIf { it.isNotBlank() } ?: return null
            val date = (if (movie) item.releaseDate else item.firstAirDate)?.takeIf { it.isNotBlank() }
            return TmdbTitle(
                tmdbId = item.id,
                kind = kind,
                title = title,
                originalTitle = (if (movie) item.originalTitle else item.originalName)?.takeIf { it.isNotBlank() },
                year = date?.take(4)?.toIntOrNull(),
                releaseDate = date,
                posterPath = item.posterPath,
                backdropPath = item.backdropPath,
                overview = item.overview?.takeIf { it.isNotBlank() }
            )
        }
    }
}

enum class TmdbList { TRENDING_MOVIES, TRENDING_SHOWS, POPULAR_MOVIES, POPULAR_SHOWS, UPCOMING_MOVIES, ON_THE_AIR }

data class TmdbPage(val items: List<TmdbTitle>, val totalPages: Int) {
    companion object {
        val EMPTY = TmdbPage(emptyList(), 0)
    }
}

/**
 * TMDB lists and search for Discover. Without a TMDB key every call returns an empty page and
 * nothing is requested. Network and HTTP failures are thrown.
 */
@Singleton
class TmdbBrowseRepository internal constructor(
    private val api: TmdbApi,
    private val enabled: Flow<Boolean>,
    private val locale: () -> Locale,
    private val now: () -> Long
) {
    @Inject
    constructor(api: TmdbApi, metadata: MetadataRepository) :
        this(api, metadata.enabled, Locale::getDefault, System::currentTimeMillis)

    private data class Key(val list: TmdbList, val page: Int, val language: String, val region: String?)
    private data class Cached(val at: Long, val page: TmdbPage)

    private val cache = ConcurrentHashMap<Key, Cached>()
    private val gate = Semaphore(MAX_PARALLEL)

    suspend fun page(list: TmdbList, page: Int = 1): TmdbPage {
        if (!enabled.first()) return TmdbPage.EMPTY
        val current = locale()
        val key = Key(list, page, current.toLanguageTag(), current.country.takeIf { it.isNotBlank() })
        fresh(key)?.let { return it }
        return gate.withPermit {
            // Someone may have loaded it while this call waited.
            fresh(key) ?: load(key).also { cache[key] = Cached(now(), it) }
        }
    }

    /** Movies and shows matching [query] (not cached). */
    suspend fun search(query: String, page: Int = 1): TmdbPage {
        if (query.isBlank() || !enabled.first()) return TmdbPage.EMPTY
        return gate.withPermit { api.searchMulti(query.trim(), page, locale().toLanguageTag()).toPage(null) }
    }

    private fun fresh(key: Key): TmdbPage? = cache[key]?.takeIf { now() - it.at < TTL_MS }?.page

    private suspend fun load(key: Key): TmdbPage {
        val (list, page, language, region) = key
        return when (list) {
            TmdbList.TRENDING_MOVIES -> api.trending("movie", page, language).toPage(MediaKind.MOVIE)
            TmdbList.TRENDING_SHOWS -> api.trending("tv", page, language).toPage(MediaKind.SHOW)
            TmdbList.POPULAR_MOVIES -> api.popularMovies(page, language, region).toPage(MediaKind.MOVIE)
            TmdbList.POPULAR_SHOWS -> api.popularShows(page, language).toPage(MediaKind.SHOW)
            TmdbList.UPCOMING_MOVIES -> api.upcomingMovies(page, language, region).toPage(MediaKind.MOVIE)
            TmdbList.ON_THE_AIR -> api.onTheAirShows(page, language).toPage(MediaKind.SHOW)
        }
    }

    private fun TmdbSearchResponse<TmdbListItem>.toPage(fallback: MediaKind?) =
        TmdbPage(results.orEmpty().mapNotNull { TmdbTitle.of(it, fallback) }, totalPages ?: 1)

    private companion object {
        const val MAX_PARALLEL = 4
        const val TTL_MS = 6L * 60 * 60 * 1000
    }
}
