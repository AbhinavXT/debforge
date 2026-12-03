package com.abhinavxt.debforge.ui.history

import com.abhinavxt.debforge.data.history.HistoryEntity
import com.abhinavxt.debforge.data.history.HistoryKind
import com.abhinavxt.debforge.data.history.HistoryOrigin

const val CONTINUE_MAX = 10

/** The Home tab's "Continue listening": audio played part of the way (5% to 95%), newest first, from history rows, one per item, hidden ones skipped until played again (a newer playedAt). */
fun continueListening(rows: List<HistoryEntity>, hidden: Map<String, Long>, max: Int = CONTINUE_MAX): List<HistoryEntity> =
    rows.asSequence()
        .filter { it.kind == HistoryKind.AUDIO && it.origin != HistoryOrigin.YOUTUBE && it.durationMs > 0 } // YouTube replays open the watch page
        .filter { it.positionMs * 20 >= it.durationMs && it.positionMs * 20 <= it.durationMs * 19 }
        .filter { (hidden[it.itemId] ?: Long.MIN_VALUE) < it.playedAt }
        .sortedByDescending { it.playedAt }
        .take(max)
        .toList()

/** A hidden entry as stored in a string set: `playedAt|itemId`. */
fun encodeHidden(itemId: String, playedAt: Long) = "$playedAt|$itemId"

fun decodeHidden(set: Set<String>): Map<String, Long> {
    val out = HashMap<String, Long>()
    for (s in set) {
        val at = s.substringBefore('|').toLongOrNull() ?: continue
        val id = s.substringAfter('|')
        out[id] = maxOf(at, out[id] ?: at)
    }
    return out
}
