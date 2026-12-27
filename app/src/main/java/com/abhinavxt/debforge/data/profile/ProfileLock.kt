package com.abhinavxt.debforge.data.profile

import android.content.Context
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PinResult {
    data object Correct : PinResult

    /** Not the PIN; [waitMs] is how long until the next try is taken, 0 for right away. */
    data class Wrong(val waitMs: Long) : PinResult

    /** Too many wrong tries: this one was not looked at. */
    data class Wait(val waitMs: Long) : PinResult
}

/** A PIN as stored. */
data class PinHash(val hash: String, val salt: String)

/**
 * The 4-digit PIN of a locked profile, for devices without a screen lock. Wrong tries are counted on
 * disk, so restarting the app does not give new ones.
 */
@Singleton
class ProfileLock internal constructor(
    context: Context,
    private val profiles: ProfileDao,
    /** Time since boot: unlike the clock, the user cannot set it forward. */
    private val elapsed: () -> Long
) {
    @Inject constructor(@ApplicationContext context: Context, profiles: ProfileDao) :
        this(context, profiles, { SystemClock.elapsedRealtime() })

    private val app = context.applicationContext
    private val prefs by lazy { app.getSharedPreferences("debforge_pin", Context.MODE_PRIVATE) }
    private val tries = Mutex()

    fun isValid(pin: String): Boolean = pin.length == LENGTH && pin.all { it in '0'..'9' }

    suspend fun hash(pin: String): PinHash = withContext(Dispatchers.Default) {
        require(isValid(pin)) { "A PIN is $LENGTH digits" }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        PinHash(encode(derive(pin, salt)), encode(salt))
    }

    /** How long until the next try is taken, 0 for right away. */
    suspend fun waitMs(profileId: Long): Long = withContext(Dispatchers.IO) {
        tries.withLock { remaining(profileId) }
    }

    /** Checks [pin] against profile [profileId]'s. A profile without a PIN matches nothing. */
    suspend fun verify(profileId: Long, pin: String): PinResult = withContext(Dispatchers.IO) {
        tries.withLock {
            val wait = remaining(profileId)
            if (wait > 0) return@withLock PinResult.Wait(wait)
            val profile = profiles.get(profileId)
            val stored = profile?.pinHash
            val salt = profile?.pinSalt
            if (stored == null || salt == null || !isValid(pin)) return@withLock PinResult.Wrong(0)
            // Counted before it is checked, so killing the app during the check does not give the try back.
            val failures = prefs.getInt(failuresKey(profileId), 0) + 1
            prefs.edit().putInt(failuresKey(profileId), failures).putLong(sinceKey(profileId), elapsed()).commit()
            val matches = withContext(Dispatchers.Default) {
                MessageDigest.isEqual(derive(pin, decode(salt)), decode(stored))
            }
            if (matches) {
                forget(profileId)
                PinResult.Correct
            } else {
                PinResult.Wrong(waitAfter(failures))
            }
        }
    }

    /** Forgets the wrong tries of a profile whose PIN changed or that is gone. */
    fun forget(profileId: Long) {
        prefs.edit().remove(failuresKey(profileId)).remove(sinceKey(profileId)).commit()
    }

    private fun remaining(profileId: Long): Long {
        val wait = waitAfter(prefs.getInt(failuresKey(profileId), 0))
        if (wait == 0L) return 0
        val now = elapsed()
        var since = prefs.getLong(sinceKey(profileId), now)
        // The device restarted since: the wait starts over.
        if (now < since) {
            since = now
            prefs.edit().putLong(sinceKey(profileId), since).commit()
        }
        return (wait - (now - since)).coerceAtLeast(0)
    }

    /** The wait after that many wrong tries in a row: doubles with each one past the free ones. */
    private fun waitAfter(failures: Int): Long =
        if (failures < FREE_TRIES) 0
        else (FIRST_WAIT_MS shl (failures - FREE_TRIES).coerceAtMost(16)).coerceAtMost(MAX_WAIT_MS)

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    /** Something unreadable matches no PIN. */
    private fun decode(text: String) = runCatching { Base64.getDecoder().decode(text) }.getOrDefault(ByteArray(1))

    private fun failuresKey(profileId: Long) = "failures_$profileId"
    private fun sinceKey(profileId: Long) = "since_$profileId"

    companion object {
        const val LENGTH = 4
        const val FREE_TRIES = 5
        const val FIRST_WAIT_MS = 30_000L
        const val MAX_WAIT_MS = 60L * 60 * 1000
        private const val ITERATIONS = 100_000
    }
}
