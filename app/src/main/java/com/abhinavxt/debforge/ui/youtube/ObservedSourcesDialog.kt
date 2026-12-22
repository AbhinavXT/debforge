package com.abhinavxt.debforge.ui.youtube

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind

/** Opens the management dialog on its own ViewModel; used from Discover and from Settings. */
@Composable
fun ObservedSourcesHost(onDismiss: () -> Unit, viewModel: ObservedSourcesViewModel = hiltViewModel()) {
    val sources by viewModel.sources.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val note by viewModel.note.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { onDispose { viewModel.clearMessage() } }
    ObservedSourcesDialog(
        sources, busy, message?.let { stringResource(it) }, note?.let { checkNowText(it) },
        onPause = viewModel::pause, onResume = viewModel::resume, onCheckNow = viewModel::check,
        onSave = viewModel::save, onRemove = viewModel::remove, onDismiss = onDismiss,
    )
}

/** Every observed playlist and auto-downloading channel: when it was last checked (or why not), pause, check now, edit, remove. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ObservedSourcesDialog(
    sources: List<SubscriptionEntity>,
    busy: Set<Long>,
    message: String?,
    note: String?,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCheckNow: (Long) -> Unit,
    onSave: (Long, ObserveForm) -> Unit,
    onRemove: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf<Long?>(null) }
    var removing by remember { mutableStateOf<Long?>(null) }
    sources.firstOrNull { it.id == editing }?.let { s ->
        ObserveDialog(
            title = stringResource(R.string.yt_observe_edit_title), source = s.title, initial = observeFormOf(s),
            playlist = s.kind == SubscriptionKind.YT_PLAYLIST, confirmLabel = stringResource(R.string.action_save),
            onConfirm = { onSave(s.id, it); editing = null }, onDismiss = { editing = null },
        )
    }
    sources.firstOrNull { it.id == removing }?.let { s ->
        ObserveStopDialog(s.title, s.kind == SubscriptionKind.YT_PLAYLIST, { onRemove(s.id); removing = null }, { removing = null })
    }
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { closeFocus.requestFocus() } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.yt_observe_sources_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.focusRequester(closeFocus)) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_close))
                    }
                }
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (note != null && message == null) Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                if (sources.isEmpty()) Text(
                    stringResource(R.string.yt_observe_empty), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(sources, key = { it.id }, contentType = { "source" }) { s ->
                        val working = s.id in busy
                        LaunchedEffect(s.id, s.lastError) { s.lastError?.let { android.util.Log.w("ObservedSources", "check of ${s.url} failed: $it") } }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(s.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                observeSubtitle(s), style = MaterialTheme.typography.bodySmall,
                                color = if (observeStatus(s) == ObserveStatus.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.Center) {
                                TextButton(onClick = { if (s.paused) onResume(s.id) else onPause(s.id) }, enabled = !working) {
                                    Text(stringResource(if (s.paused) R.string.yt_observe_resume else R.string.yt_observe_pause))
                                }
                                TextButton(onClick = { onCheckNow(s.id) }, enabled = !working && !s.paused) { Text(stringResource(R.string.yt_observe_check_now)) }
                                TextButton(onClick = { editing = s.id }, enabled = !working) { Text(stringResource(R.string.yt_observe_edit)) }
                                TextButton(onClick = { removing = s.id }, enabled = !working) { Text(stringResource(R.string.action_remove)) }
                                if (working) CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun observeSubtitle(s: SubscriptionEntity): String {
    val kind = stringResource(if (s.kind == SubscriptionKind.YT_PLAYLIST) R.string.yt_observe_kind_playlist else R.string.yt_observe_kind_channel)
    val status = when (observeStatus(s)) {
        ObserveStatus.PAUSED -> stringResource(R.string.yt_observe_paused)
        ObserveStatus.ERROR -> stringResource(if (isBlockedError(s.lastError)) R.string.yt_observe_error_blocked else R.string.yt_observe_error_generic)
        ObserveStatus.NEVER -> stringResource(R.string.yt_observe_never)
        ObserveStatus.CHECKED -> stringResource(
            R.string.yt_observe_checked,
            DateUtils.getRelativeTimeSpanString(s.lastChecked, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
        )
    }
    return "$kind · $status"
}

@Composable
private fun checkNowText(note: CheckNowNote): String = when (note) {
    is CheckNowNote.Queued -> pluralStringResource(R.plurals.yt_observe_check_queued, note.count, note.count)
    CheckNowNote.NoNew -> stringResource(R.string.yt_observe_check_none)
    CheckNowNote.Paused -> stringResource(R.string.yt_observe_check_paused)
    CheckNowNote.Blocked -> stringResource(R.string.yt_observe_check_blocked)
}
