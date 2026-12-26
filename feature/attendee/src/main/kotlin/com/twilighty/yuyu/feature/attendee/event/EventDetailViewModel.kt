package com.twilighty.yuyu.feature.attendee.event

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.AgendaRepository
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.repository.FollowOutcome
import com.twilighty.yuyu.core.data.repository.FollowingRepository
import com.twilighty.yuyu.core.data.repository.PublicEventsRepository
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.network.model.EventGroupEntry
import com.twilighty.yuyu.core.network.model.EventGroupLinkDto
import com.twilighty.yuyu.core.network.model.PublicEventResponseDto
import com.twilighty.yuyu.core.network.model.RsvpStatus
import com.twilighty.yuyu.feature.attendee.agenda.AgendaStars
import com.twilighty.yuyu.feature.attendee.agenda.agendaErrorMessage
import com.twilighty.yuyu.feature.attendee.agenda.hasAgenda
import com.twilighty.yuyu.feature.attendee.common.isSafeHttpUrl
import com.twilighty.yuyu.feature.attendee.following.failureMessage
import com.twilighty.yuyu.feature.attendee.following.followMessage
import com.twilighty.yuyu.feature.attendee.navigation.EventDetailRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the sticky register bar offers (DESIGN §4.10 states). */
sealed interface RegisterCta {
    /** Open for sign-ups: [label] is "Register — it's free", "Join the waitlist" or "Request to join". */
    data class Open(val label: String, val waitlist: Boolean, val approval: Boolean) : RegisterCta

    /** Registration closed (disabled), with the server's reason. */
    data class Closed(val reason: String?) : RegisterCta

    /** Already registered and confirmed: links to the ticket. */
    data class Registered(val ticketToken: String?) : RegisterCta

    /** Registered but waiting: waitlist or approval. */
    data class Waiting(val status: String) : RegisterCta

    /**
     * Contract 1.3.0: the event is in an event group and registers only on the
     * group's web page ([url], opened in a browser). [walkIn] means no online
     * registration: people show a pass at the door (the page explains how to get one).
     */
    data class Group(val title: String, val url: String, val walkIn: Boolean) : RegisterCta
}

/** The group link as a register CTA; null when its URL isn't a web address. */
fun groupCta(link: EventGroupLinkDto): RegisterCta.Group? =
    if (isSafeHttpUrl(link.url) && link.title.isNotBlank()) {
        RegisterCta.Group(link.title.trim(), link.url.trim(), walkIn = link.entry == EventGroupEntry.WALK_IN)
    } else {
        null
    }

fun registerCta(data: PublicEventResponseDto): RegisterCta {
    val event = data.event
    val mine = data.registration.myRsvp
    if (mine != null && mine.status != RsvpStatus.CANCELLED) {
        return when (mine.status) {
            RsvpStatus.CONFIRMED -> RegisterCta.Registered(mine.ticketToken)
            RsvpStatus.WAITLISTED, RsvpStatus.PENDING_APPROVAL -> RegisterCta.Waiting(mine.status)
            else -> RegisterCta.Closed(if (mine.status == RsvpStatus.REJECTED) "Your request to join wasn't approved." else null)
        }
    }
    // Grouped events report registrationOpen false; send people to the group page instead.
    event.eventGroup?.let(::groupCta)?.let { return it }
    if (!event.registrationOpen) return RegisterCta.Closed(event.registrationClosedReason)
    val approval = data.registration.requiresApproval
    return when {
        approval -> RegisterCta.Open("Request to join", waitlist = false, approval = true)
        event.registrationFull -> RegisterCta.Open("Join the waitlist", waitlist = true, approval = false)
        else -> RegisterCta.Open("Register — it's free", waitlist = false, approval = false)
    }
}

@Immutable
data class EventDetailUiState(
    val loading: Boolean = true,
    val data: PublicEventResponseDto? = null,
    val error: String? = null,
    val offline: Boolean = false,
    val notFound: Boolean = false,
    val shareUrl: String? = null,
    /**
     * Stars on the programme (contract 1.8.0): only for a registration on a
     * server with personal agendas, while the event offers them. Null shows none.
     */
    val agenda: AgendaStars? = null,
    /** The Follow button beside the organiser (servers with following, signed in); null hides it. */
    val follow: FollowState? = null,
    val message: String? = null,
) {
    val cta: RegisterCta? get() = data?.let(::registerCta)

    /** Stars show only while the event's agenda is open. */
    val showStars: Boolean get() = agenda?.open == true
}

/** The organiser's Follow / Following button. */
@Immutable
data class FollowState(val following: Boolean, val busy: Boolean = false)

@HiltViewModel
class EventDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: PublicEventsRepository,
    private val authRepository: AuthRepository,
    private val agendaRepository: AgendaRepository,
    private val followingRepository: FollowingRepository,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<EventDetailRoute>()
    private val state = MutableStateFlow(EventDetailUiState(shareUrl = authRepository.webUrl("${route.orgSlug}/${route.eventSlug}")))
    val uiState: StateFlow<EventDetailUiState> = state.asStateFlow()

    init {
        load()
    }

    /** Reloads (also after returning from registration, so `myRsvp` is fresh). */
    fun load() {
        state.update { it.copy(loading = it.data == null, error = null) }
        viewModelScope.launch {
            when (val result = repository.event(route.orgSlug, route.eventSlug)) {
                is AppResult.Success -> {
                    state.update { it.copy(loading = false, data = result.data, offline = false, notFound = false) }
                    launch { loadAgenda(result.data) }
                    launch { loadFollow(result.data) }
                }
                is AppResult.Failure -> state.update {
                    it.copy(
                        loading = false,
                        error = if (it.data == null) result.error.message else null,
                        offline = result.error is AppError.Network,
                        notFound = result.error is AppError.NotFound,
                    )
                }
            }
        }
    }

    private suspend fun loadAgenda(data: PublicEventResponseDto) {
        val mine = data.registration.myRsvp?.takeIf { hasAgenda(it.status) }
        if (mine == null || data.schedule.none { it.sessions.isNotEmpty() }) {
            state.update { it.copy(agenda = null) }
            return
        }
        // Don't overwrite stars that are on their way to the server.
        if (state.value.agenda?.pending?.isNotEmpty() == true) return
        if (!agendaRepository.isAvailable()) return
        val result = agendaRepository.agenda(mine.rsvpId)
        state.update { current ->
            if (current.agenda?.pending?.isNotEmpty() == true) return@update current
            when (result) {
                is AppResult.Success -> current.copy(agenda = AgendaStars.from(mine.rsvpId, result.data))
                // Quietly keep what was shown (or nothing): stars are a bonus on this page.
                is AppResult.Failure -> current
            }
        }
    }

    private suspend fun loadFollow(data: PublicEventResponseDto) {
        val signedIn = authRepository.sessionState.firstOrNull { it !is SessionState.Loading } is SessionState.SignedIn
        if (!signedIn || state.value.follow?.busy == true) return
        if (!followingRepository.isAvailable()) return
        when (val result = followingRepository.isFollowing(data.event.organisation.slug)) {
            is AppResult.Success -> state.update { if (it.follow?.busy == true) it else it.copy(follow = FollowState(result.data)) }
            // Unknown (offline): no button rather than a wrong one.
            is AppResult.Failure -> Unit
        }
    }

    /** Stars or unstars [sessionId] at once; goes back and says why if the server refuses. */
    fun toggleStar(sessionId: String) {
        val agenda = state.value.agenda ?: return
        if (!agenda.open || sessionId in agenda.pending) return
        val star = sessionId !in agenda.starred
        state.update { it.copy(agenda = agenda.toggled(sessionId)) }
        viewModelScope.launch {
            val result = if (star) agendaRepository.star(agenda.rsvpId, sessionId) else agendaRepository.unstar(agenda.rsvpId, sessionId)
            when (result) {
                is AppResult.Success -> state.update { s -> s.copy(agenda = s.agenda?.settled(sessionId, result.data)) }
                is AppResult.Failure -> {
                    state.update { s -> s.copy(agenda = s.agenda?.rolledBack(sessionId), message = agendaErrorMessage(result.error)) }
                    // The event stopped being live or agendas were turned off: ask again, which hides the stars.
                    if (result.error is AppError.Conflict) state.value.data?.let { loadAgenda(it) }
                }
            }
        }
    }

    fun toggleFollow() {
        val follow = state.value.follow ?: return
        val organisation = state.value.data?.event?.organisation ?: return
        if (follow.busy) return
        state.update { it.copy(follow = follow.copy(busy = true)) }
        viewModelScope.launch {
            if (follow.following) {
                when (val result = followingRepository.unfollow(organisation.slug)) {
                    is AppResult.Success -> state.update { it.copy(follow = FollowState(false), message = "You no longer follow ${organisation.name}.") }
                    is AppResult.Failure -> state.update { it.copy(follow = follow, message = failureMessage(result.error)) }
                }
            } else {
                when (val result = followingRepository.follow(organisation.slug)) {
                    is AppResult.Success -> state.update {
                        it.copy(follow = FollowState(result.data == FollowOutcome.Following), message = followMessage(result.data, organisation.name))
                    }
                    is AppResult.Failure -> state.update { it.copy(follow = follow, message = failureMessage(result.error)) }
                }
            }
        }
    }

    fun onMessageShown() = state.update { it.copy(message = null) }
}
