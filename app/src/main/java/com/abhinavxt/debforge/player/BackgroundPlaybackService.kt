package com.abhinavxt.debforge.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.media3.session.DefaultMediaNotificationProvider
import kotlinx.coroutines.delay
import android.os.Bundle
import com.abhinavxt.debforge.R
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.abhinavxt.debforge.data.playback.AudioLists
import com.abhinavxt.debforge.data.prefs.SettingsStore
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import com.abhinavxt.debforge.player.session.VideoSession
import com.abhinavxt.debforge.player.car.CarAccess
import com.abhinavxt.debforge.player.car.CarLibrary
import com.abhinavxt.debforge.player.car.pageOf
import androidx.media3.common.MediaItem
import androidx.media3.session.LibraryResult
import com.google.common.util.concurrent.SettableFuture
import android.os.Process
import android.os.IBinder

/**
 * Keeps the player's sound going after the user leaves it (Home, another
 * app, screen off) when "Keep playing in the background" is on.
 *
 * The player itself stays owned by the video engine
 * ([com.abhinavxt.debforge.player.session.VideoSession]; or the audio player),
 * which hands it over in [BackgroundPlayback.player] before starting this
 * service and takes it back (stopping the service) when its screen returns. The service only adds a media
 * session around it: Media3 then shows the media notification, keeps the
 * process in the foreground while playing, and wires lock-screen, Bluetooth
 * and headset controls.
 *
 * A car (Android Auto) binds the service and keeps it alive past its stop, holding on to the session it was given at
 * first. So the audio session, once there, lives until the service is destroyed and only its player is swapped: the
 * handed-over one ([attach]) or an [IdlePlayer] ([detach]). A video gets a session of its own that a car never sees.
 * Without a binding a stop destroys the service right after [detach].
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class BackgroundPlaybackService : MediaLibraryService() {

    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var audio: AudioPlayer
    @Inject lateinit var audioLists: AudioLists

    @Inject lateinit var video: VideoSession
    @Inject lateinit var carLibrary: CarLibrary

    /** The audio session; made with the first audio, or for a car that binds before any. */
    private var library: MediaLibrarySession? = null
    /** The session of a video in the background. */
    private var videoSession: MediaLibrarySession? = null
    /** The player handed over and in use; null while the service is only bound, or ending. */
    private var attached: Player? = null
    private val idle by lazy { IdlePlayer { playFromIdle() } }
    /** The session of [attached]. */
    private val session: MediaLibrarySession? get() = if (attached == null) null else if (isAudio) library else videoSession

    /** A player is handed over, so the service is started, not merely bound by a car. */
    val isUp: Boolean get() = attached != null

    /** A live session answers media keys. */
    val hasSession: Boolean get() = library != null || videoSession != null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The video's notification: a TV returns to its player screen, a phone or tablet to the app's watch page. */
    private fun videoOpenIntent(): Intent {
        val tv = (getSystemService(UI_MODE_SERVICE) as android.app.UiModeManager).currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
        return if (tv) {
            Intent(this, PlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } else {
            Intent(this, com.abhinavxt.debforge.MainActivity::class.java)
                .putExtra(VideoLauncher.EXTRA_OPEN_VIDEO, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    override fun onCreate() {
        super.onCreate()
        BackgroundPlayback.service = this
        setListener(object : MediaSessionService.Listener {
            override fun onForegroundServiceStartNotAllowedException() = onForegroundRefused()
        })
        // No attach() here: a bind alone (car, System UI, Bluetooth) must not take a stale player, or isUp would say
        // "started" and a later play would skip startForegroundService. onStartCommand attaches.
    }

    /** A browse list of the car's changed; nothing to do when no car ever had a session. */
    fun childrenChanged(parentId: String, count: Int) {
        library?.notifyChildrenChanged(parentId, count, null)
    }

    /** Puts the handed-over player into its session, in place of what was there. */
    private fun attach() {
        val player = BackgroundPlayback.player
        if (player === attached) return
        detach()
        if (player == null) return
        // Tapping the notification returns to the player where it left off
        // (audio: the app with "now playing" open).
        val open = openIntent(BackgroundPlayback.openIntent ?: videoOpenIntent())
        // The audio player (it sets openIntent) gets skip, favourite, sleep and speed buttons by choice; video gets skip.
        isAudio = BackgroundPlayback.openIntent != null
        attached = player
        val job = Job(scope.coroutineContext[Job])
        handed = job
        if (isAudio) {
            val kept = library
            if (kept == null) library = newSession(player, open, AUDIO_SESSION_ID)
            else { kept.setSessionActivity(open); kept.player = player }
            scope.launch(job) { settings.keepPlayingSwipedFlow.collect { keepPlayingSwiped = it } }
            // Stop (a car, Bluetooth, System UI) ends the audio as Pause after a swipe does: no foreground or stale
            // notification left behind, and a car's unbind can then end the service. An error also idles: kept, to retry.
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_IDLE && player.playerError == null) {
                        scope.launch(job + Dispatchers.Main) { audio.parkForVideo() } // posted: not from within the player's own callback
                    }
                }
            }
            player.addListener(listener)
            playerListener = listener
            scope.launch(job) {
                combine(
                    settings.audioSkipSecondsFlow, settings.notificationButtonsFlow,
                    audio.state.map { AudioButtonState(it.track?.id, it.track?.youtube == null, it.speed, it.sleepLeftMs != null || it.sleepAtEnd) }.distinctUntilChanged(),
                    audioLists.state.map { it.favourites }.distinctUntilChanged()
                ) { seconds, choice, st, favs -> audioButtons(seconds, choice, st, st.id != null && st.id in favs) }
                    .collect { applyButtons(it) }
            }
        } else {
            videoSession = newSession(player, open, VIDEO_SESSION_ID)
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_AVAILABLE_COMMANDS_CHANGED)) applyButtons(videoButtons())
                }
            }
            player.addListener(listener)
            playerListener = listener
            scope.launch(job) { settings.audioSkipSecondsFlow.collect { currentSeconds = validSkipSeconds(it); applyButtons(videoButtons()) } }
        }
    }

    /** Lets go of the handed-over player (its owner may release it next). The audio session stays, idle; a video's ends. */
    fun detach() {
        val player = attached ?: return
        handed?.cancel()
        handed = null
        playerListener?.let { player.removeListener(it) }
        playerListener = null
        swipeListener?.let { player.removeListener(it) }
        swipeListener = null
        keepPlayingSwiped = false
        attached = null
        currentButtons = ImmutableList.of()
        if (isAudio) library?.let { it.player = idle; it.setMediaButtonPreferences(currentButtons) }
        else videoSession?.let { videoSession = null; removeSession(it); it.release() }
    }

    private fun openIntent(intent: Intent): PendingIntent =
        PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun newSession(player: Player, open: PendingIntent, id: String): MediaLibrarySession =
        MediaLibrarySession.Builder(this, player, SessionCallback()).setId(id).setSessionActivity(open).build().also { addSession(it) }

    /** The audio session for a car, idle when no audio was handed over. */
    private fun libraryForCar(): MediaLibrarySession = library ?: newSession(
        idle,
        openIntent(Intent(this, com.abhinavxt.debforge.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)),
        AUDIO_SESSION_ID
    ).also { library = it }

    private var idleStart: Job? = null

    /** Play pressed on the idle session: resumes the saved queue, as [MediaButtonResumeReceiver] does. */
    private fun playFromIdle() {
        if (idleStart?.isActive == true || video.player != null) return // a video is open: never start audio over it
        idleStart = scope.launch {
            try {
                val started = withTimeoutOrNull(IDLE_START_TIMEOUT_MS) { audio.playFromMediaKey(WidgetAction.TOGGLE) }
                if (started != true) audio.abandonFailedStart()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("BackgroundPlayback", "Could not resume", e)
            }
        }
    }

    private var handed: Job? = null
    private var isAudio = false
    @Volatile private var keepPlayingSwiped = false
    private var playerListener: Player.Listener? = null
    private var swipeListener: Player.Listener? = null
    @Volatile private var currentButtons: ImmutableList<CommandButton> = ImmutableList.of()

    private fun applyButtons(buttons: ImmutableList<CommandButton>) {
        if (sameButtons(buttons, currentButtons)) return
        currentButtons = buttons
        session?.setMediaButtonPreferences(buttons)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() obliges startForeground() within seconds, whatever happens next (player
        // gone, playback failed). Post a placeholder on Media3's own channel and id; its notification replaces it.
        val foregroundRequired = intent?.getBooleanExtra(BackgroundPlayback.EXTRA_FOREGROUND_REQUIRED, false) == true
        // A stop asked for before this point was held back (stopping first would crash the app): do it now.
        val stopRequested = foregroundRequired && run {
            startForegroundPlaceholder()
            BackgroundPlayback.foregroundStart.onForeground()
        }
        if (stopRequested) detach() else attach()
        if (session == null) { // no player was handed over, or it was cleared meanwhile
            if (!foregroundRequired) runCatching { startForegroundPlaceholder() } // Media3 may have started us in the foreground
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // Headset/Bluetooth buttons arrive through Media3's PendingIntent.getForegroundService, and Media3 may drop the
        // key without going foreground, which kills the app (androidx/media#2768). Answer it first, then let Media3
        // redraw its own notification: the media one while playing, or out of the foreground when not.
        val mediaButton = intent?.action == Intent.ACTION_MEDIA_BUTTON
        if (mediaButton) runCatching { startForegroundPlaceholder() }
        super.onStartCommand(intent, flags, startId)
        if (mediaButton) session?.let { onUpdateNotification(it, false) }
        if (foregroundRequired) {
            scope.launch { // playback that never began leaves no media notification to take its place
                delay(PLACEHOLDER_GRACE_MS)
                val state = session?.player?.playbackState
                if (state == null || state == Player.STATE_IDLE) stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
        // The player lives in the app process, so a service restarted after the process died has nothing to play.
        return START_NOT_STICKY
    }

    private fun startForegroundPlaceholder() {
        val nm = NotificationManagerCompat.from(this)
        val channel = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        if (nm.getNotificationChannel(channel) == null) {
            nm.createNotificationChannel(
                NotificationChannelCompat.Builder(channel, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(getString(androidx.media3.session.R.string.default_notification_channel_name))
                    .build()
            )
        }
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon)
            .setOngoing(true)
            .setSilent(true)
            .build()
        startForeground(
            DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
    }

    /**
     * Ends the service. Media3 starts it in the foreground by itself when playback begins (not through
     * [BackgroundPlayback.startForeground], so the gate knows nothing of it) and owes startForeground() until its
     * first notification is up: stopping before that kills the app. A placeholder satisfies that debt first.
     */
    fun stopSafely() {
        if (isUp) runCatching { startForegroundPlaceholder() } // only bound: nothing is owed
        detach()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Android refused the foreground start Media3 asked for when playback began. It is exempt only for a play that came
     * from another app's controller (a car, System UI) or while the app is visible; never let audio go on unseen.
     */
    internal fun onForegroundRefused() {
        val p = session?.player ?: return
        android.util.Log.w("BackgroundPlayback", "Not allowed to start in the foreground: pausing")
        p.pause()
        if (isAudio) audio.parkForVideo() // as a stop: lets go of the service, so a car's unbind can end it
    }

    /** Set while a legacy browser (Android Auto) binds: Media3 asks for its session without saying who it is. */
    private var legacyBind = false

    override fun onBind(intent: Intent?): IBinder? {
        // That binder is cached for the life of the service, so it must be the audio session's, whatever is playing.
        legacyBind = intent?.action == android.service.media.MediaBrowserService.SERVICE_INTERFACE
        return try { super.onBind(intent) } finally { legacyBind = false }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        if (legacyBind || (controllerInfo.uid != Process.myUid() && CarAccess.mayBrowse(this, controllerInfo))) libraryForCar() else session

    /** All sessions share one notification: the idle audio session must not take down a video's. */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val active = this.session
        if (active == null || session === active) super.onUpdateNotification(session, startInForegroundRequired)
    }

    /**
     * Swiped away from recents: stop the sound with it, unless audio is playing and the user chose to keep it going
     * (then nothing changes: the service stays up with its notification). Pausing drops the foreground state, so the
     * notification can then be swiped away, which Media3 answers by stopping the service; the player stays parked.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val playing = session?.player?.let { wantsToPlay(it.playWhenReady, it.playbackState) } == true
        if (swipeAction(isAudio, keepPlayingSwiped, playing) == SwipeAction.KEEP_PLAYING) {
            // The app is gone, so a user pause ends it: park the queue (frees the player, stops this service).
            val p = session?.player ?: return
            swipeListener?.let { p.removeListener(it) }
            swipeListener = object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!endsKeptPlayback(playWhenReady, reason)) return
                    p.removeListener(this)
                    swipeListener = null
                    audio.parkForVideo()
                }
            }.also { p.addListener(it) }
            return
        }
        session?.player?.pause()
        stopSafely()
    }

    override fun onDestroy() {
        // The player belongs to the activity: release only the sessions.
        detach()
        library?.let {
            removeSession(it)
            it.release()
        }
        library = null
        idle.release()
        scope.cancel()
        if (BackgroundPlayback.service === this) BackgroundPlayback.service = null
        super.onDestroy()
    }

    /** Lets every controller (notification, lock screen, Bluetooth) use the custom button commands. */
    private inner class SessionCallback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val browse = session === library && CarAccess.mayBrowse(this@BackgroundPlaybackService, controller)
            val commands = (if (browse) MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                else MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS).buildUpon().apply {
                ButtonCommands.ALL.forEach { add(it) }
            }.build()
            var playerCommands = playerCommandsFor(controller.packageName, packageName)
            if (browse) playerCommands = playerCommands.buildUpon().add(Player.COMMAND_SET_MEDIA_ITEM).build() // answered by onSetMediaItems
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setAvailablePlayerCommands(playerCommands)
                .setMediaButtonPreferences(if (session === this@BackgroundPlaybackService.session) currentButtons else ImmutableList.of())
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(LibraryResult.ofItem(carLibrary.root, params)) // at once: the main thread waits for it

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = libraryResult {
            carLibrary.children(parentId)?.let { LibraryResult.ofItemList(pageOf(it, page, pageSize), params) }
        }

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = libraryResult { carLibrary.item(mediaId)?.let { LibraryResult.ofItem(it, null) } }

        /** Runs [load] off this call; null or a failure is reported as an error, never thrown at the car. */
        private fun <T : Any> libraryResult(load: suspend () -> LibraryResult<T>?): ListenableFuture<LibraryResult<T>> {
            val future = SettableFuture.create<LibraryResult<T>>()
            scope.launch {
                future.set(
                    try {
                        load() ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                    } catch (e: Exception) {
                        if (e is CancellationException) { future.cancel(false); throw e }
                        android.util.Log.w("BackgroundPlayback", "Could not browse", e)
                        LibraryResult.ofError(SessionError.ERROR_UNKNOWN)
                    }
                )
            }
            return future
        }

        /** "Play this id": [AudioPlayer] starts it, with its own queue. The failed future keeps Media3 from writing items to the player. */
        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val id = (mediaItems.getOrNull(startIndex) ?: mediaItems.firstOrNull())?.mediaId
            if (id != null && mediaSession === library && CarAccess.mayBrowse(this@BackgroundPlaybackService, controller)) {
                scope.launch {
                    try {
                        if (!carLibrary.play(id)) android.util.Log.w("BackgroundPlayback", "Nothing to play for the car's request")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("BackgroundPlayback", "Could not play the car's request", e)
                    }
                }
            }
            return Futures.immediateFailedFuture(UnsupportedOperationException("AudioPlayer owns the queue"))
        }

        /** Nobody edits the queue through the session. */
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFailedFuture(UnsupportedOperationException("AudioPlayer owns the queue"))

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ButtonCommands.BACK.customAction -> skip(session.player, -1)
                ButtonCommands.FORWARD.customAction -> skip(session.player, 1)
                ButtonCommands.FAVOURITE.customAction -> if (isAudio) audio.state.value.track?.takeIf { it.youtube == null }?.let { t ->
                    scope.launch { audioLists.toggleFavourite(t.id) }
                }
                ButtonCommands.SLEEP.customAction -> if (isAudio) audio.cycleSleepTimer()
                ButtonCommands.SPEED.customAction -> if (isAudio) audio.cycleSpeed()
                else -> return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    /** Audio goes through the audio player (resume spots); video seeks the session's player, never past the end or on a live stream. */
    private fun skip(player: Player, sign: Int) {
        if (isAudio) { audio.seekBy(sign * skipMs(currentSeconds)); return }
        if (!canSkipVideo(player.isCurrentMediaItemLive, player.isCurrentMediaItemSeekable)) return
        player.seekTo(skipTarget(player.currentPosition, sign * skipMs(currentSeconds), player.duration))
    }

    @Volatile private var currentSeconds = DEFAULT_SKIP_SECONDS

    private fun videoButtons(): ImmutableList<CommandButton> {
        val p = session?.player ?: return ImmutableList.of()
        return if (canSkipVideo(p.isCurrentMediaItemLive, p.isCurrentMediaItemSeekable)) skipButtons(currentSeconds) else ImmutableList.of()
    }

    private fun audioButtons(seconds: Int, choice: NotificationButtons, st: AudioButtonState, favourite: Boolean): ImmutableList<CommandButton> {
        val skips = skipButtons(seconds)
        val out = ImmutableList.builder<CommandButton>()
        extraButtons(choice, st.canFavourite).forEach { b ->
            out.add(when (b) {
                ExtraButton.SKIP_BACK -> skips[0]
                ExtraButton.SKIP_FORWARD -> skips[1]
                ExtraButton.FAVOURITE -> button(
                    if (favourite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED,
                    getString(if (favourite) R.string.media_fav_remove else R.string.media_fav_add), ButtonCommands.FAVOURITE
                )
                ExtraButton.SLEEP -> button(
                    CommandButton.ICON_UNDEFINED,
                    getString(if (st.sleepOn) R.string.player_sleep_timer else R.string.audio_sleep_off_cd), ButtonCommands.SLEEP,
                    if (st.sleepOn) R.drawable.ic_sleep_on else R.drawable.ic_sleep
                )
                ExtraButton.SPEED -> button(speedIcon(st.speed), getString(R.string.audio_speed_cd, speedLabel(st.speed)), ButtonCommands.SPEED)
            })
        }
        return out.build()
    }

    private fun button(icon: Int, name: String, command: SessionCommand, customIcon: Int = 0): CommandButton =
        CommandButton.Builder(icon).apply { if (customIcon != 0) setCustomIconResId(customIcon) }
            .setDisplayName(name).setSessionCommand(command).setSlots(CommandButton.SLOT_OVERFLOW).build()

    /** Also remembers [seconds] as the length the skip commands use. */
    private fun skipButtons(seconds: Int): ImmutableList<CommandButton> {
        val n = validSkipSeconds(seconds)
        currentSeconds = n
        return ImmutableList.of(
            button(skipIcon(n, forward = false), getString(R.string.audio_back_n, n), ButtonCommands.BACK),
            button(skipIcon(n, forward = true), getString(R.string.audio_forward_n, n), ButtonCommands.FORWARD)
        )
    }
}

/**
 * Other apps get every transport command but no playlist edits: those would put the session's player out of step with
 * [AudioPlayer]'s tracks. Our own package is Media3's notification controller, whose commands the system UI shares.
 */
@OptIn(UnstableApi::class)
fun playerCommandsFor(controllerPackage: String, ownPackage: String): Player.Commands {
    val all = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS
    if (controllerPackage == ownPackage) return all
    return all.buildUpon().removeAll(Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_SET_MEDIA_ITEM).build()
}

/** Same commands, icons and names: a redraw would change nothing. */
private fun sameButtons(a: List<CommandButton>, b: List<CommandButton>) =
    a.size == b.size && a.indices.all { a[it] == b[it] }

/** What the audio buttons depend on; the rest of the audio state (position) must not redraw the notification. */
private data class AudioButtonState(val id: String?, val canFavourite: Boolean, val speed: Float, val sleepOn: Boolean)

@OptIn(UnstableApi::class)
private fun speedIcon(speed: Float): Int = when {
    speed >= 1.9f -> CommandButton.ICON_PLAYBACK_SPEED_2_0
    speed >= 1.4f -> CommandButton.ICON_PLAYBACK_SPEED_1_5
    speed >= 1.15f -> CommandButton.ICON_PLAYBACK_SPEED_1_2
    else -> CommandButton.ICON_PLAYBACK_SPEED_1_0
}

private object ButtonCommands {
    val BACK = SessionCommand("com.abhinavxt.debforge.SKIP_BACK", Bundle.EMPTY)
    val FORWARD = SessionCommand("com.abhinavxt.debforge.SKIP_FORWARD", Bundle.EMPTY)
    val FAVOURITE = SessionCommand("com.abhinavxt.debforge.FAVOURITE", Bundle.EMPTY)
    val SLEEP = SessionCommand("com.abhinavxt.debforge.SLEEP_TIMER", Bundle.EMPTY)
    val SPEED = SessionCommand("com.abhinavxt.debforge.SPEED", Bundle.EMPTY)
    val ALL = listOf(BACK, FORWARD, FAVOURITE, SLEEP, SPEED)
}

@OptIn(UnstableApi::class)
private fun skipIcon(seconds: Int, forward: Boolean): Int = when (seconds) {
    5 -> if (forward) CommandButton.ICON_SKIP_FORWARD_5 else CommandButton.ICON_SKIP_BACK_5
    15 -> if (forward) CommandButton.ICON_SKIP_FORWARD_15 else CommandButton.ICON_SKIP_BACK_15
    30 -> if (forward) CommandButton.ICON_SKIP_FORWARD_30 else CommandButton.ICON_SKIP_BACK_30
    else -> if (forward) CommandButton.ICON_SKIP_FORWARD_10 else CommandButton.ICON_SKIP_BACK_10
}

private const val AUDIO_SESSION_ID = "" // Media3's default
private const val VIDEO_SESSION_ID = "background_video"
private const val IDLE_START_TIMEOUT_MS = 8_000L
private const val PLACEHOLDER_GRACE_MS = 3_000L

/** Hand-over of the activity's player to [BackgroundPlaybackService]. */
object BackgroundPlayback {
    @Volatile var player: Player? = null

    /** What the notification opens instead of [PlayerActivity] (audio sets it). */
    @Volatile var openIntent: Intent? = null

    /** Boolean extra on that intent: open the app with "now playing" expanded. */
    const val EXTRA_EXPAND_NOW_PLAYING = "com.abhinavxt.debforge.EXPAND_NOW_PLAYING"

    /** Boolean extra on the service intent: started with startForegroundService, so it must call startForeground at once. */
    const val EXTRA_FOREGROUND_REQUIRED = "com.abhinavxt.debforge.FOREGROUND_REQUIRED"

    /** Whether a foreground start is still owed a startForeground(), and a stop held back until then. */
    val foregroundStart = ForegroundStartGate()

    /** The running service, if any: a stop goes through it so that a foreground start Media3 made is answered first. */
    @Volatile var service: BackgroundPlaybackService? = null

    /** Starts the service from the foreground (a plain start). */
    fun start(context: Context) {
        context.startService(Intent(context, BackgroundPlaybackService::class.java))
        foregroundStart.plainStartRequested()
    }

    /** Starts the service from the background: it must post a notification at once ([EXTRA_FOREGROUND_REQUIRED]). */
    fun startForeground(context: Context) {
        // Before the call: the service may answer (and a stop may arrive) as soon as it returns.
        foregroundStart.foregroundStartRequested()
        try {
            context.startForegroundService(Intent(context, BackgroundPlaybackService::class.java).putExtra(EXTRA_FOREGROUND_REQUIRED, true))
        } catch (e: RuntimeException) {
            foregroundStart.foregroundStartFailed()
            throw e
        }
    }

    /** Stops the service, or, while its foreground start is still pending, has it stop itself right after. */
    fun stop(context: Context) {
        when (stopAction(foregroundStart.requestStop(), service != null)) {
            StopAction.DEFER -> service?.detach() ?: Unit // the player may be released before the stop happens
            StopAction.STOP_SERVICE -> context.stopService(Intent(context, BackgroundPlaybackService::class.java))
            StopAction.STOP_FROM_SERVICE -> service?.stopSafely() ?: context.stopService(Intent(context, BackgroundPlaybackService::class.java))
        }
    }
}

/** How [BackgroundPlayback.stop] ends the service. */
enum class StopAction { DEFER, STOP_SERVICE, STOP_FROM_SERVICE }

/** A stop waits for our own pending foreground start; a running service stops itself, after answering any start Media3 made. */
fun stopAction(mayStopNow: Boolean, serviceRunning: Boolean): StopAction = when {
    !mayStopNow -> StopAction.DEFER
    serviceRunning -> StopAction.STOP_FROM_SERVICE
    else -> StopAction.STOP_SERVICE
}
