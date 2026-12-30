package com.abhinavxt.debforge.ui.media

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import com.abhinavxt.debforge.ui.player.focusRing
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import com.abhinavxt.debforge.ui.components.rememberSafeGridState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import com.abhinavxt.debforge.data.playback.ListKind
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import coil.request.ImageRequest
import androidx.compose.runtime.produceState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.FileKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.download.LocalFiles
import com.abhinavxt.debforge.download.ArtworkProbe
import com.abhinavxt.debforge.download.ZipExtractor
import com.abhinavxt.debforge.ui.browse.formatSize
import com.abhinavxt.debforge.ui.components.BannerCard
import com.abhinavxt.debforge.ui.components.GeneratedArt
import com.abhinavxt.debforge.ui.components.HeaderNavActions
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.holdFocus
import com.abhinavxt.debforge.ui.browse.playExternally
import com.abhinavxt.debforge.ui.components.ScreenHeader
import com.abhinavxt.debforge.ui.components.SearchPill
import com.abhinavxt.debforge.ui.theme.DebforgeTheme

/** The Media tab: everything downloaded, split into Video, Audio and Files. */
@Composable
fun MediaScreen(
    playingId: String?,
    onPlayAudio: (queue: List<DownloadEntity>, index: Int) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenYouTube: () -> Unit,
    onOpenHistory: () -> Unit = {},
    viewModel: MediaViewModel = hiltViewModel(),
    historyViewModel: com.abhinavxt.debforge.ui.history.HistoryViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val watch by viewModel.watch.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val internalPlayer by viewModel.useInternalPlayer.collectAsStateWithLifecycle()
    val extracting by viewModel.extracting.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val msgMissing = stringResource(R.string.dl_file_missing)
    val msgNoApp = stringResource(R.string.media_err_no_app)
    val tell: (String) -> Unit = { m -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(m) } }
    val videoLauncher = com.abhinavxt.debforge.player.rememberVideoLauncher()
    val msgNoPlayer = stringResource(R.string.msg_no_player)
    LaunchedEffect(Unit) {
        viewModel.playRequests.collect {
            // A YouTube stream only plays here, as it does from the YouTube tab; files follow the player setting.
            if (viewModel.useInternalPlayer.value || it.youtube != null) videoLauncher.open(context, it)
            else if (!context.playExternally(it)) tell(msgNoPlayer)
        }
    }
    LaunchedEffect(Unit) {
        // A tapped tile replays through History's own path; the saved position makes it resume.
        historyViewModel.events.collect { ev ->
            when (ev) {
                is com.abhinavxt.debforge.ui.history.HistoryEvent.Play ->
                    if (historyViewModel.useInternalPlayer.value) runCatching { videoLauncher.open(context, ev.request) }
                    else if (!context.playExternally(ev.request)) tell(msgNoPlayer)
                is com.abhinavxt.debforge.ui.history.HistoryEvent.Unplayable -> tell(ev.text)
                is com.abhinavxt.debforge.ui.history.HistoryEvent.OpenYouTube -> Unit
            }
        }
    }
    val msgStream = stringResource(R.string.media_stream_failed)
    val msgBulkFailed = stringResource(R.string.media_download_all_failed)
    val msgBulkAlready = stringResource(R.string.media_download_all_already)
    val msgQueueAdded = stringResource(R.string.yt_queue_added)
    val msgQueueAlready = stringResource(R.string.yt_queue_already)
    val msgNeedsStorage = stringResource(R.string.add_needs_storage)
    LaunchedEffect(Unit) {
        viewModel.messages.collect {
            tell(when (it) {
                MediaMessage.FILE_MISSING -> msgMissing
                MediaMessage.STREAM_FAILED -> msgStream
                MediaMessage.DOWNLOAD_ALL_FAILED -> msgBulkFailed
                MediaMessage.DOWNLOAD_ALL_ALREADY -> msgBulkAlready
                MediaMessage.QUEUE_ADDED -> msgQueueAdded
                MediaMessage.QUEUE_ALREADY -> msgQueueAlready
                MediaMessage.NEEDS_STORAGE -> msgNeedsStorage
            })
        }
    }
    LaunchedEffect(Unit) {
        viewModel.bulkQueued.collect { n -> tell(context.resources.getQuantityString(R.plurals.media_download_all_queued_n, n, n)) }
    }
    val bulkRunning by viewModel.bulkRunning.collectAsStateWithLifecycle()
    val openExternal: (DownloadEntity) -> Unit = { e ->
        val path = e.finalFilePath
        if (path == null || !LocalFiles.exists(path)) tell(msgMissing)
        else {
            val intent = LocalFiles.openIntent(context, path)
            if (intent == null) tell(msgMissing)
            else runCatching { context.startActivity(intent) }.onFailure { tell(msgNoApp) }
        }
    }
    val openVideo: (DownloadEntity) -> Unit = { e -> if (viewModel.useInternalPlayer.value) viewModel.play(e) else openExternal(e) }
    val openFile = openExternal
    Box(Modifier.fillMaxSize()) {
    MediaContent(
        state = state,
        watch = watch,
        internalPlayer = internalPlayer,
        playingId = playingId,
        onKind = viewModel::setKind,
        onQuery = viewModel::setQuery,
        onSort = viewModel::setSort,
        onToggle = viewModel::toggleSelected,
        onSelectAll = viewModel::selectAll,
        onClearSelection = viewModel::clearSelection,
        onOpenVideo = openVideo,
        onPlayVideoAsAudio = viewModel::playAsAudio,
        onOpenFile = openFile,
        onPlayAudio = onPlayAudio,
        openVideoId = viewModel::openVideoId,
        onExtract = { e ->
            viewModel.extract(
                e,
                onDone = { r ->
                    val done = context.resources.getQuantityString(R.plurals.extract_done, r.files, r.files)
                    tell(if (r.skipped > 0) done + " · " + context.getString(R.string.extract_skipped, r.skipped) else done)
                },
                onFailed = { why ->
                    tell(context.getString(when (why) {
                        ZipExtractor.Failure.NO_SPACE -> R.string.extract_no_space
                        ZipExtractor.Failure.ENCRYPTED -> R.string.extract_encrypted
                        ZipExtractor.Failure.UNSUPPORTED -> R.string.extract_unsupported
                        ZipExtractor.Failure.MULTIPART -> R.string.extract_multipart
                        ZipExtractor.Failure.FAILED -> R.string.extract_failed
                    }))
                }
            )
        },
        onDelete = { ids ->
            viewModel.delete(ids) { n ->
                Toast.makeText(context, context.resources.getQuantityString(R.plurals.msg_delete_failed_n, n, n), Toast.LENGTH_LONG).show()
            }
        },
        onOpenDownloads = onOpenDownloads,
        onOpenSettings = onOpenSettings,
        onOpenYouTube = onOpenYouTube,
        onOpenHistory = onOpenHistory,
        refreshing = refreshing,
        onRefresh = viewModel::refresh,
        onOpenGroup = viewModel::openGroup,
        onCloseGroup = viewModel::closeGroup,
        tell = tell,
        lists = AudioListActions(
            onPick = viewModel::selectAudioList,
            onPickVideo = viewModel::selectVideoList,
            onMove = viewModel::moveInPlaylist,
            onPlayVideo = viewModel::playVideoPlaylist,
            onToggleFavourite = viewModel::toggleFavourite,
            onAddToQueue = viewModel::addToQueue,
            onCreate = { n, ids -> viewModel.createPlaylist(n, ids) },
            onRename = viewModel::renamePlaylist,
            onDelete = viewModel::deletePlaylist,
            onAddTo = viewModel::addToPlaylist,
            onRemoveFrom = viewModel::removeFromPlaylist,
            onRemoveEntry = viewModel::removeEntry,
            onPlayRows = viewModel::playPlaylist,
            onOpenVideo = viewModel::openVideo,
            onDownloadAll = viewModel::downloadAll,
            downloadAllRunning = bulkRunning,
            onEditTags = { ids, t, a, al, aa, c ->
                viewModel.editTags(ids, t, a, al, aa, c) { coverFailed ->
                    if (coverFailed) tell(context.getString(R.string.tags_cover_failed))
                }
            },
            onImport = { uri ->
                viewModel.importM3u(uri) { name, added, missing ->
                    tell(if (missing < 0) context.getString(R.string.media_import_unreadable)
                    else if (name == null) context.getString(R.string.media_import_none, missing)
                    else context.getString(R.string.media_import_done, name, added, missing))
                }
            }
        )
    )
    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    extracting?.let { (name, files) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.extract_title, name), maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text(stringResource(R.string.extract_progress, files)) },
            confirmButton = { TextButton(onClick = viewModel::cancelExtract) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaContent(
    state: MediaUiState,
    playingId: String?,
    onKind: (FileKind) -> Unit,
    onQuery: (String) -> Unit,
    onSort: (SortOrder) -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenVideo: (DownloadEntity) -> Unit,
    onPlayVideoAsAudio: (DownloadEntity) -> Unit,
    onOpenFile: (DownloadEntity) -> Unit,
    onPlayAudio: (List<DownloadEntity>, Int) -> Unit,
    onDelete: (List<String>) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenYouTube: () -> Unit,
    onOpenHistory: () -> Unit = {},
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onOpenGroup: (String) -> Unit = {},
    onCloseGroup: () -> Unit = {},
    tell: (String) -> Unit = {},
    lists: AudioListActions = AudioListActions(),
    watch: Map<String, com.abhinavxt.debforge.data.playback.PlaybackEntity>? = null,
    internalPlayer: Boolean = true,
    onExtract: (DownloadEntity) -> Unit = {},
    openVideoId: () -> String? = { null },
    /** The playlist name dialog (title, initial name, save, dismiss): replaceable because tests can't run its text field. */
    nameDialog: @Composable (String, String, (String) -> Unit, () -> Unit) -> Unit =
        { title, initial, onSave, onDismiss -> PlaylistNameDialog(title, initial, onSave, onDismiss) }
) {
    val cs = MaterialTheme.colorScheme
    val selecting = state.selected.isNotEmpty()
    val msgCreated = stringResource(R.string.media_playlist_created)
    val msgRenamed = stringResource(R.string.media_playlist_renamed)
    val msgDeleted = stringResource(R.string.media_playlist_deleted)
    var confirm by remember { mutableStateOf<List<DownloadEntity>?>(null) }
    var confirmWatched by remember { mutableStateOf<WatchedConfirm?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    BackHandler(selecting, onClearSelection)
    // Registered after the selection handler, so it only wins when nothing is selected.
    BackHandler(state.openGroup != null && state.kind != FileKind.File && !selecting) { onCloseGroup() }
    val groupGridState = rememberSafeGridState()
    // The group row that opened the current group: it gets focus back when the group closes.
    var restoreKey by remember { mutableStateOf<String?>(null) }
    val restoreFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    // A new chip starts at the top with no row to restore.
    LaunchedEffect(state.audioList, state.videoList) {
        restoreKey = null
        groupGridState.scrollToItem(0)
    }
    // A group just opened: move focus to its Back button, so the D-pad doesn't stay on a row that is gone.
    val openGroupKey = state.openGroup?.key.takeIf { state.kind != FileKind.File }
    LaunchedEffect(openGroupKey) {
        if (openGroupKey == null) return@LaunchedEffect
        withFrameNanos { }
        runCatching { backFocus.requestFocus() }
    }
    var addTo by remember { mutableStateOf<List<String>?>(null) }
    var editTags by remember { mutableStateOf<List<DownloadEntity>?>(null) }
    var nameFor by remember { mutableStateOf<Pair<String?, List<String>>?>(null) } // (playlist id when renaming, tracks to add when creating)
    var deleteList by remember { mutableStateOf<com.abhinavxt.debforge.data.playback.Playlist?>(null) }
    val video = state.kind == FileKind.Video
    val listKind = if (video) ListKind.VIDEO else ListKind.AUDIO
    val pickedList = state.playlists.firstOrNull { it.id == state.list }
    val pick: (String?) -> Unit = if (video) lists.onPickVideo else lists.onPick
    fun asRows(entities: List<DownloadEntity>) = entities.map { PlaylistRow.Download(it) }
    // The ids of YouTube items the open "Download all" confirmation asked about, so what is queued is what was shown.
    var confirmDownloadAll by remember { mutableStateOf<List<com.abhinavxt.debforge.data.playback.PlaylistEntry.YouTube>?>(null) }
    val hasYouTubeItems = (state.lists.playlists + state.videoLists).any { p -> p.trackIds.any { com.abhinavxt.debforge.data.playback.PlaylistEntry.isYouTubeToken(it) } }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            ScreenHeader(stringResource(R.string.media_selected_count, state.selected.size)) {
                IconButton(onClick = onClearSelection) { Icon(Icons.Rounded.Close, stringResource(R.string.media_close_selection)) }
                IconButton(onClick = onSelectAll) { Icon(Icons.Rounded.SelectAll, stringResource(R.string.media_select_all)) }
                if (state.kind == FileKind.Audio) {
                    IconButton(onClick = {
                        val queue = state.current.filter { it.id in state.selected }
                        onClearSelection(); onPlayAudio(queue, 0)
                    }) { Icon(Icons.Rounded.PlayArrow, stringResource(R.string.action_play)) }
                }
                if (state.kind != FileKind.File) {
                    IconButton(onClick = { addTo = state.current.filter { it.id in state.selected }.map { it.id } }) {
                        Icon(Icons.Rounded.PlaylistAdd, stringResource(R.string.media_add_to_playlist))
                    }
                }
                if (state.kind == FileKind.Audio) IconButton(onClick = { editTags = state.current.filter { it.id in state.selected } }) {
                    Icon(Icons.Rounded.Edit, stringResource(R.string.tags_edit))
                }
                IconButton(onClick = { confirm = state.current.filter { it.id in state.selected } }) {
                    Icon(Icons.Rounded.Delete, stringResource(R.string.media_delete), tint = cs.error)
                }
            }
        } else {
            ScreenHeader(stringResource(R.string.media_title)) {
                IconButton(onClick = onOpenHistory) { Icon(Icons.Rounded.History, stringResource(R.string.history_title)) }
                HeaderNavActions(
                    onOpenSettings,
                    onOpenDownloads = onOpenDownloads,
                    activeCount = state.active?.count ?: 0,
                    downloadsDescription = state.active?.let { pluralStringResource(R.plurals.media_cd_downloads_active, it.count, it.count) }
                        ?: stringResource(R.string.media_cd_downloads),
                    settingsDescription = stringResource(R.string.media_cd_settings)
                )
            }
        }

        state.active?.let {
            BannerCard(
                icon = Icons.Rounded.Download,
                text = stringResource(R.string.media_downloading, it.count, it.percent),
                container = cs.secondaryContainer,
                onContainer = cs.onSecondaryContainer,
                modifier = Modifier.clip(MaterialTheme.shapes.large).combinedClickableSimple(onOpenDownloads)
            )
        }

        if (!state.loaded) {
            // First load pending: show nothing rather than a wrong "Nothing downloaded yet".
            Spacer(Modifier.fillMaxSize())
        } else if (state.totalCount == 0 && !hasYouTubeItems) {
            MessageState(
                icon = Icons.Rounded.Download,
                title = stringResource(R.string.media_empty_title),
                body = stringResource(R.string.media_empty_body),
                action = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(onClick = onOpenYouTube) { Text(stringResource(R.string.media_open_youtube)) }
                    }
                }
            )
        } else {
            val tabs = listOf(
                FileKind.Video to R.string.media_tab_video_count,
                FileKind.Audio to R.string.media_tab_audio_count,
                FileKind.File to R.string.media_tab_files_count
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                tabs.forEachIndexed { i, (kind, label) ->
                    SegmentedButton(
                        selected = state.kind == kind,
                        onClick = { onKind(kind) },
                        shape = SegmentedButtonDefaults.itemShape(i, tabs.size),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text(stringResource(label, state.count(kind)), maxLines = 1) }
                }
            }
            Row(Modifier.padding(start = 16.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchPill(
                    query = state.query,
                    onQuery = onQuery,
                    placeholder = stringResource(R.string.media_search_hint),
                    clearDescription = stringResource(R.string.media_search_clear),
                    modifier = Modifier.weight(1f)
                )
                SortMenu(state.sort.takeUnless { state.inPlaylistOrder }, onSort, onRefresh, onDeleteWatched = if (state.kind == FileKind.Video) ({
                    val inUse = openVideoId()
                    val watched = watchedVideos(state.current, watch, inUse)
                    val kept = inUse != null && watchedVideos(state.current, watch).size > watched.size
                    if (watched.isEmpty()) tell(context.getString(R.string.media_no_watched)) else confirmWatched = WatchedConfirm(watched, kept, state.query.trim())
                }) else null)
            }

            var showLists by remember { mutableStateOf(false) }
            fun smartLabel(id: String) = when (id) {
                SMART_MOST -> R.string.media_list_most_played
                SMART_RECENT -> R.string.media_list_recently_added
                else -> R.string.media_list_never_played
            }
            if (state.kind != FileKind.File) {
                // The options button stays outside the scrolling chips, so a long row cannot push it off screen.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(state.list == null, { pick(null) }, { Text(stringResource(R.string.search_kind_all)) })
                    val smartPick = state.audioList?.takeIf { !video && it in state.smartLists }
                    FilterChip(
                        smartPick != null || pickedList != null, { showLists = true },
                        {
                            Text(
                                smartPick?.let { stringResource(smartLabel(it)) } ?: pickedList?.name ?: stringResource(R.string.yt_type_playlists),
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                    FilterChip(state.list == BROWSE_FOLDERS, { pick(BROWSE_FOLDERS) }, { Text(stringResource(R.string.media_browse_folders)) })
                    if (!video) {
                        FilterChip(state.audioList == BROWSE_ARTISTS, { lists.onPick(BROWSE_ARTISTS) }, { Text(stringResource(R.string.media_browse_artists)) })
                        FilterChip(state.audioList == BROWSE_ALBUMS, { lists.onPick(BROWSE_ALBUMS) }, { Text(stringResource(R.string.media_browse_albums)) })
                        FilterChip(state.audioList == "fav", { lists.onPick("fav") }, { Text(stringResource(R.string.media_list_favourites)) })
                    }
                    if (showLists) ModalBottomSheet(onDismissRequest = { showLists = false }) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                            if (!video) state.smartLists.forEach { id ->
                                ListPickRow(stringResource(smartLabel(id)), state.audioList == id) { showLists = false; lists.onPick(id) }
                            }
                            state.playlists.forEach { p ->
                                ListPickRow(p.name, state.list == p.id) { showLists = false; pick(p.id) }
                            }
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.media_new_playlist)) },
                                leadingContent = { Icon(Icons.Rounded.Add, null) },
                                modifier = Modifier.clickable { showLists = false; nameFor = null to emptyList() }
                            )
                        }
                    }
                    if (!video) {
                        val importM3u = androidx.activity.compose.rememberLauncherForActivityResult(
                            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
                        ) { uri -> if (uri != null) lists.onImport(uri) }
                        FilterChip(
                            false,
                            { importM3u.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "application/x-mpegurl", "*/*")) },
                            { Text(stringResource(R.string.media_import_playlist)) },
                            leadingIcon = { Icon(Icons.Rounded.Add, null) }
                        )
                    }
                }
                    if (pickedList != null) {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.media_playlist_options)) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.media_playlist_rename)) },
                                    onClick = { menu = false; nameFor = pickedList.id to emptyList() }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.media_playlist_delete), color = cs.error) },
                                    onClick = { menu = false; deleteList = pickedList }
                                )
                            }
                        }
                    }
                }
            }

            if (state.kind != FileKind.File && state.list == null && state.openGroup == null && state.query.isBlank()) {
                val count = state.playlists.size + if (video) 0 else state.smartLists.size
                val source = remember { MutableInteractionSource() }
                ListItem(
                    headlineContent = { Text(if (count > 0) stringResource(R.string.media_playlists_shelf, count) else stringResource(R.string.media_new_playlist)) },
                    leadingContent = { Icon(if (count > 0) Icons.Rounded.QueueMusic else Icons.Rounded.Add, null) },
                    trailingContent = if (count > 0) ({ Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) }) else null,
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.padding(horizontal = 8.dp).focusRing(source, RoundedCornerShape(12.dp))
                        .clickable(source, null) { if (count > 0) showLists = true else nameFor = null to emptyList() }
                )
            }

            val items = state.current
            // An open playlist shows its own rows (downloads and YouTube items); otherwise the download list.
            val listRows = state.playlistRows.takeIf { state.kind != FileKind.File }
            val groupList = state.groups.takeIf { state.kind != FileKind.File }
            val shownCount = listRows?.size ?: groupList?.size ?: items.size
            // D-pad: deleting the last row removes the focused item; the empty message holds focus rather than letting it fall to the first tab.
            // Only when the same tab, list and query had rows a moment ago (a chip or field the user is on keeps its focus).
            val view = Triple(state.kind, state.list, state.query)
            var hadItems by remember { mutableStateOf<Triple<*, *, *>?>(null) }
            val held = hadItems == view
            SideEffect { hadItems = if (shownCount > 0) view else null }
            val openGroup = state.openGroup.takeIf { state.kind != FileKind.File }
            if (openGroup != null) GroupHeader(
                group = openGroup,
                mode = browseModeOf(state.list),
                onBack = onCloseGroup,
                backFocus = backFocus,
                onPlayAll = { if (items.isNotEmpty()) { if (video) lists.onPlayVideo(asRows(items), 0, false) else onPlayAudio(items, 0) } },
                onShuffle = { if (items.isNotEmpty()) { if (video) lists.onPlayVideo(asRows(items), -1, true) else onPlayAudio(items.shuffled(), 0) } }
            )
            if (shownCount == 0) {
                val empty = emptyMessage(state.query, state.kind, state.list)
                PullableMessage(refreshing, onRefresh) { mod -> MessageState(
                    icon = when {
                        empty == EmptyMessage.NO_MATCH || state.kind == FileKind.File -> Icons.Rounded.Download
                        video -> Icons.Rounded.Videocam
                        else -> Icons.Rounded.MusicNote
                    },
                    title = stringResource(when (empty) {
                        EmptyMessage.NO_MATCH -> R.string.media_no_match_title
                        EmptyMessage.EMPTY_LIST -> R.string.media_list_empty_title
                        EmptyMessage.NOTHING -> R.string.media_list_empty_title
                    }),
                    body = when (empty) {
                        EmptyMessage.NO_MATCH -> stringResource(R.string.media_no_match_body, state.query)
                        EmptyMessage.EMPTY_LIST -> stringResource(if (video) R.string.media_video_list_empty_body else R.string.media_list_empty_body)
                        EmptyMessage.NOTHING -> stringResource(R.string.media_empty_body)
                    },
                    modifier = mod.holdFocus(held)
                ) }
            } else {
                if (listRows != null && pickedList != null) {
                    PlaylistActionsRow(
                        rows = listRows,
                        toDownload = state.ytToDownload,
                        running = lists.downloadAllRunning,
                        onPlayAll = { if (video) lists.onPlayVideo(listRows, 0, false) else lists.onPlayRows(listRows, 0) },
                        onShuffle = if (video) ({ lists.onPlayVideo(listRows, -1, true) }) else null,
                        onPlayAsAudio = if (video) ({ lists.onPlayRows(listRows, 0) }) else null,
                        onDownloadAll = { targets ->
                            if (needsDownloadAllConfirm(targets.size)) confirmDownloadAll = targets else lists.onDownloadAll(targets)
                        }
                    )
                }
                PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                // Rows: at most two columns of at least 420dp, and a single column is capped (centred) so the menu stays near the title.
                // Video tiles are a grid; a video playlist is one column, so its order reads (and drags) top to bottom.
                val asList = !video || listRows != null || groupList != null
                val rowCols = if (video && listRows != null) 1 else ((maxWidth - 32.dp) / 420.dp).toInt().coerceIn(1, 2)
                val sidePad = if (asList && rowCols == 1) maxOf(16.dp, (maxWidth - 600.dp) / 2) else 16.dp
                if (groupList != null) LaunchedEffect(Unit) {
                    // Back from a group: focus the row that opened it (the scroll position is kept in groupGridState).
                    if (restoreKey == null) return@LaunchedEffect
                    withFrameNanos { }
                    runCatching { restoreFocus.requestFocus() }
                    restoreKey = null
                }
                val gridState = if (groupList != null) groupGridState else rememberSafeGridState()
                val drag = rememberPlaylistDrag(gridState)
                drag.rows = listRows.orEmpty()
                drag.onMove = { from, to -> if (pickedList != null) lists.onMove(pickedList.id, drag.rows, from, to) }
                val touch = !isTelevision()
                LazyVerticalGrid(
                    state = gridState,
                    columns = if (asList) GridCells.Fixed(rowCols) else GridCells.Adaptive(168.dp),
                    modifier = Modifier.fillMaxSize(),
                    // Bottom space keeps the last row clear of the 64dp mini player.
                    contentPadding = PaddingValues(start = sidePad, end = sidePad, top = 4.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (asList) 4.dp else 16.dp)
                ) {
                    if (groupList != null) items(groupList, key = { it.key }) { g ->
                        GroupRow(
                            g, browseModeOf(state.list) ?: BrowseMode.FOLDERS, video,
                            Modifier.animateItem().then(if (g.key == restoreKey) Modifier.focusRequester(restoreFocus) else Modifier),
                            onClick = { restoreKey = g.key; onOpenGroup(g.key) }
                        )
                    } else if (listRows != null && pickedList != null) items(listRows, key = { it.key }) { row ->
                        // The dragged row follows the finger; the others slide out of its way.
                        val m = if (drag.key == row.key) Modifier.zIndex(1f).graphicsLayer {
                            val o = drag.offsetOf(row.key)
                            translationX = o.x; translationY = o.y
                        } else Modifier.animateItem()
                        val hasStreams = listRows.any { it is PlaylistRow.YouTube }
                        val at = listRows.indexOf(row)
                        val moveUp: (() -> Unit)? = if (at > 0) ({ lists.onMove(pickedList.id, listRows, at, at - 1) }) else null
                        val moveDown: (() -> Unit)? = if (at < listRows.lastIndex) ({ lists.onMove(pickedList.id, listRows, at, at + 1) }) else null
                        val handle: (@Composable () -> Unit)? =
                            if (touch && !selecting && listRows.size > 1) ({ DragHandle(drag, row.key) }) else null
                        when (row) {
                            is PlaylistRow.Download -> {
                                val e = row.entity
                                // Audio rows play as a queue from here; a video list does the same in the video player.
                                val playHere = {
                                    if (video) lists.onPlayVideo(listRows, at, false)
                                    else if (hasStreams) lists.onPlayRows(listRows, at)
                                    else onPlayAudio(items, items.indexOf(e))
                                }
                                MediaRow(
                                    e, state.kind, e.id in state.selected, e.id == playingId, m,
                                    onClick = {
                                        if (selecting) onToggle(e.id)
                                        // With an external player set, a single video opens there, as in the grid.
                                        else if (video && !internalPlayer) onOpenVideo(e)
                                        else playHere()
                                    },
                                    onLong = { onToggle(e.id) },
                                    onPlay = playHere,
                                    onDelete = { confirm = listOf(e) },
                                    onPlayAsAudio = if (video) ({ lists.onPlayRows(listRows, at) }) else null,
                                    onAddToQueue = if (video) null else ({ lists.onAddToQueue(e) }),
                                    favourite = !video && e.id in state.lists.favourites,
                                    onFavourite = if (video) null else ({ lists.onToggleFavourite(e.id) }),
                                    onAddToPlaylist = { addTo = listOf(e.id) },
                                    onEditTags = if (video) null else ({ editTags = listOf(e) }),
                                    removeFrom = pickedList.name to { lists.onRemoveFrom(pickedList.id, e.id) },
                                    onMoveUp = moveUp,
                                    onMoveDown = moveDown,
                                    dragHandle = handle,
                                    progress = if (video) tileProgress(watch != null, internalPlayer, watch?.get(e.id)) else WatchProgress.Finished
                                )
                            }
                            is PlaylistRow.YouTube -> YouTubeRow(
                                row,
                                playing = playingId == com.abhinavxt.debforge.player.youtube.YouTubeStreaming.streamPositionKey(row.videoId, audioOnly = true) ||
                                    (row.download != null && row.download.id == playingId),
                                modifier = m,
                                playlistName = pickedList.name,
                                onClick = {
                                    if (selecting) Unit
                                    else if (video) lists.onPlayVideo(listRows, at, false)
                                    else if (row.entry.mode == com.abhinavxt.debforge.data.playback.YouTubeMode.VIDEO) lists.onOpenVideo(row)
                                    else lists.onPlayRows(listRows, at)
                                },
                                onPlayAudio = { lists.onPlayRows(listRows, at) },
                                onPlayVideo = if (video) ({ lists.onPlayVideo(listRows, at, false) }) else null,
                                onDownload = if (row.entry in state.ytToDownload) ({ lists.onDownloadAll(listOf(row.entry)) }) else null,
                                onRemove = { lists.onRemoveEntry(pickedList.id, row.entry) },
                                onMoveUp = moveUp,
                                onMoveDown = moveDown,
                                dragHandle = handle
                            )
                        }
                    } else items(items, key = { it.id }) { e ->
                        val selected = e.id in state.selected
                        val m = Modifier.animateItem()
                        when (state.kind) {
                            FileKind.Video -> VideoTile(e, tileProgress(watch != null, internalPlayer, watch?.get(e.id)), selected, m, onClick = { if (selecting) onToggle(e.id) else onOpenVideo(e) }, onLong = { onToggle(e.id) }, onPlayAudio = { onPlayVideoAsAudio(e) }, onAddToPlaylist = { addTo = listOf(e.id) }, showMenu = !selecting)
                            FileKind.Audio -> MediaRow(
                                e, FileKind.Audio, selected, e.id == playingId, m,
                                onClick = { if (selecting) onToggle(e.id) else onPlayAudio(items, items.indexOf(e)) },
                                onLong = { onToggle(e.id) },
                                onPlay = { onPlayAudio(items, items.indexOf(e)) },
                                onDelete = { confirm = listOf(e) },
                                onAddToQueue = { lists.onAddToQueue(e) },
                                favourite = e.id in state.lists.favourites,
                                onFavourite = { lists.onToggleFavourite(e.id) },
                                onAddToPlaylist = { addTo = listOf(e.id) },
                                onEditTags = { editTags = listOf(e) },
                                removeFrom = pickedList?.let { p -> p.name to { lists.onRemoveFrom(p.id, e.id) } }
                            )
                            FileKind.File -> MediaRow(
                                e, FileKind.File, selected, false, m,
                                onClick = { if (selecting) onToggle(e.id) else onOpenFile(e) },
                                onLong = { onToggle(e.id) },
                                onPlay = null,
                                onDelete = { confirm = listOf(e) },
                                onExtract = if (ZipExtractor.isSupported(e.filename) && e.finalFilePath != null) ({ onExtract(e) }) else null
                            )
                        }
                    }
                }
                }
                }
            }
        }
    }

    addTo?.let { ids ->
        AddToPlaylistDialog(
            state.playlists,
            onPick = {
                lists.onAddTo(it.id, ids); onClearSelection()
                val added = if (video) R.plurals.media_added_videos_to_playlist_n else R.plurals.media_added_to_playlist_n
                tell(context.resources.getQuantityString(added, ids.size, ids.size, it.name))
            },
            onNew = { nameFor = null to ids },
            onDismiss = { addTo = null },
            kind = listKind
        )
    }
    nameFor?.let { (renaming, ids) ->
        nameDialog(
            stringResource(if (renaming == null) R.string.media_new_playlist else R.string.media_playlist_rename),
            state.playlists.firstOrNull { it.id == renaming }?.name.orEmpty(),
            { n ->
                if (renaming == null) { lists.onCreate(n, ids); if (ids.isNotEmpty()) onClearSelection(); tell(msgCreated) }
                else { lists.onRename(renaming, n); tell(msgRenamed) }
            },
            { nameFor = null }
        )
    }
    editTags?.let { rows ->
        TagEditDialog(
            rows,
            onSave = { t, a, al, aa, c -> lists.onEditTags(rows.map { it.id }, t, a, al, aa, c); if (rows.size > 1) onClearSelection() },
            onDismiss = { editTags = null }
        )
    }
    deleteList?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteList = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, null, tint = cs.error) },
            title = { Text(stringResource(R.string.media_playlist_delete)) },
            text = { Text(stringResource(if (p.kind == ListKind.VIDEO) R.string.media_playlist_delete_body_video else R.string.media_playlist_delete_body, p.name)) },
            confirmButton = {
                TextButton(onClick = { deleteList = null; lists.onDelete(p.id); tell(msgDeleted) }) { Text(stringResource(R.string.media_delete), color = cs.error) }
            },
            dismissButton = { TextButton(onClick = { deleteList = null }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    confirmDownloadAll?.let { targets ->
        AlertDialog(
            onDismissRequest = { confirmDownloadAll = null },
            title = { Text(pluralStringResource(R.plurals.media_download_all_n, targets.size, targets.size)) },
            text = { Text(pluralStringResource(R.plurals.media_download_all_body_n, targets.size, targets.size)) },
            confirmButton = {
                TextButton(onClick = { confirmDownloadAll = null; lists.onDownloadAll(targets) }) { Text(stringResource(R.string.action_download)) }
            },
            dismissButton = { TextButton(onClick = { confirmDownloadAll = null }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    confirmWatched?.let { cw ->
        val list = cw.videos
        val bytes = list.sumOf { it.filesize.coerceAtLeast(0L) }
        AlertDialog(
            onDismissRequest = { confirmWatched = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, null, tint = cs.error) },
            title = { Text(stringResource(R.string.media_delete_watched_title)) },
            text = {
                Column {
                    Text(
                        if (bytes > 0) pluralStringResource(R.plurals.media_delete_watched_body, list.size, list.size, formatSize(bytes))
                        else pluralStringResource(R.plurals.media_delete_watched_body_nosize, list.size, list.size)
                    )
                    if (cw.query.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.media_delete_watched_filter, cw.query))
                    }
                    if (cw.keptInUse) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.media_delete_watched_kept))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmWatched = null; onDelete(list.map { it.id }) }) {
                    Text(stringResource(R.string.media_delete), color = cs.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmWatched = null }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }

    confirm?.let { list ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, null, tint = cs.error) },
            title = { Text(stringResource(R.string.media_delete_selected_title)) },
            text = {
                Column {
                    Text(
                        if (list.size == 1) stringResource(R.string.media_delete_one_body, list[0].displayTitle(), list[0].formatLabel())
                        else pluralStringResource(R.plurals.media_delete_selected_body, list.size, list.size)
                    )
                    val notOurs = list.count { it.provider == com.abhinavxt.debforge.domain.ProviderId.LOCAL }
                    if (notOurs > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(pluralStringResource(R.plurals.media_delete_not_ours_n, notOurs, notOurs))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirm = null; onDelete(list.map { it.id }) }) {
                    Text(stringResource(R.string.media_delete), color = cs.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableSimple(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)

/** An empty list that can still be pulled to rescan the folder. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PullableMessage(refreshing: Boolean, onRefresh: () -> Unit, content: @Composable (Modifier) -> Unit) {
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            content(Modifier.height(maxHeight))
        }
    }
}

private data class WatchedConfirm(val videos: List<DownloadEntity>, val keptInUse: Boolean, val query: String)

@Composable
private fun SortMenu(sort: SortOrder?, onSort: (SortOrder) -> Unit, onRefresh: () -> Unit, onDeleteWatched: (() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, stringResource(R.string.media_sort)) }
        DropdownMenu(open, { open = false }) {
            listOf(
                SortOrder.DATE_DESC to R.string.sort_newest, SortOrder.DATE_ASC to R.string.sort_oldest,
                SortOrder.NAME_ASC to R.string.sort_name_az, SortOrder.NAME_DESC to R.string.sort_name_za,
                SortOrder.SIZE_DESC to R.string.sort_largest, SortOrder.SIZE_ASC to R.string.sort_smallest
            ).forEach { (o, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label), color = if (o == sort) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                    trailingIcon = if (o == sort) ({ Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary) }) else null,
                    modifier = Modifier.semantics { selected = o == sort },
                    onClick = { open = false; onSort(o) }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.media_refresh)) },
                onClick = { open = false; onRefresh() }
            )
            if (onDeleteWatched != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.media_delete_watched), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { open = false; onDeleteWatched() }
                )
            }
        }
    }
}

/** Clickable + long-clickable with a primary border when focused (D-pad) or selected. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.mediaClickable(
    shape: androidx.compose.ui.graphics.Shape,
    selected: Boolean,
    onClick: () -> Unit,
    onLong: () -> Unit
): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    return this
        .clip(shape)
        .then(if (focused || selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
        .semantics { this.selected = selected }
        .combinedClickable(interactionSource = source, indication = LocalIndication.current, onClick = onClick, onLongClick = onLong)
}

/** Artwork file if the download has one, else generated art. */
@Composable
private fun Art(e: DownloadEntity, modifier: Modifier, tag: String) {
    val context = LocalContext.current
    // The metadata pass saves art before it sets the title, so a changed title/artist re-checks the file.
    val file by produceState(ArtworkProbe.cachedFile(e.id), e.id, e.title, e.artist, e.updatedAt, ArtworkProbe.version) {
        value = ArtworkProbe.existing(context, e.id) ?: value
    }
    val art = file
    if (art != null) AsyncImage(ImageRequest.Builder(context).data(art.file).memoryCacheKey(art.key).build(), null, modifier, contentScale = ContentScale.Crop)
    else GeneratedArt(e.displayTitle(), tag, modifier, showTitle = false)
}

@Composable
private fun VideoTile(e: DownloadEntity, progress: WatchProgress, selected: Boolean, modifier: Modifier, onClick: () -> Unit, onLong: () -> Unit, onPlayAudio: () -> Unit, onAddToPlaylist: () -> Unit, showMenu: Boolean) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    var menu by remember { mutableStateOf(false) }
    val sub = listOfNotNull(e.formatLabel().takeIf { it.isNotEmpty() }, formatSize(e.filesize).takeIf { e.filesize > 0 }).joinToString(" · ")
    val channel = e.artist?.takeIf { it.isNotBlank() }
    val stateText = when (progress) {
        WatchProgress.Unplayed -> stringResource(R.string.media_unplayed)
        is WatchProgress.InProgress -> stringResource(R.string.media_watched_percent, progress.percent)
        WatchProgress.Finished -> null
    }
    // On a TV the D-pad moves tile to tile; the MENU key opens this tile's menu (the dots are for touch).
    Column(modifier.onPreviewKeyEvent { ev ->
        if (showMenu && ev.key == Key.Menu) { if (ev.type == KeyEventType.KeyUp) menu = true; true } else false
    }.mediaClickable(shape, selected, onClick, onLong).padding(4.dp).then(if (stateText != null) Modifier.semantics { stateDescription = stateText } else Modifier)) {
        Box {
            Art(e, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape), e.filename.substringAfterLast('.', "").uppercase())
            Icon(
                Icons.Rounded.PlayCircle, null, tint = cs.onSurface.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.Center).size(40.dp)
            )
            // Bottom edge for progress, top-end corner for "new": clear of the centre play icon and the top-start checkmark.
            when (progress) {
                is WatchProgress.InProgress -> androidx.compose.material3.LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)).clearAndSetSemantics {},
                    trackColor = cs.surface.copy(alpha = 0.6f),
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
                WatchProgress.Unplayed -> Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(12.dp)
                        .background(cs.primary, androidx.compose.foundation.shape.CircleShape)
                        .border(2.dp, cs.surface, androidx.compose.foundation.shape.CircleShape)
                )
                WatchProgress.Finished -> Unit
            }
            if (selected) Icon(Icons.Rounded.CheckCircle, null, tint = cs.primary, modifier = Modifier.align(Alignment.TopStart).padding(8.dp).size(24.dp).background(cs.surface, androidx.compose.foundation.shape.CircleShape))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.displayTitle(), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp, top = 6.dp, bottom = 6.dp))
            Box {
                if (showMenu) IconButton(
                    onClick = { menu = true },
                    modifier = Modifier.size(32.dp).focusProperties { canFocus = false }
                ) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.media_more)) }
                DropdownMenu(menu && showMenu, { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.media_play_as_audio)) },
                        leadingIcon = { Icon(Icons.Rounded.MusicNote, null) },
                        onClick = { menu = false; onPlayAudio() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.media_add_to_playlist_menu)) },
                        leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null) },
                        onClick = { menu = false; onAddToPlaylist() }
                    )
                }
            }
        }
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = if (channel == null) 4.dp else 0.dp))
        if (channel != null) Text(channel, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 4.dp))
    }
}

@Composable
private fun MediaRow(
    e: DownloadEntity,
    kind: FileKind,
    selected: Boolean,
    playing: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    onLong: () -> Unit,
    onPlay: (() -> Unit)?,
    onDelete: () -> Unit,
    onAddToQueue: (() -> Unit)? = null,
    favourite: Boolean = false,
    onFavourite: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    removeFrom: Pair<String, () -> Unit>? = null,
    onExtract: (() -> Unit)? = null,
    onEditTags: (() -> Unit)? = null,
    onPlayAsAudio: (() -> Unit)? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    dragHandle: (@Composable () -> Unit)? = null,
    progress: WatchProgress = WatchProgress.Finished
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    var menu by remember { mutableStateOf(false) }
    val watched = (progress as? WatchProgress.InProgress)?.let { stringResource(R.string.media_watched_percent, it.percent) }
    val rowFocus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }
    val sub = listOfNotNull(
        e.artist?.takeIf { kind == FileKind.Audio && it.isNotBlank() },
        e.formatLabel().takeIf { kind == FileKind.Audio && it.isNotEmpty() },
        formatSize(e.filesize).takeIf { e.filesize > 0 }
    ).joinToString(" · ")
    val video = kind == FileKind.Video
    Row(
        modifier.fillMaxWidth()
            .background(if (selected || playing) cs.primaryContainer.copy(alpha = if (selected) 0.6f else 0.3f) else Color.Transparent, shape)
            .focusRequester(rowFocus)
            .focusProperties { right = menuFocus }
            .mediaClickable(shape, selected, onClick, onLong)
            .then(if (watched != null) Modifier.semantics { stateDescription = watched } else Modifier)
            .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val artShape = RoundedCornerShape(12.dp)
        Box(Modifier.size(width = if (video) 100.dp else 56.dp, height = 56.dp).clip(artShape), contentAlignment = Alignment.Center) {
            if (kind != FileKind.File) {
                Art(e, Modifier.fillMaxSize(), "")
            } else {
                Box(Modifier.fillMaxSize().background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.InsertDriveFile, null, tint = cs.onSurfaceVariant)
                }
            }
            if (playing) Box(Modifier.fillMaxSize().background(cs.primary.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.GraphicEq, stringResource(R.string.media_playing), tint = cs.onPrimary)
            }
            if (progress is WatchProgress.InProgress) androidx.compose.material3.LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).clearAndSetSemantics {},
                trackColor = cs.surface.copy(alpha = 0.6f),
                gapSize = 0.dp,
                drawStopIndicator = {}
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (kind == FileKind.File) e.filename else e.displayTitle(),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (playing) cs.primary else cs.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                )
                if (favourite) Icon(
                    Icons.Rounded.Favorite, stringResource(R.string.media_favourite),
                    tint = cs.primary, modifier = Modifier.padding(start = 6.dp).size(16.dp)
                )
            }
            if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        dragHandle?.invoke()
        Box {
            val menuSource = remember { MutableInteractionSource() }
            IconButton(
                onClick = { menu = true },
                modifier = Modifier.focusRequester(menuFocus).focusProperties { left = rowFocus }.focusRing(menuSource, CircleShape),
                interactionSource = menuSource
            ) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.media_more)) }
            DropdownMenu(menu, { menu = false }) {
                if (onPlay != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_play)) },
                    leadingIcon = { Icon(if (video) Icons.Rounded.PlayArrow else Icons.Rounded.MusicNote, null) },
                    onClick = { menu = false; onPlay() }
                )
                if (onPlayAsAudio != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.media_play_as_audio)) },
                    leadingIcon = { Icon(Icons.Rounded.MusicNote, null) },
                    onClick = { menu = false; onPlayAsAudio() }
                )
                MoveItems(onMoveUp, onMoveDown) { menu = false }
                if (onAddToQueue != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.yt_add_to_queue_cd)) },
                    leadingIcon = { Icon(Icons.Rounded.QueueMusic, null) },
                    onClick = { menu = false; onAddToQueue() }
                )
                if (onFavourite != null) DropdownMenuItem(
                    text = { Text(stringResource(if (favourite) R.string.media_fav_remove else R.string.media_fav_add)) },
                    leadingIcon = { Icon(if (favourite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null) },
                    onClick = { menu = false; onFavourite() }
                )
                if (onAddToPlaylist != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.media_add_to_playlist_menu)) },
                    leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null) },
                    onClick = { menu = false; onAddToPlaylist() }
                )
                if (onEditTags != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.tags_edit)) },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                    onClick = { menu = false; onEditTags() }
                )
                if (removeFrom != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_remove_from, removeFrom.first)) },
                    leadingIcon = { Icon(Icons.Rounded.Close, null) },
                    onClick = { menu = false; removeFrom.second() }
                )
                if (onExtract != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.media_extract)) },
                    leadingIcon = { Icon(Icons.Rounded.Folder, null) },
                    onClick = { menu = false; onExtract() }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.media_delete), color = cs.error) },
                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = cs.error) },
                    onClick = { menu = false; onDelete() }
                )
            }
        }
    }
}

/** One row of the Folders / Artists / Albums list. */
@Composable
private fun GroupRow(g: AudioGroup, mode: BrowseMode, video: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val name = when (g.marker) {
        GroupMarker.ROOT -> stringResource(R.string.media_root_folder)
        GroupMarker.UNKNOWN -> stringResource(if (mode == BrowseMode.ALBUMS) R.string.media_unknown_album else R.string.audio_unknown_artist)
        null -> g.name
    }
    val icon = when (mode) {
        BrowseMode.FOLDERS -> Icons.Rounded.Folder
        BrowseMode.ARTISTS -> Icons.Rounded.Person
        BrowseMode.ALBUMS -> Icons.Rounded.Album
    }
    val count = pluralStringResource(if (video) R.plurals.media_group_videos else R.plurals.media_group_tracks, g.trackCount, g.trackCount)
    Row(
        modifier.fillMaxWidth().mediaClickable(shape, false, onClick, onClick).padding(start = 8.dp, top = 6.dp, bottom = 6.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = cs.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(g.secondary, count).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Header of an open group: Back, its name, Play all and Shuffle. Plain buttons, so the D-pad reaches each in order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupHeader(group: AudioGroup, mode: BrowseMode?, onBack: () -> Unit, backFocus: FocusRequester, onPlayAll: () -> Unit, onShuffle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val name = when (group.marker) {
        GroupMarker.ROOT -> stringResource(R.string.media_root_folder)
        GroupMarker.UNKNOWN -> stringResource(if (mode == BrowseMode.ALBUMS) R.string.media_unknown_album else R.string.audio_unknown_artist)
        null -> group.name
    }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.Center
    ) {
        val source = remember { MutableInteractionSource() }
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterVertically).focusRequester(backFocus).focusRing(source, CircleShape), interactionSource = source) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.page_back))
        }
        Text(
            name, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterVertically).widthIn(max = 280.dp)
        )
        TextButton(onClick = onPlayAll, modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically)) {
            Icon(Icons.Rounded.PlayArrow, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.media_play_all))
        }
        TextButton(onClick = onShuffle, modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically)) {
            Icon(Icons.Rounded.Shuffle, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.media_shuffle))
        }
    }
}

/** Play all (and for videos Shuffle and Play as audio) and Download all for the open playlist; every control is a plain button, so the D-pad reaches it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaylistActionsRow(
    rows: List<PlaylistRow>,
    toDownload: List<com.abhinavxt.debforge.data.playback.PlaylistEntry.YouTube>,
    running: Boolean,
    onPlayAll: () -> Unit,
    onShuffle: (() -> Unit)?,
    onPlayAsAudio: (() -> Unit)?,
    onDownloadAll: (List<com.abhinavxt.debforge.data.playback.PlaylistEntry.YouTube>) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val hasStreams = rows.any { it is PlaylistRow.YouTube }
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Column(Modifier.align(Alignment.CenterVertically)) {
            TextButton(onClick = onPlayAll, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.PlayArrow, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (onShuffle != null) R.string.action_play else R.string.media_play_all))
            }
            // A video playlist plays as video; the hint is for Audio, where Play all turns videos into audio.
            if (hasStreams && onPlayAsAudio == null) Text(
                stringResource(R.string.media_play_all_hint), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
        if (onShuffle != null) TextButton(onClick = onShuffle, modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically)) {
            Icon(Icons.Rounded.Shuffle, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.media_shuffle))
        }
        if (onPlayAsAudio != null) TextButton(onClick = onPlayAsAudio, modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically)) {
            Icon(Icons.Rounded.MusicNote, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.media_play_as_audio))
        }
        if (toDownload.isNotEmpty()) TextButton(
            onClick = { onDownloadAll(toDownload) }, enabled = !running, modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically)
        ) {
            Icon(Icons.Rounded.Download, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.sheet_download_all, toDownload.size))
        }
    }
}

/** A YouTube item of a playlist: thumbnail, title, channel, a Stream badge (unless downloaded) and its audio or video mode. */
@Composable
private fun YouTubeRow(
    row: PlaylistRow.YouTube,
    playing: Boolean,
    modifier: Modifier,
    playlistName: String,
    onClick: () -> Unit,
    onPlayAudio: () -> Unit,
    onDownload: (() -> Unit)?,
    onRemove: () -> Unit,
    onPlayVideo: (() -> Unit)? = null,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    dragHandle: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    var menu by remember { mutableStateOf(false) }
    val rowFocus = remember { FocusRequester() }
    val menuFocus = remember { FocusRequester() }
    val video = row.entry.mode == com.abhinavxt.debforge.data.playback.YouTubeMode.VIDEO
    Row(
        modifier.fillMaxWidth()
            .background(if (playing) cs.primaryContainer.copy(alpha = 0.3f) else Color.Transparent, shape)
            .focusRequester(rowFocus)
            .focusProperties { right = menuFocus }
            .mediaClickable(shape, false, onClick, {})
            .padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(width = 100.dp, height = 56.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHigh)) {
            AsyncImage(row.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (playing) Box(Modifier.fillMaxSize().background(cs.primary.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.GraphicEq, stringResource(R.string.media_playing), tint = cs.onPrimary)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.title, style = MaterialTheme.typography.titleMedium, color = if (playing) cs.primary else cs.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (video) Icons.Rounded.Videocam else Icons.Rounded.MusicNote,
                    stringResource(if (video) R.string.media_yt_mode_video else R.string.media_yt_mode_audio),
                    tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp)
                )
                row.channel?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 4.dp, end = 8.dp).weight(1f, fill = false)
                    )
                }
                if (row.isDownloaded) Icon(
                    Icons.Rounded.CheckCircle, stringResource(R.string.media_yt_downloaded), tint = cs.primary,
                    modifier = Modifier.padding(start = 4.dp).size(16.dp)
                ) else Text(
                    stringResource(R.string.media_stream_badge), style = MaterialTheme.typography.labelSmall,
                    color = cs.onSecondaryContainer,
                    modifier = Modifier.padding(start = 4.dp).background(cs.secondaryContainer, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
        dragHandle?.invoke()
        Box {
            val menuSource = remember { MutableInteractionSource() }
            IconButton(
                onClick = { menu = true },
                modifier = Modifier.focusRequester(menuFocus).focusProperties { left = rowFocus }.focusRing(menuSource, CircleShape),
                interactionSource = menuSource
            ) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.media_more)) }
            DropdownMenu(menu, { menu = false }) {
                if (onPlayVideo != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_play)) },
                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) },
                    onClick = { menu = false; onPlayVideo() }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(if (video || onPlayVideo != null) R.string.media_play_as_audio else R.string.action_play)) },
                    leadingIcon = { Icon(Icons.Rounded.MusicNote, null) },
                    onClick = { menu = false; onPlayAudio() }
                )
                if (onDownload != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_download)) },
                    leadingIcon = { Icon(Icons.Rounded.Download, null) },
                    onClick = { menu = false; onDownload() }
                )
                MoveItems(onMoveUp, onMoveDown) { menu = false }
                // Removes the item from this playlist only; downloaded files are never touched here.
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_remove_from, playlistName)) },
                    leadingIcon = { Icon(Icons.Rounded.Close, null) },
                    onClick = { menu = false; onRemove() }
                )
            }
        }
    }
}

/** "Move up" / "Move down" of a playlist row's menu: how a remote (or a screen reader) reorders. */
@Composable
private fun MoveItems(onUp: (() -> Unit)?, onDown: (() -> Unit)?, close: () -> Unit) {
    if (onUp != null) DropdownMenuItem(
        text = { Text(stringResource(R.string.queue_move_up)) },
        leadingIcon = { Icon(Icons.Rounded.ArrowUpward, null) },
        onClick = { close(); onUp() }
    )
    if (onDown != null) DropdownMenuItem(
        text = { Text(stringResource(R.string.queue_move_down)) },
        leadingIcon = { Icon(Icons.Rounded.ArrowDownward, null) },
        onClick = { close(); onDown() }
    )
}

@Composable
private fun isTelevision(): Boolean =
    androidx.compose.ui.platform.LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK ==
        android.content.res.Configuration.UI_MODE_TYPE_TELEVISION

// --- previews ---------------------------------------------------------------

private fun fake(id: String, name: String, size: Long, title: String? = null, artist: String? = null) = DownloadEntity(
    id = id, provider = ProviderId.REAL_DEBRID, filename = name, sourceRef = "", downloadUrl = "", host = "",
    filesize = size, chunksAllowed = 1, state = DownloadState.COMPLETED, title = title, artist = artist
)

private val previewRows = listOf(
    fake("1", "Sintel.2010.1080p.BluRay.mkv", 145_000_000),
    fake("2", "Big.Buck.Bunny.720p.mp4", 98_000_000),
    fake("3", "a.m4a", 6_400_000, "Night Drive", "Kavinsky"),
    fake("4", "b.opus", 4_100_000, "Slow Morning", "Ambient Club"),
    fake("5", "manual.pdf", 2_300_000)
)

private fun previewState(kind: FileKind, empty: Boolean = false, query: String = "") = MediaUiState(
    shown = if (empty) emptyMap() else previewRows.groupBy { com.abhinavxt.debforge.domain.kindOf(it.filename) },
    totalCount = if (empty) 0 else previewRows.size,
    kind = kind, query = query, active = ActiveSummary(2, 34)
)

@Composable
private fun PreviewHost(s: MediaUiState, playingId: String? = null) = DebforgeTheme {
    MediaContent(s, playingId, {}, {}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {})
}

@Preview(showBackground = true, heightDp = 700) @Composable private fun VideoPreview() = PreviewHost(previewState(FileKind.Video))
@Preview(showBackground = true, heightDp = 700) @Composable private fun AudioPreview() = PreviewHost(previewState(FileKind.Audio), "3")
@Preview(showBackground = true, heightDp = 700) @Composable private fun FilesPreview() = PreviewHost(previewState(FileKind.File))
@Preview(showBackground = true, heightDp = 700) @Composable private fun EmptyPreview() = PreviewHost(previewState(FileKind.Video, empty = true))

@Composable
private fun ListPickRow(label: String, picked: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    ListItem(
        headlineContent = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = if (picked) ({ Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) }) else null,
        modifier = Modifier.focusRing(source, RoundedCornerShape(12.dp)).clickable(source, null, onClick = onClick)
    )
}

internal enum class EmptyMessage { NO_MATCH, EMPTY_LIST, NOTHING }

/** What an empty Media view says: "no matches" only for a search; a playlist invites adding to it. */
internal fun emptyMessage(query: String, kind: FileKind, list: String?) = when {
    query.isNotBlank() -> EmptyMessage.NO_MATCH
    kind != FileKind.File && list != null && browseModeOf(list) == null -> EmptyMessage.EMPTY_LIST
    else -> EmptyMessage.NOTHING
}
