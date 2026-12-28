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

/**
 * The whole list is meant: every row that can be played is ticked, not counting those already downloaded or queued
 * (they start unticked, as there is nothing to download, but they are part of the list to play).
 */
private fun wholeList(p: YouTubeUi.Playlist): Boolean {
    val downloaded = downloadedUrls(p.items, p.status)
    return p.items.any { !it.unavailable } && p.items.all { it.unavailable || it.result.url in p.selected || it.result.url in downloaded }
}

/** Play and Shuffle have something to act on. */
internal fun canPlay(p: YouTubeUi.Playlist): Boolean =
    wholeList(p) || p.items.any { !it.unavailable && it.result.url in p.selected }

/** The whole list is meant but there are more pages: the rest is loaded first. A mix has no end. */
internal fun needsAllPages(p: YouTubeUi.Playlist): Boolean = p.hasMore && !p.isMix && wholeList(p)

/**
 * What to play of [now], in list order, without the unavailable rows. When the whole list was meant as Play was tapped
 * ([pressed]), that is every row, including downloaded ones and pages loaded since, except those unticked since;
 * otherwise the ticked rows.
 */
internal fun chosenToPlay(pressed: YouTubeUi.Playlist, now: YouTubeUi.Playlist): List<PlaylistVideo> {
    val unticked = if (wholeList(pressed)) pressed.selected - now.selected else null
    return now.items.filter { !it.unavailable && if (unticked != null) it.result.url !in unticked else it.result.url in now.selected }
}

internal sealed interface PlaylistPlayResult {
    /** Nothing started: nothing was ticked, or the playlist was left meanwhile. */
    data object Dropped : PlaylistPlayResult
    /**
     * The video queue was asked to start; [started] is null when nothing in it could be played. [loadedOnly]: a page
     * failed to load, so only this many videos of the list were there to play.
     */
    data class Video(val started: Started?, val capped: Boolean, val loadedOnly: Int? = null) : PlaylistPlayResult
    data class Audio(val capped: Boolean, val loadedOnly: Int? = null) : PlaylistPlayResult
}

/**
 * Plays the chosen videos ([chosenToPlay]) of a playlist page: as a video queue, or through the audio queue when "Audio only" is on.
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
        val loadedOnly = now.items.size.takeIf { needsAllPages(pressed) && now.moreFailed }
        // A list that stopped loading at the cap has more that will not play either.
        val capped = all.size > PLAY_CAP || (needsAllPages(pressed) && now.hasMore && now.items.size >= PLAY_CAP)
        val chosen = all.take(PLAY_CAP).mapNotNull { v -> YouTubeLinks.videoId(v.result.url)?.let { it to v.result } }
        if (chosen.isEmpty()) return PlaylistPlayResult.Dropped
        if (now.audioOnly) {
            val entries = chosen.map { (id, r) ->
                MixedEntry.YouTube(id, YouTubeMeta(r.title, r.channel?.takeIf { it.isNotBlank() }, r.durationSec.toInt().takeIf { it > 0 }))
            }
            playAudio(if (shuffle) entries.shuffled(random) else entries)
            return PlaylistPlayResult.Audio(capped, loadedOnly)
        }
        val items = chosen.map { (id, r) ->
            QueueSource.YouTube(id, r.title, r.channel?.takeIf { it.isNotBlank() }, r.durationSec.toInt().takeIf { it > 0 })
        }
        if (current()?.listId != pressed.listId) return PlaylistPlayResult.Dropped
        // A negative start picks a random first item when shuffling.
        val started = startVideo(items, if (shuffle) -1 else 0, shuffle)
        // Looking up the first video takes a moment: if the page was left meanwhile, it must not open over the next one.
        if (current()?.listId != pressed.listId) return PlaylistPlayResult.Dropped
        return PlaylistPlayResult.Video(started, capped, loadedOnly)
    }
}
