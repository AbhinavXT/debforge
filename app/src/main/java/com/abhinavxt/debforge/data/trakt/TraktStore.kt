package com.abhinavxt.debforge.data.trakt

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.abhinavxt.debforge.data.prefs.TokenCipher
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.profileKey
import com.abhinavxt.debforge.data.profile.removeProfileKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.traktDataStore by preferencesDataStore(name = "debforge_trakt")

/**
 * Trakt sign-in and sync state. The app's Client ID (the user's own Trakt
 * app, like the TMDB key) and the tokens are encrypted with the
 * Keystore key ([TokenCipher]); only the Client ID and tokens go into backups, and only inside
 * the password-encrypted secrets section.
 */
@Singleton
class TraktStore @Inject constructor(
    private val context: Context,
    private val active: ActiveProfile
) {

    private val keyClientId = stringPreferencesKey("client_id")
    /** Only used to delete it: older versions saved the now-unused secret. */
    private val keyClientSecret = stringPreferencesKey("client_secret")

    /** One profile's sign-in and sync state; the Client ID above is shared by all of them. */
    private class Keys(profileId: Long) {
        val access = stringPreferencesKey(profileKey("access_token", profileId))
        val refresh = stringPreferencesKey(profileKey("refresh_token", profileId))
        val expiresAt = longPreferencesKey(profileKey("expires_at", profileId))
        val user = stringPreferencesKey(profileKey("username", profileId))
        val scrobble = booleanPreferencesKey(profileKey("scrobble", profileId))
        val syncWatched = booleanPreferencesKey(profileKey("sync_watched", profileId))
        val watched = stringSetPreferencesKey(profileKey("watched_keys", profileId))
        val lastActivity = stringPreferencesKey(profileKey("last_activity", profileId))
        val lastSync = longPreferencesKey(profileKey("last_sync_at", profileId))
    }

    data class Credentials(val clientId: String)

    data class Session(
        val credentials: Credentials,
        val accessToken: String,
        val refreshToken: String?,
        val expiresAt: Long
    )

    private fun Preferences.secret(key: Preferences.Key<String>): String? =
        this[key]?.let(TokenCipher::decrypt)?.takeIf { it.isNotBlank() }

    private fun Preferences.credentials(): Credentials? = secret(keyClientId)?.let(::Credentials)

    private fun Preferences.session(k: Keys): Session? {
        val creds = credentials() ?: return null
        val access = secret(k.access) ?: return null
        return Session(creds, access, secret(k.refresh), this[k.expiresAt] ?: 0L)
    }

    val credentialsFlow: Flow<Credentials?> = context.traktDataStore.data.map { it.credentials() }.flowOn(Dispatchers.Default).distinctUntilChanged()

    /** Of the active profile; follows a switch. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> ofActive(flow: (Long) -> Flow<T>): Flow<T> = active.id.flatMapLatest(flow)

    /** Trakt username once signed in, else null. */
    fun userFlow(profileId: Long): Flow<String?> {
        val k = Keys(profileId)
        return context.traktDataStore.data
            .map { p -> p.session(k)?.let { p[k.user] ?: "" } }
            .flowOn(Dispatchers.Default) // Keystore decrypt: never on Main
            .distinctUntilChanged()
    }

    /** Send what's playing in DebForge's player to Trakt. On by default. */
    fun scrobbleFlow(profileId: Long): Flow<Boolean> {
        val k = Keys(profileId)
        return context.traktDataStore.data.map { it[k.scrobble] ?: true }
    }

    /** Mark episodes and movies watched on Trakt as ✓ Watched in the Library. On by default. */
    fun syncWatchedFlow(profileId: Long): Flow<Boolean> {
        val k = Keys(profileId)
        return context.traktDataStore.data.map { it[k.syncWatched] ?: true }
    }

    /** [com.abhinavxt.debforge.domain.TraktMatch] keys of everything watched on Trakt. */
    fun watchedFlow(profileId: Long): Flow<Set<String>> {
        val k = Keys(profileId)
        return context.traktDataStore.data
            .map { p -> if (p.session(k) != null && (p[k.syncWatched] ?: true)) p[k.watched].orEmpty() else emptySet() }
            .distinctUntilChanged()
    }

    fun lastSyncFlow(profileId: Long): Flow<Long> {
        val k = Keys(profileId)
        return context.traktDataStore.data.map { it[k.lastSync] ?: 0L }
    }

    val userFlow: Flow<String?> = ofActive(::userFlow)
    val scrobbleFlow: Flow<Boolean> = ofActive(::scrobbleFlow)
    val syncWatchedFlow: Flow<Boolean> = ofActive(::syncWatchedFlow)
    val watchedFlow: Flow<Set<String>> = ofActive(::watchedFlow)
    val lastSyncFlow: Flow<Long> = ofActive(::lastSyncFlow)

    suspend fun credentials(): Credentials? = context.traktDataStore.data.first().credentials()
    suspend fun session(profileId: Long): Session? = context.traktDataStore.data.first().session(Keys(profileId))
    suspend fun scrobbleEnabled(profileId: Long): Boolean = scrobbleFlow(profileId).first()
    suspend fun syncWatchedEnabled(profileId: Long): Boolean = syncWatchedFlow(profileId).first()
    suspend fun lastActivity(profileId: Long): String? = context.traktDataStore.data.first()[Keys(profileId).lastActivity]
    suspend fun lastSync(profileId: Long): Long = lastSyncFlow(profileId).first()

    suspend fun setCredentials(clientId: String) {
        context.traktDataStore.edit {
            it[keyClientId] = TokenCipher.encrypt(clientId.trim())
            it.remove(keyClientSecret)
        }
    }

    suspend fun setToken(profileId: Long, token: TraktToken, now: Long = System.currentTimeMillis()) {
        val k = Keys(profileId)
        // Trakt reports created_at in seconds; fall back to now if it's missing.
        val created = token.createdAt?.times(1000) ?: now
        val expiresAt = created + (token.expiresIn ?: DEFAULT_LIFETIME_S) * 1000
        context.traktDataStore.edit {
            it[k.access] = TokenCipher.encrypt(token.accessToken)
            if (token.refreshToken != null) it[k.refresh] = TokenCipher.encrypt(token.refreshToken)
            it[k.expiresAt] = expiresAt
        }
    }

    suspend fun setUser(profileId: Long, username: String) = context.traktDataStore.edit { it[Keys(profileId).user] = username }
    suspend fun setScrobble(profileId: Long, v: Boolean) = context.traktDataStore.edit { it[Keys(profileId).scrobble] = v }
    suspend fun setSyncWatched(profileId: Long, v: Boolean) = context.traktDataStore.edit { it[Keys(profileId).syncWatched] = v }

    suspend fun setWatched(profileId: Long, keys: Set<String>, lastActivity: String?, at: Long) = context.traktDataStore.edit {
        val k = Keys(profileId)
        it[k.watched] = keys
        if (lastActivity != null) it[k.lastActivity] = lastActivity else it.remove(k.lastActivity)
        it[k.lastSync] = at
    }

    /** Marks the sync fresh without changing what's watched (nothing new on Trakt). */
    suspend fun touchSync(profileId: Long, at: Long) = context.traktDataStore.edit { it[Keys(profileId).lastSync] = at }

    /** Adds one key right away (a scrobble just finished) so the Library shows it before the next sync. */
    suspend fun addWatched(profileId: Long, key: String) = context.traktDataStore.edit {
        val k = Keys(profileId)
        it[k.watched] = it[k.watched].orEmpty() + key
    }

    suspend fun removeWatched(profileId: Long, keys: Collection<String>) = context.traktDataStore.edit {
        val k = Keys(profileId)
        it[k.watched] = it[k.watched].orEmpty() - keys.toSet()
    }

    /** The Client ID and the default profile's sign-in for the encrypted backup; null without a Client ID. */
    suspend fun backupValues(): com.abhinavxt.debforge.data.backup.SecretsBackup.Trakt? {
        val p = context.traktDataStore.data.first()
        val id = p.secret(keyClientId) ?: return null
        val k = Keys(DEFAULT_PROFILE_ID)
        return com.abhinavxt.debforge.data.backup.SecretsBackup.Trakt(
            id, p.secret(k.access), p.secret(k.refresh), p[k.expiresAt], p[k.user]
        )
    }

    /** Restores a backed-up Trakt sign-in as one unit, per [com.abhinavxt.debforge.data.backup.SecretsBackup.planTrakt]. */
    suspend fun restoreFromBackup(b: com.abhinavxt.debforge.data.backup.SecretsBackup.Trakt) {
        val plan = com.abhinavxt.debforge.data.backup.SecretsBackup.planTrakt(backupValues(), b) ?: return
        val v = plan.value
        val k = Keys(DEFAULT_PROFILE_ID)
        context.traktDataStore.edit {
            it[keyClientId] = TokenCipher.encrypt(v.clientId.trim())
            it.remove(keyClientSecret)
            if (v.accessToken != null) {
                it[k.access] = TokenCipher.encrypt(v.accessToken)
                if (v.refreshToken != null) it[k.refresh] = TokenCipher.encrypt(v.refreshToken) else it.remove(k.refresh)
                it[k.expiresAt] = v.expiresAt ?: 0L
                if (v.username != null) it[k.user] = v.username else it.remove(k.user)
            }
            if (plan.resetWatched) { it.remove(k.watched); it.remove(k.lastActivity); it.remove(k.lastSync) }
        }
    }

    /** Signs [profileId] out but keeps the Client ID, so signing in again is one tap. */
    suspend fun signOut(profileId: Long) = context.traktDataStore.edit {
        val k = Keys(profileId)
        it.remove(k.access); it.remove(k.refresh); it.remove(k.expiresAt); it.remove(k.user)
        it.remove(k.watched); it.remove(k.lastActivity); it.remove(k.lastSync)
    }

    /** Drops everything of [profileId], its flags too; not for the default profile. */
    suspend fun clearProfileKeys(profileId: Long) {
        context.traktDataStore.edit { it.removeProfileKeys(profileId) }
    }

    /** Forgets everything, including the Client ID. */
    suspend fun clearAll() = context.traktDataStore.edit { it.clear() }

    private companion object {
        /** Trakt's documented lifetime when the response doesn't say (24 h). */
        const val DEFAULT_LIFETIME_S = 24L * 60 * 60
    }
}
