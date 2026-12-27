package com.abhinavxt.debforge.data.profile

import com.abhinavxt.debforge.data.playback.AudioResume
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.trakt.TraktStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/**
 * Forgets whatever is stored outside the database under a profile id. A new id can have keys left
 * over, for instance ones a cloud restore brought back without the database.
 */
fun interface ProfileKeysCleaner {
    suspend fun clear(profileId: Long)
}

/** The `@pN` keys of every DataStore that has some, and the PIN's wrong-try count. */
class StoredProfileKeys @Inject constructor(
    private val trakt: TraktStore,
    private val audio: AudioResume,
    private val settings: SettingsStore,
    private val pins: ProfileLock
) : ProfileKeysCleaner {
    override suspend fun clear(profileId: Long) {
        trakt.clearProfileKeys(profileId)
        audio.clearProfileKeys(profileId)
        settings.clearProfileKeys(profileId)
        pins.forget(profileId)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfileKeysModule {
    @Binds
    abstract fun cleaner(impl: StoredProfileKeys): ProfileKeysCleaner
}

/** The one way to make a profile. */
class ProfileCreation @Inject constructor(private val profiles: ProfileDao, private val keys: ProfileKeysCleaner) {
    /** The new profile's id, or null at [MAX_PROFILES]. It starts unlocked and with nothing stored under it. */
    suspend fun create(name: String, color: Int, position: Int): Long? {
        if (profiles.all().size >= MAX_PROFILES) return null
        val id = profiles.insert(
            ProfileEntity(name = name, color = color, locked = false, position = position, createdAt = System.currentTimeMillis())
        )
        try {
            keys.clear(id)
        } catch (e: Exception) {
            // Better no profile than one that shows someone else's leftovers.
            profiles.deleteProfileData(id)
            throw e
        }
        return id
    }
}
