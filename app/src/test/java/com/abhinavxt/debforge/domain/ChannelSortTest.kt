package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subscriptions.ChannelWithUpload
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelSortTest {
    private fun ch(id: Long, title: String, upload: Long? = null, pinned: Boolean = false) =
        ChannelWithUpload(SubscriptionEntity(id = id, kind = SubscriptionKind.YT_CHANNEL, url = "u$id", title = title, since = 0, pinned = pinned), upload)

    private val list = listOf(ch(1, "beta", 50), ch(2, "Alpha", null), ch(3, "gamma", 90, pinned = true), ch(4, "Delta", 70))

    private fun List<ChannelWithUpload>.ids(s: ChannelSort) = sortedFor(s).map { it.sub.id }

    @Test fun nameIsCaseInsensitiveWithPinsFirst() = assertEquals(listOf(3L, 2, 1, 4), list.ids(ChannelSort.NAME))

    @Test fun latestUploadPutsUnknownLast() = assertEquals(listOf(3L, 4, 1, 2), list.ids(ChannelSort.LATEST_UPLOAD))

    @Test fun recentlyFollowedIsNewestIdFirst() = assertEquals(listOf(3L, 4, 2, 1), list.ids(ChannelSort.RECENTLY_FOLLOWED))
}
