package com.abhinavxt.debforge.ui.profile

import android.app.Activity
import androidx.annotation.StringRes
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.ProfileLock
import com.abhinavxt.debforge.data.profile.SwitchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The digits typed into the PIN pad. */
data class PinEntry(val digits: String = "", val waitMs: Long = 0) {
    val complete: Boolean get() = digits.length == ProfileLock.LENGTH

    /** Nothing is taken during a wait, or once all digits are in. */
    fun type(digit: Char): PinEntry =
        if (waitMs > 0 || complete || digit !in '0'..'9') this else copy(digits = digits + digit)

    fun backspace(): PinEntry = copy(digits = digits.dropLast(1))
}

/** Asking for [profile]'s PIN. */
data class PinPrompt(
    val profile: Profile,
    val entry: PinEntry = PinEntry(),
    val wrong: Boolean = false,
    val checking: Boolean = false
)

enum class OpenError(@StringRes val message: Int) {
    LOCK_UNAVAILABLE(R.string.profile_lock_unavailable),
    FAILED(R.string.profile_open_failed),
    GONE(R.string.profile_gone)
}

/** Opens a profile, through its screen lock or PIN pad. */
class ProfileOpener(
    private val scope: CoroutineScope,
    private val switch: suspend (Long, Activity, String?) -> SwitchResult,
    private val onOpened: (Profile) -> Unit
) {
    private val _prompt = MutableStateFlow<PinPrompt?>(null)
    val prompt: StateFlow<PinPrompt?> = _prompt.asStateFlow()

    private val _error = MutableStateFlow<OpenError?>(null)
    val error: StateFlow<OpenError?> = _error.asStateFlow()

    private var opening: Job? = null
    private var countdown: Job? = null

    /** A tap while one is being opened does nothing. */
    fun open(profile: Profile, activity: Activity) {
        if (opening?.isActive == true) return
        _error.value = null
        opening = scope.launch { apply(profile, attempt(profile, activity, null), typed = false) }
    }

    fun digit(digit: Char, activity: Activity) {
        val now = _prompt.value ?: return
        if (now.checking) return
        val entry = now.entry.type(digit)
        if (entry == now.entry) return
        _prompt.value = now.copy(entry = entry, wrong = false, checking = entry.complete)
        if (!entry.complete) return
        opening = scope.launch { apply(now.profile, attempt(now.profile, activity, entry.digits), typed = true) }
    }

    fun backspace() = _prompt.update { if (it == null || it.checking) it else it.copy(entry = it.entry.backspace()) }

    fun cancel() {
        countdown?.cancel()
        _prompt.value = null
    }

    fun dismissError() {
        _error.value = null
    }

    private suspend fun attempt(profile: Profile, activity: Activity, pin: String?): SwitchResult = try {
        switch(profile.id, activity, pin)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SwitchResult.Failed
    }

    private fun apply(profile: Profile, result: SwitchResult, typed: Boolean) {
        // Closed while the PIN was being checked: only a success still counts.
        val closed = typed && _prompt.value == null
        when (result) {
            SwitchResult.Switched -> { cancel(); onOpened(profile) }
            is SwitchResult.PinRequired -> if (!closed) ask(profile, result.waitMs, wrong = false)
            is SwitchResult.WrongPin -> if (!closed) ask(profile, result.waitMs, wrong = true)
            SwitchResult.Cancelled -> cancel()
            SwitchResult.LockUnavailable -> fail(OpenError.LOCK_UNAVAILABLE)
            SwitchResult.Failed -> fail(OpenError.FAILED)
            SwitchResult.NotFound -> fail(OpenError.GONE)
        }
    }

    private fun fail(error: OpenError) {
        cancel()
        _error.value = error
    }

    private fun ask(profile: Profile, waitMs: Long, wrong: Boolean) {
        countdown?.cancel()
        _prompt.value = PinPrompt(profile, PinEntry(waitMs = waitMs), wrong = wrong)
        if (waitMs <= 0) return
        countdown = scope.launch {
            var left = waitMs
            while (left > 0) {
                val step = minOf(left, 1_000L)
                delay(step)
                left -= step
                _prompt.update { it?.copy(entry = it.entry.copy(waitMs = left), wrong = it.wrong && left > 0) }
            }
        }
    }
}
