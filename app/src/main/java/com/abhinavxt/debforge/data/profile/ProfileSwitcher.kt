package com.abhinavxt.debforge.data.profile

import android.app.Activity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SwitchResult {
    /** The profile asked for is now the active one. */
    data object Switched : SwitchResult

    /** Ask for the PIN (again, if one was given too early to be checked) and call again with it; [waitMs] is how long until a try is taken. */
    data class PinRequired(val waitMs: Long) : SwitchResult

    /** The PIN was not taken; [waitMs] is how long until the next try is. */
    data class WrongPin(val waitMs: Long) : SwitchResult

    /** The screen lock prompt was dismissed or failed. */
    data object Cancelled : SwitchResult

    data object NotFound : SwitchResult

    /**
     * The profile is locked and has no PIN, and the device has no screen lock to ask for: it stays shut
     * until there is one again. It can still be removed from another profile.
     */
    data object LockUnavailable : SwitchResult

    /** Playback could not be stopped, or the lock kept changing while it was asked for: the profile was not changed. */
    data object Failed : SwitchResult
}

/** The one way to change the active profile. */
@Singleton
class ProfileSwitcher @Inject constructor(
    private val profiles: ProfileRepository,
    private val dao: ProfileDao,
    private val active: ActiveProfile,
    private val lock: ProfileLock,
    private val unlocker: ProfileUnlocker,
    private val surroundings: SwitchSurroundings
) {
    /** True when switching to [id] means asking for its PIN; false too when it can't be opened at all. */
    suspend fun requiresPin(id: Long): Boolean {
        val profile = dao.get(id) ?: return false
        return profile.locked && profile.pinHash != null && profiles.lockNeedsPin()
    }

    suspend fun verifyPin(id: Long, pin: String): PinResult = lock.verify(id, pin)

    /**
     * Makes [id] the active profile, unlocking it first: with the screen lock where there is one, else
     * with [pin]. Also the call for picking the already active profile on a locked start, where nothing
     * but the unlocking happens. Every result other than [SwitchResult.Switched] leaves things as they were.
     */
    suspend fun switchTo(id: Long, activity: Activity, pin: String? = null): SwitchResult {
        repeat(LOCK_TRIES) { attempt(id, activity, pin)?.let { return it } }
        return SwitchResult.Failed
    }

    /** One try at [switchTo]; null when the lock changed while it was being asked for. */
    private suspend fun attempt(id: Long, activity: Activity, pin: String?): SwitchResult? {
        val profile = dao.get(id) ?: return SwitchResult.NotFound
        if (profile.locked) {
            if (unlocker.available(activity)) {
                if (!unlocker.takeRecentPass() && !unlocker.authenticate(activity)) return SwitchResult.Cancelled
            } else if (profile.pinHash != null) {
                if (pin == null) return SwitchResult.PinRequired(lock.waitMs(id))
                when (val checked = lock.verify(id, pin)) {
                    PinResult.Correct -> Unit
                    is PinResult.Wrong -> return SwitchResult.WrongPin(checked.waitMs)
                    // Never checked, so not wrong: the wait is shown again.
                    is PinResult.Wait -> return SwitchResult.PinRequired(checked.waitMs)
                }
            } else if (id != DEFAULT_PROFILE_ID) {
                return SwitchResult.LockUnavailable
            }
            // The default profile opens even so: it is the way back in, as nothing can remove it.
        }
        return profiles.changes.withLock {
            val now = dao.get(id) ?: return@withLock SwitchResult.NotFound
            // Locked, or given another PIN, since it was checked above: ask for what is there now.
            if (now.locked && (!profile.locked || now.pinHash != profile.pinHash)) return@withLock null
            val previous = active.current
            if (id == previous) {
                profiles.unlocked(id)
                return@withLock SwitchResult.Switched
            }
            // Not cancellable: a screen going away must not leave playback stopped and the switch undone.
            // Main.immediate: nothing on Main runs between the end of the stop and the new id.
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                try {
                    surroundings.stopPlayback()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withContext SwitchResult.Failed
                }
                // In this order: whoever sees the new id already sees it passed.
                profiles.unlocked(id)
                active.set(id)
                profiles.left(previous)
                surroundings.changedTo(id)
                SwitchResult.Switched
            }
        } // a retry asks outside the lock: asking can take long
    }

    private companion object {
        const val LOCK_TRIES = 3
    }
}
