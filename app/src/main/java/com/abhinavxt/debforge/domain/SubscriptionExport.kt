package com.abhinavxt.debforge.domain

/** Writes followed channels as a Google Takeout style subscriptions.csv that [SubscriptionImport] (and YouTube tools) read back. */
object SubscriptionExport {
    private val idInUrl = Regex("UC[A-Za-z0-9_-]{22}")

    /** The UC… id of a stored channel url (`https://www.youtube.com/channel/UC…`); null when it holds none. */
    fun channelId(url: String): String? = idInUrl.find(url)?.value

    /** (url, title) per followed channel; rows without a channel id are skipped. */
    fun csv(channels: List<Pair<String, String>>): String = buildString {
        append("Channel Id,Channel Url,Channel Title\n")
        for ((url, title) in channels) {
            val id = channelId(url) ?: continue
            append(id).append(',').append(YouTubeChannelLinks.canonical(id)).append(',').append(quote(title)).append('\n')
        }
    }

    private fun quote(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
