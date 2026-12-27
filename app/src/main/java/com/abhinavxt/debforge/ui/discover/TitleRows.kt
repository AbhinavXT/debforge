package com.abhinavxt.debforge.ui.discover

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbList
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.ui.components.GeneratedArt
import com.abhinavxt.debforge.ui.player.focusRing

internal val CardShape = RoundedCornerShape(12.dp)
internal val CardWidth = 112.dp

/** The Search tab's filter for a title of this kind. */
internal val MediaKind.searchKind: SearchKind get() = if (this == MediaKind.SHOW) SearchKind.SHOW else SearchKind.MOVIE

@get:StringRes
internal val TmdbList.label: Int
    get() = when (this) {
        TmdbList.TRENDING_MOVIES -> R.string.titles_trending_movies
        TmdbList.TRENDING_SHOWS -> R.string.titles_trending_shows
        TmdbList.POPULAR_MOVIES -> R.string.titles_popular_movies
        TmdbList.POPULAR_SHOWS -> R.string.titles_popular_shows
        TmdbList.UPCOMING_MOVIES -> R.string.titles_upcoming
        TmdbList.ON_THE_AIR -> R.string.titles_on_air
    }

/** The key of a card in [TitleRows]: the row and the title, as one title can be in several rows. */
private fun cardKey(row: String, titleKey: String) = "$row/$titleKey"

private const val WANTED_ROW = "wanted"

/**
 * The movie and show posters of the Search page: the Want to watch row, then TMDB's lists. [header] comes
 * first and scrolls with them. [listState] and [rowState] are the caller's, so the scroll survives this
 * leaving the screen. D-pad focus goes to the card [focusKey] (as [onOpen] gave it), else to the first one;
 * not while [grabFocus] is false, so typing isn't interrupted.
 */
@Composable
internal fun TitleRows(
    state: TitlesState,
    wanted: List<WatchlistEntity>,
    listState: LazyListState,
    rowState: (String) -> LazyListState,
    focusKey: String?,
    grabFocus: Boolean,
    onOpen: (cardKey: String, title: TmdbTitle, imdb: String?) -> Unit,
    onShown: (TmdbList, Int) -> Unit,
    onRetry: (TmdbList) -> Unit,
    onSetUpKey: () -> Unit,
    onOpenWatchlist: () -> Unit,
    modifier: Modifier = Modifier,
    header: LazyListScope.() -> Unit = {}
) {
    val trending = state.rows[TmdbList.TRENDING_MOVIES]?.items.orEmpty()
    val stillThere = focusKey != null &&
        (wanted.any { cardKey(WANTED_ROW, it.key) == focusKey } ||
            state.rows.any { (list, row) -> row.items.any { cardKey(list.name, it.key) == focusKey } })
    val target = if (stillThere) focusKey else
        wanted.firstOrNull()?.let { cardKey(WANTED_ROW, it.key) }
            ?: trending.firstOrNull()?.let { cardKey(TmdbList.TRENDING_MOVIES.name, it.key) }
    var settled by remember { mutableStateOf(!grabFocus) }
    if (!grabFocus) settled = true
    val first = firstFocus(!settled && target != null)
    fun focus(key: String) = if (key == target) first else Modifier

    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
        header()
        if (wanted.isNotEmpty()) item(key = WANTED_ROW) {
            RowHeader(stringResource(R.string.titles_want_row)) {
                TextButton(onClick = onOpenWatchlist) { Text(stringResource(R.string.titles_see_all)) }
            }
            LazyRow(state = rowState(WANTED_ROW), contentPadding = PaddingValues(horizontal = 12.dp)) {
                items(wanted, key = { it.key }) { w ->
                    val key = cardKey(WANTED_ROW, w.key)
                    val title = w.asTitle()
                    TitleCard(title, { onOpen(key, title, w.imdbId) }, focus(key))
                }
            }
        }
        TmdbList.entries.forEach { list ->
            val row = state.rows[list] ?: TitleRow(loading = true)
            // A list with nothing in it (no upcoming titles in this region) isn't shown.
            if (row.items.isEmpty() && !row.loading && row.error == null) return@forEach
            item(key = list.name) {
                RowHeader(stringResource(list.label))
                if (row.items.isEmpty() && row.error != null) {
                    LoadError(row.error, { onRetry(list) }, onSetUpKey)
                } else {
                    LazyRow(state = rowState(list.name), contentPadding = PaddingValues(horizontal = 12.dp)) {
                        itemsIndexed(row.items, key = { _, t -> t.key }) { i, title ->
                            LaunchedEffect(i, row.items.size) { onShown(list, i) }
                            val key = cardKey(list.name, title.key)
                            TitleCard(title, { onOpen(key, title, null) }, focus(key))
                        }
                        if (row.loading) item(key = "loading") { Loading(Modifier.width(CardWidth).height(CardWidth * 3 / 2)) }
                    }
                    row.error?.let { LoadError(it, { onRetry(list) }, onSetUpKey) }
                }
            }
        }
    }
}

@Composable
internal fun Loading(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp) }
}

@Composable
internal fun RowHeader(text: String, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        action()
    }
}

@Composable
internal fun LoadError(error: TitlesError, onRetry: () -> Unit, onSetUpKey: () -> Unit) {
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
internal fun TitleCard(title: TmdbTitle, onClick: () -> Unit, modifier: Modifier = Modifier, fill: Boolean = false) {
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
