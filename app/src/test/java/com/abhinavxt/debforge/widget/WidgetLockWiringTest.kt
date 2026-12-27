package com.abhinavxt.debforge.widget

import android.appwidget.AppWidgetManager
import android.os.Looper
import android.widget.TextView
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.local.DownloadEntity
import com.abhinavxt.debforge.data.playback.AudioQueueStore
import com.abhinavxt.debforge.data.playback.QueueSnapshot
import com.abhinavxt.debforge.data.playback.SavedPosition
import com.abhinavxt.debforge.data.playback.SavedTrack
import com.abhinavxt.debforge.data.playback.Snapshot
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.prefs.settingsDataStore
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.player.AudioRepeat
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import javax.inject.Inject

/** That the placed player and downloads widgets are really drawn with app lock taken into account. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, sdk = [34])
class WidgetLockWiringTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var playerSync: PlayerWidgetSync
    @Inject lateinit var downloadsSync: WidgetSync
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var downloads: DownloadDao
    @Inject lateinit var queue: AudioQueueStore

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val widgets get() = shadowOf(AppWidgetManager.getInstance(context))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Before fun setUp() {
        hilt.inject()
        runBlocking {
            context.settingsDataStore.edit { it.clear() }
            queue.saveQueue(
                Snapshot(
                    QueueSnapshot(listOf(SavedTrack("s", "Secret song", null, false, null, null, "http://127.0.0.1:9/s", null)), false, AudioRepeat.OFF, 1f),
                    SavedPosition("s", 0, 100_000)
                )
            )
            downloads.upsert(
                DownloadEntity(
                    id = "d", provider = ProviderId.TORBOX, filename = "Secret.mkv", sourceRef = "s", downloadUrl = "", host = "",
                    filesize = 100, chunksAllowed = 1, state = DownloadState.PAUSED, updatedAt = 1
                )
            )
        }
    }

    @After fun tearDown() {
        scope.cancel()
    }

    private fun waitFor(done: () -> Boolean) {
        repeat(400) {
            if (done()) return
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(10)
        }
        throw AssertionError("timed out")
    }

    private fun text(widget: Int, view: Int) = widgets.getViewFor(widget).findViewById<TextView>(view).text.toString()

    private fun appLock(on: Boolean) = runBlocking { settings.setAppLock(on) }

    @Test fun thePlayerWidgetFollowsAppLock() {
        appLock(true)
        val id = widgets.createWidget(PlayerWidget::class.java, R.layout.widget_player)
        playerSync.start(scope)
        val locked = context.getString(R.string.lock_prompt_title)
        waitFor { text(id, R.id.widget_title) == locked }

        appLock(false)
        waitFor { text(id, R.id.widget_title) == "Secret song" }

        appLock(true)
        waitFor { text(id, R.id.widget_title) == locked }
    }

    @Test fun theDownloadsWidgetFollowsAppLock() {
        appLock(true)
        // Placing it draws through the provider itself.
        val id = widgets.createWidget(DownloadsWidget::class.java, R.layout.widget_downloads)
        val counts = context.resources.getQuantityString(R.plurals.widget_n_paused, 1, 1)
        waitFor { text(id, R.id.widget_counts) == counts }
        check(text(id, R.id.widget_name) == "")

        downloadsSync.start(scope)
        appLock(false)
        waitFor { text(id, R.id.widget_name) == "Secret.mkv" }

        appLock(true)
        waitFor { text(id, R.id.widget_name) == "" }
    }
}
