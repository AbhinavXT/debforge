package com.abhinavxt.debforge.data.profile

import com.abhinavxt.debforge.domain.AppLockRule
import com.abhinavxt.debforge.ui.profile.profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAccessTest {
    private val screenLock = { true }
    private val noScreenLock = { false }

    @Test fun passedMeansNoLockOrUnlocked() {
        assertTrue(profilePassed(2, locked = false, hasPin = false, emptySet(), screenLock))
        assertFalse(profilePassed(2, locked = true, hasPin = false, setOf(3L), screenLock))
        assertTrue(profilePassed(2, locked = true, hasPin = false, setOf(2L), screenLock))
    }

    @Test fun aLockedDefaultProfileIsNotPassedWhileItsLockCanBeAskedFor() {
        assertFalse(profilePassed(DEFAULT_PROFILE_ID, locked = true, hasPin = false, emptySet(), screenLock))
        assertFalse(profilePassed(DEFAULT_PROFILE_ID, locked = true, hasPin = true, emptySet(), noScreenLock))
    }

    @Test fun aLockedDefaultProfileIsPassedOnceItsLockCannotBeUsed() {
        assertTrue(profilePassed(DEFAULT_PROFILE_ID, locked = true, hasPin = false, emptySet(), noScreenLock))
        // No other profile gets that way out.
        assertFalse(profilePassed(2, locked = true, hasPin = false, emptySet(), noScreenLock))
    }

    @Test fun aMissingProfileCountsAsLocked() {
        assertEquals(ActiveAccess(2, locked = true, passed = false), activeAccess(listOf(profile(1)), 2, emptySet(), screenLock))
        assertEquals(ActiveAccess(2, locked = true, passed = true), activeAccess(listOf(profile(2, locked = true)), 2, setOf(2L), screenLock))
    }

    @Test fun recentsKeepsNoPictureOfALockedProfile() {
        assertTrue(AppLockRule.hideFromRecents(appLock = false, profileLocked = true))
        assertTrue(AppLockRule.hideFromRecents(appLock = true, profileLocked = false))
        assertFalse(AppLockRule.hideFromRecents(appLock = false, profileLocked = false))
        assertFalse(AppLockRule.hideFromRecents(appLock = null, profileLocked = false))
    }
}
