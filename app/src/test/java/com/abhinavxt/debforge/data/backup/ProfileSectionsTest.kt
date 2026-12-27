package com.abhinavxt.debforge.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.history.HISTORY_LIMIT
import com.abhinavxt.debforge.data.history.HistoryEntity
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.DEFAULT_PROFILE_ID
import com.abhinavxt.debforge.data.profile.MAX_PROFILES
import com.abhinavxt.debforge.data.profile.ProfileCreation
import com.abhinavxt.debforge.data.profile.ProfileEntity
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.MediaKind
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileSectionsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val adapter = Moshi.Builder().build()
        .adapter<Map<String, Any?>>(Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java))
    private val open = mutableListOf<Device>()

    private inner class Device {
        val db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java)
            .addCallback(DebForgeDatabase.ON_CREATE).allowMainThreadQueries().build()
        val active = ActiveProfile(context, db.profileDao())
        val cleared = mutableListOf<Long>()
        val sections = ProfileSections(
            db.profileDao(), db.historyDao(), db.watchlistDao(), active,
            ProfileCreation(db.profileDao()) { cleared += it }
        )

        suspend fun add(name: String, position: Int = 1) = db.profileDao().insert(
            ProfileEntity(name = name, color = 3, locked = true, position = position, createdAt = 1, pinHash = "HASH", pinSalt = "SALT")
        )

        /** One history row and one watchlist title. */
        suspend fun fill(profile: Long, item: String, at: Long = 100) {
            db.historyDao().upsert(
                HistoryEntity(profile, item, "VIDEO", "CLOUD", null, "s", null, null, "t", null, null, at, 1000, at)
            )
            db.watchlistDao().insertIfAbsent(
                WatchlistEntity(profileId = profile, tmdbId = (item.hashCode() and 0xffff).toLong() + 1, kind = MediaKind.MOVIE, title = item,
                    originalTitle = null, year = null, releaseDate = null, posterPath = null, imdbId = null,
                    targetSeason = null, addedAt = 1)
            )
        }

        suspend fun history(profile: Long) = db.historyDao().all(profile).map { it.itemId }.sorted()
        suspend fun titles(profile: Long) = db.watchlistDao().all(profile).map { it.title }.sorted()
        suspend fun names() = db.profileDao().all().map { it.name }

        suspend fun backup() = adapter.toJson(sections.export(forFolder = false))
        suspend fun restore(json: String) = sections.merge(adapter.fromJson(json)!!, skipHistory = false, createMissing = true)
        suspend fun sync(json: String) = sections.merge(adapter.fromJson(json)!!, skipHistory = false, createMissing = false)
        suspend fun rename(profile: Long, name: String) =
            db.openHelper.writableDatabase.execSQL("UPDATE profiles SET name = ? WHERE id = ?", arrayOf<Any>(name, profile))
    }

    private fun device() = Device().also { open += it }

    @Before
    fun reset() {
        context.getSharedPreferences("debforge_profile", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun close() = open.forEach { it.db.close() }

    private suspend fun twoProfiles(): String {
        val from = device()
        val kid = from.add("Kid")
        from.fill(DEFAULT_PROFILE_ID, "mine")
        from.fill(kid, "theirs")
        return from.backup()
    }

    @Test
    fun twoProfilesStaySeparateAndAMissingOneIsCreated() = runBlocking {
        val json = twoProfiles()
        val to = device()
        assertEquals(ProfileSections.Merged(2, 2), to.restore(json))

        assertEquals(listOf("", "Kid"), to.names())
        val kid = to.db.profileDao().all()[1]
        assertEquals(3, kid.color)
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))
        assertEquals(listOf("mine"), to.titles(DEFAULT_PROFILE_ID))
        assertEquals(listOf("theirs"), to.history(kid.id))
        assertEquals(listOf("theirs"), to.titles(kid.id))
        assertEquals(listOf(kid.id), to.cleared)
    }

    @Test
    fun aRenamedDefaultRestoresIntoTheDefault() = runBlocking {
        val from = device()
        from.rename(DEFAULT_PROFILE_ID, "Alex")
        from.fill(DEFAULT_PROFILE_ID, "mine")
        val to = device()
        to.restore(from.backup())

        assertEquals(listOf(""), to.names())
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))
        assertEquals(listOf("mine"), to.titles(DEFAULT_PROFILE_ID))
    }

    @Test
    fun anUnrenamedDefaultSyncsIntoARenamedOne() = runBlocking {
        val from = device()
        from.fill(DEFAULT_PROFILE_ID, "mine")
        val to = device()
        to.rename(DEFAULT_PROFILE_ID, "Alex")
        assertEquals(ProfileSections.Merged(1, 1), to.sync(from.backup()))

        assertEquals(listOf("Alex"), to.names())
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))
    }

    @Test
    fun aNameNeverMatchesTheProfileTheFilesDefaultTook() = runBlocking {
        val from = device()
        val alex = from.add("Alex")
        from.fill(DEFAULT_PROFILE_ID, "mine")
        from.fill(alex, "theirs")
        val json = from.backup()
        val to = device()
        to.rename(DEFAULT_PROFILE_ID, "Alex")

        assertEquals(ProfileSections.Merged(1, 1), to.sync(json))
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))

        assertEquals(ProfileSections.Merged(1, 1), to.restore(json))
        assertEquals(listOf("Alex", "Alex"), to.names())
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))
        assertEquals(listOf("theirs"), to.history(to.db.profileDao().all()[1].id))
        assertEquals(ProfileSections.Merged(0, 0), to.restore(json))
        assertEquals(2, to.names().size)
    }

    @Test
    fun aFullDeviceGetsNoMoreProfilesAndCountsTheSkippedRows() = runBlocking {
        val json = twoProfiles()
        val to = device()
        repeat(MAX_PROFILES - 1) { to.add("P$it") }
        assertEquals(ProfileSections.Merged(1, 1, skippedRows = 2), to.restore(json))
        assertEquals(MAX_PROFILES, to.names().size)
        assertEquals(emptyList<Long>(), to.cleared)
    }

    @Test
    fun syncNeverCreatesAProfileAndSkipsItsRows() = runBlocking {
        val json = twoProfiles()
        val to = device()
        assertEquals(ProfileSections.Merged(1, 1), to.sync(json))
        assertEquals(listOf(""), to.names())
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))

        val kid = to.add("KID")
        assertEquals(ProfileSections.Merged(1, 1), to.sync(json))
        assertEquals(listOf("theirs"), to.history(kid))
        assertEquals(emptyList<Long>(), to.cleared)
    }

    @Test
    fun malformedProfilesAndUnknownReferencesAreSkipped() = runBlocking {
        fun row(item: String, pf: String) =
            """{"id":"$item","k":"VIDEO","o":"CLOUD","s":"s","t":"t","at":5,"pf":$pf}"""
        val profiles = """[null,"x",{"n":"NoId"},{"id":2},{"id":3,"n":"  "},
            {"id":4,"n":"Kid"},{"id":5,"n":"kid "},{"id":4,"n":"Again"}]"""
        val rows = listOf(row("noName", "2"), row("blank", "3"), row("a", "4"), row("b", "5"), row("unknown", "99"),
            row("text", "\"4\""), row("none", "null")).joinToString(",")
        val to = device()
        to.restore("""{"profiles":{"v":1,"items":$profiles},"history":{"v":1,"items":[],"others":[$rows]}}""")

        assertEquals(listOf("", "Kid"), to.names())
        assertEquals(listOf("a", "b"), to.history(to.db.profileDao().all()[1].id))
        assertEquals(emptyList<String>(), to.history(DEFAULT_PROFILE_ID))
    }

    @Test
    fun everyProfileKeepsItsFullHistory() = runBlocking {
        val from = device()
        val ids = listOf(DEFAULT_PROFILE_ID) + (1..4).map { from.add("P$it", it) }
        ids.forEach { id -> repeat(HISTORY_LIMIT) { from.fill(id, "i$it", at = it + 1L) } }
        val to = device()
        assertEquals(HISTORY_LIMIT * ids.size, to.restore(from.backup()).historyAdded)
    }

    @Test
    fun profilesAreMatchedByNameWhateverTheirNumbers() = runBlocking {
        val json = twoProfiles()
        val to = device()
        val other = to.add("Guest")
        val kid = to.add("kID", position = 2)
        to.active.set(other)
        to.restore(json)

        assertEquals(listOf("", "Guest", "kID"), to.names())
        assertEquals(listOf("mine"), to.history(DEFAULT_PROFILE_ID))
        assertEquals(emptyList<String>(), to.history(other))
        assertEquals(listOf("theirs"), to.history(kid))
        assertEquals(listOf("theirs"), to.titles(kid))
    }

    @Test
    fun aDeletedProfileNumberIsNotReused() = runBlocking {
        val json = twoProfiles()
        val to = device()
        val gone = to.add("Gone")
        to.db.profileDao().deleteProfileData(gone)
        to.restore(json)
        assertFalse(to.db.profileDao().all().any { it.id == gone })
    }

    @Test
    fun restoringAgainAddsNothing() = runBlocking {
        val json = twoProfiles()
        val to = device()
        to.restore(json)
        assertEquals(ProfileSections.Merged(0, 0), to.restore(json))
        assertEquals(listOf("", "Kid"), to.names())
        assertEquals(listOf("theirs"), to.history(to.db.profileDao().all()[1].id))
    }

    @Test
    fun aBackupFromBeforeProfilesGoesIntoTheActiveOne() = runBlocking {
        val old = """{"history":{"v":1,"items":[{"id":"a","k":"VIDEO","o":"CLOUD","s":"s","t":"t","at":5}]},
            "watchlist":{"v":1,"items":[{"k":"MOVIE","id":7,"t":"Dune","at":1}]}}"""
        val to = device()
        val kid = to.add("Kid")
        to.active.set(kid)
        assertEquals(ProfileSections.Merged(1, 1), to.restore(old))

        assertEquals(listOf("a"), to.history(kid))
        assertEquals(listOf("Dune"), to.titles(kid))
        assertEquals(emptyList<String>(), to.history(DEFAULT_PROFILE_ID))
        assertEquals(listOf("", "Kid"), to.names())
    }

    @Test
    fun theLockAndPinAreNeverWritten() = runBlocking {
        val json = twoProfiles()
        listOf("HASH", "SALT", "pin", "locked").forEach { assertFalse(it, json.contains(it)) }
        val to = device()
        to.restore(json)
        val kid = to.db.profileDao().all()[1]
        assertEquals(listOf(false, null, null), listOf(kid.locked, kid.pinHash, kid.pinSalt))
    }

    @Test
    fun aVersionWithoutProfilesOnlySeesTheDefaultOne() = runBlocking {
        val root = adapter.fromJson(twoProfiles())!!
        fun items(section: String) = (root[section] as Map<*, *>)["items"] as List<*>
        assertEquals(listOf("mine"), items("history").map { (it as Map<*, *>)["id"] })
        assertEquals(listOf("mine"), items("watchlist").map { (it as Map<*, *>)["t"] })
    }

    @Test
    fun rowsOfAnUnlistedProfileAreDropped() = runBlocking {
        val json = """{"profiles":{"v":1,"items":[]},
            "history":{"v":1,"items":[{"id":"a","k":"VIDEO","o":"CLOUD","s":"s","t":"t","at":5,"pf":9}]},
            "watchlist":{"v":1,"items":[{"k":"MOVIE","id":7,"t":"Dune","at":1}]}}"""
        assertEquals(ProfileSections.Merged(0, 0), device().restore(json))
    }

    @Test
    fun theNewestPlayWinsWhenTwoBackupProfilesShareAName() = runBlocking {
        val from = device()
        val one = from.add("Kid")
        val two = from.add("kid")
        from.fill(one, "a", at = 200)
        from.fill(two, "a", at = 100)
        val to = device()
        to.restore(from.backup())

        val kid = to.db.profileDao().all().single { it.id != DEFAULT_PROFILE_ID }
        assertEquals(200L, to.db.historyDao().get(kid.id, "a")?.playedAt)
    }
}
