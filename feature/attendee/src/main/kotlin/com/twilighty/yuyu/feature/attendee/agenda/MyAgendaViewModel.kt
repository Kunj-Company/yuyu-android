package com.twilighty.yuyu.feature.attendee.agenda

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.AgendaRepository
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.feature.attendee.navigation.MyAgendaRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class MyAgendaUiState(
    val eventTitle: String,
    val timezone: String,
    /** First load with nothing saved on the phone. */
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    /** Null until an agenda (fresh or saved) is known. */
    val agenda: AgendaDto? = null,
    /** Sessions being unstarred (already gone from [items]). */
    val removing: Set<String> = emptySet(),
    /** The last refresh couldn't reach the server; the saved agenda is shown. */
    val offline: Boolean = false,
    /** A failure with nothing saved to show. */
    val error: String? = null,
    val message: String? = null,
) {
    val items: List<AgendaItem> get() = agenda?.let { a -> agendaItems(a.copy(sessions = a.sessions.filter { it.id !in removing })) }.orEmpty()
    val open: Boolean get() = agenda?.open == true
}

/** "My agenda" for one registration: starred sessions at live times, soonest first, with clashes. */
@HiltViewModel
class MyAgendaViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: AgendaRepository,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<MyAgendaRoute>()
    private val state = MutableStateFlow(MyAgendaUiState(eventTitle = route.eventTitle, timezone = route.timezone))
    val uiState: StateFlow<MyAgendaUiState> = state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.cachedAgenda(route.rsvpId)?.let { saved ->
                state.update { if (it.agenda == null) it.copy(agenda = saved, loading = false) else it }
            }
            fetch()
        }
    }

    fun refresh() {
        if (state.value.refreshing) return
        state.update { it.copy(refreshing = true) }
        viewModelScope.launch { fetch() }
    }

    private suspend fun fetch() {
        when (val result = repository.agenda(route.rsvpId)) {
            is AppResult.Success -> state.update {
                it.copy(loading = false, refreshing = false, offline = false, error = null, agenda = result.data)
            }
            is AppResult.Failure -> state.update {
                val hasSaved = it.agenda != null
                it.copy(
                    loading = false,
                    refreshing = false,
                    offline = result.error is AppError.Network,
                    error = if (hasSaved) null else result.error.message,
                    message = if (hasSaved && result.error !is AppError.Network) agendaErrorMessage(result.error) else it.message,
                )
            }
        }
    }

    /** Removes the star at once and puts it back if the server refuses. */
    fun unstar(sessionId: String) {
        val current = state.value
        if (sessionId in current.removing || current.agenda?.sessions?.none { it.id == sessionId } != false) return
        state.update { it.copy(removing = it.removing + sessionId) }
        viewModelScope.launch {
            when (val result = repository.unstar(route.rsvpId, sessionId)) {
                is AppResult.Success -> state.update { it.copy(agenda = result.data, removing = it.removing - sessionId, offline = false) }
                is AppResult.Failure -> state.update { it.copy(removing = it.removing - sessionId, message = agendaErrorMessage(result.error)) }
            }
        }
    }

    fun onMessageShown() = state.update { it.copy(message = null) }
}
