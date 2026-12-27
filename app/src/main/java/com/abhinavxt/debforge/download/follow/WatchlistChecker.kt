package com.abhinavxt.debforge.download.follow

import android.content.Context
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.data.repository.DownloadsRepository
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.data.search.SearchSourceStore
import com.abhinavxt.debforge.data.watchlist.WatchState
import com.abhinavxt.debforge.data.watchlist.WatchlistDao
import com.abhinavxt.debforge.data.watchlist.WatchlistEntity
import com.abhinavxt.debforge.domain.AddKind
import com.abhinavxt.debforge.domain.AddRequest
import com.abhinavxt.debforge.domain.DataResult
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SearchKind
import com.abhinavxt.debforge.domain.SearchQuality
import com.abhinavxt.debforge.domain.WatchlistMatch
import com.abhinavxt.debforge.download.DownloadNotifications
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** What to tell the user about a release found for a watchlist title. */
data class WatchlistNotice(
    val rowId: Long,
    /** "Dune: Part Two (2024)", "The Bear · S01". */
    val name: String,
    val resolution: String?,
    val size: Long?,
    val cached: Boolean,
    /** The service known to have it cached. */
    val cachedOn: String? = null,
    /** The service it was added to. */
    val addedTo: String? = null,
    /** A signed-in service takes magnets, so Add can be offered. */
    val canAdd: Boolean = true,
    val error: String? = null
)

data class WatchlistSettings(
    val autoAdd: Boolean = false,
    val minQuality: SearchQuality = SearchQuality.FULL_HD,
    val maxBytes: Long? = null
)

/** Hashes cached on a service; [on] is null when they are cached somewhere but not necessarily where they'd be added. */
data class CachedHashes(val hashes: Set<String>, val on: ProviderId?)

/** Everything [WatchlistChecker] needs from the rest of the app. */
interface WatchlistEnv {
    suspend fun sourceCount(): Int
    suspend fun search(query: SearchRepository.Query): SearchRepository.Outcome
    /** Where a release would be added: the active service if it takes magnets, else another signed-in one. */
    suspend fun target(): ProviderId?
    /** Null when no service can tell. */
    suspend fun cached(target: ProviderId?, hashes: List<String>): CachedHashes?
    fun serviceName(provider: ProviderId): String
    /** Success, or the message to show. */
    suspend fun add(provider: ProviderId, magnet: String): DataResult<Unit>
    suspend fun settings(): WatchlistSettings
    fun checkFailedMessage(): String
    fun noServiceMessage(): String
    fun notify(notices: List<WatchlistNotice>)
}

/**
 * Looks for releases of watchlist titles in the user's own search sources (nothing else is
 * searched), and notifies, or adds to the service if the user turned that on. Adding only sends
 * the release to the service; nothing is downloaded. Third step of [FollowJobService].
 */
@Singleton
class WatchlistChecker @Inject constructor(
    private val dao: WatchlistDao,
    private val env: WatchlistEnv
) {
    private val checkLock = Mutex()

    // Apart from the check's lock: the notification's Add must not wait for slow searches.
    private val addLock = Mutex()

    internal var pauseMs = 2_000L

    sealed interface Added {
        /** [notice] replaces the title's notification. */
        data class Done(val notice: WatchlistNotice) : Added
        data class Failed(val notice: WatchlistNotice) : Added
        /** Removed, already added or nothing found any more. */
        data object Gone : Added
    }

    suspend fun check(now: Long = System.currentTimeMillis()) = checkLock.withLock {
        val sources = env.sourceCount()
        if (sources == 0) return@withLock
        // Profiles wanting the same title share one search.
        val titles = dao.due(now, MAX_ROWS).groupBy { it.kind to it.tmdbId }.values.take(MAX_SEARCHES)
        if (titles.isEmpty()) return@withLock
        val settings = env.settings()
        val notices = mutableListOf<WatchlistNotice>()
        try {
            for ((i, rows) in titles.withIndex()) {
                if (i > 0) delay(pauseMs)
                if (!checkTitle(rows, sources, settings, now, notices)) break
            }
        } finally {
            // Also when the job is stopped half way: these rows won't be checked again.
            withContext(NonCancellable) { if (notices.isNotEmpty()) env.notify(notices) }
        }
    }

    /** False when no source answered, so the rest would fail too. */
    private suspend fun checkTitle(
        rows: List<WatchlistEntity>,
        sources: Int,
        settings: WatchlistSettings,
        now: Long,
        notices: MutableList<WatchlistNotice>
    ): Boolean {
        val row = rows.first()
        val show = row.kind == MediaKind.SHOW
        val wanted = WatchlistMatch.Wanted(
            row.kind, row.title, row.originalTitle, row.year, row.targetSeason ?: 1, settings.minQuality, settings.maxBytes
        )
        val outcome = env.search(
            SearchRepository.Query(
                row.title,
                if (show) SearchKind.SHOW else SearchKind.MOVIE,
                season = if (show) wanted.season else null,
                imdb = row.imdbId,
                completePacks = show
            )
        )
        if (outcome.results.isEmpty() && outcome.failures.size >= sources) {
            // lastCheckedAt stays, so the rows are due again on the next run.
            rows.forEach { dao.setChecked(it.id, it.lastCheckedAt, env.checkFailedMessage()) }
            return false
        }
        var candidates = WatchlistMatch.candidates(wanted, outcome.results)
        val target = if (candidates.isEmpty()) null else env.target()
        val cache = if (candidates.isEmpty()) null else env.cached(target, candidates.take(CACHE_CHECK_MAX).map { it.hash })
        if (cache != null) candidates = candidates.map { it.copy(cached = it.hash in cache.hashes) }
        val pick = WatchlistMatch.pick(wanted, candidates)
        if (pick == null) {
            rows.forEach { dao.setChecked(it.id, now, null) }
            return true
        }
        val cached = pick.cached == true
        // Only rows still waiting: one may have been removed or added while searching.
        val found = rows.filter { dao.setFound(it.id, pick.title, pick.hash, pick.magnet, pick.size, cached, now) > 0 }
        val first = found.firstOrNull() ?: return true

        var addedTo: String? = null
        var error: String? = null
        if (settings.autoAdd && target != null) {
            addLock.withLock {
                when (val result = env.add(target, pick.magnet)) {
                    is DataResult.Success -> {
                        found.forEach { dao.setAdded(it.id, target.name) }
                        addedTo = env.serviceName(target)
                    }
                    is DataResult.Error -> {
                        found.forEach { dao.setChecked(it.id, now, result.message) }
                        error = result.message
                    }
                }
            }
        }
        if (found.any { it.notifiedHash != pick.hash }) {
            notices += notice(first, WatchlistMatch.resolutionOf(pick), pick.size, cached).copy(
                cachedOn = if (cached) cache?.on?.let(env::serviceName) else null,
                addedTo = addedTo,
                canAdd = target != null,
                error = error
            )
            found.forEach { dao.setNotified(it.id, pick.hash) }
        }
        return true
    }

    /** The notification's Add button: sends the found release to the service. */
    suspend fun add(rowId: Long): Added = addLock.withLock {
        val row = dao.get(rowId) ?: return@withLock Added.Gone
        val magnet = row.foundMagnet
        if (row.state != WatchState.FOUND || magnet == null) return@withLock Added.Gone
        val resolution = row.foundTitle?.let { WatchlistMatch.resolutionOf(releaseNamed(it)) }
        val notice = notice(row, resolution, row.foundSize, row.foundCached == true)
        val target = env.target()
            ?: return@withLock failed(row, notice.copy(canAdd = false), env.noServiceMessage())
        when (val result = env.add(target, magnet)) {
            is DataResult.Success -> {
                dao.sameTitle(row.kind, row.tmdbId)
                    .filter { it.state == WatchState.FOUND && it.foundHash == row.foundHash }
                    .forEach { dao.setAdded(it.id, target.name) }
                Added.Done(notice.copy(addedTo = env.serviceName(target)))
            }
            is DataResult.Error -> failed(row, notice, result.message)
        }
    }

    private suspend fun failed(row: WatchlistEntity, notice: WatchlistNotice, message: String): Added {
        dao.setChecked(row.id, row.lastCheckedAt, message)
        return Added.Failed(notice.copy(error = message))
    }

    private fun releaseNamed(title: String) =
        com.abhinavxt.debforge.domain.SearchResult("", title, "", 0, null, null, null, null, null)

    private fun notice(row: WatchlistEntity, resolution: String?, size: Long?, cached: Boolean): WatchlistNotice {
        val name = when {
            row.kind == MediaKind.SHOW -> "%s · S%02d".format(java.util.Locale.ROOT, row.title, row.targetSeason ?: 1)
            row.year != null -> "${row.title} (${row.year})"
            else -> row.title
        }
        return WatchlistNotice(row.id, name, resolution, size, cached)
    }

    private companion object {
        /** Titles searched per run. */
        const val MAX_SEARCHES = 8
        const val MAX_ROWS = 64
        const val CACHE_CHECK_MAX = 100
    }
}

@Singleton
class AppWatchlistEnv @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sources: SearchSourceStore,
    private val searchRepository: SearchRepository,
    private val auth: AuthRepository,
    private val downloads: DownloadsRepository,
    private val prefs: SettingsStore
) : WatchlistEnv {

    override suspend fun sourceCount(): Int = sources.all().size

    override suspend fun search(query: SearchRepository.Query) = searchRepository.search(query)

    override suspend fun target(): ProviderId? {
        val signedIn = auth.signedInProviders.first()
        val order = listOfNotNull(auth.activeProvider.first()) + signedIn.sorted()
        return order.firstOrNull { it in signedIn && AddKind.MAGNET in downloads.addCapabilities(it) }
    }

    override suspend fun cached(target: ProviderId?, hashes: List<String>): CachedHashes? {
        if (target != null && downloads.supportsCacheCheck(target)) {
            val answer = downloads.cachedHashes(target, hashes)
            if (answer is DataResult.Success) return CachedHashes(answer.data, target)
        }
        return searchRepository.cachedAmong(hashes)?.let { CachedHashes(it.cached, null) }
    }

    override fun serviceName(provider: ProviderId): String = auth.info(provider).displayName

    override suspend fun add(provider: ProviderId, magnet: String): DataResult<Unit> =
        when (val result = downloads.add(provider, AddRequest.Magnet(magnet))) {
            is DataResult.Success -> DataResult.Success(Unit)
            is DataResult.Error -> result
        }

    override suspend fun settings() = WatchlistSettings(
        autoAdd = prefs.watchlistAutoAddFlow.first(),
        minQuality = prefs.watchlistMinQualityFlow.first(),
        maxBytes = prefs.watchlistMaxSizeGbFlow.first().takeIf { it > 0 }?.let { it * 1024L * 1024 * 1024 }
    )

    override fun checkFailedMessage(): String = context.getString(R.string.watchlist_bg_check_failed)

    override fun noServiceMessage(): String = context.getString(R.string.watchlist_bg_no_service)

    override fun notify(notices: List<WatchlistNotice>) = DownloadNotifications.notifyWatchlist(context, notices)
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class WatchlistEnvModule {
    @Binds
    abstract fun env(impl: AppWatchlistEnv): WatchlistEnv
}
