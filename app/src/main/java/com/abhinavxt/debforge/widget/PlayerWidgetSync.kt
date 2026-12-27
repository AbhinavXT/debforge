package com.abhinavxt.debforge.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.transform.RoundedCornersTransformation
import android.net.Uri
import com.abhinavxt.debforge.data.playback.AudioQueueStore
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.profile.ProfileAccess
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.AudioTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the player widget in step with [AudioPlayer] while the process is alive: pushes when the
 * track, play state or Previous / Next availability changes. Position is not shown, so playing
 * causes no per-second updates.
 */
@Singleton
class PlayerWidgetSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audio: AudioPlayer,
    private val queueStore: AudioQueueStore,
    private val access: ProfileAccess,
    private val settings: SettingsStore
) {
    /** Android refused to start playback from the background: Play opens the app until something plays. */
    private val startBlocked = MutableStateFlow(false)

    @Volatile private var art: Pair<String, Bitmap>? = null

    private val drawing = LockedDraw(
        appLock = { settings.appLockFlow.first() },
        passed = { access.passed() },
        push = { PlayerWidgetRenderer.push(context, it) }
    )

    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(audio.state, startBlocked) { a, blocked ->
                if (blocked && (a.isPlaying || a.track == null)) startBlocked.value = false
                Key(a.track?.id, a.track?.title, a.track?.artist, a.isPlaying, a.hasPrevious, a.hasNext, audio.isActive && !blocked)
            }.distinctUntilChanged().collectLatest { refresh() }
        }
        // Locked until the profile is passed; redrawn as that changes.
        scope.launch { access.state.map { it.passed }.distinctUntilChanged().drop(1).collect { refresh() } }
        // Nothing of the queue while app lock is on; redrawn as that goes on or off.
        scope.launch { settings.appLockFlow.distinctUntilChanged().drop(1).collect { refresh() } }
        // The widget shows the saved queue while no player is alive: redraw once clearing has erased it.
        scope.launch { audio.queueForgotten.collect { refresh() } }
    }

    private data class Key(
        val id: String?, val title: String?, val artist: String?,
        val playing: Boolean, val hasPrevious: Boolean, val hasNext: Boolean, val live: Boolean
    )

    /** Playback could not be started from a widget tap: switch the Play button to "open the app". */
    suspend fun markStartBlocked() { if (access.passed()) startBlocked.value = true }

    /** Renders the current state now (text first, artwork once it has loaded). */
    suspend fun refresh() {
        if (PlayerWidgetRenderer.widgetIds(context).isEmpty()) return
        if (hidden()) {
            art = null
            show(LOCKED_PLAYER_STATE)
            return
        }
        if (!audio.isActive) { renderSaved(); return }
        val a = audio.state.value
        val track = a.track
        val cached = track?.let { t -> art?.takeIf { it.first == "${t.id}:${t.artworkVersion}" }?.second }
        show(stateOf(a, cached, audio.isActive && !startBlocked.value))
        if (track == null) { art = null; return }
        if (cached != null) return
        val bmp = loadArt(track) ?: return
        art = "${track.id}:${track.artworkVersion}" to bmp
        val now = audio.state.value
        if (now.track?.id == track.id) {
            show(stateOf(now, bmp, audio.isActive && !startBlocked.value))
        }
    }

    private suspend fun hidden() = settings.appLockFlow.first() || !access.passed()

    private suspend fun show(state: PlayerWidgetState) = drawing.draw(state)

    /**
     * No player in this process (it was just started, or the queue was cleared): show the saved queue's
     * current track straight from disk, without restoring anything. The buttons still reach
     * [AudioPlayer.playFromWidget], which restores when the user taps.
     */
    private suspend fun renderSaved() {
        val snap = runCatching { queueStore.load() }.getOrNull()
        val tracks = snap?.queue?.tracks.orEmpty()
        val at = tracks.indexOfFirst { it.id == snap?.position?.curId }.takeIf { it >= 0 } ?: 0
        val saved = tracks.getOrNull(at)
        if (saved == null) {
            art = null
            show(stateOf(com.abhinavxt.debforge.player.AudioState(), null, live = false))
            return
        }
        val repeatAll = snap?.queue?.repeat == com.abhinavxt.debforge.player.AudioRepeat.ALL
        val cached = art?.takeIf { it.first == saved.id }?.second
        fun state(bmp: Bitmap?) = PlayerWidgetState(
            saved.title, saved.artist, isPlaying = false, hasPrevious = true,
            hasNext = repeatAll || at < tracks.lastIndex, art = bmp, live = true, empty = false
        )
        show(state(cached))
        if (cached != null || saved.artworkUrl == null) return
        val bmp = loadArt(AudioTrack(saved.id, Uri.EMPTY, saved.title, saved.artist, null, saved.artworkUrl)) ?: return
        art = saved.id to bmp
        if (!audio.isActive) show(state(bmp))
    }

    private suspend fun loadArt(track: AudioTrack): Bitmap? {
        val data: Any = track.artworkFile?.let { f -> withContext(Dispatchers.IO) { f.takeIf { it.exists() } } } ?: track.artworkUrl ?: return null
        return try {
            val request = ImageRequest.Builder(context).data(data)
                .size(ART_PX).allowHardware(false)
                .transformations(RoundedCornersTransformation(ART_PX * 0.125f))
                .build()
            ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        /** RemoteViews bitmaps count against a binder size limit, so keep them small. */
        const val ART_PX = 256
    }
}

/**
 * Looks at the locks again right before drawing, as loading takes long enough for one to change, and draws
 * one at a time: a lock that changes during a draw is followed by its own redraw, never overwritten by it.
 */
internal class LockedDraw(
    private val appLock: suspend () -> Boolean,
    private val passed: suspend () -> Boolean,
    private val push: (PlayerWidgetState) -> Unit
) {
    private val mutex = Mutex()

    suspend fun draw(state: PlayerWidgetState) = mutex.withLock {
        runCatching {
            val lockOn = appLock()
            val open = passed()
            // A locked state asked for before an unlock is dropped: the unlock's own redraw has the content.
            if (!state.locked || lockOn || !open) push(playerState(lockOn, open, state))
        }
        Unit
    }
}
