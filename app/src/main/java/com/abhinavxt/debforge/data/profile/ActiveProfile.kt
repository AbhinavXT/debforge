package com.abhinavxt.debforge.data.profile

import android.content.Context
import android.os.StrictMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whose watch progress and history the app is showing. Kept in SharedPreferences and read
 * synchronously, so the first screen and the players never see another profile's rows.
 */
@Singleton
class ActiveProfile @Inject constructor(@ApplicationContext context: Context, profiles: ProfileDao) {
    private val prefs = context.getSharedPreferences("debforge_profile", Context.MODE_PRIVATE)

    private val _id = MutableStateFlow(existing(read(), profiles))
    val id: StateFlow<Long> = _id.asStateFlow()
    val current: Long get() = _id.value

    /**
     * [stored] if there is such a profile, else the default. Checked before anyone can read the id: a row
     * written under a missing one would be inherited by the next profile to get that number. Blocks, but
     * only when a profile other than the default was last active.
     */
    private fun existing(stored: Long, profiles: ProfileDao): Long {
        if (stored == DEFAULT_PROFILE_ID || runBlocking { profiles.get(stored) } != null) return stored
        write(DEFAULT_PROFILE_ID)
        return DEFAULT_PROFILE_ID
    }

    internal fun set(id: Long) {
        write(id)
        _id.value = id
    }

    private fun write(id: Long) = prefs.edit().putLong(KEY, id).apply()

    private fun read(): Long {
        val policy = StrictMode.allowThreadDiskReads()
        return try { prefs.getLong(KEY, DEFAULT_PROFILE_ID) } finally { StrictMode.setThreadPolicy(policy) }
    }

    private companion object {
        const val KEY = "active_id"
    }
}
