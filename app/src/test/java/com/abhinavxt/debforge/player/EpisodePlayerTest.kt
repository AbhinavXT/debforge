package com.abhinavxt.debforge.player

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EpisodePlayerTest {

    /** One item, playing at [positionMs]; no next / previous of its own. */
    private class FakePlayer(var positionMs: Long = 0) : SimpleBasePlayer(Looper.getMainLooper()) {
        var seekedTo: Long? = null
        private var item = "only"
        private var title = "First"
        private var playbackState = Player.STATE_BUFFERING
        private var playing = false

        fun change(item: String = this.item, title: String = this.title, state: Int = playbackState, playing: Boolean = this.playing, positionMs: Long = this.positionMs) {
            this.item = item; this.title = title; playbackState = state; this.playing = playing; this.positionMs = positionMs
            invalidateState()
        }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE).build())
            .setPlaylist(listOf(MediaItemData.Builder(item).setDurationUs(60_000_000)
                .setMediaItem(MediaItem.Builder().setMediaId(item).setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build())
                .build()))
            .setPlaybackState(playbackState)
            .setPlayWhenReady(playing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setContentPositionMs(positionMs)
            .build()

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            seekedTo = positionMs
            return Futures.immediateVoidFuture()
        }
    }

    private var next = true
    private var previous = true
    private var wentNext = 0
    private var wentBack = 0

    private fun wrap(fake: FakePlayer) = EpisodePlayer(fake, { next }, { previous }, { wentNext++ }, { wentBack++ })

    @Test fun advertisesNextOnlyWhenThereIsOne() {
        val p = wrap(FakePlayer())
        assertTrue(p.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(p.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(p.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) // the real player's commands stay
        next = false
        assertFalse(p.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertFalse(p.hasNextMediaItem())
    }

    @Test fun nextGoesToTheNextEpisode() {
        val p = wrap(FakePlayer())
        p.seekToNext()
        p.seekToNextMediaItem()
        assertEquals(2, wentNext)
        next = false
        p.seekToNext()
        assertEquals(2, wentNext)
    }

    @Test fun previousNearTheStartGoesBackAnEpisode() {
        val p = wrap(FakePlayer(positionMs = 2_000))
        p.seekToPrevious()
        assertEquals(1, wentBack)
    }

    @Test fun previousLaterRestartsThisEpisode() {
        val fake = FakePlayer(positionMs = 600_000)
        val p = wrap(fake)
        p.seekToPrevious()
        org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, wentBack)
        assertEquals(0L, fake.seekedTo)
    }

    @Test fun listenersSeeEpisodeCommands() {
        val p = wrap(FakePlayer())
        var seen: Player.Commands? = null
        p.addListener(object : Player.Listener {
            override fun onAvailableCommandsChanged(availableCommands: Player.Commands) { seen = availableCommands }
        })
        p.queueChanged()
        assertTrue(seen!!.contains(Player.COMMAND_SEEK_TO_NEXT))
        next = false
        p.queueChanged()
        assertFalse(seen!!.contains(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test fun listenersFollowASwitchPlayPauseAndSeek() {
        val fake = FakePlayer()
        val p = wrap(fake)
        var title: CharSequence? = null
        var state = 0
        var playing = false
        var events = 0
        val listener = object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) { title = mediaMetadata.title }
            override fun onPlaybackStateChanged(playbackState: Int) { state = playbackState }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
            override fun onEvents(player: Player, e: Player.Events) { events++ }
        }
        p.addListener(listener)
        assertEquals(Player.STATE_BUFFERING, p.playbackState) // SimpleBasePlayer reports changes from its first read on
        fake.change(item = "second", title = "Second", state = Player.STATE_READY, playing = true)
        idle()
        assertEquals("Second", title)
        assertEquals(Player.STATE_READY, state)
        assertTrue(playing)
        assertTrue(events > 0)
        fake.change(playing = false)
        idle()
        assertFalse(playing)
        p.removeListener(listener)
        val before = events
        fake.change(title = "Third", playing = true)
        idle()
        assertEquals(before, events)
        assertEquals("Second", title)
    }

    private fun idle() = org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
}
