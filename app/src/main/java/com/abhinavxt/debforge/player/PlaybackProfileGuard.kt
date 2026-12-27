package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.data.history.PlayHistory
import com.abhinavxt.debforge.data.playback.PlaybackPositions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Ends all playback before the active profile changes, so nothing of one profile's goes on under another. */
@Singleton
class PlaybackProfileGuard @Inject constructor(
    private val video: VideoLauncher,
    private val audio: AudioPlayer,
    private val positions: PlaybackPositions,
    private val history: PlayHistory,
    private val scrobbler: TraktScrobbler
) {
    /**
     * Call before changing the active profile. Saves the final positions and history of the profile that was playing,
     * sends its Trakt stop, stops video and audio and closes the video's screen. Returns once the writes are done;
     * Trakt is waited for only [SCROBBLE_WAIT_MS], so an offline device can still switch (the stop names its account).
     */
    suspend fun stopForProfileSwitch() = withContext(Dispatchers.Main.immediate) {
        // Video first: closing it tells the parked audio queue where it got to.
        val screen = video.session.host
        video.close()
        screen?.close() // a TV's PlayerActivity; in-app the video is already gone
        audio.stopForProfileSwitch()
        positions.awaitWrites()
        history.awaitWrites()
        withTimeoutOrNull(SCROBBLE_WAIT_MS) { scrobbler.awaitSends() }
        // Anything started during the waits above (a car, a media key) started under the old profile. Nothing
        // suspends from here to the change of id, so this leaves nothing playing across it.
        val late = video.session.host
        video.close()
        late?.close()
        audio.stopLateStart()
    }

    private companion object {
        const val SCROBBLE_WAIT_MS = 5_000L
    }
}
