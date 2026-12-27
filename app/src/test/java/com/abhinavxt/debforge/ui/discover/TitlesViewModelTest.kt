package com.abhinavxt.debforge.ui.discover

import android.os.Looper
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbBrowseRepository
import com.abhinavxt.debforge.data.metadata.TmdbList
import com.abhinavxt.debforge.data.metadata.TmdbListItem
import com.abhinavxt.debforge.data.metadata.TmdbSearchResponse
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.metadata.englishTitle
import com.abhinavxt.debforge.data.metadata.tmdbLanguage
import com.abhinavxt.debforge.data.metadata.tmdbRegion
import com.abhinavxt.debforge.data.watchlist.WatchState
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.MediaKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.net.SocketTimeoutException
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class TitlesViewModelTest {

    private val calls = mutableListOf<Pair<String, List<Any?>>>()
    private var failure: Throwable? = null
    private var totalPages = 9

    // 20 titles a page, ids by page; the first of each page repeats the previous page's last, as TMDB does.
    private val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TmdbApi::class.java), InvocationHandler { _, method, args ->
        calls += method.name to args.orEmpty().toList()
        failure?.let { throw it }
        val page = args.orEmpty().filterIsInstance<Int>().first()
        val items = (0 until 20).map { i ->
            val id = (page - 1) * 20L + i - if (i == 0 && page > 1) 1 else 0
            TmdbListItem(id = id, mediaType = "movie", title = "t$id", overview = "about t$id")
        }
        TmdbSearchResponse(items, totalPages)
    }) as TmdbApi

    private val follows = object : ShowFollows {
        override fun offer(show: TmdbTitle) = flowOf(null)
        override suspend fun toggle(follow: ShowFollow) = Unit
    }

    private fun idle(ms: Long = 0) {
        if (ms > 0) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
        repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
    }

    private fun viewModel(
        hasKey: MutableStateFlow<Boolean> = MutableStateFlow(true),
        toggle: suspend (TmdbTitle) -> Unit = {},
        profile: MutableStateFlow<Long> = MutableStateFlow(1L),
        watchlist: (Long) -> Flow<List<WatchlistEntity>> = { flowOf(emptyList()) },
        toggleFor: (suspend (Long, TmdbTitle) -> Unit)? = null
    ) = TitlesViewModel(
        TmdbBrowseRepository(api, hasKey, { Locale.US }, { 0L }), hasKey, profile, watchlist, toggleFor ?: { _, t -> toggle(t) }, follows,
        { "English ${it.title}" }
    ).also { idle() }

    private val TitlesViewModel.movies get() = state.value.rows.getValue(TmdbList.POPULAR_MOVIES)

    @Test fun theWatchlistAndWantToWatchFollowTheActiveProfile() {
        fun row(p: Long) = WatchlistEntity(
            profileId = p, tmdbId = p, kind = MediaKind.MOVIE, title = "of $p", originalTitle = null, year = null,
            releaseDate = null, posterPath = null, imdbId = null, targetSeason = null, addedAt = p
        )
        val profile = MutableStateFlow(1L)
        val toggled = mutableListOf<Long>()
        val vm = viewModel(profile = profile, watchlist = { flowOf(listOf(row(it))) }, toggleFor = { p, _ -> toggled += p })
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { vm.wanted.collect {} }
        idle()
        assertEquals(listOf("of 1"), vm.wanted.value.map { it.title })
        profile.value = 2
        idle()
        assertEquals(listOf("of 2"), vm.wanted.value.map { it.title })
        vm.toggleWanted(row(2).asTitle())
        idle()
        assertEquals(listOf(2L), toggled)

        // The Watchlist screen too.
        val screen = WatchlistViewModel(profile, { flowOf(listOf(row(it))) }, flowOf(true), {}, { null }, {}, {})
        scope.launch { screen.state.collect {} }
        idle()
        assertEquals(listOf("of 2"), screen.state.value.rows?.map { it.title })
        profile.value = 1
        idle()
        assertEquals(listOf("of 1"), screen.state.value.rows?.map { it.title })
        scope.cancel()
    }

    @Test fun rowsLoadTheFirstPageAndMoreNearTheEndUpToFive() {
        val vm = viewModel()
        assertEquals(TmdbList.entries.size, calls.size)
        assertEquals(20, vm.movies.items.size)

        vm.onShown(TmdbList.POPULAR_MOVIES, 14); idle()
        assertEquals(1, vm.movies.page)
        vm.onShown(TmdbList.POPULAR_MOVIES, 15); idle()
        assertEquals(2, vm.movies.page)
        // The repeated title is there once.
        assertEquals(39, vm.movies.items.size)

        repeat(10) { vm.onShown(TmdbList.POPULAR_MOVIES, vm.movies.items.lastIndex); idle() }
        assertEquals(TitleRow.MAX_PAGES, vm.movies.page)
    }

    @Test fun noKeyMeansNoRequestsUntilOneIsSaved() {
        val hasKey = MutableStateFlow(false)
        val vm = viewModel(hasKey)
        assertEquals(false, vm.state.value.hasKey)
        vm.onQuery("dune"); idle()
        assertTrue(calls.isEmpty())
        assertTrue(vm.state.value.rows.isEmpty())

        hasKey.value = true; idle()
        assertEquals(20, vm.movies.items.size)
    }

    @Test fun errorsShowAndRetryLoads() {
        failure = HttpException(Response.error<Any>(429, "".toResponseBody(null)))
        val vm = viewModel()
        assertEquals(TitlesError.BUSY, vm.movies.error)
        // A failed row doesn't keep asking as it scrolls.
        val asked = calls.size
        vm.onShown(TmdbList.POPULAR_MOVIES, 0); idle()
        assertEquals(asked, calls.size)

        failure = null
        vm.retry(TmdbList.POPULAR_MOVIES); idle()
        assertNull(vm.movies.error)
        assertEquals(20, vm.movies.items.size)
    }

    @Test fun aLaterSearchPageThatFailsCanBeRetried() {
        val vm = viewModel()
        vm.onQuery("t"); idle(400)
        assertEquals(20, vm.state.value.results.items.size)

        failure = HttpException(Response.error<Any>(429, "".toResponseBody(null)))
        vm.onResultShown(19); idle()
        assertEquals(TitlesError.BUSY, vm.state.value.results.error)
        assertEquals(20, vm.state.value.results.items.size)

        failure = null
        vm.retrySearch(); idle()
        assertNull(vm.state.value.results.error)
        vm.onResultShown(vm.state.value.results.items.lastIndex); idle()
        assertEquals(3, vm.state.value.results.page)
    }

    @Test fun searchNowGoesByTheEnglishName() {
        val vm = viewModel()
        val title = vm.movies.items.first()
        vm.open(title)
        vm.onSearchNow(title); idle()
        assertEquals("English ${title.title}" to MediaKind.MOVIE, vm.searchNow.value)
        assertNull(vm.selected.value)
    }

    @Test fun offlineTheOriginalNameIsUsedOnlyForEnglishTitles() {
        val title = TmdbTitle(1, MediaKind.MOVIE, "Der Pate", "The Godfather", 1972, null, null, null, null, "en")
        failure = IOException()
        runBlocking {
            assertEquals("The Godfather", api.englishTitle(title))
            assertEquals("Der Pate", api.englishTitle(title.copy(originalLanguage = "it")))
        }
    }

    @Test fun errorsAreTold() {
        fun http(code: Int) = titlesError(HttpException(Response.error<Any>(code, "".toResponseBody(null))))
        assertEquals(TitlesError.KEY_REJECTED, http(401))
        assertEquals(TitlesError.BUSY, http(429))
        assertEquals(TitlesError.OTHER, http(500))
        assertEquals(TitlesError.OFFLINE, titlesError(SocketTimeoutException()))
        assertEquals(TitlesError.OFFLINE, titlesError(IOException()))
    }

    @Test fun aSecondTapWaitsForTheFirstToggle() {
        val gate = CompletableDeferred<Unit>()
        val toggled = mutableListOf<Long>()
        val vm = viewModel(toggle = { toggled += it.tmdbId; gate.await() })
        val title = vm.movies.items.first()
        vm.toggleWanted(title); vm.toggleWanted(title); idle()
        assertEquals(listOf(title.tmdbId), toggled)
        assertEquals(setOf(title.key), vm.busy.value)

        gate.complete(Unit); idle()
        assertTrue(vm.busy.value.isEmpty())
        vm.toggleWanted(title); idle()
        assertEquals(2, toggled.size)
    }

    @Test fun theSheetTakesTheOverviewFromTheLoadedLists() {
        val vm = viewModel()
        val bare = vm.movies.items.first().copy(overview = null)
        vm.open(bare)
        assertEquals("about t0", vm.selected.value?.overview)
        vm.closeSheet()
        assertNull(vm.selected.value)
    }

    @Test fun languageTagsBecomeTmdbOnes() {
        assertEquals("zh-TW", tmdbLanguage(Locale.forLanguageTag("zh-Hant-TW")))
        assertEquals("zh-CN", tmdbLanguage(Locale.forLanguageTag("zh-Hans")))
        assertEquals("id-ID", tmdbLanguage(Locale.forLanguageTag("id-ID")))
        assertEquals("es", tmdbLanguage(Locale.forLanguageTag("es-419")))
        assertNull(tmdbRegion(Locale.forLanguageTag("es-419")))
        assertEquals("de", tmdbLanguage(Locale.forLanguageTag("de")))
    }

    @Test fun watchlistLines() {
        val today = LocalDate.parse("2026-06-30")
        val row = WatchlistEntity(
            profileId = 1, tmdbId = 1, kind = MediaKind.MOVIE, title = "t", originalTitle = null, year = null,
            releaseDate = "2026-01-01", posterPath = null, imdbId = null, targetSeason = null, addedAt = 0
        )
        assertEquals(WatchLine.NotChecked, watchLine(row, true, today))
        assertEquals(WatchLine.NoSource, watchLine(row, false, today))
        assertEquals(WatchLine.Looking(5), watchLine(row.copy(lastCheckedAt = 5), true, today))
        assertEquals(WatchLine.Out(LocalDate.parse("2027-01-01")), watchLine(row.copy(releaseDate = "2027-01-01"), false, today))
        assertEquals(WatchLine.Found, watchLine(row.copy(state = WatchState.FOUND), false, today))
        assertEquals(WatchLine.Added("TORBOX"), watchLine(row.copy(state = WatchState.ADDED, addedTo = "TORBOX"), true, today))
    }
}
