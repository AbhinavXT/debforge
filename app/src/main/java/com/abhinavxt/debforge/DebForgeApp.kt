package com.abhinavxt.debforge

import android.app.Application
import com.abhinavxt.debforge.data.prefs.TokenStore
import com.abhinavxt.debforge.diagnostics.CrashReporter
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class DebForgeApp : Application() {

    @Inject lateinit var tokenStore: TokenStore
    @Inject lateinit var settingsStore: com.abhinavxt.debforge.data.prefs.SettingsStore
    @Inject lateinit var widgetSync: com.abhinavxt.debforge.widget.WidgetSync
    @Inject lateinit var continueWidgetSync: com.abhinavxt.debforge.widget.ContinueWidgetSync
    @Inject lateinit var playerWidgetSync: com.abhinavxt.debforge.widget.PlayerWidgetSync
    @Inject lateinit var followStore: com.abhinavxt.debforge.data.follow.FollowStore
    @Inject lateinit var syncFolder: com.abhinavxt.debforge.data.backup.SyncFolder
    @Inject lateinit var profileAccess: com.abhinavxt.debforge.data.profile.ProfileAccess
    @Inject lateinit var carLibrary: com.abhinavxt.debforge.player.car.CarLibrary

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // Debug builds log any disk/slow work on Main (logcat tag StrictMode).
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        }
        CrashReporter.install(this)
        com.abhinavxt.debforge.ui.AppLockState.follow(this, settingsStore)
        followProfileLock()
        com.abhinavxt.debforge.download.DownloadFiles.init(this)
        com.abhinavxt.debforge.data.provider.ProviderCalls.init(this)
        // Upgrade tokens saved in plaintext by older versions to encrypted
        // storage. No-op once done; failures just leave them readable.
        appScope.launch { runCatching { tokenStore.encryptLegacyValues() } }
        // Home-screen widget follows the queue while the process is alive.
        widgetSync.start(appScope)
        // Player widget: restores the saved queue for it and follows the player.
        playerWidgetSync.start(appScope)
        // Continue watching widget follows the saved positions.
        continueWidgetSync.start(appScope)
        flushContinueWidgetOnStop()
        com.abhinavxt.debforge.download.ExpiryJobService.schedule(this)
        // Follows restored from a backup (or after "clear data" of the job
        // store): make sure the episode check is scheduled exactly when needed.
        appScope.launch {
            runCatching {
                com.abhinavxt.debforge.download.SyncBackupJobService.sync(this@DebForgeApp, syncFolder.folder != null && !syncFolder.accessLost)
            }
            runCatching {
                com.abhinavxt.debforge.download.follow.FollowJobService.sync(this@DebForgeApp, followStore.all().isNotEmpty())
            }
        }
    }

    /** Keeps a locked profile out of recents, and tells a connected car when it has been passed. */
    private fun followProfileLock() {
        // At once, before the first screen; the database answers later.
        com.abhinavxt.debforge.ui.AppLockState.profileLocked(profileAccess.lockedNow())
        profileAccess.follow(appScope)
        val main = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        main.launch { profileAccess.state.collect { com.abhinavxt.debforge.ui.AppLockState.profileLocked(it.locked) } }
        main.launch {
            profileAccess.state.map { it.passed }.distinctUntilChanged().drop(1).collect { carLibrary.onProfileChanged() }
        }
    }

    /** A screen going away may be the app going to the background: draw the widget before the process is frozen. */
    private fun flushContinueWidgetOnStop() {
        val main = android.os.Handler(mainLooper)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            // Posted: the screen saves its position later in the same onStop.
            override fun onActivityStopped(activity: android.app.Activity) {
                main.post { continueWidgetSync.flush() }
            }

            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) = Unit
            override fun onActivityStarted(activity: android.app.Activity) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }
}
