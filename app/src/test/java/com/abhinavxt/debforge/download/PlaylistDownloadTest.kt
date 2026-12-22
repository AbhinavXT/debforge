package com.abhinavxt.debforge.download

import com.abhinavxt.debforge.data.local.YouTubeRefState
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.download.youtube.PlaylistNaming
import com.abhinavxt.debforge.download.youtube.PlaylistVideoStatus
import com.abhinavxt.debforge.download.youtube.playlistStatusMap
import com.abhinavxt.debforge.download.youtube.playlistSubfolder
import com.abhinavxt.debforge.ui.youtube.fileNameFor
import com.abhinavxt.debforge.ui.youtube.playlistPrefix
import com.abhinavxt.debforge.ui.youtube.youTubeDownloadItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaylistDownloadTest {
    private fun item(sub: String? = null, name: String = "Movie.2020.1080p.mkv") = DownloadItem(
        id = "x", provider = ProviderId.DIRECT, filename = name, sourceRef = "x", downloadUrl = null,
        host = "h", filesize = 0, maxConnections = 1, addedAt = null, subfolder = sub,
    )

    @Test fun subfolderBeatsOrganise() {
        assertEquals("Mix", subfolderFor(item("Mix"), organize = true) { "Movies/x" })
        assertEquals("Mix", subfolderFor(item("Mix"), organize = false) { "Movies/x" })
        assertEquals("", subfolderFor(item(), organize = false) { "Movies/x" })
        assertEquals("Movies/x", subfolderFor(item(), organize = true) { "Movies/x" })
    }

    @Test fun subfolderJoinsForPlainAndSaf() {
        assertEquals("/data/x/Mix/a.m4a", downloadPathIn("/data/x", "Mix", "a.m4a"))
        assertEquals("/data/x/Audio/Mix/a.m4a", downloadPathIn("/data/x", "Audio/Mix", "a.m4a"))
        val tree = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMusic"
        assertEquals(SafPaths.join(tree, "Audio/Mix/a.m4a"), downloadPathIn(tree, "Audio/Mix", "a.m4a"))
    }

    @Test fun audioPlaylistUnderAudioOnlyWithOrganise() {
        assertEquals("Audio/Mix", playlistSubfolder("Mix", isAudio = true, organize = true))
        assertEquals("Mix", playlistSubfolder("Mix", isAudio = true, organize = false))
        assertEquals("Mix", playlistSubfolder("Mix", isAudio = false, organize = true))
        assertNull(playlistSubfolder("", true, true))
    }

    @Test fun itemCarriesAlbumTrackFolderAndPrefix() {
        val n = PlaylistNaming("Mix", 7, 3, "Mix")
        val i = youTubeDownloadItem(
            "vid", "Song", "Artist", null, 140, "m4a", 0, 10, null,
            subfolder = n.folder, album = n.album, trackNo = n.index, namePrefix = playlistPrefix(n.index!!, n.width),
        )
        assertEquals("007 - Song.m4a", i.filename)
        assertEquals("Mix", i.subfolder); assertEquals("Mix", i.album); assertEquals(7, i.trackNo)
    }

    @Test fun plainItemUnchanged() {
        val i = youTubeDownloadItem("vid", "Song", null, null, 140, "m4a", 0, 10, null)
        assertEquals(fileNameFor("Song", true, 0, "m4a", "vid"), i.filename)
        assertNull(i.subfolder); assertNull(i.album); assertNull(i.trackNo)
    }

    @Test fun statusMapping() {
        fun r(id: String, s: DownloadState, v: String = "-") = YouTubeRefState("yt:$id:$v:140", s)
        val m = playlistStatusMap(listOf(
            r("a", DownloadState.COMPLETED), r("b", DownloadState.QUEUED), r("c", DownloadState.DOWNLOADING),
            r("d", DownloadState.FAILED), r("e", DownloadState.PAUSED),
            r("f", DownloadState.QUEUED), r("f", DownloadState.COMPLETED, "137"),
            YouTubeRefState("https://x/sub.srt", DownloadState.COMPLETED),
        ))
        assertEquals(PlaylistVideoStatus.DONE, m["a"])
        assertEquals(PlaylistVideoStatus.QUEUED, m["b"])
        assertEquals(PlaylistVideoStatus.QUEUED, m["c"])
        assertNull(m["d"])
        assertEquals(PlaylistVideoStatus.QUEUED, m["e"])
        assertEquals(PlaylistVideoStatus.DONE, m["f"])
        assertEquals(5, m.size)
    }
}
