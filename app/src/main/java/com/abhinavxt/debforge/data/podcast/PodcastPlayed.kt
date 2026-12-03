package com.abhinavxt.debforge.data.podcast

import com.abhinavxt.debforge.data.subscriptions.SubscriptionDao
import com.abhinavxt.debforge.domain.DirectLinkParser
import com.abhinavxt.debforge.player.AUDIO_RESUME_EDGE_MS
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Singleton

/** Finished = ended, or at least 95% played, or within the last 30 s. An unknown length (<= 0) counts only [ended]. */
fun isFinished(positionMs: Long, durationMs: Long, ended: Boolean): Boolean =
    ended || (durationMs > 0 && (positionMs * 100 >= durationMs * 95 || durationMs - positionMs <= AUDIO_RESUME_EDGE_MS))

/** Marks podcast episodes played when their track finishes. */
@Singleton
class PodcastPlayed @Inject constructor(private val dao: SubscriptionDao) {
    /** [resumeId] is the track's resume key; a streamed and a downloaded copy of an episode share it. */
    suspend fun markFinished(resumeId: String, positionMs: Long, durationMs: Long, ended: Boolean) {
        // Episodes are direct links; skip music and anything already handled this run (called every 5 s near the end).
        if (!resumeId.startsWith("direct:") || !isFinished(positionMs, durationMs, ended) || !handled.add(resumeId)) return
        withContext(Dispatchers.Default) {
            dao.unplayedPodcastItems()
                .filter { it.mediaUrl != null && DirectLinkParser.itemId(it.mediaUrl) == resumeId }
                .forEach { dao.markPlayed(it.subId, it.itemKey) }
        }
    }

    private val handled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
}
