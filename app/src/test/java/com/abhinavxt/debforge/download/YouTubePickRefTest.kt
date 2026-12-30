package com.abhinavxt.debforge.download

import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.FormatChoice
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.ui.youtube.fileNameFor
import com.abhinavxt.debforge.ui.youtube.settledName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YouTubePickRefTest {
    private val id = "vid00000001"

    private fun choice(height: Int, ext: String) =
        FormatChoice(if (height > 0) 136 else null, 140, ext, 10, false, height, 30, Container.MP4, 0)

    @Test fun refRoundTripAndPick() {
        val expected = mapOf(
            DefaultQuality.P1080 to "yt:$id:-1080:0", DefaultQuality.P720 to "yt:$id:-720:0",
            DefaultQuality.P480 to "yt:$id:-480:0", DefaultQuality.BEST to "yt:$id:0:0",
            DefaultQuality.AUDIO to "yt:$id:-:0",
        )
        for ((quality, ref) in expected) {
            assertEquals(ref, YouTubeLinks.sourceRef(id, YouTubeLinks.pickVideoItag(quality), 0))
            val parsed = YouTubeLinks.parseSourceRef(ref)!!
            assertEquals(id, parsed.videoId)
            assertEquals(quality, parsed.pick)
            assertEquals(quality == DefaultQuality.AUDIO, parsed.videoItag == null)
        }
        assertEquals("yt:$id:-1080:0", YouTubeLinks.sourceRef(id, YouTubeLinks.pickVideoItag(DefaultQuality.ASK), 0))
    }

    @Test fun realItagsHaveNothingToPick() {
        assertNull(YouTubeLinks.parseSourceRef("yt:$id:136:140")!!.pick)
        assertNull(YouTubeLinks.parseSourceRef("yt:$id:-:140")!!.pick)
    }

    @Test fun settledNameReplacesTheHeightTagAndKeepsThePrefix() {
        assertEquals("007 - A [480p].mp4", settledName("007 - A [720p].mp4", 720, choice(480, "mp4")))
        assertEquals("007 - A [720p].webm", settledName("007 - A [720p].mp4", 720, choice(720, "webm")))
    }

    @Test fun settledNameLeavesBracketsOfTheTitle() {
        assertEquals("A [720p] [live] [480p].mp4", settledName("A [720p] [live] [720p].mp4", 720, choice(480, "mp4")))
        // Best and audio were queued without a tag, so a title ending like one stays.
        assertEquals("A [720p] [1080p].mp4", settledName("A [720p].mp4", 0, choice(1080, "mp4")))
        assertEquals("A [720p].weba", settledName("A [720p].m4a", 0, choice(0, "weba")))
    }

    @Test fun unknownHeightHasNoTag() {
        assertEquals("A.mp4", fileNameFor("A", false, 0, "mp4"))
        assertEquals("A.mp4", settledName("A.mp4", 0, choice(0, "mp4").copy(videoItag = 18)))
    }
}
