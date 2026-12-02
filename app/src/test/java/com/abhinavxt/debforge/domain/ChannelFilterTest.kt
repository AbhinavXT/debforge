package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelFilterTest {
    private fun sub(shorts: Boolean = false, min: Int? = null, max: Int? = null, word: String? = null) =
        SubscriptionEntity(id = 1, kind = SubscriptionKind.YT_CHANNEL, url = "u", title = "c", since = 0, hideShorts = shorts, minMinutes = min, maxMinutes = max, titleContains = word)

    @Test fun noFiltersAllowEverything() = assertTrue(ChannelFilter.allows(sub(), "t", null, 5))

    @Test fun shortsAreHiddenByUrlOrKnownShortDuration() {
        val s = sub(shorts = true)
        assertFalse(ChannelFilter.allows(s, "t", "https://www.youtube.com/shorts/abc", null))
        assertFalse(ChannelFilter.allows(s, "t", "https://www.youtube.com/watch?v=a", 60))
        assertTrue(ChannelFilter.allows(s, "t", "https://www.youtube.com/watch?v=a", 61))
        assertTrue(ChannelFilter.allows(sub(), "t", "https://www.youtube.com/shorts/abc", 30))
    }

    @Test fun unknownDurationIsNeverAShortAndPassesLengthLimits() {
        val s = sub(shorts = true, min = 5, max = 10)
        assertTrue(ChannelFilter.allows(s, "t", "https://www.youtube.com/watch?v=a", null))
        assertTrue(ChannelFilter.allows(s, "t", "https://www.youtube.com/watch?v=a", 0))
    }

    @Test fun lengthLimitsAreInclusiveMinutes() {
        val s = sub(min = 5, max = 10)
        assertFalse(ChannelFilter.allows(s, "t", null, 299))
        assertTrue(ChannelFilter.allows(s, "t", null, 300))
        assertTrue(ChannelFilter.allows(s, "t", null, 600))
        assertFalse(ChannelFilter.allows(s, "t", null, 601))
    }

    @Test fun titleKeywordIsCaseInsensitiveAndBlankMeansNone() {
        assertTrue(ChannelFilter.allows(sub(word = "REVIEW"), "My review of X", null, null))
        assertFalse(ChannelFilter.allows(sub(word = "review"), "Vlog", null, null))
        assertTrue(ChannelFilter.allows(sub(word = "  "), "Vlog", null, null))
    }

    @Test fun filteredEntriesAreNeverNew() {
        val plan = FeedPlanner.plan(
            sub(shorts = true), emptySet(),
            listOf(FeedEntry("a", "short", "https://www.youtube.com/shorts/a", 100, 30), FeedEntry("b", "long", "https://www.youtube.com/watch?v=b", 100, 300)),
            now = 200,
        )
        assertEquals(listOf(false, true), plan.items.map { it.isNew })
    }

    @Test fun shortsKeepTheirLinkAndOthersBecomeWatchLinks() {
        assertEquals("https://www.youtube.com/shorts/abcdefghijk", ChannelFeed.entryUrl("https://www.youtube.com/shorts/abcdefghijk", "abcdefghijk"))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk", ChannelFeed.entryUrl("https://www.youtube.com/watch?v=abcdefghijk", "abcdefghijk"))
        assertEquals("abcdefghijk", YouTubeLinks.videoId(ChannelFeed.entryUrl("https://www.youtube.com/shorts/abcdefghijk", "abcdefghijk")))
    }

    @Test fun durationsAreMergedByIdWithoutOverwriting() {
        val merged = ChannelFeed.withDurations(
            listOf(FeedEntry("a", "a", null, 1), FeedEntry("b", "b", null, 1, 99), FeedEntry("c", "c", null, 1)),
            mapOf("a" to 120L, "b" to 5L),
        )
        assertEquals(listOf(120L, 99L, null), merged.map { it.durationSec })
    }
}
