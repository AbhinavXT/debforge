package com.abhinavxt.debforge.data.metadata

import com.abhinavxt.debforge.domain.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** What a search for a movie or show needs: its English [name], IMDb id and, for shows, how many seasons it has. */
data class ResolvedTitle(
    val name: String,
    val imdb: String?,
    val year: Int?,
    /** Shows only; null when unknown. */
    val seasons: Int?
)

/** Asks TMDB for a title's [ResolvedTitle]. Answers are kept in memory. */
@Singleton
class TitleLookup @Inject constructor(private val api: TmdbApi) {
    private val cache = ConcurrentHashMap<String, ResolvedTitle>()

    /**
     * Never fails: if TMDB doesn't answer in a few seconds the title goes by [offlineName] with no IMDb id
     * or seasons, and the next call asks again.
     */
    suspend fun resolve(title: TmdbTitle): ResolvedTitle {
        val key = "${title.kind.name}:${title.tmdbId}"
        cache[key]?.let { return it }
        val found = try {
            withTimeoutOrNull(TIMEOUT_MS) { if (title.kind == MediaKind.SHOW) show(title) else movie(title) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return found?.also { cache[key] = it } ?: ResolvedTitle(title.offlineName, null, title.year, null)
    }

    private suspend fun movie(title: TmdbTitle): ResolvedTitle {
        val details = api.movieDetails(title.tmdbId, ENGLISH)
        return ResolvedTitle(
            name = details.title?.takeIf { it.isNotBlank() } ?: title.offlineName,
            imdb = imdbOf(details.imdbId),
            year = yearOf(details.releaseDate) ?: title.year,
            seasons = null
        )
    }

    private suspend fun show(title: TmdbTitle): ResolvedTitle = coroutineScope {
        val ids = async { api.tvExternalIds(title.tmdbId) }
        val details = api.tvDetails(title.tmdbId, ENGLISH)
        ResolvedTitle(
            name = details.name?.takeIf { it.isNotBlank() } ?: title.offlineName,
            imdb = imdbOf(ids.await().imdbId),
            year = yearOf(details.firstAirDate) ?: title.year,
            seasons = details.numberOfSeasons?.takeIf { it > 0 }
        )
    }

    private fun imdbOf(id: String?) = id?.takeIf { it.startsWith("tt") }
    private fun yearOf(date: String?) = date?.take(4)?.toIntOrNull()

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
