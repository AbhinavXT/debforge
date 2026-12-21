package com.abhinavxt.debforge.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockRuleTest {
    private fun lock(enabled: Boolean = true, available: Boolean = true, unlocked: Boolean = true, left: Long? = null, now: Long = 1_000_000, timeout: Int = 60) =
        AppLockRule.shouldLock(enabled, available, unlocked, left, now, timeout)

    @Test fun coldStartLocks() = assertTrue(lock(unlocked = false))
    @Test fun unavailableNeverLocks() { assertFalse(lock(available = false, unlocked = false)); assertFalse(lock(available = false, left = 0, timeout = 0)) }
    @Test fun disabledNeverLocks() { assertFalse(lock(enabled = false, unlocked = false)); assertFalse(lock(enabled = false, left = 0)) }
    @Test fun shortBackgroundDoesNotLock() = assertFalse(lock(left = 1_000_000 - 59_000))
    @Test fun longBackgroundLocks() = assertTrue(lock(left = 1_000_000 - 61_000))
    @Test fun immediateLocksOnAnyLeave() = assertTrue(lock(left = 1_000_000, timeout = 0))
    @Test fun neverLeftDoesNotLock() = assertFalse(lock(left = null))
    @Test fun playGate() {
        assertFalse(AppLockRule.mayPlay(true, false))
        assertTrue(AppLockRule.mayPlay(true, true))
        assertFalse(AppLockRule.mayPlay(false, true))
    }
    @Test fun secureWindowOnlyBefore33WhenEnabled() {
        assertTrue(AppLockRule.needsSecureWindow(32, true))
        assertFalse(AppLockRule.needsSecureWindow(32, false))
        assertFalse(AppLockRule.needsSecureWindow(32, null))
        assertFalse(AppLockRule.needsSecureWindow(33, true))
    }
    @Test fun dismissedLockCancelsAutoPlay() {
        assertTrue(AppLockRule.mayAutoPlay(true, true, false))
        assertFalse(AppLockRule.mayAutoPlay(true, true, true))
        assertFalse(AppLockRule.mayAutoPlay(true, false, false))
        assertFalse(AppLockRule.mayAutoPlay(false, true, false))
    }
}
