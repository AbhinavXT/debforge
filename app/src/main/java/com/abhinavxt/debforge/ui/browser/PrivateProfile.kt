package com.abhinavxt.debforge.ui.browser

import android.webkit.CookieManager
import android.webkit.ServiceWorkerController
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Private tabs share one on-disk WebView profile. When the last private tab closes its cookies and storage are emptied (the WebView's cache is cleared as it is destroyed)
 * and the profile is deleted if the WebView allows it; otherwise it is deleted the next time the browser opens with no private tab (as after a crash). Main thread only.
 * Never touch this at app start: it loads Chromium.
 */
internal object PrivateProfile {
    const val NAME = "private"

    fun supported(): Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Must run on a fresh WebView, before it loads anything. False when the profile could not be set. */
    fun bind(webView: WebView): Boolean = runCatching { WebViewCompat.setProfile(webView, NAME) }.isSuccess

    fun cookies(): CookieManager = ProfileStore.getInstance().getOrCreateProfile(NAME).cookieManager

    fun workers(): ServiceWorkerController = ProfileStore.getInstance().getOrCreateProfile(NAME).serviceWorkerController

    /** Deletes the profile's cookies, storage and cache; false while the profile is still in use (see below): [sweep] catches that later. */
    fun wipe(): Boolean {
        if (!supported()) return false
        if (runCatching { ProfileStore.getInstance().deleteProfile(NAME) }.getOrDefault(false)) return true
        // The profile stays "in use" for the rest of the process on current WebViews, even after the WebView is destroyed:
        // empty what a page could have kept (cookies, local storage) now; the profile itself goes at the next sweep.
        runCatching {
            ProfileStore.getInstance().getProfile(NAME)?.let {
                it.cookieManager.removeAllCookies(null)
                it.cookieManager.flush()
                it.webStorage.deleteAllData()
            }
        }
        return false
    }

    /** For when the browser opens with no private tab: whatever a crash left behind goes. */
    fun sweep() {
        if (supported() && runCatching { NAME in ProfileStore.getInstance().allProfileNames }.getOrDefault(false)) wipe()
    }
}
