package com.abhinavxt.debforge.player.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshFlagTest {
    @Test fun refreshEndsItsOwnTurn() {
        val f = RefreshFlag()
        val t = f.begin()
        assertTrue(f.active)
        f.end(t)
        assertFalse(f.active)
    }

    @Test fun switchClearsTheFlagSoTheNewItemCanAsk() {
        val f = RefreshFlag()
        f.begin() // the item before is still refreshing
        f.reset() // switched to the next item
        assertFalse(f.active)
    }

    @Test fun refreshOfTheItemBeforeCannotClearTheNewItemsRefresh() {
        val f = RefreshFlag()
        val old = f.begin()
        f.reset()
        f.begin() // the new item's own refresh
        f.end(old) // the old one finishes late
        assertTrue(f.active)
    }
}
