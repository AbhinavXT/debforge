package com.abhinavxt.debforge.ui.media

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.history.PlayHistory
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.playback.ListKind
import com.abhinavxt.debforge.data.playback.PlaybackPositions
import com.abhinavxt.debforge.data.playback.PlaylistEntry
import com.abhinavxt.debforge.data.playback.YouTubeMeta
import com.abhinavxt.debforge.data.playback.YouTubeMode
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FileKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.DownloadProgressTracker
import com.abhinavxt.debforge.download.LocalImporter
import com.abhinavxt.debforge.download.TagEditor
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.player.AudioPlayer
import com.abhinavxt.debforge.player.LazySource
import com.abhinavxt.debforge.player.LocalPlayback
import com.abhinavxt.debforge.player.UpNext
import com.abhinavxt.debforge.player.VideoHandoff
import com.abhinavxt.debforge.player.VideoPlaylist
import com.abhinavxt.debforge.player.car.CarLibrary
import com.abhinavxt.debforge.player.session.VideoSession
import com.abhinavxt.debforge.ui.browse.PlayRequest
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
import javax.inject.Inject

/** The Videos section of the Media view model: remembered sort, folders, video playlists. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class MediaViewModelTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    @Inject lateinit var dao: DownloadDao
    @Inject lateinit var progress: DownloadProgressTracker
    @Inject lateinit var controller: DownloadController
    @Inject lateinit var localPlayback: LocalPlayback
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var handoff: VideoHandoff
    @Inject lateinit var enqueuer: YouTubeEnqueuer
    @Inject lateinit var lists: AudioLists
    @Inject lateinit var tags: TagEditor
    @Inject lateinit var importer: LocalImporter
    @Inject lateinit var positions: PlaybackPositions
    @Inject lateinit var history: PlayHistory
    @Inject lateinit var session: VideoSession
    @Inject lateinit var videoPlaylist: VideoPlaylist
    @Inject lateinit var upNext: UpNext
    @Inject lateinit var carLibrary: CarLibrary

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val collectors = CoroutineScope(Dispatchers.Main)
    // On shared storage, where the FileProvider can hand files to the player from.
    private val dir by lazy { File(android.os.Environment.getExternalStorageDirectory(), "media-vm").apply { mkdirs() } }

    @Before fun setUp() {
        // FileProvider remembers its roots for the whole process, and every test here has its own storage: an
        // earlier class would leave it unable to hand any of this one's files to the player.
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        hilt.inject()
        onMain {
            settings.setMediaSortAudio(SortOrder.DATE_DESC)
            settings.setMediaSortVideo(SortOrder.DATE_DESC)
            lists.snapshot().playlists.forEach { lists.delete(it.id) }
        }
    }

    @After fun tearDown() {
        collectors.cancel()
        // A DataStore write left waiting for this looper would block every later test.
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300)); Thread.sleep(20) }
    }

    private fun <T> onMain(block: suspend () -> T): T {
        val job = CoroutineScope(Dispatchers.Main).async { block() }
        until { job.isCompleted }
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        return job.getCompleted()
    }

    private fun until(done: () -> Boolean) {
        repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); if (done()) return; Thread.sleep(10) }
        throw AssertionError("timed out")
    }

    private fun model(): MediaViewModel {
        val vm = MediaViewModel(
            dao, progress, controller, localPlayback, audio, settings, app, handoff, enqueuer, lists, tags, importer,
            positions, history, session, videoPlaylist
        )
        collectors.launch { vm.state.collect {} }
        until { vm.state.value.loaded }
        return vm
    }

    private fun MediaViewModel.await(cond: (MediaUiState) -> Boolean): MediaUiState {
        until { cond(state.value) }
        return state.value
    }

    private fun file(path: String) = File(dir, path).apply { parentFile!!.mkdirs(); writeText("x") }

    private fun add(id: String, name: String, updatedAt: Long, folder: String = "", sourceRef: String = "") = onMain {
        dao.upsert(DownloadEntity(
            id = id, provider = ProviderId.REAL_DEBRID, filename = name, sourceRef = sourceRef, downloadUrl = "", host = "",
            filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED, updatedAt = updatedAt,
            finalFilePath = file(if (folder.isEmpty()) name else "$folder/$name").path
        ))
    }

    private fun playlist(id: String) = onMain { lists.snapshot().playlists.first { it.id == id } }
    private fun MediaViewModel.videoIds() = state.value.shown[FileKind.Video].orEmpty().map { it.id }

    @Test fun sortIsRememberedForEachSection() {
        add("a", "a.mp4", 1); add("b", "b.mp4", 2); add("x", "x.mp3", 1); add("y", "y.mp3", 2)
        val vm = model()
        vm.setSort(SortOrder.NAME_ASC)
        vm.await { it.sort == SortOrder.NAME_ASC }
        assertEquals(listOf("a", "b"), vm.videoIds())
        vm.setKind(FileKind.Audio)
        assertEquals(SortOrder.DATE_DESC, vm.await { it.kind == FileKind.Audio }.sort)
        vm.setSort(SortOrder.DATE_ASC)
        vm.await { it.sort == SortOrder.DATE_ASC }

        val again = model()
        assertEquals(SortOrder.NAME_ASC, again.state.value.sort)
        again.setKind(FileKind.Audio)
        assertEquals(SortOrder.DATE_ASC, again.await { it.kind == FileKind.Audio }.sort)
        assertEquals(listOf("x", "y"), again.state.value.current.map { it.id })
    }

    @Test fun videosGroupByFolder() {
        add("a", "a.mp4", 1, "Shows"); add("b", "b.mp4", 2, "Shows"); add("c", "c.mp4", 3, "Films"); add("m", "m.mp3", 1, "Shows")
        val vm = model()
        vm.selectVideoList(BROWSE_FOLDERS)
        val groups = vm.await { it.groups != null }.groups!!
        assertEquals(listOf("Films" to 1, "Shows" to 2), groups.map { it.name to it.trackCount })
        assertEquals(3, vm.state.value.count(FileKind.Video))

        vm.openGroup(groups[1].key)
        val open = vm.await { it.openGroup != null }
        assertEquals(listOf("b", "a"), open.current.map { it.id })
        assertNull(open.groups)

        vm.setKind(FileKind.Audio)
        val audioState = vm.await { it.kind == FileKind.Audio }
        assertNull(audioState.openGroup)
        assertNull(audioState.groups)
        vm.setKind(FileKind.Video)
        assertEquals(2, vm.await { it.kind == FileKind.Video }.groups!!.size)
    }

    @Test fun videoPlaylistRowsPreferDownloadsAndHideMissingOrNonVideoEntries() {
        add("a", "a.mp4", 1); add("song", "s.mp3", 1)
        add("dl", "v.mp4", 2, sourceRef = YouTubeLinks.sourceRef("AAAAAAAAAAA", 137, 140))
        add("snd", "v.m4a", 2, sourceRef = YouTubeLinks.sourceRef("BBBBBBBBBBB", null, 140))
        val id = onMain {
            lists.create("Mix", ListKind.VIDEO).also {
                lists.add(it, listOf("gone", "a", "song", "yt:v:AAAAAAAAAAA", "yt:v:BBBBBBBBBBB"))
            }
        }
        val vm = model()
        vm.selectVideoList(id)
        val rows = vm.await { it.playlistRows != null }.playlistRows!!
        assertEquals(listOf("a", "yt:v:AAAAAAAAAAA", "yt:v:BBBBBBBBBBB"), rows.map { it.token })
        assertEquals("dl", (rows[1] as PlaylistRow.YouTube).download?.id)
        // An audio-only download is not a downloaded video.
        assertNull((rows[2] as PlaylistRow.YouTube).download)
        assertEquals(listOf("a"), vm.videoIds())
    }

    @Test fun audioViewLeavesOutVideoLists() {
        add("x", "x.mp3", 1)
        val (audioList, videoList) = onMain { lists.create("A") to lists.create("V", ListKind.VIDEO) }
        val vm = model()
        vm.setKind(FileKind.Audio)
        val s = vm.await { it.kind == FileKind.Audio && it.lists.playlists.isNotEmpty() }
        assertEquals(listOf(audioList), s.lists.playlists.map { it.id })
        assertEquals(listOf(audioList), s.playlists.map { it.id })
        assertEquals(listOf(videoList), s.videoLists.map { it.id })
        vm.selectAudioList(videoList)
        val picked = vm.await { it.audioList == videoList }
        assertNull(picked.playlistRows)
        assertEquals(listOf("x"), picked.current.map { it.id })
    }

    @Test fun playlistsTakeTheSectionsKindAndVideoListsOnlyVideos() {
        add("a", "a.mp4", 1); add("b", "b.mp4", 2); add("s", "s.mp3", 1)
        val vm = model()
        vm.createPlaylist("V", listOf("a", "s"))
        until { onMain { lists.snapshot().playlists.firstOrNull()?.trackIds == listOf("a") } }
        val id = onMain { lists.snapshot().playlists.single() }.also { assertEquals(ListKind.VIDEO, it.kind) }.id
        vm.addToPlaylist(id, listOf("s", "b", "yt:a:AAAAAAAAAAA"))
        until { playlist(id).trackIds.size == 3 }
        assertEquals(listOf("a", "b", "yt:v:AAAAAAAAAAA"), playlist(id).trackIds)
        vm.removeFromPlaylist(id, "a")
        until { playlist(id).trackIds.size == 2 }

        vm.selectVideoList(id)
        vm.await { it.videoList == id }
        vm.deletePlaylist(id)
        vm.await { it.videoList == null && it.videoLists.isEmpty() }
    }

    @Test fun movingSkipsOverEntriesThatAreNotShown() {
        add("a", "a.mp4", 1); add("b", "b.mp4", 2); add("c", "c.mp4", 3)
        val id = onMain { lists.create("V", ListKind.VIDEO).also { lists.add(it, listOf("a", "gone", "b", "c")) } }
        val vm = model()
        vm.selectVideoList(id)
        val rows = vm.await { it.playlistRows != null }.playlistRows!!
        assertEquals(listOf("a", "b", "c"), rows.map { it.token })
        vm.moveInPlaylist(id, rows, 0, 1)
        until { playlist(id).trackIds == listOf("gone", "b", "a", "c") }
        val moved = vm.await { it.playlistRows?.firstOrNull()?.token == "b" }.playlistRows!!
        vm.moveInPlaylist(id, moved, 2, 1)
        until { playlist(id).trackIds == listOf("gone", "b", "c", "a") }
    }

    /** Runs the real [VideoPlaylist]: what it was started with shows in the queue it sets and the request opened. */
    @Test fun playingAVideoListQueuesItFromTheTappedRowInOrderOrShuffled() {
        add("a", "a.mp4", 1); add("b", "b.mp4", 2); add("c", "c.mp4", 3)
        val id = onMain {
            lists.create("V", ListKind.VIDEO).also {
                lists.add(it, listOf("a", "b", "c"))
                lists.addYouTube(it, "AAAAAAAAAAA", YouTubeMode.VIDEO, YouTubeMeta("Clip", "Ch", 60))
            }
        }
        val vm = model()
        vm.selectVideoList(id)
        val rows = vm.await { it.playlistRows != null }.playlistRows!!
        fun play(start: Int, shuffle: Boolean): Pair<PlayRequest, UpNext.Queue> {
            vm.playVideoPlaylist(rows, start, shuffle)
            val request = onMain { vm.playRequests.first() }
            return request to upNext.take(request.item!!.id)
        }

        val (request, queue) = play(start = 1, shuffle = false)
        assertEquals("b", request.item!!.id)
        assertTrue(queue.playlist)
        assertEquals(listOf("c", "ytstream:AAAAAAAAAAA"), queue.next.map { it.item.id })
        assertEquals(listOf("a"), queue.previous.map { it.item.id })
        assertEquals("Clip", queue.next[1].title)
        assertEquals("AAAAAAAAAAA", (queue.next[1].lazy as LazySource.YouTube).videoId)

        val (first, shuffled) = play(start = 2, shuffle = true)
        assertEquals("c", first.item!!.id)
        assertEquals(setOf("a", "b", "ytstream:AAAAAAAAAAA"), shuffled.next.map { it.item.id }.toSet())
        assertTrue(shuffled.previous.isEmpty())
    }

    @Test fun withAnExternalPlayerOnlyThePickedVideoIsOpenedAndNothingIsQueued() {
        add("a", "a.mp4", 1); add("b", "b.mp4", 2); add("c", "c.mp4", 3)
        val id = onMain { lists.create("V", ListKind.VIDEO).also { lists.add(it, listOf("a", "b", "c")) } }
        onMain { settings.setInternalPlayer(false) }
        val vm = model()
        vm.selectVideoList(id)
        val rows = vm.await { it.playlistRows != null }.playlistRows!!
        fun play(start: Int, shuffle: Boolean): PlayRequest {
            vm.playVideoPlaylist(rows, start, shuffle)
            return onMain { vm.playRequests.first() }
        }

        for ((start, expected) in listOf(1 to "b", 0 to "a")) {
            val request = play(start, shuffle = false)
            assertEquals(expected, request.item!!.id)
            val queue = upNext.take(expected)
            assertTrue(queue.next.isEmpty() && queue.previous.isEmpty())
        }
        assertTrue(play(-1, shuffle = true).item!!.id in setOf("a", "b", "c"))
        onMain { settings.setInternalPlayer(true) }
    }

    @Test fun queueSourcesCarryTitlesAndDurations() {
        val row = PlaylistRow.YouTube(
            PlaylistEntry.YouTube("AAAAAAAAAAA", YouTubeMode.VIDEO), "Clip", "Ch", "", null, null
        )
        assertEquals(
            listOf(com.abhinavxt.debforge.player.QueueSource.YouTube("AAAAAAAAAAA", "Clip", "Ch", 60)),
            queueSources(listOf(row), mapOf("AAAAAAAAAAA" to YouTubeMeta("Clip", "Ch", 60)))
        )
        assertNull(moveIndices(listOf("a", "b"), "a", "a"))
        assertNull(moveIndices(listOf("a"), "a", "z"))
    }

    @Test fun theCarListsAudioPlaylistsOnly() {
        val (audioList, videoList) = onMain { lists.create("A") to lists.create("V", ListKind.VIDEO) }
        val ids = onMain { carLibrary.children("playlists")!!.map { it.mediaId } }
        assertTrue("playlist:$audioList" in ids)
        assertTrue("playlist:$videoList" !in ids)
        assertNull(onMain { carLibrary.children("playlist:$videoList") })
    }

    private fun addNumbered(id: String, trackNo: Int, updatedAt: Long) = onMain {
        dao.upsert(DownloadEntity(
            id = id, provider = ProviderId.REAL_DEBRID, filename = "$id.mp4", sourceRef = "", downloadUrl = "", host = "",
            filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED, updatedAt = updatedAt, album = "Course",
            trackNo = trackNo, finalFilePath = file("Course/$id.mp4").path
        ))
    }

    @Test fun aTapInAPlaylistFolderQueuesItInOrderAndAPickedSortEndsWithTheFolder() {
        addNumbered("p1", 1, 3); addNumbered("p2", 2, 1); addNumbered("p3", 3, 2)
        val vm = model()
        vm.selectVideoList(BROWSE_FOLDERS)
        val key = vm.await { s -> s.groups?.any { it.name == "Course" } == true }.groups!!.first { it.name == "Course" }.key
        fun ids() = vm.state.value.current.map { it.id }
        vm.openGroup(key)
        vm.await { it.inPlaylistOrder }
        assertEquals(listOf("p1", "p2", "p3"), ids())

        vm.play(vm.state.value.current[1])
        val request = onMain { vm.playRequests.first() }
        val queue = upNext.take(request.item!!.id)
        assertEquals("p2", request.item!!.id)
        assertEquals(listOf("p3"), queue.next.map { it.item.id })
        assertEquals(listOf("p1"), queue.previous.map { it.item.id })
        assertTrue(queue.playlist && queue.followsAutoplay)

        vm.setSort(SortOrder.DATE_DESC)
        vm.await { !it.inPlaylistOrder }
        assertEquals(listOf("p1", "p3", "p2"), ids())
        vm.closeGroup()
        vm.await { it.openGroup == null }
        vm.openGroup(key)
        vm.await { it.inPlaylistOrder }
        assertEquals(listOf("p1", "p2", "p3"), ids())
    }
}
