package com.abhinavxt.debforge.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartsNewPlayTest {
    @Test fun firstPlayCounts() = assertTrue(startsNewPlay(null, "a", false))
    @Test fun resumeAfterPauseDoesNot() = assertFalse(startsNewPlay("a", "a", false))
    @Test fun anotherItemCounts() = assertTrue(startsNewPlay("a", "b", false))
    @Test fun repeatOneLoopCounts() = assertTrue(startsNewPlay("a", "a", true))
    @Test fun noItemDoesNot() = assertFalse(startsNewPlay("a", null, true))
}
