package com.abhinavxt.debforge.data.podcast

/** Longest intro or outro that can be skipped, in seconds. */
const val MAX_SHOW_SKIP_SEC = 600

/** Speeds offered per show; null in [ShowPrefs.speed] = the player's own speed. */
val SHOW_SPEEDS = listOf(0.8f, 1f, 1.2f, 1.25f, 1.5f, 1.75f, 2f)

/** Skip steps offered per show, in seconds; 0 = off. */
val SHOW_SKIP_STEPS = listOf(0, 10, 15, 30, 45, 60, 90)

/** Playback settings of one followed show: [speed] null = default, skip lengths in seconds (0 = off). */
data class ShowPrefs(val speed: Float? = null, val introSec: Int = 0, val outroSec: Int = 0) {
    val isDefault: Boolean get() = speed == null && introSec == 0 && outroSec == 0
}

/**
 * Per-show settings keyed by feed url, stored as one preference: a line per show, `url<TAB>speed<TAB>intro<TAB>outro`
 * (speed empty = default). Default rows are not stored. The decoder never throws.
 */
object ShowPrefsCodec {
    fun encode(m: Map<String, ShowPrefs>): String = m.entries
        .filter { !it.value.isDefault && it.key.none { c -> c == '\t' || c == '\n' || c == '\r' } }
        .sortedBy { it.key }
        .joinToString("\n") { (u, p) -> "$u\t${p.speed ?: ""}\t${p.introSec}\t${p.outroSec}" }

    fun decode(s: String?): Map<String, ShowPrefs> {
        if (s.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, ShowPrefs>()
        for (line in s.lines()) {
            val f = line.split('\t')
            if (f.size != 4 || f[0].isEmpty()) continue
            val speed = f[1].toFloatOrNull()?.takeIf { it in 0.25f..4f }
            val p = ShowPrefs(speed, (f[2].toIntOrNull() ?: 0).coerceIn(0, MAX_SHOW_SKIP_SEC), (f[3].toIntOrNull() ?: 0).coerceIn(0, MAX_SHOW_SKIP_SEC))
            if (!p.isDefault) out[f[0]] = p
        }
        return out
    }
}
