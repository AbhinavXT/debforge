package com.abhinavxt.debforge.ui.profile

import com.abhinavxt.debforge.domain.ExpiringQueue
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileDrainTest {
    @Test fun requestsWaitForBothLocks() {
        val queue = ExpiringQueue<String>().apply { add("play", 0) }
        assertEquals(emptyList<String>(), queue.drainIfOpen(appUnlocked = false, gate = Gate.OPEN, now = 1))
        assertEquals(emptyList<String>(), queue.drainIfOpen(appUnlocked = true, gate = Gate.PICKER, now = 1))
        assertEquals(emptyList<String>(), queue.drainIfOpen(appUnlocked = true, gate = Gate.LOADING, now = 1))
        assertEquals(listOf("play"), queue.drainIfOpen(appUnlocked = true, gate = Gate.OPEN, now = 1))
        assertEquals(emptyList<String>(), queue.drainIfOpen(appUnlocked = true, gate = Gate.OPEN, now = 1))
    }
}
