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
    /** [skippedRows]: rows of profiles left out because the device already has as many as it can hold. */
    data class Merged(val historyAdded: Int, val watchlistAdded: Int, val skippedRows: Int = 0)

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
        var skipped = 0
        val historyAdded = if (skipHistory) 0 else runCatching {
            val (rows, over) = HistoryBackup.fromJson(root["history"], route = route).partition { it.profileId > 0 }
            skipped += over.size
            rows.groupBy { it.profileId }.entries.sumOf { (id, mine) -> history.mergeFromBackup(id, mine) }
        }.getOrDefault(0)
        val watchlistAdded = runCatching {
            val (rows, over) = WatchlistBackup.fromJson(root["watchlist"], route).partition { it.profileId > 0 }
            skipped += over.size
            rows.count { watchlist.insertIfAbsent(it) > 0 }
        }.getOrDefault(0)
        return Merged(historyAdded, watchlistAdded, skipped)
    }

    /**
     * Where each of the file's profiles goes here. One that could not be created for lack of room gets a
     * negative id of its own, so its rows can be counted.
     */
    private suspend fun route(root: Map<String, Any?>, createMissing: Boolean): ProfileRoute {
        if ("profiles" !in root) {
            val current = active.current
            return { current }
        }
        val (default, others) = ProfilesBackup.fromJson(root["profiles"]).partition { it.id == DEFAULT_PROFILE_ID }
        val here = HashMap<Long, Long>()
        // The default goes first and takes this device's, which no name may then match.
        default.forEach { here[it.id] = DEFAULT_PROFILE_ID }
        val claimed = here.values.toSet()
        // Deliberate: names differing only in case or surrounding spaces are one person, so they merge.
        others.groupBy { it.name.trim().lowercase() }.values.forEachIndexed { index, same ->
            val mine = named(same.first(), claimed, createMissing) { -(index + 1L) }
            if (mine != null) same.forEach { here[it.id] = mine }
        }
        return { pf -> (pf as? Number)?.let { here[it.toLong()] } }
    }

    /** [full] when it should be created but there is no room; null when it is to be skipped. */
    private suspend fun named(theirs: ProfileEntity, claimed: Set<Long>, createMissing: Boolean, full: () -> Long): Long? {
        val all = profiles.all()
        all.firstOrNull { it.id !in claimed && it.name.trim().equals(theirs.name, ignoreCase = true) }?.let { return it.id }
        if (!createMissing) return null
        return creation.create(theirs.name, theirs.color, (all.maxOfOrNull { it.position } ?: -1) + 1) ?: full()
    }
}
