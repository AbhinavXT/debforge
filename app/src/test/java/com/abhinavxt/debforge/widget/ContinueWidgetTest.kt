package com.abhinavxt.debforge.widget

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.playback.PlaybackEntity
import com.abhinavxt.debforge.domain.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContinueWidgetTest {

    private fun saved(id: String, at: Long, position: Long = 600_000, duration: Long = 3_600_000, finished: Boolean = false) =
        PlaybackEntity(1, id, ProviderId.entries.first(), "ref", "$id.mkv", "Title $id", null, position, duration, finished, at)

    private fun inflate(tiles: List<ContinueTile>, slots: Int, locked: Boolean = false): View {
        val context = RuntimeEnvironment.getApplication()
        return ContinueWidgetRenderer.render(context, ContinueState(locked, tiles), emptyMap<String, Bitmap>(), slots)
            .apply(context, FrameLayout(context))
    }

    @Test fun newestUnfinishedFirstWithoutYouTubeStreams() {
        val tiles = continueTiles(
            listOf(
                saved("old", 1), saved("new", 3), saved("done", 4, finished = true),
                saved("peek", 5, position = 1_000), saved("ytstream:x", 6), saved("ytaudio:y", 7)
            )
        )
        assertEquals(listOf("new", "old"), tiles.map { it.itemId })
        assertEquals(17, tiles.first().percent)
    }

    @Test fun atMostTheLimit() {
        assertEquals(CONTINUE_WIDGET_MAX, continueTiles((1..9).map { saved("$it", it.toLong()) }).size)
    }

    @Test fun onlyVisibleChangesCount() {
        val before = continueTiles(listOf(saved("a", 1)))
        assertTrue(sameOnWidget(before, continueTiles(listOf(saved("a", 2, position = 601_000)))))
        assertFalse(sameOnWidget(before, continueTiles(listOf(saved("a", 2, position = 900_000)))))
        assertFalse(sameOnWidget(before, emptyList()))
    }

    @Test fun postersFollowTheWidth() {
        assertEquals(3, continueSlots(0))
        assertEquals(1, continueSlots(110))
        assertEquals(2, continueSlots(190))
        assertEquals(CONTINUE_WIDGET_MAX, continueSlots(900))
    }

    @Test fun nothingToResumeShowsTheEmptyText() {
        val v = inflate(emptyList(), 3)
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.widget_empty).visibility)
        assertEquals(View.GONE, v.findViewById<View>(R.id.widget_tiles).visibility)
    }

    @Test fun rendersATitleTilePerSlot() {
        val v = inflate(continueTiles(listOf(saved("a", 1))), 3)
        val row = v.findViewById<ViewGroup>(R.id.widget_tiles)
        assertEquals(3, row.childCount)
        assertEquals("Title a", row.getChildAt(0).findViewById<TextView>(R.id.widget_item_tile).text.toString())
        assertEquals(View.INVISIBLE, row.getChildAt(1).visibility)
    }

    @Test fun appLockHidesEveryTitle() {
        val tiles = continueTiles(listOf(saved("a", 1)))
        assertTrue(continueState(true, tiles).tiles.isEmpty())
        val v = inflate(tiles, 3, locked = true)
        assertEquals(View.GONE, v.findViewById<View>(R.id.widget_tiles).visibility)
        assertEquals(0, v.findViewById<ViewGroup>(R.id.widget_tiles).childCount)
        assertEquals(
            RuntimeEnvironment.getApplication().getString(R.string.widget_continue_locked),
            v.findViewById<TextView>(R.id.widget_empty).text.toString()
        )
    }

    @Test fun lockingAndAPosterArrivingAreChanges() {
        val tiles = continueTiles(listOf(saved("a", 1)))
        assertFalse(sameOnWidget(continueState(false, tiles), continueState(true, tiles)))
        assertFalse(sameOnWidget(tiles, tiles.map { it.copy(poster = "https://example.org/p.jpg") }))
        assertTrue(sameOnWidget(continueState(true, tiles), continueState(true, emptyList())))
    }
}

/** The widget's lock for a profile. */
class ContinueWidgetProfileLockTest {
    private fun profile(id: Long, locked: Boolean) = com.abhinavxt.debforge.data.profile.Profile(id, "p", 0, locked, false)

    @org.junit.Test fun hiddenOnlyWhileTheActiveProfileIsLockedAndNotPassed() {
        val profiles = listOf(profile(1, false), profile(2, true))
        org.junit.Assert.assertTrue(activeLocked(profiles, 2, emptySet()) { true })
        org.junit.Assert.assertFalse(activeLocked(profiles, 2, setOf(2)) { true })
        org.junit.Assert.assertFalse(activeLocked(profiles, 1, emptySet()) { true })
    }
}
