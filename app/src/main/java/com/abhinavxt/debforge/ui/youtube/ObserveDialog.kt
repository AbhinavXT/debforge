package com.abhinavxt.debforge.ui.youtube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R

@Composable
internal fun intervalLabel(hours: Int) =
    if (hours <= 0) stringResource(R.string.yt_observe_every_check) else stringResource(R.string.yt_observe_hours, hours)

/**
 * Auto-download settings of a playlist or channel: video or audio, quality, folder and how often to check.
 * [onTurnOff] (when it is already on) adds a button that stops it. Focus starts on the first chip.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ObserveDialog(
    title: String,
    source: String,
    initial: ObserveForm,
    playlist: Boolean,
    confirmLabel: String,
    onConfirm: (ObserveForm) -> Unit,
    onDismiss: () -> Unit,
    onTurnOff: (() -> Unit)? = null,
) {
    var form by remember { mutableStateOf(initial) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!form.audio, { form = form.copy(audio = false) }, { Text(stringResource(R.string.yt_observe_video)) }, Modifier.focusRequester(first))
                    FilterChip(form.audio, { form = form.copy(audio = true) }, { Text(stringResource(R.string.yt_observe_audio)) })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OBSERVE_QUALITIES.forEach { q ->
                        FilterChip(form.quality == q, { form = form.copy(quality = q) }, { Text(qualityLabel(q), maxLines = 1) }, enabled = !form.audio)
                    }
                }
                SwitchRow(
                    stringResource(if (playlist) R.string.yt_playlist_folder else R.string.yt_observe_folder_channel),
                    form.folder, true, { form = form.copy(folder = it) }, Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.yt_observe_interval), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OBSERVE_INTERVALS.forEach { h ->
                        FilterChip(form.intervalHours == h, { form = form.copy(intervalHours = h) }, { Text(intervalLabel(h), maxLines = 1) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(form) }) { Text(confirmLabel) } },
        dismissButton = {
            Column {
                if (onTurnOff != null) TextButton(onClick = onTurnOff) { Text(stringResource(R.string.yt_observe_turn_off)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** "Also download the current N videos?" after turning auto-download on for a playlist. */
@Composable
internal fun ObserveAlsoDialog(count: Int?, onAnswer: (also: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == null) stringResource(R.string.yt_observe_also_title_all) else androidx.compose.ui.res.pluralStringResource(R.plurals.yt_observe_also_title, count, count)) },
        text = { Text(stringResource(R.string.yt_observe_also_detail)) },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.yt_observe_also_yes)) } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.yt_observe_also_no)) } },
    )
}

/** Confirms stopping auto-download of a playlist or channel; [playlist] decides the wording. */
@Composable
internal fun ObserveStopDialog(name: String, playlist: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.yt_observe_remove_title, name)) },
        text = { Text(stringResource(if (playlist) R.string.yt_observe_remove_playlist else R.string.yt_observe_remove_channel)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_remove)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
