package com.abhinavxt.debforge.download

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.data.watchlist.ADD_UNCONFIRMED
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
import com.abhinavxt.debforge.download.DownloadNotifications
import com.abhinavxt.debforge.download.follow.WatchlistNotice
import com.abhinavxt.debforge.download.follow.WatchlistSettings
import com.abhinavxt.debforge.download.follow.jobNeeded
import com.abhinavxt.debforge.download.follow.pickTarget
import com.abhinavxt.debforge.download.follow.runSteps
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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
        var addDelayMs = 0L
        var failingTitle: String? = null
        var throwingTitle: String? = null
        var notifyThrows = false
        var onSearch: suspend () -> Unit = {}
        var onAutoAdd: suspend () -> Unit = {}
        val queries = mutableListOf<SearchRepository.Query>()
        val added = mutableListOf<String>()
        val notices = mutableListOf<WatchlistNotice>()

        override suspend fun sourceCount() = sources
        override suspend fun search(query: SearchRepository.Query): SearchRepository.Outcome {
            queries += query
            onSearch()
            if (query.text == throwingTitle) error("boom")
            if (query.text == failingTitle) return SearchRepository.Outcome(emptyList(), listOf("500"))
            return SearchRepository.Outcome(results, failures)
        }
        override suspend fun target(): ProviderId? {
            onAutoAdd()
            return target
        }
        override fun addTimeoutMessage() = "timeout"
        override suspend fun cached(target: ProviderId?, hashes: List<String>) = CachedHashes(hashes.toSet(), target)
        override fun serviceName(provider: ProviderId) = "TorBox"
        override suspend fun add(provider: ProviderId, magnet: String): DataResult<Unit> {
            delay(addDelayMs)
            addError?.let { return DataResult.Error(it) }
            added += magnet
            return DataResult.Success(Unit)
        }
        override suspend fun settings() = WatchlistSettings(autoAdd = autoAdd)
        override fun checkFailedMessage() = "failed"
        override fun noServiceMessage() = "no service"
        var locked = emptySet<Long>()
        override suspend fun lockedProfiles() = locked
        override fun notify(notices: List<WatchlistNotice>) {
            if (notifyThrows) error("no notification")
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

    private suspend fun dune(tmdbId: Long = 1, profileId: Long = 1, notified: String? = null, title: String = "Dune: Part Two") = dao.upsert(
        WatchlistEntity(
            profileId = profileId, tmdbId = tmdbId, kind = MediaKind.MOVIE, title = title, originalTitle = null,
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
    fun checkNowSearchesOneTitleWhetherOrNotDue() = runBlocking {
        val id = dune()
        val other = dune(tmdbId = 2, title = "Other")
        dao.setChecked(id, System.currentTimeMillis(), null)
        checker.checkNow(id)
        assertEquals("Dune: Part Two", env.queries.single().text)
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
        assertEquals(WatchState.WANTED, dao.get(other)!!.state)
        assertEquals(1, env.notices.size)
        // Found already: nothing more to search.
        checker.checkNow(id)
        assertEquals(1, env.queries.size)
    }

    @Test
    fun checkNowSaysWhenNoSourceAnswers() = runBlocking {
        val id = dune()
        env.failingTitle = "Dune: Part Two"
        checker.checkNow(id)
        assertEquals("failed", dao.get(id)!!.lastError)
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
    fun aLockedProfilesTitleIsNotNamed() = runBlocking {
        dune(profileId = 2)
        env.locked = setOf(2L)
        checker.check()
        val notice = env.notices.single()
        assertTrue(notice.hidden)
        assertEquals("", notice.name)
        assertEquals(false, notice.canAdd)
    }

    @Test
    fun aTitleAnOpenProfileWantsTooIsNamed() = runBlocking {
        dune()
        dune(profileId = 2)
        env.locked = setOf(2L)
        checker.check()
        assertEquals("Dune: Part Two (2024)", env.notices.single().name)
    }

    @Test
    fun hiddenFindsArePostedAsACountOnly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hidden = WatchlistNotice(5, "", null, null, cached = false, canAdd = false, hidden = true)
        DownloadNotifications.notifyWatchlist(context, listOf(hidden, hidden.copy(rowId = 6)))
        val posted = org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.NotificationManager::class.java)).allNotifications.single()
        assertEquals("2 titles from your watchlist found", posted.extras.getString("android.title"))
        assertNull(posted.extras.getCharSequence("android.text"))
        assertNull(posted.actions)
    }

    @Test
    fun atMostEightSearchesARun() = runBlocking {
        (1L..10L).forEach { dune(it) }
        checker.check()
        assertEquals(8, env.queries.size)
    }

    @Test
    fun aFailingTitleIsRecordedAndTheOthersAreStillChecked() = runBlocking {
        val bad = dune(1)
        val thrown = dune(2, title = "Thrown")
        val good = dune(3, title = "Other")
        env.results = listOf(env.results.single().copy(title = "Other.2024.1080p"))
        env.failingTitle = "Dune: Part Two"
        env.throwingTitle = "Thrown"
        val now = System.currentTimeMillis()
        checker.check(now)
        assertEquals(3, env.queries.size)
        listOf(bad, thrown).forEach {
            assertEquals("failed", dao.get(it)!!.lastError)
            assertEquals(now, dao.get(it)!!.lastCheckedAt)
        }
        assertEquals(WatchState.FOUND, dao.get(good)!!.state)
        // An old release: a day normally, two after a failure.
        assertTrue(dao.due(now + 47 * 3_600_000L, 10).isEmpty())
        assertEquals(2, dao.due(now + 49 * 3_600_000L, 10).size)
    }

    @Test
    fun aFindWhoseNoticeFailedIsToldOnTheNextRun() = runBlocking {
        val id = dune()
        env.notifyThrows = true
        runCatching { checker.check() }
        assertNull(dao.get(id)!!.notifiedHash)
        assertEquals(1, dao.countUnannounced())
        env.notifyThrows = false
        env.sources = 0
        checker.check()
        assertEquals(1, env.notices.size)
        assertEquals("h1", dao.get(id)!!.notifiedHash)
        assertEquals(0, dao.countUnannounced())
    }

    @Test
    fun aRunStoppedWhileAddingTellsOnTheNextRunWithoutAddingAgain() = runBlocking {
        env.autoAdd = true
        env.addDelayMs = 60_000
        val id = dune()
        assertNull(withTimeoutOrNull(1_000) { checker.check() })
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
        assertTrue(env.notices.isEmpty())
        env.addDelayMs = 0
        checker.check()
        assertTrue(env.added.isEmpty())
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
        assertEquals("timeout", env.notices.single().error)
    }

    @Test
    fun autoAddSkipsARowAddedMeanwhile() = runBlocking {
        env.autoAdd = true
        val id = dune()
        // After the find, before the add: the user taps Add in the app.
        env.onAutoAdd = { if (dao.get(id)!!.state == WatchState.FOUND) dao.setAdded(id, "TORBOX") }
        checker.check()
        assertTrue(env.added.isEmpty())
    }

    @Test
    fun aSecondAddTapStillSaysAdded() = runBlocking {
        val id = dune()
        checker.check()
        checker.add(id)
        val again = checker.add(id) as WatchlistChecker.Added.Done
        assertEquals("TorBox", again.notice.addedTo)
        assertEquals(1, env.added.size)
    }

    @Test
    fun addGivesUpInTime() = runBlocking {
        val id = dune()
        checker.check()
        env.addDelayMs = 60_000
        val failed = checker.add(id, 200) as WatchlistChecker.Added.Failed
        assertEquals("timeout", failed.notice.error)
        assertEquals(WatchState.FOUND, dao.get(id)!!.state)
    }

    @Test
    fun theTargetIsTheActiveServiceElseAnotherThatTakesMagnets() {
        val both = setOf(ProviderId.REAL_DEBRID, ProviderId.TORBOX)
        assertEquals(ProviderId.TORBOX, pickTarget(ProviderId.TORBOX, both) { true })
        assertEquals(ProviderId.REAL_DEBRID, pickTarget(ProviderId.TORBOX, both) { it != ProviderId.TORBOX })
        assertNull(pickTarget(ProviderId.TORBOX, emptySet()) { true })
        assertNull(pickTarget(null, both) { false })
    }

    @Test
    fun oneJobStepFailingLeavesTheOthers() = runBlocking {
        val ran = mutableListOf<Int>()
        runSteps("a" to { error("x") }, "b" to { ran += 2; Unit }, "c" to { error("y") }, "d" to { ran += 4; Unit })
        assertEquals(listOf(2, 4), ran)
    }

    @Test
    fun whenNoSourceAnswersTheUsualWaitApplies() = runBlocking {
        val id = dune(1)
        env.results = emptyList()
        env.failures = listOf("down")
        val now = System.currentTimeMillis()
        checker.check(now)
        assertNull(dao.get(id)!!.lastError)
        assertEquals(now, dao.get(id)!!.lastCheckedAt)
        assertEquals(1, dao.due(now + 25 * 3_600_000L, 10).size)
    }

    @Test
    fun aTitleThatFailedBeforeWaitsTheUsualTimeWhenOffline() = runBlocking {
        val id = dune()
        dao.setChecked(id, 0, "failed")
        env.failingTitle = "Dune: Part Two"
        val now = System.currentTimeMillis()
        checker.check(now)
        assertNull(dao.get(id)!!.lastError)
        assertEquals(1, dao.due(now + 25 * 3_600_000L, 10).size)
    }

    @Test
    fun noErrorShowsWhileAnAutomaticAddRuns() = runBlocking {
        env.autoAdd = true
        env.addDelayMs = 60_000
        val id = dune()
        assertNull(withTimeoutOrNull(1_000) { checker.check() })
        assertEquals(ADD_UNCONFIRMED, dao.get(id)!!.lastError)
    }

    @Test
    fun aReleaseThatFailedForOneProfileIsNotAutoAddedForAnother() = runBlocking {
        env.autoAdd = true
        env.addError = "full"
        dune()
        checker.check()
        env.addError = null
        val other = dune(profileId = 2)
        checker.check()
        assertTrue(env.added.isEmpty())
        assertEquals(WatchState.FOUND, dao.get(other)!!.state)
        assertEquals("full", env.notices.last().error)
    }

    @Test
    fun aReleaseAddedUnderAnotherTitleIsNotAddedAgain() = runBlocking {
        env.autoAdd = true
        dune()
        checker.check()
        val other = dune(tmdbId = 2)
        checker.check()
        assertEquals(1, env.added.size)
        assertEquals(WatchState.ADDED, dao.get(other)!!.state)
    }

    @Test
    fun addActionAddsOnce() = runBlocking {
        val id = dune()
        checker.check()
        val done = checker.add(id) as WatchlistChecker.Added.Done
        assertEquals("TorBox", done.notice.addedTo)
        assertEquals(WatchState.ADDED, dao.get(id)!!.state)
        assertEquals("TORBOX", dao.get(id)!!.addedTo)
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
            mapOf("items" to listOf(mapOf("k" to "MOVIE", "id" to 1, "t" to "A", "ad" to "NOPE")))
        ) { 1L }.single()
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
