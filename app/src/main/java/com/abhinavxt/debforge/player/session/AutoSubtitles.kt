package com.abhinavxt.debforge.player.session

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.subtitles.OnlineSubtitle
import com.abhinavxt.debforge.data.subtitles.OpenSubtitlesRepository
import com.abhinavxt.debforge.domain.AutoSubsAction
import com.abhinavxt.debforge.domain.AutoSubsRules
import com.abhinavxt.debforge.player.controls.FoundSubtitle
import com.abhinavxt.debforge.domain.ReleaseNameParser
import com.abhinavxt.debforge.domain.SubtitleAutoPick
import com.abhinavxt.debforge.domain.SubtitleLink
import com.abhinavxt.debforge.domain.TextTrackInfo
import com.abhinavxt.debforge.download.SubtitleFetchRules
import com.abhinavxt.debforge.player.OnlineSubtitleLanguages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * When a video starts with no subtitles in the user's language, looks on OpenSubtitles (once per video). An exact
 * match (when the user chose that) is added quietly without being turned on; any other result becomes a row in the
 * Subtitles panel that downloads on tap. Also the shared "save, attach and
 * select" step of the Subtitles panel's online picks.
 */
@OptIn(UnstableApi::class)
internal class AutoSubtitles(private val s: VideoSession) {

    /** A subtitle that was added: [savedUri] is its copy next to the video (null for a stream); [createdFile]: this add made that copy. */
    class Attached(val link: SubtitleLink, val savedUri: Uri?, val createdFile: Boolean)

    private var started = false
    private var searchJob: Job? = null
    private var downloadJob: Job? = null
    /** The found-subtitles row was tapped and is downloading: further taps do nothing. */
    private var pickingFound = false

    fun reset() {
        searchJob?.cancel()
        downloadJob?.cancel()
        pickingFound = false
        started = false
        // The last video's found subtitles must not be offered for the next one.
        s.controls.foundSub = null
    }

    /** After the track choices were applied to a file that just started. [userTurnedSubtitlesOff]: last time they were switched off. */
    fun consider(userTurnedSubtitlesOff: Boolean) {
        if (started) return
        started = true
        searchJob = s.scope.launch {
            // Side-loaded and embedded subtitles can be listed a moment after the first tracks.
            delay(TRACKS_SETTLE_MS)
            val p = s.player ?: return@launch
            val textTracks = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g ->
                (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
                    val f = g.getTrackFormat(i)
                    TextTrackInfo(SubtitleFetchRules.normalizeLanguage(f.language), f.selectionFlags and C.SELECTION_FLAG_FORCED != 0)
                }
            }
            val languages = OnlineSubtitleLanguages.forSetting(s.settings.subtitleLanguageFlow.first(), Locale.getDefault())
            val mode = s.settings.onlineSubsWhenNoneFlow.first()
            val hasKey = s.openSubtitles.enabled.first()
            if (!AutoSubsRules.shouldSearch(mode, hasKey, s.isTv, userTurnedSubtitlesOff, textTracks, languages)) return@launch
            val info = ReleaseNameParser.parse(s.identity?.filename?.takeIf { it.isNotBlank() } ?: s.title)
            val results = try {
                val hash = if (s.youtube != null) null else movieHash()
                s.openSubtitles.search(info, hash, languages)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch // Quietly: nobody asked.
            }
            val pick = SubtitleAutoPick.pick(results, languages, mode, SubtitleAutoPick.Context.PLAYER_START)
            when (val action = AutoSubsRules.decide(pick, isYoutube = s.youtube != null)) {
                // Nothing is downloaded or reloaded: the Subtitles panel lists it, and a tap fetches it.
                is AutoSubsAction.ListEntry -> s.controls.foundSub = FoundSubtitle(action.sub, foundLabel(action.sub))
                is AutoSubsAction.AddQuietly -> download(action.sub)
                AutoSubsAction.None -> Unit
            }
        }
    }

    /** Stops a quiet add still running (the user picked something themselves). */
    fun cancelQuietAdd() {
        downloadJob?.cancel()
    }

    /** The user tapped the found subtitles in the Subtitles panel: download, add and switch to them. */
    fun pickFound() {
        val found = s.controls.foundSub ?: return
        if (pickingFound) return
        pickingFound = true
        downloadJob = s.scope.launch {
            try {
                val file = s.openSubtitles.download(found.sub)
                // attach() drops the row once the track is in; on a failure it stays for another try.
                attach(found.sub, file, resumePlaying = s.player?.playWhenReady == true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OpenSubtitlesRepository.QuotaException) {
                s.showMessage(s.string(R.string.player_subs_quota))
            } catch (e: Exception) {
                s.showMessage(s.string(R.string.player_subs_download_failed))
            } finally {
                pickingFound = false
            }
        }
    }

    private fun foundLabel(sub: OnlineSubtitle): String {
        val language = sub.language?.let { Locale.forLanguageTag(it).displayName.ifBlank { it } }
        return s.string(R.string.player_subs_online_label, language ?: s.string(R.string.player_subtitles))
    }

    private suspend fun movieHash(): String? {
        // Not a child of this search: the panel's search shares the hash.
        val source = s.uri
        return (s.movieHash ?: s.scope.async { s.movieHasher.hashOf(source) }.also { s.movieHash = it }).await()
    }

    /** Downloads [sub] and adds it to the track list. Quietly: nobody asked, so a failure says nothing. */
    private fun download(sub: OnlineSubtitle) {
        downloadJob = s.scope.launch {
            try {
                val file = s.openSubtitles.download(sub)
                if (s.player == null) return@launch
                attach(sub, file, resumePlaying = s.player?.playWhenReady == true, select = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Quota or network: the Subtitles panel's search is still there.
            }
        }
    }

    /**
     * Adds the downloaded [file] for [sub] to the video (saved next to it when it is a downloaded one, so it is found
     * again next time), then reloads at the same second and switches to it. [resumePlaying]: keep playing afterwards.
     * [select]: switch to it (the panel's pick); false adds it to the list only and keeps the current choice.
     */
    suspend fun attach(sub: OnlineSubtitle, file: File, resumePlaying: Boolean, select: Boolean = true): Attached {
        val language = sub.language?.let { Locale.forLanguageTag(it).displayName.ifBlank { it } }
        val label = s.string(R.string.player_subs_online_label, language ?: s.string(R.string.player_subtitles))
        // One online subtitle per label: picking another English one replaces the last.
        var link = SubtitleLink(
            url = Uri.fromFile(file).toString(),
            mimeType = "application/x-subrip",
            language = sub.language?.substringBefore('-'),
            label = label,
            forced = false,
            osFileId = sub.fileId
        )
        // A downloaded video keeps the pick: saved next to it, it is found as a sidecar on the next play. It plays
        // from that copy now too, so its timing key (the file's name) is the same now and then.
        var savedUri: Uri? = null
        var created = false
        val id = s.identity?.itemId
        if (id != null && s.isLocalFile() && s.youtube == null) {
            try {
                val known = s.subtitles.map { it.url }
                val saved = s.subtitleImporter.save(id, "srt", file.readBytes(), link.language)
                val copy = link.copy(url = saved.uri.toString(), osFileId = null)
                s.migrateSubtitleTiming(sub.fileId, copy)
                link = copy
                savedUri = saved.uri
                created = copy.url !in known
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keeps playing from the cache copy.
            }
        }
        s.subtitles = s.subtitles.filterNot { it.label == label || it.url == link.url } + link
        if (s.controls.foundSub?.sub?.fileId == sub.fileId) s.controls.foundSub = null
        if (select) {
            s.pendingTextLabel = label
            s.pendingTextId = null
            s.controls.panel = null
        } else {
            // The reload drops the chosen text track's override: put the same track back (or leave subtitles off).
            val chosen = s.player?.currentTracks?.groups?.firstNotNullOfOrNull { g ->
                if (g.type != C.TRACK_TYPE_TEXT) null
                else (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
            }
            s.pendingTextLabel = chosen?.label
            s.pendingTextId = chosen?.id
            if (chosen == null) {
                // Nothing was on: keep it that way (the reload must not let the new track be picked by language or flag).
                s.player?.let { p ->
                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                }
            }
        }
        s.player?.let { p -> s.reloadMediaItem(p.currentPosition, play = resumePlaying) }
        return Attached(link, savedUri, created)
    }

    private companion object {
        const val TRACKS_SETTLE_MS = 1_500L
    }
}
