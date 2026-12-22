package com.abhinavxt.debforge.ui.youtube

import com.abhinavxt.debforge.data.subscriptions.AutoDownload
import com.abhinavxt.debforge.data.subscriptions.ObserveSettings
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.domain.DefaultQuality

/** Hours between checks the dialog offers; 0 = every check. */
val OBSERVE_INTERVALS = listOf(0, 6, 12, 24)

/** Qualities the dialog offers for a video download. */
val OBSERVE_QUALITIES = listOf(DefaultQuality.BEST, DefaultQuality.P1080, DefaultQuality.P720, DefaultQuality.P480)

/** Playlists change rarely and cost many requests per check; channels are one cheap feed. */
fun defaultIntervalHours(playlist: Boolean): Int = if (playlist) 6 else 0

/** The nearest offered interval at or above [hours] (24 beyond the last). */
fun snapInterval(hours: Int): Int = OBSERVE_INTERVALS.firstOrNull { it >= hours } ?: OBSERVE_INTERVALS.last()

/** What the auto-download dialog edits. [quality] only applies to video. */
data class ObserveForm(val audio: Boolean, val quality: DefaultQuality, val folder: Boolean, val intervalHours: Int) {
    fun toSettings() = ObserveSettings(
        mode = if (audio) AutoDownload.AUDIO else AutoDownload.VIDEO,
        quality = if (audio) null else quality,
        folder = folder,
        intervalHours = intervalHours,
    )
}

private fun offeredQuality(q: DefaultQuality?): DefaultQuality = q?.takeIf { it in OBSERVE_QUALITIES } ?: DefaultQuality.BEST

/** The dialog opened from a playlist screen starts from that screen's own choices. */
fun observeFormForPlaylist(audioOnly: Boolean, quality: DefaultQuality, toFolder: Boolean) =
    ObserveForm(audioOnly, offeredQuality(quality), toFolder, defaultIntervalHours(playlist = true))

/** The dialog for a channel: its saved settings when auto-download is on, else video, best quality, every check. */
fun observeFormForChannel(sub: SubscriptionEntity?): ObserveForm =
    if (sub != null && sub.autoDownload != AutoDownload.OFF) observeFormOf(sub)
    else ObserveForm(audio = false, quality = DefaultQuality.BEST, folder = false, intervalHours = defaultIntervalHours(playlist = false))

/** The saved settings of [sub], to edit them. */
fun observeFormOf(sub: SubscriptionEntity) = ObserveForm(
    audio = sub.autoDownload == AutoDownload.AUDIO,
    quality = offeredQuality(DefaultQuality.entries.firstOrNull { it.name == sub.quality }),
    folder = sub.folder,
    intervalHours = snapInterval(sub.intervalHours),
)

/** Whether [sub] belongs in the management list: an observed playlist, or a channel that auto-downloads. */
fun isObserved(sub: SubscriptionEntity): Boolean =
    sub.kind == SubscriptionKind.YT_PLAYLIST || (sub.kind == SubscriptionKind.YT_CHANNEL && sub.autoDownload != AutoDownload.OFF)

enum class ObserveStatus { PAUSED, ERROR, NEVER, CHECKED }

fun observeStatus(sub: SubscriptionEntity): ObserveStatus = when {
    sub.paused -> ObserveStatus.PAUSED
    sub.lastError != null -> ObserveStatus.ERROR
    sub.lastChecked == 0L -> ObserveStatus.NEVER
    else -> ObserveStatus.CHECKED
}
