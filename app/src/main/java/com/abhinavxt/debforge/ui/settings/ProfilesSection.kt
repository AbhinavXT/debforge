package com.abhinavxt.debforge.ui.settings

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.ui.components.RowDivider
import com.abhinavxt.debforge.ui.components.SectionCard
import com.abhinavxt.debforge.ui.components.SettingRow
import com.abhinavxt.debforge.ui.components.dpadEscape
import com.abhinavxt.debforge.ui.components.rememberCursorField
import com.abhinavxt.debforge.ui.profile.PROFILE_COLOURS
import com.abhinavxt.debforge.ui.profile.PinPadDialog
import com.abhinavxt.debforge.ui.profile.ProfileCircle
import com.abhinavxt.debforge.ui.profile.profileName

private const val MAX_NAME = 30

/** The dialog open over the list. */
private enum class Editing { NONE, ADD, MENU, RENAME, COLOUR }

@Composable
fun ProfilesSection(viewModel: ProfilesViewModel = hiltViewModel()) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val newPin by viewModel.newPin.collectAsStateWithLifecycle()
    val deleting by viewModel.deleting.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val openError by viewModel.openError.collectAsStateWithLifecycle()
    val activity = LocalContext.current as Activity
    var editing by rememberSaveable { mutableStateOf(Editing.NONE) }
    var editedId by rememberSaveable { mutableStateOf(0L) }
    val edited = rows.firstOrNull { it.profile.id == editedId }

    SectionCard(modifier = Modifier.padding(top = 8.dp)) {
        rows.forEachIndexed { i, row ->
            if (i > 0) RowDivider()
            ProfileListRow(row) {
                editedId = row.profile.id
                editing = Editing.MENU
            }
        }
        RowDivider()
        SettingRow(
            icon = Icons.Rounded.Add,
            title = stringResource(R.string.profile_add),
            onClick = { editing = Editing.ADD }
        )
        if (busy) CircularProgressIndicator(Modifier.padding(16.dp).size(24.dp).align(Alignment.CenterHorizontally))
    }

    val close = { editing = Editing.NONE }
    when (editing) {
        Editing.NONE -> Unit
        Editing.ADD -> NameDialog(
            title = stringResource(R.string.profile_add),
            initial = "",
            colour = rows.size % PROFILE_COLOURS.size,
            blankAllowed = false,
            onDismiss = close
        ) { name, colour -> close(); viewModel.create(name, colour) }
        Editing.MENU -> edited?.let { row ->
            ProfileMenu(
                row,
                onDismiss = close,
                onSwitch = { close(); viewModel.switchTo(row.profile, activity) },
                onRename = { editing = Editing.RENAME },
                onColour = { editing = Editing.COLOUR },
                onLock = {
                    close()
                    when (row.lock) {
                        LockChoice.SCREEN_LOCK_ON -> viewModel.screenLock(row.profile, true)
                        LockChoice.SCREEN_LOCK_OFF -> viewModel.screenLock(row.profile, false)
                        LockChoice.SET_PIN -> viewModel.startPin(row.profile)
                        LockChoice.REMOVE_PIN -> viewModel.removePin(row.profile)
                        LockChoice.SWITCH_FIRST, LockChoice.DEFAULT_NO_PIN -> Unit
                    }
                },
                onDelete = { close(); viewModel.askDelete(row) }
            )
        }
        Editing.RENAME -> edited?.let { row ->
            NameDialog(
                title = stringResource(R.string.profile_rename),
                initial = row.profile.name,
                colour = null,
                blankAllowed = row.profile.isDefault,
                onDismiss = close
            ) { name, _ -> close(); viewModel.rename(row.profile, name) }
        }
        Editing.COLOUR -> edited?.let { row ->
            AlertDialog(
                onDismissRequest = close,
                title = { Text(stringResource(R.string.profile_colour)) },
                text = { Swatches(row.profile.color) { close(); viewModel.recolor(row.profile, it) } },
                confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } }
            )
        }
    }

    deleting?.let { profile ->
        val name = profileName(profile)
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.profile_delete_title, name)) },
            text = { Text(stringResource(R.string.profile_delete_body, name)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDelete) {
                    Text(stringResource(R.string.profile_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelDelete) { Text(stringResource(R.string.action_cancel)) } }
        )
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
    newPin?.let { pin ->
        PinPadDialog(
            title = if (pin.first == null) stringResource(R.string.profile_pin_new, profileName(pin.profile))
            else stringResource(R.string.profile_pin_repeat),
            entry = pin.entry,
            error = if (pin.mismatch) stringResource(R.string.profile_pin_mismatch) else null,
            checking = false,
            onDigit = viewModel::newPinDigit,
            onBackspace = viewModel::newPinBackspace,
            onDismiss = viewModel::cancelNewPin
        )
    }
    openError?.let { Notice(stringResource(it.message), viewModel::dismissOpenError) }
    message?.let { Notice(stringResource(it), viewModel::dismissMessage) }
}

@Composable
private fun Notice(text: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) } }
    )
}

@Composable
private fun ProfileListRow(row: ProfileRow, onClick: () -> Unit) {
    val name = profileName(row.profile)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileCircle(name, row.profile.color, 36.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (row.active) Text(
                stringResource(R.string.profile_in_use),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (row.profile.locked) Icon(
            Icons.Rounded.Lock, stringResource(R.string.profile_locked),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** What can be done with one profile. */
@Composable
private fun ProfileMenu(
    row: ProfileRow,
    onDismiss: () -> Unit,
    onSwitch: () -> Unit,
    onRename: () -> Unit,
    onColour: () -> Unit,
    onLock: () -> Unit,
    onDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(profileName(row.profile)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!row.active) MenuAction(stringResource(R.string.profile_switch), onSwitch)
                MenuAction(stringResource(R.string.profile_rename), onRename)
                MenuAction(stringResource(R.string.profile_colour), onColour)
                when (row.lock) {
                    LockChoice.SCREEN_LOCK_ON -> MenuAction(stringResource(R.string.profile_screen_lock), onLock)
                    LockChoice.SCREEN_LOCK_OFF -> MenuAction(stringResource(R.string.profile_screen_lock_off), onLock)
                    LockChoice.SET_PIN -> MenuAction(stringResource(R.string.profile_set_pin), onLock)
                    LockChoice.REMOVE_PIN -> MenuAction(stringResource(R.string.profile_remove_pin), onLock)
                    LockChoice.SWITCH_FIRST -> Note(stringResource(R.string.profile_switch_to_change_lock))
                    LockChoice.DEFAULT_NO_PIN -> Note(stringResource(R.string.profile_default_no_pin))
                }
                when {
                    row.canDelete -> MenuAction(stringResource(R.string.profile_delete), onDelete, MaterialTheme.colorScheme.error)
                    row.profile.isDefault -> Note(stringResource(R.string.profile_delete_default))
                    else -> Note(stringResource(R.string.profile_delete_in_use))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun MenuAction(text: String, onClick: () -> Unit, colour: Color = MaterialTheme.colorScheme.onSurface) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Surface(
        onClick = onClick,
        interactionSource = source,
        shape = MaterialTheme.shapes.medium,
        color = if (focused) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        contentColor = colour,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp))
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
    )
}

/** A name, and with [colour] the circle's colour too. */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    colour: Int?,
    blankAllowed: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Int) -> Unit
) {
    var name by rememberSaveable { mutableStateOf(initial) }
    var picked by rememberSaveable { mutableIntStateOf(colour ?: 0) }
    val (field, onField) = rememberCursorField(name)
    val ok = blankAllowed || name.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = field,
                    onValueChange = { if (it.text.length <= MAX_NAME) { onField(it); name = it.text } },
                    label = { Text(stringResource(R.string.profile_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().dpadEscape(field)
                )
                if (colour != null) Swatches(picked) { picked = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.trim(), picked) }, enabled = ok) { Text(stringResource(R.string.action_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(selected: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PROFILE_COLOURS.forEachIndexed { i, colour ->
            val description = stringResource(R.string.profile_colour_n, i + 1)
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            Surface(
                shape = CircleShape,
                color = colour,
                contentColor = Color.White,
                border = if (focused) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null,
                modifier = Modifier.size(40.dp)
                    .selectable(
                        selected = i == selected, interactionSource = source, indication = null,
                        role = Role.RadioButton, onClick = { onPick(i) }
                    )
                    .semantics { contentDescription = description }
            ) {
                if (i == selected) Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.padding(8.dp))
            }
        }
    }
}
