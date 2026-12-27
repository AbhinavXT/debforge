package com.abhinavxt.debforge.data.history

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.profile.ActiveProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One played video or audio track. Same key space as `playback_positions` and
 * AudioResume (download id, provider item id, `ytstream:<id>`, `ytaudio:<id>`),
 * one row per profile and item so a replay moves it to the top. [kind], [origin] and
 * [provider] are plain strings (see [HistoryKind], [HistoryOrigin]; provider is
 * a ProviderId name): persisted values, never rename them.
 */
@Entity(
    tableName = "play_history",
    primaryKeys = ["profileId", "itemId"],
    indices = [Index("profileId", "playedAt")]
)
data class HistoryEntity(
    /** Whose history this is. No default: every write names a profile. */
    val profileId: Long,
    val itemId: String,
    val kind: String,
    val origin: String,
    val provider: String?,
    val sourceRef: String,
    val parentRef: String?,
    val showKey: String?,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val positionMs: Long,
    val durationMs: Long,
    val playedAt: Long,
    /** Times played; a replay adds one. Rows from before v21 count 1. */
    @ColumnInfo(defaultValue = "1") val playCount: Int = 1
)

object HistoryKind {
    const val VIDEO = "VIDEO"
    const val AUDIO = "AUDIO"
}

object HistoryOrigin {
    const val LOCAL = "LOCAL"
    const val CLOUD = "CLOUD"
    const val YOUTUBE = "YOUTUBE"
}

/** Newest rows kept per profile. */
const val HISTORY_LIMIT = 500

/** Under this far in, a play is a mis-tap, not history (unless it reached the end). */
const val HISTORY_MIN_POSITION_MS = 5_000L

fun shouldRecord(positionMs: Long, ended: Boolean): Boolean = ended || positionMs >= HISTORY_MIN_POSITION_MS

/** YouTube when played from a YouTube stream, LOCAL when it plays from a file on the device, else CLOUD. */
fun historyOriginFor(isYouTube: Boolean, isLocalFile: Boolean): String = when {
    isYouTube -> HistoryOrigin.YOUTUBE
    isLocalFile -> HistoryOrigin.LOCAL
    else -> HistoryOrigin.CLOUD
}

@Dao
abstract class HistoryDao {
    @Upsert
    abstract suspend fun upsert(entity: HistoryEntity)

    /** Newest first. */
    @Query("SELECT * FROM play_history WHERE profileId = :profileId ORDER BY playedAt DESC")
    abstract fun observeAll(profileId: Long): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM play_history WHERE profileId = :profileId ORDER BY playedAt DESC")
    abstract suspend fun all(profileId: Long): List<HistoryEntity>

    @Query("SELECT * FROM play_history WHERE profileId = :profileId AND itemId = :itemId")
    abstract suspend fun get(profileId: Long, itemId: String): HistoryEntity?

    @Query("DELETE FROM play_history WHERE profileId = :profileId AND itemId = :itemId")
    abstract suspend fun delete(profileId: Long, itemId: String)

    @Query("DELETE FROM play_history WHERE profileId = :profileId")
    abstract suspend fun clear(profileId: Long)

    /** Deletes everything of the profile but its newest [keep] rows. */
    @Query(
        "DELETE FROM play_history WHERE profileId = :profileId AND itemId NOT IN " +
            "(SELECT itemId FROM play_history WHERE profileId = :profileId ORDER BY playedAt DESC LIMIT :keep)"
    )
    abstract suspend fun prune(profileId: Long, keep: Int = HISTORY_LIMIT)

    /** Upsert and prune together so the table never overshoots. */
    @Transaction
    open suspend fun record(entity: HistoryEntity, countPlay: Boolean = false, keep: Int = HISTORY_LIMIT) {
        // record runs every few seconds while playing: only the call that marks a play start adds to the count.
        upsert(entity.copy(playCount = (get(entity.profileId, entity.itemId)?.playCount ?: 0) + if (countPlay) 1 else 0))
        prune(entity.profileId, keep)
    }

    /** For restore: adds the row unless one at least as new is already there. */
    @Transaction
    open suspend fun insertIfNewer(entity: HistoryEntity, keep: Int = HISTORY_LIMIT) {
        val existing = get(entity.profileId, entity.itemId)
        if (existing == null || existing.playedAt < entity.playedAt) record(entity, keep = keep)
    }

    /** For restore: writes the rows (all of [profileId]) newer than what is stored, then prunes once. Returns how many were written. */
    @Transaction
    open suspend fun mergeFromBackup(profileId: Long, rows: List<HistoryEntity>, keep: Int = HISTORY_LIMIT): Int {
        val local = all(profileId)
        val have = local.associate { it.itemId to it.playedAt }
        val counts = local.associate { it.itemId to it.playCount }
        val written = HashSet<String>()
        val todo = com.abhinavxt.debforge.data.backup.HistoryBackup.toWrite(have, rows, keep)
        todo.forEach { written += it.itemId; upsert(it.copy(playCount = maxOf(it.playCount, counts[it.itemId] ?: 0))) }
        // The count is the higher of the two even when the local row is the newer one (everything else follows the newer row).
        local.associateBy { it.itemId }.let { byId ->
            rows.forEach { r -> byId[r.itemId]?.takeIf { it.itemId !in written && r.playCount > it.playCount }?.let { upsert(it.copy(playCount = r.playCount)) } }
        }
        prune(profileId, keep)
        return todo.count { get(profileId, it.itemId) != null }
    }
}

/**
 * Play history. Writes are fire-and-forget on their own scope (like
 * PlaybackPositions) so a save in onStop finishes after the screen is gone.
 * While history is paused nothing is written at all; clearing still works.
 */
@Singleton
class PlayHistory internal constructor(
    private val dao: HistoryDao,
    private val paused: (Long) -> Flow<Boolean>,
    private val scope: CoroutineScope,
    private val profile: StateFlow<Long>
) {
    @Inject
    constructor(dao: HistoryDao, settings: SettingsStore, active: ActiveProfile) :
        this(dao, settings::historyPausedFlow, CoroutineScope(SupervisorJob() + Dispatchers.IO), active.id)

    /** Writes go through one queue, so two records of the same item land in the order they were made. */
    private val pending = Channel<Write>(Channel.UNLIMITED)

    private sealed interface Write {
        class Record(val entry: HistoryEntity, val countPlay: Boolean) : Write
        class Barrier(val reached: CompletableDeferred<Unit>) : Write
    }

    init {
        scope.launch {
            for (write in pending) {
                when (write) {
                    is Write.Record -> runCatching { if (!paused(write.entry.profileId).first()) dao.record(write.entry, write.countPlay) }
                    is Write.Barrier -> write.reached.complete(Unit)
                }
            }
        }
    }

    /** [countPlay]: this write is the first of a new play, so the play count goes up by one. */
    fun record(entry: HistoryEntity, countPlay: Boolean = false) {
        pending.trySend(Write.Record(entry, countPlay))
    }

    /** Returns once the records made so far are written. */
    suspend fun awaitWrites() {
        val reached = CompletableDeferred<Unit>()
        pending.trySend(Write.Barrier(reached))
        reached.await()
    }

    /** The active profile's; follows a switch. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<List<HistoryEntity>> = profile.flatMapLatest { dao.observeAll(it) }

    /** The active profile's. */
    suspend fun all(): List<HistoryEntity> = dao.all(profile.value)

    suspend fun remove(profileId: Long, itemId: String) = dao.delete(profileId, itemId)

    suspend fun clear(profileId: Long) = dao.clear(profileId)

    suspend fun insertIfNewer(entry: HistoryEntity) = dao.insertIfNewer(entry)
}
