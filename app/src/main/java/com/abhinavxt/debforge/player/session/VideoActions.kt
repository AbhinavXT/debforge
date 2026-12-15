package com.abhinavxt.debforge.player.session

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.asImageBitmap
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.SubtitleLink
import com.abhinavxt.debforge.player.OnlineSubtitleLanguages
import com.abhinavxt.debforge.player.controls.ControlsActions
import com.abhinavxt.debforge.player.controls.END_OF_EPISODE
import com.abhinavxt.debforge.player.controls.Fill
import com.abhinavxt.debforge.player.controls.PlaybackSnapshot
import com.abhinavxt.debforge.player.controls.SKIP_INTRO_SECONDS
import com.abhinavxt.debforge.player.controls.TrackChoice
import com.abhinavxt.debforge.player.gestures.GestureMath
import com.abhinavxt.debforge.player.gestures.GestureUiState
import com.abhinavxt.debforge.player.tracks.SubtitleStyle
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The engine's side of the player controls: everything that acts on the player alone. The things that
 * need the screen (back, rotate, fill, picture-in-picture, screenshot, cast, another player, system bars)
 * do nothing here; the host wraps this and supplies them. Also the scrubbing used by the swipe gesture.
 */
@OptIn(UnstableApi::class)
class VideoActions internal constructor(private val s: VideoSession) : ControlsActions {

    private val controls get() = s.controls
    private val gestureUi get() = s.gestureUi
    private val player get() = s.player
    private val trackNames by lazy { androidx.media3.ui.DefaultTrackNameProvider(s.context.resources) }

    // Seek-bar / swipe scrubbing.
    /** Where the current scrub started. */
    var scrubAnchor = 0L
        private set
    private var scrubTarget = 0L
    private var scrubWasPlaying = false
    private var lastScrubSeek = 0L

    override fun snapshot(): PlaybackSnapshot {
        val p = player ?: return PlaybackSnapshot()
        return PlaybackSnapshot(
            isPlaying = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            positionMs = p.currentPosition,
            bufferedMs = p.bufferedPosition,
            durationMs = s.durationOrNull() ?: 0L,
            speed = p.playbackParameters.speed,
            live = p.isCurrentMediaItemLive
        )
    }

    override fun playPause() {
        val p = player ?: return
        when {
            p.playbackState == Player.STATE_ENDED -> { p.seekTo(0); p.play() }
            p.isPlaying -> p.pause()
            else -> p.play()
        }
    }

    override fun seekBy(ms: Long) {
        val p = player ?: return
        p.seekTo(GestureMath.seekTarget(p.currentPosition, ms > 0, (kotlin.math.abs(ms) / 1000).toInt(), s.durationOrNull()))
        s.keepShowing("seek")
        gestureUi.seekTaps = GestureUiState.SeekTaps(ms > 0, (kotlin.math.abs(ms) / 1000).toInt())
        s.hideLater("seek", 600) { gestureUi.seekTaps = null }
    }

    override fun skipIntro() {
        val p = player ?: return
        s.skips.rememberIntro(p.currentPosition)
        seekBy(SKIP_INTRO_SECONDS * 1000L)
    }

    override fun scrubStart() = beginScrub()
    override fun scrubTo(ms: Long) = scrubToTarget(ms)
    override fun scrubEnd() = endScrub(cancel = false)
    override fun next() = s.playNext()
    override fun previous() = s.playPrevious()

    override fun setSubtitleDelay(ms: Long) {
        s.applyDelays(ms, controls.audioDelayMs)
        s.remember { it.copy(subtitleDelayMs = ms.takeIf { d -> d != 0L }) }
    }

    override fun setAudioDelay(ms: Long) {
        s.applyDelays(controls.subtitleDelayMs, ms)
        s.remember { it.copy(audioDelayMs = ms.takeIf { d -> d != 0L }) }
    }

    override fun setNightMode(on: Boolean) {
        controls.nightMode = on
        s.applyNightMode()
        s.scope.launch { s.settings.setNightMode(on) }
    }

    override fun seekTo(ms: Long) {
        player?.seekTo(ms)
        controls.panel = null
    }

    override fun setStats(on: Boolean) = s.setStats(on)

    override fun setSoftwareDecoding(on: Boolean) = s.setSoftwareDecoding(on, save = true)
    override fun playAsAudio() = s.handOffToAudio()

    override fun shareLink(): String? {
        s.youtube?.let { return com.abhinavxt.debforge.domain.ShareLinks.youtube(it.videoId, player?.currentPosition ?: 0L) }
        val id = s.identity ?: return null
        return com.abhinavxt.debforge.domain.ShareLinks.original(id.provider, id.sourceRef, player?.currentPosition ?: 0L)
    }

    private fun resolvableIdentity() = s.identity?.takeIf {
        s.youtube == null && com.abhinavxt.debforge.domain.LinkExport.canResolve(it.provider, it.sourceRef)
    }

    override fun canShare() = shareLink() != null || resolvableIdentity() != null

    override fun share() {
        shareLink()?.let { com.abhinavxt.debforge.ui.shareText(s.context, it); return }
        // A debrid file: its download link is asked of the service now (it is private, so the user picks who gets it).
        val id = resolvableIdentity() ?: return
        s.scope.launch {
            when (val r = s.repository.resolveLink(id.provider, id.sourceRef)) {
                is com.abhinavxt.debforge.domain.DataResult.Success -> com.abhinavxt.debforge.ui.shareText(s.context, r.data.url)
                is com.abhinavxt.debforge.domain.DataResult.Error -> s.showMessage(r.message)
            }
        }
    }

    override fun qualityValue() = s.youtube?.let { "${it.height}p" } ?: s.streamQualityLabel()

    private var qualityJob: kotlinx.coroutines.Job? = null

    override fun loadQuality() {
        val id = s.identity
        qualityJob?.cancel()
        qualityJob = s.scope.launch {
            val options = try {
                if (s.youtube != null) s.refresher.qualityOptions() else s.refresher.streamQualityOptions()
            } catch (e: com.abhinavxt.debforge.data.provider.PlanRestrictedException) {
                if (id == s.identity) controls.panel = null
                android.widget.Toast.makeText(s.context, s.string(com.abhinavxt.debforge.R.string.player_quality_needs_plan), android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            // The video changed or the panel was closed meanwhile: nothing of this belongs to what is on screen now.
            if (id != s.identity || controls.panel != com.abhinavxt.debforge.player.controls.Panel.QUALITY) return@launch
            if (options == null) {
                controls.panel = null
                qualityFailed()
            } else controls.qualityOptions = options
        }
    }

    override fun selectQuality(option: com.abhinavxt.debforge.player.youtube.QualityOption) {
        option.choice?.let { s.refresher.changeQuality(it, ::qualityFailed) }
        option.stream?.let { s.refresher.changeStreamQuality(it, ::qualityFailed) }
    }

    private fun qualityFailed() =
        android.widget.Toast.makeText(s.context, s.string(com.abhinavxt.debforge.R.string.player_quality_failed), android.widget.Toast.LENGTH_SHORT).show()

    // The host's: they need the screen.
    override fun back() = Unit
    override fun openExternal() = Unit
    override fun cast() = Unit
    override fun rotate() = Unit
    override fun setFill(fill: Fill) = Unit
    override fun enterPip() = Unit
    override fun screenshot() = Unit
    override fun onBarsVisible(visible: Boolean) = Unit

    override fun tracks(type: Int): List<TrackChoice> {
        val p = player ?: return emptyList()
        return p.currentTracks.groups.filter { it.type == type }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
                TrackChoice(g.mediaTrackGroup, i, trackNames.getTrackName(g.getTrackFormat(i)), g.isTrackSelected(i))
            }
        }
    }

    override fun syncSubtitle(): com.abhinavxt.debforge.player.controls.SyncSubtitle? {
        val p = player ?: return null
        val id = p.currentTracks.groups.firstNotNullOfOrNull { g ->
            if (g.type != C.TRACK_TYPE_TEXT) null
            else (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).id }
        } ?: return null
        val key = com.abhinavxt.debforge.player.subtitles.timingKeyOfTrackId(id) ?: return null
        val timing = s.timingStoreLookup(key) ?: com.abhinavxt.debforge.player.subtitles.SubtitleTiming.IDENTITY
        return com.abhinavxt.debforge.player.controls.SyncSubtitle(key, timing)
    }

    override fun syncCues(key: String) = s.cueBook.cues(key)

    private var syncWasPlaying = false

    override fun beginSyncPick() {
        val p = player ?: return
        syncWasPlaying = p.isPlaying || (p.playWhenReady && p.playbackState != Player.STATE_ENDED)
        p.pause()
    }

    override fun endSyncPick() {
        val p = player ?: return
        if (syncWasPlaying) p.play()
        syncWasPlaying = false
    }

    override fun applySyncTiming(key: String, timing: com.abhinavxt.debforge.player.subtitles.SubtitleTiming) =
        s.applySubtitleTiming(key, timing)

    override fun showSyncMessage(text: String) = s.showMessage(text)

    private var autoSyncJob: kotlinx.coroutines.Job? = null

    override fun autoSyncAvailable() = s.isLocalFile() && syncSubtitle() != null

    /**
     * Playback is left alone while the sound is read (it is a background-priority thread, and the user may want to
     * keep watching); applying the result reloads the file, which pauses at the same second as any sync tool does.
     */
    override fun startAutoSync(key: String) {
        if (autoSyncJob?.isActive == true || !s.isLocalFile()) return
        val cues = s.cueBook.cues(key).map { com.abhinavxt.debforge.player.subtitles.CueSpan(it.startMs, it.endMs) }
        val language = player?.currentTracks?.groups?.firstNotNullOfOrNull { g ->
            if (g.type != C.TRACK_TYPE_AUDIO) null
            else (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language }
        }
        val scanner = com.abhinavxt.debforge.player.subtitles.AudioSpeechScanner(s.context)
        autoSyncJob = s.scope.launch {
            try {
                val outcome = com.abhinavxt.debforge.player.subtitles.AutoSync.run(
                    scan = { progress -> scanner.scan(s.uri, language, progress) },
                    cues = cues,
                    onState = { controls.autoSync = it },
                )
                when (outcome) {
                    is com.abhinavxt.debforge.player.subtitles.AutoSyncOutcome.Synced -> {
                        // The subtitle may have been switched while listening.
                        if (syncSubtitle()?.key == key) {
                            val unit = s.string(R.string.player_sync_value, "\u0000")
                            val text = com.abhinavxt.debforge.player.controls.correctionText(
                                com.abhinavxt.debforge.player.controls.SyncMath.summary(outcome.timing, 0, player?.currentPosition ?: 0)
                            ) { unit.replace("\u0000", it) } ?: unit.replace("\u0000", "+0.0")
                            s.applySubtitleTiming(key, outcome.timing)
                            s.showMessage(s.string(R.string.player_sync_auto_done, text))
                        }
                    }
                    com.abhinavxt.debforge.player.subtitles.AutoSyncOutcome.NoMatch -> s.showMessage(s.string(R.string.player_sync_auto_no_match))
                    com.abhinavxt.debforge.player.subtitles.AutoSyncOutcome.NoDecoder -> s.showMessage(s.string(R.string.player_sync_auto_no_decoder))
                    com.abhinavxt.debforge.player.subtitles.AutoSyncOutcome.Failed -> s.showMessage(s.string(R.string.player_sync_auto_failed))
                }
            } finally {
                controls.autoSync = com.abhinavxt.debforge.player.subtitles.AutoSyncState.Idle
            }
        }
    }

    override fun cancelAutoSync() {
        autoSyncJob?.cancel()
    }

    override fun selectTrack(type: Int, choice: TrackChoice?) {
        val p = player ?: return
        val params = p.trackSelectionParameters.buildUpon()
        if (choice == null) {
            params.setTrackTypeDisabled(type, true)
        } else {
            params.setTrackTypeDisabled(type, false)
                .setOverrideForType(androidx.media3.common.TrackSelectionOverride(choice.group, choice.index))
        }
        p.trackSelectionParameters = params.build()
        controls.panel = null
        // Next time (and every episode of this show): the same choice.
        val f = choice?.let { it.group.getFormat(it.index) }
        if (type == C.TRACK_TYPE_AUDIO && f != null) {
            s.remember { it.copy(audioLanguage = f.language, audioLabel = f.label) }
        } else if (type == C.TRACK_TYPE_TEXT) {
            s.remember { it.copy(textOff = f == null, textLanguage = f?.language, textLabel = f?.label) }
        }
    }

    override fun searchOnlineSubtitles(anyLanguage: Boolean) = searchOnline(anyLanguage)

    override fun pickOnlineSubtitle(sub: com.abhinavxt.debforge.data.subtitles.OnlineSubtitle) = pickOnline(sub)

    override fun pickFoundSubtitle() = s.autoSubs.pickFound()

    override fun refreshOnlineSubs() {
        s.scope.launch { s.refreshOnlineSubs() }
    }

    /** Copies the picked file next to the video (or into app storage), then reloads at the same second and switches to it. */
    override fun addSubtitleFile(uri: Uri) {
        val id = s.identity?.itemId ?: return
        if (!s.subtitleFileAllowed()) return
        s.scope.launch {
            val added = try {
                s.subtitleImporter.add(id, uri)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.abhinavxt.debforge.download.SubtitleImporter.Problem) {
                toast(s.string(e.reason))
                return@launch
            } catch (e: Exception) {
                toast(s.string(R.string.player_subs_file_failed))
                return@launch
            }
            val (language, forced, sdh) = com.abhinavxt.debforge.domain.Subtitles.describe(added.name)
            val ext = added.name.substringAfterLast('.').lowercase()
            val found = com.abhinavxt.debforge.domain.Subtitles.Found(
                item = com.abhinavxt.debforge.domain.Subtitles.sidecarItem(added.name, added.uri.toString(), "added"),
                mimeType = com.abhinavxt.debforge.domain.Subtitles.MIME_TYPES.getValue(ext),
                language = language, forced = forced, sdh = sdh
            )
            var link = s.subtitleResolver.resolve(listOf(found)).firstOrNull() ?: run {
                toast(s.string(R.string.player_subs_file_failed))
                return@launch
            }
            // The track is picked by its label: keep it different from the ones already listed.
            if (s.subtitles.any { it.label == link.label && it.url != link.url }) {
                link = link.copy(label = added.name.substringBeforeLast('.'))
            }
            s.subtitles = s.subtitles.filterNot { it.url == link.url } + link
            s.pendingTextLabel = link.label
            // The id also covers a pick identical to a sidecar already listed: that track is selected.
            s.pendingTextId = s.timingKey(link)
            controls.panel = null
            s.player?.let { p -> s.reloadMediaItem(p.currentPosition, play = p.playWhenReady) }
        }
    }

    private fun toast(text: String) {
        android.widget.Toast.makeText(s.context, text, android.widget.Toast.LENGTH_SHORT).show()
    }

    override fun setSpeed(speed: Float) {
        player?.setPlaybackSpeed(speed)
        controls.panel = null
        s.remember { it.copy(speed = speed.takeIf { sp -> sp != 1f }) }
    }

    override fun setSleep(minutes: Int?) {
        s.sleepJob?.cancel()
        controls.sleepEndsAt = 0L
        controls.sleepAtEnd = false
        controls.panel = null
        when (minutes) {
            null -> Unit
            END_OF_EPISODE -> controls.sleepAtEnd = true
            else -> {
                val ms = minutes * 60_000L
                controls.sleepEndsAt = android.os.SystemClock.elapsedRealtime() + ms
                s.sleepJob = s.scope.launch {
                    delay(ms)
                    s.sleepNow()
                }
            }
        }
        if (minutes != null) {
            s.showMessage(
                if (minutes == END_OF_EPISODE) s.string(R.string.player_sleep_end)
                else s.context.resources.getQuantityString(R.plurals.player_sleep_in_n, minutes, minutes)
            )
        }
    }

    override fun abLoop() {
        val p = player ?: return
        val pos = p.currentPosition
        val a = controls.loopA
        when {
            a == null -> {
                controls.loopA = pos
                s.showMessage("A  " + GestureMath.time(pos))
            }
            controls.loopB == null -> {
                if (pos <= a + MIN_LOOP_MS) return // B must come after A
                controls.loopB = pos
                startLoop()
                p.seekTo(a)
                s.showMessage("A–B  " + GestureMath.time(a) + " – " + GestureMath.time(pos))
            }
            else -> clearLoop()
        }
        controls.panel = null
    }

    override fun setBackground(on: Boolean) {
        controls.background = on
        s.scope.launch { s.settings.setPlayerBackground(on) }
    }

    override fun setSubtitleStyle(style: SubtitleStyle) {
        controls.subStyle = style
        s.applySubtitleStyle()
        s.scope.launch { s.settings.setSubtitleStyle(style.encode()) }
    }

    override fun setShowRemaining(show: Boolean) {
        controls.showRemaining = show
        s.scope.launch { s.settings.setPlayerShowRemaining(show) }
    }

    internal fun startLoop() {
        val p = player ?: return
        val a = controls.loopA ?: return
        val b = controls.loopB ?: return
        s.loopMessage?.cancel()
        s.loopMessage = p.createMessage { _, _ -> s.player?.seekTo(a) }
            .setPosition(b)
            .setLooper(android.os.Looper.getMainLooper())
            .setDeleteAfterDelivery(false)
            .send()
    }

    internal fun clearLoop() {
        s.loopMessage?.cancel()
        s.loopMessage = null
        controls.loopA = null
        controls.loopB = null
    }

    // --- scrubbing --------------------------------------------------------------------

    /** Start dragging through the video (swipe or seek bar): pause, fast keyframe seeks. */
    fun beginScrub() {
        val p = player ?: return
        scrubAnchor = p.currentPosition
        scrubTarget = scrubAnchor
        scrubWasPlaying = p.isPlaying
        p.pause()
        // Nearest keyframe while dragging: fast, even on a stream.
        p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
        s.keepShowing("scrub")
    }

    fun scrubToTarget(target: Long) {
        val p = player ?: return
        scrubTarget = target
        gestureUi.scrub = GestureUiState.Scrub(target, target - scrubAnchor)
        val previews = previewsOn()
        if (previews) requestPreview(target)
        // A stream with previews: the frame shows where it'd land, and the
        // video jumps once, on release (no re-buffering at every move).
        if (previews && !s.isLocalFile()) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastScrubSeek >= SCRUB_SEEK_EVERY_MS) {
            lastScrubSeek = now
            p.seekTo(target)
        }
    }

    /** Land exactly where the finger stopped ([cancel]: where it started) and play on. */
    fun endScrub(cancel: Boolean) {
        val p = player ?: return
        p.setSeekParameters(androidx.media3.exoplayer.SeekParameters.DEFAULT)
        p.seekTo(if (cancel) scrubAnchor else scrubTarget)
        if (scrubWasPlaying) p.play()
        s.previewJob?.cancel()
        s.hideLater("scrub", 400) {
            gestureUi.scrub = null
            gestureUi.scrubPreview = null
        }
    }

    /** Previews for this file: downloaded ones always, streams if Settings allow, and only while they work. */
    private fun previewsOn() = s.youtube == null && (s.isLocalFile() || s.streamPreviews) && !s.thumbnails.failed

    /** The frame at [target] for the scrub bubble; a newer request replaces an older one. */
    private fun requestPreview(target: Long) {
        val duration = s.durationOrNull() ?: return
        val source = s.uri
        s.previewJob?.cancel()
        s.previewJob = s.scope.launch {
            val frame = s.thumbnails.frame(source, target, duration)
            if (gestureUi.scrub != null) gestureUi.scrubPreview = frame?.asImageBitmap()
        }
    }

    // --- online subtitles -------------------------------------------------------------

    /**
     * Searches OpenSubtitles for this file: by its hash (exact timing) and
     * name, in the subtitle language from Settings (else the phone's), or
     * in any language.
     */
    private fun searchOnline(anyLanguage: Boolean) {
        s.onlineSubsJob?.cancel()
        controls.onlineSubs = com.abhinavxt.debforge.player.controls.OnlineSubs.Searching
        val info = com.abhinavxt.debforge.domain.ReleaseNameParser.parse(s.identity?.filename?.takeIf { it.isNotBlank() } ?: s.title)
        val source = s.uri
        s.onlineSubsJob = s.scope.launch {
            val languages = if (anyLanguage) emptyList() else OnlineSubtitleLanguages.forSetting(
                s.settings.subtitleLanguageFlow.first(), java.util.Locale.getDefault()
            )
            controls.onlineSubs = try {
                // Not a child of this search: switching language mid-search mustn't cancel the shared hash.
                val hash = if (s.youtube != null) null else (s.movieHash ?: s.scope.async { s.movieHasher.hashOf(source) }.also { s.movieHash = it }).await()
                com.abhinavxt.debforge.player.controls.OnlineSubs.Results(s.openSubtitles.search(info, hash, languages), anyLanguage)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.abhinavxt.debforge.player.controls.OnlineSubs.Failed(R.string.player_subs_search_failed, anyLanguage)
            }
        }
    }

    /** Downloads [sub], adds it to the file (reloaded at the same second) and switches to it. */
    private fun pickOnline(sub: com.abhinavxt.debforge.data.subtitles.OnlineSubtitle) {
        val results = controls.onlineSubs as? com.abhinavxt.debforge.player.controls.OnlineSubs.Results ?: return
        s.autoSubs.cancelQuietAdd()
        controls.onlineSubs = com.abhinavxt.debforge.player.controls.OnlineSubs.Downloading(results.subs, results.anyLanguage, sub.fileId)
        s.onlineSubsJob = s.scope.launch {
            val file = try {
                s.openSubtitles.download(sub)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.abhinavxt.debforge.data.subtitles.OpenSubtitlesRepository.QuotaException) {
                controls.onlineSubs = com.abhinavxt.debforge.player.controls.OnlineSubs.Failed(R.string.player_subs_quota, results.anyLanguage)
                return@launch
            } catch (e: Exception) {
                controls.onlineSubs = results
                s.showMessage(s.string(R.string.player_subs_download_failed))
                return@launch
            }
            controls.onlineSubs = results
            s.autoSubs.attach(sub, file, resumePlaying = false)
        }
    }

    private companion object {
        /** While scrubbing, seek at most this often (streams can't keep up with every move). */
        const val SCRUB_SEEK_EVERY_MS = 120L
        /** The shortest A-B loop. */
        const val MIN_LOOP_MS = 1_000L
    }
}
