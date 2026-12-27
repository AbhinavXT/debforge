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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.watchlist.WatchState
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.ui.browse.formatSize
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.ScreenHeader
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun WatchlistScreen(
    onSearch: (String, SearchKind) -> Unit,
    /** Opens the Add dialog with a found release's magnet. */
    onAdd: (String) -> Unit,
    onBrowse: () -> Unit,
    onOpenSearchSources: () -> Unit,
    viewModel: WatchlistViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val first = remember { FocusRequester() }
    val shown = state.shown
    // D-pad: the first row holds focus on open, and after the focused row is removed.
    LaunchedEffect(shown.firstOrNull()?.id) {
        if (keys && shown.isNotEmpty()) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { first.requestFocus() }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.watchlist_title))
        val rows = state.rows ?: return@Column
        if (rows.isEmpty()) {
            val button = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (keys) runCatching { button.requestFocus() } }
            MessageState(
                icon = Icons.Rounded.Bookmarks,
                title = stringResource(R.string.watchlist_empty_title),
                body = stringResource(R.string.watchlist_empty_body),
                action = { Button(onClick = onBrowse, modifier = Modifier.focusRequester(button)) { Text(stringResource(R.string.watchlist_browse)) } }
            )
            return@Column
        }
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                WatchFilter.ALL to R.string.search_kind_all,
                WatchFilter.FOUND to R.string.watchlist_filter_found,
                WatchFilter.WAITING to R.string.watchlist_filter_waiting
            ).forEach { (value, label) ->
                FilterChip(selected = state.filter == value, onClick = { viewModel.onFilter(value) }, label = { Text(stringResource(label)) })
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
                    firstButton = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    onSearch = { onSearch(row.title, row.kind.searchKind) },
                    onAdd = onAdd,
                    onRemove = { viewModel.remove(row.id) }
                )
            }
        }
    }
}

@Composable
private fun WatchRow(
    row: WatchlistEntity,
    line: WatchLine,
    serviceName: String,
    firstButton: Modifier,
    onSearch: () -> Unit,
    onAdd: (String) -> Unit,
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
                row.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val magnet = row.foundMagnet?.takeIf { row.state == WatchState.FOUND }
                    if (magnet != null) Button(onClick = { onAdd(magnet) }, modifier = firstButton) { Text(stringResource(R.string.watchlist_add)) }
                    OutlinedButton(onClick = onSearch, modifier = if (magnet == null) firstButton else Modifier) {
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
