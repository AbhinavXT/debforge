package com.abhinavxt.debforge.ui.settings

import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.ui.profile.FakeActions
import com.abhinavxt.debforge.ui.profile.idle
import com.abhinavxt.debforge.ui.profile.profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class ProfilesViewModelTest {

    private val actions = FakeActions(profile(1), profile(2), profile(3))

    private fun row(id: Long, active: Boolean = false) = ProfileRow(profile(id), active, LockChoice.SET_PIN)

    @Test fun theDefaultAndTheActiveProfileCannotBeDeleted() {
        val vm = ProfilesViewModel(actions)
        vm.askDelete(row(1))
        assertNull(vm.deleting.value)
        vm.askDelete(row(2, active = true))
        assertNull(vm.deleting.value)
        vm.askDelete(row(3))
        assertEquals(3L, vm.deleting.value?.id)
    }

    @Test fun deletingTakesAConfirmation() {
        val vm = ProfilesViewModel(actions)
        vm.askDelete(row(3))
        vm.cancelDelete()
        vm.confirmDelete(); idle()
        assertTrue(actions.calls.isEmpty())
        vm.askDelete(row(3))
        vm.confirmDelete(); idle()
        assertEquals(listOf("delete 3"), actions.calls)
    }

    @Test fun aProfileSwitchedToWhileConfirmingIsNotDeleted() {
        val vm = ProfilesViewModel(actions)
        vm.askDelete(row(3))
        actions.activeId.value = 3
        vm.confirmDelete(); idle()
        assertTrue(actions.calls.isEmpty())
        assertEquals(R.string.profile_delete_failed, vm.message.value)
    }

    @Test fun aNewPinIsTypedTwice() {
        val vm = ProfilesViewModel(actions)
        vm.startPin(profile(2))
        "1234".forEach(vm::newPinDigit)
        assertEquals("1234", vm.newPin.value?.first)
        "1235".forEach(vm::newPinDigit)
        assertTrue(vm.newPin.value!!.mismatch)
        assertNull(vm.newPin.value!!.first)
        "43214321".forEach(vm::newPinDigit); idle()
        assertNull(vm.newPin.value)
        assertEquals(listOf("lock 2 4321"), actions.calls)
    }

    @Test fun whatCanBeDoneAboutALock() {
        assertEquals(LockChoice.SCREEN_LOCK_ON, lockChoice(profile(1), unlocked = true, needsPin = false))
        assertEquals(LockChoice.DEFAULT_NO_PIN, lockChoice(profile(1), unlocked = true, needsPin = true))
        assertEquals(LockChoice.SET_PIN, lockChoice(profile(2), unlocked = true, needsPin = true))
        assertEquals(LockChoice.REMOVE_PIN, lockChoice(profile(2, locked = true, hasPin = true), unlocked = true, needsPin = true))
        assertEquals(LockChoice.SCREEN_LOCK_OFF, lockChoice(profile(2, locked = true), unlocked = true, needsPin = false))
        assertEquals(LockChoice.SWITCH_FIRST, lockChoice(profile(2, locked = true, hasPin = true), unlocked = false, needsPin = true))
    }
}
