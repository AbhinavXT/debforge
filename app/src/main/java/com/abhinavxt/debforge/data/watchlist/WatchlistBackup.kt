package com.abhinavxt.debforge.data.watchlist

import com.abhinavxt.debforge.data.backup.ProfilesBackup
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ProviderId

/**
 * The watchlist as the "watchlist" section of a backup:
 * `{"v":1,"items":[{"k":"MOVIE"|"SHOW","id":tmdbId,"t":title,"at":addedAt, optional "o":original title,
 * "y":year,"d":release date,"pp":poster path,"im":IMDb id,"s":season,"ad":service it was added to,
 * "pf":profile}],"others":[…]}`. "items" is the default profile's and "others" everyone else's, so a
 * version without profiles restores only the former. "pf" is an id in the "profiles" section.
 * What the release check found is left out: the next check finds it again. "ad" is kept so a title
 * already added is not added a second time. Pure; the decoder never throws.
 */
object WatchlistBackup {
    /** Older versions reject backups over 256 KB; this section stays well below that. */
    const val MAX_EXPORT = 300
    private const val MAX_IMPORT = 1000
    private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
    private val IMDB = Regex("""tt\d{1,12}""")
    private val POSTER = Regex("""/[\w.-]{1,200}""")

    /** At most [MAX_EXPORT] of each profile's, newest first. */
    fun toJson(rows: List<WatchlistEntity>): Map<String, Any?> {
        val kept = rows.sortedByDescending { it.addedAt }.groupBy { it.profileId }.mapValues { it.value.take(MAX_EXPORT) }
        return linkedMapOf(
            "v" to 1,
            "items" to kept[DEFAULT_PROFILE_ID].orEmpty().map(::item),
            "others" to (kept - DEFAULT_PROFILE_ID).values.flatten().map(::item)
        )
    }

    private fun item(it: WatchlistEntity) =
        linkedMapOf<String, Any?>("k" to it.kind.name, "id" to it.tmdbId, "t" to it.title, "at" to it.addedAt).apply {
            it.originalTitle?.let { v -> put("o", v) }
            it.year?.let { v -> put("y", v) }
            it.releaseDate?.let { v -> put("d", v) }
            it.posterPath?.let { v -> put("pp", v) }
            it.imdbId?.let { v -> put("im", v) }
            it.targetSeason?.let { v -> put("s", v) }
            if (it.state == WatchState.ADDED) it.addedTo?.let { v -> put("ad", v) }
            put("pf", it.profileId)
        }

    /**
     * Rows ready to insert where the title is not listed yet. [route] turns a row's "pf" into the profile
     * to restore it into; null drops the row.
     */
    fun fromJson(value: Any?, route: (Any?) -> Long?): List<WatchlistEntity> {
        val m = value as? Map<*, *> ?: return emptyList()
        val entries = (m["items"] as? List<*>).orEmpty().take(MAX_IMPORT) +
            (m["others"] as? List<*>).orEmpty().take(MAX_IMPORT * ProfilesBackup.MAX_PROFILES)
        return entries.mapNotNull { e ->
            val o = e as? Map<*, *> ?: return@mapNotNull null
            fun text(key: String) = (o[key] as? String)?.trim()?.take(300)?.takeIf { it.isNotEmpty() }
            fun int(key: String, range: IntRange) = (o[key] as? Number)?.toInt()?.takeIf { it in range }
            val kind = when (o["k"]) {
                MediaKind.MOVIE.name -> MediaKind.MOVIE
                MediaKind.SHOW.name -> MediaKind.SHOW
                else -> return@mapNotNull null
            }
            val tmdbId = (o["id"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return@mapNotNull null
            val title = text("t") ?: return@mapNotNull null
            val addedTo = ProviderId.fromName(text("ad"))?.name
            WatchlistEntity(
                profileId = route(o["pf"]) ?: return@mapNotNull null,
                tmdbId = tmdbId,
                kind = kind,
                title = title,
                originalTitle = text("o"),
                year = int("y", 1800..3000),
                releaseDate = text("d")?.takeIf(DATE::matches),
                posterPath = text("pp")?.takeIf(POSTER::matches),
                imdbId = text("im")?.takeIf(IMDB::matches),
                targetSeason = if (kind == MediaKind.SHOW) int("s", 0..999) ?: 1 else null,
                addedAt = (o["at"] as? Number)?.toLong()?.coerceAtLeast(0) ?: 0,
                state = if (addedTo != null) WatchState.ADDED else WatchState.WANTED,
                addedTo = addedTo
            )
        }.distinctBy { Triple(it.profileId, it.kind, it.tmdbId) }
            .groupBy { it.profileId }.values.flatMap { it.take(MAX_IMPORT) }
    }
}
