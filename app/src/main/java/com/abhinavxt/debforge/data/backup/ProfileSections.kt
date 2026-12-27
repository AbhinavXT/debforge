package com.abhinavxt.debforge.data.backup

import com.abhinavxt.debforge.data.history.HISTORY_LIMIT
import com.abhinavxt.debforge.data.history.HistoryDao
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.ProfileDao
import com.abhinavxt.debforge.data.watchlist.WatchlistBackup
import com.abhinavxt.debforge.data.watchlist.WatchlistDao
import javax.inject.Inject

/** The parts of a backup that belong to a profile: who there is, their history and their watchlist. */
class ProfileSections @Inject constructor(
    private val profiles: ProfileDao,
    private val history: HistoryDao,
    private val watchlist: WatchlistDao,
    private val active: ActiveProfile
) {
    data class Merged(val historyAdded: Int, val watchlistAdded: Int)

    /** The "profiles", "history" and "watchlist" sections. A failing one is left out. */
    suspend fun export(forFolder: Boolean): Map<String, Any?> {
        val all = profiles.all()
        val out = linkedMapOf<String, Any?>("profiles" to ProfilesBackup.toJson(all))
        runCatching {
            // With many profiles each keeps less, so the file stays small enough to be read back.
            val keep = minOf(HISTORY_LIMIT, MAX_HISTORY / all.size.coerceAtLeast(1))
            HistoryBackup.toJson(all.flatMap { p ->
                history.all(p.id).let { if (forFolder) FolderSync.shareableHistory(it) else it }.take(keep)
            })
        }.getOrNull()?.let { out["history"] = it }
        runCatching { WatchlistBackup.toJson(all.flatMap { watchlist.all(it.id) }) }.getOrNull()?.let { out["watchlist"] = it }
        return out
    }

    /**
     * Merges a backup's history and watchlist into the profiles of the same name, creating the missing
     * ones. A backup from before profiles goes into the active one. Merge only, never delete.
     */
    suspend fun merge(root: Map<String, Any?>, skipHistory: Boolean): Merged {
        // Without a route nothing is written: better than putting one person's rows under another.
        val route = runCatching { route(root) }.getOrNull() ?: return Merged(0, 0)
        val historyAdded = if (skipHistory) 0 else runCatching {
            HistoryBackup.fromJson(root["history"], route = route).groupBy { it.profileId }.entries
                .sumOf { (id, rows) -> history.mergeFromBackup(id, rows) }
        }.getOrDefault(0)
        val watchlistAdded = runCatching {
            WatchlistBackup.fromJson(root["watchlist"], route).count { watchlist.insertIfAbsent(it) > 0 }
        }.getOrDefault(0)
        return Merged(historyAdded, watchlistAdded)
    }

    private suspend fun route(root: Map<String, Any?>): ProfileRoute {
        if ("profiles" !in root) {
            val current = active.current
            return { current }
        }
        val here = ProfilesBackup.fromJson(root["profiles"]).associate { it.id to profiles.findOrInsert(it) }
        return { pf -> (pf as? Number)?.let { here[it.toLong()] } }
    }

    private companion object {
        const val MAX_HISTORY = HISTORY_LIMIT * 4
    }
}
