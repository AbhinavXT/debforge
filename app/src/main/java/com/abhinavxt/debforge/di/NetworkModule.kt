package com.abhinavxt.debforge.di

import android.util.Log
import android.webkit.CookieManager
import com.abhinavxt.debforge.BuildConfig
import com.abhinavxt.debforge.data.net.BlockingCalls
import com.squareup.moshi.Moshi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideMoshi(): Moshi = Moshi.Builder().build()

    /**
     * Base client for provider API calls. Deliberately has NO auth: each
     * provider derives its own client from this one via newBuilder() and adds
     * an AuthInterceptor bound to its own token (see ProviderModule). Derived
     * clients share this client's connection pool and dispatcher.
     *
     * Logging redacts `token=` query params — TorBox's requestdl endpoints take
     * the API key in the URL, and BASIC logging prints URLs to logcat.
     */
    @Provides
    @Singleton
    @ApiHttpClient
    fun provideApiOkHttp(): OkHttpClient {
        val logging = HttpLoggingInterceptor { message ->
            Log.d("OkHttp", TOKEN_PARAM.replace(message, "$1=***"))
        }.apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }
        return OkHttpClient.Builder()
            .addInterceptor(logging)
            .eventListenerFactory(BlockingCalls.eventListenerFactory)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Auth-FREE client for downloading file bytes. No AuthInterceptor (don't
     * leak API tokens to CDN/hoster domains). readTimeout is a per-read
     * inactivity window — a long stream is fine as long as bytes keep arriving;
     * we fail only after 60s of silence. No callTimeout (whole-call cap), since
     * a multi-GB file legitimately takes a long time.
     *
     * ConnectionPool sized to 32 idle / 5 min keepalive: with 16 parallel chunks
     * per file plus the probe call, the default pool (5 idle) overflows and
     * we'd churn TCP+TLS handshakes between files to the same host.
     *
     * Carries the in-app browser's cookies, so a file found behind a site's
     * login downloads like it would in the browser.
     */
    @Provides
    @Singleton
    @DownloadHttpClient
    fun provideDownloadOkHttp(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(32, 5L, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .eventListenerFactory(BlockingCalls.eventListenerFactory)
            .addInterceptor(com.abhinavxt.debforge.download.PrivateRequests.interceptor)
            .cookieJar(BrowserCookies)
            .build()

    /** Read-only: downloads never change the browser's cookies. */
    private object BrowserCookies : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            // No WebView installed (some TVs): no cookies.
            // A private tab's calls read the private profile (empty when it cannot be reached): never the normal browser's cookies.
            val private = com.abhinavxt.debforge.download.PrivateRequests.isActive()
            val header = runCatching {
                if (private) com.abhinavxt.debforge.ui.browser.PrivateProfile.cookies().getCookie(url.toString())
                else CookieManager.getInstance().getCookie(url.toString())
            }.getOrNull()
                ?: return emptyList()
            return header.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
    }

    private val TOKEN_PARAM = Regex("""\b(token|apikey|api_key)=[^&\s]+""", RegexOption.IGNORE_CASE)
}
