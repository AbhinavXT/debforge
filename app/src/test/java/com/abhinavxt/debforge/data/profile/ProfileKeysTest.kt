package com.abhinavxt.debforge.data.profile

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.playback.AudioResume
import com.abhinavxt.debforge.data.playback.audioResumeStore
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.prefs.TokenCipher
import com.abhinavxt.debforge.data.prefs.settingsDataStore
import com.abhinavxt.debforge.data.trakt.TraktStore
import com.abhinavxt.debforge.data.trakt.TraktToken
import com.abhinavxt.debforge.data.trakt.traktDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.spec.SecretKeySpec

/** The DataStore data that belongs to a profile: Trakt, audio resume points, history pause and hidden rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileKeysTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: DebForgeDatabase
    private lateinit var active: ActiveProfile
    private lateinit var trakt: TraktStore
    private lateinit var audio: AudioResume
    private lateinit var settings: SettingsStore

    @Before
    fun open() = runBlocking {
        TokenCipher.testKey = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java)
            .addCallback(DebForgeDatabase.ON_CREATE).allowMainThreadQueries().build()
        active = ActiveProfile(context, db.profileDao())
        trakt = TraktStore(context, active)
        audio = AudioResume(context)
        settings = SettingsStore(context, active)
        context.traktDataStore.edit { it.clear() }
        context.audioResumeStore.edit { it.clear() }
        context.settingsDataStore.edit { it.clear() }
        Unit
    }

    @After
    fun close() {
        db.close()
        TokenCipher.testKey = null
    }

    private fun token(access: String) = TraktToken(accessToken = access, refreshToken = "r-$access", expiresIn = 100_000, createdAt = 1)

    /** A value in every per-profile key of [p]. */
    private suspend fun fill(p: Long, tag: String) {
        trakt.setToken(p, token("a-$tag"))
        trakt.setUser(p, "user-$tag")
        trakt.setScrobble(p, false)
        trakt.setSyncWatched(p, false)
        trakt.setWatched(p, setOf("w-$tag"), "act-$tag", p * 10)
        audio.save(p, "x", p * 100, 1_000)
        settings.setHistoryPaused(p, true)
        settings.hideContinue(p, "h-$tag")
    }

    private suspend fun assertFilled(p: Long, tag: String) {
        assertEquals("a-$tag", trakt.session(p)?.accessToken)
        assertEquals("r-a-$tag", trakt.session(p)?.refreshToken)
        assertEquals("user-$tag", trakt.userFlow(p).first())
        assertEquals(false, trakt.scrobbleEnabled(p))
        assertEquals(false, trakt.syncWatchedEnabled(p))
        trakt.setSyncWatched(p, true)
        assertEquals(setOf("w-$tag"), trakt.watchedFlow(p).first())
        trakt.setSyncWatched(p, false)
        assertEquals("act-$tag", trakt.lastActivity(p))
        assertEquals(p * 10, trakt.lastSync(p))
        assertEquals(p * 100, audio.get(p, "x")?.positionMs)
        assertEquals(true, settings.historyPausedFlow(p).first())
        assertEquals(setOf("h-$tag"), settings.continueHiddenFlow(p).first())
    }

    private suspend fun assertEmpty(p: Long) {
        assertNull(trakt.session(p))
        assertNull(trakt.userFlow(p).first())
        assertEquals(true, trakt.scrobbleEnabled(p))
        assertEquals(true, trakt.syncWatchedEnabled(p))
        assertEquals(emptySet<String>(), trakt.watchedFlow(p).first())
        assertNull(trakt.lastActivity(p))
        assertEquals(0L, trakt.lastSync(p))
        assertNull(audio.get(p, "x"))
        assertEquals(false, settings.historyPausedFlow(p).first())
        assertEquals(emptySet<String>(), settings.continueHiddenFlow(p).first())
    }

    @Test
    fun theDefaultProfileReadsWhatWasSavedBeforeProfiles() = runBlocking {
        trakt.setCredentials("client")
        context.traktDataStore.edit {
            it[stringPreferencesKey("access_token")] = TokenCipher.encrypt("a-old")
            it[stringPreferencesKey("refresh_token")] = TokenCipher.encrypt("r-a-old")
            it[longPreferencesKey("expires_at")] = 5L
            it[stringPreferencesKey("username")] = "user-old"
            it[booleanPreferencesKey("scrobble")] = false
            it[booleanPreferencesKey("sync_watched")] = false
            it[stringSetPreferencesKey("watched_keys")] = setOf("w-old")
            it[stringPreferencesKey("last_activity")] = "act-old"
            it[longPreferencesKey("last_sync_at")] = 10L
        }
        context.audioResumeStore.edit { it[stringPreferencesKey("entries")] = """{"x":{"p":100,"d":1000,"t":1}}""" }
        context.settingsDataStore.edit {
            it[booleanPreferencesKey("history_paused")] = true
            it[stringSetPreferencesKey("continue_hidden")] = setOf("h-old")
        }
        assertFilled(DEFAULT_PROFILE_ID, "old")
        assertEmpty(2)
    }

    @Test
    fun profilesDoNotSeeEachOther() = runBlocking {
        trakt.setCredentials("client")
        fill(1, "one")
        assertEmpty(2)
        fill(2, "two")
        assertFilled(1, "one")
        assertFilled(2, "two")
        trakt.removeWatched(2, listOf("w-two"))
        trakt.addWatched(2, "w-more")
        trakt.touchSync(2, 99)
        audio.forget(2, "x")
        assertFilled(1, "one")
        audio.save(2, "x", 200, 1_000)
        audio.forgetAll(2, listOf("x"))
        trakt.signOut(2)
        assertNull(trakt.session(2))
        assertFilled(1, "one")
    }

    @Test
    fun readsFollowTheActiveProfile() = runBlocking {
        trakt.setCredentials("client")
        fill(1, "one")
        fill(2, "two")
        trakt.setSyncWatched(1, true)
        trakt.setSyncWatched(2, true)
        for ((p, tag) in listOf(1L to "one", 2L to "two")) {
            active.set(p)
            assertEquals("user-$tag", trakt.userFlow.first())
            assertEquals(setOf("w-$tag"), trakt.watchedFlow.first())
            assertEquals(p * 10, trakt.lastSyncFlow.first())
            assertEquals(setOf("h-$tag"), settings.continueHiddenFlow.first())
            assertEquals(true, settings.historyPausedFlow.first())
        }
    }

    @Test
    fun clearingAProfilesKeysLeavesTheOthers() = runBlocking {
        trakt.setCredentials("client")
        fill(1, "one")
        fill(2, "two")
        fill(12, "twelve")
        trakt.clearProfileKeys(2)
        audio.clearProfileKeys(2)
        settings.clearProfileKeys(2)
        assertEmpty(2)
        assertFilled(1, "one")
        assertFilled(12, "twelve")
        assertEquals("client", trakt.credentials()?.clientId)
    }

    @Test
    fun theDefaultProfilesKeysCannotBeCleared() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { trakt.clearProfileKeys(DEFAULT_PROFILE_ID) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { settings.clearProfileKeys(DEFAULT_PROFILE_ID) } }
    }
}
