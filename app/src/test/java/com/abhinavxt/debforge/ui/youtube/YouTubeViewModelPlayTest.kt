package com.abhinavxt.debforge.ui.youtube

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.search.YouTubeSearchHistoryStore
import com.abhinavxt.debforge.data.subscriptions.SubscriptionRepository
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.VideoPlaylist
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import javax.inject.Inject

/** A playlist's Play that is still looking up its first video when the screen moves on. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class YouTubeViewModelPlayTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var resolver: YouTubeResolver
    @Inject lateinit var controller: DownloadController
    @Inject lateinit var enqueuer: YouTubeEnqueuer
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var history: YouTubeSearchHistoryStore
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var lists: AudioLists
    @Inject lateinit var subscriptions: SubscriptionRepository
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var videoPlaylist: VideoPlaylist
    @Inject lateinit var handoff: com.abhinavxt.debforge.player.VideoHandoff

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val collectors = CoroutineScope(Dispatchers.Unconfined)
    private val videoId = "vid00000001"
    private val url = YouTubeLinks.watchUrl(videoId)
    private val played = mutableListOf<StreamPlay>()
    private val models = androidx.lifecycle.ViewModelStore()

    @Before fun setUp() {
        hilt.inject()
        // Downloaded, so Play resolves it from the file, without the network.
        val file = File(android.os.Environment.getExternalStorageDirectory(), "v.mp4").also { it.writeBytes(ByteArray(16)) }
        runBlocking {
            dao.upsert(
                DownloadEntity(
                    id = "d1", provider = ProviderId.DIRECT, filename = "v.mp4", sourceRef = YouTubeLinks.sourceRef(videoId, 137, 140),
                    downloadUrl = "", host = "", filesize = 16, chunksAllowed = 1, state = DownloadState.COMPLETED,
                    finalFilePath = file.path, updatedAt = 1,
                )
            )
        }
    }

    @After fun tearDown() {
        collectors.cancel()
        models.clear() // nothing of this test stays running on the shared main looper
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        // FileProvider remembers its roots for the whole process.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun viewModelOnAPlaylist(): YouTubeViewModel {
        val vm = YouTubeViewModel(
            app, resolver, controller, enqueuer, settings, history, SavedStateHandle(), OkHttpClient(), audio, lists,
            subscriptions, dao, videoPlaylist, handoff,
        )
        models.put("vm", vm)
        collectors.launch { vm.playRequests.collect { played += it } }
        @Suppress("UNCHECKED_CAST")
        val ui = YouTubeViewModel::class.java.getDeclaredField("_ui").apply { isAccessible = true }.get(vm) as MutableStateFlow<YouTubeUi>
        val row = PlaylistVideo(1, YouTubeSearchResult(url, "T", "C", 10, null), false)
        ui.value = YouTubeUi.Playlist("L", listOf(row), setOf(url), DefaultQuality.P720, listId = "PL1")
        return vm
    }

    private fun settle(done: () -> Boolean = { false }) {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test fun playOpensTheVideoWhenNothingElseHappens() {
        viewModelOnAPlaylist().playPlaylist(false)
        settle { played.isNotEmpty() }
        assertEquals(1, played.size)
    }

    @Test fun aNewSubmitWhileThePlayIsLookingUpCallsItOff() {
        val vm = viewModelOnAPlaylist()
        vm.playPlaylist(false)
        vm.submit("https://example.com/not-youtube") // no lookup of its own
        settle()
        assertEquals(emptyList<StreamPlay>(), played)
    }

    private fun viewModelOnResults(quality: DefaultQuality): Pair<YouTubeViewModel, YouTubeSearchResult> {
        val vm = viewModelOnAPlaylist()
        runBlocking { settings.setYouTubeQuality(quality) }
        @Suppress("UNCHECKED_CAST")
        val ui = YouTubeViewModel::class.java.getDeclaredField("_ui").apply { isAccessible = true }.get(vm) as MutableStateFlow<YouTubeUi>
        ui.value = YouTubeUi.Empty
        return vm to YouTubeSearchResult(url, "T", "C", 10, null)
    }

    // A tapped downloaded video opens from the file: nothing is looked up, so it works offline.
    @Test fun aTappedDownloadedResultPlaysTheFile() {
        val (vm, result) = viewModelOnResults(DefaultQuality.P720)
        vm.pick(result)
        settle { played.isNotEmpty() }
        assertEquals("d1", played.single().request.item?.id)
        assertEquals(false, played.single().external)
    }

    @Test fun askEveryTimeDoesNotAskForADownloadedVideoAndTheExternalPlayerSettingHolds() {
        runBlocking { settings.setInternalPlayer(false) }
        val (vm, result) = viewModelOnResults(DefaultQuality.ASK)
        vm.pick(result)
        settle { played.isNotEmpty() }
        assertEquals(true, played.single().external)
        assertEquals(null, vm.ask.value)
        runBlocking { settings.setInternalPlayer(true) }
    }

    private fun localVideo() = runBlocking { handoff.localVideoRequest(videoId)?.item?.id }

    private fun row(id: String, videoItag: Int?, path: String) = DownloadEntity(
        id = id, provider = ProviderId.DIRECT, filename = File(path).name, sourceRef = YouTubeLinks.sourceRef(videoId, videoItag, 140),
        downloadUrl = "", host = "", filesize = 16, chunksAllowed = 1, state = DownloadState.COMPLETED,
        finalFilePath = path, updatedAt = 1,
    )

    @Test fun onlyADownloadWithVideoWhoseFileIsThereReplacesTheStream() {
        assertEquals("d1", localVideo())
        val file = File(runBlocking { dao.getById("d1") }!!.finalFilePath!!)
        file.delete()
        assertEquals(null, localVideo()) // file deleted
        runBlocking { dao.delete("d1") }
        assertEquals(null, localVideo()) // not downloaded
        file.writeBytes(ByteArray(16))
        runBlocking { dao.upsert(row("a1", null, file.path)) }
        assertEquals(null, localVideo()) // audio-only download
    }
}
