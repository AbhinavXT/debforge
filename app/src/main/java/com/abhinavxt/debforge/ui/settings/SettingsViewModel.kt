package com.abhinavxt.debforge.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.data.metadata.MetadataRepository
import com.abhinavxt.debforge.download.DownloadScheduler
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.prefs.DownloadRules
import com.abhinavxt.debforge.data.provider.AccountInfo
import com.abhinavxt.debforge.domain.DataResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.distinctUntilChanged
import com.abhinavxt.debforge.data.provider.ProviderInfo
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.domain.GridSize
import com.abhinavxt.debforge.ui.home.TabConfig
import com.abhinavxt.debforge.ui.homepage.HomeRow
import com.abhinavxt.debforge.domain.ProviderId
import com.abhinavxt.debforge.domain.SortOrder
import com.abhinavxt.debforge.domain.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.abhinavxt.debforge.ui.theme.AppTheme
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One row in the Settings "Service" section. */
data class ProviderRow(
    val info: ProviderInfo,
    val active: Boolean,
    val signedIn: Boolean
)

data class SettingsUiState(
    val downloadDir: String = SettingsStore.DEFAULT_DOWNLOAD_DIR,
    val sortDefault: SortOrder = SortOrder.DATE_DESC,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val auth: AuthRepository,
    private val readyWatcher: com.abhinavxt.debforge.download.watch.ReadyWatcher,
    private val metadata: MetadataRepository,
    private val downloadScheduler: DownloadScheduler,
    private val downloadDao: com.abhinavxt.debforge.data.local.DownloadDao,
    private val housekeeper: com.abhinavxt.debforge.download.Housekeeper,
    private val followStore: com.abhinavxt.debforge.data.follow.FollowStore,
    private val subscriptionRepo: com.abhinavxt.debforge.data.subscriptions.SubscriptionRepository,
    private val searchSourceStore: com.abhinavxt.debforge.data.search.SearchSourceStore,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    @com.abhinavxt.debforge.di.ApplicationScope private val appScope: kotlinx.coroutines.CoroutineScope
) : ViewModel() {

    val dynamicColor: StateFlow<Boolean> = settingsStore.dynamicColorFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    val appTheme: StateFlow<AppTheme> = settingsStore.appThemeFlow
        .map { AppTheme.fromName(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppTheme.DEFAULT)
    val pureBlack: StateFlow<Boolean> = settingsStore.pureBlackFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )

    /** Picking one of DebForge's palettes switches wallpaper colours off. */
    fun selectTheme(theme: AppTheme) = viewModelScope.launch {
        settingsStore.setAppTheme(theme.name)
        settingsStore.setDynamicColor(false)
    }
    val appLock: StateFlow<Boolean> = settingsStore.appLockFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val appLockTimeout: StateFlow<Int> = settingsStore.appLockTimeoutFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.abhinavxt.debforge.domain.AppLockRule.DEFAULT_TIMEOUT_SECONDS
    )
    fun setAppLock(v: Boolean) = viewModelScope.launch { settingsStore.setAppLock(v) }
    fun setAppLockTimeout(v: Int) = viewModelScope.launch { settingsStore.setAppLockTimeout(v) }
    fun setPureBlack(v: Boolean) = viewModelScope.launch { settingsStore.setPureBlack(v) }
    val tmdbKey: StateFlow<String> = settingsStore.tmdbKeyFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), ""
    )

    /** The signed-in service's name ("" when none), which names the Library tab. */
    val libraryName: StateFlow<String> = auth.signedInProvider.map { id -> id?.let { auth.info(it).displayName }.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    /** Account card for the active service; null while loading / on error. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val account: StateFlow<AccountInfo?> = auth.signedInProvider
        .distinctUntilChanged()
        .flatMapLatest { id ->
            flow {
                emit(null)
                if (id != null) {
                    val r = auth.account(id)
                    if (r is DataResult.Success) emit(r.data)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val organizeLibrary: StateFlow<Boolean> = settingsStore.organizeLibraryFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    val rules: StateFlow<DownloadRules> = settingsStore.downloadRulesFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadRules()
    )

    val removeAfterDownload: StateFlow<Boolean> = settingsStore.removeAfterDownloadFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setRemoveAfterDownload(v: Boolean) = viewModelScope.launch { settingsStore.setRemoveAfterDownload(v) }

    val notifyCloudReady: StateFlow<Boolean> = settingsStore.notifyCloudReadyFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setNotifyCloudReady(v: Boolean) = viewModelScope.launch {
        settingsStore.setNotifyCloudReady(v)
        if (!v) readyWatcher.clearNotifyOnly()
    }

    fun setOrganizeLibrary(v: Boolean) = viewModelScope.launch { settingsStore.setOrganizeLibrary(v) }

    /** Free space where downloads go, and what DebForge has downloaded (still listed). */
    data class StorageInfo(val freeBytes: Long?, val downloadedBytes: Long, val downloadedFiles: Int)

    val storageInfo: StateFlow<StorageInfo?> = combine(
        settingsStore.downloadDirFlow,
        downloadDao.observeByState(com.abhinavxt.debforge.domain.DownloadState.COMPLETED)
    ) { dir, all ->
        val done = all.filter { it.provider != com.abhinavxt.debforge.domain.ProviderId.LOCAL }
        StorageInfo(
            freeBytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.abhinavxt.debforge.download.StorageSpace.availableBytes(appContext, dir)
            },
            downloadedBytes = done.sumOf { it.filesize.coerceAtLeast(0) },
            downloadedFiles = done.size
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val autoDeleteDays: StateFlow<Int> = settingsStore.autoDeleteDaysFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), 0
    )

    val expiryReminderDays: StateFlow<Int> = settingsStore.expiryReminderDaysFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.abhinavxt.debforge.domain.ExpiryReminder.DEFAULT_DAYS
    )
    fun setExpiryReminderDays(days: Int) = viewModelScope.launch { settingsStore.setExpiryReminderDays(days) }

    val youTubeQuality: StateFlow<com.abhinavxt.debforge.domain.DefaultQuality> = settingsStore.youTubeQualityFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.abhinavxt.debforge.domain.DefaultQuality.ASK
    )
    fun setYouTubeQuality(v: com.abhinavxt.debforge.domain.DefaultQuality) = viewModelScope.launch { settingsStore.setYouTubeQuality(v) }

    /** Picking a period that would delete files right now asks first. */
    data class AutoDeletePreview(val days: Int, val files: Int, val bytes: Long)

    private val _autoDeleteConfirm = kotlinx.coroutines.flow.MutableStateFlow<AutoDeletePreview?>(null)
    val autoDeleteConfirm: StateFlow<AutoDeletePreview?> = _autoDeleteConfirm

    fun pickAutoDeleteDays(days: Int) = viewModelScope.launch {
        if (days <= 0) {
            settingsStore.setAutoDeleteDays(0)
            return@launch
        }
        val done = downloadDao.completed()
        val expiredIds = com.abhinavxt.debforge.domain.Housekeeping.expired(
            done.map { com.abhinavxt.debforge.domain.Housekeeping.Finished(it.id, it.finalFilePath, it.updatedAt, it.provider) },
            now = System.currentTimeMillis(),
            days = days
        ).mapTo(HashSet()) { it.id }
        if (expiredIds.isEmpty()) {
            settingsStore.setAutoDeleteDays(days)
        } else {
            val bytes = done.filter { it.id in expiredIds }.sumOf { it.filesize.coerceAtLeast(0) }
            _autoDeleteConfirm.value = AutoDeletePreview(days, expiredIds.size, bytes)
        }
    }

    /** "Delete now": save the period and clean up at once. */
    fun confirmAutoDelete() {
        val p = _autoDeleteConfirm.value ?: return
        _autoDeleteConfirm.value = null
        viewModelScope.launch {
            settingsStore.setAutoDeleteDays(p.days)
            housekeeper.run()
        }
    }

    fun dismissAutoDelete() {
        _autoDeleteConfirm.value = null
    }

    val showExtraFiles: StateFlow<Boolean> = settingsStore.showExtraFilesFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setShowExtraFiles(v: Boolean) = viewModelScope.launch { settingsStore.setShowExtraFiles(v) }

    /** Followed shows, by title. */
    val follows: StateFlow<List<com.abhinavxt.debforge.domain.Follow>> = followStore.follows
        .map { list -> list.sortedBy { it.title.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun unfollow(f: com.abhinavxt.debforge.domain.Follow) = viewModelScope.launch {
        followStore.unfollow(f.provider, f.showKey)
        com.abhinavxt.debforge.download.follow.FollowJobService.sync(appContext, followStore.all().isNotEmpty())
    }

    /** Followed YouTube channels, by title. */
    val channels: StateFlow<List<com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity>> = subscriptionRepo.subscriptions
        .map { list -> list.filter { it.kind == com.abhinavxt.debforge.data.subscriptions.SubscriptionKind.YT_CHANNEL }.sortedBy { it.title.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Followed podcasts, by title. */
    val podcasts: StateFlow<List<com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity>> = subscriptionRepo.subscriptions
        .map { list -> list.filter { it.kind == com.abhinavxt.debforge.data.subscriptions.SubscriptionKind.PODCAST }.sortedBy { it.title.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setChannelAutoDownload(id: Long, mode: com.abhinavxt.debforge.data.subscriptions.AutoDownload) =
        viewModelScope.launch { subscriptionRepo.setAutoDownload(id, mode) }

    fun unfollowChannel(id: Long) = viewModelScope.launch { subscriptionRepo.unfollow(id) }

    /** Follows every channel in a Takeout subscriptions file at [uri] that is not followed yet. Offline and instant (one database write); a check then fills in the feeds in the background. */
    fun importSubscriptions(uri: android.net.Uri) {
        appScope.launch {
            val channels = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { com.abhinavxt.debforge.domain.SubscriptionImport.channels(it) }.orEmpty()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                toast(appContext.getString(com.abhinavxt.debforge.R.string.import_subs_failed)); return@launch
            }
            if (channels.isEmpty()) { toast(appContext.getString(com.abhinavxt.debforge.R.string.import_subs_none)); return@launch }
            val (added, already) = try { subscriptionRepo.importChannels(channels) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                toast(appContext.getString(com.abhinavxt.debforge.R.string.import_subs_failed)); return@launch
            }
            toast(appContext.getString(com.abhinavxt.debforge.R.string.import_subs_result, added, already))
            try { subscriptionRepo.checkNow() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
        }
    }

    /** Writes the followed channels (not podcasts) to [uri] as a Takeout subscriptions.csv; the result arrives as a toast. */
    fun exportSubscriptions(uri: android.net.Uri) {
        appScope.launch {
            val rows = channels.value.mapNotNull { c -> com.abhinavxt.debforge.domain.SubscriptionExport.channelId(c.url)?.let { c.url to c.title } }
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri, "wt")?.use { it.write(com.abhinavxt.debforge.domain.SubscriptionExport.csv(rows).toByteArray()) } ?: error("no stream")
                }
                toast(appContext.getString(com.abhinavxt.debforge.R.string.export_subs_done, rows.size))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                toast(appContext.getString(com.abhinavxt.debforge.R.string.export_subs_failed))
            }
        }
    }

    /** Follows every feed in an OPML file at [uri] that is not followed yet; offline, a check then fills in the episodes. */
    fun importPodcastsOpml(uri: android.net.Uri) {
        appScope.launch {
            val feeds = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    appContext.contentResolver.openInputStream(uri)?.use { com.abhinavxt.debforge.domain.PodcastOpml.parse(it) }.orEmpty()
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                toast(appContext.getString(com.abhinavxt.debforge.R.string.pod_opml_failed)); return@launch
            }
            if (feeds.isEmpty()) { toast(appContext.getString(com.abhinavxt.debforge.R.string.pod_opml_none)); return@launch }
            val (added, already) = try { subscriptionRepo.importPodcasts(feeds) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                toast(appContext.getString(com.abhinavxt.debforge.R.string.pod_opml_failed)); return@launch
            }
            toast(appContext.getString(com.abhinavxt.debforge.R.string.pod_opml_result, added, already))
            try { subscriptionRepo.checkNow() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
        }
    }

    /** Writes the followed podcasts to [uri] as OPML; the result arrives as a toast. */
    fun exportPodcastsOpml(uri: android.net.Uri) {
        appScope.launch {
            val rows = podcasts.value.map { it.url to it.title }
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    appContext.contentResolver.openOutputStream(uri, "wt")?.use { it.write(com.abhinavxt.debforge.domain.PodcastOpml.export(rows).toByteArray()) } ?: error("no stream")
                }
                toast(appContext.getString(com.abhinavxt.debforge.R.string.pod_opml_export_done, rows.size))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {
                toast(appContext.getString(com.abhinavxt.debforge.R.string.pod_opml_failed))
            }
        }
    }

    private suspend fun toast(msg: String) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        android.widget.Toast.makeText(appContext, msg, android.widget.Toast.LENGTH_LONG).show()
    }

    val sponsorBlock: StateFlow<Boolean> = settingsStore.sponsorBlockEnabledFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setSponsorBlock(v: Boolean) = viewModelScope.launch { settingsStore.setSponsorBlockEnabled(v) }

    val youTubeAutoplay: StateFlow<Boolean> = settingsStore.youTubeAutoplayFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setYouTubeAutoplay(v: Boolean) = viewModelScope.launch { settingsStore.setYouTubeAutoplay(v) }

    val showTrending: StateFlow<Boolean> = settingsStore.showTrendingFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setShowTrending(v: Boolean) = viewModelScope.launch { settingsStore.setShowTrending(v) }

    val showNewFeed: StateFlow<Boolean> = settingsStore.showNewFeedFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setShowNewFeed(v: Boolean) = viewModelScope.launch { settingsStore.setShowNewFeed(v) }

    val evenOutVolume: StateFlow<Boolean> = settingsStore.evenOutVolumeFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setEvenOutVolume(v: Boolean) = viewModelScope.launch { settingsStore.setEvenOutVolume(v) }

    val voiceBoost: StateFlow<Boolean> = settingsStore.voiceBoostFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setVoiceBoost(v: Boolean) = viewModelScope.launch { settingsStore.setVoiceBoost(v) }

    val sponsorCategories: StateFlow<Set<String>> = settingsStore.sponsorBlockCategoriesFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.abhinavxt.debforge.data.prefs.DEFAULT_SPONSOR_CATEGORIES
    )
    fun setSponsorCategories(v: Set<String>) = viewModelScope.launch { settingsStore.setSponsorBlockCategories(v) }

    fun providerName(id: ProviderId): String = auth.info(id).displayName

    val internalPlayer: StateFlow<Boolean> = settingsStore.internalPlayerFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setInternalPlayer(v: Boolean) = viewModelScope.launch { settingsStore.setInternalPlayer(v) }

    val autoplayNext: StateFlow<Boolean> = settingsStore.autoplayNextFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setAutoplayNext(v: Boolean) = viewModelScope.launch { settingsStore.setAutoplayNext(v) }

    val pip: StateFlow<Boolean> = settingsStore.pipFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setPip(v: Boolean) = viewModelScope.launch { settingsStore.setPip(v) }

    val videoFullScreen: StateFlow<Boolean> = settingsStore.videoFullScreenFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setVideoFullScreen(v: Boolean) = viewModelScope.launch { settingsStore.setVideoFullScreen(v) }

    val autoSkipIntro: StateFlow<Boolean> = settingsStore.autoSkipIntroFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setAutoSkipIntro(v: Boolean) = viewModelScope.launch { settingsStore.setAutoSkipIntro(v) }

    val streamPreviews: StateFlow<Boolean> = settingsStore.streamPreviewsFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setStreamPreviews(v: Boolean) = viewModelScope.launch { settingsStore.setStreamPreviews(v) }

    val playerArtColor: StateFlow<Boolean> = settingsStore.playerArtColorFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setPlayerArtColor(v: Boolean) = viewModelScope.launch { settingsStore.setPlayerArtColor(v) }

    val audioSkipSeconds: StateFlow<Int> = settingsStore.audioSkipSecondsFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.abhinavxt.debforge.player.DEFAULT_SKIP_SECONDS
    )
    fun setAudioSkipSeconds(v: Int) = viewModelScope.launch { settingsStore.setAudioSkipSeconds(v) }

    val notificationButtons: StateFlow<com.abhinavxt.debforge.player.NotificationButtons> = settingsStore.notificationButtonsFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), com.abhinavxt.debforge.player.NotificationButtons.SKIP
    )
    fun setNotificationButtons(v: com.abhinavxt.debforge.player.NotificationButtons) = viewModelScope.launch { settingsStore.setNotificationButtons(v) }

    val keepPlayingSwiped: StateFlow<Boolean> = settingsStore.keepPlayingSwipedFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setKeepPlayingSwiped(v: Boolean) = viewModelScope.launch { settingsStore.setKeepPlayingSwiped(v) }

    val fadeBetweenTracks: StateFlow<Int> = settingsStore.fadeBetweenTracksFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), 0
    )
    fun setFadeBetweenTracks(v: Int) = viewModelScope.launch { settingsStore.setFadeBetweenTracks(v) }

    val skipSilence: StateFlow<Boolean> = settingsStore.skipSilenceFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )
    fun setSkipSilence(v: Boolean) = viewModelScope.launch { settingsStore.setSkipSilence(v) }

    val playerGestures: StateFlow<Boolean> = settingsStore.playerGesturesFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setPlayerGestures(v: Boolean) = viewModelScope.launch { settingsStore.setPlayerGestures(v) }

    val audioLanguage: StateFlow<String> = settingsStore.audioLanguageFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), ""
    )
    fun setAudioLanguage(v: String) = viewModelScope.launch { settingsStore.setAudioLanguage(v) }

    val subtitleLanguage: StateFlow<String> = settingsStore.subtitleLanguageFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), ""
    )
    fun setSubtitleLanguage(v: String) = viewModelScope.launch { settingsStore.setSubtitleLanguage(v) }

    /** Picture-in-picture exists here (most TVs and some phones don't have it). */
    val pipAvailable: Boolean = appContext.packageManager
        .hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    val gridSize: StateFlow<GridSize> = settingsStore.gridSizeFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), GridSize.MEDIUM
    )
    fun setGridSize(v: GridSize) = viewModelScope.launch { settingsStore.setGridSize(v) }

    val homeRowsHidden: StateFlow<Set<HomeRow>> = settingsStore.homeRowsHiddenFlow.map(HomeRow::parseHidden).stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet()
    )
    fun setHomeRowShown(row: HomeRow, shown: Boolean) = viewModelScope.launch {
        val hidden = settingsStore.homeRowsHiddenFlow.first().let(HomeRow::parseHidden)
        settingsStore.setHomeRowsHidden(HomeRow.encodeHidden(if (shown) hidden - row else hidden + row))
    }

    /** The bar as stored; null = never customised. */
    val tabsStored: StateFlow<String?> = settingsStore.tabsFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val startTab: StateFlow<String> = settingsStore.startTabFlow.map { it ?: TabConfig.AUTO }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TabConfig.AUTO)
    /** Whether a search source exists: the untouched bar depends on it. */
    val hasSearchSource: StateFlow<Boolean> = searchSourceStore.sources.map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    fun setTabs(bar: List<String>) = viewModelScope.launch { settingsStore.setTabs(TabConfig.encode(bar)) }
    fun setStartTab(v: String) = viewModelScope.launch { settingsStore.setStartTab(v) }

    val clipboardOffer: StateFlow<Boolean> = settingsStore.clipboardOfferFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    fun setClipboardOffer(v: Boolean) = viewModelScope.launch { settingsStore.setClipboardOffer(v) }

    // After a rule changes, make sure queued work runs (or keeps waiting)
    // under the new rule. The app is visible here, which Android requires to
    // (re)start the download job.
    fun setWifiOnly(v: Boolean) = viewModelScope.launch {
        settingsStore.setWifiOnly(v)
        downloadScheduler.ensureRunning(foreground = true)
    }
    fun setChargingOnly(v: Boolean) = viewModelScope.launch {
        settingsStore.setChargingOnly(v)
        downloadScheduler.ensureRunning(foreground = true)
    }
    // Turning the schedule off, or moving the window over "now", starts
    // queued downloads at once; otherwise the wake-up alarm moves to the new
    // start time.
    fun setSchedule(enabled: Boolean, start: Int, end: Int) = viewModelScope.launch {
        settingsStore.setSchedule(enabled, start, end)
        downloadScheduler.ensureRunning(foreground = true)
    }
    fun setSpeedLimit(kbps: Int) = viewModelScope.launch { settingsStore.setSpeedLimitKbps(kbps) }

    /** Raising the limit (or turning it off) lets waiting downloads start at once. */
    fun setStorageLimit(gb: Int) = viewModelScope.launch {
        settingsStore.setStorageLimitGb(gb)
        downloadScheduler.ensureRunning(foreground = true)
    }

    /** What DebForge's downloads occupy, as the storage limit counts it. */
    val storageUsedBytes: StateFlow<Long> = downloadDao.observeReservedBytes().stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L
    )

    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { settingsStore.setDynamicColor(enabled) }

    /** New key -> drop cached misses so posters are looked up again. */
    fun setTmdbKey(key: String) = viewModelScope.launch {
        settingsStore.setTmdbKey(key)
        metadata.clearCache()
    }

    fun clearPosterCache() = viewModelScope.launch { metadata.clearCache() }

    /** A TMDB key is in effect (the user's, or a debug build's own). */
    val postersEnabled: StateFlow<Boolean> = metadata.enabled.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), false
    )


    val downloadDir: StateFlow<String> = settingsStore.downloadDirFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsStore.DEFAULT_DOWNLOAD_DIR
    )
    val importLocal: StateFlow<Boolean> = settingsStore.importLocalFilesFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), true
    )
    val sortDefault: StateFlow<SortOrder> = settingsStore.sortOrderFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), SortOrder.DATE_DESC
    )
    val themeMode: StateFlow<ThemeMode> = settingsStore.themeModeFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM
    )

    val providers: StateFlow<List<ProviderRow>> = combine(
        auth.activeProvider,
        auth.signedInProviders
    ) { active, signedIn ->
        auth.providers.map { ProviderRow(it, active = it.id == active, signedIn = it.id in signedIn) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Switches the active service. Browse reloads automatically; if the target
     * has no token the app drops to Setup with it preselected.
     */
    fun selectProvider(id: ProviderId) = viewModelScope.launch { auth.setActiveProvider(id) }

    /** MainActivity scans when this changes; off drops the imported rows (never the files). */
    fun setImportLocal(on: Boolean) = viewModelScope.launch { settingsStore.setImportLocalFiles(on) }
    fun setDownloadDir(path: String) = viewModelScope.launch { settingsStore.setDownloadDir(path) }
    fun setSortDefault(order: SortOrder) = viewModelScope.launch { settingsStore.setSortOrder(order) }
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { settingsStore.setThemeMode(mode) }

    /**
     * Clears the ACTIVE provider's token (others are kept); the auth gate flips
     * and the root composable swaps to Setup.
     */
    fun signOut() = viewModelScope.launch { auth.signOut() }
}
