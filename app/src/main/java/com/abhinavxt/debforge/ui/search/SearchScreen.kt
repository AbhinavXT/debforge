package com.abhinavxt.debforge.ui.search

import androidx.compose.foundation.horizontalScroll
import com.abhinavxt.debforge.domain.SearchKind
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Close
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.ui.settings.SettingsTarget
import com.abhinavxt.debforge.domain.SearchQuality
import com.abhinavxt.debforge.domain.SearchResult
import com.abhinavxt.debforge.ui.browse.formatSize
import com.abhinavxt.debforge.ui.components.HeaderNavActions
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.ScreenHeader
import com.abhinavxt.debforge.ui.components.SearchPill
import com.abhinavxt.debforge.ui.components.StatusPill
import com.abhinavxt.debforge.ui.pluralRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material3.AssistChip
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import com.abhinavxt.debforge.ui.components.BannerCard
import com.abhinavxt.debforge.ui.discover.TitleRows
import com.abhinavxt.debforge.ui.discover.TitlesViewModel
import com.abhinavxt.debforge.ui.discover.firstFocus
import com.abhinavxt.debforge.ui.player.focusRing
import com.abhinavxt.debforge.ui.posters.PosterSetupSheet

/**
 * Search tab: type a title, pick a result, and the Add dialog takes it from
 * there ([onAdd] gets the magnet). With a TMDB key the empty page is rows of
 * movies and shows; picking a poster searches for it. Without a search source
 * it explains what one is and offers [onOpenSettings].
 */
@Composable
fun SearchScreen(
    onAdd: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
    activeDownloads: Int,
    onOpenWatchlist: () -> Unit = {},
    viewModel: SearchViewModel = hiltViewModel(),
    titles: TitlesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val available by viewModel.available.collectAsStateWithLifecycle()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    val followOffer by viewModel.followOffer.collectAsStateWithLifecycle()
    val browse by titles.state.collectAsStateWithLifecycle()
    val wanted by titles.wanted.collectAsStateWithLifecycle()
    val busy by titles.busy.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    var keySetup by remember { mutableStateOf(false) }

    // The browse rows' scroll lives here, above the switch to results and back.
    val listState = rememberLazyListState()
    val rowStates = remember { mutableMapOf<String, LazyListState>() }
    DisposableEffect(Unit) {
        onDispose { rowStates.forEach { (row, s) -> titles.rowScroll[row] = s.firstVisibleItemIndex } }
    }
    // Want to watch and the recent chips arrive above what is on screen: a list still at its top shows them.
    // Not while a card holds D-pad focus, which scrolling would carry off screen.
    val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
    var rowsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(wanted.isEmpty(), recent.isEmpty()) {
        withFrameNanos { }
        if ((touch || !rowsFocused) && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0) {
            listState.scrollToItem(0)
        }
    }

    // Set while the box is being edited, so rows that come back under it don't take D-pad focus.
    var editing by remember { mutableStateOf(false) }
    BackHandler(state.title != null || state.searched != null) {
        editing = false
        viewModel.backToBrowse()
    }

    val openSettings = {
        SettingsTarget.section.value = SettingsTarget.SEARCH_SOURCES
        onOpenSettings()
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = stringResource(R.string.tab_search)) {
            IconButton(onClick = onOpenWatchlist) {
                Icon(Icons.Rounded.Bookmarks, contentDescription = stringResource(R.string.watchlist_title))
            }
            HeaderNavActions(onOpenSettings, onOpenDownloads = onOpenDownloads, activeCount = activeDownloads)
        }
        val hasSource = available ?: return@Column
        val hasKey = browse.hasKey
        val picked = state.title
        if (!hasSource && picked == null && hasKey != true) {
            // Nothing to search with and nothing to browse. While the key is unknown, nothing flashes up.
            if (hasKey == false) NeedsSource(openSettings, Modifier.fillMaxSize())
            return@Column
        }

        if (hasSource) {
            SearchPill(
                query = state.query,
                onQuery = { q ->
                    editing = true
                    viewModel.onQueryChange(q)
                    // Emptying the box drops a typed search, so Back has nothing left to undo.
                    if (q.isEmpty() && state.title == null && state.searched != null) {
                        val kind = state.kind
                        viewModel.backToBrowse()
                        viewModel.onKind(kind)
                    }
                },
                placeholder = stringResource(R.string.search_hint),
                clearDescription = stringResource(R.string.action_clear),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                onSearch = {
                    keyboard?.hide()
                    viewModel.submit()
                }
            )
            // A picked title says what it is; its header has the season.
            if (picked == null) KindRow(
                kind = state.kind,
                onKind = viewModel::onKind,
                season = state.season,
                onSeason = viewModel::onSeason,
                episode = state.episode,
                onEpisode = viewModel::onEpisode
            )
        }

        val browsing = picked == null && hasKey == true &&
            (!hasSource || (!state.loading && (state.searched == null || state.query.isBlank())))
        if (browsing) {
            TitleRows(
                state = browse,
                wanted = wanted,
                listState = listState,
                rowState = { row -> rowStates.getOrPut(row) { LazyListState(titles.rowScroll[row] ?: 0) } },
                focusKey = titles.lastOpenedKey,
                grabFocus = !editing && state.query.isEmpty() && state.searched == null,
                onOpen = { key, title, imdb ->
                    titles.lastOpenedKey = key
                    editing = false
                    keyboard?.hide()
                    viewModel.searchTitle(title, imdb)
                },
                onShown = titles::onShown,
                onRetry = titles::retry,
                onSetUpKey = { keySetup = true },
                onOpenWatchlist = onOpenWatchlist,
                modifier = Modifier.weight(1f).onFocusChanged { rowsFocused = it.hasFocus }
            ) {
                if (!hasSource) item(key = "needsSource") {
                    BannerCard(
                        icon = Icons.Rounded.Search,
                        text = stringResource(R.string.search_needs_source_title),
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        onContainer = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        TextButton(onClick = openSettings) { Text(stringResource(R.string.search_open_settings)) }
                    }
                } else if (recent.isNotEmpty()) item(key = "recent") {
                    RecentChips(
                        recent = recent,
                        onRun = { keyboard?.hide(); viewModel.runRecent(it) },
                        onRemove = viewModel::removeRecent,
                        onClear = viewModel::clearRecent
                    )
                }
            }
        } else {
            if (hasKey == false && picked == null && state.searched == null) KeyHint(onClick = { keySetup = true })

            val showRecent = picked == null && hasKey != true && state.query.isBlank() && recent.isNotEmpty() && !state.loading
            val shown = state.shown
            val message: (@Composable () -> Unit)? = when {
                !hasSource && picked != null -> ({ NeedsSource(openSettings) })
                // A picked title is being looked up until its search starts.
                state.loading || (picked != null && state.searched == null) -> ({
                    Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() }
                })
                showRecent -> ({
                    RecentList(
                        recent = recent,
                        onRun = { keyboard?.hide(); viewModel.runRecent(it) },
                        onRemove = viewModel::removeRecent,
                        onClear = viewModel::clearRecent
                    )
                })
                state.results.isEmpty() && state.failures.isNotEmpty() -> ({
                    MessageState(
                        icon = Icons.Rounded.CloudOff,
                        title = state.failures.first(),
                        body = state.failures.drop(1).joinToString("\n").ifEmpty { null },
                        tone = MaterialTheme.colorScheme.error,
                        action = {
                            FilledTonalButton(onClick = viewModel::submit) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text(stringResource(R.string.action_retry))
                            }
                        }
                    )
                })
                state.searched == null -> ({
                    MessageState(
                        icon = Icons.Rounded.Search,
                        title = stringResource(R.string.search_start_title),
                        body = stringResource(R.string.search_start_body)
                    )
                })
                state.results.isEmpty() -> ({
                    MessageState(
                        icon = Icons.Rounded.SearchOff,
                        title = stringResource(R.string.search_nothing_found, state.searched!!),
                        body = null,
                        tone = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                })
                shown.isEmpty() -> ({
                    MessageState(
                        icon = Icons.Rounded.SearchOff,
                        title = stringResource(R.string.search_nothing_filtered),
                        body = null,
                        tone = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                })
                else -> null
            }
            val controls: @Composable () -> Unit = {
                if (state.results.isNotEmpty() && !showRecent && hasSource) {
                    if (state.checkingCache || state.failures.isNotEmpty() || state.cacheFailed.isNotEmpty()) {
                        Notes(state.checkingCache, state.failures, state.cacheFailed, viewModel::retryCacheCheck)
                    }
                    Filters(
                        quality = state.quality,
                        onQuality = viewModel::onQuality,
                        cachedOnly = state.cachedOnly,
                        onToggleCachedOnly = viewModel::onToggleCachedOnly
                    )
                }
            }
            val results: LazyListScope.() -> Unit = {
                followOffer?.let { offer ->
                    item(key = "follow") { FollowCard(offer, onToggle = { viewModel.toggleFollow(offer) }) }
                }
                items(shown, key = { it.hash }) { result ->
                    ResultRow(result, onClick = { onAdd(result.magnet) })
                }
            }

            if (picked != null) {
                // The header scrolls away with the results: a phone on its side has no room to keep it.
                key(picked.title.kind, picked.title.tmdbId) {
                    // D-pad: a newly picked title starts on its button. Asked for above the list, as the
                    // header is composed again every time it scrolls back into view.
                    val first = firstFocus(true)
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                        item(key = "title") {
                            TitleHeader(
                                picked = picked,
                                wanted = wanted.any { it.tmdbId == picked.title.tmdbId && it.kind == picked.title.kind },
                                busy = "${picked.title.kind.name}:${picked.title.tmdbId}" in busy,
                                onToggleWanted = { titles.toggleWanted(picked.title) },
                                season = state.season,
                                onSeason = viewModel::onSeason,
                                buttonModifier = first
                            )
                        }
                        item(key = "controls") { controls() }
                        if (message != null) item(key = "message") { message() } else results()
                    }
                }
            } else {
                controls()
                if (message != null) message()
                else LazyColumn(
                    contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp),
                    modifier = Modifier.fillMaxSize(),
                    content = results
                )
            }
        }
    }

    if (keySetup) PosterSetupSheet(onDismiss = { keySetup = false }, onSaved = titles::reload)
}

@Composable
private fun NeedsSource(onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    MessageState(
        icon = Icons.Rounded.Search,
        title = stringResource(R.string.search_needs_source_title),
        body = stringResource(R.string.search_needs_source_body),
        modifier = modifier,
        action = { Button(onClick = onOpenSettings) { Text(stringResource(R.string.search_open_settings)) } }
    )
}

/** Without a TMDB key there are no posters to browse: one line says how to get them. */
@Composable
private fun KeyHint(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 8.dp)) {
        Text(stringResource(R.string.search_tmdb_hint))
    }
}

/** Recent searches as a line of chips above the rows: tap to run one again, hold to forget it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentChips(recent: List<String>, onRun: (String) -> Unit, onRemove: (String) -> Unit, onClear: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            stringResource(R.string.search_recent),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        recent.forEach { q ->
            key(q) {
                val remove = stringResource(R.string.search_remove_recent, q)
                val source = remember { MutableInteractionSource() }
                Surface(
                    color = Color.Transparent,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .focusRing(source, MaterialTheme.shapes.small)
                        .clip(MaterialTheme.shapes.small)
                        .combinedClickable(
                            interactionSource = source,
                            indication = LocalIndication.current,
                            onLongClickLabel = remove,
                            onLongClick = { onRemove(q) },
                            onClick = { onRun(q) }
                        )
                ) {
                    Text(
                        q,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp).padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
        AssistChip(onClick = onClear, label = { Text(stringResource(R.string.search_clear_recent)) })
    }
}

/** All / Movies / Shows, and for shows the season and episode. */
@Composable
private fun KindRow(
    kind: SearchKind,
    onKind: (SearchKind) -> Unit,
    season: Int?,
    onSeason: (Int?) -> Unit,
    episode: Int?,
    onEpisode: (Int?) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SearchKind.entries.forEach { k ->
            FilterChip(
                selected = kind == k,
                onClick = { onKind(k) },
                label = {
                    Text(stringResource(when (k) {
                        SearchKind.ALL -> R.string.search_kind_all
                        SearchKind.MOVIE -> R.string.search_kind_movies
                        SearchKind.SHOW -> R.string.search_kind_shows
                    }))
                }
            )
        }
        if (kind == SearchKind.SHOW) {
            NumberPicker(
                value = season,
                range = 1..MAX_SEASON,
                anyLabel = stringResource(R.string.search_season_any),
                label = { stringResource(R.string.search_season, it) },
                onPick = onSeason
            )
            if (season != null) {
                NumberPicker(
                    value = episode,
                    range = 1..MAX_EPISODE,
                    anyLabel = stringResource(R.string.search_episode_any),
                    label = { stringResource(R.string.search_episode, it) },
                    onPick = onEpisode
                )
            }
        }
    }
}

/** A chip that opens "Any, 1, 2, …"; null = any. */
@Composable
internal fun NumberPicker(
    value: Int?,
    range: IntRange,
    anyLabel: String,
    label: @Composable (Int) -> String,
    onPick: (Int?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = value != null,
            onClick = { expanded = true },
            trailingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
            label = { Text(if (value == null) anyLabel else label(value)) }
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(anyLabel) },
                leadingIcon = { if (value == null) Icon(Icons.Rounded.Check, contentDescription = null) },
                onClick = { onPick(null); expanded = false }
            )
            range.forEach { n ->
                DropdownMenuItem(
                    text = { Text(label(n)) },
                    leadingIcon = { if (value == n) Icon(Icons.Rounded.Check, contentDescription = null) },
                    onClick = { onPick(n); expanded = false }
                )
            }
        }
    }
}

/** Recent searches while the box is empty: tap to run one again. */
@Composable
private fun RecentList(recent: List<String>, onRun: (String) -> Unit, onRemove: (String) -> Unit, onClear: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.search_recent),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClear) { Text(stringResource(R.string.search_clear_recent)) }
            }
        }
        items(recent, key = { it }) { q ->
            Surface(onClick = { onRun(q) }, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.size(16.dp))
                    Text(q, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onRemove(q) }) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.search_remove_recent, q))
                    }
                }
            }
        }
    }
}

/** "Follow The Bear": new episodes are then found and added to the service by themselves. */
@Composable
private fun FollowCard(offer: FollowOffer, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.secondaryContainer,
        contentColor = cs.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(offer.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(
                        if (offer.following) R.string.search_following_body else R.string.search_follow_body,
                        offer.serviceName
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(Modifier.size(12.dp))
            if (offer.following) {
                OutlinedButton(onClick = onToggle) { Text(stringResource(R.string.follow_unfollow)) }
            } else {
                Button(onClick = onToggle) { Text(stringResource(R.string.follow_action)) }
            }
        }
    }
}

/** "Checking cache" while the services answer; a line per source that failed. */
@Composable
private fun Notes(checkingCache: Boolean, failures: List<String>, cacheFailed: List<String>, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (checkingCache) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
                Text(
                    stringResource(R.string.search_checking_cache),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        failures.forEach {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        }
        if (cacheFailed.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.search_cache_failed, cacheFailed.joinToString(", ")),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            }
        }
    }
}

@Composable
private fun Filters(
    quality: SearchQuality,
    onQuality: (SearchQuality) -> Unit,
    cachedOnly: Boolean,
    onToggleCachedOnly: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = cachedOnly,
            onClick = onToggleCachedOnly,
            leadingIcon = { Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp)) },
            label = { Text(stringResource(R.string.search_cached_only)) }
        )
        var expanded by remember { mutableStateOf(false) }
        Box {
            FilterChip(
                selected = quality != SearchQuality.ANY,
                onClick = { expanded = true },
                trailingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text(quality.label()) }
            )
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                SearchQuality.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label()) },
                        leadingIcon = { if (option == quality) Icon(Icons.Rounded.Check, contentDescription = null) },
                        onClick = { onQuality(option); expanded = false }
                    )
                }
            }
        }
    }
}

private const val MAX_SEASON = 30
private const val MAX_EPISODE = 50

@Composable
internal fun SearchQuality.label(): String = when (this) {
    SearchQuality.ANY -> stringResource(R.string.search_any_quality)
    SearchQuality.UHD -> "4K"
    SearchQuality.FULL_HD -> "1080p"
    SearchQuality.HD -> "720p"
    SearchQuality.SD -> "SD"
}

/** One result: release name, size · seeders · age · tracker, and what's known about it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultRow(result: SearchResult, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        color = cs.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(result.title, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                val details = listOfNotNull(
                    formatSize(result.size).takeIf { result.size > 0 },
                    result.seeders?.let { pluralRes(R.plurals.search_seeders, it, it) },
                    result.age,
                    result.tracker
                ).joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(details, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val quality = result.info.qualityLabel
                if (result.cached == true || result.owned == true || quality.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (result.cached == true) {
                            StatusPill(
                                stringResource(R.string.search_cached),
                                icon = Icons.Rounded.Bolt,
                                container = cs.tertiaryContainer,
                                content = cs.onTertiaryContainer
                            )
                        }
                        if (result.owned == true) StatusPill(stringResource(R.string.search_in_library), icon = Icons.Rounded.Check)
                        if (quality.isNotEmpty()) {
                            StatusPill(quality, container = cs.surfaceContainerHighest, content = cs.onSurfaceVariant)
                        }
                    }
                }
            }
            Icon(
                Icons.Rounded.Add,
                contentDescription = stringResource(R.string.action_add),
                tint = cs.primary,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}
