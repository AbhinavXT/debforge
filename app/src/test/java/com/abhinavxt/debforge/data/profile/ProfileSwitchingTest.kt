package com.abhinavxt.debforge.data.profile

import android.app.Activity
import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.playback.AudioResume
import com.abhinavxt.debforge.data.playback.PlaybackEntity
import com.abhinavxt.debforge.data.playback.audioResumeStore
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.prefs.TokenCipher
import com.abhinavxt.debforge.data.prefs.settingsDataStore
import com.abhinavxt.debforge.data.trakt.TraktApi
import com.abhinavxt.debforge.data.trakt.TraktRepository
import com.abhinavxt.debforge.data.trakt.TraktStore
import com.abhinavxt.debforge.data.trakt.TraktToken
import com.abhinavxt.debforge.data.trakt.traktDataStore
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.ui.AppLockState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import javax.crypto.spec.SecretKeySpec

/** Creating, locking, switching and deleting profiles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileSwitchingTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: DebForgeDatabase
    private lateinit var active: ActiveProfile
    private lateinit var traktStore: TraktStore
    private lateinit var audio: AudioResume
    private lateinit var settings: SettingsStore
    private lateinit var lock: ProfileLock
    private lateinit var repo: ProfileRepository
    private lateinit var switcher: ProfileSwitcher
    private var now = 1_000_000L

    /** What happened, in order. */
    private val events = mutableListOf<String>()
    private var screenLock = false
    private var passes = true
    private var recently = false
    private var stopFails = false
    private var lockedAtRevoke: Boolean? = null
    private var whilePrompting: suspend () -> Unit = {}

    private val unlocker = object : ProfileUnlocker {
        override fun available(context: Context) = screenLock
        override fun takeRecentPass() = recently.also { recently = false }
        override suspend fun authenticate(activity: Activity): Boolean {
            events += "prompt"
            whilePrompting()
            return passes
        }
    }

    private val surroundings = object : SwitchSurroundings {
        override suspend fun stopPlayback() {
            events += "stop@${active.current}"
            if (stopFails) error("player broke")
        }

        override fun changedTo(profileId: Long) {
            events += "changed@${active.current}"
        }
    }

    private val activity: Activity by lazy { Robolectric.buildActivity(Activity::class.java).get() }

    @Before
    fun open() = runBlocking {
        TokenCipher.testKey = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        context.getSharedPreferences("debforge_profile", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("debforge_pin", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java)
            .addCallback(DebForgeDatabase.ON_CREATE).allowMainThreadQueries().build()
        active = ActiveProfile(context, db.profileDao())
        traktStore = TraktStore(context, active)
        audio = AudioResume(context)
        settings = SettingsStore(context, active)
        context.traktDataStore.edit { it.clear() }
        context.audioResumeStore.edit { it.clear() }
        context.settingsDataStore.edit { it.clear() }
        build()
    }

    /** As a fresh process would: same disk, new objects. */
    private fun build() {
        // Trakt is offline: every call throws, and signing out has to work anyway.
        val offline = Proxy.newProxyInstance(TraktApi::class.java.classLoader, arrayOf(TraktApi::class.java)) { _, m, _ ->
            events += "trakt.${m.name}"
            if (m.name == "revoke") lockedAtRevoke = repo.changes.isLocked
            throw java.io.IOException("offline")
        } as TraktApi
        lock = ProfileLock(context, db.profileDao()) { now }
        val keys = StoredProfileKeys(traktStore, audio, settings, lock)
        repo = ProfileRepository(
            context, db.profileDao(), ProfileCreation(db.profileDao(), keys), keys,
            TraktRepository(offline, traktStore), active, lock, unlocker
        )
        switcher = ProfileSwitcher(repo, db.profileDao(), active, lock, unlocker, surroundings)
    }

    @After
    fun close() {
        db.close()
        TokenCipher.testKey = null
    }

    private suspend fun fillKeys(p: Long) {
        traktStore.setCredentials("client")
        traktStore.setToken(p, TraktToken(accessToken = "a", refreshToken = "r", expiresIn = 100_000, createdAt = 1))
        traktStore.setUser(p, "u")
        audio.save(p, "x", 100, 1_000)
        settings.setHistoryPaused(p, true)
    }

    private suspend fun assertNoKeys(p: Long) {
        assertNull(traktStore.session(p))
        assertNull(audio.get(p, "x"))
        assertEquals(false, settings.historyPausedFlow(p).first())
    }

    @Test
    fun aNewProfileStartsWithoutLeftoverKeys() = runBlocking {
        fillKeys(2) // as a cloud restore without the database would leave them
        val id = repo.create(" Kid ", 3)!!
        assertEquals(2L, id)
        assertNoKeys(id)
        assertEquals(listOf("", "Kid"), repo.profiles.first().map { it.name })
    }

    @Test
    fun theDeviceHoldsAtMostFiftyProfiles() = runBlocking {
        repeat(MAX_PROFILES - 1) { assertNotNull(repo.create("p$it", 0)) }
        assertNull(repo.create("one too many", 0))
        assertEquals(MAX_PROFILES, db.profileDao().all().size)
    }

    @Test
    fun theDefaultAndTheActiveProfileCannotBeDeleted() = runBlocking {
        val kid = repo.create("kid", 1)!!
        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity))
        assertFalse(repo.delete(kid))
        assertFalse(repo.delete(DEFAULT_PROFILE_ID))
        assertFalse(repo.delete(99))
        assertEquals(2, db.profileDao().all().size)
    }

    @Test
    fun deletingSignsOutThenDropsKeysAndRows() = runBlocking {
        val kid = repo.create("kid", 1)!!
        fillKeys(kid)
        fillKeys(DEFAULT_PROFILE_ID)
        db.playbackDao().upsert(PlaybackEntity(kid, "a", ProviderId.TORBOX, "ref", "a.mkv", "A", null, 1, 100, false, 1))
        events.clear()

        assertTrue(repo.delete(kid))
        assertEquals(listOf("trakt.revoke"), events) // the token was still there to revoke
        assertEquals(false, lockedAtRevoke) // switching is not held up by the network
        assertNoKeys(kid)
        assertNull(db.profileDao().get(kid))
        assertNull(db.playbackDao().get(kid, "a"))
        assertEquals("a", traktStore.session(DEFAULT_PROFILE_ID)?.accessToken)
    }

    @Test
    fun aDeleteThatCannotDropTheKeysKeepsTheProfile() = runBlocking {
        val kid = repo.create("kid", 1)!!
        val failing = ProfileKeysCleaner { error("disk full") }
        val broken = ProfileRepository(
            context, db.profileDao(), ProfileCreation(db.profileDao(), failing), failing,
            TraktRepository(
                Proxy.newProxyInstance(TraktApi::class.java.classLoader, arrayOf(TraktApi::class.java)) { _, _, _ -> null } as TraktApi,
                traktStore
            ),
            active, lock, unlocker
        )
        assertFalse(broken.delete(kid))
        assertNotNull(db.profileDao().get(kid))
    }

    @Test
    fun playbackStopsBeforeTheIdChanges() = runBlocking {
        val kid = repo.create("kid", 1)!!
        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity))
        assertEquals(listOf("stop@1", "changed@$kid"), events)
        assertEquals(kid, active.current)
        events.clear()
        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity))
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun aMissingProfileOrAFailedStopLeavesTheIdAlone() = runBlocking {
        val kid = repo.create("kid", 1)!!
        assertEquals(SwitchResult.NotFound, switcher.switchTo(99, activity))
        stopFails = true
        assertEquals(SwitchResult.Failed, switcher.switchTo(kid, activity))
        assertEquals(DEFAULT_PROFILE_ID, active.current)
    }

    @Test
    fun aProfileSwitchedToDuringItsDeleteKeepsItsTraktSignIn() = runBlocking {
        val kid = repo.create("kid", 1)!!
        fillKeys(kid)
        events.clear()
        repo.changes.lock() // as a switch holds it
        val delete = async(start = CoroutineStart.UNDISPATCHED) { repo.delete(kid) }
        delay(200)
        active.set(kid) // the switch gets there first
        repo.changes.unlock()

        assertFalse(delete.await())
        assertEquals(emptyList<String>(), events) // nothing was revoked
        assertEquals("a", traktStore.session(kid)?.accessToken)
    }

    @Test
    fun aLockSetWhileASwitchWaitsIsAskedFor() = runBlocking {
        val kid = repo.create("kid", 1)!!
        repo.changes.lock()
        val switch = async(start = CoroutineStart.UNDISPATCHED) { switcher.switchTo(kid, activity) }
        delay(200) // past reading the profile as unlocked, waiting for the lock
        db.profileDao().setLock(kid, true, "h", "s")
        repo.changes.unlock()

        assertEquals(SwitchResult.PinRequired(0), switch.await())
        assertEquals(DEFAULT_PROFILE_ID, active.current)
        assertFalse(repo.isUnlockedThisSession(kid))
    }

    @Test
    fun aLockThatKeepsChangingWhileAskedForGivesUp() = runBlocking {
        screenLock = true
        val kid = repo.create("kid", 1)!!
        repo.setLock(kid)
        var changes = 0
        // Another PIN every time, as restores landing during each prompt would leave it.
        whilePrompting = { db.profileDao().setLock(kid, true, "h${changes++}", "s") }

        assertEquals(SwitchResult.Failed, switcher.switchTo(kid, activity))
        assertEquals(List(3) { "prompt" }, events)
        assertEquals(DEFAULT_PROFILE_ID, active.current)
    }

    @Test
    fun aDeleteFailingAfterTheSignInIsDroppedCanBeTriedAgain() = runBlocking {
        val kid = repo.create("kid", 1)!!
        fillKeys(kid)
        db.playbackDao().upsert(PlaybackEntity(kid, "a", ProviderId.TORBOX, "ref", "a.mkv", "A", null, 1, 100, false, 1))
        val sql = db.openHelper.writableDatabase
        // The last statement of deleteProfileData fails.
        sql.execSQL("CREATE TRIGGER keep BEFORE DELETE ON profiles BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        events.clear()

        assertFalse(repo.delete(kid))
        assertEquals(listOf("trakt.revoke"), events) // forgotten here, so revoked there too
        assertNull(traktStore.session(kid))
        assertNotNull(db.profileDao().get(kid))
        assertNotNull(db.playbackDao().get(kid, "a")) // the rows go all together or not at all

        sql.execSQL("DROP TRIGGER keep")
        assertTrue(repo.delete(kid))
        assertNull(db.profileDao().get(kid))
        assertNull(db.playbackDao().get(kid, "a"))
    }

    @Test
    fun aDismissedScreenLockPromptChangesNothing() = runBlocking {
        screenLock = true
        val kid = repo.create("kid", 1)!!
        assertTrue(repo.setLock(kid))
        assertFalse(repo.get(kid)!!.hasPin)
        passes = false
        assertEquals(SwitchResult.Cancelled, switcher.switchTo(kid, activity))
        assertEquals(DEFAULT_PROFILE_ID, active.current)
        assertEquals(listOf("prompt"), events)

        passes = true
        events.clear()
        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity))
        assertEquals(listOf("prompt", "stop@1", "changed@$kid"), events)
    }

    @Test
    fun aJustPassedAppLockIsNotAskedAgainButTheActiveProfileStillIsOtherwise() = runBlocking {
        screenLock = true
        val kid = repo.create("kid", 1)!!
        repo.setLock(kid)
        recently = true
        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity))
        assertFalse("prompt" in events)
        // A locked start: picking the profile that is already active still unlocks it.
        recently = false
        passes = false
        assertEquals(SwitchResult.Cancelled, switcher.switchTo(kid, activity))
    }

    @Test
    fun switchingToAPinProfileTakesThePin() = runBlocking {
        val kid = repo.create("kid", 1)!!
        assertTrue(repo.setLock(kid, "1234"))
        assertTrue(switcher.requiresPin(kid))
        assertEquals(SwitchResult.PinRequired(0), switcher.switchTo(kid, activity))
        assertEquals(SwitchResult.WrongPin(0), switcher.switchTo(kid, activity, "0000"))
        assertEquals(DEFAULT_PROFILE_ID, active.current)
        assertEquals(emptyList<String>(), events)
        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity, "1234"))
        assertEquals(kid, active.current)
    }

    @Test
    fun thePinIsStoredSaltedAndHashed() = runBlocking {
        val kid = repo.create("kid", 1)!!
        val other = repo.create("other", 1)!!
        repo.setLock(kid, "1234")
        repo.setLock(other, "1234")
        val a = db.profileDao().get(kid)!!
        val b = db.profileDao().get(other)!!
        assertNotEquals("1234", a.pinHash)
        assertNotEquals(a.pinSalt, b.pinSalt)
        assertNotEquals(a.pinHash, b.pinHash)
        assertEquals(PinResult.Correct, switcher.verifyPin(kid, "1234"))
        assertEquals(PinResult.Wrong(0), switcher.verifyPin(kid, "1235"))
    }

    @Test
    fun onlyFourDigitsMakeAPin() = runBlocking {
        val kid = repo.create("kid", 1)!!
        for (bad in listOf(null, "", "123", "12345", "12a4", "١٢٣٤")) assertFalse(repo.setLock(kid, bad))
        assertFalse(repo.get(kid)!!.locked)
    }

    @Test
    fun theDefaultProfileCannotHaveAPin() = runBlocking {
        assertFalse(repo.canLock(DEFAULT_PROFILE_ID))
        assertFalse(repo.setLock(DEFAULT_PROFILE_ID, "1234"))
        assertNull(db.profileDao().get(DEFAULT_PROFILE_ID)!!.pinHash)
        screenLock = true
        assertTrue(repo.setLock(DEFAULT_PROFILE_ID))
    }

    @Test
    fun aLockIsOnlyChangedFromInsideTheProfile() = runBlocking {
        val kid = repo.create("kid", 1)!!
        assertTrue(repo.setLock(kid, "1234"))
        assertFalse(repo.setLock(kid, "0000"))
        assertFalse(repo.removeLock(kid))
        switcher.switchTo(kid, activity, "1234")
        assertTrue(repo.setLock(kid, "0000"))
        assertEquals(PinResult.Correct, switcher.verifyPin(kid, "0000"))
        assertTrue(repo.removeLock(kid))
        assertFalse(repo.get(kid)!!.locked)
        assertNull(db.profileDao().get(kid)!!.pinHash)
    }

    @Test
    fun aLockWithNothingToAskForStaysShutExceptOnTheDefaultProfile() = runBlocking {
        screenLock = true
        val kid = repo.create("kid", 1)!!
        repo.setLock(kid)
        repo.setLock(DEFAULT_PROFILE_ID)
        screenLock = false // removed from the device
        build()

        assertFalse(switcher.requiresPin(kid))
        assertEquals(SwitchResult.LockUnavailable, switcher.switchTo(kid, activity))
        assertEquals(SwitchResult.LockUnavailable, switcher.switchTo(kid, activity, "1234"))
        assertEquals(DEFAULT_PROFILE_ID, active.current)
        assertFalse(repo.isUnlockedThisSession(kid))
        assertFalse(repo.removeLock(kid))
        assertFalse(repo.setLock(kid, "1234"))
        assertEquals(emptyList<String>(), events)

        assertEquals(SwitchResult.Switched, switcher.switchTo(DEFAULT_PROFILE_ID, activity))
        assertTrue(repo.isUnlockedThisSession(DEFAULT_PROFILE_ID))
        assertTrue(repo.delete(kid))
    }

    @Test
    fun aLockedLastActiveProfileIsNotUnlockedAfterARestart() = runBlocking {
        val kid = repo.create("kid", 1)!!
        assertTrue(repo.isUnlockedThisSession(kid))
        switcher.switchTo(kid, activity)
        assertTrue(repo.setLock(kid, "1234"))
        assertTrue(repo.isUnlockedThisSession(kid)) // locking your own profile does not throw you out

        build()
        assertEquals(kid, active.current)
        assertFalse(repo.isUnlockedThisSession(kid))
        assertFalse(repo.removeLock(kid))
        assertFalse(repo.setLock(kid, "0000"))

        assertEquals(SwitchResult.Switched, switcher.switchTo(kid, activity, "1234"))
        assertTrue(repo.isUnlockedThisSession(kid))
        assertTrue(repo.setLock(kid, "0000"))
    }

    @Test
    fun leavingALockedProfileShutsItAgain() = runBlocking {
        val kid = repo.create("kid", 1)!!
        repo.setLock(kid, "1234")
        assertFalse(repo.isUnlockedThisSession(kid)) // locked from outside
        switcher.switchTo(kid, activity, "1234")
        switcher.switchTo(DEFAULT_PROFILE_ID, activity)
        assertFalse(repo.isUnlockedThisSession(kid))
        assertFalse(repo.removeLock(kid))
    }

    @Test
    fun anAppLockPassCountsOnce() {
        fun set(name: String, value: Any) = AppLockState::class.java.getDeclaredField(name)
            .apply { isAccessible = true }.set(AppLockState, value)
        set("enabled", true)
        set("unlocked", true)
        AppLockState.passed()
        assertTrue(AppLockState.takeRecentPass(30_000))
        assertFalse(AppLockState.takeRecentPass(30_000))
        set("enabled", false)
    }

    @Test
    fun creationsAtTheSameTimeStopAtTheLimit() = runBlocking {
        repeat(MAX_PROFILES - 3) { repo.create("p$it", 0) }
        // As a restore does it, next to the settings screen: without the repository's lock.
        val creation = ProfileCreation(db.profileDao()) {}
        val made = (1..10).map { async(Dispatchers.Default) { creation.create("r$it", 0, 100) } }.awaitAll()
        assertEquals(2, made.filterNotNull().size)
        assertEquals(MAX_PROFILES, db.profileDao().all().size)
    }

    @Test
    fun wrongTriesMakeAGrowingWaitThatSurvivesARestart() = runBlocking {
        val kid = repo.create("kid", 1)!!
        repo.setLock(kid, "1234")
        repeat(4) { assertEquals(PinResult.Wrong(0), lock.verify(kid, "0000")) }
        assertEquals(PinResult.Wrong(30_000), lock.verify(kid, "0000"))

        build()
        assertEquals(PinResult.Wait(30_000), lock.verify(kid, "1234"))
        assertEquals(SwitchResult.PinRequired(30_000), switcher.switchTo(kid, activity))
        // A PIN given during the wait is not checked, so it is not called wrong.
        assertEquals(SwitchResult.PinRequired(30_000), switcher.switchTo(kid, activity, "1234"))
        assertEquals(DEFAULT_PROFILE_ID, active.current)

        now += 30_000
        assertEquals(PinResult.Wrong(60_000), lock.verify(kid, "0000"))
        now += 59_999
        assertEquals(PinResult.Wait(1), lock.verify(kid, "1234"))
        now += 1
        assertEquals(PinResult.Wrong(120_000), lock.verify(kid, "0000"))

        // A reboot starts the clock over: the whole wait is due again.
        now = 5
        assertEquals(PinResult.Wait(120_000), lock.verify(kid, "1234"))
        now += 120_000
        assertEquals(PinResult.Correct, lock.verify(kid, "1234"))
        assertEquals(PinResult.Wrong(0), lock.verify(kid, "0000"))
    }

    @Test
    fun theWaitStopsGrowingAtAnHour() = runBlocking {
        val kid = repo.create("kid", 1)!!
        repo.setLock(kid, "1234")
        var last = 0L
        repeat(20) {
            now += ProfileLock.MAX_WAIT_MS
            last = (lock.verify(kid, "0000") as PinResult.Wrong).waitMs
        }
        assertEquals(ProfileLock.MAX_WAIT_MS, last)
    }
}
