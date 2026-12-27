package com.abhinavxt.debforge.ui.profile

import android.content.Intent
import com.abhinavxt.debforge.AppActions
import com.abhinavxt.debforge.data.watchlist.WatchlistLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class ProfileGateTest {

    private val one = listOf(profile(1))
    private val two = listOf(profile(1), profile(2))

    private fun gate(actions: FakeActions) =
        ProfileGate(actions.profiles, actions.activeId, actions.unlockedIds, CoroutineScope(Dispatchers.Unconfined))

    @Test fun pickerOnAColdStartOnlyWithSeveralProfiles() {
        assertEquals(Gate.OPEN, gateFor(one, 1, emptySet(), picked = false))
        assertEquals(Gate.PICKER, gateFor(two, 1, emptySet(), picked = false))
        assertEquals(Gate.OPEN, gateFor(two, 1, emptySet(), picked = true))
    }

    @Test fun aLockedActiveProfileIsHeldUntilPassedWhateverElseWasPicked() {
        val locked = listOf(profile(1), profile(2, locked = true))
        assertEquals(Gate.PICKER, gateFor(locked, 2, emptySet(), picked = true))
        assertEquals(Gate.OPEN, gateFor(locked, 2, setOf(2), picked = true))
        // A single locked profile is held too.
        assertEquals(Gate.PICKER, gateFor(listOf(profile(1, locked = true)), 1, emptySet(), picked = false))
    }

    @Test fun theDefaultProfileWithoutALockIsNeverHeld() {
        val others = listOf(profile(1), profile(2, locked = true))
        assertEquals(Gate.OPEN, gateFor(others, 1, emptySet(), picked = true))
    }

    @Test fun nothingIsShownUntilTheActiveProfileIsKnown() {
        assertEquals(Gate.LOADING, gateFor(emptyList(), 1, emptySet(), picked = true))
    }

    @Test fun startingWithOneProfileMeansNoPickerWhenASecondIsAdded() {
        val actions = FakeActions(profile(1))
        val gate = gate(actions)
        assertEquals(Gate.OPEN, gate.state.value)
        actions.profiles.value = two
        assertEquals(Gate.OPEN, gate.state.value)
    }

    @Test fun aLaunchThatAsksForSomethingSkipsThePickerButNotTheLock() {
        val actions = FakeActions(profile(1), profile(2, locked = true))
        actions.activeId.value = 2
        val gate = gate(actions)
        gate.asked()
        assertEquals(Gate.PICKER, gate.state.value)
        assertEquals(1, gate.asks.value)
        actions.unlockedIds.value = setOf(2)
        assertEquals(Gate.OPEN, gate.state.value)
    }

    @Test fun pickingOpensIt() {
        val gate = gate(FakeActions(profile(1), profile(2)))
        assertEquals(Gate.PICKER, gate.state.value)
        gate.pickerDone()
        assertEquals(Gate.OPEN, gate.state.value)
    }

    @Test fun widgetPostersSharesLinksAndNotificationsAskButTheLauncherDoesNot() {
        assertFalse(actsOnApp(Intent(Intent.ACTION_MAIN)))
        assertFalse(actsOnApp(Intent()))
        assertTrue(actsOnApp(Intent(AppActions.PLAY_SAVED)))
        assertTrue(actsOnApp(Intent(Intent.ACTION_SEND)))
        assertTrue(actsOnApp(Intent(Intent.ACTION_VIEW)))
        assertTrue(actsOnApp(Intent(Intent.ACTION_MAIN).putExtra(WatchlistLinks.EXTRA_OPEN_WATCHLIST, true)))
        assertFalse(actsOnApp(Intent(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
    }

    @Test fun aLockedDefaultProfileIsHeldBackOnlyWhileItsLockCanBeAskedFor() {
        val locked = listOf(profile(1, locked = true))
        assertEquals(Gate.PICKER, gateFor(locked, 1, emptySet(), picked = true) { true })
        assertEquals(Gate.OPEN, gateFor(locked, 1, emptySet(), picked = true) { false })
    }
}
