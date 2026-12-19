package com.abhinavxt.debforge.player

import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.domain.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebStreamTest {
    private fun item(ref: String, referer: String?, ua: String? = null) = DownloadItem(
        "id", ProviderId.DIRECT, "v.mp4", ref, "https://cdn/x", "cdn", 0, 1, null, referer = referer, userAgent = ua
    )

    @Test fun headersCarryRefererOriginAndUserAgent() {
        val w = WebStream.of(item("hls:https://cdn/m.m3u8", "https://site.tv:8080/watch/1?x=2", "UA"))
        assertEquals(mapOf("Referer" to "https://site.tv:8080/watch/1?x=2", "Origin" to "https://site.tv:8080", "User-Agent" to "UA"), w.headers)
        assertTrue(w.hls)
    }

    @Test fun directFileHasNoHeadersWithoutPage() {
        val w = WebStream.of(item("https://cdn/v.mp4", null))
        assertTrue(w.headers.isEmpty())
        assertFalse(w.hls)
        assertNull(WebStream.originOf("blob:foo"))
    }
}
