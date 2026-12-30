package com.abhinavxt.debforge.ui.active

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.animation.core.animateFloatAsState
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.platform.LocalView
import com.abhinavxt.debforge.download.conditions.Block
import com.abhinavxt.debforge.ui.components.MiddleEllipsisText
import com.abhinavxt.debforge.ui.components.ReleaseLabels
import com.abhinavxt.debforge.ui.media.releaseLabelsFor
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Share
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.abhinavxt.debforge.ui.pluralRes
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.download.LocalFiles
import com.abhinavxt.debforge.ui.components.BannerCard
import com.abhinavxt.debforge.ui.components.HeaderNavActions
import com.abhinavxt.debforge.ui.components.IconBadge
import com.abhinavxt.debforge.ui.components.MessageState
import com.abhinavxt.debforge.ui.components.ScreenHeader

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ActiveDownloadsScreen(onOpenMedia: () -> Unit, onOpenSettings: () -> Unit, viewModel: ActiveDownloadsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scheduledStart by viewModel.scheduledStartHour.collectAsStateWithLifecycle()
    val storageLimited by viewModel.storageLimited.collectAsStateWithLifecycle()
    val grouped = state.grouped
    // Showing the list is a chance to restart a queue that stalled.
    LaunchedEffect(Unit) { viewModel.kick() }
    val needsStorageMsg = stringResource(R.string.add_needs_storage)
    val toastContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) {
        viewModel.needsStorage.collect { android.widget.Toast.makeText(toastContext, needsStorageMsg, android.widget.Toast.LENGTH_LONG).show() }
    }
    // Combined speed of everything running, shown under the title.
    val running = grouped[DownloadState.DOWNLOADING].orEmpty()
    val totalSpeed = running.filterNot { it.waitingForNetwork || it.finishing }.sumOf { it.bytesPerSecond.coerceAtLeast(0) }

    // Multi-select, as in the Library. Empty = not selecting.
    var selectedRaw by remember { mutableStateOf(setOf<String>()) }
    val selected = remember(state.rows, selectedRaw) { liveSelection(state.rows, selectedRaw) }
    // Select from the header menu starts with nothing picked and stays open until close or Back.
    var menuSelect by remember { mutableStateOf(false) }
    val selecting = menuSelect || selected.isNotEmpty()
    val clearSelection = { selectedRaw = emptySet(); menuSelect = false }
    // The header is swapped when Select is chosen from the menu: give D-pad focus to the new one.
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(menuSelect) { if (menuSelect) runCatching { closeFocus.requestFocus() } }
    var menu by remember { mutableStateOf(false) }
    // Pending delete confirmation: ids to cancel.
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    BackHandler(enabled = selecting) { clearSelection() }
    val toggle = { id: String -> selectedRaw = if (id in selected) selected - id else selected + id }

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = {
                        val full = stringResource(R.string.browse_selected, selected.size)
                        Text(selected.size.toString(), maxLines = 1, modifier = Modifier.semantics { contentDescription = full })
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        titleContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    navigationIcon = {
                        IconButton(onClick = { clearSelection() }, modifier = Modifier.focusRequester(closeFocus)) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.browse_cancel_selection))
                        }
                    },
                    actions = {
                        if (selected.size < state.rows.size) {
                            IconButton(onClick = { selectedRaw = state.rows.map { it.id }.toSet() }) {
                                Icon(Icons.Rounded.SelectAll, contentDescription = stringResource(R.string.browse_select_all))
                            }
                        }
                        val stoppable = idsToStop(state.rows, selected)
                        if (stoppable.isNotEmpty()) {
                            IconButton(onClick = { viewModel.stop(stoppable); clearSelection() }) {
                                Icon(Icons.Rounded.Stop, contentDescription = stringResource(R.string.dl_stop))
                            }
                        }
                        if (selected.isNotEmpty()) {
                            IconButton(onClick = { confirmDelete = selected }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.dl_delete))
                            }
                        }
                    }
                )
            } else {
                ScreenHeader(
                    title = stringResource(R.string.tab_downloads),
                    subtitle = if (totalSpeed > 0) "↓ ${formatSpeed(totalSpeed)}" else null
                ) {
                    if (!state.isEmpty) {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.browse_more_actions))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.dl_select)) },
                                    leadingIcon = { Icon(Icons.Rounded.Checklist, contentDescription = null) },
                                    onClick = { menu = false; menuSelect = true }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.dl_stop_all)) },
                                    leadingIcon = { Icon(Icons.Rounded.Stop, contentDescription = null) },
                                    onClick = { menu = false; viewModel.stopAll() }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.dl_delete_all)) },
                                    leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null) },
                                    onClick = { menu = false; confirmDelete = state.rows.map { it.id }.toSet() }
                                )
                            }
                        }
                    }
                    HeaderNavActions(onOpenSettings)
                }
            }
        }
    ) { padding ->
        confirmDelete?.let { ids ->
            DeleteDialog(ids, onConfirm = { viewModel.delete(idsToDelete(state.rows, ids)); confirmDelete = null; clearSelection() }, onDismiss = { confirmDelete = null })
        }
        if (state.isEmpty) {
            MessageState(
                icon = Icons.Rounded.Download,
                title = stringResource(R.string.shell_dl_empty_title),
                body = stringResource(R.string.shell_dl_empty_body),
                modifier = Modifier.padding(padding),
                action = { Button(onClick = onOpenMedia) { Text(stringResource(R.string.shell_dl_open_media)) } }
            )
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
        ) {
            val start = scheduledStart
            if (start != null && grouped[DownloadState.QUEUED].orEmpty().isNotEmpty()) {
                item(key = "schedule-notice", contentType = "notice") { Box(Modifier.animateItem()) { ScheduleNotice(start) } }
            }
            if (storageLimited && grouped[DownloadState.QUEUED].orEmpty().isNotEmpty()) {
                item(key = "storage-notice", contentType = "notice") { Box(Modifier.animateItem()) { StorageLimitNotice() } }
            }
            // Display order: action-needed states first.
            SECTION_ORDER.forEach { sectionState ->
                val rows = grouped[sectionState].orEmpty()
                if (rows.isEmpty()) return@forEach
                item(key = "header-$sectionState", contentType = "header") { Box(Modifier.animateItem()) { SectionHeader(sectionState.title(), rows.size) } }
                items(rows, key = { it.id }, contentType = { sectionState }) { row ->
                    // Long-press selects (no focus stop of its own); while selecting an overlay turns taps (and the OK key) into toggles.
                    val selectLabel = stringResource(R.string.dl_select)
                    Box(
                        Modifier.animateItem()
                            .semantics { onLongClick(selectLabel) { selectedRaw = selected + row.id; true } }
                            .pointerInput(row.id, selected) { detectTapGestures(onLongPress = { selectedRaw = selected + row.id }) }
                    ) {
                        // Row actions are hidden while selecting: they'd keep D-pad focus and cancel instead of toggling.
                        Box(if (selecting) Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false } else Modifier) {
                            when (sectionState) {
                                DownloadState.DOWNLOADING -> DownloadingRow(row, viewModel)
                                DownloadState.QUEUED -> QueuedRow(row, viewModel)
                                DownloadState.PAUSED -> PausedRow(row, viewModel)
                                DownloadState.FAILED -> FailedRow(row, viewModel)
                                DownloadState.COMPLETED -> Unit
                            }
                        }
                        if (selecting) {
                            val picked = row.id in selected
                            val label = stringResource(R.string.browse_selected_cd)
                            Box(
                                Modifier.matchParentSize().padding(horizontal = 12.dp, vertical = 4.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(if (picked) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f) else Color.Transparent)
                                    .semantics { if (picked) contentDescription = label }
                                    .clickable { toggle(row.id) },
                                contentAlignment = Alignment.TopEnd
                            ) {
                                if (picked) Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeleteDialog(ids: Set<String>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val label = pluralRes(R.plurals.n_files, ids.size, ids.size)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.dl_delete_title)) },
        text = { Text(stringResource(R.string.dl_delete_body, label)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.dl_delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

private val SECTION_ORDER = listOf(
    DownloadState.DOWNLOADING,
    DownloadState.QUEUED,
    DownloadState.PAUSED,
    DownloadState.FAILED
)

@Composable
private fun DownloadState.title(): String = stringResource(
    when (this) {
        DownloadState.DOWNLOADING -> R.string.dl_section_downloading
        DownloadState.QUEUED -> R.string.dl_section_queued
        DownloadState.PAUSED -> R.string.dl_section_paused
        DownloadState.FAILED -> R.string.dl_section_failed
        DownloadState.COMPLETED -> R.string.dl_section_completed // never listed here
    }
)

/** "Downloading  (2)" */
@Composable
private fun SectionHeader(title: String, count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = CircleShape
        ) {
            Text(
                count.toString(),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

// --- row variants ------------------------------------------------------------

@Composable
private fun DownloadingRow(row: ActiveRow, vm: ActiveDownloadsViewModel, modifier: Modifier = Modifier) {
    val waitingLabel = row.waitingReasonRes?.let { stringResource(it) } ?: stringResource(R.string.dl_waiting)
    val soFar = stringResource(R.string.dl_so_far)
    val eta = row.etaSeconds?.let { etaText(it).replace(' ', '\u00A0') }
    val view = LocalView.current
    val name = row.entity.filename
    val known = row.entity.filesize > 0
    val pct = if (known) "${(row.fraction * 100).toInt().coerceIn(0, 100)}%" else null
    // Archives built on the fly have no size until they finish.
    val sizePart = if (known) formatBytePair(row.bytesNow, row.entity.filesize) else "${formatBytes(row.bytesNow)} $soFar"
    val speed = formatSpeed(row.bytesPerSecond)
    // Longest first; parts drop from the middle (speed, then size), never the percentage or the ETA.
    val statusOptions = if (row.finishing) {
        listOf(stringResource(R.string.dl_finishing))
    } else if (row.waitingForNetwork) {
        listOf(
            listOfNotNull(waitingLabel, pct, sizePart).joinToString(" · "),
            listOfNotNull(waitingLabel, pct).joinToString(" · ")
        )
    } else {
        listOf(
            listOfNotNull(pct, sizePart, speed, eta),
            listOfNotNull(pct, sizePart, eta),
            listOfNotNull(pct, eta)
        ).map { it.joinToString(" · ") }.distinct()
    }
    val cs = MaterialTheme.colorScheme
    val labels = remember(name) { row.entity.releaseLabelsFor() }
    RowFrame(
        modifier = modifier,
        labels = labels,
        filename = row.entity.filename,
        statusOptions = statusOptions,
        icon = if (row.waitingForNetwork) Icons.Rounded.Schedule else Icons.Rounded.ArrowDownward,
        iconContainer = cs.primaryContainer,
        iconTint = cs.onPrimaryContainer,
        // Frozen at last-known fraction while waiting — gives the user a sense
        // of how far along the download already is, even without progress.
        // Unknown size -> indeterminate bar rather than a stuck 0%.
        progress = if (row.entity.filesize > 0 && !row.finishing) row.fraction else -1f,
        actions = {
            FilledTonalIconButton(onClick = { view.click(); vm.pause(row.id) }) {
                Icon(Icons.Rounded.Pause, contentDescription = stringResource(R.string.dl_cd_pause, labels.title))
            }
            IconButton(onClick = { view.strong(); vm.cancel(row.id) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.dl_cd_cancel, labels.title))
            }
        }
    )
}

/** "Storage limit reached" above the queue it is holding. */
@Composable
private fun StorageLimitNotice() {
    BannerCard(
        icon = Icons.Rounded.Storage,
        text = stringResource(R.string.wait_storage),
        container = MaterialTheme.colorScheme.secondaryContainer,
        onContainer = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(bottom = 4.dp)
    ) { Spacer(Modifier.width(12.dp)) }
}

/** "Outside your download hours. Queued files start at 01:00." */
@Composable
private fun ScheduleNotice(startHour: Int) {
    BannerCard(
        icon = Icons.Rounded.Schedule,
        text = stringResource(R.string.dl_schedule_notice, "%02d:00".format(startHour)),
        container = MaterialTheme.colorScheme.secondaryContainer,
        onContainer = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(bottom = 4.dp)
    ) { Spacer(Modifier.width(12.dp)) }
}

@Composable
private fun QueuedRow(row: ActiveRow, vm: ActiveDownloadsViewModel, modifier: Modifier = Modifier) {
    val blocked = vm.blocked.collectAsStateWithLifecycle().value
    val limited = vm.youTubeLimited.collectAsStateWithLifecycle().value
    val reason = (blocked ?: Block.YOUTUBE_LIMIT.takeIf { limited && row.entity.sourceRef.startsWith("yt:") })?.labelRes
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current
    val labels = remember(row.entity.filename) { row.entity.releaseLabelsFor() }
    val title = labels.title
    RowFrame(
        modifier = modifier,
        labels = labels,
        filename = row.entity.filename,
        // A video queued without a lookup has no size until it starts.
        statusOptions = if (row.entity.filesize <= 0) {
            listOf(stringResource(reason ?: R.string.dl_waiting))
        } else reason?.let {
            listOf(stringResource(R.string.dl_waiting_reason_size, stringResource(it), formatBytes(row.entity.filesize)))
        } ?: listOf(stringResource(R.string.dl_waiting_size, formatBytes(row.entity.filesize))),
        icon = Icons.Rounded.Schedule,
        iconContainer = cs.secondaryContainer,
        iconTint = cs.onSecondaryContainer,
        progress = null,
        actions = {
            IconButton(onClick = { view.strong(); vm.cancel(row.id) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.dl_cd_cancel, title))
            }
        }
    )
}

@Composable
private fun PausedRow(row: ActiveRow, vm: ActiveDownloadsViewModel, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current
    val labels = remember(row.entity.filename) { row.entity.releaseLabelsFor() }
    val title = labels.title
    RowFrame(
        modifier = modifier,
        labels = labels,
        filename = row.entity.filename,
        // A video queued without a lookup has no size until it starts.
        statusOptions = listOf(
            if (row.entity.filesize <= 0) stringResource(R.string.state_paused) else stringResource(
                R.string.dl_paused_status,
                "${(row.fraction * 100).toInt().coerceIn(0, 100)}%",
                formatBytePair(row.bytesNow, row.entity.filesize)
            )
        ),
        icon = Icons.Rounded.Pause,
        iconContainer = cs.surfaceContainerHighest,
        iconTint = cs.onSurfaceVariant,
        progress = row.fraction,
        actions = {
            FilledTonalIconButton(onClick = { view.click(); vm.resume(row.id) }) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.dl_cd_resume, title))
            }
            IconButton(onClick = { view.strong(); vm.cancel(row.id) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.dl_cd_cancel, title))
            }
        }
    )
}

@Composable
private fun FailedRow(row: ActiveRow, vm: ActiveDownloadsViewModel, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val view = LocalView.current
    val labels = remember(row.entity.filename) { row.entity.releaseLabelsFor() }
    val title = labels.title
    RowFrame(
        modifier = modifier,
        labels = labels,
        filename = row.entity.filename,
        statusMaxLines = 2,
        statusOptions = listOf(row.entity.errorMessage ?: stringResource(R.string.dl_failed)),
        subtitleColor = cs.error,
        icon = Icons.Rounded.ErrorOutline,
        iconContainer = cs.errorContainer,
        iconTint = cs.onErrorContainer,
        progress = null,
        actions = {
            FilledTonalIconButton(onClick = { view.click(); vm.retry(row.id) }) {
                Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.dl_cd_retry, title))
            }
            IconButton(onClick = { view.strong(); vm.cancel(row.id) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.dl_cd_dismiss, title))
            }
        }
    )
}

// --- shared row frame --------------------------------------------------------

/** One download as a rounded card: state icon, parsed title, tags, status, filename, actions, progress. */
@Composable
private fun RowFrame(
    labels: ReleaseLabels,
    filename: String,
    statusOptions: List<String>,
    icon: ImageVector,
    iconContainer: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    statusMaxLines: Int = 1,
    progress: Float?,
    actions: @Composable () -> Unit
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val tnum = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(icon, container = iconContainer, tint = iconTint, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = labels.title,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (labels.tags.isNotEmpty()) {
                        Text(labels.tags, style = tnum, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // Raw filename: the quietest line; the end (extension) stays visible.
                    MiddleEllipsisText(filename, modifier = Modifier.padding(top = 2.dp), hideFromAccessibility = true)
                }
                Row(horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { actions() }
            }
            // Changing numbers get the full card width, directly above the bar.
            FitText(
                options = statusOptions,
                style = tnum,
                color = subtitleColor,
                maxLines = statusMaxLines,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp)
            )
            if (progress != null) {
                Spacer(Modifier.height(6.dp))
                val bar = Modifier.fillMaxWidth().padding(end = 8.dp).height(6.dp).clip(CircleShape)
                if (progress < 0f) {
                    LinearProgressIndicator(modifier = bar)
                } else {
                    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), label = "dl-progress")
                    LinearProgressIndicator(progress = { shown }, modifier = bar)
                }
            }
        }
    }
}

/**
 * Shows the first option that fits on [maxLines] lines at the available width; later options are
 * shorter. Measured up front, so there is no overflow frame and nothing resets when the numbers tick.
 */
@Composable
private fun FitText(
    options: List<String>,
    style: androidx.compose.ui.text.TextStyle,
    color: Color,
    maxLines: Int,
    modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val maxWidth = constraints.maxWidth
        val text = options.firstOrNull { option ->
            !measurer.measure(
                text = option,
                style = style,
                overflow = TextOverflow.Ellipsis,
                softWrap = maxLines > 1,
                maxLines = maxLines,
                constraints = Constraints(maxWidth = maxWidth)
            ).hasVisualOverflow
        } ?: options.last()
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            softWrap = maxLines > 1
        )
    }
}

// --- formatters --------------------------------------------------------------

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> "${bytes / 1024} KB"
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}

/** "10.67 / 18.39 GB" when both share a unit, otherwise "637.9 MB / 1.68 GB". */
private fun formatBytePair(now: Long, total: Long): String {
    val a = formatBytes(now)
    val b = formatBytes(total)
    val unitA = a.substringAfterLast(' ')
    return if (unitA == b.substringAfterLast(' ')) "${a.substringBeforeLast(' ')} / $b" else "$a / $b"
}

private fun formatSpeed(bps: Long): String = when {
    bps <= 0 -> "—"
    bps < 1024L * 1024 -> "${bps / 1024} KB/s"
    else -> "%.1f MB/s".format(bps / (1024.0 * 1024.0))
}

@Composable
private fun etaText(seconds: Long): String = when {
    // Same translated strings as the processing strip ("5m left", "noch 5 min").
    seconds < 60 -> stringResource(R.string.eta_seconds, seconds.toInt())
    seconds < 3600 -> stringResource(R.string.eta_minutes, (seconds / 60).toInt())
    else -> stringResource(R.string.eta_hours, (seconds / 3600).toInt(), ((seconds % 3600) / 60).toInt())
}

private fun View.click() = performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)

private fun View.strong() = performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
