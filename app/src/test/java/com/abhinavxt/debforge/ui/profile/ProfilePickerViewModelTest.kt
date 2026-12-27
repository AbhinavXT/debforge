package com.abhinavxt.debforge.ui.profile

import android.app.Activity
import com.abhinavxt.debforge.data.profile.SwitchResult
import com.abhinavxt.debforge.ui.home.NowPlayingRequest
import com.abhinavxt.debforge.ui.settings.SettingsTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class ProfilePickerViewModelTest {

    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).get() }

    @Before fun reset() {
        NowPlayingRequest.openSettings.value = false
        SettingsTarget.section.value = null
    }

    private fun gate(actions: FakeActions) =
        ProfileGate(actions.profiles, actions.activeId, actions.unlockedIds, CoroutineScope(Dispatchers.Unconfined))

    private fun viewModel(actions: FakeActions, gate: ProfileGate = gate(actions)) =
        ProfilePickerViewModel(actions, gate).also { idle() }

    private val pinned = profile(2, locked = true, hasPin = true)

    private fun pinActions(wait: Long = 0) = FakeActions(profile(1), pinned).apply {
        result = { _, pin ->
            when (pin) {
                null -> SwitchResult.PinRequired(0)
                "1234" -> SwitchResult.Switched
                else -> SwitchResult.WrongPin(wait)
            }
        }
    }

    private fun ProfilePickerViewModel.type(pin: String) = pin.forEach { digit(it, activity); idle() }

    @Test fun pickingAProfileOpensTheGate() {
        val actions = FakeActions(profile(1), profile(2))
        val gate = gate(actions)
        val vm = viewModel(actions, gate)
        vm.select(profile(2), activity); idle()
        assertEquals(Gate.OPEN, gate.state.value)
    }

    @Test fun pinPadMasksCountsAndSendsFourDigits() {
        val actions = pinActions()
        val vm = viewModel(actions)
        vm.select(pinned, activity); idle()
        vm.type("12")
        assertEquals("12", vm.prompt.value?.entry?.digits)
        vm.backspace()
        assertEquals("1", vm.prompt.value?.entry?.digits)
        vm.type("234")
        assertNull(vm.prompt.value)
        assertEquals("switch 2 1234", actions.calls.last())
    }

    @Test fun aWrongPinClearsAndCountsDownTheWait() {
        val actions = pinActions(wait = 30_000)
        val vm = viewModel(actions)
        vm.select(pinned, activity); idle()
        vm.type("0000")
        val after = vm.prompt.value!!
        assertTrue(after.wrong)
        assertEquals("", after.entry.digits)
        assertEquals(30_000L, after.entry.waitMs)
        // Nothing is taken while waiting.
        vm.type("1")
        assertEquals("", vm.prompt.value?.entry?.digits)
        idle(10_000)
        assertEquals(20_000L, vm.prompt.value?.entry?.waitMs)
        idle(20_000)
        assertEquals(0L, vm.prompt.value?.entry?.waitMs)
        vm.type("1")
        assertEquals("1", vm.prompt.value?.entry?.digits)
        assertFalse(vm.prompt.value!!.wrong)
    }

    @Test fun aPinTypedBeforeTheWaitIsOverIsNotCalledWrong() {
        // The countdown shows 0 while the lock still has a moment to go.
        val actions = FakeActions(profile(1), pinned).apply {
            result = { _, pin -> SwitchResult.PinRequired(if (pin == null) 0 else 400) }
        }
        val vm = viewModel(actions)
        vm.select(pinned, activity); idle()
        vm.type("1234")
        val after = vm.prompt.value!!
        assertFalse(after.wrong)
        assertFalse(after.checking)
        assertEquals("", after.entry.digits)
        assertEquals(400L, after.entry.waitMs)
    }

    @Test fun aLockThatCannotBeAskedForSaysWhy() {
        val actions = FakeActions(profile(1), pinned).apply { result = { _, _ -> SwitchResult.LockUnavailable } }
        val vm = viewModel(actions)
        vm.select(pinned, activity); idle()
        assertEquals(OpenError.LOCK_UNAVAILABLE, vm.error.value)
        vm.dismissError()
        assertNull(vm.error.value)
    }

    @Test fun aDismissedScreenLockChangesNothing() {
        val actions = FakeActions(profile(1), pinned).apply { result = { _, _ -> SwitchResult.Cancelled } }
        val gate = gate(actions)
        val vm = viewModel(actions, gate)
        vm.select(pinned, activity); idle()
        assertNull(vm.prompt.value)
        assertNull(vm.error.value)
        assertEquals(Gate.PICKER, gate.state.value)
    }

    @Test fun asksForTheLockByItselfOnlyWhenThereIsNothingToChooseAndOnce() {
        val actions = pinActions().apply { activeId.value = 2 }
        val gate = gate(actions)
        val vm = viewModel(actions, gate)
        vm.autoOpen(activity); idle()
        assertTrue(actions.calls.isEmpty())
        gate.asked()
        vm.autoOpen(activity); idle()
        vm.cancelPin()
        vm.autoOpen(activity); idle()
        assertEquals(1, actions.calls.size)
    }

    @Test fun manageGoesThroughAProfileWithoutALockWhenTheLastOneIsLocked() {
        val actions = pinActions().apply { activeId.value = 2 }
        val vm = viewModel(actions)
        vm.manage(activity); idle()
        // The fake asks every switch for a PIN, so the request is what counts.
        assertEquals("switch 1 null", actions.calls.single())
    }

    @Test fun manageOpensSettingsOnProfiles() {
        val actions = FakeActions(profile(1), profile(2))
        val vm = viewModel(actions)
        vm.manage(activity); idle()
        assertEquals(SettingsTarget.PROFILES, SettingsTarget.section.value)
        assertTrue(NowPlayingRequest.openSettings.value)
    }
}
