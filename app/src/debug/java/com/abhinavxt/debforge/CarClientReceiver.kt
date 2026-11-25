package com.abhinavxt.debforge

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.util.Log
import com.abhinavxt.debforge.player.BackgroundPlaybackService

/**
 * Debug builds only: a stand-in for Android Auto. Binds the playback service with the platform MediaBrowser, as a car
 * does, stays bound, and prints to logcat tag "CarClient". Only adb may send to it:
 *
 *   adb shell am broadcast -n com.abhinavxt.debforge/.CarClientReceiver --es cmd connect
 *   ... --es cmd ls [--es id root]   ... --es cmd playid --es id 'play/tracks/...'   ... --es cmd play | pause | next | previous | state
 *   ... --es cmd disconnect
 *
 * It runs inside the app (same uid), so it does not exercise the signature check or a background start on behalf of a car.
 */
class CarClientReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val id = intent.getStringExtra("id")
        when (val cmd = intent.getStringExtra("cmd")) {
            "connect" -> connect(app)
            "disconnect" -> { browser?.disconnect(); browser = null; controller?.unregisterCallback(watcher); controller = null; log("disconnected") }
            "ls" -> browser?.takeIf { it.isConnected }?.let { list(it, id ?: it.root) } ?: log("not connected")
            else -> {
                val c = controller ?: return log("not connected")
                when (cmd) {
                    "playid" -> c.transportControls.playFromMediaId(id.orEmpty(), null)
                    "play" -> c.transportControls.play()
                    "pause" -> c.transportControls.pause()
                    "next" -> c.transportControls.skipToNext()
                    "previous" -> c.transportControls.skipToPrevious()
                    "state" -> state(c)
                    else -> log("unknown cmd $cmd")
                }
            }
        }
    }

    private fun connect(app: Context) {
        if (browser != null) return log("already connecting or connected")
        browser = MediaBrowser(app, ComponentName(app, BackgroundPlaybackService::class.java), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                val b = browser ?: return
                log("connected, root=${b.root}")
                controller = MediaController(app, b.sessionToken).also { it.registerCallback(watcher); state(it) }
            }
            override fun onConnectionFailed() { log("connection failed"); browser = null }
            override fun onConnectionSuspended() { log("connection suspended"); controller = null }
        }, null).also { it.connect() }
    }

    private fun list(b: MediaBrowser, id: String) {
        b.unsubscribe(id)
        b.subscribe(id, object : MediaBrowser.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String, children: MutableList<MediaBrowser.MediaItem>) {
                log("$parentId: ${children.size} children")
                children.forEach { log("  ${if (it.isBrowsable) "[dir]" else "[play]"} ${it.mediaId}  ${it.description.title} / ${it.description.subtitle}") }
            }
            override fun onError(parentId: String) = log("$parentId: error")
        })
    }

    private companion object {
        var browser: MediaBrowser? = null
        var controller: MediaController? = null
        val watcher = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: android.media.session.PlaybackState?) { controller?.let { state(it) } }
            override fun onMetadataChanged(metadata: MediaMetadata?) { controller?.let { state(it) } }
            override fun onSessionDestroyed() = log("SESSION DESTROYED")
        }

        fun state(c: MediaController) = log(
            "state=${c.playbackState?.state} pos=${c.playbackState?.position} title=${c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)} queue=${c.queue?.size}"
        )

        fun log(s: String) { Log.i("CarClient", s) }
    }
}
