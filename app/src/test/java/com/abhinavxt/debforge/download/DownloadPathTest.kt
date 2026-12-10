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
