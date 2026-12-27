package com.abhinavxt.debforge.data.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.Resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the user got to in a video. Keyed by the item id (stable across
 * refreshes, namespaced per service), not by URL: debrid links change every
 * time they're unrestricted, which is exactly why external players lose
 * their place with streams.
 *
 * [sourceRef] + [provider] let "Continue watching" get a fresh link later.
 * [showKey] (ReleaseInfo.groupKey) ties episodes to their show.
 */
@Entity(
    tableName = "playback_positions",
    primaryKeys = ["profileId", "itemId"],
    indices = [Index("profileId", "updatedAt")]
)
data class PlaybackEntity(
    /** Whose progress this is. No default: every write names a profile. */
    val profileId: Long,
    val itemId: String,
    val provider: ProviderId,
    val sourceRef: String,
    val filename: String,
    val title: String,
    val showKey: String?,
    val positionMs: Long,
    val durationMs: Long,
    val finished: Boolean,
    val updatedAt: Long,
    /**
     * Torrent / job the file belongs to (v8). Lets "Continue watching" find
     * its subtitles and next episode when the Library hasn't loaded it.
     */
    val parentRef: String? = null
) {
    val resumeEntry: Resume.Entry get() = Resume.Entry(itemId, positionMs, durationMs, finished, updatedAt)
    val progress: Float? get() = Resume.progress(positionMs, durationMs)
}

@Dao
interface PlaybackDao {
    @Upsert
    suspend fun upsert(entity: PlaybackEntity)

    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId AND itemId = :itemId")
    suspend fun get(profileId: Long, itemId: String): PlaybackEntity?

    /** Everything of one profile, newest first; small (one row per video ever played). */
    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId ORDER BY updatedAt DESC")
    fun observeAll(profileId: Long): Flow<List<PlaybackEntity>>

    @Query("DELETE FROM playback_positions WHERE profileId = :profileId AND itemId = :itemId")
    suspend fun delete(profileId: Long, itemId: String)
}

/**
 * Saves positions off the player's lifecycle: a save started in onStop must
 * finish even though the activity is going away.
 */
@Singleton
class PlaybackPositions @Inject constructor(private val dao: PlaybackDao, private val active: ActiveProfile) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The active profile's. */
    suspend fun get(itemId: String): PlaybackEntity? = dao.get(active.current, itemId)

    suspend fun get(profileId: Long, itemId: String): PlaybackEntity? = dao.get(profileId, itemId)

    fun save(entity: PlaybackEntity) {
        scope.launch { runCatching { dao.upsert(entity) } }
    }

    private val _sessionEnds = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A playback session closed, or a file played to its end. */
    val sessionEnds: SharedFlow<Unit> = _sessionEnds.asSharedFlow()

    fun sessionEnded() {
        _sessionEnds.tryEmit(Unit)
    }

    /** Returns once the saves started so far have finished. */
    suspend fun awaitWrites() {
        scope.coroutineContext[Job]?.children?.toList()?.joinAll()
    }

    /** The active profile's; follows a switch. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val all: Flow<List<PlaybackEntity>> = active.id.flatMapLatest { dao.observeAll(it) }

    suspend fun forget(profileId: Long, itemId: String) = dao.delete(profileId, itemId)
}
