package com.abhinavxt.debforge.ui.discover

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbList
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.ui.components.GeneratedArt
import com.abhinavxt.debforge.ui.components.SearchPill
import com.abhinavxt.debforge.ui.player.focusRing
import com.abhinavxt.debforge.ui.posters.PosterSetupSheet

internal val CardShape = RoundedCornerShape(12.dp)
private val CardWidth = 112.dp

/** The Search tab's filter for a title of this kind. */
internal val MediaKind.searchKind: SearchKind get() = if (this == MediaKind.SHOW) SearchKind.SHOW else SearchKind.MOVIE

@get:StringRes
private val TmdbList.label: Int
    get() = when (this) {
        TmdbList.TRENDING_MOVIES -> R.string.titles_trending_movies
        TmdbList.TRENDING_SHOWS -> R.string.titles_trending_shows
        TmdbList.POPULAR_MOVIES -> R.string.titles_popular_movies
        TmdbList.POPULAR_SHOWS -> R.string.titles_popular_shows
        TmdbList.UPCOMING_MOVIES -> R.string.titles_upcoming
        TmdbList.ON_THE_AIR -> R.string.titles_on_air
    }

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
private fun Loading(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp) }
}

@Composable
private fun RowHeader(text: String, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        action()
    }
}

@Composable
private fun LoadError(error: TitlesError, onRetry: () -> Unit, onSetUpKey: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(
                when (error) {
                    TitlesError.KEY_REJECTED -> R.string.titles_err_key
                    TitlesError.BUSY -> R.string.titles_err_busy
                    TitlesError.OFFLINE -> R.string.titles_err_offline
                    TitlesError.OTHER -> R.string.titles_err_other
                }
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f)
        )
        if (error == TitlesError.KEY_REJECTED) TextButton(onClick = onSetUpKey) { Text(stringResource(R.string.titles_setup_key)) }
        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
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

/** A poster with its name and year; drawn art where there is no poster. */
@Composable
internal fun Poster(title: String, year: Int?, posterPath: String?, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(2f / 3f).clip(CardShape)) {
        GeneratedArt(title, year?.toString().orEmpty(), Modifier.fillMaxSize())
        TmdbApi.posterUrl(posterPath)?.let {
            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun TitleCard(title: TmdbTitle, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .then(if (fill) Modifier else Modifier.width(CardWidth))
            .focusRing(source, CardShape)
            .clip(CardShape)
            .clickable(source, LocalIndication.current, onClick = onClick)
            .padding(4.dp)
    ) {
        Poster(title.title, title.year, title.posterPath, Modifier.fillMaxWidth())
        Spacer(Modifier.height(4.dp))
        Text(title.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(title.year?.toString().orEmpty(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
