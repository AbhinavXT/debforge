package com.abhinavxt.debforge.ui

import android.os.Bundle
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.ui.theme.DebforgeTheme

/** Opaque screen shown over the app while it is locked; the app underneath keeps its state. Finishes on unlock. */
class LockActivity : ComponentActivity() {
    private var signal: CancellationSignal? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Bar icons follow the system theme, like DebforgeTheme's default (dark icons on the light page).
        enableEdgeToEdge()
        setContent {
            DebforgeTheme {
                BackHandler { AppLockState.dismissed(); moveTaskToBack(true) }
                LockScreen(onUnlock = ::prompt)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppLockState.lockStarted(this)
        // No screen lock any more (removed while we were away): nothing could unlock, so let the user in.
        if (!appLockAvailable(this)) AppLockState.unlock()
        if (AppLockState.isUnlocked()) { finish(); return }
        prompt()
    }

    override fun onStop() {
        AppLockState.stopped(this)
        super.onStop()
    }

    private fun prompt() {
        if (AppLockState.prompting) return
        signal = authenticateAppLock(this) { ok ->
            if (ok || !appLockAvailable(this)) { // e.g. "no credentials" errors: never leave the user stuck here
                if (ok) AppLockState.passed()
                AppLockState.unlock()
                finish()
            }
        }
    }

    override fun onDestroy() {
        signal?.cancel()
        signal?.let(AppLockState::promptEnded)
        AppLockState.lockDestroyed(this)
        super.onDestroy()
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onUnlock, modifier = Modifier.focusRequester(focus)) { Text(stringResource(R.string.lock_unlock)) }
        }
    }
}
