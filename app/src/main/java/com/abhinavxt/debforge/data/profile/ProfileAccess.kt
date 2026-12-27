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
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether surfaces outside the app's screens (car, widget, tile, media keys) may show or resume the
 * active profile's things: it has no lock, it is the default one, or it was passed since the start.
 */
fun profilePassed(id: Long, locked: Boolean, unlocked: Set<Long>): Boolean =
    !locked || id == DEFAULT_PROFILE_ID || id in unlocked

/** The active profile as those surfaces see it. */
data class ActiveAccess(val id: Long, val locked: Boolean, val passed: Boolean)

/** A missing profile counts as locked. */
internal fun activeAccess(profiles: List<Profile>, id: Long, unlocked: Set<Long>): ActiveAccess {
    val locked = profiles.firstOrNull { it.id == id }?.locked ?: true
    return ActiveAccess(id, locked, profilePassed(id, locked, unlocked))
}

@Singleton
class ProfileAccess @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: ProfileRepository,
    private val active: ActiveProfile
) {
    private val prefs = context.getSharedPreferences("debforge_profile_locks", Context.MODE_PRIVATE)

    /** The locked profiles, mirrored on disk for the places that cannot wait for the database. */
    @Volatile private var lockedIds: Set<String> = readMirror()

    /** Changes when the active profile does, or is locked, unlocked or passed. */
    val state: Flow<ActiveAccess> = combine(repository.profiles, active.id, repository.unlockedIds) { all, _, _ ->
        // Read now, not as combined: a switch marks the new profile passed before making it active.
        activeAccess(all, active.current, repository.unlockedIds.value)
    }.distinctUntilChanged()

    /** Keeps the mirror up to date for the life of [scope]. */
    fun follow(scope: CoroutineScope) {
        scope.launch {
            repository.profiles.map { all -> all.filter { it.locked }.map { it.id.toString() }.toSet() }
                .distinctUntilChanged()
                .collect {
                    lockedIds = it
                    prefs.edit().putStringSet(KEY, it).apply()
                }
        }
    }

    /** See [profilePassed]. */
    suspend fun passed(): Boolean {
        val id = active.current
        return profilePassed(id, repository.get(id)?.locked ?: true, repository.unlockedIds.value)
    }

    /** The active profile has a lock, passed or not. */
    fun lockedNow(): Boolean = active.current.toString() in lockedIds

    /** As [ProfileRepository.isUnlockedThisSession] for the active profile, the default one included, without waiting. */
    fun unlockedNow(): Boolean = !lockedNow() || active.current in repository.unlockedIds.value

    private fun readMirror(): Set<String> {
        val policy = StrictMode.allowThreadDiskReads()
        return try { prefs.getStringSet(KEY, null).orEmpty().toSet() } finally { StrictMode.setThreadPolicy(policy) }
    }

    private companion object {
        const val KEY = "locked_ids"
    }
}
