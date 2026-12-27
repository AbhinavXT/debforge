package com.abhinavxt.debforge.ui.discover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

/**
 * D-pad: whatever carries the returned modifier takes focus once [ready], and again when [key] changes.
 * A lazy list's item is laid out some frames after its data arrives, so it is asked until it has focus.
 * Touch is unchanged.
 */
@Composable
internal fun firstFocus(ready: Boolean, key: Any? = Unit): Modifier {
    val requester = remember { FocusRequester() }
    val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(ready, key) {
        if (!keys || !ready) return@LaunchedEffect
        var tries = 0
        do {
            withFrameNanos { }
            runCatching { requester.requestFocus() }
        } while (!focused && ++tries < MAX_FRAMES)
    }
    return Modifier.focusRequester(requester).onFocusChanged { focused = it.hasFocus }
}

private const val MAX_FRAMES = 30
