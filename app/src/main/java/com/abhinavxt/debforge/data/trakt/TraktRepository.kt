package com.abhinavxt.debforge.data.trakt

import com.abhinavxt.debforge.BuildConfig
import com.abhinavxt.debforge.data.provider.DeviceCode
import com.abhinavxt.debforge.domain.MediaKind
import com.abhinavxt.debforge.domain.ReleaseInfo
import com.abhinavxt.debforge.domain.TraktMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Trakt for DebForge: device sign-in with the user's own Trakt app, scrobbling
 * from DebForge's player, and the watched history mirrored into the Library.
 *
 * Every call is best effort: Trakt being down or the user being offline never
 * gets in the way of playing a file.
 */
@Singleton
class TraktRepository @Inject constructor(
    private val api: TraktApi,
    private val store: TraktStore
) {
    /** Trakt ids by [ReleaseInfo.groupKey]; a cached null means "searched, not found". */
    private val ids = ConcurrentHashMap<String, Optional>()
    private data class Optional(val id: Long?)

    /** One per profile, so a slow refresh for one never holds up another. */
    private val refreshLocks = ConcurrentHashMap<Long, Mutex>()
    private val syncLock = Mutex()
    /** Profiles deleted since the start: nothing is written under them again. Ids are not reused. */
    private val removed = ConcurrentHashMap.newKeySet<Long>()

    /** The active profile's; follow a switch. */
    val userFlow: Flow<String?> = store.userFlow
    val watchedFlow: Flow<Set<String>> = store.watchedFlow

    // --- sign-in ---------------------------------------------------------------

    /** [GONE]: the profile that asked was deleted. */
    enum class Poll { PENDING, APPROVED, EXPIRED, DENIED, FAILED, GONE }

    /** Saves the Client ID and asks Trakt for a code to show the user. */
    suspend fun startLogin(clientId: String): DeviceCode {
        store.setCredentials(clientId)
        val c = api.deviceCode(TraktDeviceCodeRequest(clientId.trim()))
        return DeviceCode(
            userCode = c.userCode,
            verificationUrl = c.verificationUrl,
            directUrl = null,
            intervalSeconds = (c.interval ?: 5).coerceIn(2, 30),
            expiresAtMillis = System.currentTimeMillis() + (c.expiresIn ?: 600) * 1000L,
            handle = c.deviceCode
        )
    }

    suspend fun poll(profileId: Long, code: DeviceCode): Poll {
        if (profileId in removed) return Poll.GONE
        val creds = store.credentials() ?: return Poll.FAILED
        val r = try {
            api.deviceToken(TraktDeviceTokenRequest(code.handle, creds.clientId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Poll.PENDING // a dropped connection: keep trying until the code expires
        }
        return when (r.code()) {
            200 -> {
                val token = r.body() ?: return Poll.FAILED
                if (!unlessRemoved(profileId) { store.setToken(profileId, token) }) {
                    // Finish revoking even if the sign-in screen is closed mid-call.
                    withContext(NonCancellable) { revoke(token.accessToken, creds.clientId) }
                    return Poll.GONE
                }
                val user = runCatching { api.userSettings(TraktProfile(profileId)).user }.getOrNull()
                if (!unlessRemoved(profileId) { store.setUser(profileId, user?.let { it.username ?: it.name }.orEmpty()) }) return Poll.GONE
                runCatching { syncWatched(profileId, force = true) }
                Poll.APPROVED
            }
            400, 429 -> Poll.PENDING
            410 -> Poll.EXPIRED
            418 -> Poll.DENIED
            else -> Poll.FAILED // 401/404 (wrong id), 409 (code already used)
        }
    }

    suspend fun signOut(profileId: Long) {
        revoke(profileId)
        forgetSignIn(profileId)
    }

    /** Tells Trakt to drop the token, if it can be reached in time. */
    suspend fun revoke(profileId: Long) {
        signIn(profileId)?.let { revoke(it) }
    }

    /** What [revoke] needs, to be read before the sign-in is forgotten. */
    suspend fun signIn(profileId: Long): TraktStore.Session? = store.session(profileId)

    suspend fun revoke(signIn: TraktStore.Session) = revoke(signIn.accessToken, signIn.credentials.clientId)

    private suspend fun revoke(accessToken: String, clientId: String) {
        withTimeoutOrNull(REVOKE_TIMEOUT_MS) {
            try {
                api.revoke(TraktRevokeRequest(accessToken, clientId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offline: the token is forgotten here all the same.
            }
        }
    }

    /** Signs out on this device only. */
    suspend fun forgetSignIn(profileId: Long) {
        store.signOut(profileId)
        ids.clear()
    }

    /**
     * Runs [remove], which signs out and deletes a profile (true if it did), with no sync or token refresh
     * of it under way: either could write its tokens or watched list back afterwards.
     */
    suspend fun signOutForRemoval(profileId: Long, remove: suspend () -> Boolean): Boolean = syncLock.withLock {
        refreshLock(profileId).withLock { remove().also { if (it) removed += profileId } }
    }

    /** Runs [write] for a profile that is still there; false, and nothing written, once it was deleted. */
    private suspend fun unlessRemoved(profileId: Long, write: suspend () -> Unit): Boolean =
        refreshLock(profileId).withLock {
            if (profileId in removed) return@withLock false
            write()
            true
        }

    private fun refreshLock(profileId: Long) = refreshLocks.getOrPut(profileId) { Mutex() }

    /** Signed in, with a token that's good for a while (refreshed first if it's about to run out). */
    private suspend fun session(profileId: Long): TraktStore.Session? {
        val s = store.session(profileId) ?: return null
        if (s.expiresAt - System.currentTimeMillis() > REFRESH_BEFORE_MS) return s
        return refreshLock(profileId).withLock {
            val current = store.session(profileId) ?: return@withLock null
            if (current.expiresAt - System.currentTimeMillis() > REFRESH_BEFORE_MS) return@withLock current
            val refresh = current.refreshToken ?: return@withLock current
            val r = try {
                api.refresh(TraktRefreshRequest(refresh, current.credentials.clientId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@withLock current // offline: try the old token, refresh next time
            }
            val token = r.body()
            when {
                r.isSuccessful && token != null -> {
                    store.setToken(profileId, token)
                    store.session(profileId)
                }
                // Refresh token revoked (signed out on trakt.tv, app deleted): sign out here too.
                r.code() == 400 || r.code() == 401 -> {
                    store.signOut(profileId)
                    null
                }
                else -> current
            }
        }
    }

    // --- scrobbling ----------------------------------------------------------

    enum class Action(val path: String) { START("start"), PAUSE("pause"), STOP("stop") }

    /**
     * Tells Trakt what's playing. [info] must be an episode with season and
     * number, or a movie; anything else is ignored. Returns true if Trakt took it.
     */
    suspend fun scrobble(profileId: Long, action: Action, info: ReleaseInfo, positionMs: Long, durationMs: Long): Boolean {
        if (!store.scrobbleEnabled(profileId)) return false
        session(profileId) ?: return false
        val progress = TraktMatch.progress(positionMs, durationMs) ?: return false
        val body = when (info.kind) {
            MediaKind.SHOW -> {
                val season = info.season ?: return false
                val number = info.episode ?: return false
                val show = traktId(profileId, info) ?: return false
                TraktScrobble(
                    show = TraktMediaRef(TraktIds(trakt = show)),
                    episode = TraktEpisodeRef(season, number),
                    progress = progress,
                    appVersion = BuildConfig.VERSION_NAME
                )
            }
            MediaKind.MOVIE -> {
                val movie = traktId(profileId, info) ?: return false
                TraktScrobble(movie = TraktMediaRef(TraktIds(trakt = movie)), progress = progress, appVersion = BuildConfig.VERSION_NAME)
            }
            MediaKind.OTHER -> return false
        }
        val ok = try {
            // 409: the same item was scrobbled moments ago (e.g. stop sent twice); fine.
            api.scrobble(action.path, body, TraktProfile(profileId)).let { it.isSuccessful || it.code() == 409 }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (ok && action == Action.STOP && progress >= WATCHED_AT_PERCENT) {
            TraktMatch.keyOf(info)?.let { store.addWatched(profileId, it) }
        }
        return ok
    }

    /** Trakt's id for the show or movie, found by title (and year), cached for the session. */
    private suspend fun traktId(profileId: Long, info: ReleaseInfo): Long? {
        ids[info.groupKey]?.let { return it.id }
        val type = if (info.kind == MediaKind.SHOW) "show" else "movie"
        val hits = try {
            val profile = TraktProfile(profileId)
            api.search(type, info.title, info.year, profile = profile).ifEmpty {
                if (info.year != null) api.search(type, info.title, profile = profile) else emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return null // not cached: try again next time
        }
        val id = hits.firstNotNullOfOrNull { (if (info.kind == MediaKind.SHOW) it.show else it.movie)?.ids?.trakt }
        ids[info.groupKey] = Optional(id)
        return id
    }

    // --- watched history -----------------------------------------------------

    /**
     * Adds [infos] (episodes and movies) to the Trakt history, or removes
     * them, and updates the Library's copy right away. Returns false if not
     * signed in or Trakt couldn't be reached; titles Trakt doesn't know are
     * skipped.
     */
    suspend fun markWatched(profileId: Long, infos: List<ReleaseInfo>, watched: Boolean): Boolean {
        session(profileId) ?: return false
        val episodes = infos.filter { it.kind == MediaKind.SHOW && it.season != null && it.episode != null }
        val movies = infos.filter { it.kind == MediaKind.MOVIE }
        val shows = episodes.groupBy { it.groupKey }.mapNotNull { (_, eps) ->
            val id = traktId(profileId, eps.first()) ?: return@mapNotNull null
            TraktHistoryShow(
                TraktIds(trakt = id),
                eps.groupBy { it.season!! }.map { (s, list) ->
                    TraktHistorySeason(s, list.map { TraktWatchedEpisode(it.episode!!) }.distinct())
                }
            )
        }
        val movieRefs = movies.distinctBy { it.groupKey }.mapNotNull { m -> traktId(profileId, m)?.let { TraktMediaRef(TraktIds(trakt = it)) } }
        if (shows.isEmpty() && movieRefs.isEmpty()) return false
        val body = TraktHistory(shows, movieRefs)
        val ok = try {
            val profile = TraktProfile(profileId)
            (if (watched) api.addHistory(body, profile) else api.removeHistory(body, profile)).isSuccessful
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (ok) {
            val keys = infos.mapNotNull { TraktMatch.keyOf(it) }
            if (watched) keys.forEach { store.addWatched(profileId, it) } else store.removeWatched(profileId, keys)
        }
        return ok
    }

    /**
     * Mirrors Trakt's watched history into the Library. Cheap when nothing
     * changed: one request to compare Trakt's last-activity time. Runs at
     * most every [SYNC_EVERY_MS] unless [force]d.
     */
    suspend fun syncWatched(profileId: Long, force: Boolean = false) = syncLock.withLock {
        if (!store.syncWatchedEnabled(profileId)) return@withLock
        session(profileId) ?: return@withLock
        val now = System.currentTimeMillis()
        if (!force && now - store.lastSync(profileId) < SYNC_EVERY_MS) return@withLock
        try {
            val profile = TraktProfile(profileId)
            val activity = api.lastActivities(profile).all
            if (!force && activity != null && activity == store.lastActivity(profileId)) {
                store.touchSync(profileId, now)
                return@withLock
            }
            val keys = HashSet<String>()
            api.watchedShows(profile).forEach { w ->
                val title = w.show?.title ?: return@forEach
                w.seasons.orEmpty().forEach { s ->
                    s.episodes.orEmpty().forEach { e -> keys += TraktMatch.episodeKey(title, s.number, e.number) }
                }
            }
            api.watchedMovies(profile).forEach { w ->
                val m = w.movie ?: return@forEach
                keys += TraktMatch.movieKeys(m.title ?: return@forEach, m.year)
            }
            store.setWatched(profileId, keys, activity, now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline or Trakt busy: keep the last copy, try again next time.
        }
    }

    suspend fun isSignedIn(profileId: Long): Boolean = store.userFlow(profileId).first() != null

    companion object {
        private const val REFRESH_BEFORE_MS = 60L * 60 * 1000
        private const val REVOKE_TIMEOUT_MS = 10_000L
        private const val SYNC_EVERY_MS = 15L * 60 * 1000
        /** Trakt counts a stop at 80 % or more as a watch. */
        const val WATCHED_AT_PERCENT = 80.0
    }
}

/**
 * Adds Trakt's required headers (API version, the app's Client ID) and the token of the profile the
 * request is tagged with ([TraktProfile]). Untagged requests get no token, so one account can never
 * be used for another by mistake. Requests that already carry Authorization are left alone.
 */
class TraktAuthInterceptor(private val store: TraktStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val profile = request.tag(TraktProfile::class.java)
            ?.takeIf { request.header("Authorization") == null && !request.url.encodedPath.startsWith("/oauth/") }
        val (creds, session) = runBlocking { store.credentials() to profile?.let { store.session(it.id) } }
        val b = request.newBuilder()
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("User-Agent", "DebForge/${BuildConfig.VERSION_NAME}")
        creds?.let { b.header("trakt-api-key", it.clientId) }
        session?.let { b.header("Authorization", "Bearer ${it.accessToken}") }
        return chain.proceed(b.build())
    }
}
