package com.abhinavxt.debforge.data.follow

import android.content.Context
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.data.repository.DownloadsRepository
import com.abhinavxt.debforge.domain.AddKind
import com.abhinavxt.debforge.domain.Follow
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.download.follow.FollowJobService
import kotlinx.coroutines.flow.first

/** The service a followed show's episodes go to: the active one if it takes magnets, else another that does. */
suspend fun followService(auth: AuthRepository, downloads: DownloadsRepository): ProviderId? {
    val signedIn = auth.signedInProviders.first()
    val takesMagnets = { p: ProviderId -> AddKind.MAGNET in downloads.addCapabilities(p) }
    return auth.signedInProvider.first()?.takeIf(takesMagnets)
        ?: ProviderId.entries.firstOrNull { it in signedIn && takesMagnets(it) }
}

/**
 * Follows a show with search on (keeping what an earlier follow from the Library already handled),
 * or with [following] stops following it. Episodes are those listed from now on, in [resolution], if given.
 */
suspend fun FollowStore.toggleSearchFollow(
    context: Context,
    provider: ProviderId,
    showKey: String,
    title: String,
    following: Boolean,
    resolution: String? = null
) {
    if (following) {
        unfollow(provider, showKey)
    } else {
        val existing = all().firstOrNull { it.provider == provider && it.showKey == showKey }
        follow(
            (existing ?: Follow(provider, showKey, title, since = System.currentTimeMillis()))
                .copy(autoSearch = true, resolution = resolution ?: existing?.resolution)
        )
    }
    FollowJobService.sync(context, all().isNotEmpty())
}
