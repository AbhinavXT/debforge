package com.abhinavxt.debforge.data.watchlist

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.abhinavxt.debforge.domain.MediaKind

enum class WatchState { WANTED, FOUND, ADDED }

/** A movie or show (TMDB id) a profile wants to watch, and what the release check last found for it. */
@Entity(
    tableName = "watchlist",
    indices = [Index(value = ["profileId", "kind", "tmdbId"], unique = true)]
)
data class WatchlistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileId: Long,
    val tmdbId: Long,
    /** MOVIE or SHOW, never OTHER. */
    val kind: MediaKind,
    val title: String,
    val originalTitle: String?,
    val year: Int?,
    /** ISO date; the first air date for shows. */
    val releaseDate: String?,
    /** TMDB image path, not a full URL. */
    val posterPath: String?,
    /** Stored when added, so checking for releases needs no TMDB call. */
    val imdbId: String?,
    /** Shows: the season wanted. Null for movies. */
    val targetSeason: Int?,
    val addedAt: Long,
    @ColumnInfo(defaultValue = "WANTED") val state: WatchState = WatchState.WANTED,
    @ColumnInfo(defaultValue = "0") val lastCheckedAt: Long = 0,
    val lastError: String? = null,
    val foundTitle: String? = null,
    val foundHash: String? = null,
    val foundMagnet: String? = null,
    val foundSize: Long? = null,
    val foundCached: Boolean? = null,
    val foundAt: Long? = null,
    /** Hash of the release the user was last told about, so each is announced once. */
    val notifiedHash: String? = null,
    /** ProviderId name of the service it was added to. */
    val addedTo: String? = null
)
