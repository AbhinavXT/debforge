package com.abhinavxt.debforge.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.data.search.SearchRepository
import com.abhinavxt.debforge.data.search.SearchSource
import com.abhinavxt.debforge.data.search.SearchSourceStore
import com.abhinavxt.debforge.domain.SearchQuality
import com.abhinavxt.debforge.ui.components.RowDivider
import com.abhinavxt.debforge.ui.components.SectionCard
import com.abhinavxt.debforge.ui.components.SettingRow
import com.abhinavxt.debforge.ui.search.label
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class SearchSourcesViewModel @Inject constructor(
    private val store: SearchSourceStore,
    private val repository: SearchRepository,
    private val settings: SettingsStore
) : ViewModel() {

    val avoid: StateFlow<String> = settings.releaseAvoidFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")
    val prefer: StateFlow<String> = settings.releasePreferFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    val watchlistAutoAdd: StateFlow<Boolean> = settings.watchlistAutoAddFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val watchlistMinQuality: StateFlow<SearchQuality> =
        settings.watchlistMinQualityFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchQuality.FULL_HD)
    val watchlistMaxSizeGb: StateFlow<Int> = settings.watchlistMaxSizeGbFlow.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun setWatchlistAutoAdd(v: Boolean) { viewModelScope.launch { settings.setWatchlistAutoAdd(v) } }
    fun setWatchlistMinQuality(v: SearchQuality) { viewModelScope.launch { settings.setWatchlistMinQuality(v) } }
    fun setWatchlistMaxSizeGb(v: Int) { viewModelScope.launch { settings.setWatchlistMaxSizeGb(v) } }

    fun setAvoid(v: String) { viewModelScope.launch { settings.setReleaseAvoid(v) } }
    fun setPrefer(v: String) { viewModelScope.launch { settings.setReleasePrefer(v) } }

    val sources: StateFlow<List<SearchSource>> = store.sources
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    sealed interface Check {
        data object Idle : Check
        data object Checking : Check
        data object Saved : Check
        data class Problem(val message: String) : Check
    }

    private val _check = MutableStateFlow<Check>(Check.Idle)
    val check: StateFlow<Check> = _check.asStateFlow()

    fun resetCheck() { _check.value = Check.Idle }

    /** Tests the feed first; [force] saves without (the server is off right now). */
    fun add(name: String, url: String, apiKey: String, force: Boolean = false) {
        val host = url.trim().toHttpUrlOrNull()?.host
        val source = SearchSource(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { host ?: url.trim() },
            url = url.trim(),
            apiKey = apiKey.trim()
        )
        _check.value = Check.Checking
        viewModelScope.launch {
            val problem = if (force) null else repository.test(source)
            if (problem == null) {
                store.save(source)
                _check.value = Check.Saved
            } else {
                _check.value = Check.Problem(problem)
            }
        }
    }

    fun remove(source: SearchSource) { viewModelScope.launch { store.remove(source.id) } }
}

/** Settings → Search sources: the Jackett / Prowlarr feeds the Search tab uses, and release preferences. */
@Composable
fun SearchSourcesSection(viewModel: SearchSourcesViewModel = hiltViewModel()) {
    val sources by viewModel.sources.collectAsStateWithLifecycle()
    val avoid by viewModel.avoid.collectAsStateWithLifecycle()
    val prefer by viewModel.prefer.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var editingAvoid by remember { mutableStateOf(false) }
    var editingPrefer by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.padding(top = 20.dp)) {
        SettingRow(
            icon = Icons.Rounded.TravelExplore,
            title = stringResource(R.string.sources_title),
            subtitle = stringResource(R.string.sources_detail)
        )
        sources.forEach { source ->
            RowDivider()
            SettingRow(
                icon = Icons.Rounded.TravelExplore,
                title = source.name,
                subtitle = source.url.toHttpUrlOrNull()?.let { "${it.host}:${it.port}" } ?: source.url,
                trailing = {
                    IconButton(onClick = { viewModel.remove(source) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.sources_remove, source.name))
                    }
                }
            )
        }
        FilledTonalButton(
            onClick = { viewModel.resetCheck(); adding = true },
            modifier = Modifier.padding(start = 68.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
        ) {
            Text(stringResource(R.string.sources_add))
        }
        if (sources.isNotEmpty()) {
            RowDivider()
            SettingRow(
                icon = Icons.Rounded.Block,
                title = stringResource(R.string.release_avoid),
                subtitle = avoid.ifBlank { stringResource(R.string.release_none) },
                onClick = { editingAvoid = true }
            )
            RowDivider()
            SettingRow(
                icon = Icons.Rounded.Star,
                title = stringResource(R.string.release_prefer),
                subtitle = prefer.ifBlank { stringResource(R.string.release_none) },
                onClick = { editingPrefer = true }
            )
        }
    }

    WatchlistSettings(viewModel, hasSources = sources.isNotEmpty(), onAddSource = { viewModel.resetCheck(); adding = true })

    if (adding) AddSourceDialog(viewModel, onDismiss = { adding = false })
    if (editingAvoid) {
        WordsDialog(stringResource(R.string.release_avoid), avoid, onSave = viewModel::setAvoid, onDismiss = { editingAvoid = false })
    }
    if (editingPrefer) {
        WordsDialog(stringResource(R.string.release_prefer), prefer, onSave = viewModel::setPrefer, onDismiss = { editingPrefer = false })
    }
}

/** What the watchlist does with a release it finds; it only looks in the user's own sources, so without one there is nothing to set. */
@Composable
private fun WatchlistSettings(viewModel: SearchSourcesViewModel, hasSources: Boolean, onAddSource: () -> Unit) {
    val autoAdd by viewModel.watchlistAutoAdd.collectAsStateWithLifecycle()
    val minQuality by viewModel.watchlistMinQuality.collectAsStateWithLifecycle()
    val maxSizeGb by viewModel.watchlistMaxSizeGb.collectAsStateWithLifecycle()

    SectionCard(modifier = Modifier.padding(top = 20.dp), title = stringResource(R.string.watchlist_title)) {
        if (!hasSources) {
            // Clickable so a D-pad can reach it, and scroll to it.
            SettingRow(
                icon = Icons.Rounded.NotificationsActive,
                title = stringResource(R.string.watchlist_state_no_source),
                onClick = onAddSource
            )
            return@SectionCard
        }
        ChoiceRow(
            icon = Icons.Rounded.NotificationsActive,
            title = stringResource(R.string.watchlist_set_when_found),
            current = autoAdd,
            options = listOf(false, true),
            // The explanation is part of the choice, so it is read before picking it.
            label = {
                if (it) stringResource(R.string.watchlist_set_auto_add) + "\n" + stringResource(R.string.watchlist_set_auto_add_detail)
                else stringResource(R.string.watchlist_set_notify)
            },
            onPick = viewModel::setWatchlistAutoAdd
        )
        RowDivider()
        ChoiceRow(
            icon = Icons.Rounded.HighQuality,
            title = stringResource(R.string.watchlist_set_min_quality),
            current = minQuality,
            options = listOf(SearchQuality.ANY, SearchQuality.SD, SearchQuality.HD, SearchQuality.FULL_HD, SearchQuality.UHD),
            label = { it.label() },
            onPick = viewModel::setWatchlistMinQuality
        )
        RowDivider()
        ChoiceRow(
            icon = Icons.Rounded.SdStorage,
            title = stringResource(R.string.watchlist_set_max_size),
            current = maxSizeGb,
            options = WATCHLIST_SIZE_CHOICES_GB,
            label = { if (it == 0) stringResource(R.string.watchlist_set_any_size) else "$it GB" },
            onPick = viewModel::setWatchlistMaxSizeGb
        )
    }
}

/** Largest release the watchlist takes, in GB; 0 = any size. */
private val WATCHLIST_SIZE_CHOICES_GB = listOf(0, 2, 5, 10, 20, 40, 80)

/** Edits a comma-separated list of release-name words. */
@Composable
private fun WordsDialog(title: String, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.release_words_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = { Text("x265, REMUX") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text); onDismiss() }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun AddSourceDialog(viewModel: SearchSourcesViewModel, onDismiss: () -> Unit) {
    val check by viewModel.check.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    if (check is SearchSourcesViewModel.Check.Saved) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val checking = check is SearchSourcesViewModel.Check.Checking
    val problem = (check as? SearchSourcesViewModel.Check.Problem)?.message

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sources_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sources_add_body), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = url, onValueChange = { url = it.trim(); viewModel.resetCheck() },
                    label = { Text(stringResource(R.string.sources_url)) },
                    placeholder = { Text("http://192.168.1.5:9117/api/v2.0/indexers/all/results/torznab/") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it.trim(); viewModel.resetCheck() },
                    label = { Text(stringResource(R.string.sources_api_key)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name, onValueChange = { name = it; viewModel.resetCheck() },
                    label = { Text(stringResource(R.string.sources_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            // Saving anyway only makes sense for a real link (the server may just be off).
            if (problem != null && url.toHttpUrlOrNull() != null) {
                TextButton(onClick = { viewModel.add(name, url, key, force = true) }) {
                    Text(stringResource(R.string.os_save_anyway))
                }
            } else {
                TextButton(onClick = { viewModel.add(name, url, key) }, enabled = url.isNotBlank() && !checking && problem == null) {
                    if (checking) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text(stringResource(R.string.action_save))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
