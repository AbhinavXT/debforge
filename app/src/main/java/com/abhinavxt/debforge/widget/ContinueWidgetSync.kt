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
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.player.ContinueThumbnails
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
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
 * Keeps the Continue watching widget in step with the saved positions while the process is alive (only
 * the app writes them). Updates when the titles or their progress change, at most once every
 * [MIN_INTERVAL_MS].
 */
@Singleton
class ContinueWidgetSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val positions: PlaybackPositions,
    private val metaDao: MediaMetaDao
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            positions.all
                .map { continueTiles(it) }
                .distinctUntilChanged(::sameOnWidget)
                .conflate()
                .collect { tiles ->
                    runCatching { push(tiles) }
                    delay(MIN_INTERVAL_MS)
                }
        }
    }

    /** Renders the saved positions as they are now. */
    suspend fun refresh() {
        runCatching { push(continueTiles(positions.all.first())) }
    }

    private suspend fun push(tiles: List<ContinueTile>) {
        if (ContinueWidgetRenderer.widgetIds(context).isEmpty()) return
        val art = coroutineScope {
            tiles.map { t -> async { withTimeoutOrNull(ART_TIMEOUT_MS) { loadArt(t) }?.let { t.itemId to it } } }
                .awaitAll().filterNotNull().toMap()
        }
        ContinueWidgetRenderer.push(context, tiles, art)
    }

    /** The poster already looked up for this title, else a frame of the downloaded file, else none. */
    private suspend fun loadArt(tile: ContinueTile): Bitmap? = try {
        val data: Any? = metaDao.get(ReleaseNameParser.parse(tile.filename).groupKey)?.posterPath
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
