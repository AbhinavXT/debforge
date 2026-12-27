package com.abhinavxt.debforge.data.profile

import android.content.Context
import android.os.StrictMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whose watch progress and history the app is showing. Kept in SharedPreferences and read
 * synchronously, so the first screen and the players never see another profile's rows.
 */
@Singleton
class ActiveProfile internal constructor(context: Context, profiles: ProfileDao, scope: CoroutineScope) {
    @Inject
    constructor(@ApplicationContext context: Context, profiles: ProfileDao) :
        this(context, profiles, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private val prefs = context.getSharedPreferences("debforge_profile", Context.MODE_PRIVATE)

    private val _id = MutableStateFlow(read())
    val id: StateFlow<Long> = _id.asStateFlow()
    val current: Long get() = _id.value

    init {
        // The preference can outlive the database (a cloud restore brings only the former).
        val stored = current
        if (stored != DEFAULT_PROFILE_ID) scope.launch {
            if (profiles.get(stored) == null && _id.compareAndSet(stored, DEFAULT_PROFILE_ID)) write(DEFAULT_PROFILE_ID)
        }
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
