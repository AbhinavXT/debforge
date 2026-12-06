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
        id, "VIDEO", "CLOUD", "TORBOX", "src-$id", null, null, id, null, null, pos, 5000, at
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
        assertEquals(emptyList<HistoryEntity>(), HistoryBackup.fromJson(r["futureThing"]))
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
}
