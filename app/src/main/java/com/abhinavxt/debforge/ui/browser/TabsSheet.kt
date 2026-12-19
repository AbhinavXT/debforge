package com.abhinavxt.debforge.ui.browser

import android.net.Uri
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abhinavxt.debforge.R

/** The address row's tab button: the tab count in a rounded square, as Chrome draws it. */
@Composable
internal fun TabCountButton(count: Int, onClick: () -> Unit) {
    val desc = pluralStringResource(R.plurals.browser_tabs_n, count, count)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = desc }) {
        Box(Modifier.size(22.dp).border(2.dp, LocalContentColor.current, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
            Text("$count", fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** The tab switcher: new tab buttons, then the tabs with a close button each. Focus starts on the current tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TabsSheet(
    tabs: List<BrowserTab>,
    currentId: Long,
    privateSupported: Boolean,
    onNewTab: () -> Unit,
    onNewPrivateTab: () -> Unit,
    onSelect: (Long) -> Unit,
    onClose: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val focusCurrent = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusCurrent.requestFocus() } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            TextButton(onClick = onNewTab) {
                Icon(Icons.Filled.Add, null, Modifier.padding(end = 4.dp))
                Text(stringResource(R.string.browser_new_tab))
            }
            if (privateSupported) TextButton(onClick = onNewPrivateTab) { Text(stringResource(R.string.browser_new_private_tab)) }
        }
        LazyColumn {
            items(tabs, key = { it.id }) { t ->
                val current = t.id == currentId
                val host = Uri.parse(t.url).host.orEmpty()
                ListItem(
                    colors = ListItemDefaults.colors(
                        containerColor = if (current) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
                    ),
                    headlineContent = { Text(t.title?.takeIf { it.isNotBlank() } ?: host.ifEmpty { stringResource(R.string.browser_new_tab) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingContent = if (t.private) ({ Icon(Icons.Filled.VisibilityOff, stringResource(R.string.browser_new_private_tab)) }) else null,
                    supportingContent = if (host.isNotEmpty()) ({ Text(host, maxLines = 1, overflow = TextOverflow.Ellipsis) }) else null,
                    trailingContent = {
                        IconButton(onClick = { onClose(t.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.browser_close_tab)) }
                    },
                    modifier = (if (current) Modifier.focusRequester(focusCurrent) else Modifier).clickable { onSelect(t.id); onDismiss() }
                )
            }
        }
    }
}
