package com.abhinavxt.debforge.domain

import java.text.Normalizer

/**
 * Videos named only by their title ("Sintel.mp4", "Tears of Steel.webm"):
 * no year and no release tags, so the parser calls them OTHER. They are worth
 * a TMDB lookup only when the name looks like a title, and a result counts
 * only when it is the same title, so personal videos don't get wrong posters.
 *
 * Pure Kotlin: unit-tested in BareTitleTest.
 */
object BareTitle {

    /** Names that cameras, recorders and chat apps give their files. */
    private val DEVICE_PREFIX = Regex(
        """^(vid|img|pxl|mvi|dsc|dscn|gopr|mov|trim|screen ?record(ing|er)?|screen ?shot|whatsapp|snapchat|inshot|video|clip|recording|untitled|lecture|lesson|episode|part|chapter|sample|trailer)\b"""
    )

    /** Everyday file names that also happen to be film titles somewhere. */
    private val GENERIC = setOf(
        "movie", "film", "intro", "outro", "test", "output", "final", "demo", "main", "new",
        "birthday", "wedding", "vacation", "holiday", "family", "trip", "party"
    )

    private val LONG_NUMBER = Regex("""\d{4,}""")
    private val MARKS = Regex("""\p{M}+""")

    /** What to search TMDB for, or null when [info] is not a bare-titled video. */
    fun query(info: ReleaseInfo): String? {
        if (info.kind != MediaKind.OTHER || !info.isVideo) return null
        val title = info.title.trim()
        val plain = normalize(title)
        val words = plain.split(' ')
        val letters = plain.count { it.isLetter() }
        if (letters < 4 && words.count { w -> w.count { it.isLetter() } >= 2 } < 2) return null
        if (words.size > 10 || plain.count { it.isDigit() } > letters) return null
        if (LONG_NUMBER.containsMatchIn(plain) || DEVICE_PREFIX.containsMatchIn(plain) || plain in GENERIC) return null
        return title
    }

    /** True when the two are the same title, ignoring case, punctuation, accents and a leading "the". */
    fun sameTitle(a: String, b: String): Boolean {
        val x = normalize(a)
        return x.isNotEmpty() && x == normalize(b)
    }

    private fun normalize(s: String): String =
        ReleaseInfo.normalize(
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").replace("'", "").replace("’", "")
        ).removePrefix("the ")
}
