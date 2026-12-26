package com.twilighty.yuyu.feature.checkin.walkin

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInRepository
import com.twilighty.yuyu.core.data.repository.WalkInRepository
import com.twilighty.yuyu.core.forms.AnswerState
import com.twilighty.yuyu.core.forms.FormLogic
import com.twilighty.yuyu.core.forms.FormRules
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.RegistrationFieldDto
import com.twilighty.yuyu.core.network.model.WalkInAddedDto
import com.twilighty.yuyu.core.network.model.WalkInFormDto
import com.twilighty.yuyu.feature.checkin.connectivity.ConnectivityObserver
import com.twilighty.yuyu.feature.checkin.domain.FeedbackKind
import com.twilighty.yuyu.feature.checkin.domain.GuestPreview
import com.twilighty.yuyu.feature.checkin.domain.LookupGuest
import com.twilighty.yuyu.feature.checkin.domain.toLookup
import com.twilighty.yuyu.feature.checkin.domain.toPreview
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A walk-in this screen added: registered, confirmed and checked in. */
data class AddedWalkIn(
    val guest: GuestPreview,
    val checkedInAt: String?,
    /** The email typed, if any. */
    val email: String?,
    /** The ticket was emailed to [email]. */
    val emailed: Boolean,
    val undoing: Boolean = false,
    val undoError: String? = null,
)

enum class WalkInPhase { Loading, LoadError, Unavailable, Form, Added, Removed }

data class WalkInUiState(
    val loading: Boolean = true,
    val loadError: String? = null,
    val loadErrorOffline: Boolean = false,
    /** The event doesn't take walk-ins (any more), or this person can't add them. */
    val unavailable: Boolean = false,
    val online: Boolean = true,
    val questions: List<RegistrationFieldDto> = emptyList(),
    val placesTaken: Int = 0,
    val capacity: Int? = null,
    val full: Boolean = false,
    val canOverride: Boolean = false,
    val name: String = "",
    val email: String = "",
    val nameError: String? = null,
    val emailError: String? = null,
    val answers: AnswerState = AnswerState(),
    val errors: Map<String, String> = emptyMap(),
    val formError: String? = null,
    /** The email is already registered: offer to open that registration instead. */
    val alreadyRegistered: Boolean = false,
    /** The registration found for that email, when the lookup found exactly one. */
    val existingGuest: LookupGuest? = null,
    val submitting: Boolean = false,
    /** Asking before adding someone over capacity (recorded in the audit log). */
    val confirmOverride: Boolean = false,
    val added: AddedWalkIn? = null,
    /** Name of the walk-in whose check-in was undone, which removed their registration. */
    val removedName: String? = null,
) {
    val phase: WalkInPhase get() = when {
        loading -> WalkInPhase.Loading
        loadError != null -> WalkInPhase.LoadError
        unavailable -> WalkInPhase.Unavailable
        removedName != null -> WalkInPhase.Removed
        added != null -> WalkInPhase.Added
        else -> WalkInPhase.Form
    }

    val placesLabel: String get() = WalkInRules.placesLabel(placesTaken, capacity)
    val problemCount: Int get() = errors.size + listOfNotNull(nameError, emailError).size

    /** Full: only people who may add over capacity can go on (after a confirmation). */
    val canSubmit: Boolean get() = online && !submitting && (!full || canOverride)
    val submitLabel: String get() = if (full) "Add over capacity" else "Add and check in"
}

/**
 * Add walk-in (contract 1.7.0, docs/FEATURES.md "On-the-spot registration"):
 * a name, an optional email and the questions marked Ask at the door. The
 * person is registered, confirmed and checked in in one server transaction,
 * and sent their ticket when an email is given. Online only: nothing is queued.
 */
@HiltViewModel
class WalkInViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val walkIns: WalkInRepository,
    private val checkIns: CheckInRepository,
    connectivity: ConnectivityObserver,
) : ViewModel() {
    private val orgSlug: String = checkNotNull(savedStateHandle["orgSlug"]) { "orgSlug missing" }
    private val eventId: String = checkNotNull(savedStateHandle["eventId"]) { "eventId missing" }
    private val rules = FormRules.Registration

    private val state = MutableStateFlow(WalkInUiState())
    val uiState: StateFlow<WalkInUiState> = state.asStateFlow()

    private val _feedback = MutableSharedFlow<FeedbackKind>(extraBufferCapacity = 4)

    /** Haptic and sound for an added walk-in, as for a check-in. */
    val feedback: SharedFlow<FeedbackKind> = _feedback.asSharedFlow()

    init {
        viewModelScope.launch {
            connectivity.isOnline.collect { online ->
                state.update { s ->
                    // Coming back online clears the "needs a connection" note.
                    val formError = if (online && s.formError == WalkInRules.NEEDS_CONNECTION) null else s.formError
                    s.copy(online = online, formError = formError)
                }
            }
        }
        load()
    }

    fun load() {
        state.update { it.copy(loading = true, loadError = null, unavailable = false) }
        viewModelScope.launch {
            when (val result = walkIns.form(orgSlug, eventId)) {
                is AppResult.Success -> state.update { it.withForm(result.data).copy(loading = false) }
                is AppResult.Failure -> state.update {
                    it.copy(loading = false, loadError = result.error.message, loadErrorOffline = result.error is AppError.Network)
                }
            }
        }
    }

    fun onNameChange(value: String) = state.update { it.copy(name = value.take(WalkInRules.NAME_MAX), nameError = null, formError = null) }

    fun onEmailChange(value: String) = state.update {
        it.copy(email = value.trim().take(WalkInRules.EMAIL_MAX), emailError = null, formError = null, alreadyRegistered = false, existingGuest = null)
    }

    /** Re-applies "show only if" and clears the errors of the questions that changed. */
    fun onAnswersChange(answers: AnswerState) = state.update { s ->
        val visible = FormLogic.visibleKeys(s.questions, answers, rules)
        val changed = s.questions.map { it.key }.filter { key -> answerOf(s.answers, key) != answerOf(answers, key) }.toSet()
        s.copy(answers = answers, errors = s.errors.filterKeys { it in visible && it !in changed }, formError = null)
    }

    private fun answerOf(state: AnswerState, key: String): Any? =
        listOf(state.text[key], state.multi[key], state.bools[key], state.others[key])

    /** "Add and check in", or "Add over capacity" (asks first) when the event is full. */
    fun submit() {
        val s = state.value
        if (s.submitting || s.phase != WalkInPhase.Form) return
        val nameError = WalkInRules.nameError(s.name)
        val emailError = WalkInRules.emailError(s.email)
        val errors = FormLogic.validate(s.questions, s.answers, rules)
        if (nameError != null || emailError != null || errors.isNotEmpty()) {
            state.update { it.copy(nameError = nameError, emailError = emailError, errors = errors, formError = null) }
            return
        }
        if (!s.online) {
            state.update { it.copy(formError = WalkInRules.NEEDS_CONNECTION) }
            return
        }
        if (s.full) {
            if (s.canOverride) {
                state.update { it.copy(confirmOverride = true) }
            } else {
                state.update { it.copy(formError = "${WalkInRules.placesLabel(s.placesTaken, s.capacity)}. ${WalkInRules.ASK_A_MANAGER}") }
            }
            return
        }
        send(overrideCapacity = false)
    }

    fun confirmOverride() {
        if (!state.value.confirmOverride) return
        state.update { it.copy(confirmOverride = false) }
        send(overrideCapacity = true)
    }

    fun dismissOverride() = state.update { it.copy(confirmOverride = false) }

    private fun send(overrideCapacity: Boolean) {
        val s = state.value
        if (!s.online) {
            state.update { it.copy(formError = WalkInRules.NEEDS_CONNECTION) }
            return
        }
        state.update {
            it.copy(submitting = true, nameError = null, emailError = null, errors = emptyMap(), formError = null, alreadyRegistered = false, existingGuest = null)
        }
        val email = s.email.trim().ifEmpty { null }
        val request = AddWalkInRequest(
            name = s.name.trim(),
            email = email,
            answers = FormLogic.buildPayload(s.questions, s.answers, rules).ifEmpty { null },
            overrideCapacity = overrideCapacity,
        )
        viewModelScope.launch {
            when (val result = walkIns.add(orgSlug, eventId, request)) {
                is AppResult.Success -> onAdded(result.data, email)
                is AppResult.Failure -> onFailed(result.error, email)
            }
        }
    }

    private fun onAdded(data: WalkInAddedDto, email: String?) {
        val guest = data.result.toPreview()
        state.update {
            it.copy(
                submitting = false,
                placesTaken = data.placesTaken,
                capacity = data.capacity,
                full = WalkInRules.isFull(data.placesTaken, data.capacity),
                added = AddedWalkIn(guest, data.result.checkedInAt, email, data.emailed),
            )
        }
        _feedback.tryEmit(FeedbackKind.Valid)
    }

    private suspend fun onFailed(error: AppError, email: String?) {
        val problem = walkInProblem(error, state.value.questions)
        state.update {
            it.copy(
                submitting = false,
                nameError = problem.nameError,
                emailError = problem.emailError,
                errors = problem.fieldErrors,
                formError = problem.formError,
                full = it.full || problem.full,
                alreadyRegistered = problem.alreadyRegistered,
            )
        }
        if (problem.full || problem.alreadyRegistered) _feedback.tryEmit(FeedbackKind.Invalid)
        if (problem.alreadyRegistered && email != null) findExisting(email)
    }

    /** Looks the registered email up, so the desk can open that registration instead. */
    private suspend fun findExisting(email: String) {
        val rows = (checkIns.lookup(orgSlug, eventId, email) as? AppResult.Success)?.data ?: return
        val match = rows.filter { it.email.equals(email, ignoreCase = true) }.singleOrNull() ?: return
        state.update { if (it.alreadyRegistered && it.email.equals(email, ignoreCase = true)) it.copy(existingGuest = match.toLookup()) else it }
    }

    /** Undo: the check-in is undone and, for a walk-in, the registration removed, freeing the place. */
    fun undo() {
        val added = state.value.added ?: return
        if (added.undoing) return
        state.update { it.copy(added = added.copy(undoing = true, undoError = null)) }
        viewModelScope.launch {
            when (val result = checkIns.undo(orgSlug, eventId, added.guest.rsvpId)) {
                is AppResult.Success -> {
                    state.update { it.copy(added = null, removedName = added.guest.displayName) }
                    refreshPlaces()
                }
                is AppResult.Failure -> state.update {
                    it.copy(added = added.copy(undoing = false, undoError = result.error.message))
                }
            }
        }
    }

    /** A fresh form for the next walk-in. */
    fun addAnother() {
        state.update {
            it.copy(
                name = "",
                email = "",
                nameError = null,
                emailError = null,
                answers = AnswerState(),
                errors = emptyMap(),
                formError = null,
                alreadyRegistered = false,
                existingGuest = null,
                added = null,
                removedName = null,
            )
        }
        refreshPlaces()
    }

    private fun refreshPlaces() {
        viewModelScope.launch {
            val form = (walkIns.form(orgSlug, eventId) as? AppResult.Success)?.data ?: return@launch
            state.update { it.withForm(form) }
        }
    }

    private fun WalkInUiState.withForm(form: WalkInFormDto): WalkInUiState =
        if (!form.available) {
            copy(unavailable = true)
        } else {
            copy(
                unavailable = false,
                questions = form.questions,
                placesTaken = form.placesTaken ?: 0,
                capacity = form.capacity,
                full = form.full,
                canOverride = form.canOverride,
                answers = FormLogic.pruneHidden(form.questions, answers, rules),
            )
        }
}
