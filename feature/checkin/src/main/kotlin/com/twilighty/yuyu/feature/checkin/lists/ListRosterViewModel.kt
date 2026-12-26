package com.twilighty.yuyu.feature.checkin.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.data.repository.CheckInListsRepository
import com.twilighty.yuyu.core.network.model.ListGuestFilter
import com.twilighty.yuyu.core.network.model.ListRosterCountsDto
import com.twilighty.yuyu.core.network.model.ListRosterGuestDto
import com.twilighty.yuyu.feature.checkin.connectivity.ConnectivityObserver
import com.twilighty.yuyu.feature.checkin.scanner.ScannerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The roster's filter tabs, with their `filter` query values. */
enum class RosterFilter(val label: String, val query: String) {
    All("All", ListGuestFilter.ALL),
    Collected("Collected", ListGuestFilter.COLLECTED),
    NotCollected("Not collected", ListGuestFilter.NOT_COLLECTED),
}

/** "Let in anyway?" for a waitlisted guest checked in from the roster. */
data class RosterForce(val rsvpId: String, val displayName: String, val message: String)

data class ListRosterUiState(
    val title: String,
    val filter: RosterFilter = RosterFilter.All,
    val query: String = "",
    val guests: List<ListRosterGuestDto> = emptyList(),
    /** Under the current search; from the first page. */
    val counts: ListRosterCountsDto? = null,
    val nextCursor: String? = null,
    /** First page loading (a filter or search change). */
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
    /** Guests with a check-in or undo in flight. */
    val busy: Set<String> = emptySet(),
    val confirmForce: RosterForce? = null,
    val online: Boolean = true,
    val noAccessMessage: String? = null,
    /** A one-off note for the snackbar. */
    val message: String? = null,
) {
    val canLoadMore: Boolean get() = nextCursor != null && !loading && !loadingMore
}

/**
 * Who is in a check-in list: confirmed guests plus anyone already in it, in
 * registration order, 100 a page, filtered (all / collected / not collected)
 * and searched on the server. Guests can be checked in or out from here.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class ListRosterViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CheckInListsRepository,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    private val orgSlug: String = checkNotNull(savedStateHandle["orgSlug"]) { "orgSlug missing" }
    private val eventId: String = checkNotNull(savedStateHandle["eventId"]) { "eventId missing" }
    private val listId: String = checkNotNull(savedStateHandle["listId"]) { "listId missing" }

    private val _state = MutableStateFlow(ListRosterUiState(title = savedStateHandle.get<String>("listName").orEmpty()))
    val uiState: StateFlow<ListRosterUiState> = _state.asStateFlow()

    private val searchQuery = MutableStateFlow("")
    private var pageJob: Job? = null

    init {
        viewModelScope.launch {
            connectivity.isOnline.collect { now ->
                val wasOnline = _state.value.online
                _state.update { it.copy(online = now) }
                if (now && !wasOnline && (_state.value.error != null || _state.value.guests.isEmpty())) reload()
            }
        }
        viewModelScope.launch {
            searchQuery.drop(1).debounce(SEARCH_DEBOUNCE_MILLIS).distinctUntilChanged().collectLatest { reload() }
        }
        reload()
    }

    fun setFilter(filter: RosterFilter) {
        if (filter == _state.value.filter) return
        _state.update { it.copy(filter = filter) }
        reload()
    }

    fun onQuery(query: String) {
        _state.update { it.copy(query = query) }
        searchQuery.value = query.trim()
    }

    fun retry() = reload()

    fun loadMore() {
        val state = _state.value
        val cursor = state.nextCursor ?: return
        if (!state.canLoadMore) return
        _state.update { it.copy(loadingMore = true) }
        pageJob = viewModelScope.launch {
            when (val result = repository.guests(orgSlug, eventId, listId, state.filter.query, state.query, cursor)) {
                is AppResult.Success -> _state.update {
                    val known = it.guests.map { guest -> guest.rsvpId }.toSet()
                    it.copy(
                        loadingMore = false,
                        guests = it.guests + result.data.guests.filterNot { guest -> guest.rsvpId in known },
                        nextCursor = result.data.nextCursor,
                    )
                }
                is AppResult.Failure -> {
                    onFailure(result.error)
                    _state.update { it.copy(loadingMore = false, message = errorText(result.error)) }
                }
            }
        }
    }

    fun checkIn(rsvpId: String) = write(rsvpId) { checkInRequest(rsvpId, force = false) }

    fun confirmForce() {
        val force = _state.value.confirmForce ?: return
        _state.update { it.copy(confirmForce = null) }
        write(force.rsvpId) { checkInRequest(force.rsvpId, force = true) }
    }

    fun dismissForce() = _state.update { it.copy(confirmForce = null) }

    fun undo(rsvpId: String) = write(rsvpId) {
        when (val result = repository.undo(orgSlug, eventId, listId, rsvpId)) {
            is AppResult.Success -> {
                val wasIn = _state.value.guests.firstOrNull { it.rsvpId == rsvpId }?.listCheckedInAt != null
                _state.update { state ->
                    state.copy(
                        guests = state.guests.map { if (it.rsvpId == rsvpId) it.copy(listCheckedInAt = null) else it },
                        counts = if (wasIn) state.counts?.shift(-1) else state.counts,
                    )
                }
            }
            is AppResult.Failure -> fail(result.error)
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private suspend fun checkInRequest(rsvpId: String, force: Boolean) {
        when (val result = repository.checkInToListByRsvp(orgSlug, eventId, listId, rsvpId, force)) {
            is AppResult.Success -> {
                val data = result.data
                _state.update { state ->
                    state.copy(
                        guests = state.guests.map {
                            if (it.rsvpId == rsvpId) it.copy(listCheckedInAt = data.checkedInAt, entryCheckedInAt = data.entryCheckedInAt, status = data.status) else it
                        },
                        counts = if (data.alreadyCheckedIn) state.counts else state.counts?.shift(+1),
                        message = data.message,
                    )
                }
            }
            is AppResult.Failure -> when (val error = result.error) {
                is AppError.NeedsForce -> {
                    val name = _state.value.guests.firstOrNull { it.rsvpId == rsvpId }?.displayName.orEmpty()
                    _state.update { it.copy(confirmForce = RosterForce(rsvpId, name, error.message)) }
                }
                else -> fail(error)
            }
        }
    }

    private fun write(rsvpId: String, block: suspend () -> Unit) {
        val state = _state.value
        if (rsvpId in state.busy) return
        if (!state.online) {
            _state.update { it.copy(message = OFFLINE) }
            return
        }
        _state.update { it.copy(busy = it.busy + rsvpId) }
        viewModelScope.launch {
            try {
                block()
            } finally {
                _state.update { it.copy(busy = it.busy - rsvpId) }
            }
        }
    }

    private fun reload() {
        pageJob?.cancel()
        val state = _state.value
        _state.update { it.copy(loading = true, error = null) }
        pageJob = viewModelScope.launch {
            when (val result = repository.guests(orgSlug, eventId, listId, state.filter.query, state.query, null)) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        loading = false,
                        guests = result.data.guests,
                        counts = result.data.counts ?: it.counts,
                        nextCursor = result.data.nextCursor,
                    )
                }
                is AppResult.Failure -> {
                    onFailure(result.error)
                    _state.update { it.copy(loading = false, error = errorText(result.error)) }
                }
            }
        }
    }

    private fun fail(error: AppError) {
        onFailure(error)
        _state.update { it.copy(message = errorText(error)) }
    }

    private fun onFailure(error: AppError) {
        if (error is AppError.Forbidden) _state.update { it.copy(noAccessMessage = ScannerViewModel.NO_ACCESS) }
    }

    private fun errorText(error: AppError) = if (error is AppError.Network) OFFLINE else error.displayMessage

    private fun ListRosterCountsDto.shift(delta: Int) = copy(
        collected = (collected + delta).coerceAtLeast(0),
        notCollected = (notCollected - delta).coerceAtLeast(0),
    )

    companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val OFFLINE = "Check-in lists need a connection. Try again when you're back online."
    }
}
