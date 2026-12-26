package com.twilighty.yuyu.feature.checkin.lists

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.feature.checkin.domain.FeedbackKind
import com.twilighty.yuyu.feature.checkin.domain.LookupGuest
import com.twilighty.yuyu.feature.checkin.domain.ScanDebouncer
import com.twilighty.yuyu.feature.checkin.flow.CheckInFlow
import com.twilighty.yuyu.feature.checkin.flow.LookupState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where a list desk's check-ins go: one list, or a room (the server picks the session). */
interface ListCheckInTarget {
    /** Exactly one of [rawInput] / [rsvpId]. */
    suspend fun checkIn(rawInput: String?, rsvpId: String?, force: Boolean): AppResult<ListCheckInResult>

    /** [listId] is the result's list (in room mode, the session's list). */
    suspend fun undo(listId: String, rsvpId: String): AppResult<Unit>

    /** Name or email search, or null where the desk has none (room mode). */
    val lookup: (suspend (String) -> AppResult<List<LookupGuest>>)? get() = null
}

/** The list desk's result sheet. */
sealed interface ListSheetState {
    data object Hidden : ListSheetState

    data class Loading(val label: String) : ListSheetState

    /** Checked in to the list just now. */
    data class Done(
        val result: ListCheckInResult,
        val undoing: Boolean = false,
        val undoError: String? = null,
    ) : ListSheetState

    /** Already in the list: nothing changed. */
    data class Already(val result: ListCheckInResult) : ListSheetState

    /** NEEDS_FORCE (the waitlist): "Let in anyway" sends the same request with `force`. */
    data class NeedsForce(
        val message: String,
        val submitting: Boolean = false,
        val error: String? = null,
    ) : ListSheetState

    /** Not eligible, not registered, nothing open in the room, offline… */
    data class Blocked(val title: String, val message: String) : ListSheetState

    data class Undone(val displayName: String, val listName: String) : ListSheetState
}

/**
 * The list and room desk's state machine: scan / type / search → check in at
 * once (lists don't ask to confirm, as on the web list desk) → result → undo.
 *
 * Online only. When the phone is offline (known, or after a failed request)
 * the scan is refused with a clear message and nothing is saved: list scans
 * never go into the entry check-in queue.
 */
@OptIn(FlowPreview::class)
class ListCheckInFlow(
    private val scope: CoroutineScope,
    private val target: ListCheckInTarget,
    private val isOffline: () -> Boolean = { false },
    /** A guest was added to (+1) or removed from (-1) list `listId`. */
    private val onCountChange: (listId: String, delta: Int) -> Unit = { _, _ -> },
    private val onResult: (ListCheckInResult) -> Unit = {},
    private val onFailure: (AppError) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    lookupDebounceMillis: Long = 300,
) {
    private val _sheet = MutableStateFlow<ListSheetState>(ListSheetState.Hidden)
    val sheet: StateFlow<ListSheetState> = _sheet.asStateFlow()

    private val _feedback = MutableSharedFlow<FeedbackKind>(extraBufferCapacity = 8)
    val feedback: SharedFlow<FeedbackKind> = _feedback.asSharedFlow()

    private val _lookup = MutableStateFlow(LookupState())
    val lookup: StateFlow<LookupState> = _lookup.asStateFlow()
    private val lookupQuery = MutableStateFlow("")

    /** Fast mode: clear a success after a moment, ready for the next scan. */
    @Volatile var fastMode: Boolean = false

    private data class Request(val rawInput: String?, val rsvpId: String?)

    private val debouncer = ScanDebouncer()

    /** The request a "Let in anyway" repeats; raw input stays in memory only while its sheet is open. */
    private var pending: Request? = null
    private var job: Job? = null
    private var autoDismiss: Job? = null
    @Volatile private var writing = false

    init {
        if (target.lookup != null) {
            scope.launch {
                lookupQuery.debounce(lookupDebounceMillis).distinctUntilChanged().collectLatest { runLookup(it) }
            }
        }
    }

    /** A QR read by the camera. Ignored while a result is showing and for repeats of the same code. */
    fun onScanned(raw: String) {
        if (_sheet.value != ListSheetState.Hidden) return
        if (raw.isBlank() || !debouncer.accept(raw, clock())) return
        send(Request(raw, null), force = false)
    }

    /** A typed ticket code or link. */
    fun submitCode(raw: String) {
        val code = raw.trim()
        if (code.isEmpty() || writing) return
        send(Request(code, null), force = false)
    }

    /** A guest picked from the search (or the roster). */
    fun checkInGuest(rsvpId: String) {
        if (writing) return
        send(Request(null, rsvpId), force = false)
    }

    fun onLookupQuery(query: String) {
        lookupQuery.value = query
        if (query.trim().length < LookupState.MIN_QUERY) _lookup.value = LookupState(query = query)
    }

    /** "Let in anyway" after NEEDS_FORCE. */
    fun force() {
        val state = _sheet.value as? ListSheetState.NeedsForce ?: return
        val request = pending ?: return
        if (state.submitting || writing) return
        _sheet.value = state.copy(submitting = true, error = null)
        job = scope.launch { write { checkIn(request, force = true) } }
    }

    fun undo() {
        val state = _sheet.value as? ListSheetState.Done ?: return
        if (state.undoing || writing) return
        autoDismiss?.cancel()
        if (isOffline()) {
            _sheet.value = state.copy(undoError = OFFLINE_UNDO)
            return
        }
        _sheet.value = state.copy(undoing = true, undoError = null)
        job = scope.launch {
            write {
                val result = state.result
                when (val undone = target.undo(result.listId, result.rsvpId)) {
                    is AppResult.Success -> {
                        onCountChange(result.listId, -1)
                        markLookup(result.rsvpId, null)
                        _sheet.value = ListSheetState.Undone(result.displayName, result.listName)
                    }
                    is AppResult.Failure -> {
                        onFailure(undone.error)
                        val message = if (undone.error is AppError.Network) OFFLINE_UNDO else undone.error.displayMessage
                        _sheet.value = state.copy(undoing = false, undoError = message)
                    }
                }
            }
        }
    }

    /** Closes the sheet ("Next guest"). A write in flight is never abandoned. */
    fun dismiss() {
        if (writing) return
        autoDismiss?.cancel()
        if (_sheet.value is ListSheetState.Loading) job?.cancel()
        _sheet.value = ListSheetState.Hidden
        pending = null
        debouncer.restart(clock())
    }

    private fun send(request: Request, force: Boolean) {
        job?.cancel()
        autoDismiss?.cancel()
        pending = request
        if (isOffline()) {
            blocked(OFFLINE_TITLE, OFFLINE_MESSAGE)
            return
        }
        _sheet.value = ListSheetState.Loading("Checking in…")
        job = scope.launch { write { checkIn(request, force) } }
    }

    private suspend fun write(block: suspend () -> Unit) {
        writing = true
        try {
            block()
        } finally {
            writing = false
        }
    }

    private suspend fun checkIn(request: Request, force: Boolean) {
        when (val answer = target.checkIn(request.rawInput, request.rsvpId, force)) {
            is AppResult.Success -> {
                val result = answer.data
                // Count first, so a refresh the result triggers ends on the server's numbers.
                if (!result.alreadyCheckedIn) onCountChange(result.listId, +1)
                onResult(result)
                markLookup(result.rsvpId, result.checkedInAt)
                if (result.alreadyCheckedIn) {
                    _sheet.value = ListSheetState.Already(result)
                    _feedback.tryEmit(FeedbackKind.Already)
                } else {
                    _sheet.value = ListSheetState.Done(result)
                    _feedback.tryEmit(FeedbackKind.Valid)
                    if (fastMode) scheduleAutoDismiss()
                }
            }
            is AppResult.Failure -> when (val error = answer.error) {
                is AppError.NeedsForce -> {
                    val current = _sheet.value
                    _sheet.value = if (current is ListSheetState.NeedsForce) {
                        // The override itself came back asking for an override: say so instead of looping.
                        current.copy(submitting = false, error = error.message)
                    } else {
                        ListSheetState.NeedsForce(error.message)
                    }
                }
                else -> {
                    onFailure(error)
                    blocked(titleFor(error), messageFor(error))
                }
            }
        }
    }

    private fun scheduleAutoDismiss() {
        autoDismiss?.cancel()
        autoDismiss = scope.launch {
            delay(CheckInFlow.FAST_MODE_RESULT_MILLIS)
            if (_sheet.value is ListSheetState.Done && !writing) dismiss()
        }
    }

    private fun blocked(title: String, message: String) {
        _sheet.value = ListSheetState.Blocked(title, message)
        _feedback.tryEmit(FeedbackKind.Invalid)
    }

    private fun markLookup(rsvpId: String, inListAt: String?) {
        _lookup.update { state ->
            if (state.results.none { it.rsvpId == rsvpId }) state
            else state.copy(results = state.results.map { if (it.rsvpId == rsvpId) it.copy(checkedInAt = inListAt) else it })
        }
    }

    private suspend fun runLookup(query: String) {
        val search = target.lookup ?: return
        val q = query.trim()
        if (q.length < LookupState.MIN_QUERY) return
        if (isOffline()) {
            _lookup.value = LookupState(query, error = OFFLINE_SEARCH)
            return
        }
        _lookup.update { it.copy(query = query, loading = true, error = null) }
        _lookup.value = when (val result = search(q)) {
            is AppResult.Success -> LookupState(query, results = result.data)
            is AppResult.Failure -> {
                onFailure(result.error)
                LookupState(query, error = if (result.error is AppError.Network) OFFLINE_SEARCH else result.error.displayMessage)
            }
        }
    }

    companion object {
        const val OFFLINE_TITLE = "Needs a connection"
        const val OFFLINE_MESSAGE =
            "Check-in lists and rooms work only online, so nothing was saved. Scan again when you're back online. " +
                "Entry check-in keeps working offline."
        const val OFFLINE_UNDO = "You're offline. Undo when you're back online."
        const val OFFLINE_SEARCH = "Searching a list needs a connection."

        internal fun titleFor(error: AppError): String = when (error) {
            is AppError.Conflict -> when (error.code) {
                ApiErrorCode.NO_SESSION -> "Nothing open in this room"
                else -> "Can't check in"
            }
            is AppError.NotFound -> "Ticket not found"
            is AppError.Network -> OFFLINE_TITLE
            is AppError.RateLimited -> "Slow down a moment"
            is AppError.Forbidden, is AppError.Unauthenticated -> "No access"
            else -> "Couldn't check this ticket"
        }

        internal fun messageFor(error: AppError): String = when (error) {
            is AppError.Network -> OFFLINE_MESSAGE
            else -> error.displayMessage
        }
    }
}
