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

    /** Backup files in [names] written by other devices (everything named debforge-*.json except [own]). */
    fun otherDeviceFiles(names: List<String>, own: String): List<String> =
        names.filter { it.startsWith(PREFIX) && it.endsWith(EXT) && it != own }.distinct().sorted()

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
