package com.abhinavxt.debforge.player.session

import androidx.media3.common.C
import com.abhinavxt.debforge.ui.browse.YtStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VideoFollowUpTest {

    @Test fun metadataFollowsTheStream() {
        val m = videoMetadata("Song", YtStream("ref", "abc123", "audio", 720, uploader = "Channel"))
        assertEquals("Song", m.title.toString())
        assertEquals("Channel", m.artist.toString())
        assertTrue(m.artworkUri.toString().contains("abc123"))
    }

    @Test fun aFileHasOnlyItsTitle() {
        val m = videoMetadata("Film", null)
        assertEquals("Film", m.title.toString())
        assertNull(m.artist)
        assertNull(m.artworkUri)
    }

    @Test fun theFinishedMarkNeedsOnlyTheLastDuration() {
        assertEquals(60_000L to 60_000L, spotToSave(55_000, 60_000, ended = true))
        assertEquals(55_000L to 60_000L, spotToSave(55_000, 60_000, ended = false))
        assertNull(spotToSave(55_000, 0, ended = true))
        assertNull(spotToSave(55_000, C.TIME_UNSET, ended = true))
    }

    @Test fun aReloadNeverUnpauses() {
        assertFalse(playsAfterReload(held = true, playWhenReady = false, asked = false))
        assertFalse(playsAfterReload(held = true, playWhenReady = true, asked = true))
        assertFalse(playsAfterReload(held = false, playWhenReady = false, asked = false))
        assertTrue(playsAfterReload(held = false, playWhenReady = true, asked = false))
        assertTrue(playsAfterReload(held = false, playWhenReady = false, asked = true))
    }
}
