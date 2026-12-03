package com.abhinavxt.debforge.data.podcast

import com.abhinavxt.debforge.di.ApiHttpClient
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class PodcastHit(val name: String, val author: String, val artworkUrl: String?, val feedUrl: String)

/** Looks podcasts up by name in Apple's iTunes Search API. Sends only the term (no country). */
@Singleton
class PodcastSearch @Inject constructor(@ApiHttpClient private val http: OkHttpClient) {
    /** Throws [IOException] on network or HTTP failure; cancellation propagates. */
    suspend fun search(term: String): List<PodcastHit> = runInterruptible(Dispatchers.IO) {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("media", "podcast").addQueryParameter("limit", "25").addQueryParameter("term", term).build()
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            parseResults(resp.body?.string() ?: throw IOException("empty body"))
        }
    }

    companion object {
        /** Parses the API's JSON; rows without a feed url are dropped. Throws [IOException] on malformed JSON. */
        fun parseResults(json: String): List<PodcastHit> {
            val root = try {
                Moshi.Builder().build().adapter(Any::class.java).fromJson(json) as? Map<*, *>
            } catch (e: Exception) {
                throw IOException("bad json", e)
            } ?: throw IOException("bad json")
            return (root["results"] as? List<*>).orEmpty().mapNotNull { r ->
                val m = r as? Map<*, *> ?: return@mapNotNull null
                val feed = (m["feedUrl"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                PodcastHit(
                    name = (m["collectionName"] as? String).orEmpty().ifBlank { feed },
                    author = (m["artistName"] as? String).orEmpty(),
                    artworkUrl = (m["artworkUrl100"] as? String)?.takeIf { it.isNotBlank() },
                    feedUrl = feed
                )
            }
        }

        /** True when [input] is meant as a feed address to follow directly rather than a name to search. */
        fun isFeedInput(input: String): Boolean {
            val t = input.trim()
            return "://" in t || t.startsWith("feed:", ignoreCase = true) || ('.' in t && t.none { it.isWhitespace() })
        }
    }
}
