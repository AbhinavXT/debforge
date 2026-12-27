package com.abhinavxt.debforge.ui.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.metadata.MetadataRepository
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.englishTitle
import com.abhinavxt.debforge.data.metadata.TmdbBrowseRepository
import com.abhinavxt.debforge.data.metadata.TmdbList
import com.abhinavxt.debforge.data.metadata.TmdbPage
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.data.watchlist.WatchlistRepository
import com.abhinavxt.debforge.domain.MediaKind
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject

/** Why a list couldn't be loaded. */
enum class TitlesError { KEY_REJECTED, BUSY, OFFLINE, OTHER }

internal fun titlesError(e: Throwable): TitlesError = when {
    e is HttpException && (e.code() == 401 || e.code() == 403) -> TitlesError.KEY_REJECTED
    e is HttpException && e.code() == 429 -> TitlesError.BUSY
    // Timeouts included.
    e is IOException -> TitlesError.OFFLINE
    else -> TitlesError.OTHER
}

/** One list, as far as it has been loaded. */
data class TitleRow(
    val items: List<TmdbTitle> = emptyList(),
    /** Pages loaded. */
    val page: Int = 0,
    val totalPages: Int = 1,
    val loading: Boolean = false,
    val error: TitlesError? = null
) {
    val hasMore: Boolean get() = page < minOf(totalPages, MAX_PAGES)

    /** The last page asked for came in: its titles join, once each (TMDB's pages overlap). */
    internal fun plus(next: TmdbPage) = copy(
        items = (items + next.items).distinctBy { it.key },
        page = page + 1,
        totalPages = next.totalPages,
        loading = false,
        error = null
    )

    companion object {
        const val MAX_PAGES = 5
        /** The next page is asked for when an item this close to the end comes on screen. */
        const val PREFETCH = 5
    }
}

internal val TmdbTitle.key: String get() = "${kind.name}:$tmdbId"
internal val WatchlistEntity.key: String get() = "${kind.name}:$tmdbId"

internal fun WatchlistEntity.asTitle() = TmdbTitle(tmdbId, kind, title, originalTitle, year, releaseDate, posterPath, null, null)

data class TitlesState(
    /** Null until known. */
    val hasKey: Boolean? = null,
    val rows: Map<TmdbList, TitleRow> = emptyMap(),
    val query: String = "",
    /** Search results, while there is a query. */
    val results: TitleRow = TitleRow()
)

/** Discover's Movies & TV: TMDB's lists and search, and the title sheet with "Want to watch". */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TitlesViewModel internal constructor(
    private val browse: TmdbBrowseRepository,
    enabled: Flow<Boolean>,
    private val activeId: StateFlow<Long>,
    watchlistOf: (Long) -> Flow<List<WatchlistEntity>>,
    private val toggle: suspend (Long, TmdbTitle) -> Unit,
    private val follows: ShowFollows,
    private val englishName: suspend (TmdbTitle) -> String
) : ViewModel() {

    @Inject
    constructor(
        browse: TmdbBrowseRepository,
        metadata: MetadataRepository,
        repository: WatchlistRepository,
        follows: SearchShowFollows,
        api: TmdbApi,
        active: ActiveProfile
    ) : this(
        browse,
        metadata.enabled,
        active.id,
        repository::observe,
        { profile, title -> repository.toggle(profile, title) },
        follows,
        api::englishTitle
    )

    private val _state = MutableStateFlow(TitlesState())
    val state: StateFlow<TitlesState> = _state.asStateFlow()

    val wanted: StateFlow<List<WatchlistEntity>> = activeId.flatMapLatest { watchlistOf(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selected = MutableStateFlow<TmdbTitle?>(null)
    /** The title whose sheet is open. */
    @Deprecated("M45 T2")
    val selected: StateFlow<TmdbTitle?> = _selected.asStateFlow()

    /** Titles being put on or taken off the watchlist: further taps wait. */
    private val _busy = MutableStateFlow(emptySet<String>())
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    /** A "Search now" ready to run; the pane takes it. */
    private val _searchNow = MutableStateFlow<Pair<String, MediaKind>?>(null)
    @Deprecated("M45 T2")
    val searchNow: StateFlow<Pair<String, MediaKind>?> = _searchNow.asStateFlow()
    private var searchNowJob: Job? = null

    @Deprecated("M45 T2")
    val follow: StateFlow<ShowFollow?> = _selected
        .flatMapLatest { t -> if (t?.kind == MediaKind.SHOW) follows.offer(t) else flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** First visible card of each row (by [TmdbList] name, or the screen's own key), kept across tab switches. */
    val rowScroll: MutableMap<String, Int> = mutableMapOf()

    /** The card last opened, so D-pad focus can return to it. */
    var lastOpenedKey: String? = null

    private var rowsJob = mutableListOf<Job>()
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            enabled.distinctUntilChanged().collect { hasKey ->
                _state.update { it.copy(hasKey = hasKey) }
                if (hasKey) reload() else clear()
            }
        }
    }

    private fun clear() {
        rowsJob.forEach { it.cancel() }
        rowsJob.clear()
        searchJob?.cancel()
        _state.update { it.copy(rows = emptyMap(), results = TitleRow()) }
    }

    /** Every list from the start (also after a new key is saved). */
    fun reload() {
        clear()
        TmdbList.entries.forEach(::load)
        if (_state.value.query.isNotBlank()) search(debounce = false)
    }

    private fun row(list: TmdbList) = _state.value.rows[list] ?: TitleRow()

    private fun setRow(list: TmdbList, change: (TitleRow) -> TitleRow) =
        _state.update { it.copy(rows = it.rows + (list to change(it.rows[list] ?: TitleRow()))) }

    private fun load(list: TmdbList) {
        val page = row(list).page + 1
        setRow(list) { it.copy(loading = true, error = null) }
        rowsJob += viewModelScope.launch {
            try {
                val next = browse.page(list, page)
                setRow(list) { it.plus(next) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setRow(list) { it.copy(loading = false, error = titlesError(e)) }
            }
        }
    }

    /** The item at [index] of [list] is on screen. */
    fun onShown(list: TmdbList, index: Int) {
        val row = row(list)
        if (row.loading || row.error != null || !row.hasMore || index < row.items.size - TitleRow.PREFETCH) return
        load(list)
    }

    fun retry(list: TmdbList) {
        if (!row(list).loading) load(list)
    }

    @Deprecated("M45 T2")
    fun onQuery(query: String) {
        _state.update { it.copy(query = query, results = TitleRow(loading = query.isNotBlank())) }
        search(debounce = true)
    }

    private fun search(debounce: Boolean) {
        searchJob?.cancel()
        val query = _state.value.query
        if (query.isBlank() || _state.value.hasKey != true) return
        val page = _state.value.results.page + 1
        _state.update { it.copy(results = it.results.copy(loading = true, error = null)) }
        searchJob = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            try {
                val next = browse.search(query, page)
                _state.update { it.copy(results = it.results.plus(next)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(results = it.results.copy(loading = false, error = titlesError(e))) }
            }
        }
    }

    @Deprecated("M45 T2")
    fun onResultShown(index: Int) {
        val r = _state.value.results
        if (r.loading || r.error != null || !r.hasMore || index < r.items.size - TitleRow.PREFETCH) return
        search(debounce = false)
    }

    @Deprecated("M45 T2")
    fun retrySearch() = search(debounce = false)

    /** Opens the sheet. A watchlist card carries no overview: the loaded lists' copy of it does. */
    @Deprecated("M45 T2")
    fun open(title: TmdbTitle) {
        val s = _state.value
        _selected.value = if (title.overview != null) title else
            (s.rows.values.flatMap { it.items } + s.results.items).firstOrNull { it.key == title.key } ?: title
    }

    @Deprecated("M45 T2")
    fun closeSheet() {
        searchNowJob?.cancel()
        _selected.value = null
    }

    /** Releases are named in English: searches for [title] by that name, then closes the sheet. */
    @Deprecated("M45 T2")
    fun onSearchNow(title: TmdbTitle) {
        if (searchNowJob?.isActive == true) return
        searchNowJob = viewModelScope.launch {
            // A watchlist row already holds the English name.
            val name = wanted.value.firstOrNull { it.key == title.key }?.title ?: englishName(title)
            _selected.value = null
            _searchNow.value = name to title.kind
        }
    }

    @Deprecated("M45 T2")
    fun searchNowTaken() { _searchNow.value = null }

    fun toggleWanted(title: TmdbTitle) {
        if (title.key in _busy.value) return
        _busy.update { it + title.key }
        viewModelScope.launch {
            try {
                toggle(activeId.value, title)
            } finally {
                _busy.update { it - title.key }
            }
        }
    }

    @Deprecated("M45 T2")
    fun toggleFollow(offer: ShowFollow) { viewModelScope.launch { follows.toggle(offer) } }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L
    }
}
