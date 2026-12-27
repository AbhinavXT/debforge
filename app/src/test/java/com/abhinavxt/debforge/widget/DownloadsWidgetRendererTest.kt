package com.abhinavxt.debforge.widget

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.QueueRow
import com.abhinavxt.debforge.domain.QueueSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadsWidgetRendererTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val summary = QueueSummary.of(listOf(QueueRow("Secret.mkv", DownloadState.DOWNLOADING, 50, 100, 1)))

    private fun view(s: QueueSummary, appLock: Boolean) =
        WidgetRenderer.render(context, s, appLock).apply(context, FrameLayout(context))

    @Test fun theFileNameShowsWithoutAppLock() {
        val name = view(summary, appLock = false).findViewById<TextView>(R.id.widget_name)
        assertEquals("Secret.mkv", name.text.toString())
        assertEquals(View.VISIBLE, name.visibility)
    }

    @Test fun appLockLeavesCountsAndProgressButNoName() {
        assertNull(WidgetRenderer.shownName(summary, appLock = true))
        val v = view(summary, appLock = true)
        val name = v.findViewById<TextView>(R.id.widget_name)
        assertEquals("", name.text.toString())
        assertEquals(View.GONE, name.visibility)
        assertEquals("1 downloading", v.findViewById<TextView>(R.id.widget_counts).text.toString())
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.widget_progress).visibility)
    }

    @Test fun theIdleTextStaysUnderAppLock() {
        val name = view(QueueSummary.EMPTY, appLock = true).findViewById<TextView>(R.id.widget_name)
        assertEquals(context.getString(R.string.widget_idle), name.text.toString())
        assertEquals(View.VISIBLE, name.visibility)
    }
}
