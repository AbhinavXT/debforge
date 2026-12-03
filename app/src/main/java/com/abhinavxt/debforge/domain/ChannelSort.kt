package com.abhinavxt.debforge.domain

import com.abhinavxt.debforge.data.subscriptions.ChannelWithUpload

/** Order of the followed channels list. Persisted by name: add entries, never rename. */
enum class ChannelSort { NAME, LATEST_UPLOAD, RECENTLY_FOLLOWED }

/** Pinned channels first, then the chosen order; channels without a known upload come last under [ChannelSort.LATEST_UPLOAD]. */
fun List<ChannelWithUpload>.sortedFor(sort: ChannelSort): List<ChannelWithUpload> {
    val byName = compareBy<ChannelWithUpload> { it.sub.title.lowercase() }
    val order = when (sort) {
        ChannelSort.NAME -> byName
        ChannelSort.LATEST_UPLOAD -> compareByDescending<ChannelWithUpload> { it.latestUpload ?: Long.MIN_VALUE }.then(byName)
        // `since` is the same for bulk imports, so the insert order (id) says who was followed last.
        ChannelSort.RECENTLY_FOLLOWED -> compareByDescending { it.sub.id }
    }
    return sortedWith(compareByDescending<ChannelWithUpload> { it.sub.pinned }.then(order))
}
