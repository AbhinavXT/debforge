package com.abhinavxt.debforge.data.backup

import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.ProfileEntity

/** A backed-up row's "pf" -> the profile on this device to restore it into; null drops the row. */
typealias ProfileRoute = (Any?) -> Long?

/**
 * The "profiles" section of a backup: `{"v":1,"items":[{"id":…,"n":name,"c":colour,"pos":position}]}`.
 * Names and looks only: never the lock or the PIN. "id" only links the file's own rows to a profile.
 * Pure; the decoder never throws.
 */
object ProfilesBackup {
    /** Far more than a household; bounds what a crafted file can make a restore do. */
    const val MAX_PROFILES = 50
    private const val MAX_NAME = 40
    private const val COLORS = 8

    fun toJson(profiles: List<ProfileEntity>): Map<String, Any?> = linkedMapOf(
        "v" to 1,
        "items" to profiles.map {
            linkedMapOf<String, Any?>("id" to it.id, "n" to it.name, "c" to it.color, "pos" to it.position)
        }
    )

    /** The file's profiles, unlocked and in their order; each [ProfileEntity.id] is the file's. */
    fun fromJson(value: Any?, now: Long = System.currentTimeMillis()): List<ProfileEntity> {
        val m = value as? Map<*, *> ?: return emptyList()
        return (m["items"] as? List<*>).orEmpty().take(MAX_PROFILES).mapNotNull { e ->
            val o = e as? Map<*, *> ?: return@mapNotNull null
            val id = (o["id"] as? Number)?.toLong()?.takeIf { it > 0 } ?: return@mapNotNull null
            val name = (o["n"] as? String)?.trim()?.take(MAX_NAME) ?: return@mapNotNull null
            // Only the default profile can be nameless.
            if (name.isEmpty() && id != DEFAULT_PROFILE_ID) return@mapNotNull null
            ProfileEntity(
                id = id,
                name = name,
                color = (o["c"] as? Number)?.toInt()?.takeIf { it in 0 until COLORS } ?: 0,
                locked = false,
                position = (o["pos"] as? Number)?.toInt() ?: 0,
                createdAt = now
            )
        }.distinctBy { it.id }.sortedBy { it.position }
    }
}
