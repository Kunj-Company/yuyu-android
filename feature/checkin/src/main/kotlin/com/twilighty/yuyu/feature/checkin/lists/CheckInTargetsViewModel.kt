package com.twilighty.yuyu.feature.checkin.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInListsRepository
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

data class CheckInTargetsUiState(
    /** Lists and rooms this person can use here; empty until loaded, and when the server has none. */
    val targets: CheckInTargets = CheckInTargets(),
    val loading: Boolean = false,
    val online: Boolean = true,
    /** Why the choices couldn't be refreshed (the last ones loaded are kept). */
    val error: String? = null,
) {
    /** Show the chooser only when the server has lists and the event has some (or a room). */
    val available: Boolean get() = !targets.isEmpty
}

/**
 * Loads what the organiser desk can check people in to besides entry: the
 * event's check-in lists and rooms (contract 1.9.0). Hidden unless the server
 * has lists ([com.twilighty.yuyu.core.network.capability.MobileFeature.CHECK_IN_LISTS],
 * rooms also need CHECK_IN_ROOMS), the person has check-in access (the server
 * answers FORBIDDEN otherwise) and the event has a list or a room. It never
 * touches entry check-in or its offline roster.
 */
@HiltViewModel
class CheckInTargetsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CheckInListsRepository,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    private val orgSlug: String = checkNotNull(savedStateHandle["orgSlug"]) { "orgSlug missing" }
    private val eventId: String = checkNotNull(savedStateHandle["eventId"]) { "eventId missing" }

    private val _state = MutableStateFlow(CheckInTargetsUiState())
    val uiState: StateFlow<CheckInTargetsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            connectivity.isOnline.collect { now ->
                val wasOnline = _state.value.online
                _state.update { it.copy(online = now) }
                // An unknown answer (offline at the door) is never cached: ask again once back online.
                if (now && !wasOnline) refresh()
            }
        }
        refresh()
    }

    /** Loads (or reloads, e.g. when the chooser opens) the lists and rooms. */
    fun refresh() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            if (repository.listsSupport() != FeatureSupport.SUPPORTED) {
                _state.update { it.copy(loading = false) }
                return@launch
            }
            val withRooms = repository.roomsSupport() == FeatureSupport.SUPPORTED
            when (val result = repository.lists(orgSlug, eventId)) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        loading = false,
                        targets = CheckInTargets.of(result.data.lists, if (withRooms) result.data.rooms else emptyList()),
                    )
                }
                is AppResult.Failure -> _state.update {
                    when (result.error) {
                        // No check-in access, or the event is gone: nothing to choose.
                        is AppError.Forbidden, is AppError.NotFound -> it.copy(loading = false, targets = CheckInTargets())
                        else -> it.copy(loading = false, error = result.error.message)
                    }
                }
            }
        }
    }
}
