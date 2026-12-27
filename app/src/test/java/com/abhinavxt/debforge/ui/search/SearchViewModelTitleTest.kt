package com.abhinavxt.debforge.ui.search

import android.os.Looper
import androidx.lifecycle.ViewModelStore
import com.abhinavxt.debforge.data.metadata.ResolvedTitle
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.ui.home.NowPlayingRequest
import com.abhinavxt.debforge.ui.home.SearchFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class SearchViewModelTitleTest {

    private val queries = mutableListOf<SearchRepository.Query>()
    private val looked = mutableListOf<Long>()
    private val hasSource = MutableStateFlow(true)
    private var answer = CompletableDeferred(ResolvedTitle("Dark", "tt5753856", 2017, 3))
    /** Answers for particular ids, ahead of [answer]. */
    private val answers = mutableMapOf<Long, CompletableDeferred<ResolvedTitle>>()

    private val show = TmdbTitle(7, MediaKind.SHOW, "Dunkel", null, 2017, null, null, null, null)
    private val movie = show.copy(kind = MediaKind.MOVIE)

    private val models = ViewModelStore()
    private var made = 0

    @After fun reset() {
        // NowPlayingRequest is app-wide: a view model left over from one test would take the next one's request.
        models.clear()
        NowPlayingRequest.searchFor.value = null
        NowPlayingRequest.searchBrowse.value = false
    }

    private fun idle() = repeat(5) { shadowOf(Looper.getMainLooper()).idle() }

    private fun viewModel() = SearchViewModel(
        search = { queries += it; SearchRepository.Outcome(emptyList(), emptyList()) },
        cachedAmong = { null },
        hasSource = hasSource,
        recentSearches = flowOf(emptyList()),
        addRecent = {},
        removeRecentSearch = {},
        clearRecentSearches = {},
        follows = flowOf(emptyList()),
        followServices = flowOf(null),
        serviceName = { "" },
        follow = { _, _ -> },
        resolve = { looked += it.tmdbId; (answers[it.tmdbId] ?: answer).await() }
    ).also { models.put("${made++}", it); idle() }

    private val SearchViewModel.now get() = state.value

    @Test fun aPosterSearchesByEnglishNameKindAndId() {
        answer = CompletableDeferred()
        val vm = viewModel()
        vm.searchTitle(show); idle()
        assertTrue(vm.now.title!!.resolving)
        assertEquals("Dunkel", vm.now.query)
        assertTrue(queries.isEmpty())

        answer.complete(ResolvedTitle("Dark", "tt5753856", 2017, 3)); idle()
        assertEquals(listOf(SearchRepository.Query("Dark", SearchKind.SHOW, imdb = "tt5753856", lookupImdb = false)), queries)
        assertEquals("Dark", vm.now.query)
        assertEquals("Dark", vm.now.searched)
        assertFalse(vm.now.title!!.resolving)
        assertEquals(3, vm.now.title?.resolved?.seasons)
    }

    @Test fun aSeasonSearchesAgainWithCompletePacks() {
        val vm = viewModel()
        vm.searchTitle(show); idle()
        vm.onSeason(2); idle()
        assertEquals(SearchRepository.Query("Dark", SearchKind.SHOW, 2, imdb = "tt5753856", completePacks = true, lookupImdb = false), queries.last())
        vm.onSeason(null); idle()
        assertEquals(SearchRepository.Query("Dark", SearchKind.SHOW, imdb = "tt5753856", lookupImdb = false), queries.last())
        assertEquals(1, looked.size)
    }

    @Test fun backClearsEverythingAndALateAnswerDoesNothing() {
        answer = CompletableDeferred()
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        vm.backToBrowse()
        answer.complete(ResolvedTitle("Dark", null, null, null)); idle()
        assertTrue(queries.isEmpty())
        assertEquals(SearchUiState(), vm.now)
    }

    @Test fun typedTextDropsTheTitleButTheSameNameKeepsIt() {
        val vm = viewModel()
        vm.searchTitle(show); idle()
        vm.onSeason(1); idle()
        vm.submit(); idle()
        assertEquals("tt5753856", queries.last().imdb)
        assertEquals(1, queries.last().season)

        vm.onQueryChange("ubuntu"); vm.submit(); idle()
        assertNull(vm.now.title)
        assertEquals(SearchRepository.Query("ubuntu"), queries.last())
    }

    @Test fun aFailedLookupStillSearches() {
        answer = CompletableDeferred(ResolvedTitle("Dunkel", null, 2017, null))
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        assertEquals(listOf(SearchRepository.Query("Dunkel", SearchKind.MOVIE, lookupImdb = false)), queries)
    }

    @Test fun aKnownIdSearchesWithoutWaitingForTmdb() {
        answer = CompletableDeferred()
        val vm = viewModel()
        vm.searchTitle(movie, "tt1"); idle()
        assertEquals(listOf(SearchRepository.Query("Dunkel", SearchKind.MOVIE, imdb = "tt1", lookupImdb = false)), queries)
        assertTrue(looked.isEmpty())

        vm.searchTitle(show, "tt2"); idle()
        assertEquals(SearchRepository.Query("Dunkel", SearchKind.SHOW, imdb = "tt2", lookupImdb = false), queries.last())
        answer.complete(ResolvedTitle("Dark", "tt9", 2017, 3)); idle()
        assertEquals(ResolvedTitle("Dunkel", "tt2", 2017, 3), vm.now.title?.resolved)
        assertEquals(2, queries.size)
    }

    @Test fun withoutASourceTheTitleShowsAndIsSearchedOnceThereIsOne() {
        hasSource.value = false
        val vm = viewModel()
        vm.searchTitle(show); idle()
        assertEquals(false, vm.available.value)
        assertEquals(3, vm.now.title?.resolved?.seasons)
        assertFalse(vm.now.title!!.resolving)
        vm.onSeason(2); vm.submit(); idle()
        assertTrue(queries.isEmpty())

        hasSource.value = true; idle()
        assertEquals(listOf(SearchRepository.Query("Dark", SearchKind.SHOW, 2, imdb = "tt5753856", completePacks = true, lookupImdb = false)), queries)
    }

    @Test fun requestsFromOtherScreensOpenATitleOrGoBackToBrowse() {
        val vm = viewModel()
        NowPlayingRequest.searchFor.value = SearchFor("x", SearchKind.ALL, show, "tt3"); idle()
        assertEquals(show, vm.now.title?.title)
        assertEquals("tt3", queries.last().imdb)

        NowPlayingRequest.searchBrowse.value = true; idle()
        assertEquals(SearchUiState(), vm.now)
        assertFalse(NowPlayingRequest.searchBrowse.value)
    }

    @Test fun aSecondPosterTapWinsOverTheOneStillResolving() {
        val first = CompletableDeferred<ResolvedTitle>()
        val second = CompletableDeferred<ResolvedTitle>()
        answers[7] = first
        answers[8] = second
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        vm.searchTitle(movie.copy(tmdbId = 8, title = "Zwei")); idle()
        second.complete(ResolvedTitle("Two", "tt8", 2018, null)); idle()
        first.complete(ResolvedTitle("One", "tt7", 2017, null)); idle()
        assertEquals(listOf("tt8"), queries.map { it.imdb })
        assertEquals("Two", vm.now.query)
        assertEquals(8L, vm.now.title?.title?.tmdbId)
    }

    @Test fun submittingWhileResolvingSearchesOnlyOnce() {
        answer = CompletableDeferred()
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        vm.submit(); idle()
        assertTrue(queries.isEmpty())
        answer.complete(ResolvedTitle("Dark", "tt1", 2017, null)); idle()
        assertEquals(1, queries.size)
    }

    @Test fun typedTextSubmittedWhileResolvingDropsTheTitle() {
        answer = CompletableDeferred()
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        vm.onQueryChange("ubuntu"); vm.submit(); idle()
        answer.complete(ResolvedTitle("Dark", "tt1", 2017, null)); idle()
        assertEquals(listOf(SearchRepository.Query("ubuntu")), queries)
        assertEquals("ubuntu", vm.now.query)
        assertNull(vm.now.title)
    }

    @Test fun typingWhileResolvingIsKeptAndTheTitleIsStillSearched() {
        answer = CompletableDeferred()
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        vm.onQueryChange("ubu")
        answer.complete(ResolvedTitle("Dark", "tt1", 2017, null)); idle()
        assertEquals("ubu", vm.now.query)
        assertEquals("Dark", queries.single().text)
    }

    @Test fun aTitleWithoutAnIdIsNeverLookedUpByName() {
        answer = CompletableDeferred(ResolvedTitle("Dunkel", null, 2017, null))
        val vm = viewModel()
        vm.searchTitle(movie); idle()
        val lookup: suspend (String, MediaKind) -> String? = { _, _ -> "tt0" }
        runBlocking {
            assertNull(SearchRepository.imdbFor(queries.single(), lookup))
            // A typed Movies search still looks its id up.
            assertEquals("tt0", SearchRepository.imdbFor(SearchRepository.Query("Dunkel", SearchKind.MOVIE), lookup))
        }
    }

    @Test fun retryLooksAFailedTitleUpAgain() {
        answer = CompletableDeferred(ResolvedTitle("Dunkel", null, 2017, null))
        val vm = viewModel()
        vm.searchTitle(show); idle()
        answer = CompletableDeferred()
        vm.submit(); idle()
        assertTrue(vm.now.title!!.resolving)
        assertEquals(1, queries.size)

        answer.complete(ResolvedTitle("Dark", "tt5753856", 2017, 3)); idle()
        assertEquals(2, looked.size)
        assertEquals("tt5753856", queries.last().imdb)
        assertEquals("Dark", vm.now.query)
        assertEquals(3, vm.now.title?.resolved?.seasons)
    }

    @Test fun retryAsksAgainForMissingSeasonsOfAKnownId() {
        answer = CompletableDeferred(ResolvedTitle("Dunkel", null, 2017, null))
        val vm = viewModel()
        vm.searchTitle(show, "tt2"); idle()
        answer = CompletableDeferred(ResolvedTitle("Dark", "tt9", 2017, 3))
        vm.submit(); idle()
        assertEquals(ResolvedTitle("Dunkel", "tt2", 2017, 3), vm.now.title?.resolved)
        assertEquals("tt2", queries.last().imdb)
    }
}
