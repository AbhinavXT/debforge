package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpiringQueueTest {
    @Test fun drainsInOrderAndEmpties() {
        val q = ExpiringQueue<String>(1000)
        q.add("a", 0); q.add("b", 10)
        assertEquals(listOf("a", "b"), q.drain(20))
        assertTrue(q.drain(30).isEmpty())
    }
    @Test fun staleEntriesAreDropped() {
        val q = ExpiringQueue<String>(1000)
        q.add("old", 0); q.add("new", 5000)
        assertEquals(listOf("new"), q.drain(5500))
    }
    @Test fun clearForgetsEverything() {
        val q = ExpiringQueue<String>(1000)
        q.add("a", 0); q.clear()
        assertTrue(q.drain(1).isEmpty())
    }
}
