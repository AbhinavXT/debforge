package com.abhinavxt.debforge.data.backup

/**
 * Pure helpers for syncing through a shared folder (Syncthing, a cloud drive...):
 * each device writes its own `debforge-<device>.json` and merges the others'.
 */
object FolderSync {
    const val PREFIX = "debforge-"
    const val EXT = ".json"
    const val FORMAT_SUPPORTED = 1

    /** A short, filesystem-safe device id: lowercase letters, digits and dashes. */
    fun sanitizeDevice(raw: String): String {
        val s = raw.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("").replace(Regex("-+"), "-").trim('-').take(40)
        return s.ifEmpty { "device" }
    }

    fun fileName(device: String): String = PREFIX + sanitizeDevice(device) + EXT

    private val DEVICE_FILE = Regex("^debforge-[a-z0-9]+(-[a-z0-9]+)*\\.json$")

    /**
     * Backup files in [names] written by other devices: exactly `debforge-<id>.json`, so copies like
     * "debforge-x (1).json" or Syncthing's ".sync-conflict" files are ignored. [own] is excluded.
     */
    fun otherDeviceFiles(names: List<String>, own: String): List<String> =
        names.filter { DEVICE_FILE.matches(it) && it != own }.distinct().sorted()

    private val ACCOUNT_LINK = Regex("^https://([a-z0-9.-]+)(/[^?#@]*)?$")
    private val ACCOUNT_HOSTS = listOf("real-debrid.com", "alldebrid.com")

    /**
     * True for a reference that must stay off the shared folder: `dl:` and magnet links, pasted or signed
     * URLs, anything with a query string. Ids stay, and so do tokenless account links
     * (a Real-Debrid `https://real-debrid.com/d/<id>` or AllDebrid `https://alldebrid.com/f/<id>`
     * only work signed in to that account), so a movie started on one device continues on another.
     */
    fun isLinkRef(ref: String?): Boolean {
        if (ref == null) return false
        val r = ref.trim().lowercase()
        if (r.startsWith("dl:") || r.startsWith("magnet:")) return true
        if ("://" in r) {
            val host = ACCOUNT_LINK.matchEntire(r)?.groupValues?.get(1) ?: return true
            return ACCOUNT_HOSTS.none { host == it || host.endsWith(".$it") }
        }
        return "?" in r && "=" in r
    }

    /** History rows safe for a shared folder: not LOCAL, and no row that points at a link. */
    fun shareableHistory(rows: List<com.abhinavxt.debforge.data.history.HistoryEntity>) = rows.filter {
        it.origin != com.abhinavxt.debforge.data.history.HistoryOrigin.LOCAL &&
            !isLinkRef(it.itemId) && !isLinkRef(it.sourceRef) && !isLinkRef(it.parentRef)
    }

    /** Favourites and playlist tracks without link-like ids. */
    fun shareableLists(s: com.abhinavxt.debforge.data.playback.AudioListsState) =
        com.abhinavxt.debforge.data.playback.AudioListsState(
            s.favourites.filterNotTo(LinkedHashSet()) { isLinkRef(it) },
            s.playlists.map { p -> p.copy(trackIds = p.trackIds.filterNot { isLinkRef(it) }) },
            s.ytMeta
        )

    /** The folder file keeps every setting except the download folder (it means nothing on another device). */
    fun shareableSettings(values: Map<String, Any>): Map<String, Any> = values - "download_dir"

    /**
     * The root of a DebForge backup, or null when [root] is not one or was made by a newer
     * file format (skipped, never half-read). Unknown keys inside are simply never looked at.
     */
    fun usableRoot(root: Map<String, Any?>?): Map<String, Any?>? {
        if (root == null || root["app"] != "DebForge") return null
        val format = (root["format"] as? Number)?.toInt() ?: return null
        return root.takeIf { format in 1..FORMAT_SUPPORTED }
    }
}
