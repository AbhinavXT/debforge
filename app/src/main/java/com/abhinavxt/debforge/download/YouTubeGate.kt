package com.abhinavxt.debforge.download

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The shared cool-down after YouTube refuses requests (bot check, rate limit):
 * closed for longer after each block in a row, so a playlist waits it out
 * instead of failing video by video.
 */
@Singleton
class YouTubeGate @Inject constructor() {
    /** Replaceable in tests. */
    internal var now: () -> Long = SystemClock::elapsedRealtime

    private var blocks = 0
    private var until = 0L
    private val _closed = MutableStateFlow(false)
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    /** Blocked so often that waiting longer isn't worth keeping the queue alive. */
    val exhausted: Boolean @Synchronized get() = blocks > WAITS.size

    /** How long no request may go out; 0 when open. */
    @Synchronized
    fun waitMs(): Long {
        val left = (until - now()).coerceAtLeast(0L)
        if (left == 0L && _closed.value) {
            _closed.value = false
            Log.i(TAG, "gate reopened")
        }
        return left
    }

    @Synchronized
    fun onBlocked() {
        if (waitMs() > 0) return // requests already out when the first refusal landed are the same block
        val wait = WAITS[minOf(blocks, WAITS.lastIndex)]
        blocks++
        until = now() + wait
        _closed.value = true
        Log.i(TAG, "gate closed for ${wait / 60_000} min (block $blocks)")
    }

    /** Resets the waits. While closed it's ignored: it comes from something that started before the block. */
    @Synchronized
    fun onSuccess() {
        if (waitMs() == 0L) blocks = 0
    }

    /** A new run of the queue after it gave up: one request may go out now. */
    @Synchronized
    fun allowProbe() {
        if (!exhausted) return
        until = 0L
        waitMs()
    }

    private companion object {
        const val TAG = "YouTubeGate"
        val WAITS = longArrayOf(2 * 60_000L, 5 * 60_000L, 15 * 60_000L)
    }
}
