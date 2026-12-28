package com.abhinavxt.debforge.ui.media

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.performTouchInput
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioListsState
import com.abhinavxt.debforge.data.playback.ListKind
import com.abhinavxt.debforge.data.playback.Playlist
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FileKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Videos section: chips, folders, video playlists and their reordering. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "w412dp-h915dp")
class MediaVideosScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun video(id: String) = DownloadEntity(
        id = id, provider = ProviderId.REAL_DEBRID, filename = "clip$id.mp4", sourceRef = "", downloadUrl = "", host = "",
        filesize = 1000, chunksAllowed = 1, state = DownloadState.COMPLETED, title = "Clip $id"
    )

    private val videos = listOf(video("1"), video("2"))
    private val trip = Playlist("v", "Trip", listOf("1", "2"), ListKind.VIDEO)
    private val base = MediaUiState(
        shown = mapOf(FileKind.Video to videos), totalCount = 2, videoTotal = 2, videoLists = listOf(trip),
        lists = AudioListsState(playlists = listOf(Playlist("a", "Songs", emptyList())))
    )
    private val opened = base.copy(videoList = "v", playlistRows = videos.map { PlaylistRow.Download(it) })

    private var state by mutableStateOf(base)
    private val calls = mutableListOf<String>()

    private fun rows(r: List<PlaylistRow>) = r.joinToString(",") { it.key.removePrefix("d:") }

    /** A TV remote: no touch. */
    private object Remote : InputModeManager {
        override val inputMode = InputMode.Keyboard
        @OptIn(ExperimentalComposeUiApi::class)
        override fun requestInputMode(inputMode: InputMode) = false
    }

    private fun show(initial: MediaUiState, dpad: Boolean = false) {
        state = initial
        val lists = AudioListActions(
            onPick = { calls += "audio $it" },
            onPickVideo = { calls += "video $it" },
            onCreate = { n, ids -> calls += "create $n $ids" },
            onRename = { id, n -> calls += "rename $id $n" },
            onDelete = { calls += "delete $it" },
            onAddTo = { id, ids -> calls += "add $id $ids" },
            onRemoveFrom = { id, item -> calls += "remove $id $item" },
            onMove = { id, r, from, to -> calls += "move $id ${rows(r)} $from $to" },
            onPlayVideo = { r, start, shuffle -> calls += "play ${rows(r)} $start $shuffle" },
            onPlayRows = { r, start -> calls += "audioplay ${rows(r)} $start" }
        )
        rule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides if (dpad) Remote else LocalInputModeManager.current) {
                MediaContent(
                    state, null, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> calls += "audioqueue" }, {}, {}, {}, {},
                    onOpenGroup = { calls += "group $it" }, lists = lists,
                    // Stands in for the real dialog, whose text field never goes idle under Robolectric.
                    nameDialog = { title, initial, onSave, onDismiss ->
                        TextButton(onClick = { onSave(initial + "Road"); onDismiss() }) { Text("$title: save") }
                    }
                )
            }
        }
    }

    private fun text(res: Int) = rule.activity.getString(res)
    private fun click(res: Int) = rule.onNodeWithText(text(res)).performClick()
    private fun menuOf(index: Int) = rule.onAllNodesWithContentDescription(text(R.string.media_more))[index].performClick()

    @Test fun videosHaveAllPlaylistsAndFoldersChipsOnly() {
        show(base)
        rule.onNodeWithText(text(R.string.media_browse_artists)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.media_browse_albums)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.media_import_playlist)).assertDoesNotExist()
        click(R.string.media_browse_folders)
        click(R.string.search_kind_all)
        rule.onNodeWithText(text(R.string.yt_type_playlists)).performClick()
        rule.onNodeWithText("Songs").assertDoesNotExist()
        rule.onNodeWithText("Trip").performClick()
        assertEquals(listOf("video folders", "video null", "video v"), calls)
    }

    @Test fun foldersShowTheirVideoCountAndAnOpenFolderPlays() {
        val group = AudioGroup("Holiday", "Holiday", null, null, 2, videos)
        show(base.copy(videoList = BROWSE_FOLDERS, groups = listOf(group)))
        rule.onNodeWithText(rule.activity.resources.getQuantityString(R.plurals.media_group_videos, 2, 2)).assertExists()
        rule.onNodeWithText("Holiday").performClick()
        state = base.copy(videoList = BROWSE_FOLDERS, openGroup = group)
        click(R.string.media_play_all)
        click(R.string.media_shuffle)
        assertEquals(listOf("group Holiday", "play 1,2 0 false", "play 1,2 -1 true"), calls)
    }

    @Test fun withNothingDownloadedAYouTubeOnlyVideoPlaylistIsStillReachable() {
        show(MediaUiState(videoLists = listOf(Playlist("v", "Trip", listOf("yt:v:dQw4w9WgXcQ"), ListKind.VIDEO))))
        rule.onNodeWithText(text(R.string.media_empty_title)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.yt_type_playlists)).performClick()
        rule.onNodeWithText("Trip").performClick()
        assertEquals(listOf("video v"), calls)
    }

    @Test fun aVideoIsAddedToANewPlaylistFromItsMenu() {
        show(base)
        menuOf(0)
        click(R.string.media_add_to_playlist_menu)
        rule.onNodeWithText("Songs").assertDoesNotExist()
        click(R.string.media_new_playlist)
        rule.onNodeWithText(text(R.string.media_new_playlist) + ": save").performClick()
        assertEquals(listOf("create Road [1]"), calls)
    }

    @Test fun aVideoIsAddedToAnExistingVideoPlaylist() {
        show(base)
        menuOf(1)
        click(R.string.media_add_to_playlist_menu)
        rule.onNodeWithText("Trip").performClick()
        assertEquals(listOf("add v [2]"), calls)
    }

    @Test fun anOpenPlaylistPlaysShufflesAndPlaysAsAudio() {
        show(opened)
        click(R.string.action_play)
        click(R.string.media_shuffle)
        click(R.string.media_play_as_audio)
        rule.onNodeWithText("Clip 2").performClick()
        assertEquals(listOf("play 1,2 0 false", "play 1,2 -1 true", "audioplay 1,2 0", "play 1,2 1 false"), calls)
    }

    @Test fun rowMenuMovesAndRemoves() {
        show(opened)
        menuOf(0)
        rule.onNodeWithText(text(R.string.queue_move_up)).assertDoesNotExist()
        click(R.string.queue_move_down)
        menuOf(1)
        rule.onNodeWithText(text(R.string.queue_move_down)).assertDoesNotExist()
        click(R.string.queue_move_up)
        menuOf(1)
        rule.onNodeWithText(rule.activity.getString(R.string.action_remove_from, "Trip")).performClick()
        assertEquals(listOf("move v 1,2 0 1", "move v 1,2 1 0", "remove v 2"), calls)
    }

    @Test fun draggingAHandleOntoTheNextRowMovesIt() {
        show(opened)
        rule.onAllNodesWithTag(DRAG_HANDLE_TAG, useUnmergedTree = true)[0].performTouchInput {
            down(center)
            repeat(6) { moveBy(Offset(0f, 16.dp.toPx())) }
            up()
        }
        rule.waitForIdle()
        assertEquals("move v 1,2 0 1", calls.first())
    }

    @Test fun thePlaylistIsRenamedAndDeletedFromItsOptions() {
        show(opened)
        rule.onNodeWithContentDescription(text(R.string.media_playlist_options)).performClick()
        click(R.string.media_playlist_rename)
        rule.onNodeWithText(text(R.string.media_playlist_rename) + ": save").performClick()
        rule.onNodeWithContentDescription(text(R.string.media_playlist_options)).performClick()
        click(R.string.media_playlist_delete)
        rule.onNodeWithText(rule.activity.getString(R.string.media_playlist_delete_body_video, "Trip")).assertExists()
        click(R.string.media_delete)
        assertEquals(listOf("rename v TripRoad", "delete v"), calls)
    }

    @Test fun theSortMenuMarksTheRememberedSort() {
        show(base.copy(sort = SortOrder.NAME_ASC))
        rule.onNodeWithContentDescription(text(R.string.media_sort)).performClick()
        rule.onNodeWithText(text(R.string.sort_name_az)).assertIsSelected()
    }

    @OptIn(ExperimentalTestApi::class)
    @Config(qualifiers = "w960dp-h540dp-television")
    @Test fun onATvThereIsNoDragHandleAndTheRemoteReachesTheRowMenuAndActions() {
        show(opened, dpad = true)
        rule.onAllNodesWithTag(DRAG_HANDLE_TAG, useUnmergedTree = true).assertCountEquals(0)
        for (res in listOf(R.string.action_play, R.string.media_shuffle, R.string.media_play_as_audio)) {
            rule.onNodeWithText(text(res)).performSemanticsAction(SemanticsActions.RequestFocus)
            rule.onNodeWithText(text(res)).assertIsFocused()
        }
        rule.onNodeWithText("Clip 1").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.onNodeWithText("Clip 1").assertIsFocused()
        rule.onNodeWithText("Clip 1").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onAllNodesWithContentDescription(text(R.string.media_more))[0].assertIsFocused()
    }
}
