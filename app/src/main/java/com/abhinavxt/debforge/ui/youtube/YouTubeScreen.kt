@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.ui.browse.playExternally
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.toggleableState
import com.abhinavxt.debforge.domain.ChannelTab
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.isMixListId
import com.abhinavxt.debforge.download.youtube.PlaylistVideoStatus
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import com.abhinavxt.debforge.ui.components.channelLink
import com.abhinavxt.debforge.ui.components.dpadEscape
import com.abhinavxt.debforge.ui.components.rememberCursorField
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.abhinavxt.debforge.domain.YouTubeSubtitle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.abhinavxt.debforge.data.subscriptions.NewFeedItem
import kotlinx.coroutines.launch
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.Container
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.FormatChoice
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.ResultKind
import com.abhinavxt.debforge.domain.YouTubeFilters
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.ui.player.focusRing
import com.abhinavxt.debforge.ui.player.rememberSwipeDown
import com.abhinavxt.debforge.ui.player.swipeDownToDismiss
import com.abhinavxt.debforge.ui.components.HeaderNavActions
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.ScreenHeader

private val FieldShape = CircleShape

const val SEG_YOUTUBE = 0
/** Set while the browser sits under Discover's top block, so its address bar slides away with it. */
internal val LocalDiscoverTopBar = androidx.compose.runtime.staticCompositionLocalOf<DiscoverTopBar?> { null }

const val SEG_PODCASTS = 1
const val SEG_WEB = 2

/** A restored segment that no longer exists (Movies & TV moved to Search) opens YouTube. */
internal fun knownSegment(segment: Int): Int = if (segment in SEG_YOUTUBE..SEG_WEB) segment else SEG_YOUTUBE

/** The segment to restore when a channel page closes: the one remembered when it opened, else the one showing now. */
internal fun segmentAfterChannel(remembered: Int?, current: Int): Int = remembered ?: current

/** The segment to remember as a channel opens: a channel opened from a channel keeps the first one. */
internal fun segmentBeforeChannel(remembered: Int?, current: Int): Int = remembered ?: current

@Composable
fun YouTubeScreen(
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit,
    activeDownloads: Int,
    modifier: Modifier = Modifier,
    playingId: String? = null,
    /** Which part is showing: [SEG_YOUTUBE], [SEG_PODCASTS] or [SEG_WEB]; held by the caller so it can be opened on Web. */
    segment: Int = SEG_YOUTUBE,
    onSegment: (Int) -> Unit = {},
    /** The in-app browser, shown in the Web segment. */
    web: @Composable () -> Unit = {},
    viewModel: YouTubeViewModel = hiltViewModel()
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val podcasts = segment == SEG_PODCASTS
    // Back steps out of a preview (to its search results, if any) or a search before it leaves the tab.
    androidx.activity.compose.BackHandler(segment == SEG_YOUTUBE && ui !is YouTubeUi.Empty, viewModel::reset)
    val input by viewModel.input.collectAsStateWithLifecycle()
    val trending by viewModel.trending.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val showNewFeed by viewModel.showNewFeed.collectAsStateWithLifecycle()
    val newItems = viewModel.newItems.collectAsStateWithLifecycle().value.takeIf { showNewFeed }.orEmpty()
    val caughtUp = viewModel.caughtUp.collectAsStateWithLifecycle().value && showNewFeed
    val followedUrls by viewModel.followedUrls.collectAsStateWithLifecycle()
    val followBusy by viewModel.followBusy.collectAsStateWithLifecycle()
    val followedSubs by viewModel.followedSubs.collectAsStateWithLifecycle()
    var filtersFor by remember { mutableStateOf<String?>(null) }
    followedSubs[filtersFor]?.let { sub ->
        ChannelFiltersDialog(sub, { s, mn, mx, w -> viewModel.setChannelFilters(sub.id, s, mn, mx, w) }, { filtersFor = null })
    }
    var channelsOpen by remember { mutableStateOf(false) }
    // Collected only while open: the list query re-runs on every feed write during a check.
    if (channelsOpen) {
        val channels by viewModel.channels.collectAsStateWithLifecycle()
        val channelSort by viewModel.channelSort.collectAsStateWithLifecycle()
        FollowedChannelsDialog(channels, channelSort, viewModel::setChannelSort, viewModel::setChannelPinned, viewModel::openChannel, { channelsOpen = false })
    }
    var observedOpen by remember { mutableStateOf(false) }
    if (observedOpen) ObservedSourcesHost({ observedOpen = false })
    val autoDownloadUrls by viewModel.autoDownloadUrls.collectAsStateWithLifecycle()
    val observeBusy by viewModel.observeBusy.collectAsStateWithLifecycle()
    var observeAsk by remember { mutableStateOf<ObserveAsk?>(null) }
    var observeAlso by remember { mutableStateOf<ObserveForm?>(null) }
    var observeStop by remember { mutableStateOf<ObserveAsk?>(null) }
    val playlistUi = ui as? YouTubeUi.Playlist
    val observedPlaylistSub = playlistUi?.let { viewModel.playlistKey(it.listId) }?.let { followedSubs[it] }
    observeAsk?.let { ask ->
        ObserveDialog(
            title = stringResource(if (ask.on) R.string.yt_observe_edit_title else R.string.yt_observe_title),
            source = ask.name, initial = ask.form, playlist = ask.channelUrl == null,
            confirmLabel = stringResource(if (ask.on) R.string.action_save else R.string.yt_observe_start),
            onConfirm = { form ->
                observeAsk = null
                if (ask.channelUrl != null) viewModel.observeChannel(ask.channelUrl, form)
                else if ((playlistUi?.items?.count { !it.unavailable } ?: 0) > 0) observeAlso = form
                else viewModel.observePlaylist(form, alsoDownload = false)
            },
            onDismiss = { observeAsk = null },
            onTurnOff = if (ask.on) ({ observeAsk = null; observeStop = ask }) else null,
        )
    }
    observeAlso?.let { form ->
        ObserveAlsoDialog(
            count = playlistUi?.let { alsoDownloadCount(it.total, it.items.size, it.hasMore) },
            onAnswer = { also -> observeAlso = null; viewModel.observePlaylist(form, also) },
            onDismiss = { observeAlso = null },
        )
    }
    observeStop?.let { ask ->
        ObserveStopDialog(ask.name, playlist = ask.channelUrl == null, onConfirm = {
            observeStop = null
            followedSubs[ask.subUrl]?.let { viewModel.stopObserving(it.id) }
        }, onDismiss = { observeStop = null })
    }
    val hasChannels = remember(followedSubs) { followedSubs.values.any { it.kind == com.abhinavxt.debforge.data.subscriptions.SubscriptionKind.YT_CHANNEL } }
    val canonicalByPage by viewModel.canonicalByPage.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    // Android only lets the focused window read the clipboard, so read when focus arrives, and again on tapping Paste.
    var clip by remember { mutableStateOf<String?>(null) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (focused) clip = peekClipLink(context) }
    val scope = rememberCoroutineScope()
    val folderPrompt by viewModel.folderPrompt.collectAsStateWithLifecycle()
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) viewModel.dismissFolderPrompt()
        else {
            runCatching { com.abhinavxt.debforge.download.StorageAccess.rememberPickedFolder(context, uri, null) }
            viewModel.setFolder(uri.toString())
        }
    }
    if (folderPrompt) {
        com.abhinavxt.debforge.ui.browse.AllFilesAccessDialog(
            onPickFolder = { pickFolder.launch(null) },
            onUseAppStorage = { viewModel.setFolder(com.abhinavxt.debforge.download.StorageAccess.appStorageDir(context)) },
            onDismiss = viewModel::dismissFolderPrompt,
        )
    }
    val msgNoLink = stringResource(R.string.yt_paste_none)
    val msgQueued = stringResource(R.string.yt_queued)
    val msgAlready = stringResource(R.string.yt_already_queued)
    val msgFailed = stringResource(R.string.yt_err_queue)
    val msgNoSubtitle = stringResource(R.string.yt_queued_no_subtitle)
    val msgSubtitleAdded = stringResource(R.string.yt_subtitle_added)
    val msgFollowFailed = stringResource(R.string.yt_follow_failed)
    val msgObserveFailed = stringResource(R.string.yt_observe_failed)
    val msgQueueAdded = stringResource(R.string.yt_queue_added)
    val msgQueueAlready = stringResource(R.string.yt_queue_already)
    val viewDownloads = stringResource(R.string.yt_view_downloads)

    val videoLauncher = com.abhinavxt.debforge.player.rememberVideoLauncher()
    val msgNoPlayer = stringResource(R.string.msg_no_player)
    LaunchedEffect(Unit) {
        viewModel.playRequests.collect {
            if (!it.external) videoLauncher.open(context, it.request, video = it.video)
            else if (!context.playExternally(it.request)) {
                snackbar.currentSnackbarData?.dismiss()
                launch { snackbar.showSnackbar(msgNoPlayer) }
            }
        }
    }
    val streamingUrl by viewModel.streamingUrl.collectAsStateWithLifecycle()
    // A tapped result still resolving: Back (registered after the one above, so it wins) and leaving the tab drop it.
    androidx.activity.compose.BackHandler(streamingUrl != null, viewModel::cancelStart)
    androidx.activity.compose.BackHandler((ui as? YouTubeUi.Playlist)?.starting == true, viewModel::cancelStart)
    val activity = remember(context) {
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? android.app.Activity }
    }
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) viewModel.cancelStart() } }
    val ask by viewModel.ask.collectAsStateWithLifecycle()
    ask?.let { a ->
        PlayQualitySheet(a.choices, a.selected, viewModel::askMode, viewModel::askSelect, viewModel::askPlay, viewModel::askDismiss)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            val queuedOk = e == YouTubeEvent.QUEUED || e == YouTubeEvent.SUBTITLE_ADDED || (e is YouTubeEvent.BatchDone && e.added > 0)
            snackbar.currentSnackbarData?.dismiss()
            val res = context.resources
            val r = snackbar.showSnackbar(
                message = when (e) {
                    YouTubeEvent.QUEUED -> msgQueued
                    YouTubeEvent.ALREADY_QUEUED -> msgAlready
                    YouTubeEvent.QUEUE_FAILED -> msgFailed
                    YouTubeEvent.QUEUED_NO_SUBTITLE -> msgNoSubtitle
                    YouTubeEvent.SUBTITLE_ADDED -> msgSubtitleAdded
                    YouTubeEvent.FollowFailed -> msgFollowFailed
                    YouTubeEvent.ObserveFailed -> msgObserveFailed
                    YouTubeEvent.AddedToPlayQueue -> msgQueueAdded
                    YouTubeEvent.AlreadyInPlayQueue -> msgQueueAlready
                    YouTubeEvent.PlayCapped -> res.getString(R.string.yt_playlist_play_capped, PLAY_CAP)
                    is YouTubeEvent.PlayPartial -> res.getQuantityString(R.plurals.yt_playlist_play_partial, e.loaded, e.loaded)
                    is YouTubeEvent.StreamFailed -> res.getString(errorText(e.kind))
                    is YouTubeEvent.PlaylistAdd -> res.getString(playlistAddMessage(e.result, e.mode), e.listName)
                    is YouTubeEvent.BatchDone -> listOfNotNull(
                        e.added.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.yt_batch_added, it, it) },
                        e.already.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.yt_batch_already, it, it) },
                        e.failed.takeIf { it > 0 }?.let { res.getQuantityString(R.plurals.yt_batch_failed, it, it) },
                    ).joinToString(" · ")
                },
                actionLabel = if (e == YouTubeEvent.QUEUE_FAILED || e == YouTubeEvent.FollowFailed || e == YouTubeEvent.ObserveFailed || e is YouTubeEvent.StreamFailed || e is YouTubeEvent.PlaylistAdd || e == YouTubeEvent.AddedToPlayQueue || e == YouTubeEvent.AlreadyInPlayQueue || e == YouTubeEvent.PlayCapped || e is YouTubeEvent.PlayPartial) null else viewDownloads,
                duration = if (queuedOk) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (r == SnackbarResult.ActionPerformed) onOpenDownloads()
        }
    }

    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var addRequest by remember { mutableStateOf<AddToPlaylistRequest?>(null) }
    var addLists by remember { mutableStateOf<List<com.abhinavxt.debforge.data.playback.Playlist>>(emptyList()) }
    val openAdd = remember<(AddToPlaylistRequest) -> Unit> { { req -> focusManager.clearFocus(); scope.launch { addLists = viewModel.playlists(); addRequest = req } } }
    addRequest?.let { req ->
        YouTubeAddToPlaylistFlow(
            req, addLists,
            onAdd = { id, mode -> viewModel.addToPlaylist(req, id, mode); addRequest = null },
            onCreate = { name, mode -> viewModel.addToNewPlaylist(req, name, mode); addRequest = null },
            onDismiss = { addRequest = null },
        )
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalAddToPlaylist provides openAdd) {
    Box(modifier.fillMaxSize()) {
        val bar = remember { DiscoverTopBar() }
        bar.scope = androidx.compose.runtime.rememberCoroutineScope()
        bar.snapPx = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
        bar.enabled = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Touch
        // Fully shown again after a segment or screen change.
        LaunchedEffect(segment, ui::class) { bar.reset() }
        // The status-bar inset stays outside the sliding block (and is consumed here, so the header adds none of its own).
        Column(Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.Companion.systemBars.only(androidx.compose.foundation.layout.WindowInsetsSides.Top + androidx.compose.foundation.layout.WindowInsetsSides.Horizontal)).clipToBounds().nestedScroll(bar.connection)) {
            Column(Modifier.slideAway(bar).onFocusChanged { if (it.hasFocus) bar.reset() }) {
            ScreenHeader(stringResource(R.string.yt_title), subtitle = stringResource(R.string.yt_subtitle)) {
                if (segment == SEG_YOUTUBE) IconButton(onClick = { observedOpen = true }) {
                    Icon(Icons.Rounded.Autorenew, contentDescription = stringResource(R.string.yt_observe_sources_title))
                }
                HeaderNavActions(onOpenSettings, onOpenDownloads = onOpenDownloads, activeCount = activeDownloads)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf("YouTube", stringResource(R.string.podcasts_chip), stringResource(R.string.discover_web)).forEachIndexed { i, label ->
                    SegmentedButton(
                        selected = segment == i,
                        onClick = { onSegment(i) },
                        shape = SegmentedButtonDefaults.itemShape(i, 3),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text(label, maxLines = 1) }
                }
            }
            }
            if (segment == SEG_WEB) Box(Modifier.weight(1f).fillMaxWidth()) { CompositionLocalProvider(LocalDiscoverTopBar provides bar) { web() } }
            else if (podcasts) Box(Modifier.weight(1f).fillMaxWidth()) {
                com.abhinavxt.debforge.ui.media.PodcastsPane(playingId, tell = { m -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(m) } })
            } else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                YouTubeContent(
                    ui = ui,
                    input = input,
                    clipLink = clip,
                    onInput = viewModel::setInput,
                    onSubmit = viewModel::submit,
                    onPaste = {
                        clip = readClipLink(context)
                        val link = clip
                        if (link != null) viewModel.submit(link)
                        else scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msgNoLink) }
                    },
                    onPick = viewModel::pick,
                    onOpenRelated = viewModel::openRelated,
                    onOpenPlaylist = viewModel::openPlaylistOfVideo,
                    onAddToQueue = viewModel::addToQueue,
                    onClosePreview = viewModel::closePreview,
                    onReset = viewModel::reset,
                    onRetry = viewModel::retry,
                    onMode = viewModel::selectMode,
                    onSelect = viewModel::select,
                    onDownload = viewModel::download,
                    onPlay = viewModel::play,
                    onDownloadResult = viewModel::downloadResult,
                    streamingUrl = streamingUrl,
                    onSubtitle = viewModel::selectSubtitle,
                    playlistActions = PlaylistActions(
                        onToggle = viewModel::togglePlaylistItem, onLongPress = viewModel::longPressPlaylistItem,
                        onSelectAll = viewModel::selectAllPlaylist, onInvert = viewModel::invertPlaylistSelection,
                        onBetween = viewModel::selectPlaylistBetween, onQuality = viewModel::setPlaylistQuality,
                        onAudioOnly = viewModel::setPlaylistAudioOnly, onFolder = viewModel::setPlaylistFolder,
                        onLoadMore = viewModel::loadMorePlaylist, onLoadAll = viewModel::loadAllPlaylist,
                        onCancelLoad = viewModel::cancelLoadAll, onDownload = viewModel::downloadPlaylist, onPlay = viewModel::playPlaylist,
                        onCancelBatch = viewModel::cancelBatch,
                        observing = observedPlaylistSub != null, observeBusy = observeBusy,
                        onObserve = { on ->
                            val p = playlistUi
                            if (p != null) {
                                val key = viewModel.playlistKey(p.listId).orEmpty()
                                val sub = observedPlaylistSub
                                if (on) observeAsk = ObserveAsk(p.title, observeFormForPlaylist(p.audioOnly, p.quality, p.toFolder), null, false, key)
                                else if (sub != null) observeStop = ObserveAsk(sub.title, observeFormOf(sub), null, true, key)
                            }
                        },
                    ),
                    onLoadMore = viewModel::loadMore,
                    onFilters = viewModel::setFilters,
                    onChannelTab = viewModel::selectChannelTab,
                    resultsList = viewModel.resultsList,
                    trending = trending,
                    recent = recent,
                    onRemoveRecent = viewModel::removeRecent,
                    onClearRecent = viewModel::clearRecent,
                    onChannel = viewModel::openChannel,
                    onLoadTrending = viewModel::loadTrending,
                    newItems = newItems,
                    onNew = viewModel::openNew,
                    onMarkAllSeen = viewModel::markAllSeen,
                    caughtUp = caughtUp,
                    onDismissNew = viewModel::dismissNew,
                    followedUrls = followedUrls,
                    followBusy = followBusy,
                    canonicalByPage = canonicalByPage,
                    onToggleFollow = viewModel::toggleFollow,
                    onEditFilters = { filtersFor = it },
                    autoDownloadUrls = autoDownloadUrls,
                    onAutoDownload = { pageUrl, canonical, name ->
                        val sub = canonical?.let { followedSubs[it] }
                        val on = sub != null && sub.autoDownload != com.abhinavxt.debforge.data.subscriptions.AutoDownload.OFF
                        observeAsk = ObserveAsk(name, observeFormForChannel(sub), pageUrl, on, canonical.orEmpty())
                    },
                    hasChannels = hasChannels,
                    onOpenChannels = { channelsOpen = true },
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = if (ui is YouTubeUi.Preview || ui is YouTubeUi.Playlist) 88.dp else 16.dp))
    }
    }
}

private var peekedStamp = -1L
private var peekedLink: String? = null

/** On focus: the description is readable without Android's "pasted from clipboard" notice; the content is read once per new clip. */
private fun peekClipLink(context: Context): String? = runCatching {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val desc = cm.primaryClipDescription ?: return@runCatching null
    if (!desc.hasMimeType("text/*")) return@runCatching null
    if (android.os.Build.VERSION.SDK_INT >= 33 && desc.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE) == true) return@runCatching null
    if (desc.timestamp != peekedStamp) {
        peekedLink = readClipLink(context)
        peekedStamp = desc.timestamp
    }
    peekedLink
}.getOrNull()

private fun readClipLink(context: Context): String? = runCatching {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        ?.takeIf { looksLikeYouTube(it) }
}.getOrNull()

@Composable
internal fun YouTubeContent(
    ui: YouTubeUi,
    input: String,
    clipLink: String?,
    onInput: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPaste: () -> Unit,
    onPick: (YouTubeSearchResult) -> Unit,
    onReset: () -> Unit,
    onRetry: () -> Unit,
    onMode: (Boolean) -> Unit,
    onSelect: (FormatChoice) -> Unit,
    onDownload: () -> Unit,
    onSubtitle: (YouTubeSubtitle?) -> Unit,
    playlistActions: PlaylistActions = PlaylistActions(),
    onLoadMore: () -> Unit,
    onFilters: (YouTubeFilters) -> Unit = {},
    onChannelTab: (ChannelTab) -> Unit = {},
    resultsList: LazyListState = rememberLazyListState(),
    trending: List<YouTubeSearchResult> = emptyList(),
    recent: List<String> = emptyList(),
    onRemoveRecent: (String) -> Unit = {},
    onClearRecent: () -> Unit = {},
    onChannel: (name: String, url: String) -> Unit = { _, _ -> },
    onLoadTrending: () -> Unit = {},
    onPlay: () -> Unit = {},
    onDownloadResult: (YouTubeSearchResult) -> Unit = {},
    streamingUrl: String? = null,
    newItems: List<NewFeedItem> = emptyList(),
    onNew: (NewFeedItem) -> Unit = {},
    onMarkAllSeen: () -> Unit = {},
    caughtUp: Boolean = false,
    onDismissNew: (NewFeedItem) -> Unit = {},
    followedUrls: Set<String> = emptySet(),
    followBusy: String? = null,
    canonicalByPage: Map<String, String> = emptyMap(),
    onToggleFollow: (String) -> Unit = {},
    onEditFilters: (String) -> Unit = {},
    autoDownloadUrls: Set<String> = emptySet(),
    onAutoDownload: (pageUrl: String, canonical: String?, name: String) -> Unit = { _, _, _ -> },
    hasChannels: Boolean = false,
    onOpenChannels: () -> Unit = {},
    onOpenRelated: (YouTubeSearchResult) -> Unit = {},
    onAddToQueue: (YouTubeSearchResult) -> Unit = {},
    onClosePreview: () -> Unit = {},
    onOpenPlaylist: () -> Unit = {},
) {
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val landscapeWide = cfg.screenWidthDp > cfg.screenHeightDp && cfg.screenWidthDp >= 600
    // Held out here: the field is rebuilt in a different place when the page changes, which would reset its own state.
    val recentDismissed = rememberSaveable { mutableStateOf(false) }
    CompositionLocalProvider(LocalRecentDismissed provides recentDismissed) {
    AnimatedContent(
        ui,
        contentKey = { it::class },
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "youtube-state",
        modifier = Modifier.widthIn(max = when {
            ui is YouTubeUi.Preview && landscapeWide -> 1100.dp // the preview splits into two panes when wide
            (ui is YouTubeUi.Results || ui is YouTubeUi.Empty) && cfg.smallestScreenWidthDp >= 600 -> 1280.dp // tablets: result lists use the width in columns
            else -> 640.dp
        }),
    ) { state ->
        when (state) {
            YouTubeUi.Empty -> EmptyState(input, clipLink, onInput, onSubmit, onPaste, trending, recent, onRemoveRecent, onClearRecent, onPick, onChannel, onLoadTrending, onDownloadResult, onAddToQueue, streamingUrl, newItems, onNew, onMarkAllSeen, caughtUp, onDismissNew, hasChannels, onOpenChannels)
            YouTubeUi.Resolving -> Skeleton()
            is YouTubeUi.Results -> ResultsState(state, input, onInput, onSubmit, onPaste, onPick, onChannel, onLoadMore, onFilters, onChannelTab, recent, onRemoveRecent, onClearRecent, resultsList, onDownloadResult, onAddToQueue, streamingUrl, followedUrls, followBusy, canonicalByPage, onToggleFollow, onEditFilters, autoDownloadUrls, onAutoDownload)
            is YouTubeUi.Preview -> PreviewState(state, onReset, onMode, onSelect, onSubtitle, onDownload, onPlay, onChannel, onOpenRelated, onAddToQueue, onClosePreview, onOpenPlaylist)
            is YouTubeUi.Playlist -> PlaylistState(state, onReset, playlistActions, onChannel)
            is YouTubeUi.Error -> MessageState(
                icon = Icons.Rounded.ErrorOutline,
                title = stringResource(errorTitle(state.kind, state.search, state.channel)),
                body = stringResource(errorText(state.kind)),
                tone = MaterialTheme.colorScheme.error,
                action = {
                    Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_retry)) }
                    TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_another_link)) }
                },
            )
        }
    }
    }
}

internal fun errorTitle(k: YouTubeErrorKind, search: Boolean = false, channel: Boolean = false) = when {
    k == YouTubeErrorKind.NOT_LINK -> R.string.yt_err_not_link_title
    k == YouTubeErrorKind.PLAYLIST -> R.string.yt_err_playlist_title
    channel -> R.string.yt_err_channel_title
    search -> R.string.yt_err_search_title
    else -> R.string.yt_err_title
}

private fun errorText(k: YouTubeErrorKind) = when (k) {
    YouTubeErrorKind.NOT_LINK -> R.string.yt_err_not_link
    YouTubeErrorKind.PLAYLIST -> R.string.yt_err_playlist
    YouTubeErrorKind.SIGN_IN -> R.string.yt_err_sign_in
    YouTubeErrorKind.UNAVAILABLE -> R.string.yt_err_unavailable
    YouTubeErrorKind.NETWORK -> R.string.yt_err_network
    YouTubeErrorKind.BLOCKED -> R.string.yt_err_blocked
    YouTubeErrorKind.GENERIC -> R.string.yt_err_generic
}

private val LocalRecentDismissed = staticCompositionLocalOf { mutableStateOf(false) }

/** The search field with the recent searches dropping down under it while focus is anywhere in this group (field or list). */
@Composable
private fun FieldWithRecent(
    input: String,
    onInput: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPaste: () -> Unit,
    focus: FocusRequester,
    recent: List<String>,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    down: FocusRequester = FocusRequester.Default,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var groupFocused by remember { mutableStateOf(false) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val matches = remember(recent, input) { if (input.isBlank()) recent else recent.filter { it.contains(input, ignoreCase = true) } }
    // Set on submit and kept (saveable, so it outlives the lazy item leaving composition) until the user types or
    // touches the field again (focus is not a signal: it drops and returns when the results replace the page). Focus is
    // never cleared on submit: that would let the Enter key-up click the next control.
    var dismissed by LocalRecentDismissed.current
    // The field is rebuilt (and the keyboard follows its focus back up) when the results replace the page.
    LaunchedEffect(dismissed) { if (dismissed) { keyboard?.hide(); kotlinx.coroutines.delay(150); keyboard?.hide() } }
    val showRecent = groupFocused && !dismissed && matches.isNotEmpty()
    androidx.activity.compose.BackHandler(showRecent) { focusManager.clearFocus() }
    val submit: (String) -> Unit = { dismissed = true; keyboard?.hide(); onSubmit(it) }
    Column(
        Modifier.onFocusChanged { groupFocused = it.hasFocus }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (e.changes.any { it.pressed }) dismissed = false
                    }
                }
            },
    ) {
        LinkOrSearchField(input, { dismissed = false; onInput(it) }, submit, onPaste, focus, if (showRecent) FocusRequester.Default else down)
        if (showRecent) {
            RecentSearches(matches, onRun = { keyboard?.hide(); focusManager.clearFocus(); onSubmit(it) }, onRemove = onRemoveRecent, onClear = onClearRecent)
        }
    }
}

@Composable
private fun LinkOrSearchField(
    input: String,
    onInput: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPaste: () -> Unit,
    focus: FocusRequester,
    down: FocusRequester = FocusRequester.Default,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val (field, setField) = rememberCursorField(input)
    TextField(
        value = field,
        onValueChange = { setField(it); if (it.text != input) onInput(it.text) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRequester(focus).focusProperties { this.down = down }.dpadEscape(field)
            // Hardware Enter submits on key up and is eaten whole, so the key up can't click a control focused meanwhile.
            .onPreviewKeyEvent { e ->
                if (e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp && input.isNotBlank()) onSubmit(input)
                true
            }
            .then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, FieldShape) else Modifier),
        interactionSource = source,
        placeholder = { Text(stringResource(R.string.yt_field_hint), maxLines = 1) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (input.isEmpty()) {
                TextButton(onClick = onPaste, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.yt_paste))
                }
            } else {
                IconButton(onClick = { onInput("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(if (YouTubeLinks.isSearchQuery(input)) R.string.yt_clear_search else R.string.yt_clear))
                }
            }
        },
        singleLine = true,
        shape = FieldShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { keyboard?.hide(); if (input.isNotBlank()) onSubmit(input) }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun ResultsState(
    r: YouTubeUi.Results,
    input: String,
    onInput: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPaste: () -> Unit,
    onPick: (YouTubeSearchResult) -> Unit,
    onChannel: (String, String) -> Unit,
    onLoadMore: () -> Unit,
    onFilters: (YouTubeFilters) -> Unit,
    onChannelTab: (ChannelTab) -> Unit,
    recent: List<String>,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    listState: LazyListState,
    onDownload: (YouTubeSearchResult) -> Unit,
    onAddToQueue: (YouTubeSearchResult) -> Unit,
    streamingUrl: String?,
    followedUrls: Set<String>,
    followBusy: String?,
    canonicalByPage: Map<String, String>,
    onToggleFollow: (String) -> Unit,
    onEditFilters: (String) -> Unit,
    autoDownloadUrls: Set<String>,
    onAutoDownload: (pageUrl: String, canonical: String?, name: String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val followFocus = remember { FocusRequester() }
    // D-pad: the screen it replaced held focus (the Skeleton, the field); keep it on this screen instead of letting it fall to the first tab.
    val keys = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    LaunchedEffect(Unit) { if (keys) runCatching { focus.requestFocus() } }
    val loadMore by rememberUpdatedState(onLoadMore)
    // Asks while the last rows are on screen. The effect restarts when the item count or the loading flag changes, so
    // it also fires again at the bottom after an empty or all-duplicate page. After a failed page the restart stays quiet
    // (no tight retry loop): the next scroll step near the end is the retry.
    val failed = r.moreFailed
    LaunchedEffect(listState, r.items.size, r.loadingMore, failed) {
        var first = true
        snapshotFlow { listState.layoutInfo.let { it.visibleItemsInfo.lastOrNull()?.index?.minus(it.totalItemsCount) } }
            .collect {
                val restart = first
                first = false
                if (it != null && it >= -5 && !(restart && failed)) loadMore()
            }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val cols = resultColumns(maxWidth - 32.dp)
    // Rows hold `cols` results, so a new column count moves every result to another row: keep the first visible result in view.
    val showFilters = r.channelUrl == null
    val chipFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val headers = 1 + (if (r.channelUrl != null || showFilters) 1 else 0) + (if (r.tabs.isNotEmpty()) 1 else 0) + (if (r.items.isEmpty() && !r.loadingMore) 1 else 0)
    val firstRow = remember { FocusRequester() }
    var lastCols by rememberSaveable { mutableIntStateOf(cols) }
    val anchor = remember { intArrayOf(-1) }
    if (cols != lastCols) {
        anchor[0] = (listState.firstVisibleItemIndex - headers).coerceAtLeast(0) * lastCols
        lastCols = cols
    }
    LaunchedEffect(cols) {
        if (anchor[0] >= 0) {
            val row = (anchor[0] / cols + headers).coerceAtMost((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
            anchor[0] = -1
            listState.scrollToItem(row)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { FieldWithRecent(input, onInput, onSubmit, onPaste, focus, recent, onRemoveRecent, onClearRecent, down = if (r.channelUrl != null) followFocus else chipFocus) }
        if (showFilters) item { SearchFilterRow(r.filters, onFilters, chipFocus) }
        if (r.channelUrl != null) {
            item {
                val channelUrl = r.channelUrl
                val canonical = com.abhinavxt.debforge.domain.YouTubeChannelLinks.canonicalUrl(channelUrl) ?: canonicalByPage[channelUrl]
                val following = canonical != null && canonical in followedUrls
                val followBusy = followBusy == channelUrl
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.query, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().semantics { heading() })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                        val btnMod = Modifier.heightIn(min = 48.dp).focusRequester(followFocus)
                            .focusProperties { down = if (r.tabs.isNotEmpty()) tabFocus else if (r.items.isEmpty()) FocusRequester.Default else firstRow }
                        val label: @Composable () -> Unit = {
                            if (followBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text(stringResource(if (following) R.string.yt_following else R.string.yt_follow))
                        }
                        if (following) OutlinedButton(onClick = { onToggleFollow(channelUrl) }, enabled = !followBusy, modifier = btnMod, content = { label() })
                        else Button(onClick = { onToggleFollow(channelUrl) }, enabled = !followBusy, modifier = btnMod, content = { label() })
                        val autoOn = canonical != null && canonical in autoDownloadUrls
                        // Until the channel's canonical url is known we can't tell whether auto-download is on, and saving would overwrite its settings.
                        TextButton(onClick = { onAutoDownload(channelUrl, canonical, r.query) }, enabled = !followBusy && canonical != null, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(if (autoOn) R.string.yt_observe_channel_on else R.string.yt_observe_channel), maxLines = 1)
                        }
                        if (following && canonical != null) TextButton(onClick = { onEditFilters(canonical) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_channel_filters)) }
                    }
                }
            }
        }
        if (r.channelUrl != null && r.tabs.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    r.tabs.forEachIndexed { i, tab ->
                        FilterChip(
                            selected = tab == r.tab,
                            onClick = { onChannelTab(tab) },
                            label = { Text(stringResource(channelTabLabel(tab))) },
                            modifier = Modifier.heightIn(min = 48.dp)
                                .then(if (tab == r.tab) Modifier.focusRequester(tabFocus) else Modifier)
                                .focusProperties { down = if (r.items.isEmpty()) FocusRequester.Default else firstRow },
                        )
                    }
                }
            }
        }
        if (r.items.isEmpty() && !r.loadingMore) {
            item {
                MessageState(
                    icon = Icons.Rounded.Search,
                    title = stringResource(R.string.yt_no_results_title),
                    body = stringResource(R.string.yt_no_results_body, r.query),
                    modifier = Modifier.heightIn(min = 280.dp),
                )
            }
        }
        // Rows of `cols` results: one column on a phone, more on a tablet. Plain rows keep the list state, paging and focus order as they were.
        items(r.items.chunked(cols), key = { it.first().url }) { chunk ->
            ResultCells(chunk, cols) { it, last -> ResultRow(it, onClick = { onPick(it) }, onChannel = if (r.channelUrl == null) onChannel else null, onDownload = onDownload, onAddToQueue = onAddToQueue, streaming = streamingUrl == it.url, lastColumn = last, rowFocus = firstRow.takeIf { _ -> it === r.items.first() }) }
        }
        if (r.loadingMore) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
    }
    }
}

private fun channelTabLabel(t: ChannelTab) = when (t) {
    ChannelTab.VIDEOS -> R.string.yt_type_videos
    ChannelTab.SHORTS -> R.string.yt_tab_shorts
    ChannelTab.LIVE -> R.string.yt_tab_live
    ChannelTab.PLAYLISTS -> R.string.yt_type_playlists
}

/** How many result cards fit side by side in [width]: at least one, each at least 320dp wide. */
private fun resultColumns(width: androidx.compose.ui.unit.Dp): Int = ((width.value + 8f) / (320f + 8f)).toInt().coerceAtLeast(1)

@Composable
private fun ResultCells(chunk: List<YouTubeSearchResult>, cols: Int, cell: @Composable (YouTubeSearchResult, Boolean) -> Unit) {
    if (cols == 1) { chunk.forEach { cell(it, true) }; return }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chunk.forEachIndexed { i, x -> Box(Modifier.weight(1f)) { cell(x, i == chunk.lastIndex) } }
        repeat(cols - chunk.size) { Spacer(Modifier.weight(1f)) }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun ResultRow(
    r: YouTubeSearchResult,
    onClick: () -> Unit,
    onChannel: ((String, String) -> Unit)? = null,
    onDownload: (YouTubeSearchResult) -> Unit,
    onAddToQueue: (YouTubeSearchResult) -> Unit,
    streaming: Boolean = false,
    lastColumn: Boolean = false,
    rowFocus: FocusRequester? = null,
) {
    val source = remember { MutableInteractionSource() }
    val video = r.kind == ResultKind.VIDEO
    val channelUrl = r.channelUrl?.takeIf { onChannel != null && !r.channel.isNullOrBlank() }
    // Arrows do not find a small target lying inside the row's bounds, so the row, channel and download button are linked by hand.
    // RIGHT from the last column has nowhere to go; without this it jumps up to a header button.
    val edge = if (lastColumn) FocusRequester.Cancel else FocusRequester.Default
    val rowFocus = rowFocus ?: remember { FocusRequester() }
    val channelFocus = remember { FocusRequester() }
    val downloadFocus = remember { FocusRequester() }
    val addFocus = remember { FocusRequester() }
    val queueFocus = remember { FocusRequester() }
    val queueSource = remember { MutableInteractionSource() }
    val addToPlaylist = LocalAddToPlaylist.current
    val addRequest = remember(r) { r.toAddRequest() }
    val canAdd = video && addToPlaylist != null && addRequest != null
    val addSource = remember { MutableInteractionSource() }
    val channelSource = remember { MutableInteractionSource() }
    val downloadSource = remember { MutableInteractionSource() }
    // The row and the channel name are siblings, not nested clickables, so TalkBack and TV focus see both.
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RowShape).focusRing(source, RowShape)) {
        Spacer(
            Modifier.matchParentSize().semantics { contentDescription = r.title }
                .focusRequester(rowFocus)
                .focusProperties { right = if (channelUrl != null) channelFocus else if (video) downloadFocus else edge }
                .clickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick),
        )
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ResultThumb(r)
            Column(Modifier.weight(1f)) {
                Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!video) Text(stringResource(if (r.kind == ResultKind.CHANNEL) R.string.yt_kind_channel else R.string.yt_kind_playlist), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                else if (!r.channel.isNullOrBlank()) {
                    val style = MaterialTheme.typography.bodyMedium
                    val color = MaterialTheme.colorScheme.onSurfaceVariant
                    if (channelUrl != null) {
                        val label = stringResource(R.string.yt_open_channel, r.channel)
                        Text(
                            r.channel, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .focusRequester(channelFocus)
                                .focusProperties { left = rowFocus; right = downloadFocus }
                                .focusRing(channelSource, RoundedCornerShape(8.dp))
                                .clickable(interactionSource = channelSource, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button) { onChannel?.invoke(r.channel, channelUrl) }
                                .semantics { contentDescription = label }.padding(vertical = 6.dp),
                        )
                    } else Text(r.channel, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (streaming) {
                    Text(stringResource(R.string.yt_streaming), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 2.dp))
                }
                if (video) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (video) IconButton(
                        onClick = { onDownload(r) },
                        modifier = Modifier.size(40.dp).focusRequester(downloadFocus).focusProperties { left = if (channelUrl != null) channelFocus else rowFocus; right = if (video) queueFocus else edge }
                            .focusRing(downloadSource, CircleShape),
                        interactionSource = downloadSource
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = stringResource(R.string.sheet_download_cd, r.title))
                    }
                    if (video) IconButton(
                        onClick = { onAddToQueue(r) },
                        modifier = Modifier.size(40.dp).focusRequester(queueFocus).focusProperties { left = downloadFocus; right = if (canAdd) addFocus else edge }.focusRing(queueSource, CircleShape),
                        interactionSource = queueSource
                    ) {
                        Icon(Icons.Rounded.QueueMusic, contentDescription = stringResource(R.string.yt_add_to_queue_cd))
                    }
                    if (canAdd) IconButton(
                        onClick = { addToPlaylist?.invoke(addRequest!!) },
                        modifier = Modifier.size(40.dp).focusRequester(addFocus).focusProperties { left = queueFocus; right = edge }.focusRing(addSource, CircleShape),
                        interactionSource = addSource
                    ) {
                        Icon(Icons.Rounded.PlaylistAdd, contentDescription = stringResource(R.string.media_add_to_playlist))
                }
                }
            }
        }
    }
}

/** An open auto-download dialog: [channelUrl] is the channel page it came from (null for a playlist), [subUrl] the stored url of the source, [on] whether it is already on. */
internal class ObserveAsk(val name: String, val form: ObserveForm, val channelUrl: String?, val on: Boolean, val subUrl: String)

/** What the playlist page can do; one holder keeps the screen's parameter list short. */
class PlaylistActions(
    val onToggle: (String) -> Unit = {}, val onLongPress: (String) -> Unit = {},
    val onSelectAll: (Boolean) -> Unit = {}, val onInvert: () -> Unit = {}, val onBetween: () -> Unit = {},
    val onQuality: (DefaultQuality) -> Unit = {}, val onAudioOnly: (Boolean) -> Unit = {}, val onFolder: (Boolean) -> Unit = {},
    val onLoadMore: () -> Unit = {}, val onLoadAll: () -> Unit = {}, val onCancelLoad: () -> Unit = {},
    val onDownload: () -> Unit = {}, val onCancelBatch: () -> Unit = {},
    /** True: shuffled. */
    val onPlay: (Boolean) -> Unit = {},
    val observing: Boolean = false, val observeBusy: Boolean = false, val onObserve: (Boolean) -> Unit = {},
)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PlaylistState(
    p: YouTubeUi.Playlist,
    onReset: () -> Unit,
    a: PlaylistActions,
    onChannel: (String, String) -> Unit,
) {
    val busy = p.progress != null
    val firstFocus = remember { FocusRequester() }
    val audioFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val loadAllFocus = remember { FocusRequester() }
    val cancelLoadFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    // TV: land on the first control (the audio switch when the quality chips are off).
    fun focusFirst() { runCatching { (if (p.audioOnly) audioFocus else firstFocus).requestFocus() } }
    LaunchedEffect(Unit) { focusFirst() }
    // TV: the Download button turns into Cancel while the batch runs, so focus follows it, and returns to the list when the batch ends.
    var wasBusy by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) runCatching { cancelFocus.requestFocus() }
        else if (wasBusy) focusFirst()
        wasBusy = busy
    }
    // TV: Load all turns into Cancel while it runs, so focus follows it, and comes back when it ends.
    var wasLoadingAll by remember { mutableStateOf(false) }
    LaunchedEffect(p.loadingAll) {
        if (p.loadingAll) runCatching { cancelLoadFocus.requestFocus() }
        else if (wasLoadingAll) { if (p.hasMore && !p.isMix) runCatching { loadAllFocus.requestFocus() } else focusFirst() }
        wasLoadingAll = p.loadingAll
    }
    val loadMore by rememberUpdatedState(a.onLoadMore)
    // Asks while the last rows are on screen; after a failed page it stays quiet until the next scroll step.
    LaunchedEffect(listState, p.items.size, p.loadingMore, p.hasMore, p.moreFailed) {
        var first = true
        snapshotFlow { listState.layoutInfo.let { it.visibleItemsInfo.lastOrNull()?.index?.minus(it.totalItemsCount) } }
            .collect {
                val restart = first
                first = false
                if (it != null && it >= -5 && p.hasMore && !(restart && p.moreFailed)) loadMore()
            }
    }
    val downloaded = remember(p.items, p.status) { downloadedUrls(p.items, p.status) }
    val queuedIds = p.status
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.title.ifBlank { stringResource(R.string.yt_playlist) }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (p.total > 0 && !p.isMix) stringResource(R.string.yt_playlist_counts, p.selected.size, p.items.size, p.total)
                            else stringResource(R.string.yt_playlist_counts_open, p.selected.size, p.items.size),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    IconButton(onClick = onReset) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.yt_another_link)) }
                }
            }
            if (p.items.isEmpty()) {
                item {
                    MessageState(
                        icon = Icons.Rounded.PlayCircle,
                        title = stringResource(R.string.yt_playlist_empty_title),
                        body = stringResource(R.string.yt_playlist_empty_body),
                        modifier = Modifier.heightIn(min = 280.dp),
                    )
                }
            } else {
                item { PlayRow(p, a.onPlay) }
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(DefaultQuality.BEST, DefaultQuality.P1080, DefaultQuality.P720, DefaultQuality.P480).forEachIndexed { i, q ->
                            FilterChip(
                                selected = p.quality == q,
                                onClick = { a.onQuality(q) },
                                enabled = !busy && !p.audioOnly,
                                label = { Text(qualityLabel(q)) },
                                modifier = Modifier.heightIn(min = 48.dp).then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier),
                            )
                        }
                    }
                }
                item { SwitchRow(stringResource(R.string.yt_audio_only), p.audioOnly, !busy, a.onAudioOnly, Modifier.fillMaxWidth().focusRequester(audioFocus)) }
                if (!p.isMix) item { SwitchRow(stringResource(R.string.yt_playlist_folder), p.toFolder, !busy, a.onFolder, Modifier.fillMaxWidth()) }
                if (!p.isMix) item { SwitchRow(stringResource(R.string.yt_observe_title), a.observing, !busy && !a.observeBusy, a.onObserve, Modifier.fillMaxWidth()) }
                item {
                    FlowRow(Modifier.fillMaxWidth()) {
                        TextButton(onClick = { a.onSelectAll(true) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_select_all)) }
                        TextButton(onClick = { a.onSelectAll(false) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_select_none)) }
                        TextButton(onClick = a.onInvert, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_select_invert)) }
                        TextButton(onClick = a.onBetween, enabled = !busy && p.selected.size >= 2, modifier = Modifier.heightIn(min = 48.dp).focusProperties { if (!(p.hasMore && !p.isMix && !p.loadingAll)) right = FocusRequester.Cancel }) { Text(stringResource(R.string.yt_select_between)) }
                        if (p.hasMore && !p.isMix && !p.loadingAll) TextButton(onClick = a.onLoadAll, enabled = !busy && !p.loadingMore, modifier = Modifier.heightIn(min = 48.dp).focusRequester(loadAllFocus).focusProperties { right = FocusRequester.Cancel }) { Text(stringResource(R.string.yt_load_all)) }
                    }
                }
                if (p.loadingAll) item {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (p.total > 0) stringResource(R.string.yt_loading_all, p.items.size, p.total) else stringResource(R.string.yt_loading_all_unknown, p.items.size),
                                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            TextButton(onClick = a.onCancelLoad, modifier = Modifier.heightIn(min = 48.dp).focusRequester(cancelLoadFocus)) { Text(stringResource(R.string.action_cancel)) }
                        }
                        if (p.total > 0) LinearProgressIndicator(progress = { (p.items.size.toFloat() / p.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            items(p.items, key = { it.result.url }) { v ->
                val url = v.result.url
                PlaylistRow(
                    v, url in p.selected, !busy, showIndex = !p.isMix,
                    badge = when {
                        v.unavailable -> R.string.yt_badge_unavailable
                        url in downloaded -> if (queuedIds[YouTubeLinks.videoId(url)] == PlaylistVideoStatus.DONE) R.string.yt_badge_downloaded else R.string.yt_badge_queued
                        else -> null
                    },
                    isAnchor = p.anchor == url,
                    onChannel = if (busy) null else onChannel,
                    onLongPress = { a.onLongPress(url) },
                ) { a.onToggle(url) }
            }
            if (p.moreFailed && !p.loadingMore) item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.yt_playlist_more_failed), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = a.onLoadMore, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_retry)) }
                }
            }
            if (p.loadingMore && !p.loadingAll) item {
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            }
        }
        // Pinned like the single-video preview: the list scrolls, the primary action does not.
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val progress = p.progress
                if (progress != null) {
                    val (n, total) = progress
                    // Announced by screen readers as it changes.
                    Text(
                        stringResource(R.string.yt_adding, n, total),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    LinearProgressIndicator(progress = { n.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = a.onCancelBatch, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRequester(cancelFocus)) {
                        Text(stringResource(R.string.action_cancel))
                    }
                } else {
                    Button(onClick = a.onDownload, enabled = p.selected.isNotEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(
                            pluralStringResource(R.plurals.yt_download_n, p.selected.size, p.selected.size),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Play and Shuffle for the ticked videos; with "Audio only" on they listen instead. */
@Composable
private fun PlayRow(p: YouTubeUi.Playlist, onPlay: (Boolean) -> Unit) {
    // Stays enabled while starting (the ViewModel ignores a second tap), so a TV remote keeps its focus.
    val enabled = canPlay(p) && p.progress == null
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onPlay(false) }, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            if (p.starting) CircularProgressIndicator(Modifier.size(20.dp), color = androidx.compose.material3.LocalContentColor.current, strokeWidth = 2.dp)
            else Icon(if (p.audioOnly) Icons.Rounded.Headphones else Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(if (p.audioOnly) R.string.yt_listen else R.string.action_play), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = { onPlay(true) }, enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.media_shuffle), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A labelled switch whose whole row is the focus target and toggles. */
@Composable
internal fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.heightIn(min = 48.dp).clip(RowShape).focusRing(source, RowShape)
            .toggleable(value = checked, enabled = enabled, interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun qualityLabel(q: DefaultQuality) = when (q) {
    DefaultQuality.BEST -> stringResource(R.string.set_yt_quality_best)
    DefaultQuality.AUDIO -> stringResource(R.string.set_yt_quality_audio)
    else -> "${q.height}p"
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PlaylistRow(
    v: PlaylistVideo, checked: Boolean, enabled: Boolean, showIndex: Boolean, badge: Int?, isAnchor: Boolean,
    onChannel: ((String, String) -> Unit)? = null, onLongPress: () -> Unit, onToggle: () -> Unit,
) {
    val r = v.result
    val usable = enabled && !v.unavailable
    val source = remember { MutableInteractionSource() }
    val rangeStart = stringResource(R.string.yt_range_start)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RowShape).focusRing(source, RowShape)
            .alpha(if (v.unavailable) 0.5f else 1f)
            .combinedClickable(
                enabled = usable, interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Checkbox, onClick = onToggle, onLongClick = onLongPress, onLongClickLabel = stringResource(R.string.yt_select_range),
            )
            .semantics { toggleableState = androidx.compose.ui.state.ToggleableState(checked) }
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = usable)
        if (showIndex) Text(v.index.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ResultThumb(r)
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!r.channel.isNullOrBlank()) {
                val channelUrl = r.channelUrl?.takeIf { onChannel != null }
                Text(
                    r.channel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (channelUrl != null) Modifier.channelLink(stringResource(R.string.yt_open_channel, r.channel), focusable = false) { onChannel?.invoke(r.channel, channelUrl) } else Modifier,
                )
            }
            val label = badge?.let { stringResource(it) } ?: if (isAnchor) rangeStart else null
            if (label != null) Text(label, style = MaterialTheme.typography.labelMedium, color = if (badge == null || badge == R.string.yt_badge_unavailable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun EmptyState(
    input: String,
    clipLink: String?,
    onInput: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onPaste: () -> Unit,
    trending: List<YouTubeSearchResult>,
    recent: List<String>,
    onRemoveRecent: (String) -> Unit,
    onClearRecent: () -> Unit,
    onPick: (YouTubeSearchResult) -> Unit,
    onChannel: (String, String) -> Unit,
    onLoadTrending: () -> Unit,
    onDownloadResult: (YouTubeSearchResult) -> Unit,
    onAddToQueue: (YouTubeSearchResult) -> Unit,
    streamingUrl: String?,
    newItems: List<NewFeedItem>,
    onNew: (NewFeedItem) -> Unit,
    onMarkAllSeen: () -> Unit,
    caughtUp: Boolean,
    onDismissNew: (NewFeedItem) -> Unit,
    hasChannels: Boolean,
    onOpenChannels: () -> Unit,
) {
    LaunchedEffect(Unit) { onLoadTrending() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    // TV: land on the field. Not on touch: focusing the field raised the keyboard over the tab on every open.
    val keys = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    LaunchedEffect(Unit) { if (keys) runCatching { focus.requestFocus() } }
    Column(
        Modifier.fillMaxSize()
            // D-pad: RIGHT at the end of a row (the last remove button) stays put instead of jumping to the header buttons.
            .focusProperties { exit = { dir -> if (dir == androidx.compose.ui.focus.FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default } }
            .focusGroup()
            .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        FieldWithRecent(input, onInput, onSubmit, onPaste, focus, recent, onRemoveRecent, onClearRecent)
        if (clipLink != null) {
            AssistChip(
                onClick = { keyboard?.hide(); onSubmit(clipLink) },
                label = { Text(stringResource(R.string.yt_paste_chip, linkHost(clipLink)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
        if (newItems.isNotEmpty()) NewRow(newItems, onNew, onMarkAllSeen, onDismissNew, hasChannels, onOpenChannels)
        else if (caughtUp) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.yt_new_caught_up), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            ChannelsButton(onOpenChannels)
        }
        else if (hasChannels) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { ChannelsButton(onOpenChannels) }
        MessageState(
            icon = Icons.Rounded.PlayCircle,
            title = stringResource(R.string.yt_empty_title),
            body = stringResource(R.string.yt_empty_body),
            modifier = Modifier.heightIn(min = if (trending.isEmpty()) 280.dp else 160.dp),
        )
        if (trending.isNotEmpty()) {
            Text(stringResource(R.string.yt_trending), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cols = resultColumns(maxWidth)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    trending.chunked(cols).forEach { chunk ->
                        ResultCells(chunk, cols) { it, last -> ResultRow(it, onClick = { onPick(it) }, onChannel = onChannel, onDownload = onDownloadResult, onAddToQueue = onAddToQueue, streaming = streamingUrl == it.url, lastColumn = last) }
                    }
                }
            }
        }
    }
}

/** Unseen uploads from followed channels: a header with "Mark all seen" above tiles that scroll sideways. */
@Composable
private fun ChannelsButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Outlined.Subscriptions, contentDescription = stringResource(R.string.yt_channels_open))
    }
}

@Composable
private fun NewRow(items: List<NewFeedItem>, onOpen: (NewFeedItem) -> Unit, onMarkAllSeen: () -> Unit, onDismiss: (NewFeedItem) -> Unit, hasChannels: Boolean, onOpenChannels: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.yt_new), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            TextButton(onClick = onMarkAllSeen, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_new_mark_seen)) }
            if (hasChannels) ChannelsButton(onOpenChannels)
        }
        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
            modifier = Modifier.focusGroup(),
        ) {
            items(items, key = { it.subId to it.itemKey }) { item ->
                val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Box(Modifier.width(200.dp)) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .focusRing(interaction, RoundedCornerShape(12.dp))
                        .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = { onOpen(item) })
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        AsyncImage(model = item.thumbUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        val d = item.durationSec ?: 0L
                        if (d > 0) Surface(color = Color.Black.copy(alpha = 0.75f), contentColor = Color.White, shape = RoundedCornerShape(6.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)) {
                            Text(durationText(d), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
                        }
                    }
                    Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(item.subTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // A sibling of the tile (not nested in its clickable) so TalkBack and the D-pad reach both.
                IconButton(
                    onClick = { onDismiss(item) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(36.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape),
                ) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_dismiss), tint = Color.White, modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}

/** The user's YouTube searches under the field (about 4 rows, then scrolls): tap to run one again, remove one, or clear all. */
@Composable
private fun RecentSearches(recent: List<String>, onRun: (String) -> Unit, onRemove: (String) -> Unit, onClear: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.search_recent),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            TextButton(onClick = onClear) { Text(stringResource(R.string.search_clear_recent)) }
        }
        LazyColumn(Modifier.heightIn(max = 192.dp)) { items(recent, key = { it }) { q ->
            val source = remember { MutableInteractionSource() }
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RowShape).focusRing(source, RowShape)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The row and the remove button are siblings, not nested clickables, so TalkBack and TV focus see both.
                    Row(
                        Modifier.weight(1f).heightIn(min = 48.dp)
                            .clip(RowShape)
                            .clickable(interactionSource = source, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = { onRun(q) }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(16.dp))
                        Text(q, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    IconButton(onClick = { onRemove(q) }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.search_remove_recent, q))
                    }
                }
            }
        } }
    }
}

@Composable
private fun PreviewState(
    p: YouTubeUi.Preview,
    onReset: () -> Unit,
    onMode: (Boolean) -> Unit,
    onSelect: (FormatChoice) -> Unit,
    onSubtitle: (YouTubeSubtitle?) -> Unit,
    onDownload: () -> Unit,
    onPlay: () -> Unit,
    onChannel: (String, String) -> Unit,
    onOpenRelated: (YouTubeSearchResult) -> Unit = {},
    onAddToQueue: (YouTubeSearchResult) -> Unit = {},
    onClosePreview: () -> Unit = {},
    onOpenPlaylist: () -> Unit = {},
) {
    val audio = p.selected.isAudio
    val firstFocus = remember { FocusRequester() }
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    // TV / keyboard: land on the default row. Touch: no focus request, it would scroll the list a moment after the preview appears.
    LaunchedEffect(p.video.id) {
        if (inputMode.inputMode == androidx.compose.ui.input.InputMode.Keyboard) runCatching { firstFocus.requestFocus() }
    }
    val thumb: @Composable (Modifier) -> Unit = { mod ->
        Box(mod.aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            AsyncImage(
                model = p.video.thumbnailUrl,
                contentDescription = stringResource(R.string.yt_thumbnail),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (p.video.durationSec > 0) {
                Surface(
                    color = Color.Black.copy(alpha = 0.75f),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                ) {
                    Text(durationText(p.video.durationSec), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
    }
    val header: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(p.video.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                ChannelName(p.video.uploader, p.video.uploaderUrl, onChannel)
                if (p.listId != null) {
                    TextButton(onClick = onOpenPlaylist, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(if (isMixListId(p.listId)) R.string.yt_open_mix else R.string.yt_open_playlist))
                    }
                }
            }
            IconButton(onClick = onClosePreview) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.yt_another_link)) }
        }
    }
    val choices: @Composable () -> Unit = {
        FormatChoicesBlock(
            p.choices, p.selected, p.video.subtitles, p.subtitle, onMode, onSelect, onSubtitle,
            selectedModifier = Modifier.focusRequester(firstFocus),
        )
    }
    // Part of the preview's own scroll (no nested list), so swipe-down-to-close still only starts at the top.
    val upNext: @Composable () -> Unit = {
        var shown by remember(p.video.id) { mutableStateOf(false) }
        if (p.video.related.isNotEmpty() && !shown) {
            OutlinedButton(onClick = { shown = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yt_more_like_this)) }
        } else if (p.video.related.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.yt_up_next), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
                p.video.related.forEach { r -> RelatedRow(r, onClick = { onOpenRelated(r) }, onAddToQueue = onAddToQueue) }
            }
        }
    }
    // A different video starts at the top, not where the previous one was scrolled to.
    val scrollMain = remember(p.video.id) { ScrollState(0) }
    val scrollLeft = remember(p.video.id) { ScrollState(0) }
    val scrollRight = remember(p.video.id) { ScrollState(0) }
    // Pinned: the list scrolls, the primary action does not.
    val addToPlaylist = LocalAddToPlaylist.current
    val bar: @Composable (Modifier) -> Unit = { mod ->
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp, shadowElevation = 6.dp, modifier = mod.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Icon(Icons.Rounded.PlayCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(
                        if (audio) stringResource(R.string.yt_listen) else stringResource(R.string.yt_play_quality, choiceLabel(p.selected)),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(onClick = onDownload, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                    // Two lines when it does not fit beside Play, so quality and size stay readable.
                    Text(
                        stringResource(R.string.yt_download_format, choiceLabel(p.selected), sizeText(p.selected)),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
                if (addToPlaylist != null) OutlinedButton(onClick = { addToPlaylist(p.video.toAddRequest(audio)) }, modifier = Modifier.heightIn(min = 56.dp)) {
                    Icon(Icons.Rounded.PlaylistAdd, contentDescription = stringResource(R.string.media_add_to_playlist))
                }
            }
        }
    }
    // Drag down to close, like Back / X; scrolled lists only start it once they are at the top.
    val dismiss = rememberSwipeDown(onClosePreview)
    BoxWithConstraints(Modifier.fillMaxSize().swipeDownToDismiss(dismiss)) {
        if (maxWidth > maxHeight && maxWidth >= 600.dp) {
            // Wide: picture and title on the left, choices and the action bar on the right.
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(scrollLeft)
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    thumb(Modifier.fillMaxWidth())
                    header()
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollRight).animateContentSize()
                            .padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) { choices(); upNext() }
                    bar(Modifier.padding(start = 8.dp, end = 16.dp).clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)))
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollMain).animateContentSize()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    thumb(Modifier.fillMaxWidth())
                    header()
                    choices()
                    upNext()
                }
                bar(Modifier)
            }
        }
    }
}

@Composable
private fun Skeleton() {
    val pulse: State<Float> = rememberInfiniteTransition(label = "yt-skeleton").animateFloat(
        initialValue = 0.35f, targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse",
    )
    val loading = stringResource(R.string.yt_loading)
    val tone = MaterialTheme.colorScheme.surfaceContainerHigh
    // D-pad: the field that held focus just left; hold it here so it does not fall to the first tab while loading.
    val hold = remember { FocusRequester() }
    val keys = androidx.compose.ui.platform.LocalInputModeManager.current.inputMode == androidx.compose.ui.input.InputMode.Keyboard
    LaunchedEffect(Unit) { if (keys) runCatching { hold.requestFocus() } }
    Column(
        Modifier.fillMaxSize().focusRequester(hold).focusable().padding(horizontal = 16.dp, vertical = 8.dp).graphicsLayer { alpha = pulse.value }
            .semantics { contentDescription = loading },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large).background(tone))
        Box(Modifier.fillMaxWidth(0.8f).heightIn(min = 20.dp).clip(RoundedCornerShape(6.dp)).background(tone))
        Box(Modifier.fillMaxWidth(0.4f).heightIn(min = 14.dp).clip(RoundedCornerShape(6.dp)).background(tone))
        repeat(4) { Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RowShape).background(tone)) }
    }
}

// --- previews ---------------------------------------------------------------------------

private val fakeVideo = YouTubeVideo("dQw4w9WgXcQ", "A very long example video title that wraps onto a second line to show truncation", "Example Channel", 213, null, emptyList())
private val fakeChoices = listOf(
    FormatChoice(137, 140, "mp4", 212_000_000, false, 1080, 60, Container.MP4, 128_000, isDefault = true),
    FormatChoice(136, 140, "mp4", 120_000_000, true, 720, 30, Container.MP4, 128_000),
    FormatChoice(null, 140, "m4a", 3_400_000, false, 0, 0, Container.M4A, 128_000),
    FormatChoice(null, 251, "weba", 3_000_000, true, 0, 0, Container.WEBM, 130_000),
)

@Composable
private fun PreviewHost(ui: YouTubeUi, clip: String? = null, input: String = "") {
    MaterialTheme {
        Surface {
            YouTubeContent(
                ui, input, clip, onInput = {}, onSubmit = {}, onPaste = {}, onPick = {}, onReset = {}, onRetry = {}, onMode = {},
                onSelect = {}, onDownload = {}, onSubtitle = {}, onLoadMore = {},
            )
        }
    }
}

@Preview(showBackground = true) @Composable private fun EmptyPreview() = PreviewHost(YouTubeUi.Empty, clip = "https://youtu.be/dQw4w9WgXcQ")
@Preview(showBackground = true) @Composable private fun ResolvingPreview() = PreviewHost(YouTubeUi.Resolving)
@Preview(showBackground = true, heightDp = 900) @Composable private fun VideoPreview() = PreviewHost(YouTubeUi.Preview(fakeVideo, fakeChoices, fakeChoices[0]))
@Preview(showBackground = true, heightDp = 900) @Composable private fun AudioPreview() = PreviewHost(YouTubeUi.Preview(fakeVideo, fakeChoices, fakeChoices[2]))
@Preview(showBackground = true, heightDp = 700) @Composable private fun ResultsPreview() = PreviewHost(YouTubeUi.Results("big buck bunny", listOf(YouTubeSearchResult("u", fakeVideo.title, "Example Channel", 596, null))), input = "big buck bunny")
@Preview(showBackground = true) @Composable private fun ErrorPreview() = PreviewHost(YouTubeUi.Error(YouTubeErrorKind.PLAYLIST))
@Preview(showBackground = true, heightDp = 700) @Composable private fun PlaylistPreview() = PreviewHost(
    YouTubeUi.Playlist("Example playlist", listOf(PlaylistVideo(1, YouTubeSearchResult("u", fakeVideo.title, "Example Channel", 596, null), false), PlaylistVideo(2, YouTubeSearchResult("v", "Second video", null, 60, null), false)), setOf("u"), DefaultQuality.P720, total = 2),
)
