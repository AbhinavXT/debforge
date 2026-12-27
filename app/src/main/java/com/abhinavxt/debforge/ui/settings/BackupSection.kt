@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.abhinavxt.debforge.ui.settings

import com.abhinavxt.debforge.domain.readUpTo
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import com.abhinavxt.debforge.ui.components.SectionCard
import com.abhinavxt.debforge.ui.components.SettingRow
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.backup.BackupCrypto
import com.abhinavxt.debforge.data.backup.BackupManager
import com.abhinavxt.debforge.data.repository.AuthRepository
import com.abhinavxt.debforge.download.DownloadScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject

sealed interface BackupUi {
    data object Idle : BackupUi
    data object Working : BackupUi
    /** Restore file needs the password for its sign-ins. */
    data class NeedsPassword(val uri: Uri, val wrongPassword: Boolean = false) : BackupUi
    data class Done(val message: String) : BackupUi
    data class Failed(val message: String) : BackupUi
}

@HiltViewModel
class BackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backup: BackupManager,
    private val auth: AuthRepository,
    private val scheduler: DownloadScheduler,
    private val sync: com.abhinavxt.debforge.data.backup.SyncFolder
) : ViewModel() {

    private val _ui = MutableStateFlow<BackupUi>(BackupUi.Idle)
    val ui: StateFlow<BackupUi> = _ui.asStateFlow()

    /**
     * Password chosen in the options dialog, waiting for the user to pick where
     * to save. Held here (not in composition) so a rotation while the system
     * picker is open doesn't silently drop the sign-ins from the backup.
     */
    private var pendingPassword: CharArray? = null

    fun setPendingPassword(password: CharArray?) {
        pendingPassword?.fill('\u0000')
        pendingPassword = password
    }

    /** Called with the picker's result; null = the user backed out. */
    fun onSaveLocation(uri: Uri?) {
        val pw = pendingPassword
        pendingPassword = null
        if (uri != null) export(uri, pw) else pw?.fill('\u0000')
    }

    override fun onCleared() {
        pendingPassword?.fill('\u0000')
    }

    fun dismiss() { _ui.value = BackupUi.Idle }

    data class FolderState(val name: String?, val lastBackupAt: Long, val error: String?, val accessLost: Boolean = false)

    private val _folder = MutableStateFlow(readFolder())
    val folder: StateFlow<FolderState> = _folder.asStateFlow()

    private fun readFolder() = FolderState(
        sync.folder?.let { u -> Uri.decode(u.lastPathSegment.orEmpty()).substringAfterLast(':').substringAfterLast('/').ifEmpty { u.toString() } },
        sync.lastBackupAt, sync.lastError, sync.accessLost || sync.errorIsAccessLost
    )

    /** The user picked the sync folder: remember it, schedule the daily backup and write one now. */
    fun onSyncFolder(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            sync.setFolder(uri)
            com.abhinavxt.debforge.download.SyncBackupJobService.sync(context, true)
            _folder.value = readFolder()
            backUpToFolder()
        }
    }

    fun stopSync() {
        viewModelScope.launch {
            sync.clear()
            com.abhinavxt.debforge.download.SyncBackupJobService.sync(context, false)
            _folder.value = readFolder()
        }
    }

    fun backUpToFolder() {
        _ui.value = BackupUi.Working
        viewModelScope.launch {
            _ui.value = try {
                sync.backUp()
                BackupUi.Done(context.getString(R.string.sync_backed_up))
            } catch (e: Exception) {
                BackupUi.Failed(
                    if (e is com.abhinavxt.debforge.data.backup.SyncFolder.AccessLostException) context.getString(R.string.sync_access_lost)
                    else context.getString(R.string.backup_failed, e.message.orEmpty())
                )
            }
            _folder.value = readFolder()
        }
    }

    fun mergeFromFolder() {
        _ui.value = BackupUi.Working
        viewModelScope.launch {
            _ui.value = try {
                val r = sync.mergeOthers()
                com.abhinavxt.debforge.download.follow.FollowJobService.sync(context, r.anyFollows)
                val text = when {
                    r.files == 0 -> context.getString(R.string.sync_merge_no_files)
                    r.files == r.skipped -> context.getString(R.string.sync_merge_all_skipped)
                    else -> buildString {
                        val res = context.resources
                        append(res.getQuantityString(R.plurals.sync_merge_positions, r.positions, r.positions))
                        append(", ")
                        append(res.getQuantityString(R.plurals.sync_merge_playlists, r.playlists, r.playlists)).append(".")
                        if (r.other > 0) append("\n").append(res.getQuantityString(R.plurals.sync_merge_other, r.other, r.other))
                        if (r.skipped > 0) append("\n").append(res.getQuantityString(R.plurals.sync_merge_skipped, r.skipped, r.skipped))
                    }
                }
                BackupUi.Done(text)
            } catch (e: Exception) {
                BackupUi.Failed(
                    if (e is com.abhinavxt.debforge.data.backup.SyncFolder.AccessLostException) context.getString(R.string.sync_access_lost)
                    else context.getString(R.string.sync_merge_failed, e.message.orEmpty())
                )
            }
        }
    }

    fun export(uri: Uri, password: CharArray?) {
        _ui.value = BackupUi.Working
        viewModelScope.launch {
            _ui.value = try {
                val json = withContext(Dispatchers.Default) { backup.export(password) }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                        ?: throw IOException("can't write there")
                }
                BackupUi.Done(context.getString(
                    if (password != null) R.string.backup_saved_with_signins else R.string.backup_saved
                ))
            } catch (e: Exception) {
                BackupUi.Failed(context.getString(R.string.backup_failed, e.message.orEmpty()))
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    /** Step 1 of restoring: read the file, ask for a password only if it has sign-ins. */
    fun startRestore(uri: Uri) {
        _ui.value = BackupUi.Working
        viewModelScope.launch {
            try {
                val preview = backup.preview(read(uri))
                if (preview.hasSecrets) _ui.value = BackupUi.NeedsPassword(uri) else restore(uri, null)
            } catch (e: Exception) {
                _ui.value = BackupUi.Failed(messageFor(e))
            }
        }
    }

    /** Step 2. A null password restores the settings only. */
    fun restore(uri: Uri, password: CharArray?) {
        _ui.value = BackupUi.Working
        viewModelScope.launch {
            _ui.value = try {
                val r = withContext(Dispatchers.Default) { backup.restore(read(uri), password) }
                scheduler.ensureRunning(foreground = true) // download rules may have changed
                val parts = mutableListOf(context.resources.getQuantityString(
                    R.plurals.restore_settings_n, r.settingsApplied, r.settingsApplied
                ))
                if (r.services.isNotEmpty()) {
                    parts += context.getString(R.string.restore_signins, r.services.joinToString { auth.info(it).displayName })
                }
                if (r.followsAdded > 0) {
                    parts += context.resources.getQuantityString(R.plurals.restore_follows_n, r.followsAdded, r.followsAdded)
                }
                if (r.favouritesAdded + r.playlistsAdded + r.historyAdded + r.searchesAdded > 0) {
                    parts += context.getString(
                        R.string.restore_done_lists, r.favouritesAdded, r.playlistsAdded, r.historyAdded, r.searchesAdded
                    )
                }
                if (r.subscriptionsAdded > 0) {
                    parts += context.resources.getQuantityString(R.plurals.restore_subscriptions_n, r.subscriptionsAdded, r.subscriptionsAdded)
                }
                com.abhinavxt.debforge.download.follow.FollowJobService.sync(context, r.anyFollows)
                if (r.profileRowsSkipped > 0) {
                    parts += context.resources.getQuantityString(
                        R.plurals.restore_profile_rows_n, r.profileRowsSkipped, r.profileRowsSkipped
                    )
                }
                if (r.skippedFolder) parts += context.getString(R.string.restore_folder_skipped)
                BackupUi.Done(parts.joinToString("\n"))
            } catch (e: BackupCrypto.WrongPasswordException) {
                BackupUi.NeedsPassword(uri, wrongPassword = true)
            } catch (e: Exception) {
                BackupUi.Failed(messageFor(e))
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    private suspend fun read(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
            // Backups are small (history included); refuse anything over the cap rather than load it.
            val bytes = input.readUpTo(MAX_BYTES + 1)
            if (bytes.size > MAX_BYTES) throw BackupManager.BackupFormatException()
            String(bytes)
        } ?: throw IOException("can't open the file")
    }

    private fun messageFor(e: Exception): String = when {
        e is BackupManager.BackupFormatException && e.newer -> context.getString(R.string.restore_newer)
        e is BackupManager.BackupFormatException -> context.getString(R.string.restore_not_backup)
        else -> context.getString(R.string.restore_failed, e.message.orEmpty())
    }

    private companion object {
        const val MAX_BYTES = 16 * 1024 * 1024
    }
}

@Composable
fun BackupSection(viewModel: BackupViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var showOptions by remember { mutableStateOf(false) }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        viewModel.onSaveLocation(uri)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.startRestore(uri)
    }

    val folder by viewModel.folder.collectAsStateWithLifecycle()
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        viewModel.onSyncFolder(uri)
    }

    SectionCard(modifier = Modifier.padding(top = 20.dp)) {
        SettingRow(
            icon = Icons.Rounded.SettingsBackupRestore,
            title = stringResource(R.string.backup_title),
            subtitle = stringResource(R.string.backup_detail)
        )
        FlowRow(
            Modifier.padding(start = 68.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(onClick = { showOptions = true }, enabled = ui !is BackupUi.Working) {
                Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.backup_create))
            }
            OutlinedButton(
                onClick = { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                enabled = ui !is BackupUi.Working
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.backup_restore))
            }
        }
    }

    SectionCard(modifier = Modifier.padding(top = 12.dp)) {
        SettingRow(
            icon = Icons.Rounded.Sync,
            title = stringResource(R.string.sync_title),
            subtitle = if (folder.name == null) stringResource(R.string.sync_detail)
            else stringResource(R.string.sync_folder_is, folder.name.orEmpty())
        )
        Text(
            stringResource(R.string.sync_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 8.dp)
        )
        Text(
            stringResource(R.string.sync_removal_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 8.dp)
        )
        if (folder.name != null) {
            val status = if (folder.accessLost) stringResource(R.string.sync_access_lost)
                else folder.error?.let { stringResource(R.string.sync_last_failed, it) }
                ?: if (folder.lastBackupAt > 0) stringResource(
                    R.string.sync_last_backup,
                    android.text.format.DateUtils.getRelativeTimeSpanString(folder.lastBackupAt).toString()
                ) else null
            if (status != null) Text(
                status,
                style = MaterialTheme.typography.bodySmall,
                color = if (folder.error != null || folder.accessLost) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 68.dp, end = 16.dp, bottom = 8.dp)
            )
        }
        FlowRow(
            Modifier.padding(start = 68.dp, end = 16.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val idle = ui !is BackupUi.Working
            FilledTonalButton(onClick = { pickFolder.launch(null) }, enabled = idle) {
                Text(stringResource(if (folder.name == null) R.string.sync_choose_folder else R.string.sync_change_folder))
            }
            if (folder.name != null) {
                OutlinedButton(onClick = viewModel::backUpToFolder, enabled = idle) { Text(stringResource(R.string.sync_back_up_now)) }
                OutlinedButton(onClick = viewModel::mergeFromFolder, enabled = idle) { Text(stringResource(R.string.sync_merge)) }
                TextButton(onClick = viewModel::stopSync, enabled = idle) { Text(stringResource(R.string.sync_stop)) }
            }
        }
    }

    if (showOptions) {
        BackupOptionsDialog(
            onDismiss = { showOptions = false },
            onConfirm = { password ->
                showOptions = false
                viewModel.setPendingPassword(password)
                create.launch("debforge-backup-${LocalDate.now()}.json")
            }
        )
    }

    when (val s = ui) {
        is BackupUi.NeedsPassword -> RestorePasswordDialog(
            wrong = s.wrongPassword,
            onRestore = { viewModel.restore(s.uri, it) },
            onSettingsOnly = { viewModel.restore(s.uri, null) },
            onDismiss = viewModel::dismiss
        )
        is BackupUi.Done -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.backup_title)) },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.action_ok)) } }
        )
        is BackupUi.Failed -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(stringResource(R.string.backup_title)) },
            text = { Text(s.message, color = MaterialTheme.colorScheme.error) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.action_ok)) } }
        )
        else -> Unit
    }
}

/** Include sign-ins? If so, a password (twice) that encrypts them. */
@Composable
private fun BackupOptionsDialog(onDismiss: () -> Unit, onConfirm: (CharArray?) -> Unit) {
    var includeSignIns by remember { mutableStateOf(false) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val tooShort = includeSignIns && pw.length < MIN_PASSWORD
    val mismatch = includeSignIns && pw2.isNotEmpty() && pw != pw2
    val ok = !includeSignIns || (!tooShort && pw == pw2)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_create)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backup_what), style = MaterialTheme.typography.bodyMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.backup_include_signins), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.backup_include_signins_detail),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = includeSignIns, onCheckedChange = { includeSignIns = it })
                }
                if (includeSignIns) {
                    OutlinedTextField(
                        value = pw, onValueChange = { pw = it },
                        label = { Text(stringResource(R.string.backup_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        supportingText = { if (tooShort) Text(stringResource(R.string.backup_password_short, MIN_PASSWORD)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pw2, onValueChange = { pw2 = it },
                        label = { Text(stringResource(R.string.backup_password_again)) },
                        singleLine = true,
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        supportingText = { if (mismatch) Text(stringResource(R.string.backup_password_mismatch)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        stringResource(R.string.backup_password_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(if (includeSignIns) pw.toCharArray() else null) }, enabled = ok) {
                Text(stringResource(R.string.backup_choose_location))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun RestorePasswordDialog(
    wrong: Boolean,
    onRestore: (CharArray) -> Unit,
    onSettingsOnly: () -> Unit,
    onDismiss: () -> Unit
) {
    var pw by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.restore_needs_password), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = pw, onValueChange = { pw = it },
                    label = { Text(stringResource(R.string.backup_password)) },
                    singleLine = true,
                    isError = wrong,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { if (wrong) Text(stringResource(R.string.restore_wrong_password)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onRestore(pw.toCharArray()) }, enabled = pw.isNotEmpty()) {
                Text(stringResource(R.string.backup_restore))
            }
        },
        dismissButton = {
            TextButton(onClick = onSettingsOnly) { Text(stringResource(R.string.restore_settings_only)) }
        }
    )
}

private const val MIN_PASSWORD = 8
