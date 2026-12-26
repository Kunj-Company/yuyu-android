package com.twilighty.yuyu.feature.checkin.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.map
import com.twilighty.yuyu.core.data.repository.CheckInListsRepository
import com.twilighty.yuyu.core.network.model.CheckInListDto
import com.twilighty.yuyu.feature.checkin.connectivity.ConnectivityObserver
import com.twilighty.yuyu.feature.checkin.domain.DeskMode
import com.twilighty.yuyu.feature.checkin.domain.FeedbackKind
import com.twilighty.yuyu.feature.checkin.domain.LookupGuest
import com.twilighty.yuyu.feature.checkin.flow.LookupState
import com.twilighty.yuyu.feature.checkin.scanner.ScannerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ListDeskUiState(
    /** The list name from the route, until the list loads. */
    val title: String,
    /** This list from `…/check-in/lists` (counts, day, session); null until loaded. */
    val list: CheckInListDto? = null,
    /** The list isn't open any more (archived on the web, or its session hidden). */
    val listGone: Boolean = false,
    val noAccessMessage: String? = null,
    val online: Boolean = true,
    val mode: DeskMode = DeskMode.Scan,
    val fastMode: Boolean = false,
    val sheet: ListSheetState = ListSheetState.Hidden,
    val lookup: LookupState = LookupState(),
)

/**
 * The desk for one check-in list (a custom list or a session): every scan,
 * typed code or picked guest is checked in to the list straight away. Online
 * only; entry check-in and its offline queue are never touched.
 */
@HiltViewModel
class ListDeskViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CheckInListsRepository,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    private val orgSlug: String = checkNotNull(savedStateHandle["orgSlug"]) { "orgSlug missing" }
    private val eventId: String = checkNotNull(savedStateHandle["eventId"]) { "eventId missing" }
    val listId: String = checkNotNull(savedStateHandle["listId"]) { "listId missing" }
    private val routeName: String = savedStateHandle.get<String>("listName").orEmpty()

    private val local = MutableStateFlow(ListDeskUiState(title = routeName))
    private val online = MutableStateFlow(true)
    private var refreshJob: Job? = null

    private val flow = ListCheckInFlow(
        scope = viewModelScope,
        target = object : ListCheckInTarget {
            override suspend fun checkIn(rawInput: String?, rsvpId: String?, force: Boolean): AppResult<ListCheckInResult> {
                val answer = if (rawInput != null) {
                    repository.checkInToListByCode(orgSlug, eventId, listId, rawInput, force)
                } else {
                    repository.checkInToListByRsvp(orgSlug, eventId, listId, checkNotNull(rsvpId), force)
                }
                return answer.map { it.toResult() }
            }

            override suspend fun undo(listId: String, rsvpId: String) = repository.undo(orgSlug, eventId, listId, rsvpId)

            override val lookup: suspend (String) -> AppResult<List<LookupGuest>> = { query ->
                repository.lookup(orgSlug, eventId, listId, query).map { rows -> rows.map { it.toLookup() } }
            }
        },
        isOffline = { !online.value },
        onCountChange = ::adjustCollected,
        onFailure = ::onFailure,
    )

    val feedback: SharedFlow<FeedbackKind> = flow.feedback

    val uiState: StateFlow<ListDeskUiState> =
        combine(local, flow.sheet, flow.lookup, online) { state, sheet, lookup, isOnline ->
            state.copy(sheet = sheet, lookup = lookup, online = isOnline)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ListDeskUiState(title = routeName))

    init {
        viewModelScope.launch {
            connectivity.isOnline.collect { now ->
                val wasOnline = online.value
                online.value = now
                if (now && !wasOnline) refresh()
            }
        }
        refresh()
    }

    fun setMode(mode: DeskMode) = local.update { it.copy(mode = mode) }

    fun setFastMode(enabled: Boolean) {
        flow.fastMode = enabled
        local.update { it.copy(fastMode = enabled) }
    }

    fun onScanned(raw: String) = flow.onScanned(raw)
    fun submitCode(raw: String) = flow.submitCode(raw)
    fun checkInGuest(rsvpId: String) = flow.checkInGuest(rsvpId)
    fun onLookupQuery(query: String) = flow.onLookupQuery(query)
    fun force() = flow.force()
    fun undo() = flow.undo()
    fun dismissSheet() = flow.dismiss()

    /** Refreshes the collected / eligible header now and then every minute; run while the screen is visible. */
    suspend fun pollList() {
        while (true) {
            if (online.value) refresh()
            delay(REFRESH_INTERVAL_MILLIS)
        }
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            when (val result = repository.lists(orgSlug, eventId)) {
                is AppResult.Success -> {
                    val list = result.data.lists.firstOrNull { it.id == listId }
                    local.update { it.copy(list = list ?: it.list, listGone = list == null, title = list?.name ?: it.title) }
                }
                is AppResult.Failure -> onFailure(result.error)
            }
        }
    }

    private fun adjustCollected(changedListId: String, delta: Int) {
        if (changedListId != listId) return
        local.update { state ->
            state.copy(list = state.list?.let { it.copy(collected = (it.collected + delta).coerceAtLeast(0)) })
        }
    }

    private fun onFailure(error: AppError) {
        if (error is AppError.Forbidden) local.update { it.copy(noAccessMessage = ScannerViewModel.NO_ACCESS) }
    }

    companion object {
        const val REFRESH_INTERVAL_MILLIS = 60_000L
    }
}
