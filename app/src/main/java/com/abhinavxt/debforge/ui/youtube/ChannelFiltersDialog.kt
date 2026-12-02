package com.abhinavxt.debforge.ui.youtube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity

/** A followed channel's filters: what may show up as new. Empty fields mean no limit. */
@Composable
internal fun ChannelFiltersDialog(sub: SubscriptionEntity, onSave: (hideShorts: Boolean, min: Int?, max: Int?, contains: String?) -> Unit, onDismiss: () -> Unit) {
    var shorts by remember { mutableStateOf(sub.hideShorts) }
    var min by remember { mutableStateOf(sub.minMinutes?.toString().orEmpty()) }
    var max by remember { mutableStateOf(sub.maxMinutes?.toString().orEmpty()) }
    var word by remember { mutableStateOf(sub.titleContains.orEmpty()) }
    // 0 means no limit; a shortest over the longest can never match.
    val minV = min.toIntOrNull()?.takeIf { it > 0 }
    val maxV = max.toIntOrNull()?.takeIf { it > 0 }
    val valid = minV == null || maxV == null || minV <= maxV
    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.yt_channel_filters)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(sub.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.yt_filter_hide_shorts), Modifier.weight(1f))
                    Switch(shorts, { shorts = it })
                }
                OutlinedTextField(min, { min = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.yt_filter_min)) }, singleLine = true, keyboardOptions = number, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(max, { max = it.filter(Char::isDigit).take(4) }, label = { Text(stringResource(R.string.yt_filter_max)) }, isError = !valid, singleLine = true, keyboardOptions = number, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(word, { word = it }, label = { Text(stringResource(R.string.yt_filter_title)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSave(shorts, minV, maxV, word); onDismiss() }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
