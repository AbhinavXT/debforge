package com.abhinavxt.debforge.ui.discover

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbList
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.ui.components.SearchPill
import com.abhinavxt.debforge.ui.posters.PosterSetupSheet

@Composable
fun TitlesPane(
    onSearch: (String, SearchKind) -> Unit,
    onOpenWatchlist: () -> Unit,
    viewModel: TitlesViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val wanted by viewModel.wanted.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val follow by viewModel.follow.collectAsStateWithLifecycle()
    var keySetup by remember { mutableStateOf(false) }
    val searchNow by viewModel.searchNow.collectAsStateWithLifecycle()
    LaunchedEffect(searchNow) {
        val (name, kind) = searchNow ?: return@LaunchedEffect
        viewModel.searchNowTaken()
        onSearch(name, kind.searchKind)
    }
    val keyboard = LocalSoftwareKeyboardController.current

    // D-pad: the first card takes focus once it is there.
    val hasCards = wanted.isNotEmpty() || state.rows[TmdbList.TRENDING_MOVIES]?.items.orEmpty().isNotEmpty()
    // A Want to watch card taken off the list from its own sheet leaves focus nowhere: the first card takes it.
    var openedWanted by remember { mutableStateOf<String?>(null) }
    var lost by remember { mutableStateOf(0) }
    LaunchedEffect(selected == null) {
        val key = openedWanted
        if (selected == null && key != null) {
            if (wanted.none { it.key == key }) lost++
            openedWanted = null
        }
    }
    val first = firstFocus(hasCards && state.query.isEmpty(), lost)

    // The Want to watch row arrives above what is on screen: a list still at its top shows it. Not while a
    // card holds D-pad focus, which scrolling would carry off screen.
    val scroll = rememberLazyListState()
    val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
    var listFocused by remember { mutableStateOf(false) }
    LaunchedEffect(wanted.isEmpty()) {
        androidx.compose.runtime.withFrameNanos { }
        if ((touch || !listFocused) && scroll.firstVisibleItemIndex <= 1 && scroll.firstVisibleItemScrollOffset == 0) scroll.scrollToItem(0)
    }

    BackHandler(state.query.isNotEmpty()) { viewModel.onQuery("") }

    Column(Modifier.fillMaxSize()) {
        val hasKey = state.hasKey ?: return@Column
        if (hasKey) SearchPill(
            query = state.query,
            onQuery = viewModel::onQuery,
            placeholder = stringResource(R.string.titles_search_hint),
            clearDescription = stringResource(R.string.action_clear),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            onSearch = { keyboard?.hide() }
        )
        if (state.query.isNotBlank()) {
            Results(state.results, state.query, viewModel, onSetUpKey = { keySetup = true })
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize().onFocusChanged { listFocused = it.hasFocus }, state = scroll, contentPadding = PaddingValues(bottom = 16.dp)) {
            if (!hasKey) item(key = "nokey") { KeyCard(onSetUp = { keySetup = true }) }
            if (wanted.isNotEmpty()) item(key = "wanted") {
                RowHeader(stringResource(R.string.titles_want_row)) {
                    TextButton(onClick = onOpenWatchlist) { Text(stringResource(R.string.titles_see_all)) }
                }
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
                    itemsIndexed(wanted, key = { _, w -> w.key }) { i, w ->
                        val title = w.asTitle()
                        TitleCard(title, { openedWanted = w.key; viewModel.open(title) }, if (i == 0) first else Modifier)
                    }
                }
            }
            if (hasKey) TmdbList.entries.forEach { list ->
                val row = state.rows[list] ?: TitleRow(loading = true)
                // A list with nothing in it (no upcoming titles in this region) isn't shown.
                if (row.items.isEmpty() && !row.loading && row.error == null) return@forEach
                item(key = list.name) {
                    RowHeader(stringResource(list.label))
                    if (row.items.isEmpty() && row.error != null) {
                        LoadError(row.error, { viewModel.retry(list) }, { keySetup = true })
                    } else {
                        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp)) {
                            itemsIndexed(row.items, key = { _, t -> t.key }) { i, title ->
                                LaunchedEffect(i, row.items.size) { viewModel.onShown(list, i) }
                                val holdsFirst = i == 0 && wanted.isEmpty() && list == TmdbList.TRENDING_MOVIES
                                TitleCard(title, { viewModel.open(title) }, if (holdsFirst) first else Modifier)
                            }
                            if (row.loading) item(key = "loading") { Loading(Modifier.width(CardWidth).height(CardWidth * 3 / 2)) }
                        }
                        row.error?.let { LoadError(it, { viewModel.retry(list) }, { keySetup = true }) }
                    }
                }
            }
        }
    }

    selected?.let { title ->
        TmdbTitleSheet(
            title = title,
            wanted = wanted.any { it.key == title.key },
            busy = title.key in busy,
            follow = follow,
            onToggleWanted = { viewModel.toggleWanted(title) },
            onSearchNow = { viewModel.onSearchNow(title) },
            onToggleFollow = viewModel::toggleFollow,
            onDismiss = viewModel::closeSheet
        )
    }
    if (keySetup) PosterSetupSheet(onDismiss = { keySetup = false }, onSaved = viewModel::reload)
}

@Composable
private fun Results(row: TitleRow, query: String, viewModel: TitlesViewModel, onSetUpKey: () -> Unit) {
    when {
        row.items.isNotEmpty() -> LazyVerticalGrid(
            columns = GridCells.Adaptive(CardWidth),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(row.items, key = { _, t -> t.key }) { i, title ->
                LaunchedEffect(i, row.items.size) { viewModel.onResultShown(i) }
                TitleCard(title, { viewModel.open(title) }, Modifier.fillMaxWidth(), fill = true)
            }
            // A later page that failed (or is on its way) shows under what is there.
            if (row.error != null) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                LoadError(row.error, viewModel::retrySearch, onSetUpKey)
            } else if (row.loading) item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                Loading(Modifier.fillMaxWidth().padding(16.dp))
            }
        }
        row.loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
        row.error != null -> LoadError(row.error, viewModel::retrySearch, onSetUpKey)
        else -> Text(
            stringResource(R.string.search_nothing_found, query),
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun KeyCard(onSetUp: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.titles_needs_key), style = MaterialTheme.typography.titleMedium)
            Button(onClick = onSetUp) { Text(stringResource(R.string.titles_setup_key)) }
            TextButton(onClick = { uriHandler.openUri(TmdbApi.KEY_PAGE_URL) }) { Text(stringResource(R.string.titles_get_key)) }
        }
    }
}
