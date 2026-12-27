package com.abhinavxt.debforge.ui.settings

import android.app.Activity
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.profilePassed
import com.abhinavxt.debforge.ui.home.NowPlayingRequest
import com.abhinavxt.debforge.ui.profile.OpenError
import com.abhinavxt.debforge.ui.profile.PinEntry
import com.abhinavxt.debforge.ui.profile.PinPrompt
import com.abhinavxt.debforge.ui.profile.ProfileActions
import com.abhinavxt.debforge.ui.profile.ProfileOpener
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What can be done about a profile's lock from here. */
enum class LockChoice { SCREEN_LOCK_ON, SCREEN_LOCK_OFF, SET_PIN, REMOVE_PIN, SWITCH_FIRST, DEFAULT_NO_PIN }

data class ProfileRow(val profile: Profile, val active: Boolean, val lock: LockChoice) {
    /** Never the default profile or the one in use. */
    val canDelete: Boolean get() = !profile.isDefault && !active
}

/** Only a profile passed this session can have its lock changed; a PIN can't go on the default one. */
internal fun lockChoice(profile: Profile, unlocked: Boolean, needsPin: Boolean): LockChoice = when {
    profile.locked && !unlocked -> LockChoice.SWITCH_FIRST
    profile.locked -> if (profile.hasPin) LockChoice.REMOVE_PIN else LockChoice.SCREEN_LOCK_OFF
    !needsPin -> LockChoice.SCREEN_LOCK_ON
    profile.isDefault -> LockChoice.DEFAULT_NO_PIN
    else -> LockChoice.SET_PIN
}

/** Choosing a PIN: typed once, then again. */
data class NewPin(val profile: Profile, val entry: PinEntry = PinEntry(), val first: String? = null, val mismatch: Boolean = false)

@HiltViewModel
class ProfilesViewModel @Inject constructor(private val actions: ProfileActions) : ViewModel() {

    val rows: StateFlow<List<ProfileRow>> = combine(actions.profiles, actions.activeId, actions.unlockedIds) { all, active, unlocked ->
        val needsPin = actions.lockNeedsPin()
        all.map { ProfileRow(it, it.id == active, lockChoice(it, profilePassed(it.id, it.locked, it.hasPin, unlocked) { !needsPin }, needsPin)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val opener = ProfileOpener(viewModelScope, actions::switchTo) { NowPlayingRequest.openHome.value = true }
    val prompt: StateFlow<PinPrompt?> = opener.prompt
    val openError: StateFlow<OpenError?> = opener.error

    private val _newPin = MutableStateFlow<NewPin?>(null)
    val newPin: StateFlow<NewPin?> = _newPin.asStateFlow()

    /** The profile whose removal waits to be confirmed. */
    private val _deleting = MutableStateFlow<Profile?>(null)
    val deleting: StateFlow<Profile?> = _deleting.asStateFlow()

    /** Removing takes a moment (Trakt is told first). */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<Int?>(null)
    val message: StateFlow<Int?> = _message.asStateFlow()

    fun dismissMessage() { _message.value = null }
    fun dismissOpenError() = opener.dismissError()

    fun switchTo(profile: Profile, activity: Activity) = opener.open(profile, activity)
    fun digit(digit: Char, activity: Activity) = opener.digit(digit, activity)
    fun backspace() = opener.backspace()
    fun cancelPin() = opener.cancel()

    fun create(name: String, color: Int) = run(R.string.profile_limit) { actions.create(name, color) != null }

    fun rename(profile: Profile, name: String) = run(R.string.profile_save_failed) { actions.rename(profile.id, name) }

    fun recolor(profile: Profile, color: Int) = run(R.string.profile_save_failed) { actions.recolor(profile.id, color) }

    fun screenLock(profile: Profile, on: Boolean) = run(R.string.profile_lock_failed) {
        if (on) actions.setLock(profile.id, null) else actions.removeLock(profile.id)
    }

    fun removePin(profile: Profile) = run(R.string.profile_lock_failed) { actions.removeLock(profile.id) }

    fun startPin(profile: Profile) { _newPin.value = NewPin(profile) }
    fun cancelNewPin() { _newPin.value = null }

    fun newPinDigit(digit: Char) {
        val now = _newPin.value ?: return
        val entry = now.entry.type(digit)
        if (!entry.complete) {
            _newPin.value = now.copy(entry = entry, mismatch = false)
        } else if (now.first == null) {
            _newPin.value = NewPin(now.profile, first = entry.digits)
        } else if (now.first == entry.digits) {
            _newPin.value = null
            run(R.string.profile_lock_failed) { actions.setLock(now.profile.id, entry.digits) }
        } else {
            _newPin.value = NewPin(now.profile, mismatch = true)
        }
    }

    fun newPinBackspace() = _newPin.update { it?.copy(entry = it.entry.backspace()) }

    fun askDelete(row: ProfileRow) {
        if (row.canDelete && !_busy.value) _deleting.value = row.profile
    }

    fun cancelDelete() { _deleting.value = null }

    fun confirmDelete() {
        val profile = _deleting.value ?: return
        _deleting.value = null
        // Switched to while the dialog was up.
        if (profile.isDefault || profile.id == actions.activeId.value) {
            _message.value = R.string.profile_delete_failed
            return
        }
        _busy.value = true
        run(R.string.profile_delete_failed) {
            try {
                actions.delete(profile.id)
            } finally {
                _busy.value = false
            }
        }
    }

    private fun run(@StringRes failed: Int, work: suspend () -> Boolean) {
        viewModelScope.launch {
            val done = try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!done) _message.value = failed
        }
    }
}
