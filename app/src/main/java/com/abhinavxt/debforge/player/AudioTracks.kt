package com.abhinavxt.debforge.player

import android.content.Context
import android.net.Uri
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.podcast.podcastTrackId
import com.abhinavxt.debforge.data.subscriptions.FeedItemEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.domain.DirectLinkParser
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FileKind
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.kindOf
import com.abhinavxt.debforge.download.LocalFiles
import com.abhinavxt.debforge.download.artworkFile
import com.abhinavxt.debforge.ui.media.displayTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The playable track for a finished download, or null when its file is gone or has no readable uri. */
fun audioTrackFor(context: Context, e: DownloadEntity): AudioTrack? {
    val uri = e.finalFilePath?.let { LocalFiles.uriFor(context, it) } ?: return null
    return trackOf(context, e, uri)
}

/**
 * [audioTrackFor] for a whole list, in order, skipping files that are gone. Each picked folder is listed once,
 * so a queue of hundreds of files resolves quickly. Blocking: call off the main thread.
 */
fun audioTracksFor(context: Context, entities: List<DownloadEntity>): List<AudioTrack> {
    val uris = LocalFiles.urisFor(context, entities.mapNotNull { it.finalFilePath })
    return entities.mapNotNull { e -> e.finalFilePath?.let(uris::get)?.let { trackOf(context, e, it) } }
}

internal fun trackOf(context: Context, e: DownloadEntity, uri: Uri) =
    AudioTrack(e.id, uri, e.displayTitle(), e.artist?.takeIf { it.isNotBlank() }, artworkFile(context, e.id).takeIf { it.exists() },
        isVideoFile = kindOf(e.filename) == FileKind.Video,
        albumKey = e.album?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { it + "\u0000" + (e.albumArtist?.takeIf { it.isNotBlank() } ?: e.artist).orEmpty().trim().lowercase() },
        trackNo = e.trackNo, sourceVideoId = YouTubeLinks.parseSourceRef(e.sourceRef)?.videoId, artworkVersion = artworkFile(context, e.id).lastModified())

/** Where the tapped item ([tappedId]) is in [tracks] after unplayable files were skipped; the first one if it is gone. */
internal fun startIndexOf(tracks: List<AudioTrack>, tappedId: String?): Int =
    tracks.indexOfFirst { it.id == tappedId }.coerceAtLeast(0)

/** The track for a podcast episode: the downloaded file when there is one, else the stream. Null without a playable url. */
suspend fun podcastTrack(context: Context, downloads: DownloadDao, sub: SubscriptionEntity, item: FeedItemEntity): AudioTrack? {
    val url = item.mediaUrl ?: return null
    downloads.getById(DirectLinkParser.itemId(url))
        ?.takeIf { it.state == DownloadState.COMPLETED }
        ?.let { withContext(Dispatchers.IO) { audioTrackFor(context, it) } }
        // Episodes downloaded before covers were saved have no artwork file; fall back to the feed's image.
        ?.let { t -> if (t.artworkFile == null) t.copy(artworkUrl = item.thumbUrl ?: sub.artworkUrl) else t }
        ?.let { return it }
    val uri = Uri.parse(url).takeIf { it.scheme == "http" || it.scheme == "https" } ?: return null
    return AudioTrack(
        id = podcastTrackId(sub.url, item.itemKey), uri = uri, title = item.title, artist = sub.title,
        artworkFile = null, artworkUrl = item.thumbUrl ?: sub.artworkUrl
    )
}
