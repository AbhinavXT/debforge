package com.abhinavxt.debforge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShareLinksTest {
    @Test fun youtubeStartOmitsTime() = assertEquals("https://youtu.be/abc", ShareLinks.youtube("abc", 4_999))
    @Test fun youtubeTimeInWholeSeconds() = assertEquals("https://youtu.be/abc?t=83", ShareLinks.youtube("abc", 83_900))
    @Test fun directLinkShared() = assertEquals("https://x.com/a.mkv", ShareLinks.original(ProviderId.DIRECT, "https://x.com/a.mkv"))
    @Test fun audioPrefixStripped() = assertEquals("https://x.com/a.mkv", ShareLinks.original(ProviderId.DIRECT, "audio:https://x.com/a.mkv"))
    @Test fun debridNeverShared() = assertNull(ShareLinks.original(ProviderId.REAL_DEBRID, "https://real-debrid.com/d/ABC"))
    @Test fun nonHttpRefHidden() = assertNull(ShareLinks.original(ProviderId.DIRECT, "hls:https://x.com/a.m3u8"))
    @Test fun audioPrefersYoutube() = assertEquals("https://youtu.be/v?t=10", ShareLinks.audio("v", "https://x/a.mp3", 10_000))
    @Test fun podcastUrl() = assertEquals("https://x/a.mp3", ShareLinks.audio(null, "https://x/a.mp3", 10_000))
    @Test fun localHidden() = assertNull(ShareLinks.audio(null, null, 0))
    @Test fun queryHidden() = assertNull(ShareLinks.original(ProviderId.DIRECT, "https://x.com/a.mkv?token=abc"))
    @Test fun userinfoHidden() = assertNull(ShareLinks.original(ProviderId.DIRECT, "https://u:p@x.com/a.mkv"))
    @Test fun credentialPathHidden() = assertNull(ShareLinks.original(ProviderId.DIRECT, "https://x.com/token/abc/a.mkv"))
    @Test fun podcastWithQueryHidden() = assertNull(ShareLinks.audio(null, "https://x/a.mp3?key=1", 0))
    @Test fun downloadedYoutube() = assertEquals("https://youtu.be/vid?t=20", ShareLinks.original(ProviderId.DIRECT, "yt:vid:-:140", 20_000))
}
