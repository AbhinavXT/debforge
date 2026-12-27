package com.abhinavxt.debforge.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Scale
import coil.transform.RoundedCornersTransformation
import com.abhinavxt.debforge.data.metadata.MediaMetaDao
import com.abhinavxt.debforge.data.playback.PlaybackPositions
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.ProfileRepository
import com.abhinavxt.debforge.player.ContinueThumbnails
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the Continue watching widget in step with the saved positions, their posters and the locks while
 * the process is alive. Changes during playback are drawn at most once every [MIN_INTERVAL_MS]; [flush],
 * the end of a playback session and a lock going on or off draw at once.
 */
@Singleton
class ContinueWidgetSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val positions: PlaybackPositions,
    private val metaDao: MediaMetaDao,
    private val settings: SettingsStore,
    private val profiles: ProfileRepository,
    private val active: ActiveProfile
) {
    private val flushes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** One draw at a time, each reading the latest state, so an older one never lands on top. */
    private val drawing = Mutex()

    fun start(scope: CoroutineScope) {
        scope.launch {
            states().distinctUntilChanged(::sameOnWidget).conflate().collect {
                refresh()
                delay(MIN_INTERVAL_MS)
            }
        }
        scope.launch {
            merge(
                flushes, positions.sessionEnds,
                settings.appLockFlow.distinctUntilChanged().drop(1).map { },
                profileLocked().drop(1).map { }
            )
                .collect {
                    positions.awaitWrites()
                    refresh()
                }
        }
    }

    /** The app is leaving the screen and may be frozen soon: don't wait out the throttle. */
    fun flush() {
        flushes.tryEmit(Unit)
    }

    /** Renders things as they are now. */
    suspend fun refresh() {
        drawing.withLock {
            runCatching {
                if (ContinueWidgetRenderer.widgetIds(context).isNotEmpty()) push(states().first())
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun states(): Flow<ContinueState> {
        val tiles = positions.all.map { continueTiles(it) }.flatMapLatest { tiles ->
            metaDao.observe(tiles.map { it.groupKey }).map { cached ->
                val posters = cached.associate { it.cacheKey to it.posterPath }
                tiles.map { it.copy(poster = posters[it.groupKey]) }
            }
        }
        return combine(settings.appLockFlow, profileLocked(), tiles) { app, profile, shown -> continueState(app || profile, shown) }
    }

    private fun profileLocked(): Flow<Boolean> = combine(profiles.profiles, active.id, profiles.unlockedIds) { all, _, _ ->
        // Read now, not as combined: a switch marks the new profile passed before making it active.
        activeLocked(all, active.current, profiles.unlockedIds.value) { !profiles.lockNeedsPin() }
    }.distinctUntilChanged()

    private suspend fun push(state: ContinueState) {
        val art = coroutineScope {
            state.tiles.map { t -> async { withTimeoutOrNull(ART_TIMEOUT_MS) { loadArt(t) }?.let { t.itemId to it } } }
                .awaitAll().filterNotNull().toMap()
        }
        ContinueWidgetRenderer.push(context, state, art)
    }

    /** The poster already looked up for this title, else a frame of the downloaded file, else none. */
    private suspend fun loadArt(tile: ContinueTile): Bitmap? = try {
        val data: Any? = tile.poster
            ?: ContinueThumbnails.load(context, tile.itemId, tile.positionMs, tile.durationMs)
        data?.let {
            val request = ImageRequest.Builder(context).data(it)
                .size(ART_WIDTH, ART_HEIGHT).scale(Scale.FILL).allowHardware(false)
                .transformations(RoundedCornersTransformation(ART_WIDTH * 0.08f))
                .build()
            ((context.imageLoader.execute(request) as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val MIN_INTERVAL_MS = 15_000L
        const val ART_TIMEOUT_MS = 5_000L
        /** RemoteViews bitmaps count against a size limit, so keep them small. */
        const val ART_WIDTH = 160
        const val ART_HEIGHT = 240
    }
}
