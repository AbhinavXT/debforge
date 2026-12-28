package com.abhinavxt.debforge.data.backup

import com.abhinavxt.debforge.data.playback.AudioListsState
import com.abhinavxt.debforge.data.playback.ListKind
import com.abhinavxt.debforge.data.playback.Playlist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AudioListsBackupKindTest {
    private val v1 = "aaaaaaaaaaa"
    private val video = Playlist("v", "Mix", listOf("d1", "yt:v:$v1"), ListKind.VIDEO)
    private val audio = Playlist("a", "Mix", listOf("d2"))

    @Test fun roundTripKeepsKind() {
        val s = AudioListsState(playlists = listOf(audio, video))
        assertEquals(s, AudioListsBackup.fromJson(AudioListsBackup.toJson(s)))
    }

    @Test fun oldBackupRestoresAsAudio() {
        val s = AudioListsBackup.fromJson(mapOf("v" to 1, "lists" to listOf(mapOf("i" to "p", "n" to "P", "t" to listOf("x")))))
        assertEquals(ListKind.AUDIO, s.playlists.single().kind)
        assertFalse(AudioListsBackup.toJson(s).toString().contains("k="))
    }

    @Test fun byNameMergeMatchesKindAndName() {
        val here = AudioListsState(playlists = listOf(audio))
        val there = AudioListsState(playlists = listOf(video.copy(id = "z")))
        val added = AudioListsBackup.merge(here, there, byName = true)
        assertEquals(listOf(audio, video.copy(id = "z")), added.state.playlists)
        assertEquals(1, added.playlistsAdded)

        val more = AudioListsState(playlists = listOf(Playlist("y", "mix", listOf("d3"), ListKind.VIDEO)))
        val joined = AudioListsBackup.merge(added.state, more, byName = true)
        assertEquals(0, joined.playlistsAdded)
        assertEquals(listOf("d2"), joined.state.playlists[0].trackIds)
        assertEquals(listOf("d1", "yt:v:$v1", "d3"), joined.state.playlists[1].trackIds)
    }

    @Test fun sameIdKeepsLocalKindAndVideoRule() {
        val here = AudioListsState(playlists = listOf(video))
        // An older version dropped "k" and added the same video as audio.
        val there = AudioListsState(playlists = listOf(Playlist("v", "Mix", listOf("yt:a:$v1"))))
        val m = AudioListsBackup.merge(here, there)
        assertEquals(listOf(video), m.state.playlists)
        assertEquals(0, m.playlistsChanged)
    }

    @Test fun folderShareKeepsKind() {
        assertEquals(ListKind.VIDEO, FolderSync.shareableLists(AudioListsState(playlists = listOf(video))).playlists.single().kind)
    }
}
