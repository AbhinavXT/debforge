package com.abhinavxt.debforge.data.watchlist

import android.content.Context
import com.abhinavxt.debforge.data.follow.FollowStore
import com.abhinavxt.debforge.data.metadata.ENGLISH
import com.abhinavxt.debforge.data.metadata.offlineName
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.download.follow.FollowJobService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WatchlistRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: WatchlistDao,
    private val api: TmdbApi,
    private val follows: FollowStore
) {
    private val lock = Mutex()

    fun observe(profileId: Long): Flow<List<WatchlistEntity>> = dao.observe(profileId)

    fun isWanted(profileId: Long, kind: MediaKind, tmdbId: Long): Flow<Boolean> = dao.observeExists(profileId, kind, tmdbId)

    /** Adds [title] to the profile's watchlist, or takes it off. True when it is on the list afterwards. */
    suspend fun toggle(profileId: Long, title: TmdbTitle): Boolean {
        val removed = lock.withLock {
            dao.find(profileId, title.kind, title.tmdbId)?.also { dao.delete(it.id) } != null
        }
        // TMDB is asked outside the lock: a slow lookup must not hold up other titles.
        if (!removed) {
            val row = row(profileId, title)
            lock.withLock { dao.insertIfAbsent(row) }
        }
        val added = !removed
        syncJob()
        return added
    }

    suspend fun remove(id: Long) {
        dao.delete(id)
        syncJob()
    }

    // A failed lookup still adds the title: matching then goes by name and year.
    private suspend fun row(profileId: Long, title: TmdbTitle): WatchlistEntity {
        val show = title.kind == MediaKind.SHOW
        var imdbId: String? = null
        var releaseDate = title.releaseDate
        var originalTitle = title.originalTitle
        // Stored in English: searching and matching releases go by it.
        var name: String? = null
        if (show) {
            attempt { api.tvDetails(title.tmdbId, ENGLISH) }?.let {
                name = it.name
                releaseDate = it.firstAirDate?.takeIf(String::isNotBlank) ?: releaseDate
                originalTitle = it.originalName ?: originalTitle
            }
            imdbId = attempt { api.tvExternalIds(title.tmdbId) }?.imdbId
        } else {
            attempt { api.movieDetails(title.tmdbId, ENGLISH) }?.let {
                name = it.title
                releaseDate = it.releaseDate?.takeIf(String::isNotBlank) ?: releaseDate
                originalTitle = it.originalTitle ?: originalTitle
                imdbId = it.imdbId
            }
        }
        return WatchlistEntity(
            profileId = profileId,
            tmdbId = title.tmdbId,
            kind = title.kind,
            title = name?.takeIf(String::isNotBlank) ?: title.offlineName,
            originalTitle = originalTitle,
            year = releaseDate?.take(4)?.toIntOrNull() ?: title.year,
            releaseDate = releaseDate,
            posterPath = title.posterPath,
            imdbId = imdbId?.takeIf { it.startsWith("tt") },
            targetSeason = if (show) 1 else null,
            addedAt = System.currentTimeMillis()
        )
    }

    private suspend fun <T> attempt(call: suspend () -> T): T? = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun syncJob() {
        FollowJobService.sync(context, follows.all().isNotEmpty())
    }
}
