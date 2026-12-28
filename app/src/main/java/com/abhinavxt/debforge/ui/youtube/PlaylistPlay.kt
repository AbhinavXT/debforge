package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.data.playback.YouTubeMeta
import com.abhinavxt.debforge.domain.PlaylistVideo
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.player.MixedEntry
import com.abhinavxt.debforge.player.QueueSource
import com.abhinavxt.debforge.player.Started
import kotlin.random.Random

/** Most videos one Play or Shuffle of a playlist page hands to the player. */
const val PLAY_CAP = 1000

/** Everything loaded is ticked but there are more pages: Play means the whole list, so the rest is loaded first. A mix has no end. */
internal fun needsAllPages(p: YouTubeUi.Playlist): Boolean =
    p.hasMore && !p.isMix && p.selected.isNotEmpty() && p.items.all { it.unavailable || it.result.url in p.selected }

/**
 * What to play of [now]: the ticked rows in list order, without the unavailable ones. When the rest of the list was loaded
 * for this play ([pressed] is the page as Play was tapped), every row counts except those unticked since.
 */
internal fun chosenToPlay(pressed: YouTubeUi.Playlist, now: YouTubeUi.Playlist): List<PlaylistVideo> {
    val unticked = if (needsAllPages(pressed)) pressed.items.map { it.result.url }.filter { it !in now.selected }.toSet() else null
    return now.items.filter { !it.unavailable && if (unticked != null) it.result.url !in unticked else it.result.url in now.selected }
}

internal sealed interface PlaylistPlayResult {
    /** Nothing started: nothing was ticked, or the playlist was left meanwhile. */
    data object Dropped : PlaylistPlayResult
    /** The video queue was asked to start; [started] is null when nothing in it could be played. */
    data class Video(val started: Started?, val capped: Boolean) : PlaylistPlayResult
    data class Audio(val capped: Boolean) : PlaylistPlayResult
}

/**
 * Plays the ticked videos of a playlist page: as a video queue, or through the audio queue when "Audio only" is on.
 * [current] is the open page (null once left); [loadAll] loads further pages until [PLAY_CAP] rows or the end.
 */
internal class PlaylistPlayer(
    private val current: () -> YouTubeUi.Playlist?,
    private val loadAll: suspend () -> Unit,
    private val startVideo: suspend (List<QueueSource>, Int, Boolean) -> Started?,
    private val playAudio: (List<MixedEntry>) -> Unit,
    private val random: Random = Random.Default,
) {
    suspend fun play(shuffle: Boolean): PlaylistPlayResult {
        val pressed = current() ?: return PlaylistPlayResult.Dropped
        if (needsAllPages(pressed)) loadAll()
        val now = current()?.takeIf { it.listId == pressed.listId } ?: return PlaylistPlayResult.Dropped
        val all = chosenToPlay(pressed, now)
        // A list that stopped loading at the cap has more that will not play either.
        val capped = all.size > PLAY_CAP || (needsAllPages(pressed) && now.hasMore && now.items.size >= PLAY_CAP)
        val chosen = all.take(PLAY_CAP).mapNotNull { v -> YouTubeLinks.videoId(v.result.url)?.let { it to v.result } }
        if (chosen.isEmpty()) return PlaylistPlayResult.Dropped
        if (now.audioOnly) {
            val entries = chosen.map { (id, r) ->
                MixedEntry.YouTube(id, YouTubeMeta(r.title, r.channel?.takeIf { it.isNotBlank() }, r.durationSec.toInt().takeIf { it > 0 }))
            }
            playAudio(if (shuffle) entries.shuffled(random) else entries)
            return PlaylistPlayResult.Audio(capped)
        }
        val items = chosen.map { (id, r) ->
            QueueSource.YouTube(id, r.title, r.channel?.takeIf { it.isNotBlank() }, r.durationSec.toInt().takeIf { it > 0 })
        }
        // A negative start picks a random first item when shuffling.
        return PlaylistPlayResult.Video(startVideo(items, if (shuffle) -1 else 0, shuffle), capped)
    }
}
