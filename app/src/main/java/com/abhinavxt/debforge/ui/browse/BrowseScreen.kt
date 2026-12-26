package com.abhinavxt.debforge.ui.browse

import androidx.compose.ui.res.stringResource
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.ui.update.UpdateBanner
import com.abhinavxt.debforge.ui.pluralRes
import android.content.Intent
import androidx.activity.compose.BackHandler
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.material3.Checkbox
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import com.abhinavxt.debforge.domain.ProviderId
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import com.abhinavxt.debforge.ui.home.TabConfig
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import com.abhinavxt.debforge.ui.components.BannerCard
import com.abhinavxt.debforge.ui.posters.PosterSetupSheet
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.ui.components.HeaderNavActions
import com.abhinavxt.debforge.ui.components.IconBadge
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.holdFocus
import com.abhinavxt.debforge.ui.components.ScreenHeader
import com.abhinavxt.debforge.ui.components.SearchPill
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import com.abhinavxt.debforge.ui.components.rememberSafeGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.BareTitle
import com.abhinavxt.debforge.domain.ExtraFiles
import com.abhinavxt.debforge.domain.ReleaseInfo
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.download.StorageAccess

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun BrowseScreen(
    onAdd: () -> Unit = {},
    /** Opens the Add dialog pre-filled (a link offered from the clipboard). */
    onAddText: (String) -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /** Opens the sign-in (Setup) screen; offered while no service is signed in. */
    onConnect: () -> Unit = {},
    activeDownloads: Int = 0,
    /** The signed-in service's name from the shell, known before the list loads (null: use the list's own). */
    serviceName: String? = null,
    viewModel: BrowseViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val meta by viewModel.meta.collectAsStateWithLifecycle()
    val processing by viewModel.processing.collectAsStateWithLifecycle()
    val watchedJobs by viewModel.watchedJobs.collectAsStateWithLifecycle()
    val gridSize by viewModel.gridSize.collectAsStateWithLifecycle()
    val showPosterPrompt by viewModel.showPosterPrompt.collectAsStateWithLifecycle()
    val spaceWarning by viewModel.spaceWarning.collectAsStateWithLifecycle()
    val followed by viewModel.followed.collectAsStateWithLifecycle()
    val continueWatching by viewModel.continueWatching.collectAsStateWithLifecycle()
    val comingUp by viewModel.comingUp.collectAsStateWithLifecycle()
    val playback by viewModel.playback.collectAsStateWithLifecycle()
    val traktWatched by viewModel.traktWatched.collectAsStateWithLifecycle()
    var posterSetupOpen by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val uriHandler = LocalUriHandler.current
    // Multi-select: ids of selected files (posters select a whole title). Empty = not selecting.
    var selected by remember { mutableStateOf(setOf<String>()) }
    var selectionMenu by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val linkBusy by viewModel.linkBusy.collectAsStateWithLifecycle()
    // No share chooser on most TVs: only Copy link there (isTv below).
    val isTv = remember(context) {
        (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
    }
    var pendingPermission by remember { mutableStateOf<List<DownloadItem>?>(null) }
    // Saveable: the open title page survives rotation and process death (the group is looked up by key).
    var openGroupKey by rememberSaveable { mutableStateOf<String?>(null) }
    // The tile to give D-pad focus back to once the page closes.
    var returnFocusKey by remember { mutableStateOf<String?>(null) }
    var openFile by remember { mutableStateOf<ParsedItem?>(null) }
    // Pending "remove from service" confirmation: what to remove and its display name.
    var confirmRemove by remember { mutableStateOf<RemoveRequest?>(null) }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message -> snackbar.showSnackbar(message) }
    }

    // A magnet or .torrent link was just copied: offer to add it.
    val clipScope = rememberCoroutineScope()
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val clipMessage = stringResource(R.string.clipboard_offer)
    val clipAction = stringResource(R.string.action_add)
    ClipboardOfferEffect(onOffer = { links ->
        clipScope.launch {
            val result = snackbar.showSnackbar(
                message = clipMessage,
                actionLabel = clipAction,
                withDismissAction = true,
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) onAddText(links)
        }
    })
    val titleToOpen by viewModel.titleToOpen.collectAsStateWithLifecycle()
    LaunchedEffect(titleToOpen) {
        titleToOpen?.let { openGroupKey = it; viewModel.titleToOpen.value = null }
    }
    val videoLauncher = com.abhinavxt.debforge.player.rememberVideoLauncher()
    LaunchedEffect(Unit) {
        viewModel.playRequests.collect { req ->
            if (viewModel.useInternalPlayer.value) {
                // The video opens over the app: a title's sheet left open would sit on top of its watch page.
                openGroupKey = null
                openFile = null
                videoLauncher.open(context, req)
            } else if (!context.playExternally(req)) {
                viewModel.reportNoPlayer()
            }
        }
    }
    // Back exits multi-select; switching between posters and the list clears it.
    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    LaunchedEffect(state.posterView) { selected = emptySet() }

    // Poll processing jobs / auto-downloads only while the screen is visible.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.pollWhileVisible() }
    }

    val downloadDir by viewModel.downloadDir.collectAsStateWithLifecycle()

    // "Choose a folder" from the storage dialog: the view-model remembers what
    // was being downloaded (survives rotation) and queues it once picked.
    val pickFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) runCatching { StorageAccess.rememberPickedFolder(context, uri, downloadDir) }
        viewModel.onFolderPicked(uri?.toString())
    }

    fun handleEnqueue(items: List<DownloadItem>) {
        if (items.isEmpty()) return
        if (StorageAccess.canWrite(context, downloadDir)) {
            viewModel.enqueueAll(items)
        } else {
            pendingPermission = items
        }
    }

    // Release-group notes, covers and samples inside torrents are hidden
    // unless the user turned them on in Settings.
    val showExtras by viewModel.showExtraFiles.collectAsStateWithLifecycle()
    // Subtitle files are never listed here; they stay in the torrent's files and the player.
    val shown: List<DownloadItem> = remember(state.items, showExtras) {
        val listed = ExtraFiles.hideSubtitles(state.items)
        if (showExtras) listed else ExtraFiles.hide(listed)
    }
    // Parse every filename once per list change (cheap, but not per frame).
    val named: Map<String, ReleaseInfo> = remember(shown) {
        shown.associate { it.id to ReleaseNameParser.parse(it.filename) }
    }
    // Videos named only by their title become movies once TMDB recognises them.
    val parsed: Map<String, ReleaseInfo> = remember(named, meta) { withMatches(named, meta) }
    val visible: List<DownloadItem> = remember(shown, parsed, state.quickFilters, playback, traktWatched) {
        // An episode is watched when any of its versions is.
        val watched = watchedKeys(shown.mapNotNull { i -> parsed[i.id]?.let { ParsedItem(i, it) } }, playback, traktWatched)
        applyQuickFilters(shown, parsed, state.quickFilters) { item, info ->
            isWatched(info, playback[item.id], traktWatched) || (com.abhinavxt.debforge.domain.TraktMatch.keyOf(info) ?: item.id) in watched
        }
    }
    val groups = remember(visible, parsed, state.query, state.sort, state.posterView) {
        if (state.posterView) buildTitleGroups(visible, parsed, state.query, state.sort) else emptyList()
    }
    val sections = remember(visible, state.query, state.sort, state.grouped, state.posterView) {
        if (state.posterView) emptyList() else buildSections(visible, state.query, state.sort, state.grouped)
    }
    // Tiles in the grid, rows in the list: what the filters leave on screen.
    val tiles = if (state.posterView) groups.size else sections.sumOf { it.items.size }
    val filtering = state.quickFilters.isNotEmpty()
    // Nothing shown, or a filter leaves too little to fill the screen: fetch the next page (one at a time, each page re-keys this).
    val needsMore = needsFillPage(state.items.isNotEmpty(), state.canLoadMore, visible.isEmpty(), filtering, tiles)
    LaunchedEffect(needsMore, state.items.size) {
        if (needsMore) viewModel.loadMore()
    }
    // "No matches" would flash while the filter is still paging in more.
    val stillLoading = state.isAppending || state.searchingAll || (filtering && state.canLoadMore)

    val addDescription = stringResource(R.string.browse_add_cd)

    // Everything "Select all" picks: what the current view shows (search included).
    val selectable: List<String> = remember(visible, parsed, state.query, state.sort, state.posterView, state.grouped) {
        if (state.posterView) buildTitleGroups(visible, parsed, state.query, state.sort).flatMap { g -> g.files.map { it.item.id } }
        else buildSections(visible, state.query, state.sort, state.grouped).flatMap { sec -> sec.items.map { it.id } }
    }
    val pickedItems = remember(selected, state.items) { state.items.filter { it.id in selected } }

    // A sheet's remove button: from the service, or from the device in the downloads view.
    // The service removes whole torrents: work out whether that is more than what is picked, for the dialog.
    fun removeRequest(label: String, items: List<DownloadItem>) =
        RemoveRequest(label, items = items, scope = removalScope(items, state.items, state.endReached, viewModel::removalKey))
    fun removeAction(items: List<DownloadItem>, label: String, confirm: (RemoveRequest) -> Unit): (() -> Unit)? = when {
        viewModel.canRemove(items) -> { { confirm(removeRequest(label, items)) } }
        viewModel.canDelete(items) -> { { confirm(RemoveRequest(label, items = items, fromDevice = true)) } }
        else -> null
    }

    val scroll = rememberSaveable(saver = LibraryScrollState.Saver) { LibraryScrollState() }
    // Multi-select hides the title block: leave its collapse alone meanwhile.
    SideEffect { scroll.suspended = selected.isNotEmpty() }
    // A different query, sort, filter, provider or view starts at its top: bring the
    // title and the labelled FAB back. (Skipped on first composition so rotation keeps it.)
    val viewKey = "${state.quickFilters}|${state.query}|${state.sort}|${state.downloadsView}|${state.grouped}|${state.providerName}|${state.posterView}"
    var lastViewKey by rememberSaveable { mutableStateOf(viewKey) }
    LaunchedEffect(viewKey) {
        if (viewKey != lastViewKey) {
            lastViewKey = viewKey
            scroll.expand()
        }
    }

    // Owned here so the exact scroll position drives the header; each view mode starts at its top.
    val gridState = key(state.posterView) { rememberSafeGridState() }

    // Tablet: grid or list on the left, the title page on the right.
    val config = LocalConfiguration.current
    val twoPane = config.screenWidthDp >= 840 && config.screenHeightDp >= 480
    // Looked up without the search so the page stays while the query changes.
    val pageGroup = remember(openGroupKey, shown, parsed, state.sort) {
        openGroupKey?.let { key ->
            val all = buildTitleGroups(shown, parsed, "", state.sort)
            // A file's own page stays open when a match turns it into a movie.
            all.firstOrNull { it.key == key } ?: all.firstOrNull { g -> g.files.any { "file:" + it.item.id == key } }
        }
    }
    // Only a restore after process death may page in a title that is not loaded yet, a few pages at most;
    // a title that was showing and vanished (removed, other service, signed out) closes the page at once.
    var pageSeen by remember(openGroupKey) { mutableStateOf(false) }
    if (pageGroup != null) pageSeen = true
    var restorePages by remember(openGroupKey) { mutableIntStateOf(0) }
    // The key this pageGroup was looked up for: a key set since (a title opened from Home) has not been looked up yet.
    val lookedUpKey = openGroupKey
    LaunchedEffect(lookedUpKey, pageGroup, state.canLoadMore, state.endReached, state.error, state.isInitialLoad, state.items.size) {
        if (lookedUpKey != null && lookedUpKey == openGroupKey && pageGroup == null && !state.isInitialLoad) {
            if (!pageSeen && state.canLoadMore && restorePages < RESTORE_PAGES) {
                restorePages++
                viewModel.loadMore()
            } else if (pageSeen || !state.isAppending) {
                openGroupKey = null
            }
        }
    }
    // Hoisted out of the page so a rotation that switches between overlay and two-pane keeps them.
    var pageSeasonKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pageSeason by rememberSaveable { mutableStateOf<Int?>(null) }
    val pageListState = androidx.compose.foundation.lazy.rememberLazyListState()
    var pageListKey by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openGroupKey) {
        if (openGroupKey != pageListKey) {
            pageListKey = openGroupKey
            pageListState.scrollToItem(0)
        }
    }
    fun closePage() {
        // Only the poster grid has a tile to give focus back to.
        returnFocusKey = if (state.posterView) openGroupKey else null
        openGroupKey = null
    }
    // Tablet back: selection first, then the page.
    BackHandler(enabled = openGroupKey != null && selected.isEmpty()) { closePage() }
    val page: @Composable () -> Unit = {
        val group = pageGroup
        if (group != null) {
            // Per-title scroll and season, not carried over to the next title.
            key(group.key) {
                TitlePage(
                    group = group,
                    meta = meta[group.info.groupKey],
                    downloadStates = downloadStates,
                    onDownload = ::handleEnqueue,
                    onPlay = { viewModel.play(it.item, it.info.displayTitle) },
                    zipFor = viewModel::zipFor,
                    onClose = ::closePage,
                    chosenSeason = pageSeason.takeIf { pageSeasonKey == group.key },
                    onSeasonChosen = { pageSeasonKey = group.key; pageSeason = it },
                    listState = pageListState,
                    onRemove = removeAction(group.files.map { it.item }, group.title) { confirmRemove = it },
                    removeLabel = if (state.local) stringResource(R.string.action_delete_device)
                        else stringResource(R.string.action_remove_from, state.providerName),
                    following = group.files.firstOrNull()
                        ?.takeIf { group.kind == MediaKind.SHOW }
                        ?.let { "${it.item.provider.name}|${group.info.groupKey}" in followed },
                    onToggleFollow = { viewModel.toggleFollow(group) },
                    playback = playback,
                    traktWatched = traktWatched,
                    onCopyLinks = viewModel::copyLinks,
                    onShareLink = if (isTv) null else viewModel::shareLink,
                    linkBusy = linkBusy
                )
            }
        } else if (openGroupKey != null) {
            // Waiting for the title to load.
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (twoPane) {
            MessageState(
                icon = Icons.Rounded.Movie,
                title = stringResource(R.string.title_pick),
                body = null,
                tone = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // D-pad: DOWN from the last row of posters or files reaches the Add button, which sits over the list's end.
    val fabFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize()) {
    Box(
        Modifier.weight(1f).fillMaxHeight()
            // The page covers the screen: keep the D-pad from reaching what is underneath.
            // canFocus alone stops at this box; the group's enter = Cancel also keeps D-pad moves from reaching its tiles.
            .then(
                if (!twoPane && openGroupKey != null) Modifier.focusProperties { canFocus = false; enter = { androidx.compose.ui.focus.FocusRequester.Cancel } }.focusGroup()
                else Modifier
            )
    ) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (selected.isEmpty()) {
                ExtendedFloatingActionButton(
                    expanded = !scroll.scrollingDown,
                    onClick = onAdd,
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.action_add)) },
                    modifier = Modifier.focusRequester(fabFocus).semantics { contentDescription = addDescription }
                )
            }
        },
        topBar = {
            if (selected.isNotEmpty()) {
                // Contextual bar while multi-selecting.
                TopAppBar(
                    // Just the number on one line; the full "N selected" is the spoken label (the long phrase wrapped on phones).
                    title = {
                        val full = stringResource(R.string.browse_selected, selected.size)
                        Text(selected.size.toString(), maxLines = 1, modifier = Modifier.semantics { contentDescription = full })
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    navigationIcon = {
                        IconButton(onClick = { selected = emptySet() }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.browse_cancel_selection))
                        }
                    },
                    actions = {
                        if (selected.size < selectable.size) {
                            IconButton(onClick = { selected = selectable.toSet() }) {
                                Icon(Icons.Rounded.SelectAll, contentDescription = stringResource(R.string.browse_select_all))
                            }
                        }
                        if (viewModel.canRemove(pickedItems)) {
                            val label = pluralRes(R.plurals.n_files, pickedItems.size, pickedItems.size)
                            IconButton(onClick = { confirmRemove = removeRequest(label, pickedItems) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.action_remove))
                            }
                        } else if (viewModel.canDelete(pickedItems)) {
                            val label = pluralRes(R.plurals.n_files, pickedItems.size, pickedItems.size)
                            IconButton(onClick = { confirmRemove = RemoveRequest(label, items = pickedItems, fromDevice = true) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.action_delete_device))
                            }
                        }
                        Box {
                            IconButton(onClick = { selectionMenu = true }) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.browse_more_actions))
                            }
                            DropdownMenu(expanded = selectionMenu, onDismissRequest = { selectionMenu = false }) {
                                if (pickedItems.none { it.provider == ProviderId.LOCAL }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_copy_all_links)) },
                                        leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                        enabled = !linkBusy,
                                        onClick = {
                                            viewModel.copyLinks(pickedItems)
                                            selectionMenu = false
                                            selected = emptySet()
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browse_mark_watched)) },
                                    leadingIcon = { Icon(Icons.Rounded.DoneAll, contentDescription = null) },
                                    onClick = {
                                        viewModel.markWatched(pickedItems, watched = true)
                                        selectionMenu = false
                                        selected = emptySet()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.browse_mark_unwatched)) },
                                    leadingIcon = { Icon(Icons.Rounded.RemoveDone, contentDescription = null) },
                                    onClick = {
                                        viewModel.markWatched(pickedItems, watched = false)
                                        selectionMenu = false
                                        selected = emptySet()
                                    }
                                )
                            }
                        }
                        FilledIconButton(
                            onClick = {
                                val picked = pickedItems.filter { downloadStates[it.id] == null }
                                handleEnqueue(picked)
                                selected = emptySet()
                            },
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = stringResource(R.string.action_download))
                        }
                    }
                )
            }
        }
    ) { padding ->
        // Only worth asking when there's a movie or show to put a poster on.
        val hasTitles = remember(parsed) { parsed.values.any { it.kind != MediaKind.OTHER || BareTitle.query(it) != null } }
        val promptVisible = showPosterPrompt && state.posterView && hasTitles
        // Keep the last jobs while the strip animates out.
        var lastJobs by remember { mutableStateOf(processing) }
        if (processing.isNotEmpty()) lastJobs = processing
        val promptRow: @Composable () -> Unit = {
            PosterPromptRow(
                onSetUp = { posterSetupOpen = true },
                onDismiss = viewModel::dismissPosterPrompt
            )
        }
        val processingStrip: @Composable () -> Unit = {
            ProcessingStrip(
                providerName = state.providerName,
                jobs = lastJobs,
                isWatched = { watchedJobs.isNotEmpty() && viewModel.isWatched(it) },
                onToggleWatch = viewModel::toggleWatch,
                onRemove = { job -> confirmRemove = RemoveRequest(job.name, job = job) },
                onAction = viewModel::controlJob
            )
        }
        // True when the poster grid or the list is what fills the screen.
        val contentShown = !state.isInitialLoad &&
            !(state.error != null && shown.isEmpty()) &&
            visible.isNotEmpty() &&
            if (state.posterView) groups.isNotEmpty() else sections.sumOf { it.items.size } > 0
        // Signed out the list is this device's files: say so, and offer the way in.
        val signInPrompt = !state.hasService
        val leading: (@Composable () -> Unit)? =
            if (promptVisible || processing.isNotEmpty()) {
                {
                    Column {
                        AnimatedVisibility(visible = promptVisible) { promptRow() }
                        AnimatedVisibility(visible = processing.isNotEmpty()) { processingStrip() }
                    }
                }
            } else null
        Column(
            modifier = Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .fillMaxSize()
                .nestedScroll(scroll.connection)
        ) {
            if (selected.isEmpty()) {
                // The title block scrolls away; the search field and controls below stay.
                CollapsingHeader(scroll) {
                    var serviceMenu by remember { mutableStateOf(false) }
                    ScreenHeader(
                        title = TabConfig.libraryLabel(serviceName ?: state.providerName, stringResource(R.string.tab_library)),
                        subtitle = if ((serviceName ?: state.providerName).isEmpty()) null else stringResource(R.string.tab_library),
                        onTitleClick = if ((serviceName ?: state.providerName).isNotEmpty()) ({ serviceMenu = true }) else null,
                        titleDescription = stringResource(R.string.service_switch_desc, serviceName ?: state.providerName),
                        titleMenu = { ServiceMenu(serviceMenu, { serviceMenu = false }, onConnect) }
                    ) {
                        // Pull down to refresh everywhere else; a TV remote can't
                        // pull, so it keeps the button.
                        if (isTv) {
                            IconButton(onClick = viewModel::refresh) {
                                Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.action_refresh))
                            }
                        }
                        HeaderNavActions(onOpenSettings, onOpenDownloads = onOpenDownloads, activeCount = activeDownloads)
                    }
                }
            }
            ControlBar(
                query = state.query,
                onQuery = viewModel::onQueryChange,
                sort = state.sort,
                onSort = viewModel::onSortChange,
                posterView = state.posterView,
                onTogglePosters = viewModel::onTogglePosterView,
                grouped = state.grouped,
                onToggleGroup = viewModel::onToggleGroup,
                downloadsView = state.downloadsView.takeIf { state.hasService },
                onToggleDownloads = viewModel::onToggleDownloads,
                quickFilters = state.quickFilters,
                onToggleQuick = viewModel::onToggleQuickFilter,
                onClearQuick = viewModel::clearQuickFilters,
                onSearchUp = {
                    // The title block (downloads, settings) collapses away while scrolling: bring it back so UP can reach it.
                    if (selected.isEmpty() && scroll.collapsed > 0f) {
                        clipScope.launch {
                            scroll.expand()
                            androidx.compose.runtime.withFrameNanos { }
                            androidx.compose.runtime.withFrameNanos { }
                            focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Up)
                        }
                        true
                    } else false
                }
            )
            if (state.searchingAll) {
                // Search covers the whole account: show that more is loading.
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.browse_searching_all, state.items.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            state.expiryWarning?.let { warning ->
                ExpiryBanner(
                    text = warning,
                    onRenew = { state.renewUrl?.let(uriHandler::openUri) },
                    onDismiss = viewModel::dismissExpiryWarning
                )
            }

            UpdateBanner()

            if (signInPrompt) SignInPrompt(onConnect)

            // In the empty, error and loading states these stay pinned; with content they
            // are the first items of the grid / list and scroll away with it.
            if (!contentShown) {
                AnimatedVisibility(visible = promptVisible) { promptRow() }
                AnimatedVisibility(visible = processing.isNotEmpty()) { processingStrip() }
            }

            // Material3 1.3.0's pull-to-refresh can leave its arrow stuck on
            // screen: a position update from the last drag event can land
            // after the release animation started and cancel it. Once the
            // finger is up and nothing is refreshing, put it away ourselves.
            val pullState = rememberPullToRefreshState()
            var fingerDown by remember { mutableStateOf(false) }
            LaunchedEffect(fingerDown, state.isRefreshing) {
                if (fingerDown || state.isRefreshing) return@LaunchedEffect
                kotlinx.coroutines.delay(PULL_SETTLE_MS)
                if (pullState.distanceFraction > 0f) pullState.animateToHidden()
            }
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::pullRefresh,
                state = pullState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusProperties {
                        exit = { dir ->
                            if (dir == androidx.compose.ui.focus.FocusDirection.Down && selected.isEmpty()) fabFocus
                            else androidx.compose.ui.focus.FocusRequester.Default
                        }
                    }
                    .focusGroup()
                    // Only watches whether a finger is down; never consumes.
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                fingerDown = event.changes.any { it.pressed }
                            }
                        }
                    }
            ) {
            // D-pad: when the list empties or fails while a row had focus, the message holds focus instead of it falling to the first tab.
            var hadItems by remember { mutableStateOf(false) }
            val held = hadItems
            SideEffect { hadItems = state.items.isNotEmpty() }
            when {
                state.isInitialLoad -> {
                    KeepHeaderOpen(scroll)
                    if (state.posterView) PosterSkeleton(gridSize = gridSize) else ListSkeleton()
                }
                state.error != null && state.items.isEmpty() -> PullableFill(scroll) {
                    ErrorState(state.error!!, Modifier.holdFocus(held)) { viewModel.clearError(); viewModel.refresh() }
                }
                shown.isEmpty() -> PullableFill(scroll) {
                    EmptyState(
                        providerName = state.providerName,
                        hint = state.emptyHint,
                        local = state.local,
                        onAdd = onAdd,
                        modifier = Modifier.holdFocus(held)
                    )
                }
                state.posterView -> {
                    if (groups.isEmpty()) {
                        PullableFill(scroll) {
                            if (stillLoading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            else NoMatches(state.query, state.quickFilters, viewModel::clearQuickFilters)
                        }
                    } else {
                        PosterGrid(
                            gridSize = gridSize,
                            gridState = gridState,
                            scroll = scroll,
                            groups = groups,
                            leading = leading,
                            meta = meta,
                            downloadStates = downloadStates,
                            isAppending = state.isAppending,
                            endReached = state.endReached,
                            onRequestMeta = { viewModel.requestMeta(it.info) },
                            onOpen = { group ->
                                if (selected.isNotEmpty()) {
                                    val ids = group.files.map { it.item.id }
                                    selected = if (ids.all { it in selected }) selected - ids.toSet() else selected + ids
                                } else {
                                    openGroupKey = group.key
                                }
                            },
                            onLoadMore = viewModel::loadMore,
                            selectedKeys = remember(groups, selected) {
                                groups.filter { g -> g.files.isNotEmpty() && g.files.all { it.item.id in selected } }.map { it.key }.toSet()
                            },
                            onLongPress = { group -> selected = selected + group.files.map { it.item.id } },
                            returnFocusKey = returnFocusKey,
                            onFocusReturned = { returnFocusKey = null },
                            // Not while searching: results come first then.
                            header = if (state.query.isBlank() && (continueWatching.isNotEmpty() || comingUp.isNotEmpty())) {
                                {
                                    androidx.compose.foundation.layout.Column {
                                        ContinueWatchingRow(
                                            entries = continueWatching,
                                            meta = meta,
                                            onRequestMeta = viewModel::requestMeta,
                                            onPlay = viewModel::playSaved,
                                            onRemove = viewModel::forgetPlayback
                                        )
                                        UpcomingRow(entries = comingUp, meta = meta, onRequestMeta = viewModel::requestMeta)
                                    }
                                }
                            } else null
                        )
                    }
                }
                else -> {
                    if (sections.sumOf { it.items.size } == 0) {
                        PullableFill(scroll) {
                            if (stillLoading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                            else NoMatches(state.query, state.quickFilters, viewModel::clearQuickFilters)
                        }
                    } else {
                        SectionList(
                            sections = sections,
                            leading = leading,
                            parsed = parsed,
                            grouped = state.grouped,
                            isAppending = state.isAppending,
                            endReached = state.endReached,
                            downloadStates = downloadStates,
                            onEnqueue = { handleEnqueue(listOf(it)) },
                            canRemove = { viewModel.canRemove(listOf(it)) },
                            providerName = state.providerName,
                            // Never deletes by itself: opens the same confirmation as the other remove buttons.
                            onSwipeRemove = { item -> confirmRemove = removeRequest(parsed[item.id]?.displayTitle ?: item.filename, listOf(item)) },
                            selected = selected,
                            onOpen = { item ->
                                if (selected.isNotEmpty()) {
                                    selected = if (item.id in selected) selected - item.id else selected + item.id
                                } else {
                                    parsed[item.id]?.let { openFile = ParsedItem(item, it) }
                                }
                            },
                            onLongPress = { item -> selected = selected + item.id },
                            onLoadMore = viewModel::loadMore,
                            scroll = scroll
                        )
                    }
                }
            }
            }
        }
    }
    }
    if (twoPane) Box(Modifier.weight(1f).fillMaxHeight()) { page() }
    }
    if (!twoPane && openGroupKey != null) {
        Box(
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                // Any pointer handler stops hit-testing here, so nothing reaches the Library underneath. It must not
                // consume events itself: consuming every move made drags that start on a button or text never scroll.
                .pointerInput(Unit) {}
        ) {
            page()
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
    }
    }

    if (posterSetupOpen) {
        PosterSetupSheet(
            onDismiss = { posterSetupOpen = false },
            onSaved = viewModel::onPostersEnabled
        )
    }

    openFile?.let { f ->
        FileInfoDialog(
            file = f,
            state = downloadStates[f.item.id],
            onDownload = { handleEnqueue(listOf(f.item)); openFile = null },
            onPlay = { viewModel.play(f.item, f.info.displayTitle); openFile = null },
            onCopyLink = if (f.item.provider == ProviderId.LOCAL) null else { { viewModel.copyLinks(listOf(f.item)) } },
            onShareLink = if (f.item.provider == ProviderId.LOCAL || isTv) null else { { viewModel.shareLink(f.item) } },
            linkBusy = linkBusy,
            onDismiss = { openFile = null },
            onRemove = removeAction(listOf(f.item), f.info.displayTitle) { confirmRemove = it; openFile = null },
            removeLabel = stringResource(if (state.local) R.string.action_delete_device else R.string.action_remove)
        )
    }

    spaceWarning?.let { w -> SpaceWarningDialog(w, viewModel::confirmSpaceWarning, viewModel::dismissSpaceWarning) }

    confirmRemove?.let { req ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = {
                Text(
                    if (req.fromDevice) stringResource(R.string.delete_device_title)
                    else stringResource(R.string.remove_title, state.providerName)
                )
            },
            text = {
                Text(
                    if (req.fromDevice) stringResource(R.string.delete_device_body, req.label)
                    else when {
                        req.scope?.files != null -> stringResource(R.string.remove_body_torrent_n, req.label, state.providerName, req.scope.files)
                        req.scope?.wholeTorrent == true -> stringResource(R.string.remove_body_torrent, req.label, state.providerName)
                        else -> stringResource(R.string.remove_body, req.label, state.providerName)
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    req.items?.let(if (req.fromDevice) viewModel::deleteFromDevice else viewModel::removeFromService)
                    req.job?.let(viewModel::removeJob)
                    confirmRemove = null
                    openGroupKey = null
                    if (req.items != null) selected = selected - req.items.map { it.id }.toSet()
                }) {
                    Text(
                        stringResource(if (req.fromDevice) R.string.action_delete_device else R.string.action_remove),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    pendingPermission?.let { items ->
        AllFilesAccessDialog(
            onPickFolder = {
                viewModel.awaitFolderFor(items)
                pendingPermission = null
                pickFolder.launch(null)
            },
            onUseAppStorage = {
                viewModel.useAppStorage(StorageAccess.appStorageDir(context), items)
                pendingPermission = null
            },
            onDismiss = { pendingPermission = null }
        )
    }
}

// --- list view ----------------------------------------------------------------

@Composable
private fun SectionList(
    sections: List<BrowseSection>,
    leading: (@Composable () -> Unit)?,
    parsed: Map<String, ReleaseInfo>,
    grouped: Boolean,
    isAppending: Boolean,
    endReached: Boolean,
    downloadStates: Map<String, DownloadState>,
    onEnqueue: (DownloadItem) -> Unit,
    canRemove: (DownloadItem) -> Boolean,
    providerName: String,
    onSwipeRemove: (DownloadItem) -> Unit,
    selected: Set<String>,
    onOpen: (DownloadItem) -> Unit,
    onLongPress: (DownloadItem) -> Unit,
    onLoadMore: () -> Unit,
    scroll: LibraryScrollState
) {
    val listState = rememberLazyListState()

    // Exact list position: top (fling or programmatic) or nothing to scroll brings the header back.
    TrackLibraryScroll(
        scroll,
        atTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        cannotScroll = { !listState.canScrollForward && !listState.canScrollBackward }
    )

    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastIndex ->
                val total = listState.layoutInfo.totalItemsCount
                if (total > 0 && lastIndex >= total - 4) onLoadMore()
            }
    }

    @Composable
    fun row(item: DownloadItem, indent: Boolean, prefix: String?) = ItemRow(
        item = item,
        info = parsed[item.id],
        indent = indent,
        secondaryPrefix = prefix,
        downloadState = downloadStates[item.id],
        selectionMode = selected.isNotEmpty(),
        isSelected = item.id in selected,
        onEnqueue = onEnqueue,
        removable = canRemove(item),
        providerName = providerName,
        onSwipeRemove = onSwipeRemove,
        onOpen = onOpen,
        onLongPress = onLongPress
    )

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = 88.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Keys: "fixed:" for single items, "item:"/"ep:" for files, so ids and names can't collide.
        if (leading != null) {
            item(key = "fixed:leading") { Box(Modifier.animateItem()) { leading() } }
        }
        sections.forEach { section ->
            when (section) {
                is BrowseSection.Show -> if (grouped) {
                    item(key = "fixed:show:${section.showKey}") { SectionHeader(section.showDisplay) }
                    items(section.episodes, key = { "ep:${section.showKey}:${it.item.id}" }) { ep ->
                        val label = buildString {
                            if (ep.season != null) append("S").append(ep.season).append(" · ")
                            append("E").append(ep.episode)
                        }
                        Box(Modifier.animateItem()) { row(ep.item, indent = true, prefix = label) }
                    }
                } else {
                    items(section.items, key = { "item:" + it.id }) { item -> Box(Modifier.animateItem()) { row(item, indent = false, prefix = null) } }
                }
                is BrowseSection.Loose -> {
                    if (grouped && section.items.isNotEmpty()) {
                        item(key = "fixed:loose-header") { SectionHeader(stringResource(R.string.browse_other)) }
                    }
                    items(section.items, key = { "item:" + it.id }) { item -> Box(Modifier.animateItem()) { row(item, indent = grouped, prefix = null) } }
                }
            }
        }
        item(key = "fixed:footer") {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                when {
                    isAppending -> CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    endReached -> Text(
                        stringResource(R.string.browse_end_of_list),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)
    )
}

/**
 * One file. Shows the tidied title ("The Bear · S02E05") and quality instead
 * of the raw release name; tapping opens the raw name + details.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
    item: DownloadItem,
    info: ReleaseInfo?,
    indent: Boolean,
    secondaryPrefix: String?,
    downloadState: DownloadState?,
    selectionMode: Boolean,
    isSelected: Boolean,
    onEnqueue: (DownloadItem) -> Unit,
    removable: Boolean,
    providerName: String,
    onSwipeRemove: (DownloadItem) -> Unit,
    onOpen: (DownloadItem) -> Unit,
    onLongPress: (DownloadItem) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    // Start to end downloads, end to start removes (both follow the layout direction). Not while selecting.
    val canDownload = downloadState == null && !selectionMode
    val canRemoveSwipe = removable && !selectionMode
    val currentItem by rememberUpdatedState(item)
    val currentEnqueue by rememberUpdatedState(onEnqueue)
    val currentRemove by rememberUpdatedState(onSwipeRemove)
    // A full-width drag reports its target twice: act once per gesture, re-armed when the row has settled.
    var handled by remember { mutableStateOf(false) }
    val dismissState = rememberSwipeToDismissBoxState(confirmValueChange = { target ->
        if (target != SwipeToDismissBoxValue.Settled && !handled) {
            handled = true
            if (target == SwipeToDismissBoxValue.StartToEnd) currentEnqueue(currentItem) else currentRemove(currentItem)
        }
        false // always springs back: the row's real state comes from the data (a pill), or the dialog's answer
    })
    LaunchedEffect(dismissState.targetValue) {
        if (dismissState.targetValue == SwipeToDismissBoxValue.Settled) handled = false
    }
    val downloadLabel = stringResource(R.string.action_download)
    val removeLabel = stringResource(R.string.action_remove_from, providerName)
    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = canDownload,
        enableDismissFromEndToStart = canRemoveSwipe,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 20.dp else 12.dp, end = 12.dp, top = 3.dp, bottom = 3.dp)
            .clip(MaterialTheme.shapes.medium),
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val removing = direction == SwipeToDismissBoxValue.EndToStart
            if (direction != SwipeToDismissBoxValue.Settled) {
                Box(
                    Modifier.fillMaxSize().background(if (removing) cs.errorContainer else cs.primaryContainer).padding(horizontal = 20.dp),
                    contentAlignment = if (removing) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Icon(
                        if (removing) Icons.Rounded.DeleteOutline else Icons.Rounded.Download,
                        contentDescription = null,
                        tint = if (removing) cs.onErrorContainer else cs.onPrimaryContainer
                    )
                }
            }
        }
    ) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) cs.secondaryContainer else cs.surfaceContainerLow)
            .combinedClickable(onClick = { onOpen(item) }, onLongClick = { onLongPress(item) })
            .semantics {
                // The swipes for TalkBack and switch users.
                customActions = listOfNotNull(
                    if (canDownload) CustomAccessibilityAction(downloadLabel) { onEnqueue(item); true } else null,
                    if (canRemoveSwipe) CustomAccessibilityAction(removeLabel) { onSwipeRemove(item); true } else null
                )
            }
            .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selectionMode) {
            Checkbox(checked = isSelected, onCheckedChange = { onOpen(item) })
        } else {
            IconBadge(
                icon = when {
                    secondaryPrefix != null -> Icons.Rounded.Tv
                    info?.isVideo == true -> Icons.Rounded.Movie
                    else -> Icons.Rounded.Description
                },
                container = cs.surfaceContainerHighest,
                tint = cs.primary,
                size = 40.dp
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = info?.displayTitle ?: item.filename,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = listOfNotNull(
                secondaryPrefix,
                info?.qualityLabel?.ifEmpty { null },
                formatSize(item.filesize),
                // "Torrent · <name>": the title already identifies the file, so keep only the source.
                item.host.let { if (info != null && info.displayTitle.isNotBlank()) withoutOwnFilename(it, item.filename) else it }.ifEmpty { null }
            ).joinToString(" · ")
            Text(
                text = subtitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selectionMode) {
            // No per-row buttons while selecting.
        } else if (downloadState != null) {
            Spacer(Modifier.width(8.dp))
            DownloadStatePill(downloadState)
        } else {
            FilledTonalIconButton(onClick = { onEnqueue(item) }) {
                Icon(Icons.Rounded.Download, contentDescription = stringResource(R.string.action_download))
            }
        }
    }
    }
}

@Composable
private fun FileInfoDialog(
    file: ParsedItem,
    state: DownloadState?,
    onDownload: () -> Unit,
    onPlay: () -> Unit,
    onCopyLink: (() -> Unit)?,
    onShareLink: (() -> Unit)?,
    linkBusy: Boolean,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)? = null,
    removeLabel: String = ""
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                if (file.info.isVideo) Icons.Rounded.Movie else Icons.Rounded.Description,
                contentDescription = null
            )
        },
        title = { Text(file.info.displayTitle) },
        text = {
            Column {
                Text(file.item.filename, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    listOfNotNull(
                        file.info.qualityLabel.ifEmpty { null },
                        formatSize(file.item.filesize),
                        file.item.host.ifEmpty { null }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (onCopyLink != null || onShareLink != null) {
                    Spacer(Modifier.height(4.dp))
                    Row {
                        if (onCopyLink != null) {
                            TextButton(onClick = onCopyLink, enabled = !linkBusy) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_copy_link))
                            }
                        }
                        if (onShareLink != null) {
                            TextButton(onClick = onShareLink, enabled = !linkBusy) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_share_link))
                            }
                        }
                        if (linkBusy) {
                            CircularProgressIndicator(Modifier.padding(start = 8.dp).size(20.dp).align(Alignment.CenterVertically), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (state == null) {
                TextButton(onClick = onDownload) { Text(stringResource(R.string.action_download)) }
            } else {
                TextButton(onClick = onDismiss, enabled = false) { Text(state.badgeLabel()) }
            }
        },
        dismissButton = {
            Row {
                if (onRemove != null) {
                    TextButton(onClick = onRemove) {
                        Text(removeLabel, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (file.info.isVideo) TextButton(onClick = onPlay) { Text(stringResource(R.string.action_play)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
        }
    )
}

// --- empty / loading / error / dialog -----------------------------------------

@Composable
private fun ExpiryBanner(text: String, onRenew: () -> Unit, onDismiss: () -> Unit) {
    val onContainer = MaterialTheme.colorScheme.onErrorContainer
    BannerCard(
        icon = Icons.Rounded.WarningAmber,
        text = text,
        container = MaterialTheme.colorScheme.errorContainer,
        onContainer = onContainer
    ) {
        TextButton(
            onClick = onRenew,
            colors = ButtonDefaults.textButtonColors(contentColor = onContainer)
        ) { Text(stringResource(R.string.action_renew), fontWeight = FontWeight.Bold) }
        IconButton(onClick = onDismiss) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_dismiss))
        }
    }
}

/**
 * Screens with nothing to scroll (empty, error, no matches) inside a
 * full-height scroll area, so pull to refresh works on them too.
 */
@Composable
private fun PullableFill(scroll: LibraryScrollState, content: @Composable () -> Unit) {
    KeepHeaderOpen(scroll)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(height)) { content() }
        }
    }
}

@Composable
private fun NoMatches(query: String, filters: Set<QuickFilter>, onClearFilters: () -> Unit) {
    if (filters.isEmpty()) {
        MessageState(
            icon = Icons.Rounded.SearchOff,
            title = stringResource(R.string.browse_no_matches, query),
            body = null,
            tone = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        // Says which chips are hiding everything, and clears them in one tap.
        val names = filters.sorted().map { it.label() }.joinToString(" + ")
        MessageState(
            icon = Icons.Rounded.SearchOff,
            title = stringResource(R.string.filters_no_match, names),
            body = null,
            tone = MaterialTheme.colorScheme.onSurfaceVariant,
            action = { Button(onClick = onClearFilters) { Text(stringResource(R.string.action_clear)) } }
        )
    }
}

/** First-run friendly: says what goes here and offers the obvious next step. */
@Composable
private fun EmptyState(providerName: String, hint: String, local: Boolean, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    MessageState(
        modifier = modifier,
        icon = Icons.Rounded.VideoLibrary,
        title = stringResource(R.string.browse_empty_title),
        body = if (local) hint else stringResource(
            R.string.browse_empty_body,
            providerName.ifEmpty { stringResource(R.string.browse_your_service) }
        ) + " " + hint,
        action = {
            Button(onClick = onAdd) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.browse_empty_add))
            }
        }
    )
}

@Composable
private fun ErrorState(message: String, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    MessageState(
        modifier = modifier,
        icon = Icons.Rounded.CloudOff,
        title = message,
        body = null,
        tone = MaterialTheme.colorScheme.error,
        action = {
            FilledTonalButton(onClick = onRetry) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_retry))
            }
        }
    )
}

@Composable
internal fun AllFilesAccessDialog(
    onPickFolder: () -> Unit,
    onUseAppStorage: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
        title = { Text(stringResource(R.string.storage_title)) },
        text = {
            Column {
                Text(stringResource(R.string.storage_body))
                Spacer(Modifier.height(16.dp))
                // Two choices, easiest first; buttons stacked so long labels fit.
                Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.storage_pick_folder))
                }
                OutlinedButton(onClick = onUseAppStorage, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.storage_use_app))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

// --- list-view grouping (unchanged behaviour) ---------------------------------

/**
 * Filter -> sort -> (optional) group. Pure transform; safe to call from `remember`.
 */
private fun buildSections(
    items: List<DownloadItem>,
    query: String,
    sort: SortOrder,
    grouped: Boolean
): List<BrowseSection> {
    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) items else items.filter {
        it.filename.lowercase().contains(q) || it.host.lowercase().contains(q)
    }
    val sorted = filtered.sortedWith(sortComparator(sort))
    if (!grouped) return listOf(BrowseSection.Loose(sorted))

    val episodes = mutableMapOf<String, MutableList<SeriesGrouper.Episode>>()
    val displayNames = mutableMapOf<String, String>()
    val loose = mutableListOf<DownloadItem>()
    sorted.forEach { item ->
        val ep = SeriesGrouper.classify(item)
        if (ep != null) {
            episodes.getOrPut(ep.showKey) { mutableListOf() } += ep
            displayNames.putIfAbsent(ep.showKey, ep.showDisplay)
        } else {
            loose += item
        }
    }
    val showSections = episodes.map { (key, eps) ->
        BrowseSection.Show(
            showKey = key,
            showDisplay = displayNames[key].orEmpty(),
            episodes = eps.sortedWith(compareBy({ it.season ?: Int.MAX_VALUE }, { it.episode }))
        )
    }
    return if (loose.isEmpty()) showSections else showSections + BrowseSection.Loose(loose)
}

private fun sortComparator(sort: SortOrder): Comparator<DownloadItem> = when (sort) {
    SortOrder.DATE_DESC -> compareByDescending { it.addedAt.orEmpty() }
    SortOrder.DATE_ASC -> compareBy { it.addedAt.orEmpty() }
    SortOrder.NAME_ASC -> compareBy { it.filename.lowercase() }
    SortOrder.NAME_DESC -> compareByDescending { it.filename.lowercase() }
    SortOrder.SIZE_DESC -> compareByDescending { it.filesize }
    SortOrder.SIZE_ASC -> compareBy { it.filesize }
}

/** What the "remove from service" dialog is about: library files or a processing job. */
private data class RemoveRequest(
    val label: String,
    val items: List<com.abhinavxt.debforge.domain.DownloadItem>? = null,
    val job: com.abhinavxt.debforge.data.provider.RemoteJob? = null,
    /** Delete the downloaded files from this device instead (the downloads view). */
    val fromDevice: Boolean = false,
    /** What removing reaches beyond the picked files (service removals of files). */
    val scope: RemovalScope? = null
)

/** Pages a restored title page may load to find its title. */
private const val RESTORE_PAGES = 3

/** After the finger lifts, give the pull indicator this long to settle by itself. */
private const val PULL_SETTLE_MS = 400L

/** Drops only a trailing " · <filename>" segment from a source label; every other segment stays. */
internal fun withoutOwnFilename(host: String, filename: String): String {
    val parts = host.split(" · ")
    return if (parts.last() == filename) parts.dropLast(1).joinToString(" · ") else host
}

@Composable
private fun SignInPrompt(onConnect: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.browse_signin_prompt), style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onConnect) { Text(stringResource(R.string.browse_signin_button)) }
    }
}
