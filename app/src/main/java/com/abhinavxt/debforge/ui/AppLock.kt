package com.abhinavxt.debforge.ui

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R

/** Process-wide lock state: starts locked, so a cold start (or a restart after the process died) asks. */
object AppLockState {
    var enabled by mutableStateOf<Boolean?>(null) // null until the setting has been read
    var unlocked by mutableStateOf(false)
    var timeoutSeconds = com.abhinavxt.debforge.domain.AppLockRule.DEFAULT_TIMEOUT_SECONDS
    var leftAtMs: Long? = null
    var prompting = false

    /** Content stays hidden until the setting is known and, when on, the user has authenticated. */
    val gated get() = enabled != false && !unlocked
}

private const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

/** False when the device has no fingerprint/face and no screen lock to fall back on. */
fun appLockAvailable(activity: Activity): Boolean =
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

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.height(48.dp))
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onUnlock) { Text(stringResource(R.string.lock_unlock)) }
        }
    }
}
