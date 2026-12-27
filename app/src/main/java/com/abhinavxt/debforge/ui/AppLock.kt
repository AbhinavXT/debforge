package com.abhinavxt.debforge.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.abhinavxt.debforge.domain.AppLockRule
import kotlinx.coroutines.launch
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import com.abhinavxt.debforge.R

/**
 * Process-wide lock state: starts locked, so a cold start (or a restart after the process died) asks.
 * The lock itself is [LockActivity], shown over whichever of MainActivity / PlayerActivity is in front,
 * so the screen underneath keeps its state. Main thread only.
 */
object AppLockState {
    private var enabled: Boolean? = null // null until the setting has been read
    private var unlocked = false
    private var timeoutSeconds = AppLockRule.DEFAULT_TIMEOUT_SECONDS
    private var leftAtMs: Long? = null
    private var startedCount = 0 // activities of the app on screen; moving between them is not leaving
    private var current: java.lang.ref.WeakReference<Activity>? = null
    private var lock: java.lang.ref.WeakReference<Activity>? = null // the LockActivity, while it exists
    private var profileLocked = false // the active profile has a lock: kept out of recents as app lock is
    private var promptSignal: CancellationSignal? = null // the system prompt showing, if any
    val prompting get() = promptSignal != null
    fun promptStarted(s: CancellationSignal) { promptSignal = s }
    /** Only the prompt that is current: a late callback or onDestroy of an older one must not clear a newer one. */
    fun promptEnded(s: CancellationSignal) { if (promptSignal === s) promptSignal = null }

    /**
     * Follows the setting for the life of the process. The enabled flag is mirrored in a small SharedPreferences
     * file read here, synchronously, before any activity starts: DataStore only answers asynchronously, and until
     * it does the first screen would show (and land in recents) unlocked. The mirror is rewritten on every change.
     */
    fun follow(app: android.app.Application, store: com.abhinavxt.debforge.data.prefs.SettingsStore) {
        val mirror = app.getSharedPreferences("app_lock_mirror", Context.MODE_PRIVATE)
        val policy = android.os.StrictMode.allowThreadDiskReads()
        try { enabled = mirror.getBoolean("enabled", false) } finally { android.os.StrictMode.setThreadPolicy(policy) }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main).launch {
            kotlinx.coroutines.flow.combine(store.appLockFlow, store.appLockTimeoutFlow) { e, t -> e to t }.collect { (e, t) ->
                timeoutSeconds = t
                enabled = e
                mirror.edit().putBoolean("enabled", e).apply()
                // Nothing to ask for: never lock a phone that cannot unlock.
                if (!e || !appLockAvailable(app)) unlock()
                current?.get()?.takeIf { startedCount > 0 }?.let { check(it) }
            }
        }
    }

    private var passedAtMs: Long? = null

    /** The owner just got through the app lock's own prompt. */
    fun passed() { passedAtMs = android.os.SystemClock.elapsedRealtime() }

    /** App lock is on, still open, and was unlocked less than [withinMs] ago. Each unlock answers true once. */
    fun takeRecentPass(withinMs: Long): Boolean {
        val at = passedAtMs ?: return false
        passedAtMs = null
        return enabled == true && isUnlocked() && android.os.SystemClock.elapsedRealtime() - at < withinMs
    }

    /** Also finishes the lock screen if it is up (the setting went off, or the screen lock was removed). */
    fun unlock() {
        unlocked = true
        leftAtMs = null
        lock?.get()?.finish()
    }

    fun started(a: Activity) {
        startedCount++
        current = java.lang.ref.WeakReference(a)
        check(a)
    }

    fun stopped(a: Activity) {
        startedCount--
        if (startedCount <= 0) {
            startedCount = 0
            current = null
            // Not while the system prompt or a rotation has us stopped.
            if (!prompting && !a.isChangingConfigurations) {
                leftAtMs = leftAtMs ?: android.os.SystemClock.elapsedRealtime() // kept if the floating window started it
                if (enabled == true && timeoutSeconds == 0) unlocked = false // nothing to flash when coming back
            }
        }
    }

    /** For the lock screen itself: counts as on screen, but never asks again. */
    fun lockStarted(a: Activity) { startedCount++; current = java.lang.ref.WeakReference(a); lock = java.lang.ref.WeakReference(a); recents(a) }

    fun lockDestroyed(a: Activity) { if (lock?.get() === a) lock = null }

    /** Intents that act on the app, queued while locked; dropped when the lock screen is dismissed or they go stale. */
    /** Counts lock screens backed out of without unlocking; a video waiting to play compares it to when it opened. */
    var dismissals = 0
        private set
    fun dismissed() { dismissals++; waiting.clear() }

    val waiting = com.abhinavxt.debforge.domain.ExpiringQueue<Intent>()

    fun profileLocked(locked: Boolean) {
        profileLocked = locked
        current?.get()?.let(::recents)
    }

    private fun recents(a: Activity) {
        val sdk = android.os.Build.VERSION.SDK_INT
        val hide = AppLockRule.hideFromRecents(enabled, profileLocked)
        if (sdk >= 33) a.setRecentsScreenshotEnabled(!hide)
        else if (AppLockRule.needsSecureWindow(sdk, hide)) a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else a.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    /** Also applies an elapsed background timeout, so an intent delivered before onStart (singleTop) waits for the lock. */
    fun isUnlocked(): Boolean {
        if (enabled == false) return true
        if (unlocked && AppLockRule.shouldLock(true, true, true, leftAtMs, android.os.SystemClock.elapsedRealtime(), timeoutSeconds)) unlocked = false
        return unlocked
    }

    /** The floating window counts as leaving the app: the timer starts when it opens. */
    fun pipChanged(a: androidx.activity.ComponentActivity, inPip: Boolean) {
        // Only when no other app screen came up under the window (the order of these callbacks isn't guaranteed).
        if (inPip && leftAtMs == null && startedCount <= 1) leftAtMs = android.os.SystemClock.elapsedRealtime()
        // Expanded: onResume may have run while the window flag was still set, so check here too.
        if (!inPip && leftAtMs != null && a.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) check(a)
    }

    /** Expanded from the floating window (no onStart then): lock first if the timeout has passed. */
    fun resumed(a: Activity) {
        if (leftAtMs != null && !a.isInPictureInPictureMode) check(a)
    }

    private fun check(a: Activity) {
        recents(a)
        if (enabled != true || a is LockActivity) return
        if (!appLockAvailable(a)) { unlock(); return }
        val lock = AppLockRule.shouldLock(true, true, unlocked, leftAtMs, android.os.SystemClock.elapsedRealtime(), timeoutSeconds)
        leftAtMs = null
        if (lock) unlocked = false
        // Every time an app screen comes up while locked, whatever a flag says: a screen opened by a link or a
        // notification can land on top of a lock screen the user backed out of. REORDER_TO_FRONT keeps it to one.
        if (!unlocked) {
            a.startActivity(Intent(a, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }
}

private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

/** False when the device has no fingerprint/face and no screen lock to fall back on. */
fun appLockAvailable(activity: Context): Boolean =
    activity.getSystemService(BiometricManager::class.java)?.canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

/** Shows the system prompt (biometric, or the device PIN/pattern); [onResult] gets true only on success. */
fun authenticateAppLock(activity: Activity, onResult: (Boolean) -> Unit): CancellationSignal {
    val signal = CancellationSignal()
    AppLockState.promptStarted(signal)
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(activity.getString(R.string.lock_prompt_title))
        .setAllowedAuthenticators(AUTHENTICATORS)
        .build()
    prompt.authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
            AppLockState.promptEnded(signal)
            onResult(true)
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
            AppLockState.promptEnded(signal)
            onResult(false)
        }
    })
    return signal
}
