@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.abhinavxt.debforge.ui.discover

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.watchlist.WatchState
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.ui.browse.formatSize
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.ScreenHeader
import com.abhinavxt.debforge.ui.home.SearchFor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun WatchlistScreen(
    onSearch: (SearchFor) -> Unit,
    onBrowse: () -> Unit,
    onOpenSearchSources: () -> Unit,
    viewModel: WatchlistViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val shown = state.shown
    // D-pad: what should hold focus. The first row on open; then whichever row was last acted on, or
    // after a removal its neighbour ([CHIPS] when the filter has none left). Picking a filter moves nothing.
    var target by remember { mutableStateOf<Long?>(null) }
    var opened by remember { mutableStateOf(false) }
    // Counts the asks: the same row can be the target twice running.
    var asked by remember { mutableStateOf(0) }
    fun hold(id: Long) {
        target = id
        asked++
    }
    LaunchedEffect(state.rows == null) {
        if (!opened && state.rows != null) {
            opened = true
            shown.firstOrNull()?.let { hold(it.id) }
        }
    }
    // Asked again when the row's state changes: its buttons do too.
    val focus = firstFocus(target != null, asked to state.rows?.firstOrNull { it.id == target }?.state)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.watchlist_title))
        val rows = state.rows ?: return@Column
        if (rows.isEmpty()) {
            val button = firstFocus(true)
            MessageState(
                icon = Icons.Rounded.Bookmarks,
                title = stringResource(R.string.watchlist_empty_title),
                body = stringResource(R.string.watchlist_empty_body),
                action = { Button(onClick = onBrowse, modifier = button) { Text(stringResource(R.string.watchlist_browse)) } }
            )
            return@Column
        }
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                WatchFilter.ALL to R.string.search_kind_all,
                WatchFilter.FOUND to R.string.watchlist_filter_found,
                WatchFilter.WAITING to R.string.watchlist_filter_waiting
            ).forEach { (value, label) ->
                FilterChip(
                    selected = state.filter == value,
                    onClick = {
                        target = null
                        viewModel.onFilter(value)
                    },
                    label = { Text(stringResource(label)) },
                    modifier = if (target == CHIPS && state.filter == value) focus else Modifier
                )
            }
        }
        if (!state.hasSources) Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.watchlist_state_no_source), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenSearchSources) { Text(stringResource(R.string.search_open_settings)) }
        }
        if (shown.isEmpty()) Text(stringResource(R.string.watchlist_filter_empty), modifier = Modifier.padding(20.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(shown, key = { _, r -> r.id }) { i, row ->
                WatchRow(
                    row = row,
                    line = watchLine(row, state.hasSources, LocalDate.now()),
                    serviceName = viewModel.serviceName(row.addedTo),
                    busy = row.id in busy,
                    firstButton = if (target == row.id) focus else Modifier,
                    onSearch = { onSearch(row.searchRequest()) },
                    onAdd = {
                        hold(row.id)
                        viewModel.add(row.id)
                    },
                    onCheck = {
                        hold(row.id)
                        viewModel.checkNow(row.id)
                    },
                    onRemove = {
                        hold(shown.getOrNull(i + 1)?.id ?: shown.getOrNull(i - 1)?.id ?: CHIPS)
                        viewModel.remove(row.id)
                    }
                )
            }
        }
    }
}

private const val CHIPS = -1L

/** "Search now" on a row: its stored title and IMDb id, so Search needs no lookup first. */
internal fun WatchlistEntity.searchRequest() = SearchFor(title, kind.searchKind, asTitle(), imdbId)

@Composable
private fun WatchRow(
    row: WatchlistEntity,
    line: WatchLine,
    serviceName: String,
    busy: Boolean,
    firstButton: Modifier,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
    onCheck: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp)) {
            Poster(row.title, row.year, row.posterPath, Modifier.width(64.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                row.year?.let { Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(
                    lineText(row, line, serviceName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (line == WatchLine.Found) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                row.lastError?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Never disabled while busy (that would drop D-pad focus): the ViewModel ignores repeats.
                    val found = row.state == WatchState.FOUND && row.foundMagnet != null
                    val checkable = line == WatchLine.NotChecked || line is WatchLine.Looking
                    if (found) Button(onClick = onAdd, modifier = firstButton) { Text(stringResource(R.string.watchlist_add)) }
                    if (checkable) Button(onClick = onCheck, modifier = firstButton) { Text(stringResource(R.string.yt_observe_check_now)) }
                    OutlinedButton(onClick = onSearch, modifier = if (found || checkable) Modifier else firstButton) {
                        Text(stringResource(R.string.title_search_now))
                    }
                    TextButton(onClick = onRemove) { Text(stringResource(R.string.watchlist_remove)) }
                }
            }
        }
    }
}

@Composable
private fun lineText(row: WatchlistEntity, line: WatchLine, serviceName: String): String = when (line) {
    is WatchLine.Out -> stringResource(R.string.watchlist_state_out, line.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)))
    WatchLine.NoSource -> stringResource(R.string.watchlist_state_no_source)
    WatchLine.NotChecked -> stringResource(R.string.watchlist_state_waiting)
    is WatchLine.Looking -> stringResource(
        R.string.watchlist_state_looking,
        DateUtils.getRelativeTimeSpanString(line.checkedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    )
    WatchLine.Found -> stringResource(
        R.string.watchlist_state_found,
        listOfNotNull(
            row.foundTitle?.let { ReleaseNameParser.parse(it).resolution },
            row.foundSize?.takeIf { it > 0 }?.let { formatSize(it) },
            if (row.foundCached == true) stringResource(R.string.search_cached) else null
        ).joinToString(" · ")
    )
    is WatchLine.Added -> stringResource(R.string.watchlist_state_added, serviceName)
}
