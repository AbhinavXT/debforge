package com.abhinavxt.debforge.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.data.watchlist.WatchState
import com.abhinavxt.debforge.data.watchlist.WatchlistBackup
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.DataResult
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SearchResult
import com.abhinavxt.debforge.download.follow.CachedHashes
import com.abhinavxt.debforge.download.follow.WatchlistChecker
import com.abhinavxt.debforge.download.follow.WatchlistEnv
import com.abhinavxt.debforge.download.follow.WatchlistNotice
import com.abhinavxt.debforge.download.follow.WatchlistSettings
import com.abhinavxt.debforge.download.follow.jobNeeded
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchlistCheckerTest {

    private class FakeEnv : WatchlistEnv {
        var sources = 1
        var results = listOf(
            SearchResult("h1", "Dune.Part.Two.2024.1080p", "magnet:?h1", 6_000_000_000, 10, null, null, null, null)
        )
        var failures = emptyList<String>()
        var target: ProviderId? = ProviderId.TORBOX
        var autoAdd = false
        var addError: String? = null
        val queries = mutableListOf<SearchRepository.Query>()
        val added = mutableListOf<String>()
        val notices = mutableListOf<WatchlistNotice>()

        override suspend fun sourceCount() = sources
        override suspend fun search(query: SearchRepository.Query): SearchRepository.Outcome {
            queries += query
            return SearchRepository.Outcome(results, failures)
        }
        override suspend fun target() = target
        override suspend fun cached(target: ProviderId?, hashes: List<String>) = CachedHashes(hashes.toSet(), target)
        override fun serviceName(provider: ProviderId) = "TorBox"
        override suspend fun add(provider: ProviderId, magnet: String): DataResult<Unit> {
            addError?.let { return DataResult.Error(it) }
            added += magnet
            return DataResult.Success(Unit)
        }
        override suspend fun settings() = WatchlistSettings(autoAdd = autoAdd)
        override fun checkFailedMessage() = "failed"
        override fun noServiceMessage() = "no service"
        override fun notify(notices: List<WatchlistNotice>) {
            this.notices += notices
        }
    }

    private lateinit var db: DebForgeDatabase
    private val dao get() = db.watchlistDao()
    private val env = FakeEnv()
    private val checker by lazy { WatchlistChecker(dao, env).apply { pauseMs = 0 } }

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    private suspend fun dune(tmdbId: Long = 1, profileId: Long = 1, notified: String? = null) = dao.upsert(
        WatchlistEntity(
            profileId = profileId, tmdbId = tmdbId, kind = MediaKind.MOVIE, title = "Dune: Part Two", originalTitle = null,
            year = 2024, releaseDate = "2024-03-01", posterPath = null, imdbId = "tt15239678", targetSeason = null,
            addedAt = tmdbId, notifiedHash = notified
        )
    )

    @Test
    fun nothingIsSearchedWithoutSources() = runBlocking {
        val id = dune()
        env.sources = 0
        checker.check()
        assertTrue(env.queries.isEmpty())
        assertEquals(0L, dao.get(id)!!.lastCheckedAt)
    }

    @Test
    fun foundIsSavedAndToldOnceAndNotAddedByDefault() = runBlocking {
        val id = dune()
        checker.check()
        checker.check(System.currentTimeMillis() + 48 * 3_600_000L)
        assertEquals("tt15239678", env.queries.single().imdb)
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
        assertEquals("Dune: Part Two (2024)", env.notices.single().name)
        assertEquals("TorBox", env.notices.single().cachedOn)
        assertTrue(env.added.isEmpty())
    }

    @Test
    fun aReleaseAlreadyToldAboutIsNotToldAgain() = runBlocking {
        dune(notified = "h1")
        checker.check()
        assertTrue(env.notices.isEmpty())
    }

    @Test
    fun profilesShareOneSearchAndOneNotice() = runBlocking {
        val a = dune()
        val b = dune(profileId = 2)
        checker.check()
        assertEquals(1, env.queries.size)
        assertEquals(1, env.notices.size)
        checker.add(a)
        assertEquals(WatchState.ADDED, dao.get(b)!!.state)
        assertEquals(1, env.added.size)
    }

    @Test
    fun atMostEightSearchesARun() = runBlocking {
        (1L..10L).forEach { dune(it) }
        checker.check()
        assertEquals(8, env.queries.size)
    }

    @Test
    fun whenNoSourceAnswersTheRunStopsAndTheRowStaysDue() = runBlocking {
        val id = dune(1)
        dune(2)
        env.results = emptyList()
        env.failures = listOf("down")
        checker.check()
        assertEquals(1, env.queries.size)
        assertEquals("failed", dao.get(id)!!.lastError)
        assertEquals(0L, dao.get(id)!!.lastCheckedAt)
    }

    @Test
    fun addActionAddsOnce() = runBlocking {
        val id = dune()
        checker.check()
        val done = checker.add(id) as WatchlistChecker.Added.Done
        assertEquals("TorBox", done.notice.addedTo)
        assertEquals(WatchState.ADDED, dao.get(id)!!.state)
        assertEquals("TORBOX", dao.get(id)!!.addedTo)
        assertEquals(WatchlistChecker.Added.Gone, checker.add(id))
        assertEquals(listOf("magnet:?h1"), env.added)
    }

    @Test
    fun aFailedAddStaysFound() = runBlocking {
        val id = dune()
        checker.check()
        env.addError = "full"
        assertTrue(checker.add(id) is WatchlistChecker.Added.Failed)
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
        assertEquals("full", dao.get(id)!!.lastError)
    }

    @Test
    fun addsByItselfOnlyWhenTurnedOn() = runBlocking {
        env.autoAdd = true
        val id = dune()
        checker.check()
        assertEquals(WatchState.ADDED, dao.get(id)!!.state)
        assertEquals("TorBox", env.notices.single().addedTo)
    }

    @Test
    fun autoAddWithoutAServiceOnlyNotifies() = runBlocking {
        env.autoAdd = true
        env.target = null
        val id = dune()
        checker.check()
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
        assertFalse(env.notices.single().canAdd)
        assertNull(env.notices.single().addedTo)
    }

    @Test
    fun aFindNeverOverwritesAnAddedRow() = runBlocking {
        val id = dune()
        dao.setAdded(id, "TORBOX")
        assertEquals(0, dao.setFound(id, "t", "h", "magnet:?x", 1, false, 1))
        assertEquals(WatchState.ADDED, dao.get(id)!!.state)
    }

    @Test
    fun anUnknownServiceInABackupIsNotKept() {
        val row = WatchlistBackup.fromJson(
            mapOf("items" to listOf(mapOf("k" to "MOVIE", "id" to 1, "t" to "A", "ad" to "NOPE"))), 1
        ).single()
        assertNull(row.addedTo)
        assertEquals(WatchState.WANTED, row.state)
    }

    @Test
    fun jobRunsForFollowsSubscriptionsOrWaitingTitlesWithASource() {
        assertTrue(jobNeeded(follows = true, subscribed = false, wanted = 0, sources = 0))
        assertTrue(jobNeeded(follows = false, subscribed = true, wanted = 0, sources = 0))
        assertTrue(jobNeeded(follows = false, subscribed = false, wanted = 1, sources = 1))
        assertFalse(jobNeeded(follows = false, subscribed = false, wanted = 1, sources = 0))
        assertFalse(jobNeeded(follows = false, subscribed = false, wanted = 0, sources = 1))
    }
}
