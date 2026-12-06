@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.abhinavxt.debforge.player.controls

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.media3.common.TrackGroup

/** How the picture fills the screen. */
enum class Fill { FIT, CROP, STRETCH }

/** A side panel over the video. */
enum class Panel { AUDIO, SUBTITLES, ONLINE_SUBTITLES, SYNC, SPEED, MORE, CHAPTERS, QUALITY, BOOKMARKS }

/** Searching OpenSubtitles from the Subtitles panel. */
sealed interface OnlineSubs {
    data object Idle : OnlineSubs
    data object Searching : OnlineSubs
    /** [anyLanguage]: searched every language, not just the preferred one. */
    data class Results(val subs: List<com.abhinavxt.debforge.data.subtitles.OnlineSubtitle>, val anyLanguage: Boolean) : OnlineSubs
    /** Fetching the one picked (the list stays). */
    data class Downloading(val subs: List<com.abhinavxt.debforge.data.subtitles.OnlineSubtitle>, val anyLanguage: Boolean, val fileId: Long) : OnlineSubs
    data class Failed(val message: Int, val anyLanguage: Boolean) : OnlineSubs
}

/** One audio or subtitle track the user can pick. */
data class TrackChoice(val group: TrackGroup, val index: Int, val label: String, val selected: Boolean)

/** What the player is doing, read a few times a second while the controls show. */
data class PlaybackSnapshot(
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val bufferedMs: Long = 0,
    /** 0 while unknown. */
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val live: Boolean = false
)

/**
 * State of DebForge's own player controls (phones and tablets; Android TV
 * keeps Media3's controller, which is built for the remote). The activity
 * owns it and changes it from gestures; the controls read it.
 */
class ControlsState {
    var visible by mutableStateOf(true)
    var locked by mutableStateOf(false)
    /** Locked, and the user tapped: show "Slide to unlock" for a moment. */
    var unlockPromptAt by mutableLongStateOf(0L)
    var panel by mutableStateOf<Panel?>(null)
    var title by mutableStateOf("")
    /** Where this video's bookmarks are kept (see bookmarkKey); null = none for this video (no stable id). */
    var bookmarkKey by mutableStateOf<String?>(null)
    var hasNext by mutableStateOf(false)
    var hasPrevious by mutableStateOf(false)
    /** Subtitle / audio sync (ms, + = later), set in the Subtitles and Audio panels. */
    var subtitleDelayMs by mutableLongStateOf(0L)
    var audioDelayMs by mutableLongStateOf(0L)
    /** Night mode: loud parts quieter, quiet parts louder (More). */
    var nightMode by mutableStateOf(false)
    /** Stats for nerds overlay (More). */
    var stats by mutableStateOf(false)
    /** Video on software decoders for this file (More). */
    var softwareDecoding by mutableStateOf(false)
    /** The file's chapters (Matroska): marks on the seek bar and the Chapters list. */
    var chapters by mutableStateOf<List<com.abhinavxt.debforge.domain.MkvChapters.Chapter>>(emptyList())
    var pipAvailable by mutableStateOf(false)
    /** Shown in the watch page's video area (not full screen): back becomes "minimise", rotate becomes "full screen", no insets. */
    var inline by mutableStateOf(false)
    /** Full screen inside the app's video host: the rotate button is "exit full screen" (back to the watch page). */
    var exitFullScreen by mutableStateOf(false)
    /** The item has an audio track to hand over to the background player ("Play as audio"). */
    /** The Quality list of a streamed YouTube video; null while it is being looked up. */
    var qualityOptions by mutableStateOf<List<com.abhinavxt.debforge.player.youtube.QualityOption>?>(null)
    var audioHandoffReady by mutableStateOf(false)
    /** Playing on a TV (DLNA). */
    var casting by mutableStateOf(false)
    /** A debrid/Library stream: not handed over to audio. */
    var debridStream by mutableStateOf(false)
    /** A stream (not a file on the phone), on a phone or tablet: can go to a TV. */
    var castAvailable by mutableStateOf(false)
    /** Not for a YouTube stream: its picture and sound are two links no other player can take. */
    var externalAvailable by mutableStateOf(true)
    /** Right-hand time shows "−12:34" (left) instead of the length. */
    var showRemaining by mutableStateOf(false)
    var fill by mutableStateOf(Fill.FIT)
    var subStyle by mutableStateOf(com.abhinavxt.debforge.player.tracks.SubtitleStyle())
    /** OpenSubtitles is set up (Settings): the Subtitles panel offers "Search online". */
    var onlineSubsAvailable by mutableStateOf(false)
    /** OpenSubtitles isn't set up yet: the Subtitles panel offers "Find subtitles online" (opens the setup). */
    var onlineSubsNeedsSetup by mutableStateOf(false)
    /** A downloaded video on a phone or tablet: the Subtitles panel offers "Add subtitle file…". */
    var subtitleFileAvailable by mutableStateOf(false)
    var onlineSubs by mutableStateOf<OnlineSubs>(OnlineSubs.Idle)
    /** Subtitles the automatic search found (Settings: "Show in subtitle menu"): a row in the Subtitles panel, downloaded only when tapped. */
    var foundSub by mutableStateOf<FoundSubtitle?>(null)
    /** Sync tools panel: where the user is, and the first matched line of "Two lines" while they find the second. */
    var syncStep by mutableStateOf(SyncStep.MENU)
    var twoLinesFirst by mutableStateOf<TwoLinePoint?>(null)
    /** "Sync automatically" (listening to the video's sound) in progress. */
    var autoSync by mutableStateOf<com.abhinavxt.debforge.player.subtitles.AutoSyncState>(com.abhinavxt.debforge.player.subtitles.AutoSyncState.Idle)
    /** Sleep timer: pause at this elapsedRealtime (0 = off)… */
    var sleepEndsAt by mutableLongStateOf(0L)
    /** …or at the end of this episode (no autoplay of the next). */
    var sleepAtEnd by mutableStateOf(false)
    /** A-B loop points (ms); B set = looping. */
    var loopA by mutableStateOf<Long?>(null)
    var loopB by mutableStateOf<Long?>(null)
    /** Keep playing the sound after leaving the player. */
    var background by mutableStateOf(false)
    /** Dragging the seek bar: don't hide meanwhile. */
    var scrubbing by mutableStateOf(false)
    var snapshot by mutableStateOf(PlaybackSnapshot())
    /** Bumped when the tracks change, so an open panel re-reads them. */
    var tracksVersion by mutableIntStateOf(0)
    /** Last tap on a control: the auto-hide timer restarts from here. */
    var lastInteraction by mutableLongStateOf(0L)

    /** Bounds (window pixels) of the tappable parts, so touches there skip the gestures. */
    internal val controlBounds = HashMap<String, Rect>()

    fun toggle() {
        if (locked) {
            unlockPromptAt = android.os.SystemClock.uptimeMillis()
            return
        }
        visible = !visible
        if (visible) touch()
    }

    fun touch() {
        lastInteraction = android.os.SystemClock.uptimeMillis()
    }

    /**
     * Should a touch at ([x], [y]) go to the controls rather than the
     * gestures? Always while locked or a panel is open (they handle every
     * touch); otherwise only on a button or the seek bar.
     */
    fun isOnControl(x: Float, y: Float): Boolean {
        if (locked || panel != null) return true
        if (!visible) return false
        return controlBounds.values.any { it.contains(androidx.compose.ui.geometry.Offset(x, y)) }
    }
}

/** [label] is the row's text, e.g. "English (OpenSubtitles)". */
data class FoundSubtitle(val sub: com.abhinavxt.debforge.data.subtitles.OnlineSubtitle, val label: String)
