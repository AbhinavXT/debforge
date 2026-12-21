package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.domain.PlaylistSelection
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.download.youtube.PlaylistNaming
import com.abhinavxt.debforge.download.youtube.PlaylistVideoStatus

/** Most rows a playlist loads (a mix stops at [MIX_CAP]). */
const val PLAYLIST_CAP = 5000
const val MIX_CAP = 200

/** The urls of [items] whose video is already downloaded or queued ([status] is keyed by video id). */
fun downloadedUrls(items: List<PlaylistVideo>, status: Map<String, PlaylistVideoStatus>): Set<String> {
    if (status.isEmpty()) return emptySet()
    return items.filter { status.containsKey(YouTubeLinks.videoId(it.result.url)) }.map { it.result.url }.toSet()
}

/**
 * [p] with [added] appended: rows already loaded are skipped (rows are keyed by url), the list stops at its cap, and the new
 * rows join the selection only when everything selectable was selected. [YouTubeUi.Playlist.hasMore] is false when the
 * page brought nothing new (a mix repeating itself), the cap is reached or there is no [hasNext] page.
 */
fun appendPlaylistPage(p: YouTubeUi.Playlist, added: List<PlaylistVideo>, hasNext: Boolean): YouTubeUi.Playlist {
    val cap = if (p.isMix) MIX_CAP else PLAYLIST_CAP
    val have = p.items.mapTo(HashSet()) { it.result.url }
    val fresh = added.filter { have.add(it.result.url) }.take((cap - p.items.size).coerceAtLeast(0))
    val items = p.items + fresh
    val selected = PlaylistSelection.inheritOnNewPage(p.items, fresh, p.selected, downloadedUrls(items, p.status))
    return p.copy(items = items, selected = selected, hasMore = hasNext && fresh.isNotEmpty() && items.size < cap)
}

/** Where file [video] of [p] goes, or null when the folder switch is off or the list is a mix (no numbering). */
fun playlistNamingFor(p: YouTubeUi.Playlist, video: PlaylistVideo): PlaylistNaming? =
    if (!p.toFolder || p.isMix) null
    else PlaylistNaming(playlistFolderName(p.title, p.listId), video.index, playlistNumberWidth(p.total, p.items.size), p.title)
