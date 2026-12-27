package com.abhinavxt.debforge.data.profile

import android.content.Context
import android.os.StrictMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether a profile's content may be shown or resumed: the one rule for the picker's gate, the app's
 * screens and everything outside them (car, widgets, tile, media keys). It has no lock, or it was passed
 * since the start, or it is the default one with a lock that cannot be asked for (the screen lock is
 * gone): nothing can remove that profile, so it stays the way back in.
 */
fun profilePassed(id: Long, locked: Boolean, hasPin: Boolean, unlocked: Set<Long>, screenLock: () -> Boolean): Boolean =
    !locked || id in unlocked || (id == DEFAULT_PROFILE_ID && !hasPin && !screenLock())

/** The active profile as those surfaces see it. */
data class ActiveAccess(val id: Long, val locked: Boolean, val passed: Boolean)

/** A missing profile counts as locked. */
internal fun activeAccess(profiles: List<Profile>, id: Long, unlocked: Set<Long>, screenLock: () -> Boolean): ActiveAccess {
    val profile = profiles.firstOrNull { it.id == id }
    val locked = profile?.locked ?: true
    return ActiveAccess(id, locked, profilePassed(id, locked, profile?.hasPin == true, unlocked, screenLock))
}

@Singleton
class ProfileAccess @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: ProfileRepository,
    private val active: ActiveProfile,
    dao: ProfileDao
) {
    private val prefs = context.getSharedPreferences("debforge_profile_locks", Context.MODE_PRIVATE)

    /** Which profiles have a lock and which have none, mirrored on disk for the places that cannot wait. */
    private data class Locks(val locked: Set<String>, val open: Set<String>)

    @Volatile private var locks: Locks = readMirror() ?: firstLocks(dao)

    /** Changes when the active profile does, or is locked, unlocked or passed. */
    val state: Flow<ActiveAccess> = combine(repository.profiles, active.id, repository.unlockedIds) { all, _, _ ->
        // Read now, not as combined: a switch marks the new profile passed before making it active.
        activeAccess(all, active.current, repository.unlockedIds.value, ::screenLock)
    }.distinctUntilChanged()

    /** Keeps the mirror up to date for the life of [scope]. */
    fun follow(scope: CoroutineScope) {
        scope.launch {
            repository.profiles.map { all -> locksOf(all.map { it.id to it.locked }) }
                .distinctUntilChanged()
                .collect(::mirror)
        }
    }

    /** [profilePassed] for the active profile. */
    suspend fun passed(): Boolean = repository.isUnlockedThisSession(active.current)

    /**
     * The active profile has a lock, passed or not. One the mirror does not know counts as locked,
     * except the default, which every install had before there were locks.
     */
    fun lockedNow(): Boolean {
        val id = active.current.toString()
        val now = locks
        return id in now.locked || (id !in now.open && active.current != DEFAULT_PROFILE_ID)
    }

    /** [passed] without waiting, from the mirror. The default profile never has a PIN, and only it asks for one here. */
    fun passedNow(): Boolean =
        profilePassed(active.current, lockedNow(), hasPin = false, repository.unlockedIds.value, ::screenLock)

    private fun screenLock() = !repository.lockNeedsPin()

    private fun locksOf(profiles: List<Pair<Long, Boolean>>): Locks {
        val (locked, open) = profiles.partition { it.second }
        return Locks(locked.map { it.first.toString() }.toSet(), open.map { it.first.toString() }.toSet())
    }

    private fun mirror(now: Locks) {
        locks = now
        prefs.edit().putStringSet(LOCKED, now.locked).putStringSet(OPEN, now.open).apply()
    }

    private fun readMirror(): Locks? {
        val policy = StrictMode.allowThreadDiskReads()
        return try {
            prefs.getStringSet(OPEN, null)?.let { Locks(prefs.getStringSet(LOCKED, null).orEmpty().toSet(), it.toSet()) }
        } finally {
            StrictMode.setThreadPolicy(policy)
        }
    }

    /**
     * No mirror yet (the first run after an upgrade): filled from the database before anyone can read it.
     * Blocks, but like [ActiveProfile] only when a profile other than the default was last active; for
     * the default, [follow] is soon enough.
     */
    private fun firstLocks(dao: ProfileDao): Locks {
        if (active.current == DEFAULT_PROFILE_ID) return Locks(emptySet(), emptySet())
        return runBlocking { locksOf(dao.all().map { it.id to it.locked }) }.also(::mirror)
    }

    private companion object {
        const val LOCKED = "locked_ids"
        const val OPEN = "open_ids"
    }
}
