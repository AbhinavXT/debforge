package com.abhinavxt.debforge.ui.browse

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ReleaseInfo

/**
 * Chips under the search field; combined with AND, except Movies and Shows which exclude each other
 * and the file-type chips (Video, Audio, Archives, Other), which widen each other (any chosen type matches).
 */
enum class QuickFilter { MOVIES, SHOWS, UHD, UNWATCHED, VIDEO, AUDIO, ARCHIVES, OTHER }

/** The file-type chips, in display order. */
val FILE_TYPE_FILTERS: Set<QuickFilter> = setOf(QuickFilter.VIDEO, QuickFilter.AUDIO, QuickFilter.ARCHIVES, QuickFilter.OTHER)

private val VIDEO_EXT = setOf("mkv", "mp4", "avi", "mov", "m4v", "wmv", "flv", "webm", "ts", "m2ts", "mpg", "mpeg", "3gp", "ogv", "iso")
private val AUDIO_EXT = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "wma", "alac", "aiff", "ape", "mka")
private val ARCHIVE_EXT = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst")
/** Split archive parts: .r00 to .r99 and numbered parts such as .001. */
private val SPLIT_PART = Regex("r\\d{2}|\\d{3}")
/** A trailing release-name token that is not a file extension: "1080p", "S01", "x264", "2024". */
private val RELEASE_TOKEN = Regex("\\d{3,4}[pi]|s\\d{1,3}|[xh]\\.?26[45]|\\d{4}|e\\d{1,3}", RegexOption.IGNORE_CASE)

/**
 * Which file-type chip a file name belongs to, from its extension: VIDEO, AUDIO, ARCHIVES, else OTHER.
 * Null when the name has no real extension (a torrent name such as "Movie.2024.1080p.x264-GRP"):
 * the type is unknown, and unknown items are kept whichever type chip is on rather than hidden.
 */
fun fileTypeOf(filename: String): QuickFilter? {
    val ext = filename.substringAfterLast('.', "").lowercase()
    return when {
        ext in VIDEO_EXT -> QuickFilter.VIDEO
        ext in AUDIO_EXT -> QuickFilter.AUDIO
        ext in ARCHIVE_EXT || SPLIT_PART.matches(ext) -> QuickFilter.ARCHIVES
        ext.isEmpty() || ext.length > 5 || !ext.all { it.isLetterOrDigit() } || RELEASE_TOKEN.matches(ext) -> null
        else -> QuickFilter.OTHER
    }
}

/** Switches [filter] on or off; turning Movies on turns Shows off and the other way round. */
fun Set<QuickFilter>.toggled(filter: QuickFilter): Set<QuickFilter> = when {
    filter in this -> this - filter
    filter == QuickFilter.MOVIES -> this - QuickFilter.SHOWS + filter
    filter == QuickFilter.SHOWS -> this - QuickFilter.MOVIES + filter
    else -> this + filter
}

/**
 * Keeps the items every filter accepts. Works per file, so a show filtered to Unwatched keeps
 * only its unwatched episodes. [watched] says whether one file has been watched.
 */
fun applyQuickFilters(
    items: List<DownloadItem>,
    parsed: Map<String, ReleaseInfo>,
    filters: Set<QuickFilter>,
    watched: (DownloadItem, ReleaseInfo) -> Boolean
): List<DownloadItem> {
    if (filters.isEmpty()) return items
    val types = filters intersect FILE_TYPE_FILTERS
    return items.filter { item ->
        if (types.isNotEmpty()) fileTypeOf(item.filename)?.let { if (it !in types) return@filter false }
        val rest = filters - FILE_TYPE_FILTERS
        if (rest.isEmpty()) return@filter true
        val info = parsed[item.id] ?: return@filter false
        rest.all { f ->
            when (f) {
                QuickFilter.MOVIES -> info.kind == MediaKind.MOVIE
                QuickFilter.SHOWS -> info.kind == MediaKind.SHOW
                QuickFilter.UHD -> info.resolution.equals("2160p", ignoreCase = true) || info.resolution.equals("4k", ignoreCase = true)
                QuickFilter.UNWATCHED -> !watched(item, info)
                else -> true
            }
        }
    }
}

/** With a quick filter on, keep loading pages until at least this many tiles (titles in posters, rows in the list) match. */
const val FILTER_FILL_TILES = 24

/**
 * True when the next page should be fetched now: the loaded part shows nothing, or a filter leaves
 * too few tiles to fill the screen. Callers ask again after each page, so it runs one page at a time;
 * [canLoadMore] is false while a page loads and after an error.
 */
fun needsFillPage(hasItems: Boolean, canLoadMore: Boolean, visibleEmpty: Boolean, filtering: Boolean, tiles: Int): Boolean =
    hasItems && canLoadMore && (visibleEmpty || (filtering && tiles < FILTER_FILL_TILES))
