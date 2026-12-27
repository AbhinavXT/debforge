package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.data.trakt.TraktRepository
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ReleaseNameParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The player's side of Trakt: start when a file plays, pause when the user
 * pauses, stop when it ends or the player closes. Calls run off the
 * activity's lifecycle (a stop sent from onStop must still go out) and in
 * order, and a repeat of the last state for the same file is skipped. Each
 * profile has its own last state: it is its own Trakt account.
 */
@Singleton
class TraktScrobbler @Inject constructor(private val trakt: TraktRepository) {
    // One at a time as they are queued, so the calls reach [lock] in the order the player made them.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val lock = Mutex()
    private val last = HashMap<Long, Pair<String, TraktRepository.Action>>()

    fun playing(profileId: Long, filename: String, positionMs: Long, durationMs: Long) =
        send(profileId, TraktRepository.Action.START, filename, positionMs, durationMs)

    fun paused(profileId: Long, filename: String, positionMs: Long, durationMs: Long) =
        send(profileId, TraktRepository.Action.PAUSE, filename, positionMs, durationMs)

    fun stopped(profileId: Long, filename: String, positionMs: Long, durationMs: Long) =
        send(profileId, TraktRepository.Action.STOP, filename, positionMs, durationMs)

    /** Returns once the calls queued so far have been made. */
    suspend fun awaitSends() {
        scope.coroutineContext[Job]?.children?.toList()?.joinAll()
    }

    private fun send(profileId: Long, action: TraktRepository.Action, filename: String, positionMs: Long, durationMs: Long) {
        if (filename.isBlank() || durationMs <= 0) return
        scope.launch {
            lock.withLock {
                // Nothing playing on Trakt's side: a pause or stop has nothing to end.
                val prev = last[profileId]
                if (prev == filename to action) return@withLock
                if (action != TraktRepository.Action.START && prev?.first != filename) return@withLock
                if (action == TraktRepository.Action.STOP && prev?.second == TraktRepository.Action.STOP) return@withLock
                val info = ReleaseNameParser.parse(filename)
                if (info.kind == MediaKind.OTHER) return@withLock
                if (trakt.scrobble(profileId, action, info, positionMs, durationMs)) last[profileId] = filename to action
            }
        }
    }
}
