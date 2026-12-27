package com.abhinavxt.debforge.ui.profile

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.profilePassed
import com.abhinavxt.debforge.ui.home.NowPlayingRequest
import com.abhinavxt.debforge.ui.settings.SettingsTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class ProfilePickerViewModel @Inject constructor(
    private val actions: ProfileActions,
    private val gate: ProfileGate
) : ViewModel() {

    val profiles: StateFlow<List<Profile>> = actions.profiles
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The last one used: where a remote's focus starts. */
    val activeId: StateFlow<Long> = actions.activeId
    val asks: StateFlow<Int> = gate.asks

    /** "Manage profiles" was tapped: open Settings there once a profile is open. */
    private var managing = false

    private val opener = ProfileOpener(viewModelScope, actions::switchTo) {
        gate.pickerDone()
        if (managing) {
            SettingsTarget.section.value = SettingsTarget.PROFILES
            NowPlayingRequest.openSettings.value = true
        }
        managing = false
    }

    val prompt: StateFlow<PinPrompt?> = opener.prompt
    val error: StateFlow<OpenError?> = opener.error

    private var askedFor = -1

    fun select(profile: Profile, activity: Activity) {
        managing = false
        opener.open(profile, activity)
    }

    /**
     * Managing is done from inside a profile: the last used one if it may be shown, else one without a lock
     * (the way to remove a profile whose PIN is forgotten), else the last used one's lock is asked for.
     */
    fun manage(activity: Activity) {
        val all = profiles.value
        val active = all.firstOrNull { it.id == activeId.value }
        val open = active?.takeIf {
            profilePassed(it.id, it.locked, it.hasPin, actions.unlockedIds.value) { !actions.lockNeedsPin() }
        }
        val target = open
            ?: all.filterNot { it.locked }.minByOrNull { if (it.id == DEFAULT_PROFILE_ID) 0 else 1 }
            ?: active ?: return
        managing = true
        opener.open(target, activity)
    }

    /**
     * Asks for the active profile's lock without a tap, when there is nothing to choose: it is the only
     * profile, or something is waiting to run in it. Once for each, so a dismissed prompt stays dismissed.
     * Call while the screen is in front and the app unlocked.
     */
    fun autoOpen(activity: Activity) {
        val all = profiles.value
        val active = all.firstOrNull { it.id == activeId.value } ?: return
        val asked = gate.asks.value
        if (!active.locked || (all.size > 1 && asked == 0) || askedFor == asked) return
        askedFor = asked
        select(active, activity)
    }

    fun digit(digit: Char, activity: Activity) = opener.digit(digit, activity)
    fun backspace() = opener.backspace()

    fun cancelPin() {
        managing = false
        opener.cancel()
    }

    fun dismissError() = opener.dismissError()
}
