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
}
