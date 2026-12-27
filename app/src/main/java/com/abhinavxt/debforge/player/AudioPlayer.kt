package com.abhinavxt.debforge.player

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.abhinavxt.debforge.MainActivity
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.DirectLinkParser
import com.abhinavxt.debforge.data.local.DownloadDao
import com.abhinavxt.debforge.data.history.PlayHistory
import com.abhinavxt.debforge.data.playback.AudioQueueStore
import com.abhinavxt.debforge.data.playback.AudioResume
import com.abhinavxt.debforge.data.playback.QueueSnapshot
import com.abhinavxt.debforge.data.playback.YouTubeMeta
import com.abhinavxt.debforge.domain.YouTubeSearchResult
import com.abhinavxt.debforge.data.playback.SavedPosition
import com.abhinavxt.debforge.data.playback.SavedTrack
import com.abhinavxt.debforge.data.playback.Snapshot
import com.abhinavxt.debforge.data.playback.restorePlan
import com.abhinavxt.debforge.data.playback.validShuffleOrder
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import com.abhinavxt.debforge.data.sponsor.SponsorSegmentRepository
import com.abhinavxt.debforge.domain.DownloadState
import com.abhinavxt.debforge.domain.SponsorSegment
import com.abhinavxt.debforge.domain.SponsorSkip
import com.abhinavxt.debforge.download.artworkContentUri
import com.abhinavxt.debforge.download.LocalFiles
import com.abhinavxt.debforge.data.youtube.YouTubeException
import com.abhinavxt.debforge.data.youtube.YouTubeResolver
import com.abhinavxt.debforge.data.youtube.decodeEntities
import com.abhinavxt.debforge.domain.YouTubeFormats
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.domain.YouTubeStream
import com.abhinavxt.debforge.domain.YouTubeVideo
import com.abhinavxt.debforge.player.youtube.YouTubeMediaSourceFactory
import com.abhinavxt.debforge.ui.history.audioHistoryEntry
import com.abhinavxt.debforge.player.youtube.YouTubeStreamTag
import com.abhinavxt.debforge.player.youtube.YouTubeStreaming
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import com.abhinavxt.debforge.data.local.DownloadEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One playable audio file; plain data so callers need no database types. */
data class AudioTrack(
    val id: String,
    val uri: Uri,
    val title: String,
    val artist: String?,
    val artworkFile: File?,
    /** Remote artwork (a YouTube thumbnail); [artworkFile] wins when both are set. */
    val artworkUrl: String? = null,
    /** Set for a streamed YouTube track: [uri] is then the audio stream URL, which expires. */
    val youtube: YouTubeAudio? = null,
    /** The artist's channel page, for a streamed YouTube track; not stored anywhere, so a downloaded file has none. */
    val artistUrl: String? = null,
    /** A downloaded video file: the same item can be watched (see [canWatch]). Set by [audioTrackFor], so a restore keeps it. */
    val isVideoFile: Boolean = false,
    /** Album tag (lower-cased, with the album artist) and track number of a download, for [fadeEligible]. */
    val albumKey: String? = null,
    val trackNo: Int? = null,
    /** Last-modified time of [artworkFile]: a replaced cover changes it, so image keys and caches refresh. */
    val artworkVersion: Long = 0,
    /** The YouTube video a downloaded file came from: autoplay continues from it like from a stream. */
    val sourceVideoId: String? = null
) {
    /** The YouTube video this item is, streamed or downloaded. */
    val videoId: String? get() = youtube?.videoId ?: sourceVideoId

    /** The video of this item can be opened: a downloaded video file or a streamed YouTube video; never a podcast or audio file. */
    val canWatch: Boolean get() = isVideoFile || youtube != null

    /** A podcast episode streamed from its feed's url: a network [uri] with no YouTube stream behind it. */
    val isRemoteStream: Boolean get() = youtube == null && (uri.scheme == "http" || uri.scheme == "https")

    /**
     * Where the resume spot is kept. A streamed episode shares the key of its downloaded file (the download id of
     * its url), so streaming it and later downloading it, or the other way round, keeps the place.
     */
    val resumeId: String get() = if (isRemoteStream) DirectLinkParser.itemId(uri.toString()) else id
}

/** Whether a failed track should stay queued and paused: a stream (YouTube or podcast) that failed with no connection. */
internal fun keepsOfflineOnError(isStream: Boolean, online: Boolean): Boolean = isStream && !online

/** What [AudioPlayer.enqueue] did with a track. */
enum class EnqueueOutcome { STARTED, ADDED, ALREADY_QUEUED }

/** Which YouTube audio stream a track plays, enough to re-resolve it when the link expires. */
data class YouTubeAudio(val videoId: String, val audioItag: Int)

/** A track that streams [audio] of [video]; its id is the resume key `ytaudio:<id>`, so it never collides with a download id. */
fun youtubeAudioTrack(video: YouTubeVideo, audio: YouTubeStream) = AudioTrack(
    id = YouTubeStreaming.streamPositionKey(video.id, audioOnly = true),
    uri = Uri.parse(audio.url),
    title = video.title,
    artist = video.uploader.ifBlank { null },
    artworkFile = null,
    artworkUrl = video.thumbnailUrl,
    youtube = YouTubeAudio(video.id, audio.itag),
    artistUrl = video.uploaderUrl
)

/** The fresh stream for [itag] (or the nearest audio choice when it is gone) after re-resolving [video]; null if it has no audio. */
fun freshAudioStream(video: YouTubeVideo, itag: Int, sdkInt: Int): YouTubeStream? {
    val choices = YouTubeFormats.choices(video.streams, sdkInt, video.durationSec)
    val pick = YouTubeStreaming.reselect(YouTubeLinks.Ref(video.id, null, itag), 0, choices) ?: return null
    return video.streams.firstOrNull { it.itag == pick.audioItag }
}

/** A stream error is worth one re-resolve unless one already ran in the last [YT_RECOVER_GAP_MS] (a link that fails at once stays failed). */
const val YT_RECOVER_GAP_MS = 60_000L
fun mayRecoverLink(lastAttemptAtMs: Long?, nowMs: Long): Boolean = lastAttemptAtMs == null || nowMs - lastAttemptAtMs >= YT_RECOVER_GAP_MS

/**
 * How long to wait before re-resolving after a stream error, null for none. A link that was just looked up and still
 * fails (a freshly restored queue after a cold start) gets one more try after a pause; after that, or when the last
 * try is recent, the track stays failed. [attempts] counts the tries in the current burst, [lastAttemptAtMs] the latest.
 */
const val YT_RECOVER_RETRY_DELAY_MS = 2_000L
fun recoverDelayMs(attempts: Int, lastAttemptAtMs: Long?, nowMs: Long): Long? = when {
    lastAttemptAtMs == null || nowMs - lastAttemptAtMs >= YT_RECOVER_GAP_MS -> 0L
    attempts < 2 -> YT_RECOVER_RETRY_DELAY_MS
    else -> null
}

/**
 * Why a streamed track's link could not be looked up again: [OFFLINE] (no validated network, or the lookup failed on
 * the connection) keeps the track for when the connection is back; [BROKEN] (the video is gone, private, or has no
 * audio) drops it.
 */
enum class LinkFailure { OFFLINE, BROKEN }
fun linkFailure(error: Throwable?, online: Boolean): LinkFailure = when {
    !online -> LinkFailure.OFFLINE
    generateSequence(error) { it.cause }.any { it is YouTubeException.Network || it is java.io.IOException } -> LinkFailure.OFFLINE
    else -> LinkFailure.BROKEN
}

enum class AudioRepeat { OFF, ALL, ONE }

/** What a home-screen widget button asks of the player. */
enum class WidgetAction { TOGGLE, NEXT, PREVIOUS }

data class AudioState(
    val queue: List<AudioTrack> = emptyList(),
    val index: Int = 0,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: AudioRepeat = AudioRepeat.OFF,
    /** Queue indices in playing order from the current one (shuffle-aware); natural order by default. */
    val order: List<Int> = queue.indices.toList(),
    /** From the player, so shuffle and repeat count: Next does nothing on the last item with repeat off. */
    val hasNext: Boolean = true,
    val hasPrevious: Boolean = true,
    val speed: Float = 1f,
    /** Sleep timer: time left when counting down, [sleepAtEnd] when pausing after this track; both unset = off. */
    val sleepLeftMs: Long? = null,
    val sleepAtEnd: Boolean = false,
    /** Ids of queue items that autoplay appended (labelled "Autoplay"); kept in memory only. */
    val autoplayIds: Set<String> = emptySet(),
    /** The "autoplay related videos" setting, mirrored in the queue sheet. */
    val autoplayOn: Boolean = true,
    /** The uploader's chapters of the current YouTube track (streamed or downloaded); empty when none or not yet looked up. */
    val chapters: List<com.abhinavxt.debforge.domain.MkvChapters.Chapter> = emptyList()
) {
    val track: AudioTrack? get() = queue.getOrNull(index)
}

/** Off -> all -> one -> off. */
fun AudioRepeat.next(): AudioRepeat = AudioRepeat.entries[(ordinal + 1) % AudioRepeat.entries.size]

fun AudioRepeat.toPlayerMode(): Int = when (this) {
    AudioRepeat.OFF -> Player.REPEAT_MODE_OFF
    AudioRepeat.ALL -> Player.REPEAT_MODE_ALL
    AudioRepeat.ONE -> Player.REPEAT_MODE_ONE
}

fun repeatFromPlayerMode(mode: Int): AudioRepeat = when (mode) {
    Player.REPEAT_MODE_ALL -> AudioRepeat.ALL
    Player.REPEAT_MODE_ONE -> AudioRepeat.ONE
    else -> AudioRepeat.OFF
}

/** The play control shows intent: buffering still counts as playing, a finished or failed queue does not. */
fun wantsToPlay(playWhenReady: Boolean, playbackState: Int): Boolean =
    playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED

/** A play starts when playback begins on an item other than the last one counted, or when repeat-one loops it. */
internal fun startsNewPlay(lastStartId: String?, currentId: String?, repeat: Boolean): Boolean =
    currentId != null && (repeat || currentId != lastStartId)

/** Indices from [current] following [nextOf] (-1 / C.INDEX_UNSET ends it); stops on a cycle. */
fun playOrder(count: Int, current: Int, nextOf: (Int) -> Int): List<Int> {
    val out = ArrayList<Int>()
    var i = current
    while (i in 0 until count && out.size < count) { out += i; i = nextOf(i) }
    return out
}

/** What plays after [current] in [order]: the rest, plus the earlier entries again when repeating all. */
fun upNextOrder(order: List<Int>, current: Int, repeat: AudioRepeat): List<Int> {
    val pos = order.indexOf(current)
    if (pos < 0) return emptyList()
    return order.drop(pos + 1) + if (repeat == AudioRepeat.ALL) order.take(pos) else emptyList()
}

/** [queue] without the entries whose [id] is in [ids]. */
fun <T> queueWithout(queue: List<T>, ids: Set<String>, id: (T) -> String): List<T> = queue.filter { id(it) !in ids }

/** Where to put a removed entry back: its old index, kept inside the queue as it is now. */
fun restoreIndex(removedIndex: Int, size: Int): Int = removedIndex.coerceIn(0, size.coerceAtLeast(0))

/** Index of the chapter playing at [positionMs] (the last one that has started); -1 before the first or with none. */
fun chapterIndexAt(chapters: List<com.abhinavxt.debforge.domain.MkvChapters.Chapter>, positionMs: Long): Int =
    chapters.indexOfLast { it.startMs <= positionMs }

/** [queue] with the entry at [from] moved to [to]; unchanged when either is out of range. */
fun <T> queueMoved(queue: List<T>, from: Int, to: Int): List<T> =
    if (from !in queue.indices || to !in queue.indices) queue else queue.toMutableList().also { it.add(to, it.removeAt(from)) }

val AUDIO_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
val SLEEP_MINUTES = listOf(15, 30, 45, 60)
const val SLEEP_END_OF_TRACK = -1

/**
 * The queue owner when a locked profile that was not passed is the active one (a car playing a shared list):
 * it starts from the beginning, and nothing of it goes into that profile's resume spots, history or progress.
 */
private const val GUEST = -1L

const val AUDIO_REMEMBER_OVER_MS = 20 * 60_000L
const val AUDIO_RESUME_EDGE_MS = 30_000L

/** Only long tracks with a known length are worth remembering. */
fun shouldRemember(durationMs: Long): Boolean = durationMs > AUDIO_REMEMBER_OVER_MS

/** Where to start a track saved at [savedMs]; 0 = from the start (not remembered, a peek, or finished). */
fun resumePositionMs(savedMs: Long, durationMs: Long): Long = when {
    !shouldRemember(durationMs) -> 0L
    savedMs < AUDIO_RESUME_EDGE_MS || durationMs - savedMs <= AUDIO_RESUME_EDGE_MS || savedMs * 100 >= durationMs * 97 -> 0L
    else -> savedMs
}

/**
 * Where "Continue listening" starts a track: where the player remembers it (long tracks), else where the play
 * history left it, unless that is the very start or the very end.
 */
fun audioResumeStart(rememberedMs: Long, historyMs: Long, durationMs: Long): Long = when {
    rememberedMs > 0 -> rememberedMs
    historyMs < AUDIO_RESUME_EDGE_MS || durationMs - historyMs <= AUDIO_RESUME_EDGE_MS -> 0L
    else -> historyMs
}

/** What a track's position means for its saved spot: keep what is saved (a peek), update it, or drop it (finished). */
enum class ResumeAction { KEEP, SAVE, FORGET }

/** A peek must not erase an earlier spot (the new track reports ~0 while its saved spot is still being looked up). */
fun resumeActionFor(positionMs: Long, durationMs: Long): ResumeAction = when {
    !shouldRemember(durationMs) -> ResumeAction.KEEP
    resumePositionMs(positionMs, durationMs) > 0 -> ResumeAction.SAVE
    positionMs < AUDIO_RESUME_EDGE_MS -> ResumeAction.KEEP
    else -> ResumeAction.FORGET
}

/** Position after skipping [deltaMs]: never below 0, and never past [durationMs] when it is known. */
fun skipTarget(positionMs: Long, deltaMs: Long, durationMs: Long): Long {
    val t = (positionMs + deltaMs).coerceAtLeast(0)
    return if (durationMs == androidx.media3.common.C.TIME_UNSET || durationMs < 0) t else t.coerceAtMost(durationMs)
}

/** A deliberate seek (or restart) to the start of a long track drops its saved spot; a save at ~0 after a track change is not one. */
fun seekForgetsSpot(targetMs: Long): Boolean = targetMs < AUDIO_RESUME_EDGE_MS

/** "End of track" belongs to the item it was set on: it only holds while that item is still the current one. */
fun sleepEndStillApplies(setForId: String?, currentId: String?): Boolean = setForId != null && setForId == currentId

/** "1x", "1.25x". */
fun speedLabel(speed: Float): String = (if (speed == speed.toInt().toFloat()) speed.toInt().toString() else speed.toString()) + "x"

/** Whole minutes to show for a running timer: rounds up, so never "0" while it is still active. */
fun sleepMinutesLeft(remainingMs: Long): Int = maxOf(1L, (remainingMs + 59_999) / 60_000).toInt()

/** "3:05" or "1:02:03"; negative and unknown (time unset) durations show as 0:00. */
fun formatClock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000)
    val h = s / 3600
    val m = s % 3600 / 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s % 60) else "%d:%02d".format(m, s % 60)
}

/**
 * Background audio for downloaded music: one ExoPlayer that outlives the UI,
 * shown by [BackgroundPlaybackService] as a media notification. Video uses
 * its own player; [parkForVideo] pauses the queue and keeps it for when the video closes.
 */
@OptIn(UnstableApi::class, FlowPreview::class)
@Singleton
class AudioPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val resume: AudioResume,
    private val youtubeResolver: YouTubeResolver,
    private val queueStore: AudioQueueStore,
    private val downloads: DownloadDao,
    private val history: PlayHistory,
    private val activeProfile: com.abhinavxt.debforge.data.profile.ActiveProfile,
    private val sponsorSegments: SponsorSegmentRepository,
    private val settings: com.abhinavxt.debforge.data.prefs.SettingsStore,
    private val podcastPlayed: com.abhinavxt.debforge.data.podcast.PodcastPlayed,
    private val showResolver: com.abhinavxt.debforge.data.podcast.ShowResolver,
    private val profileAccess: com.abhinavxt.debforge.data.profile.ProfileAccess
) {

    /**
     * Whose queue this is, fixed when the queue starts or is restored: resume spots and history go there even if the
     * active profile changes while it plays.
     */
    private var owner = activeProfile.current
    /** Resume spot writes still on their way, for [stopForProfileSwitch] to wait for. */
    private val resumeWrites: MutableSet<Job> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Runs [write] on [profile]'s resume spots; a [GUEST] has none. */
    private fun writeResume(profile: Long, write: suspend () -> Unit) {
        if (profile == GUEST) return
        val job = scope.launch { write() }
        resumeWrites += job
        job.invokeOnCompletion { resumeWrites -= job }
    }

    private val _state = MutableStateFlow(AudioState())
    val state: StateFlow<AudioState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playing = MutableStateFlow(false)
    private val queueChanged = MutableStateFlow(0)
    private val restoreLock = Mutex()
    /** Restored from disk and not yet prepared: nothing plays, no service runs, until the user acts ([activate]). */
    private var restoredPending = false
    /** The item whose play was last started, and the one waiting for its first history write (5 s in) to count. */
    private var lastStartId: String? = null
    private var pendingCountId: String? = null

    private fun noteStart(id: String?, repeat: Boolean = false) {
        if (startsNewPlay(lastStartId, id, repeat)) { lastStartId = id; pendingCountId = id }
    }
    private var activating = false
    private var activateJob: Job? = null
    /** The restored current track's length, shown while the unprepared player cannot report it. */
    private var restoredDurationId: String? = null
    private var restoredDurationMs = 0L
    private var player: ExoPlayer? = null

    /** SponsorBlock segments of the current YouTube track, loaded off the main thread; [sponsorId] is the track they belong to. */
    private var sponsorId: String? = null
    private var sponsorList: List<SponsorSegment> = emptyList()
    private val sponsorDone = HashSet<Long>()
    private var sponsorJob: Job? = null
    /** Uptime of a failed load of [sponsorId]'s segments (null = none or loaded); one retry is allowed later in the same item. */
    private var sponsorFailedAt: Long? = null
    private var sponsorRetried = false

    /** "Even out volume": compression on the player's audio session, re-attached when the session changes. */
    private var evenOut = false
    private var evenOutEffect: NightMode? = null
    /** "Voice boost": speech-range lift in the same effect as [evenOut]; it sits next to the equalizer's effect, so both apply. */
    private var voiceBoost = false

    /** Per-show playback settings by feed url, and the one of the current item (null prefs: not a followed show's episode). */
    private var showPrefs: Map<String, com.abhinavxt.debforge.data.podcast.ShowPrefs> = emptyMap()
    private class ShowNow(val itemId: String, val prefs: com.abhinavxt.debforge.data.podcast.ShowPrefs?)
    private var currentShow: ShowNow? = null
    private var showGen = 0
    private var outroFiredId: String? = null
    /** Position at the previous outro tick of the current item (-1 = none yet). */
    private var outroLastPos = -1L
    /** The user's own speed: what they last set outside a show's own speed, restored when a non-show item starts. */
    private var baseSpeed = 1f

    /** Equalizer + bass boost: same attach/re-attach on the audio session. */
    private var eqSettings = EqSettings()
    private var eqFx: EqualizerFx? = null

    /** "Skip silence": ExoPlayer's own audio processor, so it is independent of the effect above and keeps gapless playback. */
    private var skipSilence = false

    /** "Fade between tracks": one player, so the volume dips at the end of a track and rises at the start of the next. */
    private var fadeMs = 0L
    private var fadeInPending = false
    /** The last tick found the current track's end fading out; an auto transition then fades the next one in. */
    private var fadeOutArmed = false

    private fun resetFade() {
        fadeInPending = false; fadeOutArmed = false
        player?.volume = 1f
    }

    private fun fadeTick() {
        val p = player ?: return
        if (restoredPending || p.playbackState != Player.STATE_READY) return
        val cur = tracks.getOrNull(p.currentMediaItemIndex) ?: return
        val dur = p.duration
        val next = p.nextMediaItemIndex.takeIf { it != C.INDEX_UNSET }?.let { tracks.getOrNull(it) }
        val sleepEnd = sleepAtEnd && sleepItemId == cur.id
        fadeOutArmed = fadeEligible(cur.fadeInfo(), next?.fadeInfo(), if (dur == C.TIME_UNSET) 0 else dur, p.repeatMode == Player.REPEAT_MODE_ONE, sleepEnd)
        val speed = p.playbackParameters.speed
        val pos = p.currentPosition // read live: skip silence moves it faster than the clock
        if (fadeInPending && pos / speed >= fadeMs) fadeInPending = false
        p.volume = fadeVolume(pos, dur, speed, fadeMs, fadeInPending, fadeOutArmed)
    }

    private fun applyEvenOut() {
        evenOutEffect?.release()
        evenOutEffect = null
        val id = player?.audioSessionId ?: return
        if ((evenOut || voiceBoost) && id != C.AUDIO_SESSION_ID_UNSET) evenOutEffect = NightMode.attach(id, evenOut, voiceBoost)
    }

    /** A new current item: a followed show's episode gets its show's speed and intro skip, anything else the user's speed. */
    private fun onItemStart(mediaId: String?, repeat: Boolean = false) {
        outroFiredId = null
        outroLastPos = -1L
        currentShow = null
        val track = tracks.firstOrNull { it.id == mediaId }
        val gen = ++showGen
        if (mediaId == null || track == null || track.youtube != null || !track.resumeId.startsWith("direct:")) {
            currentShow = null
            player?.let { if (it.playbackParameters.speed != baseSpeed) it.setPlaybackSpeed(baseSpeed) }
            return
        }
        scope.launch {
            val feed = showResolver.feedUrlOf(track.resumeId)
            val p = player ?: return@launch
            if (gen != showGen || p.currentMediaItem?.mediaId != mediaId) return@launch
            val prefs = feed?.let { showPrefs[it] }
            currentShow = ShowNow(mediaId, prefs)
            val speed = speedAtItemStart(prefs, baseSpeed)
            if (p.playbackParameters.speed != speed) p.setPlaybackSpeed(speed)
            queueChanged.value++
            if (repeat || prefs == null || prefs.introSec <= 0) return@launch // a repeat-one loop skips the intro only the first time
            // The length decides whether intro and outro fit, so wait for it (a stream knows it only once prepared).
            var waited = 0
            while (p.duration == C.TIME_UNSET && waited < 15_000) {
                delay(200); waited += 200
                if (gen != showGen || player !== p) return@launch
            }
            if (resumeFor(track.resumeId, owner) > 0) return@launch // resuming: applyResume decides the position
            val at = introSeekMs(prefs, p.currentPosition, p.duration.takeIf { it != C.TIME_UNSET } ?: 0L) ?: return@launch
            p.seekTo(at)
        }
    }

    /** Ends the current show episode when it reaches its outro: as if it had finished, so the next item follows. */
    private fun outroTick() {
        val p = player ?: return
        val show = currentShow?.takeIf { it.prefs != null && it.prefs.outroSec > 0 } ?: return
        val index = p.currentMediaItemIndex
        if (restoredPending || p.playbackState != Player.STATE_READY || outroFiredId == show.itemId) return
        if (p.currentMediaItem?.mediaId != show.itemId) return
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: return
        val pos = p.currentPosition
        val last = outroLastPos
        outroLastPos = pos
        if (!outroCrossed(show.prefs, last, pos, dur)) return
        outroFiredId = show.itemId
        // A following item takes the normal auto-advance path (which records it as finished); the last one ends here.
        if (!p.hasNextMediaItem()) recordHistory(p, index, dur, ended = true)
        p.seekTo(index, dur)
    }

    /** Attaches on the real session whenever there is one (disabled when off), so the dialog can read the device's bands. */
    private fun attachEq() {
        eqFx?.release()
        eqFx = null
        val id = player?.audioSessionId ?: return
        if (id == C.AUDIO_SESSION_ID_UNSET) return
        eqFx = EqualizerFx.attach(id)
        EqState.failed.value = eqFx == null
        eqFx?.let { EqState.info.value = it.info; it.apply(eqSettings.resolved(it.info)) }
    }

    /** Settings changes only update the existing effect; it is recreated just for a new session. */
    private fun applyEq(s: EqSettings) {
        eqSettings = s
        val fx = eqFx ?: return attachEq()
        fx.apply(s.resolved(fx.info))
    }

    private val listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) { applyEvenOut(); attachEq() }

        override fun onEvents(player: Player, events: Player.Events) {
            publish()
            playing.value = player.isPlaying // position only moves while playing
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // "End of track" has paused at the end of the item: the timer is spent.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepAtEnd) cancelSleep()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // Ran off the end of the queue: nothing is left for the timer to wait for.
            if (playbackState == Player.STATE_ENDED && sleepAtEnd) cancelSleep()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) { youtubeBreaker.reset(); noteStart(player?.currentMediaItem?.mediaId) } else { saveCurrent(); savePositionNow() }
        }

        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            val p = player ?: return
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_REMOVE) resetFade()
            val id = tracks.getOrNull(old.mediaItemIndex)?.resumeId ?: return
            when {
                reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> {
                    val profile = owner
                    writeResume(profile) { resume.forget(profile, id) } // finished
                    recordHistory(p, old.mediaItemIndex, old.positionMs, ended = true)
                }
                reason == Player.DISCONTINUITY_REASON_SEEK && old.mediaItemIndex != new.mediaItemIndex -> {
                    save(p, old.mediaItemIndex, old.positionMs)
                    recordHistory(p, old.mediaItemIndex, old.positionMs)
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Swapping the current item for its resolved copy fires a transient transition: not a change of track.
            val sameItem = reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && mediaItem?.mediaId == lastTransitionId
            lastTransitionId = mediaItem?.mediaId
            if (replacing || sameItem) return
            onItemStart(mediaItem?.mediaId, reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            // Already playing through a change (auto-advance, repeat-one, a skip); a paused skip counts when play starts.
            if (player?.isPlaying == true) noteStart(mediaItem?.mediaId, reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            else lastStartId = null // moved to another item while paused: playing it later is a new play
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && fadeOutArmed && fadeMs > 0) {
                fadeInPending = true; fadeOutArmed = false; fadeTick()
            } else resetFade()
            savePositionNow()
            sponsorDone.clear() // a new item or a repeat-one restart skips afresh
            // Repeat-one keeps the same item, so the timer still applies; any other change of item drops it.
            if (sleepAtEnd && !sleepEndStillApplies(sleepItemId, mediaItem?.mediaId)) cancelSleep()
            resolveAhead()
            maybeAutoplay()
            val mark = handoffAfterTransition(handoffId, mediaItem?.mediaId, reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
            handoffId = mark.next
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
            if (mark.skipResume) return // the video's own position wins
            applyResume(mediaItem?.mediaId ?: return)
        }

        override fun onPlayerError(error: PlaybackException) {
            // A file deleted while queued or playing: drop it and carry on with the next one.
            val p = player ?: return
            resetFade()
            val bad = p.currentMediaItemIndex
            val yt = tracks.getOrNull(bad)
            // No connection: the stream did not fail, the network did. Keep it (and what follows) for later.
            if (yt != null && keepsOfflineOnError(yt.youtube != null || yt.isRemoteStream, isOnline())) { keepOffline(yt.id); return }
            // A streamed link that expired: look it up again once and carry on at the same second.
            val now = SystemClock.uptimeMillis()
            val last = recoverAttempts[yt?.id]
            val wait = if (yt?.youtube != null) recoverDelayMs(recoverCounts[yt.id] ?: 0, last, now) else null
            if (yt != null && wait != null) {
                val burst = if (last == null || now - last >= YT_RECOVER_GAP_MS) 0 else recoverCounts[yt.id] ?: 0
                recoverAttempts[yt.id] = now
                recoverCounts[yt.id] = burst + 1
                recoverJob?.cancel()
                val at = p.currentPosition
                recoverJob = scope.launch { delay(wait); if (!recover(yt, bad, at)) { dropTrack(bad, yt.id); resolveAhead() } }
                return
            }
            dropTrack(bad, yt?.id)
        }
    }

    private val relatedCache = RelatedCache()

    // Autoplay: when the last item of a streamed queue becomes current, append a related video (radio style).
    private var autoplayEnabled = false
    private val autoplayIds = HashSet<String>()
    /**
     * Video ids that played or were picked this session (not persisted), so autoplay does not loop back. Deliberately
     * not cleared with the queue: closing it and starting again should not repeat what was just heard.
     */
    private val playedVideos = HashSet<String>()
    private var autoplayJob: Job? = null
    private var autoplayFor: String? = null

    fun setAutoplay(on: Boolean) {
        autoplayEnabled = on
        scope.launch { settings.setYouTubeAutoplay(on) }
        publish()
        if (on) maybeAutoplay()
    }

    /** Items after the current one in play order (repeat off, shuffle respected). */
    private fun remainingAfterCurrent(p: ExoPlayer): Int {
        val tl = p.currentTimeline
        if (tl.windowCount != tracks.size) return AUTOPLAY_AHEAD
        var n = 0
        var i = p.currentMediaItemIndex
        while (n < AUTOPLAY_AHEAD) {
            i = tl.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, p.shuffleModeEnabled)
            if (i == C.INDEX_UNSET) break
            n++
        }
        return n
    }

    private fun maybeAutoplay() {
        val p = player ?: return
        if (restoredPending) return
        val track = tracks.getOrNull(p.currentMediaItemIndex) ?: return
        val vid = track.videoId
        if (vid != null) playedVideos.add(vid)
        if (!shouldAutoplay(remainingAfterCurrent(p), vid != null, repeatFromPlayerMode(p.repeatMode), autoplayEnabled, sleepAtEnd)) return
        if (autoplayFor == track.id && autoplayJob?.isActive == true) return
        autoplayJob?.cancel()
        autoplayFor = track.id
        autoplayJob = scope.launch { appendAutoplay(track, p) }
    }

    private suspend fun appendAutoplay(track: AudioTrack, p: ExoPlayer) {
        val vid = track.videoId ?: return
        // Not cached yet: look the item up (a stream through resolve-ahead's shared lookup, a download directly) so its related list lands.
        val related = relatedCache.get(vid) ?: run {
            if (track.youtube != null) refreshed(track)
            else try {
                val video = youtubeResolver.resolve("https://www.youtube.com/watch?v=$vid")
                relatedCache.put(vid, video.related)
                cacheChapters(vid, video.chapters)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { }
            relatedCache.get(vid)
        } ?: return
        // The queue may have moved on while looking up.
        if (player !== p || tracks.getOrNull(p.currentMediaItemIndex)?.id != track.id) return
        val remaining = remainingAfterCurrent(p)
        if (!shouldAutoplay(remaining, true, repeatFromPlayerMode(p.repeatMode), autoplayEnabled, sleepAtEnd)) return
        val queued = tracks.mapNotNullTo(HashSet()) { it.videoId }
        // The current item's related list first; when it runs dry, the last queued YouTube item's (already cached).
        val lists = listOf(related, tracks.lastOrNull { it.videoId != null }?.videoId?.let { relatedCache.get(it) } ?: emptyList())
        repeat(AUTOPLAY_AHEAD - remaining) {
            // Each add suspends: stop if the queue moved on meanwhile.
            if (player !== p || tracks.getOrNull(p.currentMediaItemIndex)?.id != track.id) return
            val pick = lists.firstNotNullOfOrNull { pickAutoplayMarked(it, playedVideos, queued) } ?: return
            val id = YouTubeLinks.videoId(pick.url) ?: return@repeat
            queued.add(id)
            enqueueYouTube(id, YouTubeMeta(pick.title, pick.channel, pick.durationSec.toInt()), beforeAutoplay = false)
        }
    }

    /** The related videos of [videoId] from the last time the player resolved it (null if not among the last 20). For autoplay. */
    fun relatedFor(videoId: String): List<YouTubeSearchResult>? = relatedCache.get(videoId)

    /** Lookups that failed for good, in a row: three mean YouTube is refusing us, so stop dropping items. */
    private val youtubeBreaker = BrokenBreaker()
    private val skipToast = ToastCollapser()
    /** One lookup per video at a time, shared by resolve-ahead, error recovery and starting. */
    private val lookups = InFlight<String, Refresh>()
    /** True while [replaceKeepingOrder] swaps an item: the transition it fires is not a change of track. */
    private var replacing = false
    private var lastTransitionId: String? = null

    private val recoverAttempts = HashMap<String, Long>()
    private val recoverCounts = HashMap<String, Int>()
    private var recoverJob: Job? = null

    /** The outcome of looking a streamed track's link up again. */
    private sealed interface Refresh {
        class Fresh(val track: AudioTrack) : Refresh
        /** No connection: keep the track as it is. */
        object Offline : Refresh
        /** The video itself is gone (or has no audio): drop the track. */
        object Broken : Refresh
        /** Several lookups in a row failed: YouTube is blocking us. Playback is paused; keep everything. */
        object Blocked : Refresh
    }

    /** [track] with a fresh stream URL (and itag, when the old one is gone), or why it could not be looked up. */
    private suspend fun refreshed(track: AudioTrack): Refresh {
        val yt = track.youtube ?: return Refresh.Broken
        return lookups.run(yt.videoId, scope) { lookUp(track, yt) }
    }

    private suspend fun lookUp(track: AudioTrack, yt: YouTubeAudio): Refresh {
        val r = lookUpOnce(track, yt)
        when (r) {
            is Refresh.Fresh -> youtubeBreaker.reset()
            Refresh.Broken -> if (youtubeBreaker.recordBroken()) { blocked(); return Refresh.Blocked }
            else -> Unit
        }
        return r
    }

    /** YouTube refused several lookups in a row: pause once with one message and keep the queue. */
    private fun blocked() {
        player?.pause()
        publish()
        if (!quietStart) Toast.makeText(context, R.string.yt_not_responding, Toast.LENGTH_LONG).show()
    }

    private suspend fun lookUpOnce(track: AudioTrack, yt: YouTubeAudio): Refresh {
        val video = try {
            youtubeResolver.resolve("https://www.youtube.com/watch?v=${yt.videoId}")
        } catch (e: CancellationException) {
            throw e // play()/clear() replaced the queue: not a failure
        } catch (e: Exception) {
            return if (linkFailure(e, isOnline()) == LinkFailure.OFFLINE) Refresh.Offline else Refresh.Broken
        }
        relatedCache.put(yt.videoId, video.related)
        cacheChapters(yt.videoId, video.chapters)
        val stream = freshAudioStream(video, yt.audioItag, android.os.Build.VERSION.SDK_INT) ?: return Refresh.Broken
        return Refresh.Fresh(track.copy(uri = Uri.parse(stream.url), youtube = yt.copy(audioItag = stream.itag)))
    }

    private val chapterCache = ChapterCache()
    private val chapterBackoff = ChapterBackoff()
    private val chapterLookups = HashSet<String>()

    private fun cacheChapters(videoId: String, chapters: List<com.abhinavxt.debforge.domain.MkvChapters.Chapter>) {
        chapterCache.put(videoId, chapters)
    }

    /**
     * Looks up the chapters of a downloaded YouTube track, asked for by the full player while it is showing it. At most
     * one lookup per video at a time, none when a resolve (autoplay's, or a stream's) already brought them, and none
     * while earlier failures are backing off. A stream's chapters only ever come from its own link lookup.
     */
    fun requestChapters() {
        val track = player?.let { tracks.getOrNull(it.currentMediaItemIndex) } ?: return
        val vid = track.sourceVideoId ?: return
        if (track.youtube != null || chapterCache.get(vid) != null || !chapterLookups.add(vid)) return
        if (!chapterBackoff.allowed(SystemClock.elapsedRealtime())) { chapterLookups.remove(vid); return }
        scope.launch {
            try {
                val video = youtubeResolver.resolve("https://www.youtube.com/watch?v=$vid")
                relatedCache.put(vid, video.related)
                cacheChapters(vid, video.chapters)
                chapterBackoff.succeeded()
                publish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Offline is not YouTube's doing; anything else counts, so a refusing YouTube is left alone for longer each time.
                if (linkFailure(e, isOnline()) != LinkFailure.OFFLINE) chapterBackoff.failed(SystemClock.elapsedRealtime())
            } finally {
                chapterLookups.remove(vid)
            }
        }
    }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun showOffline() = Toast.makeText(context, R.string.yt_err_network, Toast.LENGTH_SHORT).show()

    /** A streamed track failed for want of a connection: stay on it, paused, and let Play try again later. */
    private fun keepOffline(id: String) {
        recoverJob?.cancel()
        recoverAttempts.remove(id); recoverCounts.remove(id) // not the link's fault: the next try starts afresh
        player?.pause()
        publish()
        showOffline()
    }

    /** Swaps in a fresh URL for [track] at [index] and resumes at [positionMs]; false when the track should be dropped. */
    private suspend fun recover(track: AudioTrack, index: Int, positionMs: Long): Boolean {
        val fresh = when (val r = refreshed(track)) {
            is Refresh.Fresh -> r.track
            Refresh.Offline -> { if (tracks.getOrNull(index)?.id == track.id) keepOffline(track.id); return true }
            Refresh.Broken -> return false
            Refresh.Blocked -> return true
        }
        val p = player ?: return true // cleared meanwhile: nothing to drop
        val at = tracks.indexOfFirst { it.id == track.id }
        if (at < 0) return true // the queue changed under us
        // Resolve-ahead may have put the same fresh link in meanwhile: replacing again would restart the track.
        if (tracks[at].uri != fresh.uri) {
            tracks = tracks.toMutableList().also { it[at] = fresh }
            replaceKeepingOrder(p, at, fresh)
            p.seekTo(at, if (at == index) positionMs else p.currentPosition)
            queueChanged.value++
        }
        p.prepare()
        p.play()
        return true
    }

    /** A file deleted while queued or playing: drop it and carry on with the next one. */
    private fun dropTrack(bad: Int, id: String?) {
        val p = player ?: return
        // The queue may have changed since the error: find the track again by id.
        val at = if (id == null) bad else tracks.indexOfFirst { it.id == id }
        if (at < 0) return
        val wasStreamed = tracks[at].youtube != null
        if (p.mediaItemCount <= 1) { clear(); if (wasStreamed) showSkipped(); return }
        val wasCurrent = at == p.currentMediaItemIndex
        tracks = tracks.filterIndexed { i, _ -> i != at }
        p.removeMediaItem(at)
        // The user may have moved on during the pause before a retry: an idle player still has to carry on.
        if (!restoredPending && (wasCurrent || p.playbackState == Player.STATE_IDLE)) {
            val resume = wasCurrent || p.playWhenReady
            p.prepare()
            if (resume) p.play()
        }
        queueChanged.value++
        if (wasStreamed) showSkipped()
    }

    private fun showSkipped() {
        if (skipToast.shouldShow(SystemClock.uptimeMillis())) Toast.makeText(context, R.string.yt_skipped_unavailable, Toast.LENGTH_SHORT).show()
    }

    /** After a tag edit: queued downloads among [rows] get their new title, artist and cover without interrupting playback. Main thread. */
    fun refreshTags(rows: List<com.abhinavxt.debforge.data.local.DownloadEntity>) {
        val p = player ?: return
        var changed = false
        for (e in rows) for (at in tracks.indices) {
            if (tracks[at].id != e.id || tracks[at].youtube != null) continue
            val fresh = trackOf(context, e, tracks[at].uri)
            tracks = tracks.toMutableList().also { it[at] = fresh }
            val pos = p.currentPosition
            replaceKeepingOrder(p, at, fresh)
            if (at == p.currentMediaItemIndex) p.seekTo(at, pos) // the replace resets it when the item cannot update in place
            changed = true
        }
        if (changed) { queueChanged.value++; publish() } // queueChanged re-saves the queue snapshot
    }

    /** Swaps the item at [index] for [track]; with shuffle on, the replace would put it at a random spot, so the old order is put back. */
    private fun replaceKeepingOrder(p: ExoPlayer, index: Int, track: AudioTrack) {
        val order = if (p.shuffleModeEnabled && p.mediaItemCount == tracks.size) shuffleOrderOf(p) else null
        replacing = true
        try {
            p.replaceMediaItem(index, track.toMediaItem())
            if (order != null && p.mediaItemCount == order.size) p.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
        } finally { replacing = false }
    }

    private var aheadJob: Job? = null
    private var aheadId: String? = null

    private fun cancelLookups() {
        aheadJob?.cancel(); aheadJob = null; aheadId = null
        autoplayJob?.cancel(); autoplayJob = null; autoplayFor = null; autoplayIds.clear()
        lookups.cancelAll()
    }

    /** Looks up the link of the next streamed item that has none, so it starts without an error; one at a time, as links expire. */
    private fun resolveAhead() {
        val p = player ?: return
        if (restoredPending) return
        val tl = p.currentTimeline
        val mode = if (p.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        val order = if (tl.windowCount == tracks.size) playOrder(tracks.size, p.currentMediaItemIndex) { tl.getNextWindowIndex(it, mode, p.shuffleModeEnabled) }
            else tracks.indices.toList().drop(p.currentMediaItemIndex)
        val track = nextToResolve(tracks, order.take(2))?.let { tracks[it] } ?: return // only the next item: links expire
        if (aheadId == track.id && aheadJob?.isActive == true) return
        aheadJob?.cancel()
        aheadId = track.id
        aheadJob = scope.launch { applyAhead(track, p) }
    }

    private suspend fun applyAhead(track: AudioTrack, p: ExoPlayer): Refresh? {
        val r = refreshed(track)
        if (player !== p) return null
        val at = tracks.indexOfFirst { it.id == track.id }
        if (at < 0) return null
        when (r) {
            Refresh.Offline, Refresh.Blocked -> Unit // the error path keeps it for when the connection is back
            Refresh.Broken -> { dropTrack(at, track.id); resolveAhead() }
            is Refresh.Fresh -> if (tracks[at].uri != r.track.uri) {
                tracks = tracks.toMutableList().also { it[at] = r.track }
                if (at == p.currentMediaItemIndex) {
                    val pos = p.currentPosition // it became current while looking up: the replace resets it
                    replaceKeepingOrder(p, at, r.track)
                    p.seekTo(at, pos)
                    p.prepare()
                } else replaceKeepingOrder(p, at, r.track)
                queueChanged.value++
                publish()
            }
        }
        if (r is Refresh.Fresh) resolveAhead()
        return r
    }

    init {
        scope.launch { settings.evenOutVolumeFlow.collect { evenOut = it; applyEvenOut() } }
        scope.launch { settings.voiceBoostFlow.collect { voiceBoost = it; applyEvenOut() } }
        scope.launch { settings.showPrefsFlow.collect { showPrefs = it } }
        scope.launch { profileAccess.state.collect { if (it.passed && it.id == activeProfile.current) adoptGuest() } }
        scope.launch { playing.collectLatest { if (it) while (true) { delay(500); outroTick() } } }
        scope.launch { settings.eqFlow.collect { EqState.live.value = null; applyEq(it) } }
        scope.launch { EqState.live.collect { it?.let { s -> applyEq(s) } } }
        scope.launch { settings.skipSilenceFlow.collect { skipSilence = it; player?.skipSilenceEnabled = it } }
        scope.launch {
            combine(settings.fadeBetweenTracksFlow, playing) { sec, on -> if (on) sec * 1000L else 0L }.distinctUntilChanged().collectLatest { ms ->
                fadeMs = ms
                if (ms == 0L) resetFade() else while (true) { fadeTick(); delay(100) }
            }
        }
        scope.launch { settings.youTubeAutoplayFlow.collect { autoplayEnabled = it; publish(); if (it) maybeAutoplay() } }
        // Save the position now and then while playing, so a killed process loses little.
        scope.launch { playing.collectLatest { if (it) while (true) { delay(15_000); saveSpot(); savePositionNow() } } }
        // Play history: the same cadence as the video player (about every 5 s while playing); pause and track changes record too.
        scope.launch { playing.collectLatest { if (it) while (true) { delay(5_000); recordCurrent() } } }
        // The queue itself, saved a moment after it stops changing.
        // SponsorBlock: independent of the UI publish loop so it also works with the screen off.
        scope.launch { playing.collectLatest { if (it) while (true) { sponsorTick(); delay(500) } } }
        scope.launch { queueChanged.debounce(500).collect { saveQueueNow() } }
        // Republish the position only while playing and somebody is watching.
        scope.launch {
            combine(_state.subscriptionCount.map { it > 0 }, playing) { watched, on -> watched && on }
                .distinctUntilChanged()
                .collectLatest { if (it) while (true) { publish(); delay(500) } }
        }
    }

    private fun sponsorTick() {
        val p = player ?: return
        if (restoredPending || p.playbackState != Player.STATE_READY) return
        val id = p.currentMediaItem?.mediaId ?: return
        if (sponsorId != id) { loadSponsor(id); return }
        val failed = sponsorFailedAt
        if (failed != null && AudioSponsorSkip.retryDue(failed, SystemClock.uptimeMillis(), sponsorRetried)) { sponsorRetried = true; loadSponsor(id, retry = true); return }
        if (sponsorList.isEmpty()) return
        when (val d = AudioSponsorSkip.decide(sponsorList, p.currentPosition, currentDurationMs(p), sponsorDone)) {
            AudioSkip.None -> {}
            is AudioSkip.Seek -> { sponsorDone += d.startMs; p.seekTo(d.toMs); publish() }
            is AudioSkip.EndTrack -> {
                // Seek to the end of the CURRENT item and let ExoPlayer finish it: the same auto transition, repeat,
                // pause-at-end (sleep timer) or STATE_ENDED as a natural end. Same-item seeks are not saved as a resume spot.
                sponsorDone += d.startMs
                p.seekTo(p.currentMediaItemIndex, AudioSponsorSkip.endSeekMs(currentDurationMs(p)))
            }
        }
    }

    /** Starts loading the segments of track [id]; an empty list stands for "none", so the load runs once per item. */
    private fun loadSponsor(id: String, retry: Boolean = false) {
        sponsorJob?.cancel()
        sponsorId = id
        sponsorFailedAt = null
        if (!retry) { sponsorList = emptyList(); sponsorDone.clear(); sponsorRetried = false }
        val track = tracks.firstOrNull { it.id == id } ?: return
        sponsorJob = scope.launch {
            val videoId = track.youtube?.videoId ?: withContext(Dispatchers.IO) {
                downloads.getById(id)?.sourceRef?.let { YouTubeLinks.parseSourceRef(it)?.videoId }
            } ?: return@launch
            val found = try {
                withContext(Dispatchers.IO) { sponsorSegments.segmentsFor(videoId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (AudioSponsorSkip.loadStillCurrent(id, sponsorId)) {
                if (found == null) { sponsorFailedAt = SystemClock.uptimeMillis(); return@launch }
                sponsorList = SponsorSkip.normalise(found, 0)
            }
        }
    }

    private fun exo(): ExoPlayer = player ?: ExoPlayer.Builder(context)
        .setMediaSourceFactory(YouTubeMediaSourceFactory(context))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            true
        )
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()
        .also {
            // A downloaded video file plays here as sound only: no frames are decoded.
            it.trackSelectionParameters = it.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            it.addListener(listener); player = it; applyEvenOut(); attachEq(); it.skipSilenceEnabled = skipSilence
        }

    private var playJob: Job? = null
    /** The item a video handed over at its own position: its saved audio spot must not override that. */
    private var handoffId: String? = null

    private fun setOpenIntent() {
        BackgroundPlayback.openIntent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(BackgroundPlayback.EXTRA_EXPAND_NOW_PLAYING, true)
    }

    /**
     * Plays [track] (the item a video was showing) from [startMs] at [speed]. The same item already current just seeks;
     * any other replaces the queue with just this item (so autoplay fills it). A saved audio resume spot never overrides [startMs].
     */
    fun playHandoff(track: AudioTrack, startMs: Long, speed: Float) {
        playJob?.cancel()
        playJob = scope.launch {
            awaitRestore(parkRestoreJob) // a parked queue is still coming back: join it, do not replace it
            // A local download and the streamed copy of one YouTube video are the same item: match them by video id.
            val (videoId, localId) = handoffIdentity(track)
            fun planNow(): HandoffPlan {
                val cur = player
                return if (cur == null || tracks.isEmpty()) HandoffPlan.StartNew
                else handoffPlan(tracks, cur.currentMediaItemIndex, track, localId, videoId)
            }
            var t = track
            val failure = HandoffFailure(track, startMs, speed)
            handoffId = null
            if (planNow() !is HandoffPlan.JumpTo && t.youtube != null && t.uri == Uri.EMPTY) {
                when (val r = refreshed(t)) {
                    is Refresh.Fresh -> t = r.track
                    Refresh.Offline -> { showOffline(); handoffFailed.tryEmit(failure); return@launch }
                    Refresh.Blocked -> { handoffFailed.tryEmit(failure); return@launch }
                    Refresh.Broken -> { showSkipped(); handoffFailed.tryEmit(failure); return@launch }
                }
            }
            when (val plan = planNow()) {
                HandoffPlan.StartNew -> {
                    start(listOf(t), 0, startMs.coerceAtLeast(0), ownerFor(activeProfile.current))
                    baseSpeed = speed
                    player?.setPlaybackSpeed(speed)
                    queueChanged.value++
                    return@launch
                }
                is HandoffPlan.JumpTo -> {
                    val p = player ?: return@launch
                    if (plan.index != p.currentMediaItemIndex) { handoffId = tracks[plan.index].id; p.seekTo(plan.index, startMs.coerceAtLeast(0)) }
                    else p.seekTo(startMs.coerceAtLeast(0))
                }
            }
            val p = player ?: return@launch
            baseSpeed = speed
            p.setPlaybackSpeed(speed)
            if (restoredPending) {
                if (!activate()) { handoffFailed.tryEmit(failure); return@launch }
            } else {
                pauseBackgroundedVideo()
                setOpenIntent()
                BackgroundPlayback.player = p
                startPlaybackService()
                if (p.playbackState == Player.STATE_IDLE) p.prepare()
                p.play()
                resolveAhead()
            }
            queueChanged.value++
            publish()
        }
    }

    /**
     * A video is about to play: pause the audio queue and keep it. The player and the service are released, and the
     * queue comes back as a restored, paused one (see [restore]); play on the mini player resumes it.
     */
    fun parkForVideo() {
        val p = player ?: return
        when (parkAction(tracks.isEmpty(), restoredPending)) {
            ParkAction.NONE -> return
            ParkAction.CANCEL_ACTIVATION -> {
                // Already parked, perhaps mid-activation: it must not finish and take audio focus from the video.
                activateJob?.cancel()
                playJob?.cancel()
                pendingAction = null
                activating = false
                publish()
                return
            }
            ParkAction.PARK -> Unit
        }
        p.pause()
        saveCurrent()
        val snap = currentSnapshot(p) ?: return
        playJob?.cancel()
        release()
        parkRestoreJob = scope.launch { queueStore.saveQueue(snap); restore() }
    }

    /**
     * A video closed at [positionMs]. When it is the item the parked queue is on (same download, or the same YouTube
     * video whether streamed or downloaded), the queue continues from there; any other video leaves it as it was.
     */
    fun videoClosed(itemId: String, videoId: String?, positionMs: Long, durationMs: Long) {
        scope.launch {
            awaitRestore(parkRestoreJob)
            val p = player ?: return@launch
            if (!restoredPending) return@launch // audio is already playing: the user moved on
            val cur = tracks.getOrNull(p.currentMediaItemIndex) ?: return@launch
            val (curVideoId, _) = handoffIdentity(cur)
            val at = parkedPositionAfterVideo(videoMatchesTrack(cur.id, curVideoId, itemId, videoId), positionMs, durationMs) ?: return@launch
            if (player !== p || !restoredPending) return@launch
            p.seekTo(at)
            queueStore.savePosition(cur.id, at, currentDurationMs(p))
            publish()
        }
    }

    /** The restore of a parked queue, so a handoff arriving at once waits for it (see [playHandoff]). */
    private var parkRestoreJob: Job? = null

    /** A handoff that could not start playing: the video it came from is already closed, so the UI offers a way back. */
    val handoffFailed = MutableSharedFlow<HandoffFailure>(extraBufferCapacity = 1)

    /** The live playback position of the current item (the published state can lag a moment behind). */
    fun positionNow(): Long = player?.currentPosition ?: _state.value.positionMs

    /** Pauses the audio (a restored queue that is still activating included). */
    fun pause() {
        if (restoredPending) { if (activating) whenActive { it.pause() }; return }
        player?.pause()
    }

    /**
     * Replaces the queue and starts at [startIndex], where it was left if it is a remembered long track.
     * To stream a YouTube video's audio: `play(listOf(youtubeAudioTrack(video, audioStream)), 0)`.
     */
    fun play(queue: List<AudioTrack>, startIndex: Int) {
        if (queue.isEmpty()) return
        playJob?.cancel()
        val active = activeProfile.current
        playJob = scope.launch {
            val profile = ownerFor(active)
            start(queue, startIndex, resumeFor(queue[startIndex.coerceIn(queue.indices)].resumeId, profile), profile)
        }
    }

    /** Plays [track] alone, resuming where it was left (see [audioResumeStart]). */
    fun playResuming(track: AudioTrack, historyMs: Long, durationMs: Long) {
        playJob?.cancel()
        val active = activeProfile.current
        playJob = scope.launch {
            val profile = ownerFor(active)
            val startMs = if (profile == GUEST) 0L else audioResumeStart(resumeFor(track.resumeId, profile), historyMs, durationMs)
            start(listOf(track), 0, startMs, profile)
        }
    }

    /**
     * Plays finished downloads from the one at [index]. Their files are looked up off the main thread (hundreds of
     * files in a picked folder take a while); files that are gone are skipped.
     */
    fun playDownloads(queue: List<DownloadEntity>, index: Int) {
        if (queue.isEmpty()) return
        val tappedId = queue.getOrNull(index)?.id
        playJob?.cancel()
        val active = activeProfile.current
        playJob = scope.launch {
            val profile = ownerFor(active)
            val tracks = withContext(Dispatchers.IO) { audioTracksFor(context, queue) }
            if (tracks.isEmpty()) return@launch
            val start = startIndexOf(tracks, tappedId)
            start(tracks, start, resumeFor(tracks[start].resumeId, profile), profile)
        }
    }

    /** Seeks the current item to where it was left, unless playback has already moved on or past the start. */
    private fun applyResume(id: String) {
        scope.launch {
            val at = resumeFor(resumeKeyOf(id), owner)
            val p = player ?: return@launch
            if (at > 0 && p.currentMediaItem?.mediaId == id && p.currentPosition < AUDIO_RESUME_EDGE_MS) p.seekTo(at)
        }
    }

    private fun resumeKeyOf(mediaId: String): String = tracks.firstOrNull { it.id == mediaId }?.resumeId ?: mediaId

    /** Who a queue starting now belongs to: [active], or [GUEST] while that profile is not passed. */
    private suspend fun ownerFor(active: Long): Long = if (profileAccess.passed()) active else GUEST

    private suspend fun resumeFor(id: String, profile: Long): Long =
        if (profile == GUEST) 0L else resume.get(profile, id)?.let { resumePositionMs(it.positionMs, it.durationMs) } ?: 0L

    private fun start(queue: List<AudioTrack>, startIndex: Int, startMs: Long, profile: Long) {
        saveCurrent() // the queue being replaced
        // Passed while the queue was being looked up: it is that profile's after all.
        owner = if (profile == GUEST && profileAccess.passedNow()) activeProfile.current else profile
        val p = exo()
        cancelSleep() // "End of track" was for a track of the old queue
        recoverJob?.cancel()
        cancelLookups()
        lastTransitionId = null
        lastStartId = null; pendingCountId = null
        recoverAttempts.clear(); recoverCounts.clear()
        activateJob?.cancel()
        pendingAction = null
        restoredPending = false
        activating = false
        pauseBackgroundedVideo()
        tracks = queue
        p.setMediaItems(queue.map { it.toMediaItem() }, startIndex.coerceIn(queue.indices), startMs)
        p.prepare()
        p.play()
        // Hand over before the first publish so the session exists when playback starts.
        BackgroundPlayback.openIntent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(BackgroundPlayback.EXTRA_EXPAND_NOW_PLAYING, true)
        BackgroundPlayback.player = p
        // Always: the service may have stopped itself (task removed) while the player lived on.
        startPlaybackService()
        publish()
        queueChanged.value++
        resolveAhead()
    }

    /**
     * Replaces the queue with downloaded tracks and YouTube items (streamed, unless a completed download of the video
     * exists: then that file plays), starting at [startIndex]. A first item that cannot be looked up is skipped.
     */
    fun playMixed(entries: List<MixedEntry>, startIndex: Int) {
        if (entries.isEmpty()) return
        playJob?.cancel()
        val active = activeProfile.current
        playJob = scope.launch {
            val profile = ownerFor(active)
            val local = localDownloadsFor(entries)
            var queue = entries.map { buildTrack(it, local) }.distinctBy { it.id }
            val startId = buildTrack(entries[startIndex.coerceIn(entries.indices)], local).id
            var at = queue.indexOfFirst { it.id == startId }.coerceAtLeast(0)
            val first = queue[at]
            if (first.youtube != null && first.uri == Uri.EMPTY) {
                when (val r = refreshed(first)) {
                    is Refresh.Fresh -> queue = queue.toMutableList().also { it[at] = r.track }
                    Refresh.Offline -> Unit // starts and keeps itself for later, see onPlayerError
                    Refresh.Blocked -> return@launch // YouTube is refusing us: said so already, nothing starts
                    Refresh.Broken -> {
                        showSkipped()
                        queue = queue.filterIndexed { i, _ -> i != at }
                        if (queue.isEmpty()) return@launch
                        at = at.coerceAtMost(queue.lastIndex)
                    }
                }
            }
            start(queue, at, resumeFor(queue[at].resumeId, profile), profile)
        }
    }

    /** The video ids of [entries] that have a completed download on disk, mapped to the track that plays it. */
    private suspend fun localDownloadsFor(entries: List<MixedEntry>): Map<String, AudioTrack> =
        localDownloadsForIds(entries.filterIsInstance<MixedEntry.YouTube>().mapTo(HashSet()) { it.videoId })

    /** The YouTube video id of [track] (streamed, or a download of one) and the id of its preferred local download, if any. */
    private suspend fun handoffIdentity(track: AudioTrack): Pair<String?, String?> {
        val videoId = track.youtube?.videoId ?: withContext(Dispatchers.IO) {
            downloads.getById(track.id)?.let { YouTubeLinks.parseSourceRef(it.sourceRef)?.videoId }
        } ?: return null to null
        val local = if (track.youtube != null) localDownloadsForIds(setOf(videoId))[videoId]?.id else null
        return videoId to local
    }

    private suspend fun localDownloadsForIds(wanted: Set<String>): Map<String, AudioTrack> {
        if (wanted.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            val rows = downloads.completed().filter { row ->
                YouTubeLinks.parseSourceRef(row.sourceRef)?.videoId in wanted && row.finalFilePath?.let { LocalFiles.exists(it) } == true
            }
            val byId = rows.associateBy { it.id }
            preferredLocalDownloads(rows.map { YouTubeDownloadRow(it.id, it.sourceRef) }).mapNotNull { (video, id) ->
                byId[id]?.let { audioTrackFor(context, it) }?.let { video to it }
            }.toMap()
        }
    }

    private fun buildTrack(e: MixedEntry, local: Map<String, AudioTrack>): AudioTrack = when (e) {
        is MixedEntry.Local -> e.track
        is MixedEntry.YouTube -> local[e.videoId] ?: lazyYouTubeTrack(e.videoId, e.meta.copy(title = decodeEntities(e.meta.title)))
    }

    /** Adds a YouTube video to the end of the queue (starts it when nothing is queued); plays the downloaded file if there is one. */
    suspend fun enqueueYouTube(videoId: String, meta: YouTubeMeta, beforeAutoplay: Boolean = true): EnqueueOutcome = addYouTube(videoId, meta, next = false, beforeAutoplay = beforeAutoplay)

    /** Like [enqueueYouTube], but right after the current item. */
    suspend fun enqueueYouTubeNext(videoId: String, meta: YouTubeMeta): EnqueueOutcome = addYouTube(videoId, meta, next = true)

    /**
     * Inserts [track] at queue index [at]. Under shuffle the player puts it at a random spot in the play order, so it
     * is placed right after the current item ([next]) or at the end of the play order instead.
     */
    private fun insertKeepingShuffle(p: ExoPlayer, at0: Int, track: AudioTrack, next: Boolean, beforeAutoplay: Boolean = true) {
        val current = p.currentMediaItemIndex
        val order = if (p.shuffleModeEnabled && p.mediaItemCount == tracks.size) shuffleOrderOf(p) else null
        var at = at0
        var pos = -1 // play-order position under shuffle; -1 = last
        if (!next && beforeAutoplay && autoplayIds.isNotEmpty()) {
            if (order != null) pos = insertIndexBeforeAutoplay(order.map { tracks[it].id }, autoplayIds, order.indexOf(current) + 1)
            else at = insertIndexBeforeAutoplay(tracks.map { it.id }, autoplayIds, current + 1)
        }
        tracks = tracks.toMutableList().also { it.add(at, track) }
        p.addMediaItem(at, track.toMediaItem())
        if (order != null && p.mediaItemCount == order.size + 1) {
            val fixed = if (next) orderWithPlayNext(order, current, at) else if (pos in 0 until order.size) orderWithInsertAt(order, at, pos) else orderWithAppend(order, at)
            p.setShuffleOrder(DefaultShuffleOrder(fixed.toIntArray(), System.nanoTime()))
        }
    }

    private suspend fun addYouTube(videoId: String, meta: YouTubeMeta, next: Boolean, beforeAutoplay: Boolean = true): EnqueueOutcome {
        val entry = MixedEntry.YouTube(videoId, meta)
        val track = buildTrack(entry, localDownloadsFor(listOf(entry)))
        return withContext(Dispatchers.Main.immediate) {
            val p = player
            if (p == null || tracks.isEmpty()) { playMixed(listOf(MixedEntry.Local(track)), 0); return@withContext EnqueueOutcome.STARTED }
            if (youTubeAlreadyQueued(tracks.map { it.id }, videoId, track.id)) return@withContext EnqueueOutcome.ALREADY_QUEUED
            val at = if (next) (p.currentMediaItemIndex + 1).coerceAtMost(tracks.size) else tracks.size
            insertKeepingShuffle(p, at, track, next, beforeAutoplay)
            if (!beforeAutoplay) autoplayIds.add(track.id) // marked before the publish that shows it
            queueChanged.value++
            publish()
            resolveAhead()
            EnqueueOutcome.ADDED
        }
    }

    /**
     * Brings the saved queue back after the app was closed: paused at the same track and second, with shuffle,
     * repeat and speed. The player is not prepared and no service starts until the user plays (see [activate]).
     * False when something is already loaded, nothing was saved, or the active profile was not passed.
     */
    suspend fun restore(): Boolean = restoreLock.withLock {
        if (player != null) return@withLock false
        val profile = activeProfile.current
        // Widget, tile, media key and car all come through here: a locked profile has to be passed first.
        if (!profileAccess.passed()) return@withLock false
        val snap = queueStore.load() ?: return@withLock false
        val local = withContext(Dispatchers.IO) {
            snap.queue.tracks.filter { it.local }.mapNotNull { t ->
                val row = downloads.getById(t.id) ?: return@mapNotNull null
                if (row.state != DownloadState.COMPLETED || row.finalFilePath?.let { LocalFiles.exists(it) } != true) return@mapNotNull null
                audioTrackFor(context, row)?.let { t.id to it }
            }.toMap()
        }
        val plan = restorePlan(snap) { it in local }
        if (player != null) return@withLock false // play() got in while we were reading
        if (plan == null) { queueStore.forget(); return@withLock false }
        val restored = plan.tracks.mapNotNull { t ->
            if (t.local) local[t.id] else {
                val video = t.videoId
                val itag = t.itag
                val url = t.streamUrl
                if (video == null && url != null) AudioTrack(t.id, Uri.parse(url), decodeEntities(t.title), t.artist, null, t.artworkUrl) // a podcast episode
                else if (video == null || itag == null) null
                else AudioTrack(t.id, t.streamUrl?.let { Uri.parse(it) } ?: Uri.EMPTY, decodeEntities(t.title), t.artist, null, t.artworkUrl,
                    YouTubeAudio(video, itag), t.artistUrl)
            }
        }
        if (restored.size != plan.tracks.size) return@withLock false
        // No second saved (a profile switch drops it): this profile's own resume spot, if it has one.
        val startMs = if (plan.posMs > 0) plan.posMs else resumeFor(restored[plan.index].resumeId, profile)
        if (player != null || activeProfile.current != profile) return@withLock false
        val p = exo()
        owner = profile
        tracks = restored
        // Before setMediaItems: its transition saves the position, which must already know the duration.
        restoredPending = true
        restoredDurationId = null
        restoredDurationMs = 0L
        if (restored[plan.index].id == snap.position.curId) { restoredDurationId = snap.position.curId; restoredDurationMs = snap.position.durationMs }
        p.setMediaItems(restored.map { it.toMediaItem() }, plan.index, startMs)
        if (snap.queue.shuffle) {
            // Same order as before the restart; unusable when tracks were dropped (the saved indices no longer line up).
            validShuffleOrder(snap.queue.shuffleOrder, snap.queue.tracks.size)?.takeIf { plan.tracks.size == snap.queue.tracks.size }
                ?.let { p.setShuffleOrder(DefaultShuffleOrder(it.toIntArray(), System.nanoTime())) }
        }
        p.shuffleModeEnabled = snap.queue.shuffle
        p.repeatMode = snap.queue.repeat.toPlayerMode()
        baseSpeed = snap.queue.speed
        p.setPlaybackSpeed(snap.queue.speed)
        p.playWhenReady = false
        publish()
        true
    }

    /**
     * First user action on a restored queue: re-resolve a streamed current track (its link has expired), hand the player
     * to the service and start. False when it could not start (the app may not start a service from the background).
     */
    private suspend fun activate(fromWidget: Boolean = false): Boolean {
        val p = player ?: return false
        if (!restoredPending) return true
        activating = true // the play button flips at once, even while the link is looked up
        publish()
        try {
            val at = p.currentMediaItemIndex
            val track = tracks.getOrNull(at)
            var failed = false
            // Offline: no service for a stream that cannot start. Not isOnline(): a local network may still serve it.
            if (quietStart && track?.isRemoteStream == true &&
                context.getSystemService(ConnectivityManager::class.java)?.activeNetwork == null) return false
            if (track?.youtube != null) {
                val r = refreshed(track)
                if (player !== p) return false
                if (r === Refresh.Blocked) return false // paused with a message already; the queue stays as it is
                if (r === Refresh.Offline) {
                    // Keep the restored queue as it is for when the connection is back; the widget opens the app instead.
                    if (!fromWidget) showOffline()
                    return false
                }
                val fresh = (r as? Refresh.Fresh)?.track
                if (fresh == null) failed = true
                else if (tracks.getOrNull(at)?.id == track.id) {
                    tracks = tracks.toMutableList().also { it[at] = fresh }
                    val pos = p.currentPosition // the replace resets it when the item cannot update in place
                    replaceKeepingOrder(p, at, fresh)
                    p.seekTo(at, pos)
                    queueChanged.value++
                }
            }
            if (failed && track != null) {
                // No service for a track that cannot play (from a widget it would be a foreground start, owed a
                // notification). The widget keeps the queue and offers to open the app; in the app it is dropped.
                if (fromWidget) return false
                if (p.mediaItemCount <= 1) { clear(); return false }
            }
            pauseBackgroundedVideo()
            BackgroundPlayback.openIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(BackgroundPlayback.EXTRA_EXPAND_NOW_PLAYING, true)
            BackgroundPlayback.player = p
            if (!startPlaybackService()) {
                BackgroundPlayback.player = null
                BackgroundPlayback.openIntent = null
                return false
            }
            restoredPending = false
            if (failed && track != null) { dropTrack(at, track.id); return false }
            p.prepare()
            p.play()
            resolveAhead()
            maybeAutoplay() // a restored queue may end on its last item
            return true
        } finally {
            activating = false
            publish()
        }
    }

    /**
     * Starts the playback service. A plain start is refused from the background (a cold process answering a widget
     * tap), but a foreground start is exempt when the user tapped a widget; the service then promotes itself once playing.
     */
    private fun startPlaybackService(): Boolean = try {
        BackgroundPlayback.start(context)
        true
    } catch (e: IllegalStateException) {
        try {
            BackgroundPlayback.startForeground(context)
            true
        } catch (e: IllegalStateException) { false } // not allowed from the background at all
    }

    /**
     * After a swipe from recents the player outlives its service. A start from anywhere (tile, widget, shortcut, in-app
     * Play) must bring the service and session back first, or nothing shows a notification. False: Android refused.
     */
    private fun ensureService(p: ExoPlayer): Boolean {
        if (BackgroundPlayback.service?.isUp == true) return true // bound by a car but not started is not enough
        pauseBackgroundedVideo()
        setOpenIntent()
        BackgroundPlayback.player = p
        if (startPlaybackService()) return true
        BackgroundPlayback.player = null
        BackgroundPlayback.openIntent = null
        return false
    }

    /** Runs [block] on the player; the first action on a restored queue starts it first (see [activate]). */
    private fun whenActive(block: (ExoPlayer) -> Unit) {
        val p = player ?: return
        if (!restoredPending) { block(p); return }
        pendingAction = block // taps while activating: the latest one wins and runs once it is done
        if (activateJob?.isActive == true) return
        activateJob = scope.launch {
            val ok = activate()
            val action = pendingAction
            pendingAction = null
            if (ok && action != null) player?.let(action)
        }
    }

    private var pendingAction: ((ExoPlayer) -> Unit)? = null

    private var tracks: List<AudioTrack> = emptyList()

    // The sleep timer lives here, with the player, so it outlasts the screen; it is not persisted.
    private var sleepJob: Job? = null
    private var sleepDeadline = 0L
    private var sleepAtEnd = false
    private var sleepItemId: String? = null

    fun setSpeed(speed: Float) {
        // A show's own speed is set at an episode's start; changing it in the player is for that episode only.
        if (currentShow?.prefs?.speed == null) baseSpeed = speed
        player?.setPlaybackSpeed(speed); queueChanged.value++
    }

    /** Notification button: 1x -> 1.25x -> 1.5x -> 2x. */
    fun cycleSpeed() { player?.let { setSpeed(nextSpeed(it.playbackParameters.speed)) } }

    /** Notification button: sleep timer off -> 15 -> 30 -> 60 min -> off. */
    fun cycleSleepTimer() = setSleepTimer(nextSleepStep(sleepJob != null || sleepAtEnd, sleepStep))

    private var sleepStep = 0

    /** [minutes] 0 = off, [SLEEP_END_OF_TRACK], or a countdown; pauses (keeps the queue) when it fires. */
    fun setSleepTimer(minutes: Int) {
        val p = player ?: return
        cancelSleep()
        sleepStep = minutes
        if (minutes == SLEEP_END_OF_TRACK) { sleepAtEnd = true; sleepItemId = p.currentMediaItem?.mediaId; p.pauseAtEndOfMediaItems = true }
        else if (minutes > 0) {
            val ms = minutes * 60_000L
            sleepDeadline = SystemClock.uptimeMillis() + ms // uptime, like delay() on the main dispatcher
            sleepJob = scope.launch {
                // Republish on a clock so the "N min" label counts down while paused too (publishing otherwise follows playback).
                var left = ms
                while (left > 0) {
                    val step = minOf(left, 30_000L)
                    delay(step)
                    left -= step
                    if (left > 0) publish()
                }
                p.pause(); cancelSleep()
            }
        }
        maybeAutoplay() // turning "End of track" off while on the last item
        publish()
    }

    private fun cancelSleep() {
        sleepJob?.cancel()
        sleepJob = null
        sleepAtEnd = false
        sleepItemId = null
        player?.pauseAtEndOfMediaItems = false
        publish()
    }

    /** Emits once the saved queue is gone from disk, so a widget showing it from there can update. */
    val queueForgotten = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** True when this process has a player (playing, or a restored queue waiting for a tap). */
    val isActive: Boolean get() = player != null

    /** [playFromWidget] for a headset key (no screen to look at): a failed start shows no message. */
    suspend fun playFromMediaKey(action: WidgetAction): Boolean = withContext(Dispatchers.Main.immediate) {
        quietStart = true
        try { playFromWidget(action) } finally { quietStart = false }
    }

    private var quietStart = false

    /** [playFromMediaKey] failed: lets go of a service it brought up without playing. The queue stays, parked. */
    fun abandonFailedStart() {
        val p = player ?: return
        if (BackgroundPlayback.player === p && !wantsToPlay(p.playWhenReady, p.playbackState)) parkForVideo()
    }

    /**
     * A home-screen widget button: restores the saved queue when the process is new, then does [action].
     * False when nothing could be played (no saved queue, or Android refused the service start, see [activate]).
     */
    suspend fun playFromWidget(action: WidgetAction): Boolean = withContext(Dispatchers.Main.immediate) {
        restore()
        val p = player ?: return@withContext false
        var activated = false
        if (restoredPending) {
            val running = activateJob?.takeIf { it.isActive }
            if (running != null) running.join()
            if (restoredPending) {
                if (!activate(fromWidget = true)) return@withContext false
                activated = true
            } else if (action == WidgetAction.TOGGLE) {
                // An in-app tap was already activating: that started playback, toggling again would pause it.
                return@withContext playbackTookHold(p)
            }
            activated = true
            if (action == WidgetAction.TOGGLE) return@withContext playbackTookHold(p) // activating started playback
        }
        if (!ensureService(p)) return@withContext false // the service ended with a swipe: bring it back, or open the app
        when (action) {
            WidgetAction.TOGGLE -> toggle()
            WidgetAction.NEXT -> next()
            WidgetAction.PREVIOUS -> previous()
        }
        !activated || playbackTookHold(p)
    }

    /**
     * After a widget-started activation: playback is really going within ~2 s. A refusal later in the
     * service's foreground start would leave the player idle or paused; then it is paused and false returned.
     */
    private suspend fun playbackTookHold(p: ExoPlayer): Boolean {
        repeat(20) {
            if (player !== p) return false
            if (p.playWhenReady && (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)) return true
            delay(100)
        }
        if (player === p) p.pause()
        return false
    }

    fun toggle() {
        if (restoredPending) { // activating starts playback, so a tap while it does means pause
            if (activating) whenActive { it.pause() } else whenActive { }
            return
        }
        player?.let {
            if (wantsToPlay(it.playWhenReady, it.playbackState)) it.pause()
            else {
                if (!ensureService(it)) return
                youtubeBreaker.reset() // an explicit press: try afresh after the breaker tripped
                val cur = tracks.getOrNull(it.currentMediaItemIndex)
                if (cur?.youtube != null && cur.uri == Uri.EMPTY) {
                    // Never resolved (the breaker stopped it): look it up, then prepare and play in this one press.
                    it.playWhenReady = true
                    scope.launch {
                        val r = applyAhead(cur, it)
                        if (player !== it) return@launch
                        if (tracks.getOrNull(it.currentMediaItemIndex)?.uri != Uri.EMPTY) {
                            if (it.playbackState == Player.STATE_IDLE) it.prepare()
                            it.play()
                        } else {
                            // Nothing to play (offline, blocked, or gone): do not leave the UI showing playing while idle.
                            it.playWhenReady = false
                            if (r === Refresh.Offline) showOffline() // Blocked already said so
                            publish()
                        }
                    }
                    return
                }
                if (it.playbackState == Player.STATE_IDLE) it.prepare() // stopped by an error (kept while offline): try again
                if (it.playbackState == Player.STATE_ENDED) it.seekTo(0) // a finished queue's last track: Play plays it again
                it.play()
            }
        }
    }
    fun next() { whenActive { it.seekToNextMediaItem() } }
    /** Past 3 seconds restarts the track, like every music player. */
    fun previous() = whenActive { p ->
        if (p.currentPosition > p.maxSeekToPreviousPosition) forgetCurrentSpot() // restarts this track
        p.seekToPrevious()
    }
    fun seekTo(ms: Long) {
        if (seekForgetsSpot(ms)) forgetCurrentSpot()
        whenActive { it.seekTo(ms); publish() }
    }
    /** Skips [deltaMs] from the current position, staying inside the track. */
    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        seekTo(skipTarget(p.currentPosition, deltaMs, p.duration))
    }

    /** The user went back to the start of this track on purpose, so a pause within the first seconds must not bring the old spot back. */
    private fun forgetCurrentSpot() {
        val id = player?.let { tracks.getOrNull(it.currentMediaItemIndex)?.resumeId } ?: return
        val profile = owner
        writeResume(profile) { resume.forget(profile, id) }
    }
    fun setShuffle(on: Boolean) { player?.shuffleModeEnabled = on; queueChanged.value++; resolveAhead() }
    fun cycleRepeat() { player?.let { it.repeatMode = repeatFromPlayerMode(it.repeatMode).next().toPlayerMode(); queueChanged.value++; resolveAhead(); maybeAutoplay() } }

    /** Plays [index] of the current queue (tapping "Up next"). */
    fun skipTo(index: Int) = whenActive { it.seekToDefaultPosition(index); it.play() }

    /**
     * Adds [track] to the end of the queue (starts it when nothing is playing or loaded). A track already queued
     * is left where it is. Returns what happened.
     */
    fun enqueue(track: AudioTrack): EnqueueOutcome {
        val p = player
        if (p == null || tracks.isEmpty()) { play(listOf(track), 0); return EnqueueOutcome.STARTED }
        if (trackAlreadyQueued(tracks.map { it.id }, track.id, track.sourceVideoId)) return EnqueueOutcome.ALREADY_QUEUED
        insertKeepingShuffle(p, tracks.size, track, next = false)
        queueChanged.value++
        publish()
        return EnqueueOutcome.ADDED
    }

    /** Adds [track] right after the current item (starts it when nothing is playing). A track already queued is left where it is. */
    fun enqueueNext(track: AudioTrack): EnqueueOutcome {
        val p = player
        if (p == null || tracks.isEmpty()) { play(listOf(track), 0); return EnqueueOutcome.STARTED }
        if (tracks.any { it.id == track.id }) return EnqueueOutcome.ALREADY_QUEUED
        insertKeepingShuffle(p, (p.currentMediaItemIndex + 1).coerceAtMost(tracks.size), track, next = true)
        queueChanged.value++
        publish()
        return EnqueueOutcome.ADDED
    }

    /** Moves the queue entry at [from] to [to]; the player moves the item in place, so what is playing keeps playing. */
    fun moveInQueue(from: Int, to: Int) {
        val p = player ?: return
        if (from == to || from !in tracks.indices || to !in tracks.indices || p.mediaItemCount != tracks.size) return
        tracks = queueMoved(tracks, from, to)
        p.moveMediaItem(from, to)
        queueChanged.value++
        publish()
    }

    /** Takes the entry [id] out of the queue without touching its saved resume spot. */
    fun dequeue(id: String) = removeFromQueue(setOf(id))

    /** Takes out the one entry at [index] (a track queued twice keeps its other copy). */
    fun dequeueAt(index: Int) = removeIndices(listOf(index))

    /** Puts a removed [track] back at queue index [index] (undo); the current item keeps playing. */
    fun restoreToQueue(track: AudioTrack, index: Int) {
        val p = player ?: return
        if (p.mediaItemCount != tracks.size) return
        insertKeepingShuffle(p, restoreIndex(index, tracks.size), track, next = false, beforeAutoplay = false)
        queueChanged.value++
        publish()
    }

    /** Files were deleted: take them out of the queue, moving on if the current one went, and forget where they were left. */
    fun removeTracks(ids: Set<String>) {
        val profile = if (player != null) owner else activeProfile.current
        removeFromQueue(ids)
        writeResume(profile) { resume.forgetAll(profile, ids) } // after any save the removal itself triggered
    }

    private fun removeFromQueue(ids: Set<String>) = removeIndices(tracks.indices.filter { tracks[it].id in ids })

    private fun removeIndices(gone: List<Int>) {
        val p = player ?: return
        if (gone.isEmpty() || gone.any { it !in tracks.indices } || p.mediaItemCount != tracks.size) return
        if (gone.size == tracks.size) { clear(); return }
        val before = p.currentMediaItem?.mediaId
        tracks = tracks.filterIndexed { n, _ -> n !in gone }
        gone.asReversed().forEach { p.removeMediaItem(it) }
        if (p.playbackState == Player.STATE_IDLE && !restoredPending) { p.prepare(); p.play() }
        // The removal's own transition is skipped (it also fires for a new queue), so start the next track where it was left.
        p.currentMediaItem?.mediaId?.takeIf { it != before }?.let { applyResume(it) }
        queueChanged.value++
        publish()
        maybeAutoplay() // top Up next back up (a removed pick is in playedVideos, so it does not return)
    }

    private fun currentDurationMs(p: Player): Long =
        p.duration.takeIf { it != C.TIME_UNSET }
            ?: restoredDurationMs.takeIf { restoredPending && restoredDurationId == tracks.getOrNull(p.currentMediaItemIndex)?.id }
            ?: 0L

    /** Remembers the current track and second for the restore after a restart. */
    /** The second the saved queue keeps; none for a [GUEST]. */
    private fun savedPositionMs(p: Player): Long = if (owner == GUEST) 0L else p.currentPosition

    private fun savePositionNow() {
        val p = player ?: return
        val id = tracks.getOrNull(p.currentMediaItemIndex)?.id ?: return
        val pos = savedPositionMs(p)
        val dur = currentDurationMs(p)
        scope.launch { queueStore.savePosition(id, pos, dur) }
    }

    private fun saveQueueNow() {
        val p = player ?: return
        currentSnapshot(p)?.let { snap -> scope.launch { queueStore.saveQueue(snap) } }
    }

    private fun currentSnapshot(p: ExoPlayer): Snapshot? {
        if (tracks.isEmpty()) return null
        val queue = QueueSnapshot(
            tracks.map { it.toSaved() }, p.shuffleModeEnabled, repeatFromPlayerMode(p.repeatMode), baseSpeed, // not a show's own speed
            shuffleOrder = if (p.shuffleModeEnabled) shuffleOrderOf(p) else null
        )
        val position = SavedPosition(tracks.getOrNull(p.currentMediaItemIndex)?.id, savedPositionMs(p), currentDurationMs(p))
        return Snapshot(queue, position)
    }

    /** The play order with shuffle on, read from the timeline (the player does not expose its ShuffleOrder). */
    private fun shuffleOrderOf(p: Player): List<Int>? {
        val t = p.currentTimeline
        if (t.windowCount != tracks.size) return null
        val order = ArrayList<Int>(t.windowCount)
        var i = t.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && order.size <= t.windowCount) {
            order += i
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return validShuffleOrder(order, t.windowCount)
    }

    private fun AudioTrack.toSaved() = SavedTrack(
        id = id, title = title, artist = artist, local = youtube == null && !isRemoteStream,
        videoId = youtube?.videoId, itag = youtube?.audioItag,
        streamUrl = if (youtube != null || isRemoteStream) uri.toString() else null,
        artworkUrl = if (youtube != null || isRemoteStream) artworkUrl else null,
        artistUrl = artistUrl
    )

    private fun saveCurrent() { saveSpot(); recordCurrent() }

    private fun saveSpot() { player?.let { save(it, it.currentMediaItemIndex, it.currentPosition) } }

    /** Only a track that played this session: a restored queue nobody has started is not history. */
    private fun recordCurrent() { if (restoredPending) return; player?.let { recordHistory(it, it.currentMediaItemIndex, it.currentPosition) } }

    /** Adds the track at [index] to the play history (skipped under 5 s unless [ended]; nothing while history is paused). */
    private fun recordHistory(p: Player, index: Int, positionMs: Long, ended: Boolean = false) {
        if (owner == GUEST) return
        val track = tracks.getOrNull(index) ?: return
        val timeline = p.currentTimeline
        val windowMs = if (index < timeline.windowCount) timeline.getWindow(index, Timeline.Window()).durationMs else C.TIME_UNSET
        val duration = if (windowMs != C.TIME_UNSET) windowMs
            else if (index == p.currentMediaItemIndex) currentDurationMs(p) else 0L
        audioHistoryEntry(owner, track, positionMs, duration, ended, System.currentTimeMillis())?.let {
            val count = pendingCountId == track.id
            if (count) pendingCountId = null
            history.record(it, count)
        }
        if (track.youtube == null) scope.launch { podcastPlayed.markFinished(track.resumeId, positionMs, duration, ended) }
    }

    /** Remembers a long track's spot; a finished track forgets it, a peek leaves an earlier spot alone. */
    private fun save(p: Player, index: Int, positionMs: Long) {
        val id = tracks.getOrNull(index)?.resumeId ?: return
        val duration = if (index < p.currentTimeline.windowCount) p.currentTimeline.getWindow(index, Timeline.Window()).durationMs else C.TIME_UNSET
        if (duration == C.TIME_UNSET || !shouldRemember(duration)) return
        val profile = owner
        when (resumeActionFor(positionMs, duration)) {
            ResumeAction.SAVE -> writeResume(profile) { resume.save(profile, id, positionMs, duration) }
            ResumeAction.FORGET -> writeResume(profile) { resume.forget(profile, id) }
            ResumeAction.KEEP -> Unit
        }
    }

    /** Stops, releases the player and the notification. */
    fun clear() {
        saveCurrent()
        scope.launch { queueStore.forget(); queueForgotten.tryEmit(Unit) } // closing the queue forgets it (a video only parks it, see parkForVideo)
        release()
    }

    /**
     * Before the active profile changes: saves where the queue's owner is, then stops. The queue is shared, so it is
     * kept for [restore], but without the second it was at: that is the owner's. Returns once the writes are done.
     */
    suspend fun stopForProfileSwitch() = withContext(Dispatchers.Main.immediate) {
        playJob?.cancel()
        activateJob?.cancel()
        parkRestoreJob?.join() // a queue parked for a video is still coming back: it must not return after this
        restoreLock.withLock {
            val snap = player?.let { saveCurrent(); currentSnapshot(it) }
            release() // first: the player must not save its second again after the writes below
            if (snap != null) queueStore.saveQueue(snap.copy(position = snap.position.copy(positionMs = 0)))
            // Saved but not restored in this process: the same, on disk.
            else queueStore.load()?.position?.let { queueStore.savePosition(it.curId, 0, it.durationMs) }
        }
        resumeWrites.toList().joinAll()
    }

    /**
     * For a queue started while [stopForProfileSwitch]'s caller was still waiting: the same, without suspending,
     * so that nothing can start between this and the change of profile.
     */
    fun stopLateStart() {
        playJob?.cancel()
        activateJob?.cancel()
        parkRestoreJob?.cancel()
        val p = player ?: return
        saveCurrent()
        val snap = currentSnapshot(p)
        release()
        if (snap != null) scope.launch { queueStore.saveQueue(snap.copy(position = snap.position.copy(positionMs = 0))) }
    }

    /** The locked profile a [GUEST] queue played under was passed: from here on it is that profile's. */
    private fun adoptGuest() {
        if (owner != GUEST) return
        owner = activeProfile.current
        recordCurrent()
        savePositionNow()
    }

    /** Lets go of the player, the service and the queue in memory; what is saved on disk stays as it is. */
    private fun release() {
        recoverJob?.cancel()
        cancelLookups()
        lastTransitionId = null
        handoffId = null
        activateJob?.cancel()
        pendingAction = null
        restoredPending = false
        activating = false
        playing.value = false
        BackgroundPlayback.openIntent = null // only audio sets it; a later video must open itself
        sponsorJob?.cancel(); sponsorId = null; sponsorList = emptyList(); sponsorDone.clear()
        sponsorFailedAt = null; sponsorRetried = false
        owner = activeProfile.current
        val p = player ?: return
        cancelSleep()
        player = null
        if (BackgroundPlayback.player === p) {
            BackgroundPlayback.player = null
            BackgroundPlayback.stop(context)
        }
        evenOutEffect?.release(); evenOutEffect = null
        eqFx?.release(); eqFx = null; EqState.info.value = null
        p.removeListener(listener)
        p.release()
        tracks = emptyList()
        _state.value = AudioState()
    }

    /** A video left playing in the background owns the service; pause it and take over. */
    private fun pauseBackgroundedVideo() {
        val other = BackgroundPlayback.player
        if (other != null && other !== player) {
            other.pause()
            BackgroundPlayback.player = null
            BackgroundPlayback.stop(context)
        }
    }

    private fun publish() {
        val p = player ?: return
        _state.value = AudioState(
            queue = tracks,
            index = p.currentMediaItemIndex,
            isPlaying = activating || wantsToPlay(p.playWhenReady, p.playbackState),
            positionMs = p.currentPosition,
            durationMs = currentDurationMs(p),
            shuffle = p.shuffleModeEnabled,
            repeat = repeatFromPlayerMode(p.repeatMode),
            hasNext = p.hasNextMediaItem(),
            hasPrevious = p.hasPreviousMediaItem(),
            speed = p.playbackParameters.speed,
            sleepLeftMs = if (sleepJob != null) (sleepDeadline - SystemClock.uptimeMillis()).coerceAtLeast(0) else null,
            sleepAtEnd = sleepAtEnd,
            autoplayIds = autoplayIds.filterTo(HashSet()) { id -> tracks.any { it.id == id } },
            autoplayOn = autoplayEnabled,
            chapters = tracks.getOrNull(p.currentMediaItemIndex)?.videoId?.let { chapterCache.get(it) } ?: emptyList(),
            order = if (p.shuffleModeEnabled && p.mediaItemCount == tracks.size) {
                val tl = p.currentTimeline
                playOrder(tracks.size, p.currentMediaItemIndex) { tl.getNextWindowIndex(it, if (p.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF, true) }
            } else tracks.indices.toList()
        )
    }

    private fun AudioTrack.toMediaItem() = MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .apply { if (youtube != null) setTag(YouTubeStreamTag(uri.toString(), hasVideo = false)) }
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(artworkFile?.let { artworkContentUri(context, it, artworkVersion) } ?: artworkUrl?.let { Uri.parse(it) })
                .build()
        )
        .build()
}
