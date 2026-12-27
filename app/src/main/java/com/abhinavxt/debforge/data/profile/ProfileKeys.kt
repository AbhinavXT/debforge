package com.abhinavxt.debforge.data.profile

import androidx.datastore.preferences.core.MutablePreferences

/**
 * The DataStore key name that holds [name] for [profileId]. The default profile keeps the plain
 * name, so what was saved before there were profiles is its own without a migration.
 */
fun profileKey(name: String, profileId: Long): String =
    if (profileId == DEFAULT_PROFILE_ID) name else "$name@p$profileId"

/**
 * Drops every key of [profileId]. For a new profile (a cloud restore can bring back keys under its
 * number) and a deleted one; never for the default, whose keys have no suffix.
 */
fun MutablePreferences.removeProfileKeys(profileId: Long) {
    require(profileId != DEFAULT_PROFILE_ID) { "The default profile's keys can't be cleared" }
    val suffix = "@p$profileId"
    asMap().keys.filter { it.name.endsWith(suffix) }.forEach { remove(it) }
}
