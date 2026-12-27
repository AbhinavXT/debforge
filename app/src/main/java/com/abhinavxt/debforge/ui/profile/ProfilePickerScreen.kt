package com.abhinavxt.debforge.ui.profile

import android.app.Activity
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.profile.Profile
import com.abhinavxt.debforge.ui.AppLockState

/** Who's watching: shown on a cold start with several profiles, and for a locked one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePickerScreen(viewModel: ProfilePickerViewModel = hiltViewModel()) {
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val activeId by viewModel.activeId.collectAsStateWithLifecycle()
    val asks by viewModel.asks.collectAsStateWithLifecycle()
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val activity = LocalContext.current as Activity

    // Out of the app, and nothing that was waiting runs later.
    BackHandler {
        AppLockState.waiting.clear()
        activity.moveTaskToBack(true)
    }

    // In front only once the app lock's own screen is gone, so the two prompts don't collide.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, asks, profiles.isEmpty()) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (AppLockState.isUnlocked()) viewModel.autoOpen(activity)
        }
    }

    val focus = remember { FocusRequester() }
    val television = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK ==
        Configuration.UI_MODE_TYPE_TELEVISION
    val inputMode = LocalInputModeManager.current
    // Only for a remote or keyboard: on touch it would leave a focus ring showing.
    val keys = television || inputMode.inputMode == InputMode.Keyboard
    LaunchedEffect(profiles.isEmpty(), keys) {
        if (profiles.isEmpty() || !keys) return@LaunchedEffect
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.systemBarsPadding()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    stringResource(R.string.profile_picker_title),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(32.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    profiles.forEach { profile ->
                        ProfileTile(
                            profile,
                            onClick = { viewModel.select(profile, activity) },
                            modifier = if (profile.id == activeId) Modifier.focusRequester(focus) else Modifier
                        )
                    }
                }
                Spacer(Modifier.height(32.dp))
                OutlinedButton(onClick = { viewModel.manage(activity) }) {
                    Text(stringResource(R.string.profile_manage))
                }
            }
        }
    }

    prompt?.let { asked ->
        PinPadDialog(
            title = stringResource(R.string.profile_pin_enter, profileName(asked.profile)),
            entry = asked.entry,
            error = if (asked.wrong) stringResource(R.string.profile_pin_wrong) else null,
            checking = asked.checking,
            onDigit = { viewModel.digit(it, activity) },
            onBackspace = viewModel::backspace,
            onDismiss = viewModel::cancelPin
        )
    }
    error?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            text = { Text(stringResource(it.message)) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.action_ok)) } }
        )
    }
}

@Composable
private fun ProfileTile(profile: Profile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val name = profileName(profile)
    Surface(
        onClick = onClick,
        interactionSource = source,
        shape = MaterialTheme.shapes.large,
        color = if (focused) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.background,
        border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = modifier.width(128.dp)
    ) {
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                ProfileCircle(name, profile.color, 88.dp)
                if (profile.locked) {
                    Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.align(Alignment.BottomEnd).size(28.dp)
                    ) {
                        Icon(Icons.Rounded.Lock, stringResource(R.string.profile_locked), Modifier.padding(5.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}
