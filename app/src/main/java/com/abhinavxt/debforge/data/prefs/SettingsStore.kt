package com.abhinavxt.debforge.data.prefs

import com.abhinavxt.debforge.data.podcast.ShowPrefs
import com.abhinavxt.debforge.data.profile.ActiveProfile
import com.abhinavxt.debforge.data.profile.profileKey
import com.abhinavxt.debforge.data.profile.removeProfileKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import com.abhinavxt.debforge.data.podcast.ShowPrefsCodec
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.abhinavxt.debforge.data.update.InstallSource
import com.abhinavxt.debforge.domain.ChannelSort
import com.abhinavxt.debforge.domain.DefaultQuality
import com.abhinavxt.debforge.domain.GridSize
import com.abhinavxt.debforge.domain.OnlineSubsWhenNone
import com.abhinavxt.debforge.domain.ReleasePrefs
import com.abhinavxt.debforge.domain.SearchQuality
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.domain.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.settingsDataStore by preferencesDataStore(name = "debforge_settings")

/**
 * App settings. The download folder is a folder picked with the system
 * picker (a SAF tree URI) or a path inside the app's own storage; see
 * [com.abhinavxt.debforge.download.StorageAccess].
 */
@Singleton
class SettingsStore @Inject constructor(
    private val context: Context,
    private val active: ActiveProfile
) {
    private val keyDownloadDir = stringPreferencesKey("download_dir")
    private val keySortOrder = intPreferencesKey("sort_order")
    private val keyMediaSortAudio = stringPreferencesKey("media_sort_audio")
    private val keyMediaSortVideo = stringPreferencesKey("media_sort_video")
    private val keyThemeMode = intPreferencesKey("theme_mode")
    private val keyDynamicColor = booleanPreferencesKey("dynamic_color")
    private val keyTmdbKey = stringPreferencesKey("tmdb_api_key")
    private val keyPosterView = booleanPreferencesKey("poster_view")
    private val keyYtPlaylistAudioOnly = booleanPreferencesKey("yt_playlist_audio_only")
    private val keyYtPlaylistFolder = booleanPreferencesKey("yt_playlist_folder")
    private val keyOrganize = booleanPreferencesKey("organize_library")
    private val keyWifiOnly = booleanPreferencesKey("wifi_only")
    private val keyChargingOnly = booleanPreferencesKey("charging_only")
    private val keyScheduleOn = booleanPreferencesKey("schedule_enabled")
    private val keyScheduleStart = intPreferencesKey("schedule_start_hour")
    private val keyScheduleEnd = intPreferencesKey("schedule_end_hour")
    private val keySpeedLimit = intPreferencesKey("speed_limit_kbps")
    private val keyAutoUpdate = booleanPreferencesKey("auto_update_check")
    private val keyDismissedUpdate = stringPreferencesKey("dismissed_update_tag")
    private val keyPosterPromptDismissed = booleanPreferencesKey("poster_prompt_dismissed")
    private val keyRemoveAfter = booleanPreferencesKey("remove_after_download")
    private val keyAppTheme = stringPreferencesKey("app_theme")
    private val keyPureBlack = booleanPreferencesKey("pure_black")
    private val keyAppLock = booleanPreferencesKey("app_lock")
    private val keyAppLockTimeout = androidx.datastore.preferences.core.intPreferencesKey("app_lock_timeout_s")
    private val keyShowExtras = booleanPreferencesKey("show_extra_files")
    private val keyNotifyCloudReady = booleanPreferencesKey("notify_cloud_ready")
    private val keyAutoDeleteDays = intPreferencesKey("auto_delete_days")
    private val keyExpiryReminder = intPreferencesKey("expiry_reminder_days")
    private val keyInternalPlayer = booleanPreferencesKey("internal_player")
    private val keyAutoplayNext = booleanPreferencesKey("autoplay_next")
    private val keyPip = booleanPreferencesKey("picture_in_picture")
    private val keyVideoFullScreen = booleanPreferencesKey("video_full_screen")
    private val keyAutoSkipIntro = booleanPreferencesKey("auto_skip_intro")
    private val keyYouTubeAutoplay = booleanPreferencesKey("youtube_autoplay")
    private val keyChannelSort = stringPreferencesKey("yt_channel_list_sort")
    private val keyShowTrending = booleanPreferencesKey("show_trending")
    private val keyShowNewFeed = booleanPreferencesKey("show_new_feed")
    private val keySponsorBlock = booleanPreferencesKey("sponsorblock_enabled")
    private val keySponsorCategories = stringPreferencesKey("sponsorblock_categories")
    private val keyEvenOutVolume = booleanPreferencesKey("audio_even_out_volume")
    private val keyVoiceBoost = booleanPreferencesKey("audio_voice_boost")
    private val keyShowPrefs = stringPreferencesKey("podcast_show_prefs")
    private val keyEqEnabled = booleanPreferencesKey("audio_eq_enabled")
    private val keyEqPreset = intPreferencesKey("audio_eq_preset")
    private val keyEqLevels = stringPreferencesKey("audio_eq_levels")
    private val keyEqBass = intPreferencesKey("audio_eq_bass")
    private val keyEqPresetName = stringPreferencesKey("audio_eq_preset_name")
    private val keyNightMode = booleanPreferencesKey("player_night_mode")
    private val keyStreamPreviews = booleanPreferencesKey("player_stream_previews")
    private val keyPlayerArtColor = booleanPreferencesKey("player_art_color")
    private val keyContinueHidden = stringSetPreferencesKey("continue_hidden")
    private val keyHistoryPaused =booleanPreferencesKey("history_paused")
    private val keyStorageLimitGb = intPreferencesKey("storage_limit_gb")
    private val keyAudioSkipSeconds = intPreferencesKey("audio_skip_seconds")
    private val keyNotificationButtons = stringPreferencesKey("audio_notification_buttons")
    private val keyKeepPlayingSwiped = booleanPreferencesKey("audio_keep_playing_swiped")
    private val keyAddOnlyIfCached = booleanPreferencesKey("add_only_if_cached")
    private val keyFadeSeconds = intPreferencesKey("audio_fade_seconds")
    private val keySkipSilence = booleanPreferencesKey("audio_skip_silence")
    private val keyPlayerGestures = booleanPreferencesKey("player_gestures")
    private val keyPlayerShowRemaining = booleanPreferencesKey("player_show_remaining")
    private val keyAudioLanguage = stringPreferencesKey("player_audio_language")
    private val keySubtitleLanguage = stringPreferencesKey("player_subtitle_language")
    private val keySubtitleStyle = stringPreferencesKey("player_subtitle_style")
    private val keyPlayerBackground = booleanPreferencesKey("player_background")
    private val keyClipboardOffer = booleanPreferencesKey("clipboard_offer")
    private val keyReleaseAvoid = stringPreferencesKey("release_avoid")
    private val keyReleasePrefer = stringPreferencesKey("release_prefer")
    private val keyWatchlistAutoAdd = booleanPreferencesKey("watchlist_auto_add")
    private val keyWatchlistMinQuality = stringPreferencesKey("watchlist_min_quality")
    private val keyWatchlistMaxGb = intPreferencesKey("watchlist_max_size_gb")
    private val keyClipboardSeen = androidx.datastore.preferences.core.longPreferencesKey("clipboard_seen_at")
    private val keyYouTubeQuality = stringPreferencesKey("youtube_default_quality")
    private val keyAdBlock = booleanPreferencesKey("browser_adblock")
    private val keyOnlineSubsWhenNone = stringPreferencesKey("online_subs_when_none")
    private val keyHidePlayedEpisodes = booleanPreferencesKey("hide_played_episodes")
    private val keyFetchSubsOnDownload = booleanPreferencesKey("fetch_subs_on_download")
    private val keyAdBlockOffSites = stringPreferencesKey("browser_adblock_off_sites")
    private val keyGridSize = stringPreferencesKey("grid_size")
    private val keyHomeRowsHidden = stringPreferencesKey("home_rows_hidden")
    private val keyTabs = stringPreferencesKey("bottom_tabs")
    private val keyStartTab = stringPreferencesKey("start_tab")

    private val keyImportLocal = booleanPreferencesKey("import_local_files")

    /** Show audio and video already in the download folder in Media. */
    val importLocalFilesFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyImportLocal] ?: true }
    suspend fun setImportLocalFiles(v: Boolean) = context.settingsDataStore.edit { it[keyImportLocal] = v }

    /** Blank until the user chooses a folder. */
    val downloadDirFlow: Flow<String> = context.settingsDataStore.data
        .map { it[keyDownloadDir] ?: DEFAULT_DOWNLOAD_DIR }

    val sortOrderFlow: Flow<SortOrder> = context.settingsDataStore.data
        .map { prefs ->
            val ordinal = prefs[keySortOrder] ?: SortOrder.DATE_DESC.ordinal
            SortOrder.entries.getOrElse(ordinal) { SortOrder.DATE_DESC }
        }

    /** Sort order of the Media tab's Audio and Videos sections, each remembered on its own. */
    val mediaSortAudioFlow: Flow<SortOrder> = context.settingsDataStore.data.map { sortByName(it[keyMediaSortAudio]) }
    val mediaSortVideoFlow: Flow<SortOrder> = context.settingsDataStore.data.map { sortByName(it[keyMediaSortVideo]) }
    suspend fun setMediaSortAudio(v: SortOrder) = context.settingsDataStore.edit { it[keyMediaSortAudio] = v.name }
    suspend fun setMediaSortVideo(v: SortOrder) = context.settingsDataStore.edit { it[keyMediaSortVideo] = v.name }

    private fun sortByName(name: String?) = SortOrder.entries.firstOrNull { it.name == name } ?: SortOrder.DATE_DESC

    val themeModeFlow: Flow<ThemeMode> = context.settingsDataStore.data
        .map { prefs ->
            val ordinal = prefs[keyThemeMode] ?: ThemeMode.SYSTEM.ordinal
            ThemeMode.entries.getOrElse(ordinal) { ThemeMode.SYSTEM }
        }

    /** Material You (wallpaper) colours on Android 12+. Off by default: the app's own themes lead. */
    val dynamicColorFlow: Flow<Boolean> = context.settingsDataStore.data
        .map { it[keyDynamicColor] ?: false }

    /** User-supplied TMDB key; blank = fall back to the build-time key (if any). */
    val tmdbKeyFlow: Flow<String> = context.settingsDataStore.data
        // Encrypted at rest like service tokens; unreadable (e.g. restored
        // from backup on another device) reads as empty.
        .map { prefs -> prefs[keyTmdbKey]?.let(TokenCipher::decrypt).orEmpty() }
        .flowOn(Dispatchers.Default) // Keystore decrypt: never on Main

    /** Browse opens in poster view. On by default. */
    val posterViewFlow: Flow<Boolean> = context.settingsDataStore.data
        .map { it[keyPosterView] ?: true }

    /** Save into Shows/<Title>/Season NN and Movies/<Title (Year)> (Plex/Jellyfin layout). */
    val organizeLibraryFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyOrganize] ?: false }

    /**
     * Show torrent extras (release-group .txt/.nfo, covers, samples) in the
     * library and include them in auto-downloads. Off by default.
     */
    val showExtraFilesFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyShowExtras] ?: false }

    /** Notify when the service finishes a download that is not set to auto-download. On by default. */
    val notifyCloudReadyFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyNotifyCloudReady] ?: true }
    suspend fun setNotifyCloudReady(v: Boolean) = context.settingsDataStore.edit { it[keyNotifyCloudReady] = v }

    /** Add dialog: on TorBox, add only what is already cached. Off by default. */
    val addOnlyIfCachedFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyAddOnlyIfCached] ?: false }
    suspend fun setAddOnlyIfCached(v: Boolean) = context.settingsDataStore.edit { it[keyAddOnlyIfCached] = v }

    /** Library poster size. Medium (the original size) by default. */
    val gridSizeFlow: Flow<GridSize> = context.settingsDataStore.data.map { GridSize.fromName(it[keyGridSize]) }
    suspend fun setGridSize(v: GridSize) = context.settingsDataStore.edit { it[keyGridSize] = v.name }

    /** Home tab rows the user turned off ([com.abhinavxt.debforge.ui.homepage.HomeRow.key]s, comma separated). All shown by default. */
    val homeRowsHiddenFlow: Flow<String> = context.settingsDataStore.data.map { it[keyHomeRowsHidden].orEmpty() }
    suspend fun setHomeRowsHidden(v: String) = context.settingsDataStore.edit { it[keyHomeRowsHidden] = v }

    /** The bottom bar's tab keys, comma separated; null until the user customises it (see ui.home.TabConfig). */
    val tabsFlow: Flow<String?> = context.settingsDataStore.data.map { it[keyTabs] }
    suspend fun setTabs(v: String) = context.settingsDataStore.edit { it[keyTabs] = v }

    /** The tab the app opens on ([com.abhinavxt.debforge.ui.home.TabConfig.AUTO] or a tab key); null = automatic. */
    val startTabFlow: Flow<String?> = context.settingsDataStore.data.map { it[keyStartTab] }
    suspend fun setStartTab(v: String) = context.settingsDataStore.edit { it[keyStartTab] = v }

    /** Offer a magnet / .torrent link found on the clipboard when the app opens. On by default. */
    val clipboardOfferFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyClipboardOffer] ?: true }
    suspend fun setClipboardOffer(v: Boolean) = context.settingsDataStore.edit { it[keyClipboardOffer] = v }

    /** YouTube tab: the quality the preview preselects. */
    val youTubeQualityFlow: Flow<DefaultQuality> = context.settingsDataStore.data.map { p ->
        DefaultQuality.entries.firstOrNull { it.name == p[keyYouTubeQuality] } ?: DefaultQuality.ASK
    }
    suspend fun setYouTubeQuality(v: DefaultQuality) = context.settingsDataStore.edit { it[keyYouTubeQuality] = v.name }

    /** YouTube playlists: download audio only. On unless set, when the default quality is audio. */
    val youTubePlaylistAudioOnlyFlow: Flow<Boolean> = context.settingsDataStore.data.map { p ->
        p[keyYtPlaylistAudioOnly] ?: (p[keyYouTubeQuality] == DefaultQuality.AUDIO.name)
    }
    suspend fun setYouTubePlaylistAudioOnly(v: Boolean) = context.settingsDataStore.edit { it[keyYtPlaylistAudioOnly] = v }

    /** YouTube playlists: put the files in a folder named after the playlist, numbered. One switch. On by default. */
    val youTubePlaylistFolderFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyYtPlaylistFolder] ?: true }
    suspend fun setYouTubePlaylistFolder(v: Boolean) = context.settingsDataStore.edit { it[keyYtPlaylistFolder] = v }

    /** Player: what to do about OpenSubtitles when the file has no subtitles in the user's language. */
    val onlineSubsWhenNoneFlow: Flow<OnlineSubsWhenNone> = context.settingsDataStore.data.map { p ->
        OnlineSubsWhenNone.entries.firstOrNull { it.name == p[keyOnlineSubsWhenNone] } ?: OnlineSubsWhenNone.ASK
    }
    suspend fun setOnlineSubsWhenNone(v: OnlineSubsWhenNone) = context.settingsDataStore.edit { it[keyOnlineSubsWhenNone] = v.name }

    /** Fetch a subtitle from OpenSubtitles when a download finishes. Off by default (uses the daily allowance). */
    val fetchSubsOnDownloadFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyFetchSubsOnDownload] ?: false }
    suspend fun setFetchSubsOnDownload(v: Boolean) = context.settingsDataStore.edit { it[keyFetchSubsOnDownload] = v }

    /** Podcasts: hide episodes already played. */
    val hidePlayedEpisodesFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyHidePlayedEpisodes] ?: false }
    suspend fun setHidePlayedEpisodes(v: Boolean) = context.settingsDataStore.edit { it[keyHidePlayedEpisodes] = v }

    /** Browser tab: block ads and trackers with uBlock Origin's default filter lists. On by default. */
    val adBlockFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyAdBlock] ?: true }
    suspend fun setAdBlock(v: Boolean) = context.settingsDataStore.edit { it[keyAdBlock] = v }

    /** Sites ("example.com", subdomains included) the browser doesn't block ads on. */
    val adBlockOffSitesFlow: Flow<Set<String>> = context.settingsDataStore.data.map { p ->
        p[keyAdBlockOffSites].orEmpty().lines().filter { it.isNotBlank() }.toSet()
    }
    suspend fun setAdBlockOnSite(site: String, on: Boolean) = context.settingsDataStore.edit { p ->
        val sites = p[keyAdBlockOffSites].orEmpty().lines().filter { it.isNotBlank() }.toMutableSet()
        if (on) sites -= site else sites += site
        p[keyAdBlockOffSites] = sites.sorted().joinToString("\n")
    }

    /** Browser tabs kept across restarts: the normal tabs' URLs joined by newlines, and which one was showing. */
    suspend fun browserTabs(): Pair<String, Int> = context.settingsDataStore.data.first().let {
        (it[stringPreferencesKey("browser_tabs")] ?: "") to (it[intPreferencesKey("browser_tab_current")] ?: 0)
    }
    suspend fun setBrowserTabs(urls: String, current: Int) = context.settingsDataStore.edit {
        it[stringPreferencesKey("browser_tabs")] = urls
        it[intPreferencesKey("browser_tab_current")] = current
    }

    /** Timestamp of the last clip looked at, so each copy is offered once. Per device. */
    val clipboardSeenFlow: Flow<Long> = context.settingsDataStore.data.map { it[keyClipboardSeen] ?: 0L }
    suspend fun setClipboardSeen(at: Long) = context.settingsDataStore.edit { it[keyClipboardSeen] = at }

    /**
     * Delete files DebForge downloaded this many days after they finished;
     * 0 = never (default). Only files still listed under Downloads.
     */
    val expiryReminderDaysFlow: Flow<Int> = context.settingsDataStore.data.map { it[keyExpiryReminder] ?: com.abhinavxt.debforge.domain.ExpiryReminder.DEFAULT_DAYS }
    suspend fun setExpiryReminderDays(days: Int) = context.settingsDataStore.edit { it[keyExpiryReminder] = days.coerceAtLeast(0) }
    /** The premium expiry already announced for [id]; not backed up (a new phone may warn once more). */
    suspend fun expiryNotified(id: com.abhinavxt.debforge.domain.ProviderId): String? =
        context.settingsDataStore.data.first()[stringPreferencesKey("expiry_notified_${id.name}")]
    suspend fun setExpiryNotified(id: com.abhinavxt.debforge.domain.ProviderId, until: String) {
        context.settingsDataStore.edit { it[stringPreferencesKey("expiry_notified_${id.name}")] = until }
    }

    val autoDeleteDaysFlow: Flow<Int> = context.settingsDataStore.data.map { it[keyAutoDeleteDays] ?: 0 }
    suspend fun setAutoDeleteDays(days: Int) = context.settingsDataStore.edit { it[keyAutoDeleteDays] = days.coerceAtLeast(0) }

    /** Play in DebForge's own player (default) rather than VLC & co. */
    val internalPlayerFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyInternalPlayer] ?: true }
    suspend fun setInternalPlayer(v: Boolean) = context.settingsDataStore.edit { it[keyInternalPlayer] = v }

    /** Next episode starts by itself after the countdown. On by default. */
    val autoplayNextFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyAutoplayNext] ?: true }
    suspend fun setAutoplayNext(v: Boolean) = context.settingsDataStore.edit { it[keyAutoplayNext] = v }

    /** Leaving the player while a video plays keeps it in a floating window. On by default. */
    val pipFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPip] ?: true }
    suspend fun setPip(v: Boolean) = context.settingsDataStore.edit { it[keyPip] = v }

    /** Videos open straight in full screen (Back closes them) instead of on the watch page. Off by default. */
    val videoFullScreenFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyVideoFullScreen] ?: false }
    suspend fun setVideoFullScreen(v: Boolean) = context.settingsDataStore.edit { it[keyVideoFullScreen] = v }

    /** Player: jump over chapters marked intro / recap as they start, instead of offering a button. Off by default. */
    val autoSkipIntroFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyAutoSkipIntro] ?: false }
    suspend fun setAutoSkipIntro(v: Boolean) = context.settingsDataStore.edit { it[keyAutoSkipIntro] = v }

    val sponsorBlockEnabledFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keySponsorBlock] ?: false }
    suspend fun setSponsorBlockEnabled(v: Boolean) = context.settingsDataStore.edit { it[keySponsorBlock] = v }

    /** Streamed YouTube audio carries on with a related video when the queue ends. Off by default. */
    val youTubeAutoplayFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyYouTubeAutoplay] ?: false }
    suspend fun setYouTubeAutoplay(v: Boolean) = context.settingsDataStore.edit { it[keyYouTubeAutoplay] = v }

    /** How the followed channels list is sorted (pinned channels stay on top). */
    val channelSortFlow: Flow<ChannelSort> = context.settingsDataStore.data.map { p ->
        ChannelSort.entries.firstOrNull { it.name == p[keyChannelSort] } ?: ChannelSort.NAME
    }
    suspend fun setChannelSort(v: ChannelSort) = context.settingsDataStore.edit { it[keyChannelSort] = v.name }

    /** Discover > YouTube lists trending videos. On by default; off also skips the network call. */
    val showTrendingFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyShowTrending] ?: true }
    suspend fun setShowTrending(v: Boolean) = context.settingsDataStore.edit { it[keyShowTrending] = v }
    val showNewFeedFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyShowNewFeed] ?: true }
    suspend fun setShowNewFeed(v: Boolean) = context.settingsDataStore.edit { it[keyShowNewFeed] = v }

    /** SponsorBlock category names, comma separated in storage. */
    val sponsorBlockCategoriesFlow: Flow<Set<String>> = context.settingsDataStore.data.map { p ->
        p[keySponsorCategories]?.split(',')?.filter { it.isNotBlank() }?.toSet() ?: DEFAULT_SPONSOR_CATEGORIES
    }
    suspend fun setSponsorBlockCategories(v: Set<String>) =
        context.settingsDataStore.edit { it[keySponsorCategories] = v.sorted().joinToString(",") }

    /** Player: preview frames while seeking a stream (costs data; downloaded files always have them). Off by default. */
    val streamPreviewsFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyStreamPreviews] ?: false }
    suspend fun setStreamPreviews(v: Boolean) = context.settingsDataStore.edit { it[keyStreamPreviews] = v }

    /** Music: even out loud and quiet tracks (dynamic range compression on the audio player). Off by default. */
    val evenOutVolumeFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyEvenOutVolume] ?: false }
    suspend fun setEvenOutVolume(v: Boolean) = context.settingsDataStore.edit { it[keyEvenOutVolume] = v }

    /** Audio: lift the speech range (a mild cut below 150 Hz, a boost around 1-4 kHz) on top of the equalizer. Off by default. */
    val voiceBoostFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyVoiceBoost] ?: false }
    suspend fun setVoiceBoost(v: Boolean) = context.settingsDataStore.edit { it[keyVoiceBoost] = v }

    /** Podcasts: playback speed and intro/outro skipping per followed show, keyed by feed url (see [ShowPrefsCodec]). */
    val showPrefsFlow: Flow<Map<String, ShowPrefs>> = context.settingsDataStore.data.map { ShowPrefsCodec.decode(it[keyShowPrefs]) }
    suspend fun setShowPrefs(feedUrl: String, prefs: ShowPrefs) = context.settingsDataStore.edit { p ->
        val m = ShowPrefsCodec.decode(p[keyShowPrefs]).toMutableMap()
        if (prefs.isDefault) m.remove(feedUrl) else m[feedUrl] = prefs
        p[keyShowPrefs] = ShowPrefsCodec.encode(m)
    }

    /** Music: equalizer and bass boost. Off by default. */
    val eqFlow: Flow<com.abhinavxt.debforge.player.EqSettings> = context.settingsDataStore.data.map {
        com.abhinavxt.debforge.player.EqSettings(
            it[keyEqEnabled] ?: false, it[keyEqPreset] ?: com.abhinavxt.debforge.player.EqSettings.CUSTOM,
            com.abhinavxt.debforge.player.EqSettings.decodeLevels(it[keyEqLevels]), it[keyEqBass] ?: 0, it[keyEqPresetName]
        )
    }
    suspend fun setEq(v: com.abhinavxt.debforge.player.EqSettings) = context.settingsDataStore.edit {
        it[keyEqEnabled] = v.enabled; it[keyEqPreset] = v.preset; it[keyEqLevels] = v.encodeLevels(); it[keyEqBass] = v.bass
        if (v.presetName != null) it[keyEqPresetName] = v.presetName else it.remove(keyEqPresetName)
    }

    /** Player → More: night mode (dynamic range compression). Off by default. */
    val nightModeFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyNightMode] ?: false }
    suspend fun setNightMode(v: Boolean) = context.settingsDataStore.edit { it[keyNightMode] = v }

    /** Player: double-tap seek, swipe brightness/volume, scrub, hold for speed, pinch zoom. */
    val playerGesturesFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPlayerGestures] ?: true }
    suspend fun setPlayerGestures(v: Boolean) = context.settingsDataStore.edit { it[keyPlayerGestures] = v }

    /** Player: audio player background tinted from the track artwork. On by default. */
    val playerArtColorFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPlayerArtColor] ?: true }
    suspend fun setPlayerArtColor(v: Boolean) = context.settingsDataStore.edit { it[keyPlayerArtColor] = v }

    /** Audio player skip back / forward length in seconds; always one of [com.abhinavxt.debforge.player.SKIP_LENGTHS]. */
    val audioSkipSecondsFlow: Flow<Int> = context.settingsDataStore.data.map { com.abhinavxt.debforge.player.validSkipSeconds(it[keyAudioSkipSeconds]) }
    suspend fun setAudioSkipSeconds(v: Int) = context.settingsDataStore.edit { it[keyAudioSkipSeconds] = com.abhinavxt.debforge.player.validSkipSeconds(v) }

    /** Audio media notification: which two extra buttons it shows. */
    val notificationButtonsFlow: Flow<com.abhinavxt.debforge.player.NotificationButtons> =
        context.settingsDataStore.data.map { com.abhinavxt.debforge.player.notificationButtonsOf(it[keyNotificationButtons]) }
    suspend fun setNotificationButtons(v: com.abhinavxt.debforge.player.NotificationButtons) =
        context.settingsDataStore.edit { it[keyNotificationButtons] = v.name }

    /** Audio: keep playing (with its notification) when the app is swiped from recents. Off by default. */
    val keepPlayingSwipedFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyKeepPlayingSwiped] ?: false }
    suspend fun setKeepPlayingSwiped(v: Boolean) = context.settingsDataStore.edit { it[keyKeepPlayingSwiped] = v }

    /** Audio: seconds of fade out and in between tracks; 0 = off (default). */
    val fadeBetweenTracksFlow: Flow<Int> = context.settingsDataStore.data.map { (it[keyFadeSeconds] ?: 0).takeIf { s -> s in com.abhinavxt.debforge.player.FADE_SECONDS } ?: 0 }
    suspend fun setFadeBetweenTracks(v: Int) = context.settingsDataStore.edit { it[keyFadeSeconds] = v }

    /** Audio: skip silent stretches. Off by default. */
    val skipSilenceFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keySkipSilence] ?: false }
    suspend fun setSkipSilence(v: Boolean) = context.settingsDataStore.edit { it[keySkipSilence] = v }

    /** Player: the right-hand time shows what's left instead of the length (tap it to switch). */
    val playerShowRemainingFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPlayerShowRemaining] ?: false }
    suspend fun setPlayerShowRemaining(v: Boolean) = context.settingsDataStore.edit { it[keyPlayerShowRemaining] = v }

    /** Preferred audio language ("" = the file's default), e.g. "ja". */
    val audioLanguageFlow: Flow<String> = context.settingsDataStore.data.map { it[keyAudioLanguage] ?: "" }
    suspend fun setAudioLanguage(v: String) = context.settingsDataStore.edit { it[keyAudioLanguage] = v }

    /** Subtitles: "" = the file's default, "off", or a language code. */
    val subtitleLanguageFlow: Flow<String> = context.settingsDataStore.data.map { it[keySubtitleLanguage] ?: "" }
    suspend fun setSubtitleLanguage(v: String) = context.settingsDataStore.edit { it[keySubtitleLanguage] = v }

    /** [com.abhinavxt.debforge.player.tracks.SubtitleStyle.encode]d; null = defaults. */
    val subtitleStyleFlow: Flow<String?> = context.settingsDataStore.data.map { it[keySubtitleStyle] }
    suspend fun setSubtitleStyle(v: String) = context.settingsDataStore.edit { it[keySubtitleStyle] = v }

    /** Player → More: keep the sound playing after leaving the player. */
    val playerBackgroundFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPlayerBackground] ?: false }
    suspend fun setPlayerBackground(v: Boolean) = context.settingsDataStore.edit { it[keyPlayerBackground] = v }

    /** Release preferences as typed (comma-separated words); see [ReleasePrefs]. */
    val releaseAvoidFlow: Flow<String> = context.settingsDataStore.data.map { it[keyReleaseAvoid] ?: ReleasePrefs.DEFAULT_AVOID }
    val releasePreferFlow: Flow<String> = context.settingsDataStore.data.map { it[keyReleasePrefer] ?: "" }
    suspend fun setReleaseAvoid(v: String) = context.settingsDataStore.edit { it[keyReleaseAvoid] = v.trim() }
    suspend fun setReleasePrefer(v: String) = context.settingsDataStore.edit { it[keyReleasePrefer] = v.trim() }

    suspend fun releasePrefs(): ReleasePrefs =
        ReleasePrefs(ReleasePrefs.words(releaseAvoidFlow.first()), ReleasePrefs.words(releasePreferFlow.first()))

    /** Watchlist, when a release is found: add it to the service (true) or only notify (the default). */
    val watchlistAutoAddFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyWatchlistAutoAdd] ?: false }
    suspend fun setWatchlistAutoAdd(v: Boolean) = context.settingsDataStore.edit { it[keyWatchlistAutoAdd] = v }

    val watchlistMinQualityFlow: Flow<SearchQuality> = context.settingsDataStore.data.map { p ->
        SearchQuality.entries.firstOrNull { it.name == p[keyWatchlistMinQuality] } ?: SearchQuality.FULL_HD
    }
    suspend fun setWatchlistMinQuality(v: SearchQuality) = context.settingsDataStore.edit { it[keyWatchlistMinQuality] = v.name }

    /** Largest release the watchlist takes, in GB; 0 = any size. */
    val watchlistMaxSizeGbFlow: Flow<Int> = context.settingsDataStore.data.map { (it[keyWatchlistMaxGb] ?: 0).coerceAtLeast(0) }
    suspend fun setWatchlistMaxSizeGb(v: Int) = context.settingsDataStore.edit { it[keyWatchlistMaxGb] = v.coerceAtLeast(0) }

    /** Every download condition in one snapshot, so the engine reads them atomically. */
    val downloadRulesFlow: Flow<DownloadRules> = context.settingsDataStore.data.map { p ->
        DownloadRules(
            wifiOnly = p[keyWifiOnly] ?: false,
            chargingOnly = p[keyChargingOnly] ?: false,
            scheduleEnabled = p[keyScheduleOn] ?: false,
            scheduleStartHour = p[keyScheduleStart] ?: 1,
            scheduleEndHour = p[keyScheduleEnd] ?: 7,
            speedLimitKbps = p[keySpeedLimit] ?: 0,
            storageLimitGb = validStorageLimitGb(p[keyStorageLimitGb])
        )
    }

    // History pause and hidden "Continue watching" entries are per profile.
    private fun historyPausedKey(profileId: Long) = booleanPreferencesKey(profileKey(keyHistoryPaused.name, profileId))
    private fun continueHiddenKey(profileId: Long) = stringSetPreferencesKey(profileKey(keyContinueHidden.name, profileId))

    /** Play history recording is off while true. */
    fun historyPausedFlow(profileId: Long): Flow<Boolean> {
        val key = historyPausedKey(profileId)
        return context.settingsDataStore.data.map { it[key] ?: false }
    }
    /** The active profile's; follows a switch. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val historyPausedFlow: Flow<Boolean> = active.id.flatMapLatest { historyPausedFlow(it) }
    suspend fun setHistoryPaused(profileId: Long, v: Boolean) = context.settingsDataStore.edit { it[historyPausedKey(profileId)] = v }

    /** Media "Continue watching" entries the user removed, as `playedAt|itemId` (see ui/history/ContinueWatching.kt). */
    fun continueHiddenFlow(profileId: Long): Flow<Set<String>> {
        val key = continueHiddenKey(profileId)
        return context.settingsDataStore.data.map { it[key] ?: emptySet() }
    }
    /** The active profile's; follows a switch. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val continueHiddenFlow: Flow<Set<String>> = active.id.flatMapLatest { continueHiddenFlow(it) }
    // shortcut: the set only grows (one short string per removal); prune if it ever matters.
    suspend fun hideContinue(profileId: Long, entry: String) = context.settingsDataStore.edit {
        val key = continueHiddenKey(profileId)
        it[key] = (it[key] ?: emptySet()) + entry
    }

    /** Drops [profileId]'s own settings; not for the default profile. */
    suspend fun clearProfileKeys(profileId: Long) {
        context.settingsDataStore.edit { it.removeProfileKeys(profileId) }
    }

    /** Cap on DebForge's own downloads in GB; 0 = off. */
    val storageLimitGbFlow: Flow<Int> = context.settingsDataStore.data.map { validStorageLimitGb(it[keyStorageLimitGb]) }
    suspend fun setStorageLimitGb(v: Int) = context.settingsDataStore.edit { it[keyStorageLimitGb] = validStorageLimitGb(v) }

    /**
     * Look for a new release on launch (one anonymous GitHub request). Defaults
     * to on for sideloaded installs and off when F-Droid, Obtainium or another
     * updater installed the app, since that already handles updates.
     */
    val autoUpdateCheckFlow: Flow<Boolean> = context.settingsDataStore.data.map {
        it[keyAutoUpdate] ?: !InstallSource.managedByUpdater(context)
    }

    /** "Turn on posters" banner in the Library was closed. Per device, not backed up. */
    val posterPromptDismissedFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPosterPromptDismissed] ?: false }
    suspend fun dismissPosterPrompt() = context.settingsDataStore.edit { it[keyPosterPromptDismissed] = true }

    /** Release tag whose Library banner the user dismissed (Settings still shows it). */
    val dismissedUpdateFlow: Flow<String> = context.settingsDataStore.data.map { it[keyDismissedUpdate].orEmpty() }

    suspend fun setAutoUpdateCheck(v: Boolean) = context.settingsDataStore.edit { it[keyAutoUpdate] = v }
    suspend fun dismissUpdate(tag: String) = context.settingsDataStore.edit { it[keyDismissedUpdate] = tag }

    /**
     * Atomically records [version] as announced and returns true when it should be
     * (see UpdateNotice). Claimed before posting, so a repeat run never posts twice.
     */
    suspend fun claimUpdateNotice(version: String, installed: String): Boolean {
        val key = stringPreferencesKey("update_notified_version")
        var claimed = false
        context.settingsDataStore.edit {
            claimed = com.abhinavxt.debforge.domain.UpdateNotice.shouldNotify(version, installed, it[key])
            if (claimed) it[key] = version
        }
        return claimed
    }

    /** Colour theme name (see ui.theme.AppTheme); used when Material You is off. */
    val appThemeFlow: Flow<String?> = context.settingsDataStore.data.map { it[keyAppTheme] }
    suspend fun setAppTheme(name: String) = context.settingsDataStore.edit { it[keyAppTheme] = name }

    /** Dark mode on true black (#000) for OLED screens. Off by default. */
    val pureBlackFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyPureBlack] ?: false }
    suspend fun setPureBlack(v: Boolean) = context.settingsDataStore.edit { it[keyPureBlack] = v }

    // Not in DebForge's own backup file. Android's backup may still restore it onto a phone without a screen lock; the lock then stays off (AppLockRule's `available`).
    /** Ask for fingerprint/face or the device PIN to open the app. Off by default. */
    val appLockFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyAppLock] ?: false }
    suspend fun setAppLock(v: Boolean) = context.settingsDataStore.edit { it[keyAppLock] = v }
    /** Seconds in the background before the app locks again. */
    val appLockTimeoutFlow: Flow<Int> = context.settingsDataStore.data
        .map { it[keyAppLockTimeout] ?: com.abhinavxt.debforge.domain.AppLockRule.DEFAULT_TIMEOUT_SECONDS }
    suspend fun setAppLockTimeout(v: Int) = context.settingsDataStore.edit { it[keyAppLockTimeout] = v }

    /** Delete a torrent from the service once all of its files are downloaded. Off by default. */
    val removeAfterDownloadFlow: Flow<Boolean> = context.settingsDataStore.data.map { it[keyRemoveAfter] ?: false }
    suspend fun setRemoveAfterDownload(v: Boolean) = context.settingsDataStore.edit { it[keyRemoveAfter] = v }

    suspend fun setOrganizeLibrary(v: Boolean) = context.settingsDataStore.edit { it[keyOrganize] = v }
    suspend fun setShowExtraFiles(v: Boolean) = context.settingsDataStore.edit { it[keyShowExtras] = v }
    suspend fun setWifiOnly(v: Boolean) = context.settingsDataStore.edit { it[keyWifiOnly] = v }
    suspend fun setChargingOnly(v: Boolean) = context.settingsDataStore.edit { it[keyChargingOnly] = v }
    suspend fun setSchedule(enabled: Boolean, startHour: Int, endHour: Int) = context.settingsDataStore.edit {
        it[keyScheduleOn] = enabled
        it[keyScheduleStart] = startHour.coerceIn(0, 23)
        it[keyScheduleEnd] = endHour.coerceIn(0, 23)
    }
    suspend fun setSpeedLimitKbps(v: Int) = context.settingsDataStore.edit { it[keySpeedLimit] = v.coerceAtLeast(0) }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyDynamicColor] = enabled }
    }

    suspend fun setTmdbKey(key: String) {
        // Quotes, "Bearer " and line breaks that come along with a paste.
        val trimmed = com.abhinavxt.debforge.data.metadata.TmdbKey.normalize(key)
        context.settingsDataStore.edit {
            if (trimmed.isEmpty()) it.remove(keyTmdbKey) else it[keyTmdbKey] = TokenCipher.encrypt(trimmed)
        }
    }

    suspend fun setPosterView(enabled: Boolean) {
        context.settingsDataStore.edit { it[keyPosterView] = enabled }
    }

    suspend fun setDownloadDir(absolutePath: String) {
        context.settingsDataStore.edit { it[keyDownloadDir] = absolutePath }
    }

    suspend fun setSortOrder(order: SortOrder) {
        context.settingsDataStore.edit { it[keySortOrder] = order.ordinal }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[keyThemeMode] = mode.ordinal }
    }

    // --- backup / restore ---------------------------------------------------

    /**
     * Settings that make sense on another phone. Left out on purpose: the
     * TMDB key (restored only through the password-protected part of a
     * backup), and per-device state such as the dismissed update banner.
     */
    private val backupBooleans get() = listOf(
        keyDynamicColor, keyPosterView, keyOrganize, keyWifiOnly, keyChargingOnly,
        keyScheduleOn, keyAutoUpdate, keyRemoveAfter, keyPureBlack, keyShowExtras, keyClipboardOffer, keyAdBlock,
        keyInternalPlayer, keyAutoplayNext, keyPip, keyAutoSkipIntro, keySponsorBlock, keyYouTubeAutoplay, keyShowTrending, keyShowNewFeed, keyNightMode, keyEvenOutVolume, keyVoiceBoost, keyEqEnabled, keyStreamPreviews,
        keyPlayerArtColor, keyPlayerGestures, keyPlayerShowRemaining, keyPlayerBackground, keyKeepPlayingSwiped, keySkipSilence, keyHistoryPaused, keyVideoFullScreen,
        keyFetchSubsOnDownload, keyAddOnlyIfCached, keyYtPlaylistAudioOnly, keyYtPlaylistFolder
    )
    /** May be blank on purpose (nothing avoided, no site left unblocked). */
    private val backupStrings get() = listOf(keyReleaseAvoid, keyReleasePrefer, keyAdBlockOffSites, keyYouTubeQuality,
        keyAudioLanguage, keySubtitleLanguage, keySubtitleStyle, keyNotificationButtons, keySponsorCategories, keyOnlineSubsWhenNone, keyGridSize, keyHomeRowsHidden, keyTabs, keyStartTab, keyEqLevels, keyEqPresetName, keyShowPrefs,
        keyMediaSortAudio, keyMediaSortVideo)
    private val backupInts get() = listOf(keySortOrder, keyThemeMode, keyScheduleStart, keyScheduleEnd, keySpeedLimit, keyAutoDeleteDays,
        keyExpiryReminder, keyAudioSkipSeconds, keyStorageLimitGb, keyFadeSeconds, keyEqPreset, keyEqBass)

    /** Only values the user actually set; defaults stay defaults on the new phone. */
    suspend fun backupValues(): Map<String, Any> {
        val prefs = context.settingsDataStore.data.first()
        val out = LinkedHashMap<String, Any>()
        backupBooleans.forEach { k -> prefs[k]?.let { out[k.name] = it } }
        backupInts.forEach { k -> prefs[k]?.let { out[k.name] = it } }
        prefs[keyDownloadDir]?.let { out[keyDownloadDir.name] = it }
        prefs[keyAppTheme]?.let { out[keyAppTheme.name] = it }
        backupStrings.forEach { k -> prefs[k]?.let { out[k.name] = it } }
        return out
    }

    /**
     * Applies values from a backup; unknown keys and wrong types are ignored.
     * A folder the system picker granted (content://) can't be carried to
     * another phone, so it's skipped and reported via [RestoreOutcome].
     */
    suspend fun restoreValues(values: Map<String, Any?>): RestoreOutcome {
        var applied = 0
        var skippedFolder = false
        context.settingsDataStore.edit { e ->
            backupBooleans.forEach { k ->
                (values[k.name] as? Boolean)?.let { e[k] = it; applied++ }
            }
            backupInts.forEach { k ->
                // JSON numbers arrive as Double.
                (values[k.name] as? Number)?.let { e[k] = restoredInt(k.name, it); applied++ }
            }
            backupStrings.forEach { k ->
                (values[k.name] as? String)?.let { e[k] = it; applied++ }
            }
            (values[keyAppTheme.name] as? String)?.takeIf { it.isNotBlank() }?.let { e[keyAppTheme] = it; applied++ }
            (values[keyDownloadDir.name] as? String)?.takeIf { it.isNotBlank() }?.let { dir ->
                if (dir.startsWith("content://")) skippedFolder = true else { e[keyDownloadDir] = dir; applied++ }
            }
        }
        return RestoreOutcome(applied, skippedFolder)
    }

    data class RestoreOutcome(val applied: Int, val skippedFolder: Boolean)

    /** Decrypted TMDB key for the protected part of a backup; null if unset. */
    suspend fun tmdbKeyForBackup(): String? = tmdbKeyFlow.first().takeIf { it.isNotBlank() }

    companion object {
        /** Restored int settings that have a fixed set of choices are snapped to it. */
        internal fun restoredInt(name: String, n: Number): Int {
            val d = n.toDouble()
            val v = if (d.isNaN()) 0 else d.coerceIn(Int.MIN_VALUE.toDouble(), Int.MAX_VALUE.toDouble()).toInt()
            return when (name) {
                "audio_skip_seconds" -> com.abhinavxt.debforge.player.validSkipSeconds(v)
                "storage_limit_gb" -> validStorageLimitGb(v)
                else -> v
            }
        }

        /**
         * No folder: the first download asks for one. DebForge doesn't hold
         * All files access, so there's no shared folder it could default to.
         */
        const val DEFAULT_DOWNLOAD_DIR = ""
    }
}

/**
 * User rules for when/how fast downloads run. Hours are local time; a window
 * with start > end wraps midnight (e.g. 23 -> 7). start == end means all day.
 */
data class DownloadRules(
    val wifiOnly: Boolean = false,
    val chargingOnly: Boolean = false,
    val scheduleEnabled: Boolean = false,
    val scheduleStartHour: Int = 1,
    val scheduleEndHour: Int = 7,
    /** 0 = unlimited. */
    val speedLimitKbps: Int = 0,
    /** Cap on DebForge's downloads in GB; 0 = off. */
    val storageLimitGb: Int = 0
)

/** Choices offered for the storage limit, in GB; 0 = off. */
val STORAGE_LIMITS_GB = listOf(0, 1, 2, 5, 10, 20, 50, 100, 200, 500)

fun validStorageLimitGb(v: Int?): Int = if (v != null && v in STORAGE_LIMITS_GB) v else 0

/** SponsorBlock categories skipped until the user chooses others. */
val DEFAULT_SPONSOR_CATEGORIES = setOf("sponsor", "selfpromo", "interaction")
