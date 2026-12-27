package com.abhinavxt.debforge.data.trakt

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DebForgeDatabase
import com.abhinavxt.debforge.data.prefs.TokenCipher
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.di.ConnectionsModule
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.player.TraktScrobbler
import com.squareup.moshi.Moshi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec

/** Which Trakt account each request goes to. The server is an interceptor behind the auth one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TraktProfilesTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var db: DebForgeDatabase
    private lateinit var store: TraktStore
    private lateinit var api: TraktApi
    private val sent = CopyOnWriteArrayList<Request>()
    private var refreshCode = 200

    private val server = Interceptor { chain ->
        val request = chain.request()
        sent += request
        val path = request.url.encodedPath
        val (code, body) = when {
            path == "/oauth/token" -> refreshCode to """{"access_token":"fresh","refresh_token":"r","expires_in":100000}"""
            path.startsWith("/search/") -> 200 to """[{"type":"show","show":{"title":"Show","ids":{"trakt":5}},"movie":{"title":"Dune","ids":{"trakt":6}}}]"""
            else -> 200 to "{}"
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    @Before
    fun open() = runBlocking {
        TokenCipher.testKey = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        db = Room.inMemoryDatabaseBuilder(context, DebForgeDatabase::class.java)
            .addCallback(DebForgeDatabase.ON_CREATE).allowMainThreadQueries().build()
        store = TraktStore(context, ActiveProfile(context, db.profileDao()))
        context.traktDataStore.edit { it.clear() }
        store.setCredentials("client")
        api = ConnectionsModule.provideTraktApi(OkHttpClient.Builder().addInterceptor(server).build(), Moshi.Builder().build(), store)
    }

    @After
    fun close() {
        db.close()
        TokenCipher.testKey = null
    }

    private suspend fun signIn(p: Long, expiresIn: Long = 100_000) = store.setToken(
        p, TraktToken(accessToken = "token$p", refreshToken = "refresh$p", expiresIn = expiresIn, createdAt = System.currentTimeMillis() / 1000)
    )

    private fun auth() = sent.last().header("Authorization")

    @Test
    fun tokensFollowTheTag() = runBlocking {
        signIn(1)
        signIn(2)
        for (p in listOf(1L, 2L)) {
            api.scrobble("start", TraktScrobble(progress = 1.0), TraktProfile(p))
            assertEquals("Bearer token$p", auth())
        }
        // Signed out profile: no token, never somebody else's.
        api.scrobble("start", TraktScrobble(progress = 1.0), TraktProfile(3))
        assertNull(auth())
        assertEquals("client", sent.last().header("trakt-api-key"))
    }

    @Test
    fun anUntaggedRequestGetsNoToken() {
        runBlocking { signIn(1) }
        val client = OkHttpClient.Builder().addInterceptor(TraktAuthInterceptor(store)).addInterceptor(server).build()
        client.newCall(Request.Builder().url("https://api.trakt.tv/users/settings").build()).execute().close()
        assertNull(auth())
        // One that brings its own stays as it is.
        client.newCall(
            Request.Builder().url("https://api.trakt.tv/users/settings").header("Authorization", "Bearer own")
                .tag(TraktProfile::class.java, TraktProfile(1)).build()
        ).execute().close()
        assertEquals("Bearer own", auth())
    }

    @Test
    fun aFailedRefreshSignsOutOnlyThatProfile() = runBlocking {
        signIn(1)
        signIn(2, expiresIn = 1)
        refreshCode = 401
        val dune = ReleaseNameParser.parse("Dune.2021.1080p.mkv")
        assertEquals(false, TraktRepository(api, store).markWatched(2, listOf(dune), true))
        assertNull(store.session(2))
        assertNotNull(store.session(1))
    }

    @Test
    fun aRefreshedTokenGoesToThatProfileOnly() = runBlocking {
        signIn(1)
        signIn(2, expiresIn = 1)
        val dune = ReleaseNameParser.parse("Dune.2021.1080p.mkv")
        TraktRepository(api, store).markWatched(2, listOf(dune), true)
        assertEquals("fresh", store.session(2)?.accessToken)
        assertEquals("token1", store.session(1)?.accessToken)
        assertEquals("Bearer fresh", auth())
    }

    @Test
    fun aSignInStillPollingWhenItsProfileIsDeletedStoresNothing() = runBlocking {
        lateinit var repo: TraktRepository
        val revoked = mutableListOf<String>()
        val approving = java.lang.reflect.Proxy.newProxyInstance(TraktApi::class.java.classLoader, arrayOf(TraktApi::class.java)) { _, m, args ->
            when (m.name) {
                "deviceToken" -> {
                    // The delete finishes while this request is out.
                    runBlocking { repo.signOutForRemoval(2) { true } }
                    retrofit2.Response.success(TraktToken(accessToken = "late", refreshToken = "r", expiresIn = 100_000, createdAt = 1))
                }
                "revoke" -> { revoked += (args!![0] as TraktRevokeRequest).token; retrofit2.Response.success(Unit) }
                else -> error(m.name)
            }
        } as TraktApi
        repo = TraktRepository(approving, store)
        val code = com.abhinavxt.debforge.data.provider.DeviceCode("u", "v", null, 5, Long.MAX_VALUE, "h")

        assertEquals(TraktRepository.Poll.GONE, repo.poll(2, code))
        assertNull(store.session(2))
        assertEquals(listOf("late"), revoked)
        assertEquals(TraktRepository.Poll.GONE, repo.poll(2, code))
    }

    private val code = com.abhinavxt.debforge.data.provider.DeviceCode("u", "v", null, 5, Long.MAX_VALUE, "h")

    private val noCalls = java.lang.reflect.Proxy.newProxyInstance(
        TraktApi::class.java.classLoader, arrayOf(TraktApi::class.java)
    ) { _, m, _ -> error(m.name) } as TraktApi

    private val lateToken = TraktToken(accessToken = "late", refreshToken = "r", expiresIn = 100_000, createdAt = 1)

    @Test
    fun closingTheSignInScreenDoesNotCutOffTheLateTokensRevoke() = runBlocking {
        lateinit var repo: TraktRepository
        val revoking = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val revoked = mutableListOf<String>()
        repo = TraktRepository(object : TraktApi by noCalls {
            override suspend fun deviceToken(body: TraktDeviceTokenRequest): retrofit2.Response<TraktToken> {
                repo.signOutForRemoval(2) { true }
                return retrofit2.Response.success(lateToken)
            }

            override suspend fun revoke(body: TraktRevokeRequest): retrofit2.Response<Unit> {
                revoking.complete(Unit)
                answer.await()
                revoked += body.token
                return retrofit2.Response.success(Unit)
            }
        }, store)

        val poll = launch { repo.poll(2, code) }
        revoking.await()
        poll.cancel()
        yield()
        answer.complete(Unit)
        poll.join()

        assertEquals(listOf("late"), revoked)
        assertNull(store.session(2))
    }

    @Test
    fun aProfileDeletedWhileItsNameIsFetchedIsNotWrittenBack() = runBlocking {
        lateinit var repo: TraktRepository
        repo = TraktRepository(object : TraktApi by noCalls {
            override suspend fun deviceToken(body: TraktDeviceTokenRequest) = retrofit2.Response.success(lateToken)

            override suspend fun userSettings(profile: TraktProfile): TraktUserSettings {
                repo.signOutForRemoval(2) { store.signOut(2); true }
                return TraktUserSettings(TraktUser(username = "u", name = null))
            }
        }, store)

        assertEquals(TraktRepository.Poll.GONE, repo.poll(2, code))
        assertNull(store.session(2))
        assertEquals(false, context.traktDataStore.data.first().asMap().keys.any { it.name.endsWith("@p2") })
    }

    private fun scrobbles() = sent.filter { it.url.encodedPath.startsWith("/scrobble/") }
        .map { it.url.pathSegments.last() to it.header("Authorization") }

    private fun awaitScrobbles(count: Int) {
        val end = System.currentTimeMillis() + 5_000
        while (scrobbles().size < count && System.currentTimeMillis() < end) Thread.sleep(20)
    }

    @Test
    fun theScrobblerSkipsRepeatsPerProfile() {
        runBlocking { signIn(1); signIn(2) }
        val scrobbler = TraktScrobbler(TraktRepository(api, store))
        val file = "Show.S01E02.1080p.mkv"
        scrobbler.playing(1, file, 1_000, 100_000)
        scrobbler.playing(1, file, 2_000, 100_000)
        scrobbler.paused(2, file, 2_000, 100_000) // nothing started for this profile
        scrobbler.playing(2, file, 1_000, 100_000)
        scrobbler.playing(1, file, 3_000, 100_000) // still a repeat, whatever another profile did
        scrobbler.paused(1, file, 3_000, 100_000)
        awaitScrobbles(3)
        Thread.sleep(200)
        assertEquals(
            listOf("start" to "Bearer token1", "start" to "Bearer token2", "pause" to "Bearer token1"),
            scrobbles()
        )
    }
}
