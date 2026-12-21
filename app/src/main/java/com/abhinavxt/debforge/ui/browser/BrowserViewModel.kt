package com.abhinavxt.debforge.ui.browser

import android.content.Context
import android.net.Uri
import android.webkit.URLUtil
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.adblock.FilterLists
import com.abhinavxt.debforge.data.provider.direct.DirectLinks
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.domain.AdHosts
import com.abhinavxt.debforge.domain.DownloadItem
import com.abhinavxt.debforge.download.AudioExtract
import com.abhinavxt.debforge.domain.PageVideos
import com.abhinavxt.debforge.domain.adblock.PageFlags
import com.abhinavxt.debforge.domain.adblock.RedirectGuard
import com.abhinavxt.debforge.domain.adblock.RequestType
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.download.DownloadController
import com.abhinavxt.debforge.download.StorageAccess
import com.abhinavxt.debforge.download.youtube.EnqueueMode
import com.abhinavxt.debforge.download.youtube.EnqueueResult
import com.abhinavxt.debforge.download.youtube.YouTubeEnqueuer
import com.abhinavxt.debforge.ui.youtube.errorKind
import com.abhinavxt.debforge.ui.youtube.YouTubeErrorKind
import kotlinx.coroutines.CancellationException
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject

/**
 * The Browser tab: every download a page starts goes to DebForge's queue
 * instead of the system, and video files and HLS streams the page loads
 * (players built with JavaScript included) are listed to download.
 *
 * Ads and trackers are blocked with uBlock Origin's lists ([FilterLists]);
 * until those are on the phone, with the short built-in [AdHosts].
 *
 * Kept across screen switches; the WebView itself is not (only the current tab has one), it comes back from the tab's webState (page and back history).
 */
@HiltViewModel
class BrowserViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val controller: DownloadController,
    private val settings: SettingsStore,
    private val directLinks: DirectLinks,
    private val youTube: YouTubeEnqueuer,
    private val filterLists: FilterLists
) : ViewModel() {

    private val _list = MutableStateFlow(TabList.single())
    /** The open tabs: one home tab until the saved ones are read. */
    val tabs: StateFlow<List<BrowserTab>> = _list.map { it.tabs }.stateIn(viewModelScope, SharingStarted.Eagerly, _list.value.tabs)
    val current: StateFlow<BrowserTab> = _list.map { it.current }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, _list.value.current)
    private val _restored = MutableStateFlow(false)
    /** True once the saved tabs are read; the screen holds the WebView back until then, so no page loads twice. */
    val restored: StateFlow<Boolean> = _restored

    /** The WebView's own, sent with this tab's downloads: some hosts refuse other clients. */
    var userAgent: String? = null

    /** Videos the current tab's page loaded, looked up (name, size), largest first: the main video before ad clips. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val videos: StateFlow<List<DownloadItem>> = current.flatMapLatest { it.videos }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val lookups = Semaphore(LOOKUPS_PARALLEL)

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    data class AdBlock(
        val enabled: Boolean = true,
        /** The page's site ("example.com"); blank on pages without one. */
        val site: String = "",
        val onHere: Boolean = true,
        /** Requests and pages stopped since the page started loading. */
        val blocked: Int = 0,
        val lists: FilterLists.Status = FilterLists.Status()
    )

    @Volatile private var adBlockOn = true
    @Volatile private var offSites: Set<String> = emptySet()

    @OptIn(ExperimentalCoroutinesApi::class)
    val adBlock: StateFlow<AdBlock> = combine(
        settings.adBlockFlow, settings.adBlockOffSitesFlow,
        current.flatMapLatest { it.site }, current.flatMapLatest { it.blocked }, filterLists.status
    ) { on, off, site, blocked, lists ->
        AdBlock(on, site, site.isEmpty() || !isOff(site, off), blocked, lists)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AdBlock())

    init {
        viewModelScope.launch {
            val initial = _list.value
            // A failed read must not leave the browser blank: start from one home tab.
            val read = runCatching { settings.browserTabs() }.onFailure { if (it is CancellationException) throw it }
            val (urls, index) = read.getOrDefault("" to 0)
            // Tabs the user opened before the read finished stay, current one included.
            val now = _list.value
            val extras = now.tabs.filter { it.id != initial.tabs[0].id }
            _list.value = TabList.merge(TabList.decode(urls, index), extras, now.currentId.takeIf { id -> extras.any { it.id == id } })
            // A failed read is not a reason to overwrite what is saved with one home tab.
            if (read.isSuccess) persist()
            _restored.value = true
        }
        viewModelScope.launch {
            combine(settings.adBlockFlow, settings.adBlockOffSitesFlow) { on, off -> on to off }.collect { (on, off) ->
                adBlockOn = on
                offSites = off
                if (on) filterLists.prepare()
                _list.value.tabs.forEach { updateBlockingHere(it) }
            }
        }
    }

    /** Whether private tabs can be offered (needs WebView profiles); asked once the browser opens, as it loads the WebView. */
    val privateTabsSupported: Boolean get() = !privateBroken && supportsPrivate
    private val supportsPrivate: Boolean by lazy { PrivateProfile.supported() }
    @Volatile private var privateBroken = false

    /** A private tab's WebView could not get the private profile: it is closed rather than load in the normal one. */
    fun privateUnavailable(id: Long) {
        privateBroken = true
        _messages.trySend(context.getString(R.string.browser_private_unavailable))
        // Called while the screen is being composed: change the tab list after it.
        main.post { close(id) }
    }

    /** Opens a tab and shows it; false at the cap. */
    fun newTab(private: Boolean, url: String = BROWSER_HOME): Boolean {
        val next = _list.value.open(private, url) ?: return false
        if (private) wipeRetry?.let { main.removeCallbacks(it) }
        _list.value = next
        persist()
        return true
    }

    fun select(id: Long) {
        _list.update { it.select(id) }
        persist()
    }

    fun close(id: Long) {
        val before = _list.value
        _list.update { it.close(id) }
        persist()
        if (TabList.lastPrivateClosed(before, _list.value)) wipePrivateSoon()
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var wipeRetry: Runnable? = null

    /** The private WebView is destroyed as the screen recomposes; the profile can only be deleted after that. */
    private fun wipePrivateSoon() {
        // The profile can stay in use after its WebView is gone (the data is emptied meanwhile); retry for a minute. The sweep on the next browser open deletes it.
        var tries = 0
        val attempt = object : Runnable {
            override fun run() {
                if (_list.value.privateCount == 0 && !PrivateProfile.wipe() && ++tries < 30) main.postDelayed(this, 2000)
            }
        }
        wipeRetry?.let { main.removeCallbacks(it) }
        wipeRetry = attempt
        main.postDelayed(attempt, 500)
    }

    override fun onCleared() {
        wipeRetry?.let { main.removeCallbacks(it) }
        if (_list.value.privateCount > 0) PrivateProfile.wipe()
    }

    private fun persist() {
        val (urls, index) = _list.value.encode()
        viewModelScope.launch { settings.setBrowserTabs(urls, index) }
    }

    fun setAdBlock(on: Boolean) = viewModelScope.launch { settings.setAdBlock(on) }

    fun setAdBlockHere(on: Boolean) {
        val site = current.value.site.value.ifEmpty { return }
        viewModelScope.launch { settings.setAdBlockOnSite(site, on) }
    }

    fun updateFilterLists() = filterLists.refresh()

    /** A request the page makes: true when it must not load. Called off the main thread. */
    fun blocksRequest(tab: BrowserTab, url: String, referer: String?, accept: String?, requestedWith: String?): Boolean {
        if (!tab.blockingHere) return false
        val blocked = AdHosts.blocks(Uri.parse(url).host) ||
            filterLists.filters.value?.blocks(url, referer ?: tab.url, RequestType.infer(url, accept, requestedWith)) == true
        if (blocked) tab.blocked.update { it + 1 }
        return blocked
    }

    /** The page is taking the browser to [url] (a link, a redirect, a pop-up): true to stay put. */
    fun blocksNavigation(tab: BrowserTab, url: String): Boolean {
        if (!tab.blockingHere) return false
        val host = Uri.parse(url).host
        val blocked = AdHosts.blocks(host) || filterLists.filters.value?.blocks(url, tab.url, RequestType.NAVIGATION) == true
        if (blocked) {
            tab.blocked.update { it + 1 }
            _messages.trySend(context.getString(R.string.browser_adblock_stopped, host.orEmpty()))
        }
        return blocked
    }

    private val _redirects = Channel<String>(Channel.CONFLATED)
    /** Pages the browser refused to be sent to: the screen offers to open them anyway. */
    val redirects = _redirects.receiveAsFlow()

    /** The page script saw a tap on a link to [href]. */
    fun onLinkTapped(tab: BrowserTab, href: String, actionable: Boolean) {
        // Every tap is reported, so this is always the latest: [href] is empty for a button or a bare area, [actionable] false for a bare one.
        tab.lastTap = BrowserTab.Tap(href, android.os.SystemClock.elapsedRealtime(), actionable)
    }

    /** A script (not a tapped link or the server) is taking the tab to [target]: true to stay put. */
    fun blocksRedirect(tab: BrowserTab, target: String, isServerRedirect: Boolean, hasGesture: Boolean = false): Boolean {
        val tap = tab.lastTap
        val age = if (tap == null) -1 else android.os.SystemClock.elapsedRealtime() - tap.at
        val blocked = RedirectGuard.blocks(tab.blockingHere, target, tab.url, isServerRedirect, tap?.href, age, hasGesture, tap?.actionable == true)
        if (blocked) _redirects.trySend(target)
        return blocked
    }

    /** A pop-up wants [url]: true to open it in this tab, false when it was dropped. */
    fun allowsPopup(tab: BrowserTab, url: String, userGesture: Boolean): Boolean {
        if (!tab.blockingHere) return true
        if (blocksNavigation(tab, url)) return false
        val tap = tab.lastTap
        val age = if (tap == null) -1 else android.os.SystemClock.elapsedRealtime() - tap.at
        val ok = userGesture && RedirectGuard.allowsPopup(true, url, tap?.href, age)
        if (!ok) _redirects.trySend(url)
        return ok
    }

    /** The ad-hiding stylesheet for a page or frame at [frameUrl]. Called off the main thread. */
    fun hidingCss(tab: BrowserTab, frameUrl: String): String =
        if (!tab.blockingHere) "" else filterLists.filters.value?.css(frameUrl).orEmpty()

    private fun updateBlockingHere(tab: BrowserTab) {
        val site = tab.site.value
        tab.blockingHere = adBlockOn && (site.isEmpty() || !isOff(site, offSites)) &&
            ((filterLists.filters.value?.pageFlags(tab.url) ?: 0) and PageFlags.NETWORK) == 0
    }

    private fun isOff(site: String, off: Set<String>): Boolean =
        off.any { site == it || site.endsWith(".$it") }

    fun onPageStarted(tab: BrowserTab, url: String) {
        val changed = url != tab.url
        tab.url = url
        tab.title = null
        tab.site.value = Uri.parse(url).host?.lowercase()?.removePrefix("www.").orEmpty()
        tab.blocked.value = 0
        updateBlockingHere(tab)
        synchronized(tab.seen) {
            tab.seen.clear()
            tab.partOfStream.clear()
            tab.page++
        }
        tab.videos.value = emptyList()
        // Not a page to reopen: about:blank, data:, error pages.
        if (changed && !tab.private && url.startsWith("http", ignoreCase = true)) persist()
    }

    /** The page changed its address without loading (History API); the tab keeps it so it reopens there. */
    fun onUrlChanged(tab: BrowserTab, url: String) {
        if (url == tab.url || !url.startsWith("http", ignoreCase = true)) return
        tab.url = url
        if (!tab.private) persist()
    }

    /** Every request the page makes, with the page that made it; called off the main thread. */
    fun onRequest(tab: BrowserTab, url: String, referer: String?) {
        val stream = PageVideos.isHlsPlaylist(url)
        if (!stream && !PageVideos.isSniffable(url)) return
        val clean = url.substringBefore('#')
        val forPage = synchronized(tab.seen) {
            if (tab.seen.size >= MAX_VIDEOS || clean in tab.partOfStream || !tab.seen.add(clean)) return
            tab.page
        }
        viewModelScope.launch {
            val from = referer ?: tab.url
            val title = tab.title
            val scan = lookups.withPermit {
                if (stream) directLinks.lookUpStream(clean, title, from, userAgent, tab.private)
                else DirectLinks.StreamScan(listOfNotNull(directLinks.lookUpVideo(clean, referer = from, userAgent = userAgent, private = tab.private)), emptySet())
            }
            // Lookups finish in any order: a stream's audio or piece file may already be listed.
            val partOf = synchronized(tab.seen) {
                if (forPage != tab.page) return@launch
                tab.partOfStream += scan.partOf
                tab.partOfStream.toSet()
            }
            // A quality seen both in its stream's list and on its own: keep the entry with the size estimate.
            tab.videos.update { listed ->
                (listed + scan.items).filter { v -> v.downloadUrl !in partOf }
                    .sortedByDescending { v -> v.filesize }.distinctBy { v -> v.id }
            }
        }
    }

    /** The page started a download (a link, a button, a redirect to a file). */
    fun onDownload(tab: BrowserTab, url: String, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        // blob: / data: files exist only inside the page.
        if (!URLUtil.isNetworkUrl(url)) {
            _messages.trySend(context.getString(R.string.browser_err_blob))
            return
        }
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        // The page showing now is the one that started it.
        val file = directLinks.browserFile(url, name, contentLength.coerceAtLeast(0), referer = tab.url, userAgent = userAgent)
        viewModelScope.launch { queue(listOf(file), tab.private) }
    }

    fun downloadVideo(video: DownloadItem) {
        val private = current.value.private
        viewModelScope.launch { queue(listOf(video), private) }
    }

    /** Like [downloadVideo], but saves only the audio track as .m4a. */
    fun downloadAudio(video: DownloadItem) {
        if (!AudioExtract.canExtract(video.sourceRef) && !AudioExtract.canExtract(video.filename)) return
        val private = current.value.private
        viewModelScope.launch { queue(listOf(directLinks.audioOf(video)), private) }
    }

    private val _ytBusy = MutableStateFlow(false)
    /** True while a YouTube download is being resolved and queued; a second tap meanwhile does nothing. */
    val ytBusy: StateFlow<Boolean> = _ytBusy.asStateFlow()

    /** Downloads the YouTube video on the page at [pageUrl] as audio or video, at the default quality. */
    fun downloadYouTube(pageUrl: String, audio: Boolean) {
        val id = YouTubeLinks.pageVideoId(pageUrl) ?: return
        if (!_ytBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                downloadYouTubeNow(id, audio)
            } finally {
                _ytBusy.value = false
            }
        }
    }

    private suspend fun downloadYouTubeNow(id: String, audio: Boolean) {
        if (!StorageAccess.canWrite(context, settings.downloadDirFlow.first())) {
            _messages.send(context.getString(R.string.add_needs_storage))
            return
        }
        val msg = try {
            when (youTube.enqueue(YouTubeLinks.watchUrl(id), if (audio) EnqueueMode.AUDIO else EnqueueMode.VIDEO, foreground = true)) {
                EnqueueResult.QUEUED -> R.string.yt_queued
                EnqueueResult.ALREADY_QUEUED -> R.string.yt_already_queued
                EnqueueResult.FAILED -> R.string.yt_err_queue
                EnqueueResult.NO_FORMAT -> R.string.yt_err_unavailable
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (errorKind(e)) {
                YouTubeErrorKind.NOT_LINK -> R.string.yt_err_not_link
                YouTubeErrorKind.PLAYLIST -> R.string.yt_err_playlist
                YouTubeErrorKind.SIGN_IN -> R.string.yt_err_sign_in
                YouTubeErrorKind.UNAVAILABLE -> R.string.yt_err_unavailable
                YouTubeErrorKind.NETWORK -> R.string.yt_err_network
                YouTubeErrorKind.BLOCKED -> R.string.yt_err_blocked
                YouTubeErrorKind.GENERIC -> R.string.yt_err_generic
            }
        }
        _messages.send(context.getString(msg))
    }

    /** [private]: the files came from a private tab, so their requests carry the private profile's cookies, never the normal browser's. */
    private suspend fun queue(files: List<DownloadItem>, private: Boolean) {
        if (!StorageAccess.canWrite(context, settings.downloadDirFlow.first())) {
            _messages.send(context.getString(R.string.add_needs_storage))
            return
        }
        files.forEach {
            com.abhinavxt.debforge.download.PrivateRequests.mark(it.id, private)
            controller.enqueue(it, foreground = true)
        }
        files.singleOrNull()?.let { _messages.send(context.getString(R.string.browser_queued, it.filename)) }
            ?: _messages.send(context.resources.getQuantityString(R.plurals.direct_added, files.size, files.size))
    }

    private companion object {
        /** A page streaming in .mp4 pieces would otherwise list hundreds. */
        const val MAX_VIDEOS = 50
        const val LOOKUPS_PARALLEL = 4
    }
}
