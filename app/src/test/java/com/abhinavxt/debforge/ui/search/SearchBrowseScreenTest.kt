package com.abhinavxt.debforge.ui.search

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.metadata.ResolvedTitle
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbBrowseRepository
import com.abhinavxt.debforge.data.metadata.TmdbListItem
import com.abhinavxt.debforge.data.metadata.TmdbSearchResponse
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.ui.discover.ShowFollow
import com.abhinavxt.debforge.ui.discover.ShowFollows
import com.abhinavxt.debforge.ui.discover.TitlesViewModel
import com.abhinavxt.debforge.ui.home.NowPlayingRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.Locale

/** The Search page's movie and show rows: what shows with and without a key and a search source. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "w412dp-h915dp")
class SearchBrowseScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val queries = mutableListOf<SearchRepository.Query>()
    private var watchlistOpened = 0

    private val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TmdbApi::class.java), InvocationHandler { _, _, _ ->
        TmdbSearchResponse(listOf(TmdbListItem(id = 1, mediaType = "movie", title = "Heat")), 1)
    }) as TmdbApi

    private val follows = object : ShowFollows {
        override fun offer(show: TmdbTitle) = flowOf(null)
        override suspend fun toggle(follow: ShowFollow) = Unit
    }

    private val models = ViewModelStore()

    /** A TV remote: no touch. */
    private object Remote : InputModeManager {
        override val inputMode = InputMode.Keyboard
        @OptIn(ExperimentalComposeUiApi::class)
        override fun requestInputMode(inputMode: InputMode) = false
    }

    @After fun reset() {
        // NowPlayingRequest is app-wide: a view model left over would take another test's request.
        models.clear()
        NowPlayingRequest.searchFor.value = null
        NowPlayingRequest.searchBrowse.value = false
    }

    private fun text(res: Int) = rule.activity.getString(res)

    private fun show(hasKey: Boolean, hasSource: Boolean, dpad: Boolean = false) {
        val search = SearchViewModel(
            search = { queries += it; SearchRepository.Outcome(emptyList(), emptyList()) },
            cachedAmong = { null },
            hasSource = MutableStateFlow(hasSource),
            recentSearches = flowOf(listOf("dune")),
            addRecent = {},
            removeRecentSearch = {},
            clearRecentSearches = {},
            follows = flowOf(emptyList()),
            followServices = flowOf(null),
            serviceName = { "" },
            follow = { _, _ -> },
            resolve = { ResolvedTitle(it.title, "tt0113277", 1995, null) }
        )
        val key = MutableStateFlow(hasKey)
        val titles = TitlesViewModel(
            TmdbBrowseRepository(api, key, { Locale.US }, { 0L }), key, MutableStateFlow(1L),
            { flowOf(emptyList()) }, { _, _ -> }, follows, { it.title }
        )
        models.put("search", search)
        models.put("titles", titles)
        rule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides if (dpad) Remote else LocalInputModeManager.current) {
            SearchScreen(
                onAdd = {}, onOpenSettings = {}, onOpenDownloads = {}, activeDownloads = 0,
                onOpenWatchlist = { watchlistOpened++ }, viewModel = search, titles = titles
            )
            }
        }
    }

    @Test fun aPosterSearchesAndBackReturnsToTheRows() {
        show(hasKey = true, hasSource = true)
        rule.onNodeWithText("dune").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.titles_trending_movies)).assertIsDisplayed()
        rule.onAllNodesWithText("Heat")[0].performClick()
        rule.waitForIdle()
        assertEquals(listOf("Heat"), queries.map { it.text })
        rule.onNodeWithText(text(R.string.titles_want_row)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.titles_trending_movies)).assertDoesNotExist()

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.titles_trending_movies)).assertIsDisplayed()
    }

    @Test fun onARemoteFocusStartsOnAPosterAndComesBackToTheOneOpened() {
        show(hasKey = true, hasSource = true, dpad = true)
        rule.waitForIdle()
        rule.onAllNodesWithText("Heat")[0].assertIsFocused()
        rule.onAllNodesWithText("Heat")[1].performClick()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.titles_want_row)).assertIsFocused()

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onAllNodesWithText("Heat")[1].assertIsFocused()
    }

    @Test fun withoutASourceThePosterSaysOneIsNeeded() {
        show(hasKey = true, hasSource = false)
        rule.onNodeWithText(text(R.string.search_needs_source_title)).assertIsDisplayed()
        rule.onAllNodesWithText("Heat")[0].performClick()
        rule.waitForIdle()
        rule.onNodeWithText(text(R.string.search_needs_source_body)).assertIsDisplayed()
        assertEquals(0, queries.size)
    }

    @Test fun withoutAKeySearchKeepsItsPageAndHintsAtOne() {
        show(hasKey = false, hasSource = true)
        rule.onNodeWithText(text(R.string.search_tmdb_hint)).assertIsDisplayed()
        rule.onNodeWithText("dune").assertIsDisplayed()
        rule.onNodeWithText(text(R.string.titles_trending_movies)).assertDoesNotExist()
        rule.onNodeWithContentDescription(text(R.string.watchlist_title)).performClick()
        assertEquals(1, watchlistOpened)
    }

    @Test fun withNeitherKeyNorSourceOnlyTheSourceIsAskedFor() {
        show(hasKey = false, hasSource = false)
        rule.onNodeWithText(text(R.string.search_needs_source_body)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.search_tmdb_hint)).assertDoesNotExist()
    }
}
