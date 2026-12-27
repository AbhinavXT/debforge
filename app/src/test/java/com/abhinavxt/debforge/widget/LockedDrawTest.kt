package com.abhinavxt.debforge.widget

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The player widget's drawing next to the locks changing under it. */
class LockedDrawTest {
    private val content = PlayerWidgetState("Secret", null, true, false, false, null, live = true, empty = false)
    private var lockOn = false
    private val drawn = mutableListOf<PlayerWidgetState>()

    /** Held: the next read of the profile's lock has looked already, but not answered. */
    private var hold: CompletableDeferred<Unit>? = null

    private val draw = LockedDraw(
        appLock = { lockOn },
        passed = { hold?.also { hold = null }?.await(); true },
        push = { drawn += it }
    )

    @Test fun aLockDuringADrawIsNotOverwrittenByIt() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        hold = gate
        val stale = async(start = CoroutineStart.UNDISPATCHED) { draw.draw(content) } // read: no lock
        lockOn = true
        val redraw = async(start = CoroutineStart.UNDISPATCHED) { draw.draw(content) }
        gate.complete(Unit)
        stale.await()
        redraw.await()

        assertEquals(LOCKED_PLAYER_STATE, drawn.last())
    }

    @Test fun aLockedStateAskedForBeforeAnUnlockIsDropped() = runBlocking {
        draw.draw(content)
        draw.draw(LOCKED_PLAYER_STATE)
        assertEquals(listOf(content), drawn)
    }
}
