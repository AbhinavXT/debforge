package com.abhinavxt.debforge.ui.discover

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.data.search.SearchSourceStore
import com.abhinavxt.debforge.data.watchlist.WatchState
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.data.watchlist.WatchlistRepository
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.download.DownloadNotifications
import com.abhinavxt.debforge.download.follow.WatchlistChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

enum class WatchFilter { ALL, FOUND, WAITING }

data class WatchlistState(
    /** Null until read. */
    val rows: List<WatchlistEntity>? = null,
    val filter: WatchFilter = WatchFilter.ALL,
    val hasSources: Boolean = true
) {
    val shown: List<WatchlistEntity>
        get() = rows.orEmpty().filter {
            when (filter) {
                WatchFilter.ALL -> true
                WatchFilter.FOUND -> it.state == WatchState.FOUND
                WatchFilter.WAITING -> it.state == WatchState.WANTED
            }
        }
}

/** What a row says about itself. */
sealed interface WatchLine {
    data class Out(val date: LocalDate) : WatchLine
    object NoSource : WatchLine
    object NotChecked : WatchLine
    data class Looking(val checkedAt: Long) : WatchLine
    object Found : WatchLine
    data class Added(val provider: String?) : WatchLine
}

internal fun watchLine(row: WatchlistEntity, hasSources: Boolean, today: LocalDate): WatchLine {
    if (row.state == WatchState.FOUND) return WatchLine.Found
    if (row.state == WatchState.ADDED) return WatchLine.Added(row.addedTo)
    val out = row.releaseDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    return when {
        out != null && out > today -> WatchLine.Out(out)
        !hasSources -> WatchLine.NoSource
        row.lastCheckedAt <= 0 -> WatchLine.NotChecked
        else -> WatchLine.Looking(row.lastCheckedAt)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WatchlistViewModel internal constructor(
    activeId: StateFlow<Long>,
    rowsOf: (Long) -> Flow<List<WatchlistEntity>>,
    hasSources: Flow<Boolean>,
    private val delete: suspend (Long) -> Unit,
    private val names: (ProviderId) -> String?,
    private val addFound: suspend (Long) -> Unit,
    private val checkOne: suspend (Long) -> Unit
) : ViewModel() {

    @Inject
    constructor(
        repository: WatchlistRepository,
        sources: SearchSourceStore,
        auth: AuthRepository,
        checker: WatchlistChecker,
        @ApplicationContext context: Context,
        active: ActiveProfile
    ) : this(
        active.id,
        repository::observe,
        sources.sources.map { it.isNotEmpty() },
        repository::remove,
        { p -> auth.providers.firstOrNull { it.id == p }?.displayName },
        { id ->
            // A failure is written on the row itself. Either way the notification's Add is out of date.
            val outcome = checker.add(id)
            if (outcome !is WatchlistChecker.Added.Failed) DownloadNotifications.cancelWatchlistTitle(context, id)
        },
        { checker.checkNow(it) }
    )

    private val filter = MutableStateFlow(WatchFilter.ALL)

    val state: StateFlow<WatchlistState> = combine(activeId.flatMapLatest { rowsOf(it) }, filter, hasSources) { list, f, sources -> WatchlistState(list, f, sources) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchlistState())

    fun onFilter(value: WatchFilter) { filter.value = value }

    /** The name of the service stored as [provider]; empty if it isn't one. */
    fun serviceName(provider: String?): String = ProviderId.entries.firstOrNull { it.name == provider }?.let(names).orEmpty()

    /** Rows being added or checked. */
    private val _busy = MutableStateFlow(emptySet<Long>())
    val busy: StateFlow<Set<Long>> = _busy.asStateFlow()

    fun add(id: Long) = run(id, addFound)
    fun checkNow(id: Long) = run(id, checkOne)

    private fun run(id: Long, work: suspend (Long) -> Unit) {
        if (id in _busy.value) return
        _busy.update { it + id }
        viewModelScope.launch {
            try {
                // Leaving the screen must not cut an add off after the service has it.
                withContext(NonCancellable) { work(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Watchlist", "Failed", e)
            } finally {
                _busy.update { it - id }
            }
        }
    }

    fun remove(id: Long) { viewModelScope.launch { delete(id) } }
}
