package com.abhinavxt.debforge.data.watchlist

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.domain.MediaKind
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WatchlistTest {

    private lateinit var db: DebForgeDatabase
    private val dao get() = db.watchlistDao()

    @Before
    fun open() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    private val now = Instant.parse("2026-06-30T12:00:00Z").toEpochMilli()
    private val hour = 3_600_000L

    private fun row(tmdbId: Long, releaseDate: String? = "2020-01-01", checkedAgo: Long? = null, profileId: Long = 1) =
        WatchlistEntity(
            profileId = profileId, tmdbId = tmdbId, kind = MediaKind.MOVIE, title = "t$tmdbId", originalTitle = null,
            year = null, releaseDate = releaseDate, posterPath = null, imdbId = null, targetSeason = null,
            addedAt = tmdbId, lastCheckedAt = checkedAgo?.let { now - it } ?: 0
        )

    @Test
    fun dueTakesTheLongestUncheckedReleasedRowsUpToTheLimit() = runBlocking {
        listOf(
            row(1, checkedAgo = 25 * hour),                            // old release, a day passed
            row(2, checkedAgo = 23 * hour),                            // old release, too soon
            row(3, releaseDate = "2026-06-01", checkedAgo = 7 * hour), // recent release, 6 h passed
            row(4, releaseDate = "2026-06-01", checkedAgo = 5 * hour),
            row(5, releaseDate = "2026-07-01"),                        // not out yet
            row(6, releaseDate = null),                                // never checked, date unknown
            row(7, releaseDate = "2026-06-30", profileId = 2)          // out today, never checked
        ).forEach { dao.upsert(it) }
        val added = dao.upsert(row(8))
        dao.setAdded(added, "TORBOX")

        assertEquals(listOf(6L, 7L, 1L, 3L), dao.due(now, 10).map { it.tmdbId })
        assertEquals(listOf(6L, 7L), dao.due(now, 2).map { it.tmdbId })
        assertEquals(7, dao.countWanted())
    }

    @Test
    fun aTitleIsListedOncePerProfileAndFoundAndAddedStick() = runBlocking {
        val id = dao.insertIfAbsent(row(1))
        assertEquals(-1L, dao.insertIfAbsent(row(1)))
        dao.insertIfAbsent(row(1, profileId = 2))
        assertEquals(1, dao.observe(1).first().size)

        dao.setFound(id, "Name", "hash", "magnet:?x", 5L, true, now)
        dao.setNotified(id, "hash")
        dao.setAdded(id, "TORBOX")
        val r = dao.find(1, MediaKind.MOVIE, 1)!!
        assertEquals(
            listOf(WatchState.ADDED, "Name", true, now, "hash", "TORBOX"),
            listOf(r.state, r.foundTitle, r.foundCached, r.lastCheckedAt, r.notifiedHash, r.addedTo)
        )
        dao.delete(id)
        assertEquals(false, dao.observeExists(1, MediaKind.MOVIE, 1).first())
        assertEquals(true, dao.observeExists(2, MediaKind.MOVIE, 1).first())
    }

    @Test
    fun backupRoundTripKeepsTheListButNotWhatWasFound() {
        val adapter = Moshi.Builder().build().adapter<Map<String, Any?>>(
            Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        )
        val show = WatchlistEntity(
            profileId = 1, tmdbId = 2, kind = MediaKind.SHOW, title = "Show", originalTitle = "Serie", year = 2022,
            releaseDate = "2022-06-23", posterPath = "/p.jpg", imdbId = "tt123", targetSeason = 1, addedAt = 20
        )
        val found = row(1).copy(
            state = WatchState.FOUND, foundTitle = "x", foundMagnet = "magnet:?x", notifiedHash = "h", lastCheckedAt = 9
        )
        val added = row(3).copy(addedAt = 1, state = WatchState.ADDED, addedTo = "TORBOX")
        val section = WatchlistBackup.toJson(listOf(show, found.copy(addedAt = 10), added))
        val restored = WatchlistBackup.fromJson(adapter.fromJson(adapter.toJson(mapOf("x" to section)))!!["x"]) { 1L }
        assertEquals(listOf(show, row(1).copy(addedAt = 10), added), restored)
    }

    @Test
    fun backupGarbageIsSkipped() {
        assertEquals(emptyList<WatchlistEntity>(), WatchlistBackup.fromJson("nope") { 1L })
        val items = listOf(5, mapOf("k" to "OTHER", "id" to 1.0, "t" to "a"), mapOf("k" to "MOVIE", "id" to 0.0, "t" to "a"))
        assertEquals(emptyList<WatchlistEntity>(), WatchlistBackup.fromJson(mapOf("items" to items)) { 1L })
    }
}
