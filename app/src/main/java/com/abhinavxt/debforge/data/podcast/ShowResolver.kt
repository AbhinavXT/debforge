package com.abhinavxt.debforge.data.podcast

import com.abhinavxt.debforge.data.subscriptions.SubscriptionDao
import com.abhinavxt.debforge.domain.DirectLinkParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Finds the followed show a playing track is an episode of, by its resume key (a stream and its download share it). */
@Singleton
class ShowResolver @Inject constructor(private val dao: SubscriptionDao) {
    /** The feed url, or null for anything that is not an episode of a followed show. */
    suspend fun feedUrlOf(resumeId: String): String? {
        if (!resumeId.startsWith("direct:")) return null
        return withContext(Dispatchers.Default) {
            dao.podcastEpisodeFeeds().firstOrNull { DirectLinkParser.itemId(it.mediaUrl) == resumeId }?.feedUrl
        }
    }
}
