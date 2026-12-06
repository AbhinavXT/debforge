package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subtitles.OnlineSubtitle

/** When a starting video should look for online subtitles, and which found subtitle to add. Pure; unit-tested in AutoSubsTest. */
object AutoSubsRules {

    /**
     * Whether to search OpenSubtitles for a video that just started. Needs the setting on, an API key, a phone or
     * tablet, and no text track in the user's language. A video whose subtitles the user turned off last time, or that
     * has a full track with no language tag (it may well be theirs), is left alone.
     */
    fun shouldSearch(
        mode: OnlineSubsWhenNone,
        hasKey: Boolean,
        isTv: Boolean,
        userTurnedSubtitlesOff: Boolean,
        textTracks: List<TextTrackInfo>,
        languages: List<String>
    ): Boolean {
        if (mode == OnlineSubsWhenNone.OFF || !hasKey || isTv || userTurnedSubtitlesOff) return false
        if (hasUntaggedFullTrack(textTracks)) return false
        return SubtitleAutoPick.needsSubtitles(textTracks, languages)
    }

    /** A full (not forced) text track with no language tag may well be the user's, so it counts as covering any language. Shared with the download-time fetch. */
    fun hasUntaggedFullTrack(textTracks: List<TextTrackInfo>): Boolean =
        textTracks.any { !it.forced && it.language.isNullOrBlank() }

    /** The subtitle to add silently to the track list after a search (never switched on), or null when nothing was found. */
    fun subtitleToAdd(pick: AutoPickResult): OnlineSubtitle? = when (pick) {
        is AutoPickResult.Add -> pick.subtitle
        is AutoPickResult.Offer -> pick.subtitle
        AutoPickResult.Nothing -> null
    }
}
