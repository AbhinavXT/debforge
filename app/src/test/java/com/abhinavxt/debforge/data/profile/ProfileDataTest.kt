package com.abhinavxt.debforge.data.profile

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.history.HistoryEntity
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.playback.PlaybackEntity
import com.abhinavxt.debforge.data.playback.PlaybackPositions
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ProviderId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileDataTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: DebForgeDatabase

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java)
            .addCallback(DebForgeDatabase.ON_CREATE).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    private fun active() = ActiveProfile(context, db.profileDao(), CoroutineScope(Dispatchers.Unconfined))

    private fun position(profile: Long, ms: Long) =
        PlaybackEntity(profile, "a", ProviderId.TORBOX, "ref", "a.mkv", "A", null, ms, 100_000, false, 1)

    private suspend fun add(name: String) =
        db.profileDao().insert(ProfileEntity(name = name, color = 1, locked = false, position = 1, createdAt = 1))

    /** A row in each per-profile table. */
    private suspend fun fill(profile: Long) {
        db.playbackDao().upsert(position(profile, 1))
        db.historyDao().upsert(HistoryEntity(profile, "a", "VIDEO", "CLOUD", null, "s", null, null, "t", null, null, 0, 0, 1))
        db.watchlistDao().insertIfAbsent(
            WatchlistEntity(profileId = profile, tmdbId = 7, kind = MediaKind.MOVIE, title = "Dune", originalTitle = null, year = null,
                releaseDate = null, posterPath = null, imdbId = null, targetSeason = null, addedAt = 1)
        )
    }

    @Test
    fun deletingAProfileRemovesOnlyItsData() = runBlocking {
        val other = add("kid")
        fill(DEFAULT_PROFILE_ID)
        fill(other)
        db.profileDao().deleteProfileData(other)

        assertNull(db.profileDao().get(other))
        assertNull(db.playbackDao().get(other, "a"))
        assertEquals(emptyList<Any>(), db.historyDao().all(other))
        assertEquals(emptyList<Any>(), db.watchlistDao().all(other))
        assertEquals(1L, db.profileDao().get(DEFAULT_PROFILE_ID)?.id)
        assertEquals(1L, db.playbackDao().get(DEFAULT_PROFILE_ID, "a")?.positionMs)
        assertEquals(1, db.historyDao().all(DEFAULT_PROFILE_ID).size)
        assertEquals(1, db.watchlistDao().all(DEFAULT_PROFILE_ID).size)
    }

    @Test
    fun positionsOfOneItemAreSeparateAndFollowTheActiveProfile() = runBlocking {
        val other = add("kid")
        val active = active()
        val positions = PlaybackPositions(db.playbackDao(), active)
        db.playbackDao().upsert(position(DEFAULT_PROFILE_ID, 10))
        db.playbackDao().upsert(position(other, 20))

        assertEquals(10L, positions.get("a")?.positionMs)
        assertEquals(listOf(10L), positions.all.first().map { it.positionMs })
        active.set(other)
        assertEquals(20L, positions.get("a")?.positionMs)
        assertEquals(listOf(20L), positions.all.first().map { it.positionMs })

        positions.forget(other, "a")
        assertNull(positions.get("a"))
        assertEquals(10L, db.playbackDao().get(DEFAULT_PROFILE_ID, "a")?.positionMs)
    }

    @Test
    fun theActiveProfileIsRememberedAndAMissingOneFallsBackToTheDefault() = runBlocking {
        context.getSharedPreferences("debforge_profile", Context.MODE_PRIVATE).edit().clear().commit()
        val other = add("kid")
        val first = active()
        assertEquals(DEFAULT_PROFILE_ID, first.current)
        first.set(other)
        assertEquals(other, active().current)

        db.profileDao().deleteProfileData(other)
        val after = active()
        // The check runs off the constructor's thread (Room's own executor).
        kotlinx.coroutines.withTimeout(5_000) { after.id.first { it == DEFAULT_PROFILE_ID } }
        assertEquals(DEFAULT_PROFILE_ID, active().current)
    }
}
