package com.abhinavxt.debforge.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource

/** Media sources for a video found in the browser: the page's headers on every request, and an HLS quality's separate audio merged in. */
internal fun webMediaSourceFactory(
    context: Context,
    base: DefaultMediaSourceFactory,
    web: WebStream
): MediaSource.Factory {
    val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(web.headers)
    web.headers["User-Agent"]?.let { http.setUserAgent(it) }
    val data = DefaultDataSource.Factory(context, http)
    base.setDataSourceFactory(data)
    val audio = web.audioUrl ?: return base
    val hls = HlsMediaSource.Factory(data)
    return object : MediaSource.Factory by base {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource =
            MergingMediaSource(base.createMediaSource(mediaItem), hls.createMediaSource(MediaItem.fromUri(audio)))
    }
}
