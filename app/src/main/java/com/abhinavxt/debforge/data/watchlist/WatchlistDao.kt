package com.abhinavxt.debforge.data.watchlist

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.abhinavxt.debforge.domain.MediaKind
import kotlinx.coroutines.flow.Flow

private const val UNANNOUNCED =
    "state IN ('FOUND', 'ADDED') AND foundHash IS NOT NULL AND (notifiedHash IS NULL OR notifiedHash != foundHash)"

/** [WatchlistEntity.lastError] while an automatic add has not answered yet: not a message, so not shown. */
const val ADD_UNCONFIRMED = ""

@Dao
interface WatchlistDao {

    @Query("SELECT * FROM watchlist WHERE profileId = :profileId ORDER BY addedAt DESC, id DESC")
    fun observe(profileId: Long): Flow<List<WatchlistEntity>>

    @Query("SELECT * FROM watchlist WHERE profileId = :profileId ORDER BY addedAt DESC, id DESC")
    suspend fun all(profileId: Long): List<WatchlistEntity>

    @Query("SELECT * FROM watchlist WHERE id = :id")
    suspend fun get(id: Long): WatchlistEntity?

    @Query("SELECT * FROM watchlist WHERE profileId = :profileId AND kind = :kind AND tmdbId = :tmdbId")
    suspend fun find(profileId: Long, kind: MediaKind, tmdbId: Long): WatchlistEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM watchlist WHERE profileId = :profileId AND kind = :kind AND tmdbId = :tmdbId)")
    fun observeExists(profileId: Long, kind: MediaKind, tmdbId: Long): Flow<Boolean>

    /** Finds the user hasn't been told about yet. */
    @Query("SELECT * FROM watchlist WHERE $UNANNOUNCED ORDER BY foundAt, id")
    suspend fun unannounced(): List<WatchlistEntity>

    @Query("SELECT COUNT(*) FROM watchlist WHERE $UNANNOUNCED")
    suspend fun countUnannounced(): Int

    /** Every profile's row for one title. */
    @Query("SELECT * FROM watchlist WHERE kind = :kind AND tmdbId = :tmdbId")
    suspend fun sameTitle(kind: MediaKind, tmdbId: Long): List<WatchlistEntity>

    /** Every row, of any title or profile, that found this release. */
    @Query("SELECT * FROM watchlist WHERE foundHash = :hash")
    suspend fun withHash(hash: String): List<WatchlistEntity>

    /** Replaces any row with the same id, or the same profile, kind and TMDB id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: WatchlistEntity): Long

    /** Keeps an existing row; returns -1 then. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: WatchlistEntity): Long

    @Query("DELETE FROM watchlist WHERE id = :id")
    suspend fun delete(id: Long)

    /**
     * Wanted rows (all profiles) to check for a release at [now], longest unchecked first: every 6 h
     * for something released in the last 120 days, else every 24 h. Unreleased titles are left out;
     * an unknown release date is checked. After a failed check the wait is doubled.
     */
    @Query(
        "SELECT * FROM watchlist WHERE state = 'WANTED' " +
            "AND (releaseDate IS NULL OR releaseDate <= date(:now / 1000, 'unixepoch')) " +
            "AND lastCheckedAt <= :now - (CASE WHEN releaseDate >= date(:now / 1000, 'unixepoch', '-120 days') " +
            "THEN 21600000 ELSE 86400000 END) " +
            // Twice as long after a failure.
            "* (CASE WHEN lastError IS NULL THEN 1 ELSE 2 END) " +
            "ORDER BY lastCheckedAt, addedAt, id LIMIT :limit"
    )
    suspend fun due(now: Long, limit: Int): List<WatchlistEntity>

    @Query(
        "UPDATE watchlist SET state = 'FOUND', foundTitle = :title, foundHash = :hash, foundMagnet = :magnet, " +
            "foundSize = :size, foundCached = :cached, foundAt = :at, lastCheckedAt = :at, lastError = NULL " +
            "WHERE id = :id AND state = 'WANTED'"
    )
    suspend fun setFound(id: Long, title: String, hash: String?, magnet: String, size: Long?, cached: Boolean, at: Long): Int

    @Query("UPDATE watchlist SET notifiedHash = :hash WHERE id = :id")
    suspend fun setNotified(id: Long, hash: String)

    @Query("UPDATE watchlist SET state = 'ADDED', addedTo = :provider, lastError = NULL WHERE id = :id")
    suspend fun setAdded(id: Long, provider: String)

    @Query("UPDATE watchlist SET lastCheckedAt = :at, lastError = :error WHERE id = :id")
    suspend fun setChecked(id: Long, at: Long, error: String?)

    @Query("SELECT COUNT(*) FROM watchlist WHERE state = 'WANTED'")
    suspend fun countWanted(): Int
}
