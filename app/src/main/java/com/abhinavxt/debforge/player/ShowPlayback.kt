package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.data.podcast.ShowPrefs

/**
 * The speed an item starts at: its show's own speed, else the user's own ([baseSpeed], what they set in the player
 * outside a show's episode). The show's value applies at the start of the item only.
 */
fun speedAtItemStart(show: ShowPrefs?, baseSpeed: Float): Float = show?.speed ?: baseSpeed

/** Intro and outro are both ignored when together they cover the whole episode (an unknown length cannot tell). */
fun skipsApply(show: ShowPrefs?, durationMs: Long): Boolean =
    show != null && (durationMs <= 0 || (show.introSec + show.outroSec) * 1000L < durationMs)

/**
 * Where to seek at an item's start to skip its intro, or null: not when it is off, when the position is already past
 * the intro (a resumed episode), or when intro and outro cover the episode.
 */
fun introSeekMs(show: ShowPrefs?, positionMs: Long, durationMs: Long): Long? {
    if (show == null || show.introSec <= 0 || !skipsApply(show, durationMs)) return null
    val target = show.introSec * 1000L
    return target.takeIf { positionMs < it && (durationMs <= 0 || it < durationMs) }
}

/** Whether the position is inside the outro, so the episode should end now. Needs a known length. */
fun inOutro(show: ShowPrefs?, positionMs: Long, durationMs: Long): Boolean =
    show != null && show.outroSec > 0 && durationMs > 0 && skipsApply(show, durationMs) &&
        positionMs >= durationMs - show.outroSec * 1000L

/** The longest step between two ticks that still counts as playing on (a bigger jump is a seek). */
const val OUTRO_MAX_STEP_MS = 1_500L

/**
 * Whether playback has just run into the outro: the previous tick ([lastMs], -1 = none) was before it and the step to
 * [positionMs] is small. An episode opened inside its outro, or a seek into it, does not skip.
 */
fun outroCrossed(show: ShowPrefs?, lastMs: Long, positionMs: Long, durationMs: Long): Boolean =
    show != null && lastMs >= 0 && !inOutro(show, lastMs, durationMs) && inOutro(show, positionMs, durationMs) &&
        positionMs - lastMs in 0..OUTRO_MAX_STEP_MS
