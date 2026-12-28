package com.abhinavxt.debforge.ui.media

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import com.abhinavxt.debforge.ui.player.dragSwapTarget

/**
 * Touch reordering of an open playlist: the row picked up by its handle follows the finger and trades places with the
 * neighbour it is dragged over, one step at a time. A move is only asked for; the next one waits until [rows] shows it.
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
        val centre = start + total + Offset(own.size.width / 2f, own.size.height / 2f)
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
internal fun rememberPlaylistDrag(grid: LazyGridState) = remember(grid) { PlaylistDrag(grid) }

internal const val DRAG_HANDLE_TAG = "playlistDragHandle"

/** The grip of a playlist row. Touch only: a remote moves rows from the row's menu, so this never takes focus. */
@Composable
internal fun DragHandle(drag: PlaylistDrag, rowKey: String) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.size(width = 40.dp, height = 48.dp).testTag(DRAG_HANDLE_TAG).pointerInput(drag, rowKey) {
            detectDragGestures(
                onDragStart = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); drag.begin(rowKey) },
                onDragEnd = drag::end,
                onDragCancel = drag::end,
                onDrag = { change, amount -> change.consume(); drag.drag(amount) }
            )
        },
        contentAlignment = Alignment.Center
    ) {
        // No description: it would be read with every row, and a screen reader reorders from the row's menu.
        Icon(Icons.Rounded.DragHandle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
