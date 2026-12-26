package com.twilighty.yuyu.feature.checkin.walkin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.OrganiserEventsRepository
import com.twilighty.yuyu.core.data.repository.WalkInRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.feature.checkin.connectivity.ConnectivityObserver
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The "Walk-ins" card on the organiser desk. */
data class WalkInEntryState(
    /** Shown only on a server with walk-ins, for a caller with check-in access, when the event takes walk-ins. */
    val visible: Boolean = false,
    val online: Boolean = true,
    val placesTaken: Int = 0,
    val capacity: Int? = null,
    val full: Boolean = false,
    val canOverride: Boolean = false,
) {
    /** Full events take walk-ins only from people who may add over capacity. */
    val canAdd: Boolean get() = online && (!full || canOverride)
}

/**
 * Decides whether the desk offers Add walk-in (contract 1.7.0): the server
 * must have the route ([FeatureSupport.SUPPORTED]; UNKNOWN is asked again on
 * the next refresh), the caller needs the event's check-in permission, and
 * `GET …/check-in/walk-ins` must say `available`. Refreshed whenever the desk
 * comes back to the foreground or online, so places taken stay current.
 */
@HiltViewModel
class WalkInEntryViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val walkIns: WalkInRepository,
    private val events: OrganiserEventsRepository,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    private val orgSlug: String = checkNotNull(savedStateHandle["orgSlug"]) { "orgSlug missing" }
    private val eventId: String = checkNotNull(savedStateHandle["eventId"]) { "eventId missing" }

    private val state = MutableStateFlow(WalkInEntryState())
    val uiState: StateFlow<WalkInEntryState> = state.asStateFlow()

    /** Null until the event detail answered; only a definite answer is kept. */
    private var hasCheckIn: Boolean? = null
    private var job: Job? = null

    init {
        viewModelScope.launch {
            var first = true
            connectivity.isOnline.collect { online ->
                val wasOnline = state.value.online
                state.update { it.copy(online = online) }
                if (online && (first || !wasOnline)) refresh()
                first = false
            }
        }
    }

    fun refresh() {
        if (job?.isActive == true || !state.value.online) return
        job = viewModelScope.launch {
            val next = load(state.value)
            state.update { next.copy(online = it.online) }
        }
    }

    private suspend fun load(current: WalkInEntryState): WalkInEntryState {
        val hidden = current.copy(visible = false)
        if (walkIns.support() != FeatureSupport.SUPPORTED) return hidden
        if (!checkInAllowed()) return hidden
        return when (val result = walkIns.form(orgSlug, eventId)) {
            is AppResult.Success -> {
                val form = result.data
                if (!form.available) {
                    hidden
                } else {
                    current.copy(
                        visible = true,
                        placesTaken = form.placesTaken ?: 0,
                        capacity = form.capacity,
                        full = form.full,
                        canOverride = form.canOverride,
                    )
                }
            }
            // Offline or a busy server: keep what the desk showed; the next refresh asks again.
            is AppResult.Failure -> if (result.error is AppError.Network || result.error is AppError.RateLimited) current else hidden
        }
    }

    private suspend fun checkInAllowed(): Boolean {
        hasCheckIn?.let { return it }
        return when (val result = events.event(orgSlug, eventId)) {
            is AppResult.Success -> result.data.myPermissions.checkIn.also { hasCheckIn = it }
            is AppResult.Failure -> when (result.error) {
                is AppError.Forbidden, is AppError.NotFound -> false.also { hasCheckIn = false }
                else -> false
            }
        }
    }
}
