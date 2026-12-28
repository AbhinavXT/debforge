package com.abhinavxt.debforge.ui.media

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import com.abhinavxt.debforge.ui.player.dragSwapTarget

/**
 * Touch reordering of an open playlist: the row picked up by its handle follows the finger and trades places with the
 * neighbour it is dragged over, one step at a time. A move is only asked for; the next one waits until [rows] shows it.
 * Held near the top or bottom edge, the list scrolls under it.
 */
internal class PlaylistDrag(private val grid: LazyGridState) {
    var rows: List<PlaylistRow> = emptyList()
    var onMove: (from: Int, to: Int) -> Unit = { _, _ -> }

    /** The key of the row being dragged, null when none. */
    var key by mutableStateOf<String?>(null)
        private set
    private var start = Offset.Zero
    private var total by mutableStateOf(Offset.Zero)
    private var askedAt: List<String>? = null

    private fun info(rowKey: String) = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey }

    fun begin(rowKey: String) {
        start = info(rowKey)?.offset?.toOffset() ?: return
        total = Offset.Zero
        askedAt = null
        key = rowKey
    }

    fun drag(amount: Offset) {
        val k = key ?: return
        total += amount
        val keys = rows.map { it.key }
        if (askedAt == keys) return
        val from = keys.indexOf(k).takeIf { it >= 0 } ?: return
        val own = info(k) ?: return
        val at = start + total + Offset(own.size.width / 2f, own.size.height / 2f)
        // A finger past the edge still means the row at the edge.
        val viewport = grid.layoutInfo
        val centre = Offset(
            at.x,
            at.y.coerceIn(viewport.viewportStartOffset.toFloat(), (viewport.viewportEndOffset - 1f).coerceAtLeast(viewport.viewportStartOffset.toFloat()))
        )
        val hit = grid.layoutInfo.visibleItemsInfo.firstOrNull {
            centre.x >= it.offset.x && centre.x < it.offset.x + it.size.width &&
                centre.y >= it.offset.y && centre.y < it.offset.y + it.size.height
        }?.let { keys.indexOf(it.key) }?.takeIf { it >= 0 }
        val to = dragSwapTarget(from, hit)
        if (to == from) return
        askedAt = keys
        // The list keeps its first visible row in place by key: without this it would scroll after the row that moved.
        val first = grid.firstVisibleItemIndex
        if (from == first || to == first) grid.requestScrollToItem(first, grid.firstVisibleItemScrollOffset)
        onMove(from, to)
    }

    /**
     * One frame of edge scrolling: the closer the dragged row is to the edge it is being taken to, the faster, up to
     * [maxStep]. The row's own place in the list is never scrolled off screen, which would dispose it mid-drag.
     */
    suspend fun autoScroll(maxStep: Float) {
        val own = key?.let { info(it) } ?: return
        val height = own.size.height.takeIf { it > 0 } ?: return
        val top = grid.layoutInfo.viewportStartOffset
        val bottom = grid.layoutInfo.viewportEndOffset
        val rowTop = start.y + total.y
        // Only in the direction of the drag: a row picked up at an edge stays put.
        val past = when {
            total.y > 0 -> (rowTop + height * 1.5f - bottom).coerceAtLeast(0f)
            total.y < 0 -> (rowTop - height / 2f - top).coerceAtMost(0f)
            else -> 0f
        }
        if (past == 0f) return
        val wanted = (past / height).coerceIn(-1f, 1f) * maxStep
        val step = if (wanted > 0) wanted.coerceAtMost((own.offset.y + height - top - 1f).coerceAtLeast(0f))
        else wanted.coerceAtLeast((own.offset.y - bottom + 1f).coerceAtMost(0f))
        if (step != 0f) grid.scrollBy(step)
        // Also when nothing scrolled: at the end of the list the row may still have places to go.
        drag(Offset.Zero)
    }

    fun end() {
        key = null
    }

    /** How far the dragged row is drawn from where the list has it. */
    fun offsetOf(rowKey: String): Offset {
        val at = info(rowKey)?.offset?.toOffset() ?: return Offset.Zero
        return start + total - at
    }
}

@Composable
internal fun rememberPlaylistDrag(grid: LazyGridState): PlaylistDrag {
    val drag = remember(grid) { PlaylistDrag(grid) }
    val maxStep = with(LocalDensity.current) { 12.dp.toPx() }
    val dragging = drag.key != null
    LaunchedEffect(drag, dragging) {
        while (dragging) {
            withFrameNanos { }
            drag.autoScroll(maxStep)
        }
    }
    return drag
}

internal const val DRAG_HANDLE_TAG = "playlistDragHandle"

/** The grip of a playlist row. Touch only: a remote moves rows from the row's menu, so this never takes focus. */
@Composable
internal fun DragHandle(drag: PlaylistDrag, rowKey: String) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.size(width = 40.dp, height = 48.dp).testTag(DRAG_HANDLE_TAG).pointerInput(drag, rowKey) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // Taken at once: otherwise holding the handle is a long press on the row, which selects it.
                down.consume()
                var over = Offset.Zero
                val first = awaitTouchSlopOrCancellation(down.id) { change, slop -> change.consume(); over = slop }
                    ?: return@awaitEachGesture
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                drag.begin(rowKey)
                // Also when cancelled: the handle goes away if selection starts or the row is removed.
                try {
                    drag.drag(over)
                    drag(first.id) { change -> drag.drag(change.positionChange()); change.consume() }
                } finally {
                    drag.end()
                }
            }
        },
        contentAlignment = Alignment.Center
    ) {
        // No description: it would be read with every row, and a screen reader reorders from the row's menu.
        Icon(Icons.Rounded.DragHandle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
