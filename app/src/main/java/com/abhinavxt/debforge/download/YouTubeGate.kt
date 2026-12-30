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
    private var blockedAt = 0L

    /** Counts the blocks; a lookup remembers it, so that only files looked up since the last one can reset the waits. */
    @get:Synchronized
    var generation = 0
        private set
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
        generation++
        blockedAt = now()
        until = blockedAt + wait
        _closed.value = true
        Log.i(TAG, "gate closed for ${wait / 60_000} min (block $blocks)")
    }

    /**
     * Resets the waits. [lookedUpIn] is the [generation] of the file's lookup: a file looked up before the last
     * block can go on downloading while YouTube still refuses lookups, so it says nothing.
     */
    @Synchronized
    fun onSuccess(lookedUpIn: Int) {
        if (lookedUpIn == generation) blocks = 0
    }

    /**
     * After giving up, one request may go out: at once for a resume the user asked for, otherwise no sooner
     * than the first wait after the last refusal, however often the queue is started.
     */
    @Synchronized
    fun allowProbe(byUser: Boolean = false) {
        if (!exhausted) return
        until = if (byUser) 0L else minOf(until, blockedAt + WAITS[0])
        waitMs()
    }

    private companion object {
        const val TAG = "YouTubeGate"
        val WAITS = longArrayOf(2 * 60_000L, 5 * 60_000L, 15 * 60_000L)
    }
}
