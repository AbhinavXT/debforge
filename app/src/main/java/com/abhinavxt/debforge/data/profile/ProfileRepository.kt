package com.abhinavxt.debforge.data.profile

import android.content.Context
import com.abhinavxt.debforge.data.trakt.TraktRepository
import com.abhinavxt.debforge.data.trakt.TraktStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** A profile as screens see it: without the PIN's hash. */
data class Profile(
    val id: Long,
    /** Blank only for the default profile: show the translated "Default". */
    val name: String,
    val color: Int,
    val locked: Boolean,
    val hasPin: Boolean
) {
    val isDefault: Boolean get() = id == DEFAULT_PROFILE_ID
}

private fun ProfileEntity.toProfile() = Profile(id, name, color, locked, pinHash != null)

@Singleton
class ProfileRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: ProfileDao,
    private val creation: ProfileCreation,
    private val keys: ProfileKeysCleaner,
    private val trakt: TraktRepository,
    private val active: ActiveProfile,
    private val lock: ProfileLock,
    private val unlocker: ProfileUnlocker
) {
    /** Held while the list or the active profile changes, so a profile being removed can't be switched to. */
    internal val changes = Mutex()

    /** The profiles this process has been let into and not left since. Not saved: a restart asks again. */
    private val passed = MutableStateFlow(emptySet<Long>())

    /** Changes whenever a profile is passed or left, for what has to follow [isUnlockedThisSession]. */
    val unlockedIds: StateFlow<Set<Long>> = passed.asStateFlow()

    internal fun unlocked(id: Long) = passed.update { it + id }

    internal fun left(id: Long) = passed.update { it - id }

    /**
     * Whether [id]'s content may be shown without asking, by [profilePassed]; passing is done with
     * [ProfileSwitcher.switchTo]. False for a missing profile. The active profile can be locked and not passed after a restart, so
     * check this before showing anything on a cold start, a widget tap, a share or a link.
     */
    suspend fun isUnlockedThisSession(id: Long): Boolean {
        val profile = dao.get(id) ?: return false
        return profilePassed(id, profile.locked, profile.pinHash != null, passed.value) { !lockNeedsPin() }
    }

    val profiles: Flow<List<Profile>> = dao.observeAll()
        .onStart { dao.ensureDefault() }
        .map { all -> all.map { it.toProfile() } }
        .distinctUntilChanged()

    suspend fun get(id: Long): Profile? = dao.get(id)?.toProfile()

    /** The new profile's id, or null when the device already has [MAX_PROFILES]. */
    suspend fun create(name: String, color: Int): Long? = changes.withLock {
        require(name.isNotBlank()) { "A new profile needs a name" }
        dao.ensureDefault()
        val last = dao.all().maxOfOrNull { it.position } ?: -1
        creation.create(name.trim(), color, last + 1)
    }

    /** False for a blank name (only the default profile may go back to none) or a missing profile. */
    suspend fun rename(id: Long, name: String): Boolean =
        (name.isNotBlank() || id == DEFAULT_PROFILE_ID) && dao.rename(id, name.trim()) > 0

    suspend fun recolor(id: Long, color: Int): Boolean = dao.recolor(id, color) > 0

    suspend fun reorder(ids: List<Long>) = changes.withLock { dao.reorder(ids) }

    /** Whether locking takes a PIN: true on a device without a screen lock. */
    fun lockNeedsPin(): Boolean = !unlocker.available(context)

    /** Whether [id] can be locked here: the default profile can't have a PIN, as nothing could reset it. */
    fun canLock(id: Long): Boolean = id != DEFAULT_PROFILE_ID || !lockNeedsPin()

    /**
     * Locks [id], with [pin] on a device without a screen lock (ignored otherwise). Changing a lock that
     * is there takes [isUnlockedThisSession]. False if refused.
     */
    suspend fun setLock(id: Long, pin: String? = null): Boolean = changes.withLock {
        val profile = dao.get(id) ?: return@withLock false
        if (!isUnlockedThisSession(id)) return@withLock false
        val stored = if (lockNeedsPin()) {
            if (id == DEFAULT_PROFILE_ID || pin == null || !lock.isValid(pin)) return@withLock false
            lock.hash(pin)
        } else null
        // Whoever locks the profile they are in stays in it. Marked before the lock is written, so
        // nothing watching sees the profile locked and not passed in between.
        if (id == active.current) unlocked(id)
        dao.setLock(id, true, stored?.hash, stored?.salt)
        lock.forget(id)
        true
    }

    /** Takes [isUnlockedThisSession]: a profile that was not passed keeps its lock, and can only be removed. */
    suspend fun removeLock(id: Long): Boolean = changes.withLock {
        if (!isUnlockedThisSession(id)) return@withLock false
        dao.setLock(id, false, null, null)
        lock.forget(id)
        true
    }

    /**
     * Removes [id] with its progress, history, watchlist, settings and Trakt sign-in. False for the
     * default or the active profile, and if it could not be done. A locked profile can be removed: that
     * is the way out of a forgotten PIN.
     */
    suspend fun delete(id: Long): Boolean {
        if (!removable(id)) return false
        var signIn: TraktStore.Session? = null
        return try {
            trakt.signOutForRemoval(id) {
                changes.withLock {
                    // It may have been switched to in the meantime.
                    if (!removable(id)) return@withLock false
                    withContext(NonCancellable) {
                        val had = trakt.signIn(id)
                        trakt.forgetSignIn(id)
                        signIn = had
                        keys.clear(id)
                        dao.deleteProfileData(id)
                        left(id)
                        true
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        } finally {
            // The network last, with no lock held: an unreachable Trakt must not hold up a switch. And only
            // for a sign-in that was dropped here, so a profile that stays keeps a working one.
            signIn?.let { withContext(NonCancellable) { trakt.revoke(it) } }
        }
    }

    private suspend fun removable(id: Long) = id != DEFAULT_PROFILE_ID && id != active.current && dao.get(id) != null
}
