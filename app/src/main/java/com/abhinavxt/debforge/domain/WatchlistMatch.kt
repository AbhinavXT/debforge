package com.abhinavxt.debforge.domain

import java.text.Normalizer
import java.util.Locale

/**
 * Which search result, if any, is the watchlist title the user is waiting for: a movie, or a
 * season of a show as a whole pack (single episodes are what following a show is for).
 * Prefers finding nothing over the wrong thing. Pure: unit-tested in WatchlistMatchTest.
 */
object WatchlistMatch {

    data class Wanted(
        /** MOVIE or SHOW. */
        val kind: MediaKind,
        val title: String,
        val originalTitle: String? = null,
        /** Release year; first air year for shows. A movie without one matches nothing. */
        val year: Int? = null,
        /** Shows only. */
        val season: Int = 1,
        val minQuality: SearchQuality = SearchQuality.FULL_HD,
        /** Null = any size. */
        val maxBytes: Long? = null
    )

    /** Anything smaller is a sample, a trailer or a fake. */
    const val MIN_BYTES = 300L * 1024 * 1024

    private val LEADING_TAGS = Regex("""^(?:\s*[\[(][^\])]*[\])]\s*)+""")
    private val TRAILING_YEAR = Regex("""[\s._\-(\[]+((?:19|20)\d{2})[\s._\-)\]]*$""")
    private val TRAILING_COMPLETE = Regex("""(?i)[\s._\-\[(]+(?:the[\s._]+)?complete[\s._\-\[(]*$""")
    private val EXTRAS = Regex("""(?i)(?<!\p{L})(extras?|featurettes?|bonus|behind[\s._-]the[\s._-]scenes|deleted[\s._-]scenes)(?!\p{L})""")
    private val ACCENTS = Regex("[\\u0300-\\u036f]")
    private val SEPARATORS = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val COMPLETE = Regex("""(?i)[\s._\-\[(]+(?:the[\s._]+)?complete(?![\p{L}\p{N}])""")

    /** The results that are this title in an acceptable quality and size, whether or not they can be had. */
    fun candidates(wanted: Wanted, results: List<SearchResult>): List<SearchResult> {
        val names = listOfNotNull(wanted.title, wanted.originalTitle).map(::normalize).filter { it.isNotEmpty() }.toSet()
        return results.filter { r ->
            r.size >= MIN_BYTES &&
                (wanted.maxBytes == null || r.size <= wanted.maxBytes) &&
                rank(qualityOf(r)) >= rank(wanted.minQuality) &&
                ("sample" in normalize(r.title).split(' ')).not() &&
                if (wanted.kind == MediaKind.MOVIE) isMovie(wanted, names, r.title) else isPack(wanted, names, r.title)
        }
    }

    /** The best of [candidates] that is cached or seeded: cached, then the wanted resolution, preferred words, seeders. */
    fun pick(wanted: Wanted, candidates: List<SearchResult>): SearchResult? =
        candidates
            .filter { it.cached == true || (it.seeders ?: 0) >= 1 }
            .sortedWith(
                compareByDescending<SearchResult> { it.cached == true }
                    .thenByDescending { wanted.minQuality != SearchQuality.ANY && qualityOf(it) == wanted.minQuality }
                    .thenByDescending { it.preferred }
                    .thenByDescending { it.seeders ?: -1 }
            )
            .firstOrNull()

    /** A whole series in one torrent, naming no season. */
    fun isCompletePack(title: String): Boolean =
        SearchResults.seasonPackOf(title) == null && COMPLETE.containsMatchIn(title) && parse(title).episode == null

    /** The resolution a release name states, as [ReleaseInfo.resolution]. */
    fun resolutionOf(result: SearchResult): String? = parse(result.title).resolution

    // Indexer titles often have no extension, so "Name.2024.1080p" would read as a ".1080p" file.
    private fun parse(title: String): ReleaseInfo = ReleaseNameParser.parse("$title.mkv")

    private fun qualityOf(r: SearchResult): SearchQuality = SearchResults.qualityOf(parse(r.title))

    private fun rank(q: SearchQuality): Int = when (q) {
        SearchQuality.ANY -> 0
        SearchQuality.SD -> 1
        SearchQuality.HD -> 2
        SearchQuality.FULL_HD -> 3
        SearchQuality.UHD -> 4
    }

    // Only the Latin-style accents are dropped. Other marks stay part of the word: in Indic scripts
    // they are the vowels, which [ReleaseInfo.normalize] would lose.
    private fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(ACCENTS, "")
            .lowercase(Locale.ROOT)
            .replace("'", "").replace("’", "").replace("&", " and ")
            .replace(SEPARATORS, " ")
            .trim()

    private fun isMovie(wanted: Wanted, names: Set<String>, title: String): Boolean {
        val info = parse(title)
        if (info.kind != MediaKind.MOVIE) return false
        val year = info.year ?: return false
        val wantedYear = wanted.year ?: return false
        if (year !in wantedYear - 1..wantedYear + 1) return false
        // All the text before the year: the parser's own title stops at words like "Web" ("Madame Web").
        val beforeYear = title.replace(LEADING_TAGS, "").substringBeforeLast(year.toString()).trimEnd(' ', '.', '_', '-', '(', '[')
        return normalize(beforeYear) in names
    }

    private fun isPack(wanted: Wanted, names: Set<String>, title: String): Boolean {
        if (parse(title).episode != null) return false
        val name = title.replace(LEADING_TAGS, "")
        val season = SearchResults.seasonPackOf(name)
        val marker = when {
            season != null -> if (season == wanted.season) SearchResults.SEASON_PACK.find(name) else null
            else -> COMPLETE.find(name)
        } ?: return false
        if (EXTRAS.containsMatchIn(name.substring(marker.range.last + 1))) return false
        var before = name.substring(0, marker.range.first)
        // "Show.Complete.Season.1".
        if (normalize(before) !in names) before = before.replace(TRAILING_COMPLETE, "")
        val year = TRAILING_YEAR.find(before)
        if (year != null) {
            val y = year.groupValues[1].toInt()
            if (wanted.year != null && y !in wanted.year - 1..wanted.year + 1) return false
            before = before.substring(0, year.range.first)
        }
        return normalize(before) in names
    }
}
