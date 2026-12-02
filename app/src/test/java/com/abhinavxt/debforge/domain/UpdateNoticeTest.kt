package com.abhinavxt.debforge.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateNoticeTest {
    @Test fun newerVersionNotifiesOnce() {
        assertTrue(UpdateNotice.shouldNotify("1.24.0", "1.23.0", null))
        assertFalse(UpdateNotice.shouldNotify("1.24.0", "1.23.0", "1.24.0"))
    }

    @Test fun olderOrEqualToInstalledNeverNotifies() {
        assertFalse(UpdateNotice.shouldNotify("1.23.0", "1.23.0", null))
        assertFalse(UpdateNotice.shouldNotify("1.22.0", "1.23.0", null))
    }

    @Test fun laterVersionNotifiesAgain() {
        assertTrue(UpdateNotice.shouldNotify("1.25.0", "1.23.0", "1.24.0"))
        assertFalse(UpdateNotice.shouldNotify("1.24.0", "1.23.0", "1.25.0"))
    }
}
