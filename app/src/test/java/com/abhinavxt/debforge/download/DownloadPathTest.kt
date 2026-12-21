package com.abhinavxt.debforge.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

class BrokenTargetTest {
    @Test fun rootAndLibraryPathsWithoutAFolderAreBroken() {
        listOf("/a.m4a", "/Shows/x/a.mkv", "/Movies/Foo (2023)/a.mkv", "/Audio/x.m4a").forEach {
            assertEquals(it, true, isBrokenTarget(it))
        }
    }

    @Test fun realStoragePathsAreKept() {
        listOf(
            "/storage/emulated/0/Download/a.mkv", "/data/user/0/com.abhinavxt.debforge/files/a.mkv", "/sdcard/Movies/a.mkv",
            "content://com.android.externalstorage.documents/tree/primary%3AMovies/a.mkv", "saf:/x/a.mkv",
        ).forEach { assertEquals(it, false, isBrokenTarget(it)) }
    }

    @Test fun repairKeepsPlaylistFolderUnderRoot() {
        assertEquals("YouTube/My List", repairSubfolder("/storage/emulated/0/Download/YouTube/My List/a.mkv", "/storage/emulated/0/Download"))
        assertNull(repairSubfolder("/storage/emulated/0/Download/a.mkv", "/storage/emulated/0/Download/"))
        assertNull(repairSubfolder("/Movies/x/a.mkv", "/storage/emulated/0/Download"))
        assertNull(repairSubfolder("/storage/emulated/0/Downloads2/x/a.mkv", "/storage/emulated/0/Download"))
        assertNull(repairSubfolder(null, "/r"))
    }

    @Test fun repairKeepsPlaylistFolderInPickedTree() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
        assertEquals("A/B", repairSubfolder(SafPaths.join(tree, "A/B/a.mkv"), tree))
        assertNull(repairSubfolder(SafPaths.join(tree, "a.mkv"), tree))
        assertNull(repairSubfolder(SafPaths.join("content://other/tree/x", "A/a.mkv"), tree))
    }
}
