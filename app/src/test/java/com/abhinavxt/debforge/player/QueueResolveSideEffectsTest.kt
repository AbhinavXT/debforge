package com.abhinavxt.debforge.player

import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.player.youtube.SubtitleChoice
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.inject.Inject

/** A video playlist's lookups (ahead of time, or for a switch that may be called off) change nothing elsewhere. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class QueueResolveSideEffectsTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var playlist: VideoPlaylist
    @Inject lateinit var localPlayback: LocalPlayback
    @Inject lateinit var handoff: VideoHandoff
    @Inject lateinit var upNext: UpNext
    @Inject lateinit var downloads: DownloadDao

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val playing = UpNext.Queue(current = null, next = emptyList(), playlist = true)

    @Before fun setUp() = hilt.inject()

    @After fun tearDown() {
        // FileProvider remembers its roots for the whole process.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
    }

    private fun downloaded(id: String, name: String) = runBlocking {
        val file = File(android.os.Environment.getExternalStorageDirectory(), name).also { it.writeBytes(ByteArray(16)) }
        downloads.upsert(
            DownloadEntity(
                id = id, provider = ProviderId.TORBOX, filename = name, sourceRef = "s", downloadUrl = "", host = "",
                filesize = 16, chunksAllowed = 1, state = DownloadState.COMPLETED, finalFilePath = file.path, updatedAt = 1
            )
        )
    }

    @Test fun lookingUpADownloadForTheQueueLeavesTheQueuePlayingAlone() = runBlocking {
        downloaded("d1", "Show.S01E01.mkv")
        downloaded("d2", "Show.S01E02.mkv")
        upNext.set("ytstream:playing", playing)
        val r = playlist.resolve(LazySource.Local("d1"))
        assertNotNull(r)
        assertEquals(playing, upNext.take("ytstream:playing"))
        assertEquals(UpNext.Queue(), upNext.take("d1"))
    }

    @Test fun openingADownloadDirectlyStillSetsItsEpisodes() = runBlocking {
        downloaded("d1", "Show.S01E01.mkv")
        downloaded("d2", "Show.S01E02.mkv")
        assertNotNull(localPlayback.requestFor("d1"))
        assertEquals(listOf("d2"), upNext.take("d1").next.map { it.item.id })
    }

    @Test fun queueLookupLeavesTheCarriedSubtitle() {
        val choice = SubtitleChoice("en", "English")
        handoff.carrySubtitle("vid", choice)
        assertNull(handoff.carriedSubtitle("other", use = false)) // a queue lookup of another video: nothing for it…
        assertEquals(choice, handoff.carriedSubtitle("vid", use = false)) // …and it is still there
        assertEquals(choice, handoff.carriedSubtitle("vid", use = true)) // "Watch video" uses it up
        assertNull(handoff.carriedSubtitle("vid", use = true))
    }
}
