package com.abhinavxt.debforge.ui.browser

import com.abhinavxt.debforge.player.rememberVideoLauncher
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.text.format.DateUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import com.abhinavxt.debforge.player.WebStream
import com.abhinavxt.debforge.ui.browse.PlayRequest
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.abhinavxt.debforge.ui.components.dpadEscape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.ByteArrayInputStream
import java.text.NumberFormat
import androidx.compose.ui.viewinterop.AndroidView
import com.abhinavxt.debforge.ui.youtube.LocalDiscoverTopBar
import com.abhinavxt.debforge.ui.youtube.slideAway
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.domain.DirectLinkParser
import com.abhinavxt.debforge.download.AudioExtract
import com.abhinavxt.debforge.domain.YouTubeLinks
import com.abhinavxt.debforge.ui.browse.formatSize

/** Tells the page-tap listener's Kotlin side which link was tapped, so a script's own jump elsewhere can be told apart. */
private const val POPUP_TIMEOUT_MS = 30_000L

private const val LINK_TAP_JS =
    "if(!window.__dfTap){window.__dfTap=1;document.addEventListener('click',function(e){if(!e.isTrusted)return;" +
        // The path crosses shadow roots; the target alone would stop at the shadow host.
        "var p=e.composedPath?e.composedPath():[];if(!p.length&&e.target&&e.target.closest){var n=e.target;while(n){p.push(n);n=n.parentElement}}" +
        "var m=function(el,q){return el&&el.nodeType===1&&el.matches&&el.matches(q)};var a=null,b=false;" +
        "for(var i=0;i<p.length;i++){if(!a&&m(p[i],'a[href]'))a=p[i];if(m(p[i],'a,button,input[type=button],input[type=submit],[role=button]'))b=true}" +
        // A link reports its address; a button or a link without one reports none; any other tap is reported as bare.
        "if(a)DebForgeTap.tapped(a.href,true);else DebForgeTap.tapped('',b)},true)}"

/**
 * A plain browser whose downloads land in DebForge's queue. Magnet links
 * open the Add dialog ([onMagnet]); other app links (intent:, market:) are
 * ignored. Ads are blocked and hidden; the shield in the address bar shows
 * how many and turns it off for a site.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(onMagnet: (String) -> Unit, onOpenDownloads: () -> Unit, onOpenSettings: () -> Unit, activeDownloads: Int, embedded: Boolean = false, viewModel: BrowserViewModel = hiltViewModel()) {
    val tab = viewModel.current.collectAsStateWithLifecycle().value
    // Each tab gets a fresh page (and WebView) state; the one leaving saves its history first.
    // The browser opened with no private tab: delete what a crash left behind.
    LaunchedEffect(Unit) { if (viewModel.tabs.value.none { it.private }) PrivateProfile.sweep() }
    // Above the key: a message sent as a tab goes away (a private tab that cannot open) must still show.
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { viewModel.messages.collect { snackbar.showSnackbar(it) } }
    key(tab) { BrowserPage(tab, snackbar, onMagnet, onOpenDownloads, onOpenSettings, activeDownloads, embedded, viewModel) }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserPage(tab: BrowserTab, snackbar: SnackbarHostState, onMagnet: (String) -> Unit, onOpenDownloads: () -> Unit, onOpenSettings: () -> Unit, activeDownloads: Int, embedded: Boolean, viewModel: BrowserViewModel) {
    val videos by viewModel.videos.collectAsStateWithLifecycle()
    val adBlock by viewModel.adBlock.collectAsStateWithLifecycle()
    val ytBusy by viewModel.ytBusy.collectAsStateWithLifecycle()
    var showAdBlock by remember { mutableStateOf(false) }
    val adHiding = remember { AdHiding { viewModel.hidingCss(tab, it) } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var committed by remember { mutableStateOf(tab.url) }
    var progress by remember { mutableIntStateOf(100) }
    var canGoBack by remember { mutableStateOf(false) }
    var showTabs by remember { mutableStateOf(false) }
    val restored by viewModel.restored.collectAsStateWithLifecycle()
    val tabs by viewModel.tabs.collectAsStateWithLifecycle()
    var showVideos by remember { mutableStateOf(false) }
    val launcher = rememberVideoLauncher()
    var showYouTube by remember { mutableStateOf(false) }
    // YouTube changes the URL without loading a page; `committed` follows it (doUpdateVisitedHistory).
    val onYouTubeVideo = remember(committed) { YouTubeLinks.isVideoPage(committed) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    // Pop-up WebViews not yet destroyed; whatever is left goes with the screen.
    val popupCleanups = remember { mutableListOf<Runnable>() }
    var fullscreen by remember { mutableStateOf<Pair<View, WebChromeClient.CustomViewCallback>?>(null) }
    val activity = LocalContext.current as Activity
    // Every subresource the page (or its service worker) asks for; runs off the main thread.
    fun intercept(request: WebResourceRequest, listVideos: Boolean = true): WebResourceResponse? {
        if (request.isForMainFrame) return null
        val url = request.url.toString()
        val headers = request.requestHeaders
        val referer = headers["Referer"]
        // An empty answer: the ad (and its video) never loads.
        if (viewModel.blocksRequest(tab, url, referer, headers["Accept"], headers["X-Requested-With"])) {
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
        if (listVideos) viewModel.onRequest(tab, url, referer)
        return null
    }
    // Under Discover's header the address bar slides away with it (the page feeds it through nested scroll).
    val topBar = if (embedded) LocalDiscoverTopBar.current else null
    DisposableEffect(topBar) { onDispose { topBar?.let { it.extraHeightReset() } } }

    LaunchedEffect(Unit) {
        viewModel.redirects.collect { target ->
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                activity.getString(R.string.browser_redirect_blocked, Uri.parse(target).host.orEmpty()),
                activity.getString(R.string.action_open),
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) webView?.loadUrl(target)
        }
    }
    BackHandler(enabled = canGoBack) { webView?.goBack() }
    // Declared after the one above, so it wins while a video is full screen.
    BackHandler(enabled = fullscreen != null) {
        fullscreen?.second?.onCustomViewHidden()
        fullscreen = null
    }
    // The app must not enter picture-in-picture over a page's full-screen video.
    DisposableEffect(fullscreen != null) {
        com.abhinavxt.debforge.ui.video.WebFullscreen.set(fullscreen != null)
        onDispose { com.abhinavxt.debforge.ui.video.WebFullscreen.set(false) }
    }
    // A page's player went full screen: its view covers the whole window, in landscape, bars hidden.
    DisposableEffect(fullscreen) {
        val view = fullscreen?.first ?: return@DisposableEffect onDispose {}
        val decor = activity.window.decorView as ViewGroup
        val bars = WindowInsetsControllerCompat(activity.window, decor)
        val orientation = activity.requestedOrientation
        // The page's view covers the bar, so the found-videos button is drawn on top of it, centred: players keep their icons in the corners.
        // It hides after a few seconds and comes back on any touch (touches still go to the page).
        val touched = mutableIntStateOf(0)
        val box = object : android.widget.FrameLayout(activity) {
            override fun onInterceptTouchEvent(ev: android.view.MotionEvent): Boolean {
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) touched.intValue++
                return false
            }
        }
        box.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        box.addView(androidx.compose.ui.platform.ComposeView(activity).apply {
            setContent {
                com.abhinavxt.debforge.ui.theme.DebforgeTheme(darkTheme = true) {
                    val found by viewModel.videos.collectAsStateWithLifecycle()
                    var shown by remember { mutableStateOf(true) }
                    LaunchedEffect(touched.intValue) { shown = true; kotlinx.coroutines.delay(4000); shown = false }
                    androidx.compose.animation.AnimatedVisibility(found.isNotEmpty() && shown, Modifier.padding(16.dp)) {
                        ExtendedFloatingActionButton(
                            onClick = { showVideos = true },
                            icon = { Icon(Icons.Filled.Download, contentDescription = null) },
                            text = { Text(pluralStringResource(R.plurals.browser_videos_n, found.size, found.size)) }
                        )
                    }
                }
            }
        }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL))
        decor.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            box.removeView(view)
            decor.removeView(box)
            bars.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = orientation
        }
    }
    // Pages that play through a service worker (cinejoy) fetch their stream there, which the WebViewClient never sees.
    DisposableEffect(Unit) {
        val workers = android.webkit.ServiceWorkerController.getInstance()
        // A normal site's worker still running while a private tab shows is only ad-blocked, never listed on the private tab.
        workers.setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = intercept(request, listVideos = !tab.private)
        })
        // The private profile has its own controller, set while a private tab shows and cleared before the profile is deleted.
        val privateWorkers = if (tab.private) runCatching { PrivateProfile.workers() }.getOrNull() else null
        privateWorkers?.setServiceWorkerClient(object : android.webkit.ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = intercept(request)
        })
        onDispose { workers.setServiceWorkerClient(null); privateWorkers?.setServiceWorkerClient(null) }
    }
    DisposableEffect(Unit) {
        onDispose {
            popupCleanups.toList().forEach { it.run() }
            webView?.let { w -> tab.webState = android.os.Bundle().also { w.saveState(it) } }
            // destroy() on a view still in the window is deferred; the private profile cannot be deleted until it is really gone.
            webView?.let { (it.parent as? ViewGroup)?.removeView(it); if (tab.private) it.clearCache(true); it.destroy() }
        }
    }

    Scaffold(
        // Embedded under another screen's header, which already clears the system bars.
        contentWindowInsets = if (embedded) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onYouTubeVideo) {
                    ExtendedFloatingActionButton(
                        // Busy: the resolve is running; a second tap does nothing.
                        onClick = { if (!ytBusy) showYouTube = true },
                        icon = {
                            if (ytBusy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Filled.Download, contentDescription = null)
                        },
                        text = { Text(stringResource(R.string.browser_yt_download)) }
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.then(if (topBar != null) Modifier.slideAway(topBar, extra = true) else Modifier)
                .fillMaxWidth().padding(horizontal = 4.dp).onPreviewKeyEvent { e ->
                    // D-pad down from the bar enters the page; the page is not a focus target until then.
                    if (e.key == Key.DirectionDown) {
                        if (e.type == KeyEventType.KeyDown) webView?.let { w ->
                            w.isFocusable = true
                            w.isFocusableInTouchMode = true
                            w.requestFocus()
                        }
                        webView != null
                    } else false
                },
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { webView?.goBack() }, enabled = canGoBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.page_back))
                }
                AddressPill(
                    committed = committed,
                    private = tab.private,
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                    onGo = { typed ->
                        if (typed.isNotBlank()) webView?.loadUrl(DirectLinkParser.addressToUrl(typed))
                        keyboard?.hide()
                        focus.clearFocus()
                    }
                )
                // Found videos live in the bar, not a floating button: that covered the page player's own controls.
                if (videos.isNotEmpty()) {
                    BadgedBox(badge = { Badge(Modifier.offset(x = (-8).dp, y = 8.dp)) { Text("${videos.size}") } }) {
                        FilledTonalIconButton(onClick = { showVideos = true }) {
                            Icon(Icons.Filled.Download, contentDescription = pluralStringResource(R.plurals.browser_videos_n, videos.size, videos.size))
                        }
                    }
                }
                TabCountButton(tabs.size) { showTabs = true }
                val adBlockOn = adBlock.enabled && adBlock.onHere
                // The badge sits on the button, outside its round clip.
                BadgedBox(badge = {
                    if (adBlockOn && adBlock.blocked > 0) {
                        Badge(Modifier.offset(x = (-8).dp, y = 8.dp)) { Text(if (adBlock.blocked > 99) "99+" else "${adBlock.blocked}") }
                    }
                }) {
                    IconButton(onClick = { showAdBlock = true }) {
                        Icon(
                            // Off is a quiet outline, not a slashed shield: a working site is not an error.
                            if (adBlockOn) Icons.Filled.Shield else Icons.Outlined.Shield,
                            contentDescription = stringResource(R.string.browser_adblock),
                            tint = if (adBlockOn) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                BrowserOverflow(onReload = { webView?.reload() }, onOpenDownloads, onOpenSettings, activeDownloads)
            }
            AnimatedVisibility(visible = progress < 100, enter = fadeIn(), exit = fadeOut()) {
                val shown by animateFloatAsState(progress / 100f, label = "pageProgress")
                LinearProgressIndicator(progress = { shown }, modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f)) {
                // Not before the saved tabs are read: a home page loaded now would be thrown away.
                if (restored) AndroidView<View>(
                    // The page scrolls with the arrows; at its ends they leave it instead of being swallowed.
                    modifier = Modifier.fillMaxSize().onPreviewKeyEvent { e ->
                        val w = webView
                        val dir = when (e.key) {
                            Key.DirectionDown -> if (w != null && !w.canScrollVertically(1)) FocusDirection.Down else null
                            Key.DirectionUp -> if (w != null && !w.canScrollVertically(-1)) FocusDirection.Up else null
                            else -> null
                        }
                        if (dir == null) false else {
                            if (e.type == KeyEventType.KeyDown) focus.moveFocus(dir)
                            true
                        }
                    },
                    factory = { ctx ->
                        val fresh = WebView(ctx)
                        // First, before anything is loaded or configured. A private tab never falls back to the normal profile.
                        val privateBound = tab.private && PrivateProfile.bind(fresh)
                        if (tab.private && !privateBound) {
                            fresh.destroy()
                            viewModel.privateUnavailable(tab.id)
                            return@AndroidView View(ctx)
                        }
                        fresh.apply {
                            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            // The Discover bar follows the finger on the page (never consumed here).
                            if (topBar != null) setOnScrollChangeListener { _, _, y, _, _ -> if (y == 0) topBar.pageAtTop() }
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // Pop-ups arrive in onCreateWindow, where ad ones are dropped.
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            addJavascriptInterface(object {
                                @JavascriptInterface fun tapped(href: String, actionable: Boolean) = viewModel.onLinkTapped(tab, href, actionable)
                            }, "DebForgeTap")
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                                WebViewCompat.addDocumentStartJavaScript(this, LINK_TAP_JS, setOf("*"))
                            }
                            viewModel.userAgent = settings.userAgentString
                            // Logins that go through another site (Google, a CDN) need these.
                            (if (privateBound) PrivateProfile.cookies() else CookieManager.getInstance()).setAcceptThirdPartyCookies(this, true)
                            adHiding.install(this)
                            // Not a D-pad focus target until the user steps in from the address bar or touches the page,
                            // so selecting the tab never drops focus into the page.
                            isFocusable = false
                            isFocusableInTouchMode = false
                            setOnTouchListener { v, ev ->
                                if (ev.action == MotionEvent.ACTION_DOWN) { v.isFocusable = true; v.isFocusableInTouchMode = true }
                                if (topBar != null) when (ev.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> topBar.touchDown(ev.rawY)
                                    MotionEvent.ACTION_MOVE -> topBar.touchMove(ev.rawY, v.canScrollVertically(1))
                                }
                                false
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url.toString()
                                    if (url.startsWith("magnet:", ignoreCase = true)) {
                                        onMagnet(url)
                                        return true
                                    }
                                    if (request.url.scheme !in setOf("http", "https")) return true
                                    // Pop-unders and redirects to ad and scam pages go nowhere.
                                    if (!request.isForMainFrame) return false
                                    return viewModel.blocksNavigation(tab, url) || viewModel.blocksRedirect(tab, url, request.isRedirect, request.hasGesture())
                                }

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                                    intercept(request)

                                override fun onPageCommitVisible(view: WebView, url: String) {
                                    adHiding.onPageVisible(view)
                                }

                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    viewModel.onPageStarted(tab, url)
                                    // Without document-start scripts the listener goes in as the page starts (the script installs once).
                                    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) view.evaluateJavascript(LINK_TAP_JS, null)
                                }

                                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                                    canGoBack = view.canGoBack()
                                    committed = url
                                    viewModel.onUrlChanged(tab, url)
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    progress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView, title: String?) {
                                    tab.title = title
                                }

                                override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                                    // A window opened for a tapped link opens here; any other is an ad.
                                    val popup = WebView(view.context)
                                    // A private tab's pop-up must use the private profile too, or it is not opened.
                                    if (tab.private && !PrivateProfile.bind(popup)) { popup.destroy(); return false }
                                    var done = false
                                    val main = android.os.Handler(android.os.Looper.getMainLooper())
                                    var destroyed = false
                                    val destroy = object : Runnable {
                                        override fun run() {
                                            if (destroyed) return
                                            destroyed = true
                                            popupCleanups.remove(this)
                                            main.removeCallbacks(this)
                                            popup.stopLoading(); popup.destroy()
                                        }
                                    }
                                    popupCleanups += destroy
                                    // A pop-up that never reaches an http(s) address (window.open(''), about:blank) must not live on.
                                    main.postDelayed(destroy, POPUP_TIMEOUT_MS)
                                    // A pop-up still loading or navigating (a slow OAuth or payment step) gets more time.
                                    fun extend() { if (!destroyed) { main.removeCallbacks(destroy); main.postDelayed(destroy, POPUP_TIMEOUT_MS) } }
                                    fun first(url: String) {
                                        // about:blank first, the real address after: wait for it.
                                        if (done || !url.startsWith("http", ignoreCase = true)) return
                                        done = true
                                        main.post(destroy)
                                        if (viewModel.allowsPopup(tab, url, isUserGesture)) view.loadUrl(url)
                                    }
                                    popup.webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                                            first(r.url.toString()); return true
                                        }
                                        override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) { extend(); first(url) }
                                    }
                                    popup.webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(v: WebView, newProgress: Int) { extend() }
                                    }
                                    (resultMsg.obj as WebView.WebViewTransport).webView = popup
                                    resultMsg.sendToTarget()
                                    return true
                                }

                                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                                    fullscreen = view to callback
                                }

                                override fun onHideCustomView() {
                                    fullscreen = null
                                }
                            }
                            setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
                                // A load that turned into a download never finishes: the page stays as it was.
                                progress = 100
                                committed = this.url ?: committed
                                viewModel.onDownload(tab, url, contentDisposition, mimeType, contentLength)
                            }
                            val saved = tab.webState
                            if (saved != null && restoreState(saved) != null) {
                                canGoBack = canGoBack()
                                committed = url ?: committed
                            } else loadUrl(tab.url)
                            webView = this
                        }
                    }
                )
            }
        }
    }

    if (showTabs) {
        TabsSheet(
            tabs = tabs,
            currentId = tab.id,
            privateSupported = viewModel.privateTabsSupported,
            onNewTab = {
                if (viewModel.newTab(private = false)) showTabs = false
                else scope.launch { showTabs = false; snackbar.showSnackbar(activity.getString(R.string.browser_tabs_full)) }
            },
            onNewPrivateTab = {
                if (viewModel.newTab(private = true)) showTabs = false
                else scope.launch { showTabs = false; snackbar.showSnackbar(activity.getString(R.string.browser_tabs_full)) }
            },
            onSelect = viewModel::select,
            onClose = viewModel::close,
            onDismiss = { showTabs = false }
        )
    }

    if (showAdBlock) {
        AdBlockSheet(
            state = adBlock,
            onDismiss = { showAdBlock = false },
            onEnabled = { viewModel.setAdBlock(it); webView?.reload() },
            onHere = { viewModel.setAdBlockHere(it); webView?.reload() },
            onUpdate = viewModel::updateFilterLists
        )
    }

    if (showYouTube && onYouTubeVideo) {
        ModalBottomSheet(onDismissRequest = { showYouTube = false }) {
            Text(
                stringResource(R.string.browser_yt_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.browser_yt_audio)) },
                trailingContent = { Icon(Icons.Filled.Download, contentDescription = null) },
                modifier = Modifier.clickable {
                    viewModel.downloadYouTube(committed, audio = true)
                    showYouTube = false
                }
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.browser_yt_video)) },
                trailingContent = { Icon(Icons.Filled.Download, contentDescription = null) },
                modifier = Modifier.clickable {
                    viewModel.downloadYouTube(committed, audio = false)
                    showYouTube = false
                }
            )
        }
    }

    if (showVideos) {
        ModalBottomSheet(onDismissRequest = { showVideos = false }) {
            Text(
                stringResource(R.string.browser_videos_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            LazyColumn {
                items(videos, key = { it.id }) { v ->
                    ListItem(
                        headlineContent = { Text(v.filename, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            // A stream's size is bitrate x length: close, not exact.
                            val approx = if (v.sourceRef.startsWith(DirectLinkParser.HLS_PREFIX)) "~" else ""
                            Text(if (v.filesize > 0) "$approx${formatSize(v.filesize)} · ${v.host}" else v.host)
                        },
                        trailingContent = {
                            Row {
                                IconButton(onClick = {
                                    val url = v.downloadUrl ?: v.sourceRef.removePrefix(DirectLinkParser.HLS_PREFIX)
                                    val web = WebStream.of(v, url)
                                    // No item: a page's link is not a library file (no saved position, history or scrobble).
                                    launcher.open(
                                        activity,
                                        PlayRequest(Uri.parse(web.playUrl(url)), v.filename, web = web)
                                    )
                                    showVideos = false
                                }) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.browser_video_play_cd))
                                }
                                // Audio is only extracted from MP4-family files (not HLS, webm, mkv, unknown).
                                if (AudioExtract.canExtract(v.sourceRef) || AudioExtract.canExtract(v.filename)) {
                                    IconButton(onClick = {
                                        viewModel.downloadAudio(v)
                                        showVideos = false
                                    }) {
                                        Icon(Icons.Filled.AudioFile, contentDescription = stringResource(R.string.browser_video_audio_cd))
                                    }
                                }
                                IconButton(onClick = {
                                    viewModel.downloadVideo(v)
                                    showVideos = false
                                }) {
                                    Icon(Icons.Filled.Download, contentDescription = stringResource(R.string.browser_video_download_cd))
                                }
                            }
                        },
                        modifier = Modifier.clickable {
                            viewModel.downloadVideo(v)
                            showVideos = false
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdBlockSheet(
    state: BrowserViewModel.AdBlock,
    onDismiss: () -> Unit,
    onEnabled: (Boolean) -> Unit,
    onHere: (Boolean) -> Unit,
    onUpdate: () -> Unit
) {
    // Rows on the sheet's own colour, not a band of surface colour.
    val rowColors = ListItemDefaults.colors(containerColor = Color.Transparent)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.browser_adblock),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        if (state.enabled && state.onHere) {
            Text(
                pluralStringResource(R.plurals.browser_adblock_blocked_n, state.blocked, state.blocked),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        ListItem(
            colors = rowColors,
            headlineContent = { Text(stringResource(R.string.browser_adblock_block)) },
            supportingContent = { Text(stringResource(R.string.browser_adblock_block_detail)) },
            trailingContent = { Switch(checked = state.enabled, onCheckedChange = onEnabled) }
        )
        if (state.enabled && state.site.isNotEmpty()) {
            ListItem(
                colors = rowColors,
                headlineContent = { Text(stringResource(R.string.browser_adblock_on_site, state.site)) },
                supportingContent = { Text(stringResource(R.string.browser_adblock_on_site_detail)) },
                trailingContent = { Switch(checked = state.onHere, onCheckedChange = onHere) }
            )
        }
        if (state.enabled) {
            val lists = state.lists
            ListItem(
                colors = rowColors,
                headlineContent = { Text(stringResource(R.string.browser_adblock_lists)) },
                supportingContent = {
                    Text(
                        when {
                            lists.updating -> stringResource(R.string.browser_adblock_lists_updating)
                            lists.failed && lists.filterCount == 0 -> stringResource(R.string.browser_adblock_lists_failed_none)
                            lists.failed -> stringResource(R.string.browser_adblock_lists_failed)
                            lists.filterCount == 0 -> stringResource(R.string.browser_adblock_lists_none)
                            else -> stringResource(
                                R.string.browser_adblock_lists_detail,
                                NumberFormat.getInstance().format(lists.filterCount),
                                DateUtils.getRelativeTimeSpanString(lists.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                            )
                        }
                    )
                },
                trailingContent = {
                    if (lists.updating) CircularProgressIndicator(Modifier.padding(horizontal = 12.dp).size(24.dp), strokeWidth = 2.dp)
                    else TextButton(onClick = onUpdate) { Text(stringResource(R.string.browser_adblock_update)) }
                }
            )
        }
    }
}

/** Downloads and Settings behind one button, so the address pill keeps its room. */
@Composable
private fun BrowserOverflow(onReload: () -> Unit, onOpenDownloads: () -> Unit, onOpenSettings: () -> Unit, activeCount: Int) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            BadgedBox(badge = { if (activeCount > 0) Badge { Text("$activeCount") } }) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.browse_more_actions))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_refresh)) },
                leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                onClick = { open = false; onReload() }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shell_cd_downloads) + if (activeCount > 0) " ($activeCount)" else "") },
                leadingIcon = { Icon(Icons.Filled.Download, null) },
                onClick = { open = false; onOpenDownloads() }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shell_cd_settings)) },
                leadingIcon = { Icon(Icons.Filled.Settings, null) },
                onClick = { open = false; onOpenSettings() }
            )
        }
    }
}

/** What the address bar shows at rest for a committed URL. */
internal data class AddressParts(val host: String?, val tail: String, val warn: Boolean)

/**
 * Splits a committed URL for display: the host (no scheme, never the userinfo),
 * the path/query as a tail, and whether the page is plain http. Anything that is
 * not an http(s) URL with a host comes back as the raw string, with no warning.
 */
internal fun addressParts(url: String): AddressParts {
    val raw = AddressParts(null, url, false)
    val m = Regex("^(https?)://([^/?#]*)(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(url) ?: return raw
    val authority = m.groupValues[2].substringAfterLast('@')
    if (authority.any { it.isWhitespace() || it.isISOControl() }) return raw
    val host = percentDecode(authority)
    val name = if (host.startsWith("[")) host.substringBefore(']').drop(1) else host.substringBeforeLast(':')
    if (name.isEmpty() || host.startsWith(":")) return raw
    val tail = m.groupValues[3].let { if (it == "/") "" else it }
    return AddressParts(host, tail, m.groupValues[1].equals("http", ignoreCase = true))
}

private fun percentDecode(s: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = if (s[i] == '%' && i + 3 <= s.length) s.substring(i + 1, i + 3).toIntOrNull(16)?.toChar() else null
        if (c != null && (c.isLetterOrDigit() && c.code < 0x80 || c == '.' || c == '-')) {
            out.append(c); i += 3
        } else {
            out.append(s[i]); i++
        }
    }
    return out.toString()
}

/**
 * The address bar: a filled pill like the Library's search field. At rest it
 * shows the host of the page the WebView has committed, in bold, with the path
 * muted; focused, the full URL with everything selected. It never reflects
 * uncommitted typing, and warns only for plain http.
 */
@Composable
private fun AddressPill(committed: String, private: Boolean, modifier: Modifier, onGo: (String) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val cs = MaterialTheme.colorScheme
    var field by remember { mutableStateOf(TextFieldValue(committed)) }
    // Focus selects the whole URL; losing it without submitting drops the edit.
    LaunchedEffect(focused) {
        field = TextFieldValue(committed, if (focused) TextRange(0, committed.length) else TextRange.Zero)
    }
    LaunchedEffect(committed) { if (!focused) field = TextFieldValue(committed) }
    val parts = remember(committed) { addressParts(committed) }
    Row(
        modifier.fillMaxWidth().clip(CircleShape).background(if (private) cs.tertiaryContainer else cs.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically
    ) {
    TextField(
        value = if (focused) field else TextFieldValue(""),
        onValueChange = { field = it },
        // A hardware Enter (keyboard, TV remote) goes on key up and is eaten whole: otherwise the field submits on
        // key down, drops focus, and the key up clicks whatever got focus next (the Downloads button).
        modifier = Modifier.weight(1f).dpadEscape(field).onPreviewKeyEvent { e ->
            if (e.key != Key.Enter && e.key != Key.NumPadEnter) return@onPreviewKeyEvent false
            if (e.type == KeyEventType.KeyUp) onGo(field.text)
            true
        },
        interactionSource = source,
        singleLine = true,
        shape = CircleShape,
        placeholder = {
            if (committed.isBlank() || focused) {
                Text(stringResource(R.string.browser_address_hint), maxLines = 1)
            } else {
                RestingAddress(parts, cs.onSurface, cs.onSurfaceVariant)
            }
        },
        // No slot at all without a warning: an empty lambda still reserves 48dp.
        leadingIcon = if (parts.warn) {
            { Icon(Icons.Filled.Warning, stringResource(R.string.browser_connection_not_secure), Modifier.size(20.dp), tint = cs.error) }
        } else if (private) {
            { Icon(Icons.Filled.VisibilityOff, stringResource(R.string.browser_new_private_tab), Modifier.size(20.dp)) }
        } else null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo(field.text) }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent
        )
    )
    }
}

/** The host always shows its end: if it does not fit, its start is cut; the path goes first. */
@Composable
private fun RestingAddress(parts: AddressParts, hostColor: Color, restColor: Color) {
    val host = parts.host
    if (host == null) {
        Text(parts.tail, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxPx = constraints.maxWidth
        val hostStyle = SpanStyle(color = hostColor, fontWeight = FontWeight.SemiBold)
        fun width(text: AnnotatedString) = measurer.measure(text, style, maxLines = 1, softWrap = false).size.width
        fun hostText(h: String) = buildAnnotatedString { withStyle(hostStyle) { append(h) } }
        if (width(hostText(host)) <= maxPx) {
            Text(
                buildAnnotatedString {
                    withStyle(hostStyle) { append(host) }
                    withStyle(SpanStyle(color = restColor)) { append(parts.tail) }
                },
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        } else {
            var lo = 1
            var hi = host.length
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (width(hostText("\u2026" + host.takeLast(mid))) <= maxPx) lo = mid else hi = mid - 1
            }
            Text(hostText("\u2026" + host.takeLast(lo)), maxLines = 1, softWrap = false)
        }
    }
}
