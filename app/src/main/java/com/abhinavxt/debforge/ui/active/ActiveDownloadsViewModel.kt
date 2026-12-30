package com.abhinavxt.debforge.ui.active

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.DownloadProgress
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.DownloadProgressTracker
import com.abhinavxt.debforge.download.conditions.Block
import com.abhinavxt.debforge.download.conditions.DownloadConditions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * A single row in the active list. [live] is null until the engine pushes a
 * progress update — for QUEUED/PAUSED/COMPLETED items the durable [entity]
 * fields are the truth, so the UI reads via the computed properties below to
 * pick whichever source is fresher.
 */
data class ActiveRow(
    val entity: DownloadEntity,
    val live: DownloadProgress?
) {
    val id: String get() = entity.id
    val bytesNow: Long get() = live?.bytesDownloaded ?: entity.bytesDownloaded
    val bytesPerSecond: Long get() = live?.bytesPerSecond ?: 0L
    val waitingForNetwork: Boolean get() = live?.waitingForNetwork == true
    val waitingReasonRes: Int? get() = live?.waitingReasonRes
    val finishing: Boolean get() = live?.finishing == true
    val fraction: Float
        get() = if (entity.filesize > 0) {
            (bytesNow.toFloat() / entity.filesize).coerceIn(0f, 1f)
        } else 0f
    /** Seconds remaining at the current rate, or null if not computable. */
    val etaSeconds: Long?
        get() = if (bytesPerSecond > 0 && entity.filesize > 0) {
            ((entity.filesize - bytesNow).coerceAtLeast(0)) / bytesPerSecond
        } else null
}

data class ActiveUiState(
    val rows: List<ActiveRow> = emptyList()
) {
    val isEmpty: Boolean get() = rows.isEmpty()
    val grouped: Map<DownloadState, List<ActiveRow>>
        get() = rows.groupBy { it.entity.state }
}

/** Ids a bulk Stop acts on: selected rows still running or waiting (paused and failed ones have nothing to stop). */
fun idsToStop(rows: List<ActiveRow>, selected: Set<String>): List<String> =
    runningLast(rows.filter { it.id in selected && (it.entity.state == DownloadState.DOWNLOADING || it.entity.state == DownloadState.QUEUED) })

/** Ids a confirmed bulk Delete acts on: those still listed (a download that finished meanwhile is gone from [rows]). */
fun idsToDelete(rows: List<ActiveRow>, confirmed: Set<String>): List<String> =
    runningLast(rows.filter { it.id in confirmed && it.entity.state != DownloadState.COMPLETED })

/** Waiting rows first, running ones last: the queue can't start the next selected item before the running one is interrupted. */
private fun runningLast(rows: List<ActiveRow>): List<String> =
    rows.sortedBy { it.entity.state == DownloadState.DOWNLOADING }.map { it.id }

/** The selection that still exists in [rows] (a finished or cancelled download drops out of it). */
fun liveSelection(rows: List<ActiveRow>, selected: Set<String>): Set<String> =
    if (selected.isEmpty()) selected else rows.mapTo(HashSet()) { it.id }.intersect(selected)

@HiltViewModel
class ActiveDownloadsViewModel @Inject constructor(
    private val downloadDao: DownloadDao,
    progressTracker: DownloadProgressTracker,
    private val controller: DownloadController,
    conditions: DownloadConditions,
    youTubeGate: com.abhinavxt.debforge.download.YouTubeGate
) : ViewModel() {

    /** True while queued YouTube rows wait because YouTube is refusing requests. */
    val youTubeLimited: StateFlow<Boolean> = youTubeGate.closed

    /** Why queued rows are waiting (network, Wi-Fi, charger, schedule), or null. */
    val blocked: StateFlow<Block?> = conditions.shownBlock

    /** True while the storage limit is what holds the queue. */
    val storageLimited: StateFlow<Boolean> = conditions.shownBlock.map { it == Block.STORAGE_LIMIT }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Called when the screen is shown: restart a stalled queue. */
    fun kick() { viewModelScope.launch { controller.kick() } }

    /**
     * Start hour of the download window while the schedule is holding the
     * queue, else null. Queued rows alone just say "Waiting"; this explains why.
     */
    val scheduledStartHour: StateFlow<Int?> = combine(conditions.blocked, conditions.rules) { block, rules ->
        rules.scheduleStartHour.takeIf { block == Block.OUTSIDE_SCHEDULE }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<ActiveUiState> = combine(
        downloadDao.observeAll(),
        progressTracker.progress
    ) { entities, liveMap ->
        // Stable display ordering: most recently updated first within each
        // state section (the screen re-groups by state for headers).
        // Finished downloads live in Media.
        val sortedEntities = entities.filter { it.state != DownloadState.COMPLETED }.sortedByDescending { it.updatedAt }
        ActiveUiState(
            rows = sortedEntities.map { e ->
                ActiveRow(entity = e, live = liveMap[e.id])
            }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ActiveUiState()
    )

    fun pause(id: String) { viewModelScope.launch { controller.pause(id) } }
    fun resume(id: String) { viewModelScope.launch { controller.resume(id) } }
    fun cancel(id: String) { viewModelScope.launch { controller.cancel(id) } }

    private val _needsStorage = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.BUFFERED)
    /** Fires when a retry was refused because no download folder is chosen. */
    val needsStorage = _needsStorage.receiveAsFlow()

    fun retry(id: String) { viewModelScope.launch { if (!controller.retry(id)) _needsStorage.send(Unit) } }

    fun stop(ids: List<String>) { ids.forEach { controller.pause(it) } }
    fun stopAll() { viewModelScope.launch { controller.pauseAll() } }
    /** Same path as the per-item cancel: removes the job and its partial files. */
    fun delete(ids: Collection<String>) { ids.forEach { controller.cancel(it) } }
}
