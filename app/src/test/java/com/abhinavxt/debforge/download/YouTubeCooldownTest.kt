package com.abhinavxt.debforge.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.ChunkDao
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.usage.UsageRecorder
import com.abhinavxt.debforge.data.youtube.YouTubeException
import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.StreamKind
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.download.conditions.DownloadConditions
import com.abhinavxt.debforge.download.conditions.RateLimiter
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

private const val MIN = 60_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YouTubeGateTest {
    private var time = 1_000L
    private val gate = YouTubeGate().apply { now = { time } }

    private fun blockAfterWaiting() { time += gate.waitMs(); gate.onBlocked() }

    @Test fun waitsGrowThenItIsExhausted() {
        listOf(2 * MIN, 5 * MIN, 15 * MIN, 15 * MIN).forEachIndexed { i, wait ->
            blockAfterWaiting()
            assertEquals(wait, gate.waitMs())
            assertTrue(gate.closed.value)
            assertEquals(i == 3, gate.exhausted)
        }
    }

    @Test fun refusalsOfRequestsAlreadyOutCountOnce() {
        repeat(8) { gate.onBlocked() }
        assertEquals(2 * MIN, gate.waitMs())
        assertFalse(gate.exhausted)
    }

    @Test fun oneSuccessResetsButNotWhileClosed() {
        gate.onBlocked()
        blockAfterWaiting()
        val before = gate.generation - 1
        gate.onSuccess(before) // from a file looked up before the last block
        assertEquals(5 * MIN, gate.waitMs())
        time += gate.waitMs()
        gate.onSuccess(before) // still downloading after the window: says nothing either
        gate.onBlocked()
        assertEquals(15 * MIN, gate.waitMs())
        time += gate.waitMs()
        gate.onSuccess(gate.generation)
        assertEquals(0L, gate.waitMs())
        assertFalse(gate.closed.value)
        gate.onBlocked()
        assertEquals(2 * MIN, gate.waitMs())
    }

    @Test fun aProbeIsAllowedOnlyAfterGivingUp() {
        gate.onBlocked()
        gate.allowProbe()
        assertEquals(2 * MIN, gate.waitMs())
        repeat(3) { blockAfterWaiting() }
        // However often the queue is started, not within the first wait of the last refusal.
        repeat(3) { gate.allowProbe() }
        assertEquals(2 * MIN, gate.waitMs())
        time += 2 * MIN
        gate.allowProbe()
        assertEquals(0L, gate.waitMs())
        gate.onBlocked()
        assertTrue(gate.exhausted)
        gate.allowProbe(byUser = true)
        assertEquals(0L, gate.waitMs())
    }
}

/** The real engine and runner against a YouTube that refuses, on a fake clock. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class YouTubeCooldownTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var runner: DownloadQueueRunner
    @Inject lateinit var controller: DownloadController
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var chunkDao: ChunkDao
    @Inject lateinit var source: YouTubeSource
    @Inject lateinit var gate: YouTubeGate
    @Inject lateinit var downloader: ChunkedDownloader
    @Inject lateinit var repository: com.abhinavxt.debforge.data.repository.DownloadsRepository
    @Inject lateinit var tracker: DownloadProgressTracker
    @Inject lateinit var conditions: DownloadConditions
    @Inject lateinit var rateLimiter: RateLimiter
    @Inject lateinit var usage: UsageRecorder
    @Inject lateinit var settings: com.abhinavxt.debforge.data.prefs.SettingsStore

    @Volatile private var time = 1_000L
    private val lookups = AtomicInteger()
    private val others = Collections.synchronizedList(mutableListOf<String>())
    private val causes = Collections.synchronizedList(mutableListOf<DownloadQueueRunner.StopCause>())
    private lateinit var session: DownloadQueueRunner.Session
    private lateinit var dir: File

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        // Online, or the engine waits for a network before it asks YouTube anything.
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        hilt.inject()
        DownloadFiles.init(app)
        dir = File(android.os.Environment.getExternalStorageDirectory(), "cool").apply { mkdirs() }
        gate.now = { time }
        source.resolve = { lookups.incrementAndGet(); throw YouTubeException.Blocked() }
        runner.maxFiles = 3
        runner.download = { e ->
            if (e.sourceRef.startsWith("yt:")) downloader.download(e)
            else {
                others += e.id
                dao.updateState(e.id, DownloadState.COMPLETED)
                DownloadOutcome.Success
            }
        }
    }

    @After fun tearDown() {
        if (::session.isInitialized) {
            runner.stop(session)
            await("wound down") { session.loop!!.isCompleted }
        }
        dir.deleteRecursively()
        // FileProvider remembers its roots for the whole process.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun row(id: String, ref: String = "yt:vid0000000$id:247:251", at: Long = 0) = DownloadEntity(
        id = id, provider = ProviderId.DIRECT, filename = "$id.webm", sourceRef = ref, downloadUrl = "",
        host = "YouTube", filesize = 10, chunksAllowed = 1, state = DownloadState.QUEUED, createdAt = at,
        finalFilePath = File(dir, "$id.webm").path, partFilePath = File(dir, "$id.webm.part").path,
    )

    private fun add(vararg rows: DownloadEntity) = runBlocking { rows.forEachIndexed { i, r -> dao.upsert(r.copy(createdAt = i.toLong())) } }
    private fun state(id: String) = runBlocking { dao.getById(id)?.state }
    private fun start() { session = runner.start { causes += it }!! }
    private fun await(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "Timed out waiting for $what; lookups=${lookups.get()} causes=$causes" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun waiting() = await("waiting") { runner.waitingOnYouTube.value && runner.active.value.isEmpty() }

    /** The window ends; the loop is poked as its timer would have. */
    private fun pass(minutes: Long) {
        val before = lookups.get()
        time += minutes * MIN
        runner.offerWork()
        await("another lookup") { lookups.get() > before }
    }

    @Test fun oneRequestPerWindowNothingFailsAndTheQueueGivesUp() {
        add(row("1"), row("2"), row("3"), row("4"), row("d", ref = "http://x/d"))
        start()
        await("the other file") { "d" in others }
        waiting()
        assertEquals(1, lookups.get())
        pass(2); waiting(); assertEquals(2, lookups.get())
        pass(5); waiting(); assertEquals(3, lookups.get())
        pass(15)
        await("gave up") { causes.isNotEmpty() }
        assertEquals(listOf(DownloadQueueRunner.StopCause.YOUTUBE_BLOCKED), causes)
        assertFalse(causes.single().recheck)
        assertEquals(4, lookups.get())
        listOf("1", "2", "3", "4").forEach { assertEquals(DownloadState.QUEUED, state(it)) }

        // Started again at once: no request.
        causes.clear()
        start()
        await("gave up without asking") { causes.isNotEmpty() }
        assertEquals(4, lookups.get())

        // Opening the app later: one probe, then it gives up again.
        time += 2 * MIN
        causes.clear()
        start()
        await("gave up again") { causes.isNotEmpty() }
        assertEquals(5, lookups.get())
        listOf("1", "2", "3", "4").forEach { assertEquals(DownloadState.QUEUED, state(it)) }
    }

    @Test fun aHostStopEndsTheWaitAtOnce() {
        add(row("1"))
        start()
        waiting()
        runner.stop(session)
        await("stopped") { causes.isNotEmpty() }
        assertEquals(listOf(DownloadQueueRunner.StopCause.HOST_STOPPED), causes)
        assertEquals(DownloadState.QUEUED, state("1"))
    }

    @Test fun pausingEverythingOrCancellingDuringTheWaitLetsTheQueueEnd() {
        add(row("1"), row("2"))
        start()
        waiting()
        runner.cancel("2")
        await("cancelled") { state("2") == null }
        runBlocking { controller.pauseAll() }
        await("ended") { causes.isNotEmpty() }
        assertEquals(listOf(DownloadQueueRunner.StopCause.QUEUE_EMPTY), causes)
        assertEquals(DownloadState.PAUSED, state("1"))
        assertFalse(runner.waitingOnYouTube.value)
    }

    @Test fun pausingTheLastRowDuringTheWaitEndsIt() {
        add(row("1"))
        start()
        waiting()
        runner.pause("1")
        await("ended") { causes.isNotEmpty() }
        assertEquals(DownloadState.PAUSED, state("1"))
    }

    @Test fun aUserResumeProbesAtOnce() {
        add(row("1"), row("2"))
        runBlocking { dao.updateState("2", DownloadState.PAUSED) }
        repeat(4) { time += gate.waitMs(); gate.onBlocked() }
        runBlocking { controller.resume("2") }
        start()
        await("gave up") { causes.isNotEmpty() }
        assertEquals(1, lookups.get())
    }

    @Test fun aFileLookedUpBeforeABlockDoesNotResetTheWaits() = runBlocking {
        source.resolve = { video }
        // Another file's lookup is refused while this one's piece is on the way, and the window ends.
        val client = client { isVideo ->
            if (isVideo) { gate.onBlocked(); time += 2 * MIN }
            if (isVideo) 206 else 500
        }
        org.robolectric.shadows.ShadowStatFs.registerStats(dir, 1000, 1000, 1000)
        val entity = row("1")
        dao.upsert(entity.copy(state = DownloadState.DOWNLOADING))

        hls(client).download(entity, entity.partFilePath!!, entity.finalFilePath!!)
        assertEquals(listOf(7L), chunkDao.getForDownload("1").map { it.bytesWritten })
        gate.onBlocked()
        assertEquals(5 * MIN, gate.waitMs())
    }

    @Test fun workOfferedAsItGivesUpBehindTheStorageLimitIsSeen() {
        add(row("1"), row("big", ref = "http://x/big").copy(filesize = 2_000_000_000))
        runBlocking { settings.setStorageLimitGb(1) }
        repeat(4) { time += gate.waitMs(); gate.onBlocked() }
        var offered = false
        runner.onStep = { at, _ ->
            if (at == DownloadQueueRunner.Step.DRAINED && !offered) {
                dao.updateState("big", DownloadState.PAUSED)
                dao.upsert(row("small", ref = "http://x/small", at = 10))
                offered = runner.offerWork()
            }
        }
        try {
            start()
            await("the new file") { "small" in others }
            assertTrue(offered)
        } finally {
            runBlocking { settings.setStorageLimitGb(0) }
        }
    }

    private val video = YouTubeVideo(
        "vid00000001", "A", "C", 10, null,
        listOf(
            YouTubeStream(247, "https://y.test/v", StreamKind.VIDEO, Container.WEBM, "vp9", height = 720, contentLength = 7),
            YouTubeStream(251, "https://y.test/a", StreamKind.AUDIO, Container.WEBM, "opus", contentLength = 3),
        ),
    )

    /** Answers each piece with [code] (asked whether it is the video's); a 206 carries that stream's bytes. */
    private fun client(code: (Boolean) -> Int) = OkHttpClient.Builder().addInterceptor { chain ->
        val status = code(chain.request().url.encodedPath == "/v")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("")
            .code(status).body(ByteArray(if (status != 206) 0 else if (chain.request().url.encodedPath == "/v") 7 else 3).toResponseBody(null)).build()
    }.build()

    private fun hls(client: OkHttpClient) =
        HlsDownloader(client, dao, chunkDao, tracker, conditions, rateLimiter, usage, source, gate)

    @Test fun a429OnAPieceKeepsWhatWasDownloadedAndClosesTheGate() = runBlocking {
        source.resolve = { video }
        val client = client { isVideo -> if (isVideo) 206 else 429 }
        // The shadow reports a full disk unless told otherwise.
        org.robolectric.shadows.ShadowStatFs.registerStats(dir, 1000, 1000, 1000)
        val entity = row("1")
        dao.upsert(entity.copy(state = DownloadState.DOWNLOADING))

        val engine = hls(client)
        assertEquals(DownloadOutcome.YouTubeBlocked, engine.download(entity, entity.partFilePath!!, entity.finalFilePath!!))
        assertEquals(listOf(7L), chunkDao.getForDownload("1").map { it.bytesWritten })
        assertEquals(7L, File(entity.partFilePath!!).length())
        assertEquals(2 * MIN, gate.waitMs())
    }

    /** The engine's tries against a 403 on every piece, or from the [ok]th lookup a working link. */
    private fun refusedRun(ok: Int): Pair<DownloadOutcome, List<Long>> = runBlocking {
        source.resolve = { lookups.incrementAndGet(); video }
        val waits = mutableListOf<Long>()
        org.robolectric.shadows.ShadowStatFs.registerStats(dir, 1000, 1000, 1000)
        val entity = row("1")
        dao.upsert(entity.copy(state = DownloadState.DOWNLOADING))
        val client = client { _ -> if (lookups.get() >= ok) 206 else 403 }
        val engine = ChunkedDownloader(client, dao, chunkDao, repository, tracker, conditions, rateLimiter, usage, hls(client), ApplicationProvider.getApplicationContext())
        engine.pause = { waits += it }
        engine.download(entity) to waits
    }

    @Test fun a403GetsMoreFreshLinksThanOtherFailuresAndThenGivesUp() {
        val (outcome, waits) = refusedRun(ok = Int.MAX_VALUE)
        assertEquals(DownloadOutcome.Failure("Server returned HTTP 403", refused = true), outcome)
        assertEquals(listOf(2_000L, 5_000L, 10_000L, 30_000L), waits)
        assertEquals(5, lookups.get())
        assertEquals("a 403 is no rate limit", 0L, gate.waitMs())
    }

    @Test fun a403OnceIsRetriedAndBothTracksArrive() {
        val (_, waits) = refusedRun(ok = 2)
        assertEquals(2_000L, waits.first())
        assertEquals(listOf(7L, 3L), runBlocking { chunkDao.getForDownload("1") }.map { it.bytesWritten })
    }
}
