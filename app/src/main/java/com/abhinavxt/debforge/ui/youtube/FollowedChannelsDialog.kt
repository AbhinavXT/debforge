package com.abhinavxt.debforge.ui.youtube

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.subscriptions.ChannelWithUpload
import com.abhinavxt.debforge.domain.ChannelSort
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** Every followed channel in one list: sort it, pin favourites to the top, tap one to open it. Only this list is affected. */
@Composable
internal fun FollowedChannelsDialog(
    channels: List<ChannelWithUpload>,
    sort: ChannelSort,
    onSort: (ChannelSort) -> Unit,
    onPin: (id: Long, pinned: Boolean) -> Unit,
    onOpen: (name: String, url: String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.yt_channels_title, channels.size),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.action_close)) }
                }
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ChannelSort.NAME to R.string.yt_sort_name,
                        ChannelSort.LATEST_UPLOAD to R.string.yt_sort_latest,
                        ChannelSort.RECENTLY_FOLLOWED to R.string.yt_sort_followed,
                    ).forEach { (s, label) ->
                        FilterChip(selected = sort == s, onClick = { onSort(s) }, label = { Text(stringResource(label), maxLines = 1) })
                    }
                }
                // A pinned row jumps to the top; follow it so it doesn't look like it vanished.
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                var justPinned by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Long?>(null) }
                androidx.compose.runtime.LaunchedEffect(channels, justPinned) {
                    val id = justPinned ?: return@LaunchedEffect
                    val i = channels.indexOfFirst { it.sub.id == id && it.sub.pinned }
                    if (i >= 0) { listState.animateScrollToItem(i); justPinned = null }
                }
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(channels, key = { it.sub.id }, contentType = { "channel" }) { c ->
                        val pinned = c.sub.pinned
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        // Open and pin are siblings, so D-pad right moves from the channel to its pin.
                        Row(
                            Modifier.weight(1f).heightIn(min = 56.dp)
                                .clickable { onOpen(c.sub.title, c.sub.url); onDismiss() }
                                .padding(start = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                model = c.sub.artworkUrl, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.size(36.dp).clip(CircleShape),
                            )
                            Text(
                                c.sub.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                            )
                        }
                            IconButton(onClick = { if (!pinned) justPinned = c.sub.id; onPin(c.sub.id, !pinned) }) {
                                Icon(
                                    if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = stringResource(if (pinned) R.string.yt_unpin else R.string.yt_pin, c.sub.title),
                                    tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
