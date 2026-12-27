package com.abhinavxt.debforge.data.profile

import com.abhinavxt.debforge.domain.AppLockRule
import com.abhinavxt.debforge.ui.profile.profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAccessTest {
    @Test fun passedMeansNoLockOrTheDefaultOrUnlocked() {
        assertTrue(profilePassed(2, locked = false, unlocked = emptySet()))
        assertFalse(profilePassed(2, locked = true, unlocked = setOf(3L)))
        assertTrue(profilePassed(2, locked = true, unlocked = setOf(2L)))
        assertTrue(profilePassed(DEFAULT_PROFILE_ID, locked = true, unlocked = emptySet()))
    }

    @Test fun aMissingProfileCountsAsLocked() {
        assertEquals(ActiveAccess(2, locked = true, passed = false), activeAccess(listOf(profile(1)), 2, emptySet()))
        assertEquals(ActiveAccess(2, locked = true, passed = true), activeAccess(listOf(profile(2, locked = true)), 2, setOf(2L)))
    }

    @Test fun recentsKeepsNoPictureOfALockedProfile() {
        assertTrue(AppLockRule.hideFromRecents(appLock = false, profileLocked = true))
        assertTrue(AppLockRule.hideFromRecents(appLock = true, profileLocked = false))
        assertFalse(AppLockRule.hideFromRecents(appLock = false, profileLocked = false))
        assertFalse(AppLockRule.hideFromRecents(appLock = null, profileLocked = false))
    }
}
