package com.abhinavxt.debforge.download.follow

import android.content.Context
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.data.repository.DownloadsRepository
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.data.search.SearchSourceStore
import com.abhinavxt.debforge.data.watchlist.ADD_UNCONFIRMED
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.abhinavxt.debforge.data.profile.ProfileDao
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
    val error: String? = null,
    /** Only locked profiles want it: [name] is blank and the notification just counts. */
    val hidden: Boolean = false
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
    fun addTimeoutMessage(): String
    fun notify(notices: List<WatchlistNotice>)

    /** The profiles whose titles a notification must not name. */
    suspend fun lockedProfiles(): Set<Long>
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
        val settings = env.settings()
        // First what an earlier run found but never got to tell (stopped, process gone).
        isolated { announce(settings, emptyMap()) }
        val sources = env.sourceCount()
        if (sources == 0) return@withLock
        // Profiles wanting the same title share one search.
        val titles = dao.due(now, MAX_ROWS).groupBy { it.kind to it.tmdbId }.values.take(MAX_SEARCHES)
        val cachedOn = mutableMapOf<String, ProviderId>()
        var answered = false
        val failed = mutableListOf<WatchlistEntity>()
        for ((i, rows) in titles.withIndex()) {
            if (i > 0) delay(pauseMs)
            if (isolated { checkTitle(rows, sources, settings, now, cachedOn) }) answered = true else failed += rows
        }
        // A title that failed while others were answered waits twice as long (due()). When nothing
        // was answered it is the sources or the network, so the usual wait applies, also to a title
        // that had failed before.
        failed.forEach { dao.setChecked(it.id, now, if (answered) env.checkFailedMessage() else null) }
        announce(settings, cachedOn)
    }

    /** "Check now" on one waiting title: the same search and telling as a run, whether or not it is due. */
    suspend fun checkNow(rowId: Long, now: Long = System.currentTimeMillis()) = checkLock.withLock {
        val row = dao.get(rowId) ?: return@withLock
        val sources = env.sourceCount()
        if (sources == 0) return@withLock
        val rows = dao.sameTitle(row.kind, row.tmdbId).filter { it.state == WatchState.WANTED }
        if (rows.isEmpty()) return@withLock
        val settings = env.settings()
        val cachedOn = mutableMapOf<String, ProviderId>()
        if (!isolated { checkTitle(rows, sources, settings, now, cachedOn) }) {
            rows.forEach { dao.setChecked(it.id, now, env.checkFailedMessage()) }
        }
        announce(settings, cachedOn)
    }

    /** False when [step] threw or said it failed. */
    private suspend fun isolated(step: suspend () -> Any): Boolean = try {
        step() != false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Watchlist", "Step failed", e)
        false
    }

    /** Searches for one title and records a find. False when no source answered. */
    private suspend fun checkTitle(
        rows: List<WatchlistEntity>,
        sources: Int,
        settings: WatchlistSettings,
        now: Long,
        cachedOn: MutableMap<String, ProviderId>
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
        if (outcome.results.isEmpty() && outcome.failures.size >= sources) return false
        var candidates = WatchlistMatch.candidates(wanted, outcome.results)
        val cache = if (candidates.isEmpty()) null else env.cached(env.target(), candidates.take(CACHE_CHECK_MAX).map { it.hash })
        if (cache != null) candidates = candidates.map { it.copy(cached = it.hash in cache.hashes) }
        val pick = WatchlistMatch.pick(wanted, candidates)
        if (pick == null) {
            rows.forEach { dao.setChecked(it.id, now, null) }
            return true
        }
        val cached = pick.cached == true
        if (cached) cache?.on?.let { cachedOn[pick.hash] = it }
        // Only rows still waiting: one may have been removed or added while searching.
        rows.forEach { dao.setFound(it.id, pick.title, pick.hash, pick.magnet, pick.size, cached, now) }
        return true
    }

    /**
     * Tells about every find not yet told (adding it first if that is turned on), and only then
     * marks it told: whatever interrupts this leaves the rows to be picked up by the next run.
     */
    private suspend fun announce(settings: WatchlistSettings, cachedOn: Map<String, ProviderId>) {
        val titles = dao.unannounced().groupBy { Triple(it.kind, it.tmdbId, it.foundHash) }.values
        if (titles.isEmpty()) return
        val target = env.target()
        val notices = mutableListOf<WatchlistNotice>()
        val told = mutableListOf<WatchlistEntity>()
        for (rows in titles) {
            isolated {
                if (settings.autoAdd && target != null) autoAdd(rows, target)
                // No add is running now: one still unconfirmed was cut off.
                rows.mapNotNull { dao.get(it.id) }
                    .filter { it.state == WatchState.FOUND && it.lastError == ADD_UNCONFIRMED }
                    .forEach { dao.setChecked(it.id, it.lastCheckedAt, env.addTimeoutMessage()) }
                val row = rows.firstNotNullOfOrNull { dao.get(it.id) } ?: return@isolated true
                val resolution = row.foundTitle?.let { WatchlistMatch.resolutionOf(releaseNamed(it)) }
                val notice = notice(row, resolution, row.foundSize, row.foundCached == true)
                notices += if (notice.hidden) notice else notice.copy(
                    cachedOn = cachedOn[row.foundHash]?.let(env::serviceName),
                    addedTo = addedName(row),
                    canAdd = target != null,
                    error = row.lastError.takeIf { row.state == WatchState.FOUND }
                )
                told += rows
            }
        }
        if (notices.isEmpty()) return
        env.notify(notices)
        told.forEach { row -> row.foundHash?.let { dao.setNotified(row.id, it) } }
    }

    private suspend fun autoAdd(rows: List<WatchlistEntity>, target: ProviderId) = addLock.withLock {
        // Read again under the lock: the user may have added or removed it meanwhile.
        val waiting = rows.mapNotNull { dao.get(it.id) }.filter { it.state == WatchState.FOUND }
        val first = waiting.firstOrNull() ?: return@withLock
        // One release is sent by itself only once, whichever title or profile found it.
        val same = first.foundHash?.let { dao.withHash(it) }.orEmpty()
        val addedTo = same.firstOrNull { it.state == WatchState.ADDED }?.let { it.addedTo ?: return@withLock }
        if (addedTo != null) {
            waiting.forEach { dao.setAdded(it.id, addedTo) }
            return@withLock
        }
        // An error means an earlier try failed or was cut off, perhaps after the service got it.
        // Never send it a second time by itself: the notice offers Add instead.
        val error = same.firstNotNullOfOrNull { it.lastError }
        if (error != null) {
            waiting.forEach { dao.setChecked(it.id, it.lastCheckedAt, error) }
            return@withLock
        }
        val magnet = first.foundMagnet ?: return@withLock
        waiting.forEach { dao.setChecked(it.id, it.lastCheckedAt, ADD_UNCONFIRMED) }
        when (val result = env.add(target, magnet)) {
            is DataResult.Success -> withContext(NonCancellable) { waiting.forEach { dao.setAdded(it.id, target.name) } }
            is DataResult.Error -> waiting.forEach { dao.setChecked(it.id, it.lastCheckedAt, result.message) }
        }
    }

    /** The notification's Add button: sends the found release to the service. */
    suspend fun add(rowId: Long): Added = addLock.withLock {
        val row = dao.get(rowId) ?: return@withLock Added.Gone
        val magnet = row.foundMagnet
        val resolution = row.foundTitle?.let { WatchlistMatch.resolutionOf(releaseNamed(it)) }
        val notice = notice(row, resolution, row.foundSize, row.foundCached == true)
        // A second tap: say so again rather than take the "Added" notification away.
        if (row.state == WatchState.ADDED) return@withLock Added.Done(notice.copy(addedTo = addedName(row)))
        if (row.state != WatchState.FOUND || magnet == null) return@withLock Added.Gone
        val target = env.target()
            ?: return@withLock failed(row, notice.copy(canAdd = false), env.noServiceMessage())
        when (val result = env.add(target, magnet)) {
            is DataResult.Success -> {
                // The service has it: record that even if time runs out right now.
                withContext(NonCancellable) {
                    dao.sameTitle(row.kind, row.tmdbId)
                        .filter { it.state == WatchState.FOUND && it.foundHash == row.foundHash }
                        .forEach { same ->
                            dao.setAdded(same.id, target.name)
                            // Added by hand: nothing left to tell.
                            same.foundHash?.let { dao.setNotified(same.id, it) }
                        }
                }
                Added.Done(notice.copy(addedTo = env.serviceName(target)))
            }
            is DataResult.Error -> failed(row, notice, result.message)
        }
    }

    /** [add], giving up (with a notice saying so) after [timeoutMs]: a broadcast may not run long. */
    suspend fun add(rowId: Long, timeoutMs: Long): Added =
        withTimeoutOrNull(timeoutMs) { add(rowId) } ?: run {
            val row = dao.get(rowId) ?: return Added.Gone
            val resolution = row.foundTitle?.let { WatchlistMatch.resolutionOf(releaseNamed(it)) }
            val notice = notice(row, resolution, row.foundSize, row.foundCached == true)
            if (row.state == WatchState.ADDED) Added.Done(notice.copy(addedTo = addedName(row)))
            else failed(row, notice, env.addTimeoutMessage())
        }

    private fun addedName(row: WatchlistEntity): String? =
        ProviderId.fromName(row.addedTo)?.let(env::serviceName)

    private suspend fun failed(row: WatchlistEntity, notice: WatchlistNotice, message: String): Added {
        dao.setChecked(row.id, row.lastCheckedAt, message)
        return Added.Failed(notice.copy(error = message))
    }

    private fun releaseNamed(title: String) =
        com.abhinavxt.debforge.domain.SearchResult("", title, "", 0, null, null, null, null, null)

    private suspend fun notice(row: WatchlistEntity, resolution: String?, size: Long?, cached: Boolean): WatchlistNotice {
        val locked = env.lockedProfiles()
        // A title an open profile wants too gives nothing away.
        if (locked.isNotEmpty() && dao.sameTitle(row.kind, row.tmdbId).all { it.profileId in locked }) {
            return WatchlistNotice(row.id, "", null, null, cached = false, canAdd = false, hidden = true)
        }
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

/** The active service if it takes magnets, else the first other signed-in one that does. */
internal fun pickTarget(active: ProviderId?, signedIn: Set<ProviderId>, takesMagnets: (ProviderId) -> Boolean): ProviderId? =
    (listOfNotNull(active) + signedIn.sorted()).firstOrNull { it in signedIn && takesMagnets(it) }

@Singleton
class AppWatchlistEnv @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sources: SearchSourceStore,
    private val searchRepository: SearchRepository,
    private val auth: AuthRepository,
    private val downloads: DownloadsRepository,
    private val prefs: SettingsStore,
    private val profiles: ProfileDao
) : WatchlistEnv {

    override suspend fun lockedProfiles(): Set<Long> = profiles.all().filter { it.locked }.map { it.id }.toSet()

    override suspend fun sourceCount(): Int = sources.all().size

    override suspend fun search(query: SearchRepository.Query) = searchRepository.search(query)

    override suspend fun target(): ProviderId? {
        val signedIn = auth.signedInProviders.first()
        return pickTarget(auth.activeProvider.first(), signedIn) { AddKind.MAGNET in downloads.addCapabilities(it) }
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

    override fun addTimeoutMessage(): String = context.getString(R.string.watchlist_bg_add_timeout)

    override fun notify(notices: List<WatchlistNotice>) = DownloadNotifications.notifyWatchlist(context, notices)
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class WatchlistEnvModule {
    @Binds
    abstract fun env(impl: AppWatchlistEnv): WatchlistEnv
}
