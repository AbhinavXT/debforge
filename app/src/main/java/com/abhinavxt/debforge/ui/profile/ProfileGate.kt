package com.abhinavxt.debforge.ui.profile

import android.content.Intent
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.ProfileRepository
import com.abhinavxt.debforge.data.profile.profilePassed
import com.abhinavxt.debforge.data.watchlist.WatchlistLinks
import com.abhinavxt.debforge.di.ApplicationScope
import com.abhinavxt.debforge.domain.ExpiringQueue
import com.abhinavxt.debforge.download.DownloadNotifications
import com.abhinavxt.debforge.player.BackgroundPlayback
import com.abhinavxt.debforge.player.VideoLauncher
import com.abhinavxt.debforge.widget.PlayerWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** What stands between the app and its content. */
enum class Gate { LOADING, PICKER, OPEN }

/**
 * The picker stands in front when the active profile has a lock that was not passed, and on a cold start
 * of a device with several profiles until one is [picked]. What counts as passed is [profilePassed].
 */
internal fun gateFor(
    profiles: List<Profile>,
    activeId: Long,
    unlocked: Set<Long>,
    picked: Boolean,
    screenLock: () -> Boolean = { true }
): Gate {
    val active = profiles.firstOrNull { it.id == activeId } ?: return Gate.LOADING
    if (!profilePassed(activeId, active.locked, active.hasPin, unlocked, screenLock)) return Gate.PICKER
    return if (!picked && profiles.size > 1) Gate.PICKER else Gate.OPEN
}

/** What waits, once both app lock and the profile's are passed; nothing, and it keeps waiting, until then. */
internal fun <T> ExpiringQueue<T>.drainIfOpen(appUnlocked: Boolean, gate: Gate, now: Long): List<T> =
    if (appUnlocked && gate == Gate.OPEN) drain(now) else emptyList()

/** True for a launch that asks for something (widget poster, share, link, notification), not just for the app. */
internal fun actsOnApp(intent: Intent): Boolean {
    // Reopened from recents: the old request comes back with it and is not one any more.
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
    if (intent.action != null && intent.action != Intent.ACTION_MAIN) return true
    return listOf(
        WatchlistLinks.EXTRA_OPEN_WATCHLIST,
        DownloadNotifications.EXTRA_PROVIDER,
        DownloadNotifications.EXTRA_JOB_REF,
        VideoLauncher.EXTRA_OPEN_VIDEO,
        PlayerWidget.EXTRA_PLAY_RESTORED,
        BackgroundPlayback.EXTRA_EXPAND_NOW_PLAYING
    ).any(intent::hasExtra)
}

/** Whether the app's content may be shown, for this process. */
@Singleton
class ProfileGate internal constructor(
    profiles: Flow<List<Profile>>,
    activeId: StateFlow<Long>,
    unlockedIds: StateFlow<Set<Long>>,
    scope: CoroutineScope,
    screenLock: () -> Boolean = { true }
) {
    @Inject
    constructor(repository: ProfileRepository, active: ActiveProfile, @ApplicationScope scope: CoroutineScope) :
        this(repository.profiles, active.id, repository.unlockedIds, scope, { !repository.lockNeedsPin() })

    /** Passed for good: the picker only shows again for a lock. */
    private val picked = MutableStateFlow(false)

    private val _asks = MutableStateFlow(0)

    /** How many launches have asked for something; the picker asks for the active profile's lock on each. */
    val asks: StateFlow<Int> = _asks.asStateFlow()

    val state: StateFlow<Gate> = combine(profiles, activeId, unlockedIds, picked) { all, _, _, _ ->
        // Read now, not as combined: a switch marks the new profile passed before making it active.
        gateFor(all, activeId.value, unlockedIds.value, picked.value, screenLock)
            // A device that started with one profile gets no picker when a second one is added.
            .also { if (it == Gate.OPEN) picked.value = true }
    }.stateIn(scope, SharingStarted.Eagerly, Gate.LOADING)

    /** A profile was picked. */
    fun pickerDone() {
        picked.value = true
    }

    /** A launch that asks for something skips the picker; a lock still has to be passed. */
    fun asked() {
        picked.value = true
        _asks.update { it + 1 }
    }
}
