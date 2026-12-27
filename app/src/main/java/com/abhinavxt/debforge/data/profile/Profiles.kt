package com.abhinavxt.debforge.data.profile

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** The one profile every install has; it can be renamed but never deleted. */
const val DEFAULT_PROFILE_ID = 1L

/**
 * One viewer. Watch progress, history and the watchlist carry its [id], which is never reused.
 * A blank [name] is shown as the translated "Default".
 */
@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Index into the profile colour palette. */
    val color: Int,
    val locked: Boolean,
    val position: Int,
    val createdAt: Long,
    /** Salted hash of the PIN, for devices without a screen lock. Never the PIN itself. */
    val pinHash: String? = null,
    val pinSalt: String? = null
)

/** Creates [DEFAULT_PROFILE_ID] unless it is there: run on a fresh install and by the upgrade. */
fun insertDefaultProfile(db: SupportSQLiteDatabase) {
    db.execSQL(
        "INSERT OR IGNORE INTO `profiles` (`id`, `name`, `color`, `locked`, `position`, `createdAt`) VALUES (?, '', 0, 0, 0, ?)",
        arrayOf<Any>(DEFAULT_PROFILE_ID, System.currentTimeMillis())
    )
}

@Dao
abstract class ProfileDao {
    @Insert
    abstract suspend fun insert(profile: ProfileEntity): Long

    @Query("SELECT * FROM profiles WHERE id = :id")
    abstract suspend fun get(id: Long): ProfileEntity?

    @Query("SELECT * FROM profiles ORDER BY position, id")
    abstract fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles ORDER BY position, id")
    abstract suspend fun all(): List<ProfileEntity>

    /**
     * The id of the profile called [profile].name, ignoring case, else of a new one made from it. A blank
     * name means the default profile. [profile].id is ignored: a new profile gets an id of its own.
     */
    @Transaction
    open suspend fun findOrInsert(profile: ProfileEntity): Long {
        val name = profile.name.trim()
        if (name.isEmpty()) return DEFAULT_PROFILE_ID
        val here = all()
        return here.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }?.id
            ?: insert(profile.copy(id = 0, name = name, position = (here.maxOfOrNull { it.position } ?: -1) + 1))
    }

    @Query("DELETE FROM playback_positions WHERE profileId = :id")
    protected abstract suspend fun deletePositions(id: Long)

    @Query("DELETE FROM play_history WHERE profileId = :id")
    protected abstract suspend fun deleteHistory(id: Long)

    @Query("DELETE FROM watchlist WHERE profileId = :id")
    protected abstract suspend fun deleteWatchlist(id: Long)

    @Query("DELETE FROM profiles WHERE id = :id")
    protected abstract suspend fun deleteRow(id: Long)

    /** Removes the profile and everything stored under it. The caller decides which profiles may go. */
    @Transaction
    open suspend fun deleteProfileData(id: Long) {
        deletePositions(id)
        deleteHistory(id)
        deleteWatchlist(id)
        deleteRow(id)
    }
}
