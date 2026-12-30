package com.abhinavxt.debforge.domain

/** Recognises YouTube links in pasted or shared text, and builds/parses the `yt:` source ref. */
object YouTubeLinks {
    private const val ID = "([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])"
    private const val HOST = "(?<![\\w.-])(?:https?://)?(?:[\\w-]+\\.)*"
    private val long = Regex(
        "$HOST(?:youtube\\.com|youtube-nocookie\\.com)/(?:watch\\?(?:[^\\s#]*&)?v=|(?:shorts|live|embed|v)/)$ID"
    )
    private val short = Regex("$HOST" + "youtu\\.be/$ID")
    private val playlist = Regex("$HOST" + "youtube\\.com/(?:playlist\\?|[^\\s]*[?&]list=)")

    fun videoId(text: String): String? =
        (long.find(text) ?: short.find(text))?.groupValues?.get(1)

    /** A link the resolver accepts for a feed item: its own [mediaUrl] when that is a video link, else the watch URL of [itemKey]. */
    fun watchUrl(itemKey: String, mediaUrl: String? = null): String =
        mediaUrl?.takeIf { videoId(it) != null } ?: "https://www.youtube.com/watch?v=$itemKey"

    private val pageHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
    private val idOnly = Regex("[A-Za-z0-9_-]{11}")
    private val parts = Regex("^https?://([^/?#]*)([^?#]*)(?:\\?([^#]*))?", RegexOption.IGNORE_CASE)

    /**
     * The id of the one video a browser page at [url] shows, or null: a watch page (its `v=` param; a `list=` beside
     * it is still that video), `/shorts/<id>`, `/live/<id>`, or a youtu.be link. Channel, playlist-only, search and
     * other sites' pages are not. The id is read only from those places, never from elsewhere in the URL.
     * Parsed by hand so a stray `|` or space (which java.net.URI rejects) does not hide the button.
     */
    fun pageVideoId(url: String): String? {
        val m = parts.find(url.trim()) ?: return null
        val host = m.groupValues[1].substringAfterLast('@').substringBefore(':').lowercase()
        val path = m.groupValues[2]
        val query = m.groupValues[3]
        val id = when (host) {
            "youtu.be" -> path.removePrefix("/").substringBefore('/')
            in pageHosts -> when {
                path == "/watch" -> query.split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
                path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore('/')
                else -> null
            }
            else -> null
        }
        return id?.takeIf { idOnly.matches(it) }
    }

    /** A channel page link: [url] is the page to open (www host, no query), [name] a title to show until the page loads (empty for a bare channel id: the caller shows a neutral word), [tab] the tab the link names, if any. */
    data class ChannelLink(val url: String, val name: String, val tab: ChannelTab?)

    private val channelId = Regex("UC[A-Za-z0-9_-]{22}")

    /**
     * The channel a link points at: `/@handle`, `/channel/UC…`, `/c/name`, `/user/name` on youtube.com, www., m. or music.,
     * with or without a scheme, query or fragment; a `/videos|shorts|streams|live|playlists` suffix names the tab. Null for
     * anything else (videos, shorts videos, playlists, search, other sites, text with spaces).
     */
    fun channelLink(text: String): ChannelLink? {
        val t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return null
        val m = parts.find(if (t.contains("://")) t else "https://$t") ?: return null
        val host = m.groupValues[1].substringAfterLast('@').substringBefore(':').lowercase()
        if (host !in pageHosts) return null
        val seg = m.groupValues[2].split('/').filter { it.isNotEmpty() }
        val first = seg.firstOrNull() ?: return null
        val (kind, name, rest) = when {
            first.startsWith("@") && first.length > 1 -> Triple("", first, seg.drop(1))
            first.equals("channel", true) && seg.size >= 2 && channelId.matches(seg[1]) -> Triple("channel/", seg[1], seg.drop(2))
            (first.equals("c", true) || first.equals("user", true)) && seg.size >= 2 -> Triple(first.lowercase() + "/", seg[1], seg.drop(2))
            else -> return null
        }
        val tab = when (rest.firstOrNull()?.lowercase()) {
            "videos" -> ChannelTab.VIDEOS
            "shorts" -> ChannelTab.SHORTS
            "streams", "live" -> ChannelTab.LIVE
            "playlists" -> ChannelTab.PLAYLISTS
            else -> null
        }
        return ChannelLink("https://www.youtube.com/$kind$name", if (kind == "channel/") "" else name, tab)
    }

    fun isVideoPage(url: String): Boolean = pageVideoId(url) != null

    fun isPlaylistOnly(text: String): Boolean = videoId(text) == null && playlist.containsMatchIn(text)

    private val listParam = Regex("[?&]list=([A-Za-z0-9_-]+)")

    /** The canonical playlist URL for a playlist link, or null when there is no list id. */
    fun playlistUrl(text: String): String? =
        listParam.find(text)?.groupValues?.get(1)?.let { "https://www.youtube.com/playlist?list=$it" }

    /**
     * The URL to read a playlist from. A Mix (RD…) needs a watch link carrying a video id (the link's `v=`, else the
     * 11 characters after "RD" when the id has that shape); other lists use the plain playlist URL.
     */
    fun playlistFetchUrl(text: String): String? {
        val plain = playlistUrl(text) ?: return null
        val id = plain.substringAfter("list=")
        if (!com.abhinavxt.debforge.domain.isMixListId(id)) return plain
        val v = videoId(text) ?: id.removePrefix("RD").takeIf { id.length == 13 && idOnly.matches(it) }
        return if (v != null) "https://www.youtube.com/watch?v=$v&list=$id" else plain
    }

    /**
     * The list id of a link that is a video AND names a list (`watch?v=…&list=…`, `youtu.be/…?list=…`, music.youtube.com),
     * or null: no list, a playlist-only link, or a private list (watch later, liked) that cannot be read.
     */
    fun videoListId(text: String): String? {
        if (videoId(text) == null) return null
        return listParam.find(text)?.groupValues?.get(1)?.takeIf { it != "WL" && it != "LL" }
    }

    private val anyUrl = Regex("^\\s*https?://", RegexOption.IGNORE_CASE)

    /** Plain words to search for: not blank, not a video/playlist link, and not some other web address. */
    fun isSearchQuery(text: String): Boolean =
        text.isNotBlank() && videoId(text) == null && !isPlaylistOnly(text) && !anyUrl.containsMatchIn(text)

    /** The trimmed words to remember as a recent search, or null when [text] is blank or a link (those are not searches). */
    fun historyQuery(text: String): String? = text.trim().takeIf { isSearchQuery(it) }

    const val PREFIX = "yt:"

    /** `yt:<videoId>:<videoItag|->:<audioItag>` */
    fun sourceRef(videoId: String, videoItag: Int?, audioItag: Int): String =
        "$PREFIX$videoId:${videoItag ?: "-"}:$audioItag"

    fun isSourceRef(ref: String): Boolean = ref.startsWith(PREFIX)

    data class Ref(val videoId: String, val videoItag: Int?, val audioItag: Int) {
        /** The quality still to be picked at the first run (see [pickRef]); null once the itags are real. */
        val pick: DefaultQuality?
            get() = when {
                audioItag != 0 -> null
                videoItag == null -> DefaultQuality.AUDIO
                videoItag == 0 -> DefaultQuality.BEST
                else -> DefaultQuality.entries.firstOrNull { it.height == -videoItag }
            }
    }

    /** The video field of a ref queued without resolving: minus the wanted height, 0 for best, null for audio only. */
    fun pickVideoItag(quality: DefaultQuality): Int? = when (quality) {
        DefaultQuality.AUDIO -> null
        DefaultQuality.ASK -> -DefaultQuality.P1080.height
        else -> -quality.height
    }

    /** A ref that names the wanted quality instead of itags; audio itag 0 means "not picked yet". */
    fun pickRef(videoId: String, quality: DefaultQuality): String = sourceRef(videoId, pickVideoItag(quality), 0)

    fun parseSourceRef(ref: String): Ref? {
        if (!isSourceRef(ref)) return null
        val p = ref.removePrefix(PREFIX).split(':')
        if (p.size != 3) return null
        val audio = p[2].toIntOrNull() ?: return null
        val video = if (p[1] == "-") null else p[1].toIntOrNull() ?: return null
        return Ref(p[0], video, audio)
    }
}
