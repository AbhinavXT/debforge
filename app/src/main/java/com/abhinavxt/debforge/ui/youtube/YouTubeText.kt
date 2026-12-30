package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.data.youtube.YouTubeException
import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.FormatChoice
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.ui.browse.formatSize
import java.util.Locale

/** Why the screen shows an error; each kind has its own friendly string. */
enum class YouTubeErrorKind { NOT_LINK, PLAYLIST, SIGN_IN, UNAVAILABLE, NETWORK, BLOCKED, GENERIC }

fun errorKind(e: Throwable): YouTubeErrorKind = when (e) {
    is YouTubeException.PlaylistOnly -> YouTubeErrorKind.PLAYLIST
    is YouTubeException.SignInRequired -> YouTubeErrorKind.SIGN_IN
    is YouTubeException.Unavailable -> YouTubeErrorKind.UNAVAILABLE
    is YouTubeException.NotAVideoLink -> YouTubeErrorKind.NOT_LINK
    is YouTubeException.Network -> YouTubeErrorKind.NETWORK
    is YouTubeException.Blocked -> YouTubeErrorKind.BLOCKED
    else -> YouTubeErrorKind.GENERIC
}

/** True when [text] holds a single-video link or a playlist link the resolver can explain. */
fun looksLikeYouTube(text: String) = YouTubeLinks.videoId(text) != null || YouTubeLinks.isPlaylistOnly(text)

/** "youtu.be/abc" -> "youtu.be"; used for the clipboard chip. */
fun linkHost(text: String): String =
    text.split(Regex("\\s+")).firstOrNull { "youtu" in it }
        ?.let { Regex("(?:https?://)?(?:www\\.|m\\.|music\\.)?([^/\\s?#]+)").find(it)?.groupValues?.get(1) }
        ?: "YouTube"

val FormatChoice.isAudio get() = videoItag == null

fun choiceLabel(c: FormatChoice): String =
    if (c.isAudio) "${if (c.container == Container.M4A) "M4A" else "Opus"} · ${c.audioBitrateBps / 1000} kbps"
    else "${c.height}p${if (c.fps > 30) c.fps.toString() else ""} · ${if (c.container == Container.WEBM) "WebM" else "MP4"}"

fun sizeText(c: FormatChoice): String = (if (c.isEstimate) "~" else "") + formatSize(c.estimatedBytes)

fun durationText(sec: Long): String {
    val h = sec / 3600
    val m = sec / 60 % 60
    val s = sec % 60
    val locale = Locale.getDefault() // same rule as formatSize: the device locale
    return if (h > 0) String.format(locale, "%d:%02d:%02d", h, m, s) else String.format(locale, "%d:%02d", m, s)
}

/** File systems cap a name at 255 bytes; leave room for " [1080p].ext" and a " (1)" duplicate suffix. */
private const val MAX_TITLE_BYTES = 200

/** [s] cut to at most [maxBytes] of UTF-8, never inside a surrogate pair. */
internal fun truncateUtf8(s: String, maxBytes: Int): String {
    var bytes = 0
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val n = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
        if (bytes + n > maxBytes) break
        bytes += n
        i += Character.charCount(cp)
    }
    return s.substring(0, i)
}

/** `<title> [1080p].mp4` or `<title>.m4a`, with characters illegal in file names removed; [fallback] names an empty title. */
fun fileNameFor(title: String, c: FormatChoice, fallback: String = "YouTube video", prefix: String = ""): String =
    fileNameFor(title, c.isAudio, c.height, c.extension, fallback, prefix)

/** [prefix] (a playlist number like "007 - ") comes out of the title's byte budget, so the name still fits. */
fun fileNameFor(title: String, isAudio: Boolean, height: Int, extension: String, fallback: String = "YouTube video", prefix: String = ""): String {
    val budget = (MAX_TITLE_BYTES - prefix.toByteArray(Charsets.UTF_8).size).coerceAtLeast(0)
    val clean = truncateUtf8(title.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "").replace(Regex("\\s+"), " ").trim(), budget)
        .trim().trimEnd('.').ifBlank { fallback }
    return if (isAudio || height <= 0) "$prefix$clean.$extension" else "$prefix$clean [${height}p].$extension"
}

/** The name of a row queued without resolving once [c] is picked; [taggedHeight] is the height tag it was queued with (0 = none). */
fun settledName(oldName: String, taggedHeight: Int, c: FormatChoice): String {
    var stem = oldName.substringBeforeLast('.')
    if (taggedHeight > 0) stem = stem.removeSuffix(" [${taggedHeight}p]")
    return if (c.isAudio || c.height <= 0) "$stem.${c.extension}" else "$stem [${c.height}p].${c.extension}"
}

/** "007 - " for track [index] in a playlist of up to [width] digits. */
fun playlistPrefix(index: Int, width: Int): String = "%0${width.coerceAtLeast(1)}d - ".format(index)

/** Digits needed to number a playlist of [total] (unknown = -1) with [loaded] items loaded. */
fun playlistNumberWidth(total: Long, loaded: Int): Int = maxOf(total, loaded.toLong(), 1L).toString().length

/** A folder name for a playlist: file-name characters stripped, no trailing dots, about 100 bytes, "Playlist <id>" when blank. */
fun playlistFolderName(title: String, listId: String): String {
    val clean = truncateUtf8(title.replace(Regex("[/\\\\:*?\"<>|\\p{Cntrl}]"), "").replace(Regex("\\s+"), " ").trim(), 100)
        .trim().trim('.', ' ')
    return clean.ifBlank { "Playlist $listId" }
}

/**
 * The download row for a YouTube video: the engine re-resolves from the `yt:` source ref (URLs expire), so
 * [url] is only a hint. Shared by the preview's Download button and the player's "Download instead".
 */
fun youTubeDownloadItem(
    videoId: String, title: String, uploader: String?, videoItag: Int?, audioItag: Int,
    extension: String, height: Int, estimatedBytes: Long, url: String?,
    subfolder: String? = null, album: String? = null, trackNo: Int? = null, namePrefix: String = "",
): com.abhinavxt.debforge.domain.DownloadItem {
    val ref = YouTubeLinks.sourceRef(videoId, videoItag, audioItag)
    return com.abhinavxt.debforge.domain.DownloadItem(
        id = ref, provider = com.abhinavxt.debforge.domain.ProviderId.DIRECT,
        filename = fileNameFor(title, videoItag == null, height, extension, videoId, namePrefix), sourceRef = ref,
        downloadUrl = url, host = "YouTube", filesize = estimatedBytes, maxConnections = 1,
        addedAt = java.time.Instant.now().toString(), title = title, artist = uploader,
        subfolder = subfolder, album = album, trackNo = trackNo,
    )
}

/** A plain download of the track next to the video; the player finds it by the shared base name. */
fun youTubeSubtitleItem(video: com.abhinavxt.debforge.domain.DownloadItem, s: com.abhinavxt.debforge.domain.YouTubeSubtitle) =
    com.abhinavxt.debforge.domain.DownloadItem(
        id = com.abhinavxt.debforge.domain.youTubeSubtitleId(video.id, s.languageCode),
        provider = com.abhinavxt.debforge.domain.ProviderId.DIRECT,
        filename = com.abhinavxt.debforge.domain.subtitleFileName(video.filename, s),
        sourceRef = s.url, downloadUrl = s.url, host = "YouTube", filesize = 0, maxConnections = 1,
        addedAt = java.time.Instant.now().toString(),
    )
