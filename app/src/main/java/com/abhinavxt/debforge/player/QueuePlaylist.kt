package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.data.playback.PlaylistEntry
import com.abhinavxt.debforge.data.playback.YouTubeMode

/** What a playlist can hold of [queue], in order: a download, or a streamed YouTube item as audio; null for a podcast stream (skipped). */
internal fun queuePlaylistEntries(queue: List<AudioTrack>): List<PlaylistEntry?> = queue.map { t ->
    val yt = t.youtube
    when {
        yt != null -> PlaylistEntry.YouTube(yt.videoId, YouTubeMode.AUDIO)
        t.isRemoteStream -> null
        else -> PlaylistEntry.Download(t.id)
    }
}
