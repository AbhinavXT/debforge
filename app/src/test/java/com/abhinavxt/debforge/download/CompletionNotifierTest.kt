package com.abhinavxt.debforge.download

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.DownloadState
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CompletionNotifierTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val nm = context.getSystemService(NotificationManager::class.java)

    private fun done(name: String): DownloadEntity {
        val file = File(context.filesDir, name).apply { writeText("x") }
        return DownloadEntity(
            id = name, provider = ProviderId.DIRECT, filename = name, sourceRef = name, downloadUrl = "u", host = "h",
            filesize = 1, chunksAllowed = 1, state = DownloadState.COMPLETED, finalFilePath = file.path,
        )
    }

    private fun text() = nm.activeNotifications.single().notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test fun filesFinishingTogetherShareOneNotification() {
        val notifier = CompletionNotifier(context)
        notifier.notifyCompleted(done("a.mp4"))
        assertEquals("a.mp4", text())
        notifier.notifyCompleted(done("b.mp4"))
        notifier.notifyCompleted(done("c.mp4"))
        assertEquals("3 files", text())
        val lines = nm.activeNotifications.single().notification.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)!!
        assertEquals(listOf("c.mp4", "b.mp4", "a.mp4"), lines.map { it.toString() })
    }

    @Test fun countGoesOnAfterTheProcessRestarts() {
        CompletionNotifier(context).notifyCompleted(done("a.mp4"))
        CompletionNotifier(context).notifyCompleted(done("b.mp4"))
        assertEquals("2 files", text())
    }

    @Test fun startsOverOnceDismissed() {
        val notifier = CompletionNotifier(context)
        notifier.notifyCompleted(done("a.mp4"))
        notifier.notifyCompleted(done("b.mp4"))
        nm.cancelAll()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        notifier.notifyCompleted(done("c.mp4"))
        assertEquals("c.mp4", text())
    }
}
