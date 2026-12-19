package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.DirectLinkParser
import com.abhinavxt.debforge.domain.DownloadItem

/**
 * How to fetch a video found on a web page: the headers its host wants, whether it is an HLS playlist, and
 * the separate audio playlist some HLS qualities have (merged in by the player, else the video is silent).
 */
data class WebStream(
    val headers: Map<String, String>,
    val hls: Boolean,
    val audioUrl: String? = null,
    /** The master playlist the quality came from, with its [height]: played whole (ExoPlayer picks the audio group), limited to that height. */
    val masterUrl: String? = null,
    val height: Int? = null
) {
    /** What to open: the master when the quality can be picked from it, else the variant's own [url]. */
    fun playUrl(url: String): String = if (masterUrl != null && height != null) masterUrl else url

    /** Flat key/value list for an intent extra. */
    fun headerPairs(): Array<String> = headers.flatMap { listOf(it.key, it.value) }.toTypedArray()

    companion object {
        fun of(item: DownloadItem, url: String): WebStream {
            val headers = LinkedHashMap<String, String>()
            item.referer?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
            DirectLinkParser.crossOrigin(item.referer, url)?.let { headers["Origin"] = it }
            item.userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
            val hls = item.sourceRef.startsWith(DirectLinkParser.HLS_PREFIX)
            val master = item.masterUrl?.takeIf { hls && item.videoHeight != null }
            // Through the master the player handles the audio itself; the merge is the fallback.
            return WebStream(headers, hls, item.audioUrl?.takeIf { hls && master == null && it.isNotBlank() }, master, item.videoHeight.takeIf { master != null })
        }

        fun fromPairs(pairs: Array<String>?, hls: Boolean, audioUrl: String?, masterUrl: String? = null, height: Int = 0) =
            WebStream((pairs ?: emptyArray()).toList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }, hls, audioUrl, masterUrl, height.takeIf { it > 0 })
    }
}
