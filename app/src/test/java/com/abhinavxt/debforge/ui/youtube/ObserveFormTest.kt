package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.data.subscriptions.AutoDownload
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.domain.DefaultQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObserveFormTest {

    private fun entity(
        kind: SubscriptionKind = SubscriptionKind.YT_CHANNEL, mode: AutoDownload = AutoDownload.OFF, quality: String? = null,
        folder: Boolean = false, hours: Int = 0, paused: Boolean = false, error: String? = null, checked: Long = 0,
    ) = SubscriptionEntity(
        kind = kind, url = "u", title = "t", autoDownload = mode, since = 0, quality = quality, folder = folder,
        intervalHours = hours, paused = paused, lastError = error, lastChecked = checked,
    )

    @Test fun playlistDefaultsToSixHoursAndChannelToEveryCheck() {
        assertEquals(6, defaultIntervalHours(true))
        assertEquals(0, defaultIntervalHours(false))
    }

    @Test fun playlistFormIsPrefilledFromTheScreen() {
        val f = observeFormForPlaylist(audioOnly = true, quality = DefaultQuality.P720, toFolder = true)
        assertEquals(ObserveForm(true, DefaultQuality.P720, true, 6), f)
    }

    @Test fun unofferedQualityFallsBackToBest() {
        assertEquals(DefaultQuality.BEST, observeFormForPlaylist(false, DefaultQuality.AUDIO, false).quality)
        assertEquals(DefaultQuality.BEST, observeFormForPlaylist(false, DefaultQuality.ASK, false).quality)
    }

    @Test fun channelFormUsesSavedSettingsOnlyWhenOn() {
        assertEquals(ObserveForm(false, DefaultQuality.BEST, false, 0), observeFormForChannel(null))
        assertEquals(ObserveForm(false, DefaultQuality.BEST, false, 0), observeFormForChannel(entity(mode = AutoDownload.OFF, folder = true, hours = 12)))
        assertEquals(
            ObserveForm(true, DefaultQuality.BEST, true, 12),
            observeFormForChannel(entity(mode = AutoDownload.AUDIO, folder = true, hours = 12)),
        )
    }

    @Test fun savedQualityIsRead() {
        assertEquals(DefaultQuality.P480, observeFormOf(entity(mode = AutoDownload.VIDEO, quality = "P480")).quality)
        assertEquals(DefaultQuality.BEST, observeFormOf(entity(mode = AutoDownload.VIDEO, quality = "nonsense")).quality)
    }

    @Test fun settingsDropQualityForAudio() {
        val s = ObserveForm(true, DefaultQuality.P720, true, 24).toSettings()
        assertEquals(AutoDownload.AUDIO, s.mode)
        assertNull(s.quality)
        val v = ObserveForm(false, DefaultQuality.P720, false, 6).toSettings()
        assertEquals(AutoDownload.VIDEO, v.mode)
        assertEquals(DefaultQuality.P720, v.quality)
        assertEquals(6, v.intervalHours)
    }

    @Test fun intervalsSnapToTheOfferedOnes() {
        assertEquals(listOf(0, 6, 12, 24), OBSERVE_INTERVALS)
        assertEquals(0, snapInterval(0))
        assertEquals(6, snapInterval(1))
        assertEquals(12, snapInterval(7))
        assertEquals(24, snapInterval(100))
    }

    @Test fun observedSourcesAreOnPlaylistsAndAutoDownloadingChannels() {
        assertTrue(isObserved(entity(kind = SubscriptionKind.YT_PLAYLIST)))
        assertTrue(isObserved(entity(mode = AutoDownload.AUDIO)))
        assertFalse(isObserved(entity(mode = AutoDownload.OFF)))
        assertFalse(isObserved(entity(kind = SubscriptionKind.PODCAST, mode = AutoDownload.AUDIO)))
    }

    @Test fun statusPrefersPausedThenErrorThenNever() {
        assertEquals(ObserveStatus.PAUSED, observeStatus(entity(paused = true, error = "x", checked = 5)))
        assertEquals(ObserveStatus.ERROR, observeStatus(entity(error = "x", checked = 5)))
        assertEquals(ObserveStatus.NEVER, observeStatus(entity()))
        assertEquals(ObserveStatus.CHECKED, observeStatus(entity(checked = 5)))
    }
}
