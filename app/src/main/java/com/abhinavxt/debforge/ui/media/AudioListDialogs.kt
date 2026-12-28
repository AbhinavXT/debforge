package com.abhinavxt.debforge.ui.media

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.ListKind
import com.abhinavxt.debforge.data.playback.Playlist

/** Everything the Audio and Videos list UI can ask the ViewModel to do. Defaults are no-ops (previews). */
class AudioListActions(
    val onPick: (String?) -> Unit = {},
    val onPickVideo: (String?) -> Unit = {},
    /** Playlist id, the rows on screen, and the positions in them to move from and to. */
    val onMove: (String, List<PlaylistRow>, Int, Int) -> Unit = { _, _, _, _ -> },
    /** Plays rows as video from the given one; shuffled with start -1 picks a random first. */
    val onPlayVideo: (List<PlaylistRow>, Int, Boolean) -> Unit = { _, _, _ -> },
    val onToggleFavourite: (String) -> Unit = {},
    val onAddToQueue: (DownloadEntity) -> Unit = {},
    val onCreate: (String, List<String>) -> Unit = { _, _ -> },
    val onRename: (String, String) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    val onAddTo: (String, List<String>) -> Unit = { _, _ -> },
    val onRemoveFrom: (String, String) -> Unit = { _, _ -> },
    val onRemoveEntry: (String, com.abhinavxt.debforge.data.playback.PlaylistEntry) -> Unit = { _, _ -> },
    val onPlayRows: (List<PlaylistRow>, Int) -> Unit = { _, _ -> },
    val onOpenVideo: (PlaylistRow.YouTube) -> Unit = {},
    val onDownloadAll: (List<com.abhinavxt.debforge.data.playback.PlaylistEntry.YouTube>) -> Unit = {},
    val downloadAllRunning: Boolean = false,
    val onImport: (android.net.Uri) -> Unit = {},
    /** ids, title, artist, album, album artist (null = keep), new cover. */
    val onEditTags: (List<String>, String?, String?, String?, String?, android.net.Uri?) -> Unit = { _, _, _, _, _, _ -> }
)

/** Single text field for creating or renaming a playlist. Save is off while the name is blank. */
@Composable
internal fun PlaylistNameDialog(title: String, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    // Cursor at the end, so renaming continues the name instead of typing in front of it.
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val name = field.text.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = field, onValueChange = { field = it.copy(text = it.text.take(60)) },
                singleLine = true,
                label = { Text(stringResource(R.string.media_playlist_name)) },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(name); onDismiss() }, enabled = name.isNotEmpty()) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/** Lists the playlists of [kind]; tapping one adds the tracks, "New playlist" asks for a name first. */
@Composable
internal fun AddToPlaylistDialog(
    playlists: List<Playlist>, onPick: (Playlist) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit, kind: ListKind = ListKind.AUDIO
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.media_add_to_playlist)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                playlists.filter { it.kind == kind }.forEach { p ->
                    TextButton(onClick = { onPick(p); onDismiss() }, Modifier.fillMaxWidth()) {
                        Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(onClick = { onNew(); onDismiss() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, null)
                    Text(stringResource(R.string.media_new_playlist))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

/**
 * Edits the tags of [rows]. One song: all fields (the title can't be blank) and a cover. Several: artist, album and
 * album artist only, where an empty field keeps what each song has.
 */
@Composable
internal fun TagEditDialog(
    rows: List<com.abhinavxt.debforge.data.local.DownloadEntity>,
    onSave: (title: String?, artist: String?, album: String?, albumArtist: String?, cover: android.net.Uri?) -> Unit,
    onDismiss: () -> Unit
) {
    val single = rows.singleOrNull()
    var title by remember { mutableStateOf(single?.displayTitle().orEmpty()) }
    var artist by remember { mutableStateOf(single?.artist.orEmpty()) }
    var album by remember { mutableStateOf(single?.album.orEmpty()) }
    var albumArtist by remember { mutableStateOf(single?.albumArtist.orEmpty()) }
    var cover by remember { mutableStateOf<android.net.Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) cover = it }
    fun field(v: String, set: (String) -> Unit, label: Int) = @Composable {
        OutlinedTextField(value = v, onValueChange = set, singleLine = true, label = { Text(stringResource(label)) }, modifier = Modifier.fillMaxWidth())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tags_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (single != null) { field(title, { title = it }, R.string.tags_title)(); Spacer(Modifier.height(8.dp)) }
                field(artist, { artist = it }, R.string.tags_artist)(); Spacer(Modifier.height(8.dp))
                field(album, { album = it }, R.string.tags_album)(); Spacer(Modifier.height(8.dp))
                field(albumArtist, { albumArtist = it }, R.string.tags_album_artist)()
                if (single == null) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.tags_keep_hint), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                } else TextButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(stringResource(R.string.tags_cover) + if (cover != null) " ✓" else "")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (single != null) onSave(
                        title.takeIf { it != single.displayTitle() }, artist.takeIf { it != single.artist.orEmpty() },
                        album.takeIf { it != single.album.orEmpty() }, albumArtist.takeIf { it != single.albumArtist.orEmpty() }, cover
                    )
                    else onSave(null, artist.ifBlank { null }, album.ifBlank { null }, albumArtist.ifBlank { null }, null)
                    onDismiss()
                },
                enabled = single == null || title.isNotBlank()
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
