package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.MkvChapters
import com.abhinavxt.debforge.ui.player.dragSwapTarget
import com.abhinavxt.debforge.ui.player.queueRowKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueGestureTest {
    @Test fun restoreIndexStaysInsideTheQueue() {
        assertEquals(2, restoreIndex(2, 5))
        assertEquals(5, restoreIndex(9, 5))
        assertEquals(0, restoreIndex(-1, 5))
        assertEquals(0, restoreIndex(3, 0))
    }

    @Test fun chapterIndexAtPicksTheLastStartedChapter() {
        val c = listOf(MkvChapters.Chapter(0, 10_000, "a"), MkvChapters.Chapter(10_000, 20_000, "b"), MkvChapters.Chapter(20_000, null, null))
        assertEquals(0, chapterIndexAt(c, 0))
        assertEquals(0, chapterIndexAt(c, 9_999))
        assertEquals(1, chapterIndexAt(c, 10_000))
        assertEquals(2, chapterIndexAt(c, 99_000))
        assertEquals(-1, chapterIndexAt(emptyList(), 5))
        assertEquals(-1, chapterIndexAt(listOf(MkvChapters.Chapter(5_000, null, "x")), 1_000))
    }

    @Test fun dragSwapsOneStepTowardTheRowUnderTheFinger() {
        assertEquals(3, dragSwapTarget(3, null))
        assertEquals(3, dragSwapTarget(3, 3))
        assertEquals(4, dragSwapTarget(3, 6))
        assertEquals(2, dragSwapTarget(3, 0))
    }

    @Test fun rowKeysStayUniqueForARepeatedTrack() {
        val keys = queueRowKeys(listOf("a", "b", "a"))
        assertEquals(3, keys.toSet().size)
        assertEquals("a", keys[0])
    }
}
