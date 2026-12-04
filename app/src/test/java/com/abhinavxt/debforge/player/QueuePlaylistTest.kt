package com.abhinavxt.debforge.player

import android.net.Uri
import com.abhinavxt.debforge.data.playback.PlaylistEntry
import com.abhinavxt.debforge.data.playback.YouTubeMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QueuePlaylistTest {
    private fun t(id: String, uri: String = "file:///a", yt: YouTubeAudio? = null) = AudioTrack(id, Uri.parse(uri), id, null, null, youtube = yt)

    @Test fun mapsQueueInOrderAndSkipsPodcastStreams() {
        val q = listOf(
            t("d1"),
            t("yt:abcdefghijk:-:140"),
            t("ytaudio:abcdefghijk", "https://x/y", YouTubeAudio("abcdefghijk", 140)),
            t("https://pod/ep.mp3", "https://pod/ep.mp3")
        )
        assertEquals(
            listOf(
                PlaylistEntry.Download("d1"),
                PlaylistEntry.Download("yt:abcdefghijk:-:140"),
                PlaylistEntry.YouTube("abcdefghijk", YouTubeMode.AUDIO),
                null
            ),
            queuePlaylistEntries(q)
        )
    }
}
