package com.abhinavxt.debforge.data.youtube

import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.YouTubeLinks
import org.schabi.newpipe.extractor.Page

/**
 * Reads every page of a playlist (first page, then [YouTubeResolver.playlistMore] until there is no next page) so
 * an observed playlist can tell which video ids are new. Unlike [YouTubeResolver.playlist] it never settles for a
 * partial list: any failure throws ([YouTubeException.Blocked] included, so the caller can back off), because a
 * short list would later make already-known videos look new. Cancellation propagates (nothing here catches it).
 */
class PlaylistWalk(
    private val first: suspend (String) -> YouTubeResolver.PlaylistPage,
    private val more: suspend (String, Page, Int) -> YouTubeResolver.PlaylistPage,
) {
    constructor(resolver: YouTubeResolver) : this(resolver::playlistFirst, resolver::playlistMore)

    class Result(val title: String, val listId: String, val videos: List<PlaylistVideo>) {
        /** Video ids in playlist order, without repeats. */
        val ids: List<String> get() = videos.mapNotNull { YouTubeLinks.videoId(it.result.url) }.distinct()
    }

    /** Throws when a page is empty or only repeats while more pages are announced. */
    suspend fun walk(url: String, max: Int = MAX_IDS): Result {
        val firstPage = first(url)
        var page = firstPage
        val videos = ArrayList<PlaylistVideo>(page.items)
        val seen = HashSet<String>()
        page.items.forEach { v -> YouTubeLinks.videoId(v.result.url)?.let { seen += it } }
        while (page.next != null && seen.size < max) {
            val next = page.next!!
            val startIndex = (videos.lastOrNull()?.index ?: 0) + 1
            page = more(url, next, startIndex)
            if (page.items.isEmpty()) throw YouTubeException.Unavailable("Playlist page came back empty")
            var added = false
            for (v in page.items) {
                val id = YouTubeLinks.videoId(v.result.url) ?: continue
                if (seen.add(id)) { videos += v; added = true }
            }
            if (!added) throw YouTubeException.Unavailable("Playlist paging looped") // a partial list would make known videos look new
        }
        val capped = if (videos.size > max) videos.subList(0, max).toList() else videos
        return Result(firstPage.title, firstPage.listId, capped)
    }

    companion object {
        const val MAX_IDS = 5000
    }
}
