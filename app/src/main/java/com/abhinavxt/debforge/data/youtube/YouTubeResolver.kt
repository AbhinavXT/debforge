package com.abhinavxt.debforge.data.youtube

import android.util.Log
import com.abhinavxt.debforge.data.net.BlockingCalls
import com.abhinavxt.debforge.di.ApiHttpClient
import com.abhinavxt.debforge.domain.ChannelTab
import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.isMixListId
import com.abhinavxt.debforge.domain.isUnavailablePlaylistItem
import com.abhinavxt.debforge.domain.MkvChapters
import com.abhinavxt.debforge.domain.descriptionChapters
import com.abhinavxt.debforge.domain.StreamKind
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubePlaylist
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.domain.YouTubeSubtitle
import com.abhinavxt.debforge.domain.onePerLanguage
import com.abhinavxt.debforge.domain.withVttFormat
import com.abhinavxt.debforge.domain.YouTubeVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.feed.FeedInfo
import com.abhinavxt.debforge.domain.FeedEntry
import com.abhinavxt.debforge.domain.YouTubeChannelLinks
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import java.util.concurrent.ConcurrentHashMap
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import com.abhinavxt.debforge.domain.ResultKind
import com.abhinavxt.debforge.domain.YouTubeFilters
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import com.abhinavxt.debforge.domain.RelatedCandidate
import com.abhinavxt.debforge.domain.relatedVideos
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The description as plain text: [html] markup is reduced to its text (tags dropped, `<br>` and `</p>` become line
 * breaks). Character references are decoded either way: YouTube's plain text can carry them too ("hasn&apos;t").
 */
internal fun descriptionText(content: String?, html: Boolean): String {
    val raw = content?.trim().orEmpty()
    val text = if (html) raw.replace(Regex("(?i)<br\\s*/?>|</p>"), "\n").replace(Regex("<[^>]*>"), "") else raw
    return decodeEntities(text).trim()
}

private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
private val NAMED_ENTITIES = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "ndash" to "\u2013", "mdash" to "\u2014", "hellip" to "\u2026", "lsquo" to "\u2018", "rsquo" to "\u2019",
    "ldquo" to "\u201C", "rdquo" to "\u201D", "copy" to "\u00A9", "reg" to "\u00AE", "trade" to "\u2122",
)

/** An extractor-supplied name with its character references decoded ("&#128218;" arrives that way from some endpoints). */
private fun String?.decoded(): String = decodeEntities(orEmpty())

/** Decodes HTML character references (named, decimal and hex) in one pass, so "&amp;lt;" stays "&lt;". Unknown ones are kept. */
internal fun decodeEntities(text: String): String = ENTITY.replace(text) { m ->
    val body = m.groupValues[1]
    val code = when {
        body.startsWith("#x") || body.startsWith("#X") -> body.substring(2).toIntOrNull(16)
        body.startsWith("#") -> body.substring(1).toIntOrNull()
        else -> null
    }
    when {
        code != null -> if (Character.isValidCodePoint(code) && code != 0) String(Character.toChars(code)) else m.value
        else -> NAMED_ENTITIES[body] ?: m.value
    }
}

/** Why a link could not be resolved; the UI picks its message from the subtype. */
sealed class YouTubeException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class PlaylistOnly : YouTubeException("Playlists aren't supported; open a single video")
    class SignInRequired(cause: Throwable? = null) : YouTubeException("Age restricted or sign-in required", cause)
    /** YouTube is refusing this connection (bot check, rate limit), whatever the video: temporary, and says nothing about the video. */
    class Blocked(cause: Throwable? = null) : YouTubeException("YouTube is temporarily blocking requests", cause)
    class Unavailable(message: String = "Video unavailable or private", cause: Throwable? = null) : YouTubeException(message, cause)
    /** The input was not a video link at all: a caller bug, never a property of the video, so it must not count as "gone". */
    class NotAVideoLink : YouTubeException("Not a YouTube video link")
    class Network(cause: Throwable?) : YouTubeException("Network error", cause)
    class Failed(cause: Throwable?) : YouTubeException(cause?.message ?: "Could not read the video", cause)
}

@Singleton
class YouTubeResolver @Inject constructor(@ApiHttpClient private val client: OkHttpClient) {
    private val init by lazy { NewPipe.init(NewPipeDownloader(client), Localization("en", "US")) }

    suspend fun resolve(url: String): YouTubeVideo {
        val id = YouTubeLinks.videoId(url)
            ?: throw if (YouTubeLinks.isPlaylistOnly(url)) YouTubeException.PlaylistOnly()
            else YouTubeException.NotAVideoLink()
        val info = try {
            fetchWithNetworkRetry(onRetry = { Log.w("DebForgeYT", "retrying after " + describeYouTubeFailure(it)) }) {
                BlockingCalls.run {
                    init
                    StreamInfo.getInfo("https://www.youtube.com/watch?v=$id")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw map(e)
        }
        return BlockingCalls.run { build(id, info) }
    }

    private fun build(id: String, info: StreamInfo): YouTubeVideo {
        val description = descriptionText(info.description?.content(), info.description?.type() == Description.Type.HTML)
        val segments = info.streamSegments.orEmpty().sortedBy { it.startTimeSeconds }
        val chapters = if (segments.isNotEmpty()) segments.mapIndexed { i, s ->
            val end = segments.getOrNull(i + 1)?.startTimeSeconds ?: info.duration.takeIf { it > 0 }?.toInt()
            MkvChapters.Chapter(s.startTimeSeconds * 1000L, end?.let { it * 1000L }, s.title.decoded().ifBlank { null })
        } else descriptionChapters(description, info.duration)
        return YouTubeVideo(
            id = id,
            title = info.name.decoded(),
            uploader = info.uploaderName.orEmpty(),
            uploaderUrl = info.uploaderUrl?.takeIf { it.isNotBlank() },
            durationSec = info.duration,
            thumbnailUrl = info.thumbnails.maxByOrNull { it.height }?.url,
            streams = info.videoOnlyStreams.mapNotNull { video(it) } + info.audioStreams.mapNotNull { audio(it) },
            // StreamInfo only lists TTML tracks; YouTube serves the same track as WebVTT with fmt=vtt.
            subtitles = info.subtitles.filter { it.isUrl && it.format == MediaFormat.TTML && !it.languageTag.isNullOrBlank() }
                .map { YouTubeSubtitle(it.languageTag, it.displayLanguageName.orEmpty().ifBlank { it.languageTag }, withVttFormat(it.content), it.isAutoGenerated) }
                .onePerLanguage(),
            related = related(id, info),
            description = description,
            chapters = chapters,
            uploaderAvatarUrl = info.uploaderAvatars.maxByOrNull { it.height }?.url,
            viewCount = info.viewCount,
            uploadDate = info.textualUploadDate?.takeIf { it.isNotBlank() },
        )
    }

    /** One page of a playlist: [total] is the playlist's video count, -1 when unknown. */
    class PlaylistPage(val title: String, val listId: String, val total: Long, val isMix: Boolean, val items: List<PlaylistVideo>, val next: Page?)

    /** One page of search results and the extractor's cursor for the next, null at the end. */
    class SearchPage(val items: List<YouTubeSearchResult>, val next: Page?)

    suspend fun search(query: String, filters: YouTubeFilters = YouTubeFilters()): SearchPage = withContext(Dispatchers.IO) {
        try {
            init
            val handler = searchHandler(query, filters)
            val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
            filled(filters, searchItems(info.relatedItems, filters), info.nextPage) { SearchInfo.getMoreItems(ServiceList.YouTube, handler, it).let { m -> searchItems(m.items, filters) to m.nextPage } }
        } catch (e: Exception) {
            throw map(e)
        }
    }

    suspend fun searchMore(query: String, page: Page, filters: YouTubeFilters = YouTubeFilters()): SearchPage = withContext(Dispatchers.IO) {
        try {
            init
            val handler = searchHandler(query, filters)
            val more = SearchInfo.getMoreItems(ServiceList.YouTube, handler, page)
            filled(filters, searchItems(more.items, filters), more.nextPage) { SearchInfo.getMoreItems(ServiceList.YouTube, handler, it).let { m -> searchItems(m.items, filters) to m.nextPage } }
        } catch (e: Exception) {
            throw map(e)
        }
    }

    /** A client-side filter can empty a page: keep reading pages (at most [MAX_FILTER_PAGES] more) until some results are left. */
    private inline fun filled(filters: YouTubeFilters, first: List<YouTubeSearchResult>, next: Page?, more: (Page) -> Pair<List<YouTubeSearchResult>, Page?>): SearchPage {
        var items = first
        var cursor = next
        var reads = 0
        while (filters.clientSide && items.size < MIN_FILTERED && cursor != null && reads++ < MAX_FILTER_PAGES) {
            val (got, nxt) = more(cursor)
            items = items + got
            cursor = nxt
        }
        return SearchPage(items, cursor)
    }

    private fun searchHandler(query: String, filters: YouTubeFilters) =
        ServiceList.YouTube.searchQHFactory.fromQuery(query, listOf(filters.contentFilter), "")

    private fun searchItems(items: List<InfoItem>, filters: YouTubeFilters) = items.mapNotNull {
        when (it) {
            is StreamInfoItem -> YouTubeSearchResult(it.url, it.name.decoded(), it.uploaderName, it.duration, it.thumbnails.maxByOrNull { t -> t.height }?.url, it.uploaderUrl, it.uploaderAvatars.maxByOrNull { a -> a.height }?.url, it.viewCount,
                uploadedAt = it.uploadDate?.instant)
            is ChannelInfoItem -> YouTubeSearchResult(it.url, it.name.decoded(), null, 0, it.thumbnails.maxByOrNull { t -> t.height }?.url, kind = ResultKind.CHANNEL)
            is PlaylistInfoItem -> YouTubeSearchResult(it.url, it.name.decoded(), it.uploaderName, 0, it.thumbnails.maxByOrNull { t -> t.height }?.url, kind = ResultKind.PLAYLIST)
            else -> null
        }
    }.filter { filters.keeps(it) }

    private fun related(selfId: String, info: StreamInfo): List<YouTubeSearchResult> = try {
        relatedVideos(selfId, info.relatedItems.map {
            val s = it as? StreamInfoItem
            RelatedCandidate(
                YouTubeSearchResult(it.url.orEmpty(), it.name.decoded(), s?.uploaderName, s?.duration ?: 0, it.thumbnails.maxByOrNull { t -> t.height }?.url, s?.uploaderUrl, s?.uploaderAvatars?.maxByOrNull { a -> a.height }?.url, s?.viewCount ?: -1),
                isStream = s != null,
                isLive = s != null && s.streamType != StreamType.VIDEO_STREAM && s.streamType != StreamType.AUDIO_STREAM,
            )
        })
    } catch (e: Exception) {
        emptyList() // related is a bonus; never fail the resolve over it
    }

    private fun searchResults(items: List<InfoItem>) = items.filterIsInstance<StreamInfoItem>().map {
        YouTubeSearchResult(it.url, it.name.decoded(), it.uploaderName, it.duration, it.thumbnails.maxByOrNull { t -> t.height }?.url, it.uploaderUrl, it.uploaderAvatars.maxByOrNull { a -> a.height }?.url, it.viewCount)
    }.distinctBy { it.url } // rows are keyed by url; a repeat would crash the list

    /** The trending-music kiosk's first page (at most 30); callers treat any failure as "no trending". */
    suspend fun trending(): List<YouTubeSearchResult> = withContext(Dispatchers.IO) {
        init
        // The default kiosk is live streams, which cannot be saved; YouTube dropped its general Trending page.
        val kiosk = ServiceList.YouTube.kioskList.getExtractorById("trending_music", null)
        kiosk.fetchPage()
        searchResults(KioskInfo.getInfo(kiosk).relatedItems).take(30)
    }

    // shortcut: handlers are kept for the process lifetime, one set per visited channel; evict if that ever matters
    private val channelHandlers = ConcurrentHashMap<String, Map<ChannelTab, ListLinkHandler>>()

    private fun tabFilter(tab: ChannelTab) = when (tab) {
        ChannelTab.VIDEOS -> ChannelTabs.VIDEOS
        ChannelTab.SHORTS -> ChannelTabs.SHORTS
        ChannelTab.LIVE -> ChannelTabs.LIVESTREAMS
        ChannelTab.PLAYLISTS -> ChannelTabs.PLAYLISTS
    }

    private val channelNames = ConcurrentHashMap<String, String>()

    /** The display name of a channel whose tabs were read (see [channelTabs]), or null. */
    fun channelName(channelUrl: String): String? = channelNames[channelUrl]

    private fun tabHandlers(channelUrl: String): Map<ChannelTab, ListLinkHandler> = channelHandlers.getOrPut(channelUrl) {
        val info = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)
        info.name?.decoded()?.takeIf { it.isNotBlank() }?.let { channelNames[channelUrl] = it }
        val tabs = info.tabs
        ChannelTab.values().mapNotNull { tab -> tabs.firstOrNull { tabFilter(tab) in it.contentFilters }?.let { tab to it } }.toMap()
    }

    private fun tabHandler(channelUrl: String, tab: ChannelTab) = tabHandlers(channelUrl)[tab]
        ?: throw YouTubeException.Unavailable(if (tab == ChannelTab.VIDEOS) "Channel has no videos" else "Channel has no such tab")

    /** The tabs this channel has, among those the app lists. */
    suspend fun channelTabs(url: String): Set<ChannelTab> = withContext(Dispatchers.IO) {
        try {
            init
            tabHandlers(url).keys
        } catch (e: Exception) {
            throw map(e)
        }
    }

    suspend fun channelTab(url: String, tab: ChannelTab): SearchPage = withContext(Dispatchers.IO) {
        try {
            init
            val info = ChannelTabInfo.getInfo(ServiceList.YouTube, tabHandler(url, tab))
            SearchPage(tabItems(tab, info.relatedItems), info.nextPage)
        } catch (e: Exception) {
            throw map(e)
        }
    }

    suspend fun channelTabMore(url: String, tab: ChannelTab, page: Page): SearchPage = withContext(Dispatchers.IO) {
        try {
            init
            val more = ChannelTabInfo.getMoreItems(ServiceList.YouTube, tabHandler(url, tab), page)
            SearchPage(tabItems(tab, more.items), more.nextPage)
        } catch (e: Exception) {
            throw map(e)
        }
    }

    private fun tabItems(tab: ChannelTab, items: List<InfoItem>) =
        if (tab == ChannelTab.PLAYLISTS) {
            items.filterIsInstance<PlaylistInfoItem>().map {
                YouTubeSearchResult(it.url, it.name.decoded(), it.uploaderName, 0, it.thumbnails.maxByOrNull { t -> t.height }?.url, kind = ResultKind.PLAYLIST)
            }.distinctBy { it.url }
        } else searchResults(items)

    suspend fun channelVideos(channelUrl: String): SearchPage = channelTab(channelUrl, ChannelTab.VIDEOS)

    /** A channel as followed: its canonical url (by channel id), name and picture. */
    class ChannelRef(val url: String, val title: String, val artworkUrl: String?)

    /** Looks up a channel page url (canonical, @handle, /c/ or /user/) and returns its canonical identity. */
    suspend fun channelRef(channelUrl: String): ChannelRef = withContext(Dispatchers.IO) {
        try {
            init
            val info = ChannelInfo.getInfo(ServiceList.YouTube, channelUrl)
            ChannelRef(
                url = YouTubeChannelLinks.canonical(info.id),
                title = info.name.decoded().ifBlank { info.id },
                artworkUrl = info.avatars.maxByOrNull { it.height }?.url,
            )
        } catch (e: Exception) {
            throw map(e)
        }
    }

    /**
     * The channel's latest uploads with dates: the extractor's RSS feed (about 15). If the feed fails, the
     * first page of the Videos tab (no dates, so [FeedEntry.publishedAt] is null). With [needDurations] (a channel
     * with length filters) the Videos tab's first page also fills in the durations the feed lacks.
     */
    suspend fun channelFeed(channelUrl: String, needDurations: Boolean = false, onChannelName: suspend (String) -> Unit = {}): List<FeedEntry> {
        var names = ""
        val fromFeed = try {
            withContext(Dispatchers.IO) {
                init
                val info = FeedInfo.getInfo(ServiceList.YouTube, channelUrl)
                names = info.name.orEmpty()
                info.relatedItems.mapNotNull { item ->
                    val id = YouTubeLinks.videoId(item.url.orEmpty()) ?: return@mapNotNull null
                    FeedEntry(
                        key = id, title = item.name.decoded(), url = com.abhinavxt.debforge.domain.ChannelFeed.entryUrl(item.url, id),
                        publishedAt = item.uploadDate?.instant?.toEpochMilli(),
                        durationSec = item.duration.takeIf { it > 0 },
                        thumbUrl = item.thumbnails.maxByOrNull { t -> t.height }?.url,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (names.isNotBlank()) onChannelName(names.decoded())
        if (!fromFeed.isNullOrEmpty()) {
            if (!needDurations || fromFeed.all { it.durationSec != null }) return fromFeed
            val durations = try {
                channelVideos(channelUrl).items.mapNotNull { r ->
                    val id = YouTubeLinks.videoId(r.url)
                    if (id != null && r.durationSec > 0) id to r.durationSec else null
                }.toMap()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap() // items without a duration pass the length limits
            }
            return com.abhinavxt.debforge.domain.ChannelFeed.withDurations(fromFeed, durations)
        }
        return channelVideos(channelUrl).items.mapNotNull { r ->
            val id = YouTubeLinks.videoId(r.url) ?: return@mapNotNull null
            FeedEntry(id, r.title, "https://www.youtube.com/watch?v=$id", null, r.durationSec.takeIf { it > 0 }, r.thumbnailUrl)
        }
    }

    suspend fun channelMore(channelUrl: String, page: Page): SearchPage = channelTabMore(channelUrl, ChannelTab.VIDEOS, page)

    private fun playlistVideos(items: List<InfoItem>, startIndex: Int): List<PlaylistVideo> =
        items.mapIndexedNotNull { i, item -> (item as? StreamInfoItem)?.let { i to it } }.map { (i, it) -> // index counts every item, so a non-stream one does not shift numbering
            val thumb = it.thumbnails.maxByOrNull { t -> t.height }?.url
            PlaylistVideo(
                startIndex + i,
                YouTubeSearchResult(it.url, it.name.decoded(), it.uploaderName, it.duration, thumb, it.uploaderUrl),
                isUnavailablePlaylistItem(it.name.orEmpty(), it.duration, thumb),
            )
        }

    /** The first page of a playlist (the whole list is read by following [PlaylistPage.next] with [playlistMore]). */
    suspend fun playlistFirst(url: String): PlaylistPage = withContext(Dispatchers.IO) {
        try {
            init
            val listUrl = YouTubeLinks.playlistFetchUrl(url) ?: throw YouTubeException.Unavailable("Not a YouTube playlist link")
            val listId = YouTubeLinks.playlistUrl(url)!!.substringAfter("list=")
            val info = PlaylistInfo.getInfo(listUrl)
            PlaylistPage(info.name.decoded(), listId, info.streamCount, isMixListId(listId), playlistVideos(info.relatedItems, 1), info.nextPage)
        } catch (e: Exception) {
            throw map(e)
        }
    }

    /** The page after [page]; [startIndex] is the 1-based playlist index of its first item. */
    suspend fun playlistMore(listUrl: String, page: Page, startIndex: Int): PlaylistPage = withContext(Dispatchers.IO) {
        try {
            init
            val link = YouTubeLinks.playlistFetchUrl(listUrl) ?: throw YouTubeException.Unavailable("Not a YouTube playlist link")
            val listId = YouTubeLinks.playlistUrl(listUrl)!!.substringAfter("list=")
            val more = PlaylistInfo.getMoreItems(ServiceList.YouTube, link, page)
            PlaylistPage("", listId, -1, isMixListId(listId), playlistVideos(more.items, startIndex), more.nextPage)
        } catch (e: Exception) {
            throw map(e)
        }
    }

    /** Kept for callers of the old API: the first 200 videos, without placeholders' numbering. */
    suspend fun playlist(url: String): YouTubePlaylist {
        var page = playlistFirst(url)
        val title = page.title
        val items = page.items.toMutableList()
        while (page.next != null && items.size < 200) {
            // A later page failing, or coming back empty, keeps what already loaded.
            page = try { playlistMore(url, page.next!!, items.last().index + 1) } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            if (page.items.isEmpty()) break
            items += page.items
        }
        return YouTubePlaylist(title, items.take(200).map { it.result }.distinctBy { it.url }) // rows are keyed by url; a repeat would crash the list
    }

    private fun map(e: Exception): YouTubeException {
        val mapped = mapYouTubeFailure(e)
        if (e !is YouTubeException) Log.w("DebForgeYT", describeYouTubeFailure(e) + " -> " + mapped.javaClass.simpleName)
        return mapped
    }

    private fun container(suffix: String?) = when (suffix) {
        "mp4" -> Container.MP4
        "m4a" -> Container.M4A
        "webm" -> Container.WEBM
        else -> null
    }

    private fun video(s: VideoStream): YouTubeStream? {
        if (!s.isUrl) return null
        return YouTubeStream(
            s.itag, s.content, StreamKind.VIDEO, container(s.format?.suffix) ?: return null, s.codec.orEmpty(),
            s.height, s.fps, s.bitrate.toLong(), s.itagItem?.contentLength ?: -1,
        )
    }

    private fun audio(s: AudioStream): YouTubeStream? {
        if (!s.isUrl || (s.audioTrackType != null && s.audioTrackType != AudioTrackType.ORIGINAL)) return null
        return YouTubeStream(
            s.itag, s.content, StreamKind.AUDIO, container(s.format?.suffix) ?: return null, s.codec.orEmpty(),
            bitrateBps = s.bitrate.toLong(), contentLength = s.itagItem?.contentLength ?: -1,
        )
    }
}

/** A filtered search page is topped up to this many results, reading at most [MAX_FILTER_PAGES] more pages. */
private const val MIN_FILTERED = 10
private const val MAX_FILTER_PAGES = 4

/**
 * Only an age gate is about the video. The bot check and the captcha/rate limit hit every video from this
 * connection for a while, so they must not read as "this video needs a sign-in" (and must stay retryable).
 */
internal fun mapYouTubeFailure(e: Exception): YouTubeException = when {
    e is YouTubeException -> e
    e is AgeRestrictedContentException -> YouTubeException.SignInRequired(e)
    e is SignInConfirmNotBotException || e is ReCaptchaException -> YouTubeException.Blocked(e)
    e is ContentNotAvailableException -> YouTubeException.Unavailable(cause = e)
    generateSequence<Throwable>(e) { it.cause }.any { it is IOException } -> YouTubeException.Network(e)
    else -> YouTubeException.Failed(e)
}

/** One log line for a failed resolve: class names and a short message with URLs removed, never tokens. */
internal fun describeYouTubeFailure(e: Throwable): String {
    val msg = e.message.orEmpty().replace(Regex("https?://\\S+"), "<url>").replace(Regex("\\s+"), " ").take(200)
    val chain = generateSequence(e.cause) { it.cause }.take(5).joinToString(" <- ") { it.javaClass.name }
    return "${e.javaClass.name}: $msg" + if (chain.isEmpty()) "" else " [cause: $chain]"
}

/** The first request on a cold connection often fails with an IOException; one quiet retry hides that. Only a network failure is retried. */
internal suspend fun <T> fetchWithNetworkRetry(
    retryDelayMs: Long = 700,
    onRetry: (Exception) -> Unit = {},
    fetch: suspend () -> T,
): T = try {
    fetch()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    if (mapYouTubeFailure(e) !is YouTubeException.Network) throw e
    onRetry(e)
    delay(retryDelayMs)
    fetch()
}
