package com.abhinavxt.debforge.download

import android.os.Build
import com.abhinavxt.debforge.data.local.ChunkDao
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.youtube.YouTubeException
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.HlsPlaylist
import com.abhinavxt.debforge.domain.YouTubeFormats
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.domain.pickDefaultChoice
import com.abhinavxt.debforge.ui.browse.formatSize
import com.abhinavxt.debforge.ui.youtube.settledName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** A failure no retry can fix. */
class PermanentDownloadException(message: String) : IOException(message)

/**
 * Turns a `yt:` row into the pieces [HlsDownloader] downloads: the video
 * stream (if any) and the audio stream, each cut into [PIECE] byte ranges
 * (YouTube throttles a plain whole-file GET to a crawl, ranged requests run
 * at full speed). The video is re-resolved on every attempt because stream
 * URLs expire; the itags in the source ref pick the same streams each time,
 * so the same length gives the same pieces and a resume can continue.
 */
@Singleton
class YouTubeSource @Inject constructor(
    private val resolver: YouTubeResolver,
    private val chunkDao: ChunkDao,
    private val dao: DownloadDao,
    private val paths: DownloadPaths,
    private val gate: YouTubeGate
) {
    /** One lookup at a time, so a block costs one request rather than one per file. */
    private val resolving = Mutex()

    /** The lookup, replaceable in tests. */
    internal var resolve: suspend (String) -> YouTubeVideo = { resolver.resolve(it) }

    /** The row as it is after settling, and its tracks: video first (absent for audio only), then audio. */
    class Resolved(val entity: DownloadEntity, val media: List<HlsPlaylist.Media>, val generation: Int)

    companion object {
        const val PIECE = 4_000_000L

        /** [length] bytes as consecutive ranges of [piece] bytes, the last one short; none for length <= 0. */
        fun planPieces(url: String, length: Long, piece: Long = PIECE): List<HlsPlaylist.Segment> {
            if (length <= 0 || piece <= 0) return emptyList()
            return (0 until (length + piece - 1) / piece).map { i ->
                HlsPlaylist.Segment(url, i * piece, minOf(piece, length - i * piece), null)
            }
        }

        /** Not enough room for what's left of the streams plus the joined file; [written] is already on disk. */
        fun spaceError(total: Long, free: Long?, written: Long = 0L): String? {
            val needed = (total - written).coerceAtLeast(0L) + total
            return if (free != null && free < needed)
                "Not enough space: needs ${formatSize(needed)}, ${formatSize(free)} free. Free up space, then retry."
            else null
        }
    }

    /** Throws when it can't be downloaded. A row queued without resolving gets its format here, from the same lookup. */
    suspend fun tracks(entity: DownloadEntity): Resolved {
        var ref = YouTubeLinks.parseSourceRef(entity.sourceRef) ?: throw IOException("Bad YouTube link")
        var generation = 0
        val video = resolving.withLock {
            if (gate.waitMs() > 0) throw YouTubeException.Blocked()
            generation = gate.generation
            try {
                resolve("https://www.youtube.com/watch?v=${ref.videoId}")
            } catch (e: YouTubeException.Blocked) {
                gate.onBlocked()
                throw e
            }
        }
        val row = settle(entity, video)
        ref = YouTubeLinks.parseSourceRef(row.sourceRef) ?: throw IOException("Bad YouTube link")
        val media = listOfNotNull(ref.videoItag, ref.audioItag).map { itag ->
            val stream = video.streams.firstOrNull { it.itag == itag }
                ?: throw IOException("YouTube no longer offers this format. Add the video again.")
            val pieces = planPieces(stream.url, stream.contentLength)
            if (pieces.isEmpty()) throw IOException("YouTube didn't report the size of this format")
            HlsPlaylist.Media(pieces, null, video.durationSec.toDouble(), live = false, drm = false)
        }
        val total = media.sumOf { m -> m.segments.sumOf { it.length ?: 0L } }
        val written = chunkDao.getForDownload(row.id).sumOf { it.bytesWritten }
        spaceError(total, DownloadFiles.availableBytes(row.partFilePath!!), written)?.let { throw IOException(it) }
        return Resolved(row, media, generation)
    }

    /**
     * Picks the format of a row queued without one and writes its itags, name, paths and size. A settled row comes
     * back unchanged. Throws [CancellationException] when the row is no longer running (paused or removed).
     */
    internal suspend fun settle(entity: DownloadEntity, video: YouTubeVideo): DownloadEntity {
        val ref = YouTubeLinks.parseSourceRef(entity.sourceRef) ?: return entity
        val pick = ref.pick ?: return entity
        val choices = YouTubeFormats.choices(video.streams, Build.VERSION.SDK_INT, video.durationSec)
        val c = pickDefaultChoice(choices, pick)
            ?: throw PermanentDownloadException("YouTube offers no downloadable format for this video")
        val sourceRef = YouTubeLinks.sourceRef(ref.videoId, c.videoItag, c.audioItag)
        val name = settledName(entity.filename, pick.height, c)
        return paths.lock.withLock {
            if (dao.isSourceRefUsed(sourceRef, entity.id)) throw PermanentDownloadException("Already in your downloads")
            val final = if (name == entity.filename) entity.finalFilePath!! else paths.sibling(entity.finalFilePath!!, name)
            val part = DownloadFiles.partPathFor(final)
            if (dao.settleYouTube(entity.id, sourceRef, name, part, final, c.estimatedBytes) == 0) {
                throw CancellationException("Download was stopped")
            }
            entity.copy(sourceRef = sourceRef, filename = name, partFilePath = part, finalFilePath = final, filesize = c.estimatedBytes)
        }
    }
}
