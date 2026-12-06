package com.abhinavxt.debforge.data.podcast

import com.abhinavxt.debforge.data.subscriptions.SubscriptionDao
import com.abhinavxt.debforge.domain.DirectLinkParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Finds the followed show a playing track is an episode of, by its resume key. A streamed episode and its download
 * share the key (the download id of the stream url). The episode map is cached; a miss reloads it at most once a minute.
 */
@Singleton
class ShowResolver @Inject constructor(private val dao: SubscriptionDao) {
    private val lock = Mutex()
    private var map: Map<String, String> = emptyMap()
    private var loadedAt = 0L

    /** The feed url, or null for anything that is not an episode of a followed show. */
    suspend fun feedUrlOf(resumeId: String): String? {
        if (!resumeId.startsWith("direct:")) return null
        return lock.withLock {
            map[resumeId] ?: run {
                val now = System.currentTimeMillis()
                if (loadedAt != 0L && now - loadedAt < RELOAD_MS) return@run null
                map = withContext(Dispatchers.Default) {
                    dao.podcastEpisodeFeeds().associate { DirectLinkParser.itemId(it.mediaUrl) to it.feedUrl }
                }
                loadedAt = now
                map[resumeId]
            }
        }
    }

    private companion object { const val RELOAD_MS = 60_000L }
}
