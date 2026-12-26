package com.twilighty.yuyu.feature.checkin.lists

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.map
import com.twilighty.yuyu.core.data.repository.CheckInListsRepository
import com.twilighty.yuyu.core.network.model.CheckInListDto
import com.twilighty.yuyu.core.network.model.CheckInRoomDto
import com.twilighty.yuyu.feature.checkin.connectivity.ConnectivityObserver
import com.twilighty.yuyu.feature.checkin.domain.DeskMode
import com.twilighty.yuyu.feature.checkin.domain.FeedbackKind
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

data class RoomDeskUiState(
    val title: String,
    /** The room with what's on now and next, as of [generatedAt]; null until loaded. */
    val room: CheckInRoomDto? = null,
    /** The list of the session on now (for its attended count), when there is one. */
    val currentList: CheckInListDto? = null,
    /** Server time the room was read at. */
    val generatedAt: String? = null,
    /** The room has no tracked sessions any more. */
    val roomGone: Boolean = false,
    val loadError: String? = null,
    val noAccessMessage: String? = null,
    val online: Boolean = true,
    val mode: DeskMode = DeskMode.Scan,
    val fastMode: Boolean = false,
    val sheet: ListSheetState = ListSheetState.Hidden,
)

/**
 * Room mode: the phone is set to a room and every scan goes to
 * `…/check-in/rooms/:trackId`, where the server picks the session open there
 * now from its own clock and the live programme. The phone's clock is never
 * used to decide; what's on now and next is shown from the server's answer
 * and refreshed about once a minute (delays move the times).
 */
@HiltViewModel
class RoomDeskViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CheckInListsRepository,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    private val orgSlug: String = checkNotNull(savedStateHandle["orgSlug"]) { "orgSlug missing" }
    private val eventId: String = checkNotNull(savedStateHandle["eventId"]) { "eventId missing" }
    val trackId: String = checkNotNull(savedStateHandle["trackId"]) { "trackId missing" }
    private val routeName: String = savedStateHandle.get<String>("roomName").orEmpty()

    private val local = MutableStateFlow(RoomDeskUiState(title = routeName))
    private val online = MutableStateFlow(true)
    private var refreshJob: Job? = null

    private val flow = ListCheckInFlow(
        scope = viewModelScope,
        target = object : ListCheckInTarget {
            override suspend fun checkIn(rawInput: String?, rsvpId: String?, force: Boolean): AppResult<ListCheckInResult> {
                val answer = if (rawInput != null) {
                    repository.checkInToRoomByCode(orgSlug, eventId, trackId, rawInput, force)
                } else {
                    repository.checkInToRoomByRsvp(orgSlug, eventId, trackId, checkNotNull(rsvpId), force)
                }
                return answer.map { it.toResult() }
            }

            // Undo goes to the session's list the result named, not to the room.
            override suspend fun undo(listId: String, rsvpId: String) = repository.undo(orgSlug, eventId, listId, rsvpId)
        },
        isOffline = { !online.value },
        onCountChange = ::adjustAttended,
        onResult = ::onResult,
        onFailure = ::onFailure,
    )

    val feedback: SharedFlow<FeedbackKind> = flow.feedback

    val uiState: StateFlow<RoomDeskUiState> =
        combine(local, flow.sheet, online) { state, sheet, isOnline -> state.copy(sheet = sheet, online = isOnline) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, RoomDeskUiState(title = routeName))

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
    fun force() = flow.force()
    fun undo() = flow.undo()
    fun dismissSheet() = flow.dismiss()

    /** Refreshes now and next about once a minute; run while the screen is visible. */
    suspend fun pollRoom() {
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
                    val room = result.data.rooms.firstOrNull { it.id == trackId }
                    val currentList = room?.current?.let { now -> result.data.lists.firstOrNull { it.id == now.listId } }
                    local.update {
                        it.copy(
                            room = room,
                            currentList = currentList,
                            generatedAt = result.data.generatedAt,
                            roomGone = room == null,
                            loadError = null,
                            title = room?.name ?: it.title,
                        )
                    }
                }
                is AppResult.Failure -> {
                    onFailure(result.error)
                    if (result.error !is AppError.Forbidden) local.update { it.copy(loadError = result.error.message) }
                }
            }
        }
    }

    /** The server chose a session the screen doesn't show as "now": the times moved, so read them again. */
    private fun onResult(result: ListCheckInResult) {
        if (result.listId != local.value.room?.current?.listId) refresh()
    }

    private fun adjustAttended(listId: String, delta: Int) {
        local.update { state ->
            val list = state.currentList?.takeIf { it.id == listId } ?: return@update state
            state.copy(currentList = list.copy(collected = (list.collected + delta).coerceAtLeast(0)))
        }
    }

    private fun onFailure(error: AppError) {
        if (error is AppError.Forbidden) local.update { it.copy(noAccessMessage = ScannerViewModel.NO_ACCESS) }
    }

    companion object {
        const val REFRESH_INTERVAL_MILLIS = 60_000L
    }
}
