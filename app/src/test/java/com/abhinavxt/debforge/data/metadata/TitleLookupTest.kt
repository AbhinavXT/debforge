package com.abhinavxt.debforge.data.metadata

import android.os.Looper
import com.abhinavxt.debforge.domain.MediaKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class TitleLookupTest {

    private val calls = mutableListOf<String>()
    private var hang = false
    private var failure: Exception? = null

    private val unused = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TmdbApi::class.java), InvocationHandler { _, m, _ ->
        error("unexpected ${m.name}")
    }) as TmdbApi

    private val api = object : TmdbApi by unused {
        private suspend fun <T> answer(name: String, value: T): T {
            calls += name
            failure?.let { throw it }
            if (hang) awaitCancellation()
            return value
        }

        override suspend fun movieDetails(id: Long, language: String?) =
            answer("movie $language", TmdbMovieDetails(imdbId = "tt0068646", title = "The Godfather", releaseDate = "1972-03-14"))

        override suspend fun tvDetails(id: Long, language: String?) =
            answer("tv $language", TmdbTvDetails(null, name = "Dark", firstAirDate = "2017-12-01", numberOfSeasons = 3))

        override suspend fun tvExternalIds(id: Long) = answer("tvIds", TmdbExternalIds("tt5753856"))
    }

    private val movie = TmdbTitle(1, MediaKind.MOVIE, "Der Pate", "The Godfather", 1972, null, null, null, null, "en")
    private val show = movie.copy(kind = MediaKind.SHOW)

    private val lookup = TitleLookup(api)

    private fun resolve(title: TmdbTitle, afterMs: Long = 0): ResolvedTitle? {
        var result: ResolvedTitle? = null
        CoroutineScope(Dispatchers.Main).launch { result = lookup.resolve(title) }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(afterMs))
        repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
        return result
    }

    @Test fun aMovieTakesOneCall() {
        assertEquals(ResolvedTitle("The Godfather", "tt0068646", 1972, null), resolve(movie))
        assertEquals(listOf("movie en-US"), calls)
    }

    @Test fun aShowTakesTwoCallsAndAMovieWithItsIdIsAnotherTitle() {
        resolve(movie)
        calls.clear()
        assertEquals(ResolvedTitle("Dark", "tt5753856", 2017, 3), resolve(show))
        assertEquals(setOf("tv en-US", "tvIds"), calls.toSet())
        assertEquals(2, calls.size)
    }

    @Test fun answersAreKept() {
        val first = resolve(show)
        assertEquals(first, resolve(show))
        assertEquals(2, calls.size)
    }

    @Test fun aSlowAnswerFallsBackToTheOfflineNameAndIsAskedAgain() {
        hang = true
        assertNull(resolve(movie, 4_000))
        assertEquals(ResolvedTitle("The Godfather", null, 1972, null), resolve(movie, 6_000))
        hang = false
        assertEquals("tt0068646", resolve(movie)?.imdb)
    }

    @Test fun aFailureFallsBackToTheListedName() {
        failure = IOException()
        assertEquals(ResolvedTitle("Der Pate", null, 1972, null), resolve(show.copy(originalLanguage = "it")))
    }
}
