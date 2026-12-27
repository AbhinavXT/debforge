package com.abhinavxt.debforge.domain

/** Pure "should the app lock now" rule, so it can be tested without Android. */
object AppLockRule {
    /** Seconds in background before the app locks again; the persisted values of the setting. */
    val TIMEOUTS_SECONDS = listOf(0, 60, 300)
    const val DEFAULT_TIMEOUT_SECONDS = 60

    /**
     * [available]: the device still has a screen lock or biometric to ask for; without one the app must never lock
     * (the setting can outlive the screen lock, e.g. after a restore onto another phone).
     * [unlocked]: the user has authenticated in this process. [leftAtMs]: when the app went to the
     * background (null = it has not since the last check). Times are on the same clock.
     */
    fun shouldLock(enabled: Boolean, available: Boolean, unlocked: Boolean, leftAtMs: Long?, nowMs: Long, timeoutSeconds: Int): Boolean {
        if (!enabled || !available) return false
        if (!unlocked) return true
        return leftAtMs != null && nowMs - leftAtMs >= timeoutSeconds * 1000L
    }

    /** A video opened while locked waits: it plays only if it was meant to and the app is unlocked. */
    fun mayPlay(wantsToPlay: Boolean, unlocked: Boolean) = wantsToPlay && unlocked

    /** The deferred start fires only when unlocked and the lock screen was not backed out of since the video opened. */
    fun mayAutoPlay(pending: Boolean, unlocked: Boolean, dismissedSinceOpen: Boolean) = pending && unlocked && !dismissedSinceOpen

    /** Before Android 13 there is no switch for the recents thumbnail, so the window is made secure instead. */
    /** Recents keeps no picture while app lock is on or the active profile has a lock. */
    fun hideFromRecents(appLock: Boolean?, profileLocked: Boolean) = appLock == true || profileLocked

    fun needsSecureWindow(sdk: Int, enabled: Boolean?) = sdk < 33 && enabled == true
}
