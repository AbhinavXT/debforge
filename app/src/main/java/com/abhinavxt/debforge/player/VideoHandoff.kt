package com.abhinavxt.debforge.player

import android.content.Context
import android.net.Uri
import android.util.Log
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FormatChoice
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.ui.youtube.isAudio
import com.abhinavxt.debforge.domain.YouTubeFormats
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.download.LocalFiles
import com.abhinavxt.debforge.download.youtube.EnqueueMode
import com.abhinavxt.debforge.download.youtube.choiceForMode
import com.abhinavxt.debforge.player.youtube.SubtitleChoice
import com.abhinavxt.debforge.player.youtube.YouTubeStreaming
import com.abhinavxt.debforge.player.youtube.pickSubtitle
import com.abhinavxt.debforge.ui.browse.PlayRequest
import com.abhinavxt.debforge.ui.browse.youTubePlayRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The outcome of [VideoHandoff.watchRequest]. */
sealed interface WatchResult {
    data class Ready(val request: PlayRequest) : WatchResult
    /** The downloaded file is gone. */
    object FileMissing : WatchResult
    /** The stream could not be looked up or has no video. */
    object StreamFailed : WatchResult
}

/** A streamed YouTube video ready to open: the play request and the video it was looked up from. */
data class YouTubeOpen(val request: PlayRequest, val video: com.abhinavxt.debforge.domain.YouTubeVideo)

/** Switching one item between the video player and the audio player. */
@Singleton
class VideoHandoff @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val localPlayback: LocalPlayback,
    private val resolver: YouTubeResolver,
    private val settings: SettingsStore
) {
    private var carried: Pair<String, SubtitleChoice>? = null

    /** The subtitle on in the video of [videoId] when it went to audio (null: none), for "Watch video" to bring back. */
    @Synchronized fun carrySubtitle(videoId: String, choice: SubtitleChoice?) { carried = choice?.let { videoId to it } }

    /**
     * The subtitle carried over for [videoId]. [use]: it is used up (and one carried for another video dropped);
     * without, it is only read, so a queue's lookups ahead of time leave it for the "Watch video" it was meant for.
     */
    @Synchronized internal fun carriedSubtitle(videoId: String, use: Boolean): SubtitleChoice? =
        carried?.takeIf { it.first == videoId }?.second.also { if (use) carried = null }

    /**
     * The audio track for the video being watched: a local download by [itemId] (its download id), or a streamed YouTube
     * video by [videoId], using [audioUrl] and [audioItag] when known (else the audio player looks the stream up).
     * Null for a debrid or Library stream, or a download that is gone.
     */
    suspend fun audioTrackForVideo(
        itemId: String,
        videoId: String?,
        title: String,
        channel: String? = null,
        audioUrl: String? = null,
        audioItag: Int? = null
    ): AudioTrack? {
        if (videoId != null) {
            return AudioTrack(
                id = YouTubeStreaming.streamPositionKey(videoId, audioOnly = true),
                uri = audioUrl?.let { Uri.parse(it) } ?: Uri.EMPTY,
                title = title,
                artist = channel?.ifBlank { null },
                artworkFile = null,
                artworkUrl = com.abhinavxt.debforge.data.playback.PlaylistEntry.thumbnailUrl(videoId),
                youtube = YouTubeAudio(videoId, audioItag ?: 0)
            )
        }
        val row = withContext(Dispatchers.IO) { downloadDao.getById(itemId) } ?: return null
        if (row.state != DownloadState.COMPLETED) return null
        return withContext(Dispatchers.IO) { audioTrackFor(context, row) }?.takeIf { it.canWatch }
    }

    /** The video to open for [track]: a local video file, a local video download of the YouTube video, else its stream. */
    suspend fun watchRequest(track: AudioTrack): WatchResult {
        val yt = track.youtube
        if (yt == null) {
            if (!track.isVideoFile) return WatchResult.FileMissing
            return localPlayback.requestFor(track.id)?.let { WatchResult.Ready(it) } ?: WatchResult.FileMissing
        }
        localVideoRequest(yt.videoId)?.let { return WatchResult.Ready(it) }
        return youTubeVideoRequest(yt.videoId)?.let { WatchResult.Ready(it) } ?: WatchResult.StreamFailed
    }

    /**
     * A completed local video download of the YouTube video [videoId] whose file is still there (M16: local first); null when none.
     * [setUpNext]: as in [LocalPlayback.requestFor]. [accept] narrows which downloads will do.
     */
    suspend fun localVideoRequest(videoId: String, setUpNext: Boolean = true, accept: (YouTubeLinks.Ref) -> Boolean = { true }): PlayRequest? {
        val rows = downloadsOf(videoId, accept)
        return preferredVideoDownload(rows.map { YouTubeDownloadRow(it.id, it.sourceRef) }, videoId)
            ?.let { localPlayback.requestFor(it, setUpNext) }
    }

    /**
     * The downloaded copy of [videoId] to listen to: an audio-only one, else a video file's sound; null when none.
     * [accept] narrows which downloads will do.
     */
    suspend fun localAudioTrack(videoId: String, accept: (YouTubeLinks.Ref) -> Boolean = { true }): AudioTrack? {
        val rows = downloadsOf(videoId, accept)
        val id = preferredLocalDownloads(rows.map { YouTubeDownloadRow(it.id, it.sourceRef) })[videoId]
        return withContext(Dispatchers.IO) { rows.firstOrNull { it.id == id }?.let { audioTrackFor(context, it) } }
    }

    /** The completed downloads of the YouTube video [videoId] whose files are still there. */
    private suspend fun downloadsOf(videoId: String, accept: (YouTubeLinks.Ref) -> Boolean) = withContext(Dispatchers.IO) {
        downloadDao.completed().filter { row ->
            val ref = YouTubeLinks.parseSourceRef(row.sourceRef)
            ref != null && ref.videoId == videoId && accept(ref) && row.finalFilePath?.let { LocalFiles.exists(it) } == true
        }
    }

    /** The streamed video of [videoId] at the user's default video quality; null when it cannot be resolved. */
    suspend fun youTubeVideoRequest(videoId: String): PlayRequest? = youTubeVideo(videoId)?.request

    /**
     * Like [youTubeVideoRequest], with the looked-up video too (title, channel, description, related). [useCarried]
     * (the default) uses up the subtitle carried over from audio; without it the carried one is only read, so a
     * queue's lookups leave it for the "Watch video" it was meant for.
     */
    suspend fun youTubeVideo(videoId: String, useCarried: Boolean = true): YouTubeOpen? = try {
        // The resolver takes a link, not a bare id: a bare id is "not a video link" and always failed.
        val video = resolver.resolve(YouTubeLinks.watchUrl(videoId))
        val choices = YouTubeFormats.choices(video.streams, android.os.Build.VERSION.SDK_INT, video.durationSec)
        choiceForMode(choices, EnqueueMode.VIDEO, settings.youTubeQualityFlow.first())
            ?.let { youTubePlayRequest(video, it, listOfNotNull(pickSubtitle(video.subtitles, carriedSubtitle(videoId, use = useCarried)))) }
            ?.let { YouTubeOpen(it, video) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("VideoHandoff", "Opening YouTube video $videoId failed", e)
        null
    }
}

/**
 * Whether the downloaded copy [ref] will do for the quality [wanted] the user picked (null: none picked, any copy
 * does): the same format, or for video the same height ([streams] tell the copy's).
 */
internal fun acceptsCopy(ref: YouTubeLinks.Ref, wanted: FormatChoice?, streams: List<YouTubeStream>): Boolean = wanted == null ||
    if (wanted.isAudio) ref.audioItag == wanted.audioItag
    else ref.videoItag == wanted.videoItag || streams.firstOrNull { it.itag == ref.videoItag }?.height == wanted.height
