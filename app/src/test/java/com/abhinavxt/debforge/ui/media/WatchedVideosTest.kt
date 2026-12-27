package com.abhinavxt.debforge.ui.media

import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.data.playback.PlaybackEntity
import com.abhinavxt.debforge.domain.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchedVideosTest {
    private fun video(id: String) = DownloadEntity(
        id = id, provider = ProviderId.REAL_DEBRID, filename = "$id.mkv", sourceRef = "", downloadUrl = "", host = "",
        filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED, finalFilePath = "/v/$id.mkv"
    )

    private fun pos(id: String, p: Long, d: Long, finished: Boolean = false) = PlaybackEntity(
        profileId = 1, itemId = id, provider = ProviderId.REAL_DEBRID, sourceRef = "r", filename = "$id.mkv", title = id,
        showKey = null, positionMs = p, durationMs = d, finished = finished, updatedAt = 0L
    )

    private val videos = listOf("a", "b", "c", "d", "e", "f").map(::video)

    @Test fun onlyFinishedCount() {
        val map = mapOf(
            "a" to pos("a", 1_150_000, 1_200_000),          // end credits
            "b" to pos("b", 100_000, 1_200_000, finished = true), // marked
            "c" to pos("c", 600_000, 1_200_000),            // half way
            "d" to pos("d", 10_000, 1_200_000)              // peek
        )
        assertEquals(listOf("a", "b"), watchedVideos(videos, map).map { it.id })
    }

    @Test fun unplayedAndUnknownLengthAreKept() {
        val map = mapOf("e" to pos("e", 500_000, 0))
        assertEquals(emptyList<String>(), watchedVideos(videos, map).map { it.id })
    }

    @Test fun notLoadedYieldsNothing() = assertEquals(0, watchedVideos(videos, null).size)

    @Test fun videoInUseIsKept() {
        val map = mapOf("a" to pos("a", 1_150_000, 1_200_000), "b" to pos("b", 1_150_000, 1_200_000))
        assertEquals(listOf("b"), watchedVideos(videos, map, inUseId = "a").map { it.id })
    }
}
