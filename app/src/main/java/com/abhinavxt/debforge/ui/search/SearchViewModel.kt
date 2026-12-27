package com.abhinavxt.debforge.ui.search

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.follow.FollowStore
import com.abhinavxt.debforge.data.follow.followService
import com.abhinavxt.debforge.data.follow.toggleSearchFollow
import com.abhinavxt.debforge.data.metadata.ResolvedTitle
import com.abhinavxt.debforge.data.metadata.TitleLookup
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.data.repository.DownloadsRepository
import com.abhinavxt.debforge.data.search.SearchHistoryStore
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.data.search.SearchSourceStore
import com.abhinavxt.debforge.domain.CacheOutcome
import com.abhinavxt.debforge.domain.Follow
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.domain.SearchQuality
import com.abhinavxt.debforge.domain.SearchResult
import com.abhinavxt.debforge.domain.SearchResults
import com.abhinavxt.debforge.ui.home.NowPlayingRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchUiState(
    val query: String = "",
    val kind: SearchKind = SearchKind.ALL,
    /** Shows only; null = any. */
    val season: Int? = null,
    val episode: Int? = null,
    /** The query the results are for (what was submitted, not what's being typed). */
    val searched: String? = null,
    val loading: Boolean = false,
    /** Asking the services which results they have cached; results show meanwhile. */
    val checkingCache: Boolean = false,
    /** Services that didn't answer the cache check; their results show neither cached nor not cached. */
    val cacheFailed: List<String> = emptyList(),
    val results: List<SearchResult> = emptyList(),
    /** One message per source that didn't answer. All of them failing = nothing to show. */
    val failures: List<String> = emptyList(),
    val quality: SearchQuality = SearchQuality.ANY,
    val cachedOnly: Boolean = false,
    /** The movie or show picked from its poster; null for a typed search. */
    val title: TitleContext? = null
) {
    val shown: List<SearchResult> get() = SearchResults.filter(results, quality, cachedOnly)
}

/** A picked movie or show; [resolved] is null while [resolving]. */
data class TitleContext(
    val title: TmdbTitle,
    val resolved: ResolvedTitle? = null,
    val resolving: Boolean = false
) {
    /** The name searched by, or the listed one until it is known. */
    val name: String get() = resolved?.name ?: title.title
}

/** The show a Shows search found, offered to follow; [following] once it is. */
data class FollowOffer(
    val title: String,
    val showKey: String,
    val provider: ProviderId,
    val serviceName: String,
    val following: Boolean
)

/**
 * The Search tab: searches the user's Jackett / Prowlarr and hands the picked
 * torrent to the Add dialog, which picks the service like for any magnet.
 * A Shows search can also follow the show, so new episodes are found and
 * added by themselves (see FollowChecker).
 */
@HiltViewModel
class SearchViewModel internal constructor(
    private val search: suspend (SearchRepository.Query) -> SearchRepository.Outcome,
    private val cachedAmong: suspend (List<String>) -> CacheOutcome?,
    hasSource: Flow<Boolean>,
    recentSearches: Flow<List<String>>,
    private val addRecent: suspend (String) -> Unit,
    private val removeRecentSearch: suspend (String) -> Unit,
    private val clearRecentSearches: suspend () -> Unit,
    follows: Flow<List<Follow>>,
    followServices: Flow<ProviderId?>,
    private val serviceName: (ProviderId) -> String,
    private val follow: suspend (FollowOffer, String?) -> Unit,
    private val resolve: suspend (TmdbTitle) -> ResolvedTitle
) : ViewModel() {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        repository: SearchRepository,
        history: SearchHistoryStore,
        followStore: FollowStore,
        auth: AuthRepository,
        downloads: DownloadsRepository,
        store: SearchSourceStore,
        lookup: TitleLookup
    ) : this(
        repository::search,
        repository::cachedAmong,
        store.sources.map { it.isNotEmpty() },
        history.recent,
        history::add,
        { history.remove(it) },
        { history.clear() },
        followStore.follows,
        auth.signedInProviders.map { followService(auth, downloads) },
        { auth.info(it).displayName },
        { offer, resolution ->
            followStore.toggleSearchFollow(context, offer.provider, offer.showKey, offer.title, offer.following, resolution)
        },
        lookup::resolve
    )

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    /** Null until known; false = no source added yet, nothing to search with. */
    val available: StateFlow<Boolean?> = hasSource
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val recent: StateFlow<List<String>> = recentSearches
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val service = MutableStateFlow<ProviderId?>(null)

    init {
        viewModelScope.launch {
            followServices.collect { service.value = it }
        }
        // "Search now" on a movie or show: fill the box and, with a source to ask, search.
        viewModelScope.launch {
            NowPlayingRequest.searchFor.filterNotNull().collect { request ->
                NowPlayingRequest.searchFor.value = null
                if (request.title != null) {
                    searchTitle(request.title, request.imdb)
                    return@collect
                }
                leaveTitle()
                _state.update { it.copy(query = request.query, kind = request.kind, season = null, episode = null) }
                if (available.filterNotNull().first()) submit()
            }
        }
        // "Browse movies & TV": back to the rows, whatever was on screen.
        viewModelScope.launch {
            NowPlayingRequest.searchBrowse.filter { it }.collect {
                NowPlayingRequest.searchBrowse.value = false
                backToBrowse()
            }
        }
    }

    val followOffer: StateFlow<FollowOffer?> = combine(_state, follows, service) { s, follows, provider ->
        if (s.kind != SearchKind.SHOW || s.loading || provider == null) return@combine null
        // The show most results are about: release groups spell the title differently.
        val show = s.results.map { it.info }.filter { it.kind == MediaKind.SHOW }
            .groupBy { it.groupKey }.maxByOrNull { it.value.size }?.value?.first() ?: return@combine null
        FollowOffer(
            title = show.title,
            showKey = show.groupKey,
            provider = provider,
            serviceName = serviceName(provider),
            following = follows.any { it.provider == provider && it.showKey == show.groupKey && it.autoSearch }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private var job: Job? = null
    /** Looking up a picked title, and waiting for a source to search it with. */
    private var titleJob: Job? = null

    fun onQueryChange(q: String) = _state.update { it.copy(query = q) }

    /**
     * Keyboard search key or the retry button. A blank query does nothing. With a title picked, its own name
     * searches it again, looking it up again first if something is still missing; any other text drops the title
     * and is an ordinary search.
     */
    fun submit() {
        val q = _state.value.query.trim()
        if (q.isEmpty()) return
        _state.value.title?.let { picked ->
            if (q == picked.name.trim()) {
                // Still resolving or nothing to search with: the title's own job runs it.
                if (!picked.resolving && available.value != false) retryPickedTitle(picked)
                return
            }
            leaveTitle()
            _state.update { it.copy(kind = SearchKind.ALL, season = null, episode = null) }
        }
        val s = _state.value
        run(SearchRepository.Query(q, s.kind, s.season, s.episode))
    }

    /**
     * A movie or show picked from its poster: shows it at once, then searches by its English name and IMDb id.
     * With an [imdb] already known nothing is waited for. Without a search source the title is still shown
     * ([available] is false), and the search runs once a source is added.
     */
    fun searchTitle(title: TmdbTitle, imdb: String? = null) = openTitle(title, imdb, season = null)

    /** A lookup that failed left no IMDb id or season count: ask again (answers already had are cached). */
    private fun retryPickedTitle(picked: TitleContext) {
        val resolved = picked.resolved ?: return
        val missing = resolved.imdb == null || (picked.title.kind == MediaKind.SHOW && resolved.seasons == null)
        if (missing) openTitle(picked.title, resolved.imdb, _state.value.season) else searchPickedTitle()
    }

    private fun openTitle(title: TmdbTitle, imdb: String?, season: Int?) {
        leaveTitle()
        job?.cancel()
        val known = imdb?.takeIf { it.startsWith("tt") }?.let { ResolvedTitle(title.title, it, title.year, null) }
        _state.update {
            it.copy(
                query = title.title,
                kind = if (title.kind == MediaKind.SHOW) SearchKind.SHOW else SearchKind.MOVIE,
                season = season,
                episode = null,
                searched = null,
                loading = false,
                checkingCache = false,
                results = emptyList(),
                failures = emptyList(),
                cacheFailed = emptyList(),
                title = TitleContext(title, known, resolving = known == null)
            )
        }
        titleJob = viewModelScope.launch {
            if (known == null) {
                val resolved = resolve(title)
                val hasSource = available.filterNotNull().first()
                _state.update {
                    it.copy(
                        query = if (it.query == title.title) resolved.name else it.query,
                        title = TitleContext(title, resolved)
                    )
                }
                if (!hasSource) available.first { it == true }
            } else {
                // The id is enough to search; a show is only looked up for its season count.
                if (title.kind == MediaKind.SHOW) launch {
                    val seasons = resolve(title).seasons
                    _state.update { it.copy(title = it.title?.copy(resolved = known.copy(seasons = seasons))) }
                }
                available.first { it == true }
            }
            searchPickedTitle()
        }
    }

    /** Back to the browse rows: nothing typed, picked or found. */
    fun backToBrowse() {
        leaveTitle()
        job?.cancel()
        _state.update { SearchUiState(quality = it.quality, cachedOnly = it.cachedOnly) }
    }

    private fun leaveTitle() {
        titleJob?.cancel()
        _state.update { it.copy(title = null) }
    }

    private fun searchPickedTitle() {
        val s = _state.value
        val resolved = s.title?.resolved ?: return
        run(
            SearchRepository.Query(
                resolved.name, s.kind, s.season, imdb = resolved.imdb, completePacks = s.season != null,
                lookupImdb = false
            )
        )
    }

    private fun run(query: SearchRepository.Query) {
        job?.cancel()
        _state.update {
            it.copy(searched = query.text, loading = true, checkingCache = false, failures = emptyList(), cacheFailed = emptyList(), results = emptyList())
        }
        viewModelScope.launch { addRecent(query.text) }
        job = viewModelScope.launch {
            val outcome = search(query)
            _state.update {
                it.copy(loading = false, results = outcome.results, failures = outcome.failures, checkingCache = outcome.results.isNotEmpty())
            }
            checkCache()
        }
    }

    /** Asks the services which results are cached; a service that fails leaves those results unmarked, with a note. */
    private suspend fun checkCache() {
        val hashes = _state.value.results.take(CACHE_CHECK_MAX).map { it.hash }
        if (hashes.isEmpty()) return
        val outcome = cachedAmong.invoke(hashes)
        _state.update { st ->
            val marked = if (outcome == null) st.results else st.results.map { r ->
                when {
                    r.hash !in hashes -> r
                    r.hash in outcome.cached -> r.copy(cached = true)
                    r.hash in outcome.unknown -> r.copy(cached = null)
                    else -> r.copy(cached = false)
                }
            }
            st.copy(results = SearchResults.rank(marked), checkingCache = false, cacheFailed = outcome?.failedServices.orEmpty())
        }
    }

    /** The "Retry" on the cache note: asks again, nothing else is searched. */
    fun retryCacheCheck() {
        job?.cancel()
        _state.update { it.copy(checkingCache = true, cacheFailed = emptyList()) }
        job = viewModelScope.launch { checkCache() }
    }

    /** A recent search: fills the box and runs it. */
    fun runRecent(query: String) {
        _state.update { it.copy(query = query) }
        submit()
    }

    fun removeRecent(query: String) { viewModelScope.launch { removeRecentSearch(query) } }
    fun clearRecent() { viewModelScope.launch { clearRecentSearches() } }

    /** Changing what's searched for runs the last search again with it. */
    private fun changeSearch(change: (SearchUiState) -> SearchUiState) {
        _state.update(change)
        if (_state.value.searched != null) submit()
    }

    fun onKind(kind: SearchKind) {
        leaveTitle()
        changeSearch { it.copy(kind = kind, season = null, episode = null) }
    }

    fun onSeason(season: Int?) {
        if (_state.value.title == null) return changeSearch { it.copy(season = season, episode = null) }
        _state.update { it.copy(season = season, episode = null) }
        // Not searched yet (still resolving, or no source): the title's own job takes the season with it.
        if (_state.value.searched != null) searchPickedTitle()
    }

    fun onEpisode(episode: Int?) = changeSearch { it.copy(episode = episode) }

    fun onQuality(quality: SearchQuality) = _state.update { it.copy(quality = quality) }
    fun onToggleCachedOnly() = _state.update { it.copy(cachedOnly = !it.cachedOnly) }

    /**
     * Follows the offered show with search on (keeping what an earlier follow
     * from the Library already handled), or stops following it. Episodes are
     * those listed from now on, in the quality picked, if any.
     */
    fun toggleFollow(offer: FollowOffer) {
        viewModelScope.launch { follow(offer, SearchResults.resolutionOf(_state.value.quality)) }
    }

    private companion object {
        /** Best-ranked results checked for cache; the rest are rarely worth a request. */
        const val CACHE_CHECK_MAX = 100
    }
}
