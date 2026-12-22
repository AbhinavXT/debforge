package com.abhinavxt.debforge.ui.youtube

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abhinavxt.debforge.R
import com.abhinavxt.debforge.data.subscriptions.ObserveCheckNow
import com.abhinavxt.debforge.data.subscriptions.SubscriptionEntity
import com.abhinavxt.debforge.data.subscriptions.SubscriptionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The observed playlists and auto-downloading channels, and what the management dialog does to them. */
@HiltViewModel
class ObservedSourcesViewModel @Inject constructor(
    private val subscriptions: SubscriptionRepository,
    private val checkNow: ObserveCheckNow,
) : ViewModel() {
    val sources: StateFlow<List<SubscriptionEntity>> = subscriptions.subscriptions
        .map { list -> list.filter(::isObserved).sortedBy { it.title.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow<Set<Long>>(emptySet())
    /** Sources with an action running. */
    val busy: StateFlow<Set<Long>> = _busy.asStateFlow()

    private val _message = MutableStateFlow<Int?>(null)
    /** A failure to show in the dialog (string resource), until [clearMessage]. */
    val message: StateFlow<Int?> = _message.asStateFlow()

    private val _note = MutableStateFlow<CheckNowNote?>(null)
    /** What the last "Check now" did, until [clearMessage] or the next action. */
    val note: StateFlow<CheckNowNote?> = _note.asStateFlow()

    fun clearMessage() { _message.value = null; _note.value = null }

    private fun run(id: Long, @StringRes failure: Int = R.string.yt_observe_failed, block: suspend () -> Unit) {
        if (id in _busy.value) return
        _busy.update { it + id }
        _note.value = null
        viewModelScope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { _message.value = failure }
            finally { _busy.update { it - id } }
        }
    }

    fun pause(id: Long) = run(id) { subscriptions.pause(id) }
    fun resume(id: Long) = run(id) { subscriptions.resume(id) }
    fun check(id: Long) = run(id) { _note.value = checkNowNote(checkNow.check(id)) }
    fun save(id: Long, form: ObserveForm) = run(id) { subscriptions.setObserve(id, form.toSettings()) }
    fun remove(id: Long) = run(id) { subscriptions.removeObserve(id) }
}
