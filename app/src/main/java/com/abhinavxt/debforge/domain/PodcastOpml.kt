package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.net.SecureXml
import com.abhinavxt.debforge.data.podcast.PodcastFeeds
import org.w3c.dom.Element
import java.io.InputStream

/** A podcast feed in an OPML file: normalized feed url and display title. */
data class OpmlFeed(val url: String, val title: String)

/** Reads and writes podcast subscriptions as OPML, the format every podcast app imports and exports. */
object PodcastOpml {
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_FEEDS = 2000

    /** Every outline with an xmlUrl (nested category outlines included), deduplicated by url. Throws on malformed XML or a file over [MAX_BYTES]. */
    fun parse(input: InputStream): List<OpmlFeed> {
        val bytes = input.readNBytes(MAX_BYTES + 1)
        require(bytes.size <= MAX_BYTES) { "OPML too large" }
        val doc = SecureXml.documentBuilderFactory().newDocumentBuilder().parse(bytes.inputStream())
        val nodes = doc.getElementsByTagName("outline")
        val feeds = LinkedHashMap<String, OpmlFeed>()
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val url = PodcastFeeds.normalizeUrl(e.getAttribute("xmlUrl").ifBlank { e.getAttribute("xmlurl") }) ?: continue
            val title = e.getAttribute("title").trim().ifEmpty { e.getAttribute("text").trim() }.ifEmpty { url.substringAfter("://").substringBefore('/') }
            feeds.putIfAbsent(url, OpmlFeed(url, title))
            if (feeds.size >= MAX_FEEDS) break
        }
        return feeds.values.toList()
    }

    /** OPML 2.0 for (url, title) pairs. */
    fun export(feeds: List<Pair<String, String>>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n  <head><title>DebForge podcasts</title></head>\n  <body>\n")
        for ((url, title) in feeds) {
            append("    <outline type=\"rss\" text=\"").append(esc(title)).append("\" title=\"").append(esc(title))
                .append("\" xmlUrl=\"").append(esc(url)).append("\"/>\n")
        }
        append("  </body>\n</opml>\n")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .replace("\n", "&#10;").replace("\r", "&#13;").replace("\t", "&#9;")
}
