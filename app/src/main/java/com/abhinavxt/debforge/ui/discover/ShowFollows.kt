package com.abhinavxt.debforge.ui.discover

import android.content.Context
import com.abhinavxt.debforge.data.follow.FollowStore
import com.abhinavxt.debforge.data.follow.followService
import com.abhinavxt.debforge.data.follow.toggleSearchFollow
import com.abhinavxt.debforge.data.metadata.MetadataRepository
import com.abhinavxt.debforge.data.metadata.TmdbApi
import com.abhinavxt.debforge.data.metadata.TmdbTitle
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.data.repository.DownloadsRepository
import com.abhinavxt.debforge.data.search.SearchSourceStore
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.ReleaseNameParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import javax.inject.Inject

/** A show that can be followed for new episodes; [following] once it is. */
data class ShowFollow(
    val title: String,
    val showKey: String,
    val provider: ProviderId,
    val serviceName: String,
    val following: Boolean
)

/** Following a TMDB show: the same follow the Search tab makes. */
interface ShowFollows {
    /** Null while following isn't possible: no search source, or no service that takes magnets. */
    fun offer(show: TmdbTitle): Flow<ShowFollow?>
    suspend fun toggle(follow: ShowFollow)
}

class SearchShowFollows @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: FollowStore,
    private val sources: SearchSourceStore,
    private val auth: AuthRepository,
    private val downloads: DownloadsRepository,
    private val api: TmdbApi,
    private val metadata: MetadataRepository
) : ShowFollows {

    override fun offer(show: TmdbTitle): Flow<ShowFollow?> = flow {
        // Releases are named in English; without a language TMDB answers in it, whatever the lists use.
        val name = englishName(show.tmdbId) ?: show.title
        val showKey = ReleaseNameParser.parse("$name S01E01").groupKey
        emitAll(
            combine(sources.sources, store.follows, auth.signedInProviders, auth.signedInProvider) { list, follows, _, _ ->
                val provider = if (list.isEmpty()) null else followService(auth, downloads)
                provider?.let { p ->
                    ShowFollow(
                        title = name,
                        showKey = showKey,
                        provider = p,
                        serviceName = auth.info(p).displayName,
                        following = follows.any { it.provider == p && it.showKey == showKey && it.autoSearch }
                    )
                }
            }
        )
    }

    private suspend fun englishName(id: Long): String? {
        if (!metadata.enabled.first()) return null
        return try {
            api.tvDetails(id).name?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    override suspend fun toggle(follow: ShowFollow) =
        store.toggleSearchFollow(context, follow.provider, follow.showKey, follow.title, follow.following)
}
