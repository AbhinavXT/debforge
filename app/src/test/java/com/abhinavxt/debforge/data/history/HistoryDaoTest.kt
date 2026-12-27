package com.abhinavxt.debforge.data.history

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryDaoTest {

    private lateinit var db: DebForgeDatabase
    private val dao get() = db.historyDao()

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    private fun entry(id: String, at: Long) = HistoryEntity(
        profileId = 1, itemId = id, kind = HistoryKind.VIDEO, origin = HistoryOrigin.CLOUD, provider = "TORBOX", sourceRef = "ref-$id",
        parentRef = null, showKey = null, title = "t-$id", subtitle = null, artworkUrl = null,
        positionMs = 10_000, durationMs = 100_000, playedAt = at
    )

    @Test
    fun replayMovesTheItemToTheTopInsteadOfDuplicating() = runBlocking {
        dao.record(entry("a", 1))
        dao.record(entry("b", 2))
        dao.record(entry("a", 3))
        assertEquals(listOf("a", "b"), dao.all(1).map { it.itemId })
    }

    @Test
    fun onlyTheCallThatStartsAPlayAddsToTheCount() = runBlocking {
        dao.record(entry("a", 1), countPlay = true)
        dao.record(entry("a", 2)); dao.record(entry("a", 3)) // position writes while playing
        dao.record(entry("a", 4), countPlay = true) // replay
        dao.record(entry("b", 5))
        dao.insertIfNewer(entry("a", 9))
        assertEquals(2, dao.get(1, "a")!!.playCount)
        assertEquals(0, dao.get(1, "b")!!.playCount)
    }

    @Test
    fun restoreKeepsTheHigherCount() = runBlocking {
        dao.record(entry("a", 1), countPlay = true); dao.record(entry("a", 2), countPlay = true)
        dao.mergeFromBackup(1, listOf(entry("a", 10), entry("c", 11).copy(playCount = 4)))
        assertEquals(2, dao.get(1, "a")!!.playCount)
        assertEquals(4, dao.get(1, "c")!!.playCount)
        dao.mergeFromBackup(1, listOf(entry("a", 0).copy(playCount = 7))) // older than local, higher count
        assertEquals(7, dao.get(1, "a")!!.playCount)
        assertEquals(10, dao.get(1, "a")!!.playedAt)
    }

    @Test
    fun the501stRowPrunesTheOldest() = runBlocking {
        for (i in 1..HISTORY_LIMIT) dao.record(entry("i$i", i.toLong()))
        assertEquals(HISTORY_LIMIT, dao.all(1).size)
        dao.record(entry("new", 10_000))
        val ids = dao.all(1).map { it.itemId }
        assertEquals(HISTORY_LIMIT, ids.size)
        assertEquals("new", ids.first())
        assertFalse("i1" in ids)
        assertTrue("i2" in ids)
    }

    @Test
    fun theSameItemIsSeparatePerProfile() = runBlocking {
        dao.record(entry("a", 1), countPlay = true)
        dao.record(entry("a", 2).copy(profileId = 2, title = "two"), countPlay = true)
        assertEquals("t-a", dao.get(1, "a")!!.title)
        assertEquals("two", dao.get(2, "a")!!.title)
        assertEquals(1, dao.get(2, "a")!!.playCount)
        dao.clear(2)
        assertEquals(listOf("a"), dao.all(1).map { it.itemId })
        assertTrue(dao.all(2).isEmpty())
    }

    @Test
    fun pruningOneProfileLeavesTheOthersAlone() = runBlocking {
        dao.record(entry("old", 1).copy(profileId = 2))
        for (i in 1..HISTORY_LIMIT + 1) dao.record(entry("i$i", 100L + i))
        assertEquals(HISTORY_LIMIT, dao.all(1).size)
        assertEquals(listOf("old"), dao.all(2).map { it.itemId })
    }

    @Test
    fun readsFollowTheActiveProfile() = runBlocking {
        val profile = MutableStateFlow(1L)
        val history = PlayHistory(dao, { MutableStateFlow(false) }, CoroutineScope(Dispatchers.IO), profile)
        dao.record(entry("a", 1))
        dao.record(entry("b", 2).copy(profileId = 2))
        assertEquals(listOf("a"), history.observe().first().map { it.itemId })
        profile.value = 2
        assertEquals(listOf("b"), history.observe().first().map { it.itemId })
        assertEquals(listOf("b"), history.all().map { it.itemId })
    }

    @Test
    fun removeAndClear() = runBlocking {
        dao.record(entry("a", 1))
        dao.record(entry("b", 2))
        dao.delete(1, "a")
        assertEquals(listOf("b"), dao.all(1).map { it.itemId })
        dao.clear(1)
        assertTrue(dao.all(1).isEmpty())
    }

    @Test
    fun insertIfNewerKeepsTheNewerRow() = runBlocking {
        dao.record(entry("a", 5))
        dao.insertIfNewer(entry("a", 3).copy(title = "old"))
        assertEquals("t-a", dao.get(1, "a")?.title)
        dao.insertIfNewer(entry("a", 9).copy(title = "newer"))
        assertEquals("newer", dao.get(1, "a")?.title)
    }

    @Test
    fun pausedHistoryWritesNothingAndResumingWritesAgain() = runBlocking {
        val paused = MutableStateFlow(true)
        val history = PlayHistory(dao, { paused }, CoroutineScope(Dispatchers.IO), MutableStateFlow(1L))
        history.record(entry("a", 1))
        // A write is fire-and-forget: give a would-be write time to land.
        Thread.sleep(300)
        assertTrue(dao.all(1).isEmpty())

        paused.value = false
        history.record(entry("b", 2))
        withTimeout(5_000) { while (dao.all(1).isEmpty()) kotlinx.coroutines.delay(20) }
        assertEquals(listOf("b"), dao.all(1).map { it.itemId })

        paused.value = true
        history.clear(1) // clearing still works while paused
        assertTrue(dao.all(1).isEmpty())
    }

    @Test
    fun shortPlaysAreNotRecordedUnlessTheyEnded() {
        assertFalse(shouldRecord(4_999, ended = false))
        assertTrue(shouldRecord(5_000, ended = false))
        assertTrue(shouldRecord(0, ended = true))
    }

    @Test
    fun originFollowsWhereItPlaysFrom() {
        assertEquals(HistoryOrigin.YOUTUBE, historyOriginFor(isYouTube = true, isLocalFile = false))
        assertEquals(HistoryOrigin.LOCAL, historyOriginFor(isYouTube = false, isLocalFile = true))
        assertEquals(HistoryOrigin.CLOUD, historyOriginFor(isYouTube = false, isLocalFile = false))
    }
}
