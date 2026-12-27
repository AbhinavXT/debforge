package com.abhinavxt.debforge.data.profile

import android.content.Context
import com.abhinavxt.debforge.data.trakt.TraktRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
     * is there takes being in that profile, which means having passed it. False if refused.
     */
    suspend fun setLock(id: Long, pin: String? = null): Boolean = changes.withLock {
        val profile = dao.get(id) ?: return@withLock false
        if (profile.locked && id != active.current) return@withLock false
        val stored = if (lockNeedsPin()) {
            if (id == DEFAULT_PROFILE_ID || pin == null || !lock.isValid(pin)) return@withLock false
            lock.hash(pin)
        } else null
        dao.setLock(id, true, stored?.hash, stored?.salt)
        lock.forget(id)
        true
    }

    /** Only for the active profile: any other keeps its lock, and can only be removed. */
    suspend fun removeLock(id: Long): Boolean = changes.withLock {
        if (id != active.current) return@withLock false
        dao.setLock(id, false, null, null)
        lock.forget(id)
        true
    }

    /**
     * Removes [id] with its progress, history, watchlist, settings and Trakt sign-in. False for the
     * default or the active profile, and if it could not be done. A locked profile can be removed: that
     * is the way out of a forgotten PIN.
     */
    suspend fun delete(id: Long): Boolean = changes.withLock {
        if (id == DEFAULT_PROFILE_ID || id == active.current || dao.get(id) == null) return@withLock false
        withContext(NonCancellable) {
            try {
                trakt.signOutForRemoval(id) { keys.clear(id) }
                dao.deleteProfileData(id)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
        }
    }
}
