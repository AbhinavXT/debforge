package com.abhinavxt.debforge.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.prefs.SettingsStore
import com.abhinavxt.debforge.player.EqSettings
import com.abhinavxt.debforge.player.EqState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class EqualizerViewModel @Inject constructor(private val store: SettingsStore) : ViewModel() {
    val settings = store.eqFlow
    fun save(s: EqSettings) { viewModelScope.launch { store.setEq(s) } }
}

/** Equalizer and bass boost; opened from the full player's menu and from Settings. Sliders and chips are D-pad focusable. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EqualizerDialog(onDismiss: () -> Unit, vm: EqualizerViewModel = hiltViewModel()) {
    val info by EqState.info.collectAsState()
    val failed by EqState.failed.collectAsState()
    val saved by vm.settings.collectAsState(EqSettings())
    // Local copy while dragging; the player hears it through EqState.live, DataStore is written on release.
    var drag by remember { mutableStateOf<EqSettings?>(null) }
    val s = drag ?: info?.let { saved.resolved(it) } ?: saved
    fun live(n: EqSettings) { drag = n; EqState.live.value = n }
    // After a write the local value stays until DataStore emits the new one, so there is no flash of the old value.
    var committed by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(saved) { if (committed) { drag = null; committed = false } }
    fun commit(n: EqSettings) { drag = n; committed = true; vm.save(n) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.eq_title)) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_done)) } },
        text = {
            val info = info
            if (info == null) Text(stringResource(if (failed) R.string.eq_unsupported else R.string.eq_needs_playback))
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.eq_enable), style = MaterialTheme.typography.titleSmall)
                    Switch(s.enabled, { commit(s.copy(enabled = it, levels = s.levelsFor(info))) })
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    info.presetNames.forEachIndexed { i, n -> FilterChip(s.preset == i, { commit(s.withPreset(i, info)) }, { Text(n) }, enabled = s.enabled) }
                    FilterChip(s.preset == EqSettings.CUSTOM, { commit(s.copy(preset = EqSettings.CUSTOM, presetName = null, levels = s.levelsFor(info))) }, { Text(stringResource(R.string.eq_custom)) }, enabled = s.enabled)
                }
                val levels = s.levelsFor(info)
                levels.forEachIndexed { b, l ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val hz = info.centerHz[b]
                        Text(if (hz >= 1000) "${hz / 1000}k" else "$hz", Modifier.width(40.dp), style = MaterialTheme.typography.labelMedium)
                        Slider(
                            l.toFloat(), { live(s.withBand(b, it.toInt(), info)) }, enabled = s.enabled, onValueChangeFinished = { drag?.let(::commit) },
                            valueRange = info.minLevel.toFloat()..info.maxLevel.toFloat()
                        )
                    }
                }
                if (info.hasBass) {
                    Text(stringResource(R.string.eq_bass), style = MaterialTheme.typography.titleSmall)
                    Slider(s.bass.toFloat(), { live(s.copy(bass = it.toInt(), levels = levels)) }, enabled = s.enabled, onValueChangeFinished = { drag?.let(::commit) }, valueRange = 0f..EqSettings.BASS_MAX.toFloat())
                }
            }
        }
    )
}
