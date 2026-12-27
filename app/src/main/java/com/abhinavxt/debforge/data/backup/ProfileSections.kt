package com.abhinavxt.debforge.data.backup

import com.abhinavxt.debforge.data.history.HISTORY_LIMIT
import com.abhinavxt.debforge.data.history.HistoryDao
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.ProfileCreation
import com.abhinavxt.debforge.data.profile.ProfileDao
import com.abhinavxt.debforge.data.profile.ProfileEntity
import com.abhinavxt.debforge.data.watchlist.WatchlistBackup
import com.abhinavxt.debforge.data.watchlist.WatchlistDao
import javax.inject.Inject

/** The parts of a backup that belong to a profile: who there is, their history and their watchlist. */
class ProfileSections @Inject constructor(
    private val profiles: ProfileDao,
    private val history: HistoryDao,
    private val watchlist: WatchlistDao,
    private val active: ActiveProfile,
    private val creation: ProfileCreation
) {
    data class Merged(val historyAdded: Int, val watchlistAdded: Int)

    /** The "profiles", "history" and "watchlist" sections. A failing one is left out. */
    suspend fun export(forFolder: Boolean): Map<String, Any?> {
        val all = profiles.all()
        val out = linkedMapOf<String, Any?>("profiles" to ProfilesBackup.toJson(all))
        runCatching {
            HistoryBackup.toJson(all.flatMap { p ->
                history.all(p.id).let { if (forFolder) FolderSync.shareableHistory(it) else it }.take(HISTORY_LIMIT)
            })
        }.getOrNull()?.let { out["history"] = it }
        runCatching { WatchlistBackup.toJson(all.flatMap { watchlist.all(it.id) }) }.getOrNull()?.let { out["watchlist"] = it }
        return out
    }

    /**
     * Merges a backup's history and watchlist. The file's default profile goes into this device's, the
     * others into the profile of the same name. A missing one is made only with [createMissing], else its
     * rows are skipped. A backup from before profiles goes into the active one. Merge only, never delete.
     */
    suspend fun merge(root: Map<String, Any?>, skipHistory: Boolean, createMissing: Boolean): Merged {
        // Without a route nothing is written: better than putting one person's rows under another.
        val route = runCatching { route(root, createMissing) }.getOrNull() ?: return Merged(0, 0)
        val historyAdded = if (skipHistory) 0 else runCatching {
            HistoryBackup.fromJson(root["history"], route = route).groupBy { it.profileId }.entries
                .sumOf { (id, rows) -> history.mergeFromBackup(id, rows) }
        }.getOrDefault(0)
        val watchlistAdded = runCatching {
            WatchlistBackup.fromJson(root["watchlist"], route).count { watchlist.insertIfAbsent(it) > 0 }
        }.getOrDefault(0)
        return Merged(historyAdded, watchlistAdded)
    }

    private suspend fun route(root: Map<String, Any?>, createMissing: Boolean): ProfileRoute {
        if ("profiles" !in root) {
            val current = active.current
            return { current }
        }
        val here = ProfilesBackup.fromJson(root["profiles"]).mapNotNull { theirs ->
            val mine = if (theirs.id == DEFAULT_PROFILE_ID) DEFAULT_PROFILE_ID else named(theirs, createMissing)
            mine?.let { theirs.id to it }
        }.toMap()
        return { pf -> (pf as? Number)?.let { here[it.toLong()] } }
    }

    private suspend fun named(theirs: ProfileEntity, createMissing: Boolean): Long? {
        val all = profiles.all()
        return all.firstOrNull { it.name.trim().equals(theirs.name, ignoreCase = true) }?.id
            ?: if (createMissing) {
                creation.create(theirs.name, theirs.color, (all.maxOfOrNull { it.position } ?: -1) + 1)
            } else null
    }
}
