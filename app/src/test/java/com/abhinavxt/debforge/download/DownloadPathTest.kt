package com.abhinavxt.debforge.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DownloadPathTest {
    @Test fun blankFolderIsRefusedNotRoot() {
        assertThrows(IllegalStateException::class.java) { downloadPathIn("", "", "a.m4a") }
        assertThrows(IllegalStateException::class.java) { downloadPathIn("  ", "", "a.m4a") }
    }

    @Test fun plainFolderJoinsSubAndName() {
        assertEquals("/data/x/Show/a.m4a", downloadPathIn("/data/x", "Show", "a.m4a"))
    }
}

class RetryPlanTest {
    @Test fun brokenRootRowIsRepairedWhenFolderUsable() {
        assertEquals(RetryPlan.REPAIR, retryPlan("/a.m4a", true))
        assertEquals("/data/x/a.m4a", downloadPathIn("/data/x", "", "a.m4a"))
    }

    @Test fun brokenRootRowWithoutFolderIsNotRequeued() {
        assertEquals(RetryPlan.NEEDS_STORAGE, retryPlan("/a.m4a", false))
    }

    @Test fun validRowsKeepTheirPath() {
        assertEquals(RetryPlan.KEEP, retryPlan("/storage/emulated/0/Download/a.m4a", false))
        assertEquals(RetryPlan.KEEP, retryPlan("/data/x/Show/a.m4a", true))
        assertEquals(RetryPlan.KEEP, retryPlan(null, false))
    }
}
