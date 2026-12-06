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

class ChapterLookupTest {
    @Test fun removingOneEntryKeepsItsTwin() {
        assertEquals(listOf("a", "b", "a"), queueWithoutIndex(listOf("a", "a", "b", "a"), 1))
        assertEquals(listOf("a"), queueWithoutIndex(listOf("a"), 3))
    }

    @Test fun undoPutsTheEntryBackAtTheIndexItWasRemovedFrom() {
        val q = listOf("a", "b", "c", "d")
        val without = queueWithoutIndex(q, 2)
        val back = without.toMutableList().also { it.add(restoreIndex(2, without.size), "c") }
        assertEquals(q, back)
    }

    @Test fun backoffDoublesUpToTenMinutes() {
        assertEquals(60_000L, ChapterBackoff.backoffMs(1))
        assertEquals(120_000L, ChapterBackoff.backoffMs(2))
        assertEquals(600_000L, ChapterBackoff.backoffMs(9))
        val b = ChapterBackoff()
        assertEquals(true, b.allowed(0))
        b.failed(1_000)
        assertEquals(false, b.allowed(30_000))
        assertEquals(true, b.allowed(61_000))
        b.succeeded()
        assertEquals(true, b.allowed(0))
    }
}
