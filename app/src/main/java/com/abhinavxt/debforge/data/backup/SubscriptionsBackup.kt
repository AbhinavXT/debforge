package com.abhinavxt.debforge.data.backup

import com.abhinavxt.debforge.data.subscriptions.AutoDownload
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.YouTubeChannelLinks
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.isMixListId

/**
 * Followed YouTube channels and podcasts as the "subscriptions" section of a backup:
 * `{"v":1,"items":[{"k":"YT_CHANNEL"|"PODCAST","u":url,"t":title,"a":artworkUrl,"ad":"OFF"|"AUDIO"|"VIDEO",
 * optional "f":true (folder), "q":quality name, "p":true (paused), "iv":hours (missing = defaults),
 * optional filters "hs":true,"mn":minutes,"mx":minutes,"tc":keyword (missing = no filter)}]}`.
 * Feed items and sponsor segments are not included. Pure; the decoder never throws.
 */
object SubscriptionsBackup {
    /** Older versions reject backups over 256 KB; this section stays well below that. */
    const val MAX_EXPORT = 300
    private const val MAX_IMPORT = 1000

    data class Item(
        val kind: SubscriptionKind,
        val url: String,
        val title: String,
        val artworkUrl: String? = null,
        val autoDownload: AutoDownload = AutoDownload.OFF,
        val hideShorts: Boolean = false,
        val minMinutes: Int? = null,
        val maxMinutes: Int? = null,
        val titleContains: String? = null,
        val folder: Boolean = false,
        val quality: String? = null,
        val paused: Boolean = false,
        val intervalHours: Int = 0,
    )

    fun toJson(subs: List<SubscriptionEntity>): Map<String, Any?> = linkedMapOf(
        "v" to 1,
        "items" to subs.sortedBy { it.title.lowercase() }.take(MAX_EXPORT).map {
            linkedMapOf<String, Any?>(
                "k" to it.kind.name, "u" to it.url, "t" to it.title, "a" to it.artworkUrl, "ad" to it.autoDownload.name
            ).apply {
                if (it.hideShorts) put("hs", true)
                it.minMinutes?.let { v -> put("mn", v) }
                it.maxMinutes?.let { v -> put("mx", v) }
                it.titleContains?.let { v -> put("tc", v) }
                if (it.folder) put("f", true)
                it.quality?.let { v -> put("q", v) }
                if (it.paused) put("p", true)
                if (it.intervalHours > 0) put("iv", it.intervalHours)
            }
        }
    )

    fun fromJson(value: Any?): List<Item> {
        val m = value as? Map<*, *> ?: return emptyList()
        return (m["items"] as? List<*>).orEmpty().take(MAX_IMPORT).mapNotNull { e ->
            val o = e as? Map<*, *> ?: return@mapNotNull null
            val kind = (o["k"] as? String)?.let { n -> SubscriptionKind.entries.firstOrNull { it.name == n } } ?: return@mapNotNull null
            val raw = (o["u"] as? String)?.trim()?.takeIf { it.length in 1..2048 } ?: return@mapNotNull null
            val url = if (kind == SubscriptionKind.YT_CHANNEL) YouTubeChannelLinks.canonicalUrl(raw) ?: return@mapNotNull null
            else if (kind == SubscriptionKind.YT_PLAYLIST) YouTubeLinks.playlistUrl(raw)?.takeUnless { isMixListId(it.substringAfter("list=")) } ?: return@mapNotNull null
            else raw.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@mapNotNull null
            val title = (o["t"] as? String)?.trim()?.take(300)?.takeIf { it.isNotEmpty() } ?: url
            val art = (o["a"] as? String)?.takeIf { it.length <= 2048 && (it.startsWith("https://") || it.startsWith("http://")) }
            val auto = (o["ad"] as? String)?.let { n -> AutoDownload.entries.firstOrNull { it.name == n } } ?: AutoDownload.OFF
            fun minutes(key: String) = (o[key] as? Number)?.toInt()?.takeIf { it in 1..9999 }
            Item(
                kind, url, title, art, auto,
                hideShorts = o["hs"] == true, minMinutes = minutes("mn"), maxMinutes = minutes("mx"),
                titleContains = (o["tc"] as? String)?.trim()?.take(100)?.takeIf { it.isNotEmpty() },
                folder = o["f"] == true,
                quality = (o["q"] as? String)?.takeIf { n -> DefaultQuality.entries.any { it.name == n } },
                paused = o["p"] == true,
                intervalHours = (o["iv"] as? Number)?.toInt()?.takeIf { it in 1..720 } ?: 0,
            )
        }.distinctBy { it.url }
    }

    /**
     * Entities to insert for [incoming], skipping urls in [existingUrls]. `since` = [now] and lastChecked = 0:
     * the planner only calls an entry new when it was published after `since`, so everything already on the
     * feed at restore time is recorded by the next check as not new, and nothing is auto-downloaded for it.
     */
    fun toInsert(incoming: List<Item>, existingUrls: Set<String>, now: Long): List<SubscriptionEntity> =
        incoming.filter { it.url !in existingUrls }.map {
            SubscriptionEntity(
                kind = it.kind, url = it.url, title = it.title, artworkUrl = it.artworkUrl,
                autoDownload = it.autoDownload, since = now, lastChecked = 0,
                hideShorts = it.hideShorts, minMinutes = it.minMinutes, maxMinutes = it.maxMinutes, titleContains = it.titleContains,
                folder = it.folder, quality = it.quality, paused = it.paused, intervalHours = it.intervalHours,
            )
        }
}
