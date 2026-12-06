package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subtitles.OnlineSubtitle

/** When a starting video should look for online subtitles, and what to do with a found subtitle. Pure; unit-tested in AutoSubsTest. */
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

    /**
     * What to do with a search result: list it in the subtitle menu without downloading ([AutoSubsAction.ListEntry],
     * the "show in subtitle menu" results), or fetch it into the track list without switching it on
     * ([AutoSubsAction.AddQuietly], only an exact match the user opted into; never for a YouTube stream, whose
     * side-loaded subtitles are flagged default and would switch on).
     */
    fun decide(pick: AutoPickResult, isYoutube: Boolean): AutoSubsAction = when (pick) {
        is AutoPickResult.Add -> if (isYoutube) AutoSubsAction.ListEntry(pick.subtitle) else AutoSubsAction.AddQuietly(pick.subtitle)
        is AutoPickResult.Offer -> AutoSubsAction.ListEntry(pick.subtitle)
        AutoPickResult.Nothing -> AutoSubsAction.None
    }
}

sealed interface AutoSubsAction {
    data object None : AutoSubsAction
    /** Shown as a row in the Subtitles panel; nothing is downloaded until the user taps it. */
    data class ListEntry(val sub: OnlineSubtitle) : AutoSubsAction
    /** Downloaded and added to the track list now, not switched on. */
    data class AddQuietly(val sub: OnlineSubtitle) : AutoSubsAction
}
