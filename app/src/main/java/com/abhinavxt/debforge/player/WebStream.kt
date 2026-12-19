package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.DirectLinkParser

/** How to fetch a video found on a web page: the headers the host wants, and whether it is an HLS playlist. */
data class WebStream(val headers: Map<String, String>, val hls: Boolean) {
    companion object {
        /** Referer, User-Agent and Origin (some hosts 404 without it) of the page [item] was found on. */
        fun of(item: DownloadItem): WebStream {
            val headers = LinkedHashMap<String, String>()
            item.referer?.takeIf { it.isNotBlank() }?.let { ref ->
                headers["Referer"] = ref
                originOf(ref)?.let { headers["Origin"] = it }
            }
            item.userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
            return WebStream(headers, item.sourceRef.startsWith(DirectLinkParser.HLS_PREFIX))
        }

        /** "https://host[:port]" of [url]; null when it is not an http(s) URL. */
        fun originOf(url: String): String? =
            Regex("^(https?://[^/?#]+)", RegexOption.IGNORE_CASE).find(url.trim())?.groupValues?.get(1)
    }
}
