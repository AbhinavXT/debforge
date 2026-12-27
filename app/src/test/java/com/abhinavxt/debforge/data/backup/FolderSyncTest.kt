package com.abhinavxt.debforge.data.backup

import com.abhinavxt.debforge.data.history.HistoryEntity
import com.abhinavxt.debforge.data.playback.AudioListsState
import com.abhinavxt.debforge.data.playback.Playlist
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FolderSyncTest {
    private val adapter = Moshi.Builder().build().adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )

    private fun root(json: String) = runCatching { adapter.fromJson(json) }.getOrNull()

    private fun row(id: String, at: Long, pos: Long = 0) = HistoryEntity(
        1, id, "VIDEO", "CLOUD", "TORBOX", "src-$id", null, null, id, null, null, pos, 5000, at
    )

    @Test fun fileNamesAreSafeAndPerDevice() {
        assertEquals("debforge-pixel-7-a3f9.json", FolderSync.fileName("Pixel 7 / a3f9"))
        assertEquals("debforge-device.json", FolderSync.fileName("***"))
        assertEquals("debforge-".length + 40 + ".json".length, FolderSync.fileName("x".repeat(100)).length)
    }

    @Test fun otherDeviceFilesExcludeOwnAndStrangers() {
        val names = listOf("debforge-b.json", "debforge-a.json", "notes.txt", "debforge-a.json.tmp", "other.json", "debforge-me.json")
        assertEquals(listOf("debforge-a.json", "debforge-b.json"), FolderSync.otherDeviceFiles(names, "debforge-me.json"))
    }

    @Test fun corruptAndForeignFilesAreSkipped() {
        assertNull(FolderSync.usableRoot(root("{not json")))
        assertNull(FolderSync.usableRoot(root("")))
        assertNull(FolderSync.usableRoot(root("""{"app":"Other","format":1}""")))
        assertNull(FolderSync.usableRoot(root("""{"app":"DebForge"}""")))
        assertNull(FolderSync.usableRoot(root("""{"app":"DebForge","format":2}""")))
    }

    @Test fun unknownSectionsFromNewerVersionsAreIgnored() {
        val r = FolderSync.usableRoot(root("""{"app":"DebForge","format":1,"futureThing":{"v":9},"history":{"v":1,"items":[]}}"""))
        assertNotNull(r)
        assertEquals(AudioListsState(), AudioListsBackup.fromJson(r!!["futureThing"]))
        assertEquals(emptyList<HistoryEntity>(), HistoryBackup.fromJson(r["futureThing"]) { 1L })
    }

    @Test fun newerPlayWinsPerItem() {
        val local = mapOf("a" to 100L, "b" to 500L)
        val incoming = listOf(row("a", 200, pos = 42), row("b", 400), row("c", 50))
        assertEquals(listOf("a", "c"), HistoryBackup.toWrite(local, incoming).map { it.itemId }.sorted())
        assertEquals(42L, HistoryBackup.toWrite(local, incoming).first { it.itemId == "a" }.positionMs)
        // equal timestamps are not rewritten
        assertEquals(emptyList<HistoryEntity>(), HistoryBackup.toWrite(mapOf("a" to 200L), listOf(row("a", 200))))
    }

    @Test fun playlistsWithTheSameNameMergeAcrossDevices() {
        val here = AudioListsState(linkedSetOf("f1"), listOf(Playlist("id1", "Workout", listOf("a", "b"))))
        val there = AudioListsState(
            linkedSetOf("f1", "f2"),
            listOf(Playlist("zzz", " workout ", listOf("b", "c", "c")), Playlist("id9", "Chill", listOf("x")))
        )
        val m = AudioListsBackup.merge(here, there, byName = true)
        assertEquals(listOf("Workout", "Chill"), m.state.playlists.map { it.name })
        assertEquals(listOf("a", "b", "c"), m.state.playlists[0].trackIds)
        assertEquals(1, m.playlistsAdded)
        assertEquals(2, m.playlistsChanged)
        assertEquals(1, m.favouritesAdded)
        assertEquals(linkedSetOf("f1", "f2"), m.state.favourites)
    }

    @Test fun mergingTwiceChangesNothing() {
        val here = AudioListsState(linkedSetOf("f1"), listOf(Playlist("id1", "Workout", listOf("a"))))
        val there = AudioListsState(linkedSetOf("f2"), listOf(Playlist("zzz", "Workout", listOf("b"))))
        val once = AudioListsBackup.merge(here, there, byName = true)
        val twice = AudioListsBackup.merge(once.state, there, byName = true)
        assertEquals(once.state.playlists, twice.state.playlists)
        assertEquals(0, twice.playlistsChanged)
        assertEquals(0, twice.favouritesAdded)
    }

    @Test fun onlyExactDeviceFilesAreRead() {
        val names = listOf(
            "debforge-a.json", "debforge-a (1).json", "debforge-a.sync-conflict-20260101-abc.json",
            "debforge-pixel-7-a3f9.json", "debforge-.json", "debforge-me.json", "Debforge-b.json"
        )
        assertEquals(listOf("debforge-a.json", "debforge-pixel-7-a3f9.json"), FolderSync.otherDeviceFiles(names, "debforge-me.json"))
    }

    @Test fun privateLinksAreDropped() {
        listOf(
            "https://x.com/f.mkv", "http://a/b", "dl:https://x", "magnet:?xt=1", "abc?token=1",
            "https://real-debrid.com/d/ABC?t=1", "https://evil.com/real-debrid.com/d/ABC", "https://real-debrid.com.evil.com/d/A",
            "https://user@real-debrid.com/d/A", "https://rapidgator.net/file/abc", "https://cdn.example/x.mkv?sig=abc", "dl:sb:1:2"
        ).forEach { assertEquals(it, true, FolderSync.isLinkRef(it)) }
    }

    @Test fun idsAndAccountLinksAreKeptForEveryProvider() {
        listOf(
            "dQw4w9WgXcQ", "yt:a:dQw4w9WgXcQ", // YouTube
            "https://real-debrid.com/d/ABCDEF123", "https://www.real-debrid.com/d/ABC", // Real-Debrid
            "https://alldebrid.com/f/abc123", // AllDebrid
            "12345|folder/file.mkv", "abc123", // Offcloud, Premiumize
            "sb:77:88", "TORBOX:42", "t:12:34" // Debrid-Link seedbox, TorBox
        ).forEach { assertEquals(it, false, FolderSync.isLinkRef(it)) }
        assertEquals(false, FolderSync.isLinkRef(null))
    }

    @Test fun folderHistoryDropsLocalAndLinkRows() {
        val ok = row("ok", 10)
        val local = row("l", 10).copy(origin = "LOCAL")
        val direct = row("d", 10).copy(sourceRef = "https://cdn.example/x.mkv?sig=abc")
        val dl = row("dl", 10).copy(sourceRef = "dl:https://x")
        val parent = row("p", 10).copy(parentRef = "https://x/y")
        assertEquals(listOf("ok"), FolderSync.shareableHistory(listOf(ok, local, direct, dl, parent)).map { it.itemId })
    }

    @Test fun folderListsDropLinkIds() {
        val s = AudioListsState(linkedSetOf("a", "https://x/y"), listOf(Playlist("1", "P", listOf("a", "dl:https://z", "b"))))
        val r = FolderSync.shareableLists(s)
        assertEquals(linkedSetOf("a"), r.favourites)
        assertEquals(listOf("a", "b"), r.playlists[0].trackIds)
    }

    @Test fun folderSettingsOmitDownloadDir() {
        val r = FolderSync.shareableSettings(mapOf("download_dir" to "content://x", "wifi_only" to true))
        assertEquals(mapOf<String, Any>("wifi_only" to true), r)
    }
}
