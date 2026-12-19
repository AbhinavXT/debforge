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
    private val pending = mutableListOf<() -> Unit>()
    var prompting = false
    var lockShowing = false

    /** Follows the setting for the life of the process. */
    fun follow(app: android.app.Application, store: com.abhinavxt.debforge.data.prefs.SettingsStore) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main).launch {
            kotlinx.coroutines.flow.combine(store.appLockFlow, store.appLockTimeoutFlow) { e, t -> e to t }.collect { (e, t) ->
                timeoutSeconds = t
                enabled = e
                // Nothing to ask for: run what waited, and never lock a phone that cannot unlock.
                if (!e || !appLockAvailable(app)) unlocked = true
                current?.get()?.takeIf { startedCount > 0 }?.let { check(it) }
                flush()
            }
        }
    }

    /** Runs [block] now, or once the app is unlocked (intents that act on the app must not run behind the lock). */
    fun whenUnlocked(block: () -> Unit) {
        if (enabled == false || unlocked) block() else pending += block
    }

    private fun flush() {
        if (enabled == false || unlocked) pending.toList().also { pending.clear() }.forEach { it() }
    }

    fun unlock() {
        unlocked = true
        leftAtMs = null
        flush()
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
                leftAtMs = android.os.SystemClock.elapsedRealtime()
                if (enabled == true && timeoutSeconds == 0) unlocked = false // nothing to flash when coming back
            }
        }
    }

    /** For the lock screen itself: counts as on screen, but never asks again. */
    fun lockStarted(a: Activity) { startedCount++; current = java.lang.ref.WeakReference(a); recents(a) }

    private fun recents(a: Activity) {
        if (android.os.Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(enabled != true)
    }

    fun isUnlocked() = unlocked || enabled == false

    private fun check(a: Activity) {
        recents(a)
        if (enabled != true) return
        val available = appLockAvailable(a)
        if (!available) { unlock(); return }
        val lock = AppLockRule.shouldLock(true, true, unlocked, leftAtMs, android.os.SystemClock.elapsedRealtime(), timeoutSeconds)
        leftAtMs = null
        if (lock) unlocked = false
        if (!unlocked && !lockShowing) {
            a.startActivity(Intent(a, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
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
    AppLockState.prompting = true
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(activity.getString(R.string.lock_prompt_title))
        .setAllowedAuthenticators(AUTHENTICATORS)
        .build()
    prompt.authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
            AppLockState.prompting = false
            onResult(true)
        }
        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
            AppLockState.prompting = false
            onResult(false)
        }
    })
    return signal
}
