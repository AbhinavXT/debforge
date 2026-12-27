package com.abhinavxt.debforge.widget

import com.abhinavxt.debforge.data.playback.PlaybackEntity
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.data.profile.profilePassed
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.domain.Resume
import com.abhinavxt.debforge.ui.browse.isYouTubeStreamPosition
import kotlin.math.roundToInt

/** One poster of the Continue watching widget. */
data class ContinueTile(
    val itemId: String,
    val title: String,
    val groupKey: String,
    val percent: Int,
    val positionMs: Long,
    val durationMs: Long,
    /** The cached TMDB poster; null until one has been looked up. */
    val poster: String? = null
)

/** What the widget shows. [locked] (app lock on) hides every title. */
data class ContinueState(val locked: Boolean, val tiles: List<ContinueTile>)

fun continueState(locked: Boolean, tiles: List<ContinueTile>) = ContinueState(locked, if (locked) emptyList() else tiles)

/** The active profile has a lock that was not passed (after a restart): its titles stay hidden. */
fun activeLocked(profiles: List<Profile>, activeId: Long, unlocked: Set<Long>, screenLock: () -> Boolean): Boolean =
    profiles.any { it.id == activeId && !profilePassed(it.id, it.locked, it.hasPin, unlocked, screenLock) }

/** The widget never shows more posters than this. */
const val CONTINUE_WIDGET_MAX = 5

/** The same titles, in the same order, as Home's Continue watching row. */
fun continueTiles(positions: List<PlaybackEntity>, limit: Int = CONTINUE_WIDGET_MAX): List<ContinueTile> =
    Resume.continueWatching(positions.filterNot { isYouTubeStreamPosition(it.itemId) }, { it.resumeEntry }, limit)
        .map {
            ContinueTile(
                it.itemId, it.title, ReleaseNameParser.parse(it.filename).groupKey, ((it.progress ?: 0f) * 100).roundToInt(), it.positionMs, it.durationMs
            )
        }

/** Whether two lists look the same on the widget (the position alone moving changes nothing visible). */
fun sameOnWidget(a: List<ContinueTile>, b: List<ContinueTile>): Boolean =
    a.size == b.size && a.indices.all { a[it].itemId == b[it].itemId && a[it].title == b[it].title && a[it].percent == b[it].percent && a[it].poster == b[it].poster }

fun sameOnWidget(a: ContinueState, b: ContinueState): Boolean = a.locked == b.locked && sameOnWidget(a.tiles, b.tiles)

/** How many posters fit a widget [widthDp] wide; 0 = width not known yet. */
fun continueSlots(widthDp: Int): Int =
    if (widthDp <= 0) 3 else ((widthDp - 24) / 80).coerceIn(1, CONTINUE_WIDGET_MAX)
