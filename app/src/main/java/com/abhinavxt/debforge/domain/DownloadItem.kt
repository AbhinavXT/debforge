package com.abhinavxt.debforge.domain

/**
 * A downloadable file as the UI and engine consume it. Every provider maps its
 * own API shape into this, so nothing above the provider layer knows whether a
 * file came from Real-Debrid, TorBox, or anything added later.
 *
 *  - [id]             globally unique + stable across refreshes. Providers
 *                     namespace their ids (e.g. "tb:torrent:12:3") so two
 *                     services can never collide in the local DB.
 *  - [sourceRef]      opaque handle the SAME provider can turn back into a
 *                     fresh direct URL via [com.abhinavxt.debforge.data.provider.DebridProvider.resolveLink].
 *                     RD: the original hoster link. TorBox: "kind:itemId:fileId".
 *  - [downloadUrl]    direct URL if the listing already carries one (RD does),
 *                     null if it must be resolved lazily at download time
 *                     (TorBox mints links on demand via /requestdl).
 *  - [host]           short origin label for the subtitle and search
 *                     (RD: hoster domain, TorBox: "Torrent · <torrent name>").
 *  - [maxConnections] parallel-connection cap for the chunked downloader.
 *  - [addedAt]        ISO-8601 timestamp used for date sorting.
 */
data class DownloadItem(
    val id: String,
    val provider: ProviderId,
    val filename: String,
    val sourceRef: String,
    val downloadUrl: String?,
    val host: String,
    val filesize: Long,
    val maxConnections: Int,
    val addedAt: String?,
    /** Torrent / job this file belongs to (provider-specific ref), if any. */
    val parentRef: String? = null,
    /** Human name of that torrent / job. */
    val parentName: String? = null,
    /**
     * Path inside the torrent ("Subs/Show.S01E02/2_English.srt") when the
     * service reports it; [filename] is only the last part. Used to match
     * subtitle files to their episode.
     */
    val path: String? = null,
    /** Sent with every download request: the page and browser a file was found with (in-app browser only). */
    val referer: String? = null,
    val userAgent: String? = null,
    /** A stream's separate audio playlist; the engine combines it with the video. */
    val audioUrl: String? = null,
    /** Human title and artist (YouTube downloads); null falls back to [filename]. */
    val title: String? = null,
    val artist: String? = null,
    /** A found stream quality: the master playlist it came from and its picture height (the player plays the master for the sound). */
    val masterUrl: String? = null,
    val videoHeight: Int? = null,
    /** Folder under the download root this file goes to; wins over the organise-library layout. Null = decided by the settings. */
    val subfolder: String? = null,
    /** Album (playlist name) and 1-based track number, stored on the row (YouTube playlist downloads). */
    val album: String? = null,
    val trackNo: Int? = null,
)

/** One page of a provider listing. [hasMore] drives infinite scroll. */
data class Page<T>(val items: List<T>, val hasMore: Boolean)

/**
 * Lightweight result wrapper for one-shot repository calls so the ViewModel can
 * branch on success/failure without exceptions leaking into UI code.
 */
sealed interface DataResult<out T> {
    data class Success<T>(val data: T) : DataResult<T>
    data class Error(val message: String, val cause: Throwable? = null) : DataResult<Nothing>
}
