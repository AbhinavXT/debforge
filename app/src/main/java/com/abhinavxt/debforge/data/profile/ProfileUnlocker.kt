package com.abhinavxt.debforge.data.profile

import android.app.Activity
import android.content.Context
import com.abhinavxt.debforge.ui.AppLockState
import com.abhinavxt.debforge.ui.appLockAvailable
import com.abhinavxt.debforge.ui.authenticateAppLock
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.coroutines.resume

/** The device's screen lock, as app lock uses it. */
interface ProfileUnlocker {
    /** False when the device has none, as most TVs: a PIN is used there. */
    fun available(context: Context): Boolean

    /** App lock was passed a moment ago, so a locked profile needs no second prompt. */
    fun recentlyPassed(): Boolean

    /** Shows the system prompt; true only if it was passed. */
    suspend fun authenticate(activity: Activity): Boolean
}

class ScreenLockUnlocker @Inject constructor() : ProfileUnlocker {
    override fun available(context: Context) = appLockAvailable(context)

    override fun recentlyPassed() = AppLockState.passedRecently(GRACE_MS)

    override suspend fun authenticate(activity: Activity): Boolean = withContext(Dispatchers.Main.immediate) {
        if (AppLockState.prompting) return@withContext false
        suspendCancellableCoroutine { waiting ->
            val signal = authenticateAppLock(activity) { ok -> if (waiting.isActive) waiting.resume(ok) }
            waiting.invokeOnCancellation { signal.cancel() }
        }
    }

    private companion object {
        const val GRACE_MS = 30_000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ProfileUnlockModule {
    @Binds
    abstract fun unlocker(impl: ScreenLockUnlocker): ProfileUnlocker
}
