package com.twilighty.yuyu.feature.judging.events

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.data.repository.MeRepository
import com.twilighty.yuyu.core.network.model.JudgingEventDto
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class JudgingEventsUiState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val events: List<JudgingEventDto> = emptyList(),
    val error: String? = null,
    val message: String? = null,
)

/**
 * Events the person judges through a Judge invitation (`GET /me` `judging`).
 * That's how judges who only judge find their events: the organiser event
 * list leaves those events out. Owners and admins judge from the event's page.
 */
@HiltViewModel
class JudgingEventsViewModel @Inject constructor(
    private val meRepository: MeRepository,
) : ViewModel() {
    private val state = MutableStateFlow(JudgingEventsUiState())
    val uiState: StateFlow<JudgingEventsUiState> = state.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        meRepository.me.value?.let { me -> state.update { it.copy(loading = false, events = sorted(me.judging)) } }
        load(refreshing = false)
    }

    fun refresh() = load(refreshing = true)

    fun retry() {
        state.update { it.copy(loading = true, error = null) }
        load(refreshing = false)
    }

    fun messageShown() = state.update { it.copy(message = null) }

    private fun load(refreshing: Boolean) {
        if (refreshing) state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val result = meRepository.refreshMe()
            state.update {
                when (result) {
                    is AppResult.Success -> it.copy(loading = false, refreshing = false, events = sorted(result.data.judging), error = null)
                    is AppResult.Failure -> if (it.events.isNotEmpty()) {
                        it.copy(loading = false, refreshing = false, message = result.error.displayMessage)
                    } else {
                        it.copy(loading = false, refreshing = false, error = result.error.displayMessage)
                    }
                }
            }
        }
    }

    internal companion object {
        /** Open judging first, then the soonest; events without an id (a malformed row) are dropped. */
        fun sorted(events: List<JudgingEventDto>, now: Instant = Instant.now()): List<JudgingEventDto> = events
            .filter { it.eventId.isNotBlank() && it.organisation != null }
            .distinctBy { it.eventId }
            .sortedWith(
                compareBy<JudgingEventDto> { if (it.judgingStatus == "OPEN") 0 else if (it.judgingStatus == "NOT_STARTED") 1 else 2 }
                    .thenBy { EventTimeFormatter.parseInstant(it.startDateTime)?.let { start -> kotlin.math.abs(start.epochSecond - now.epochSecond) } ?: Long.MAX_VALUE },
            )
    }
}
