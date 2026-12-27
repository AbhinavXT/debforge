package com.abhinavxt.debforge.ui.profile

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.profile.ProfileLock

private val DIGIT_KEYS = listOf(
    Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine
)
private val NUMPAD_KEYS = listOf(
    Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4,
    Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9
)

/** The digit a remote's or keyboard's [key] types; null for any other key. */
internal fun digitOf(key: Key): Char? {
    val digit = DIGIT_KEYS.indexOf(key).takeIf { it >= 0 } ?: NUMPAD_KEYS.indexOf(key)
    return if (digit >= 0) '0' + digit else null
}

/** Four masked digits and a number pad, for touch, a D-pad and number keys. [error] shows under the title. */
@Composable
fun PinPadDialog(
    title: String,
    entry: PinEntry,
    error: String?,
    checking: Boolean,
    onDigit: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            runCatching { first.requestFocus() }
        }
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.onPreviewKeyEvent { event ->
                val digit = digitOf(event.key)
                val delete = event.key == Key.Backspace || event.key == Key.Delete
                if (digit == null && !delete) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) if (digit != null) onDigit(digit) else onBackspace()
                true
            }
        ) {
            Column(
                Modifier.padding(horizontal = 24.dp, vertical = 16.dp).widthIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Dots(entry.digits.length)
                val message = if (entry.waitMs > 0) {
                    stringResource(R.string.profile_pin_wait, DateUtils.formatElapsedTime((entry.waitMs + 999) / 1000))
                } else error
                Text(
                    message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    minLines = 2,
                    modifier = Modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }
                )
                // A number pad reads left to right in every language.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    // The keys stay focusable during a wait, or a remote would lose its place.
                    val enabled = entry.waitMs <= 0 && !checking
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("123", "456", "789").forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { digit ->
                                    PinKey(enabled, { onDigit(digit) }, if (digit == '1') Modifier.focusRequester(first) else Modifier) {
                                        Text("$digit", style = MaterialTheme.typography.titleLarge)
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Spacer(Modifier.size(64.dp, 52.dp))
                            PinKey(enabled, { onDigit('0') }) { Text("0", style = MaterialTheme.typography.titleLarge) }
                            PinKey(enabled, onBackspace) {
                                Icon(Icons.AutoMirrored.Rounded.Backspace, stringResource(R.string.profile_pin_delete))
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    }
}

@Composable
private fun Dots(filled: Int) {
    val described = stringResource(R.string.profile_pin_digits, filled, ProfileLock.LENGTH)
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = described }
    ) {
        repeat(ProfileLock.LENGTH) { i ->
            val colour = MaterialTheme.colorScheme.primary
            Box(
                Modifier.size(14.dp)
                    .background(if (i < filled) colour else MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
                    .border(2.dp, colour, CircleShape)
            )
        }
    }
}

@Composable
private fun PinKey(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val colours = MaterialTheme.colorScheme
    Surface(
        onClick = { if (enabled) onClick() },
        interactionSource = source,
        shape = CircleShape,
        color = if (focused) colours.primaryContainer else colours.surfaceContainerHighest,
        contentColor = (if (focused) colours.onPrimaryContainer else colours.onSurface)
            .copy(alpha = if (enabled) 1f else 0.38f),
        border = if (focused) BorderStroke(2.dp, colours.primary) else null,
        modifier = modifier.size(64.dp, 52.dp)
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}
