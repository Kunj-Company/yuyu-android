package com.twilighty.yuyu.feature.organiser.teams

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.data.repository.TeamQuery
import com.twilighty.yuyu.core.data.repository.TeamsRepository
import com.twilighty.yuyu.core.network.model.GuestDto
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.core.network.model.TeamFilterCountsDto
import com.twilighty.yuyu.feature.organiser.common.RsvpStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A whole-team change waiting for the organiser to confirm it. */
data class TeamConfirm(val team: OrganiserTeamDto, val action: TeamAction)

data class TeamsUiState(
    val started: Boolean = false,
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val filter: TeamFilter = TeamFilter.All,
    val query: String = "",
    val teams: List<OrganiserTeamDto> = emptyList(),
    val nextCursor: String? = null,
    /** Whole-event counts per chip; null until the first page arrives. */
    val counts: TeamFilterCountsDto? = null,
    val error: String? = null,
    /** FORBIDDEN: the caller can't manage registrations (for example a check-in-only helper). */
    val forbidden: Boolean = false,
    /** Teams with a change in flight. */
    val busyIds: Set<String> = emptySet(),
    val confirm: TeamConfirm? = null,
    val message: String? = null,
) {
    val hasMore: Boolean get() = nextCursor != null
    val filtersActive: Boolean get() = filter != TeamFilter.All || query.isNotBlank()
}

/**
 * The organiser Teams view on a `TEAM` event (docs/MOBILE_API.md "Teams"):
 * status chips with whole-event counts, search, cursor paging, and
 * approve / decline / give-a-place for a whole team after a confirmation.
 */
@HiltViewModel
class TeamsViewModel @Inject constructor(
    private val teamsRepository: TeamsRepository,
) : ViewModel() {
    private val state = MutableStateFlow(TeamsUiState())
    val uiState: StateFlow<TeamsUiState> = state.asStateFlow()

    private var orgSlug = ""
    private var eventId = ""
    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var generation = 0

    fun start(orgSlug: String, eventId: String) {
        if (this.orgSlug == orgSlug && this.eventId == eventId) return
        this.orgSlug = orgSlug
        this.eventId = eventId
        state.update { it.copy(started = true) }
        reload()
    }

    /** Opens the list on one team (from a guest's "Manage in Teams"): All, searched by its name. */
    fun showTeam(teamName: String?) {
        val query = teamName?.trim().orEmpty()
        if (state.value.filter == TeamFilter.All && state.value.query == query && state.value.started && !state.value.loading) {
            refresh()
            return
        }
        searchJob?.cancel()
        state.update { it.copy(filter = TeamFilter.All, query = query) }
        reload()
    }

    fun setFilter(filter: TeamFilter) {
        if (filter == state.value.filter) return
        state.update { it.copy(filter = filter) }
        reload()
    }

    /** Search is debounced so typing doesn't fire a request per keystroke. */
    fun onQueryChange(query: String) {
        if (query == state.value.query) return
        state.update { it.copy(query = query) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            reload()
        }
    }

    /** Re-reads the first page in place; does nothing before [start]. */
    fun refresh() = reload(refreshing = true)

    fun retry() = reload()

    fun loadMore() {
        val s = state.value
        val cursor = s.nextCursor ?: return
        if (s.loadingMore || s.loading) return
        val gen = generation
        state.update { it.copy(loadingMore = true) }
        loadJob = viewModelScope.launch {
            val result = teamsRepository.teams(orgSlug, eventId, query(cursor))
            if (gen != generation) return@launch
            state.update {
                when (result) {
                    is AppResult.Success -> {
                        val known = it.teams.map(OrganiserTeamDto::id).toSet()
                        it.copy(
                            loadingMore = false,
                            teams = it.teams + result.data.teams.filterNot { t -> t.id in known },
                            nextCursor = result.data.nextCursor,
                            counts = result.data.counts,
                        )
                    }
                    is AppResult.Failure -> it.copy(loadingMore = false, message = result.error.displayMessage)
                }
            }
        }
    }

    private fun query(cursor: String? = null) = state.value.let {
        TeamQuery(status = it.filter.apiValue, search = it.query.trim().ifEmpty { null }, cursor = cursor)
    }

    private fun reload(refreshing: Boolean = false) {
        if (orgSlug.isEmpty()) return
        loadJob?.cancel()
        val gen = ++generation
        state.update {
            if (refreshing && it.teams.isNotEmpty()) {
                it.copy(refreshing = true, loadingMore = false)
            } else {
                it.copy(loading = true, refreshing = refreshing, loadingMore = false, error = null)
            }
        }
        loadJob = viewModelScope.launch {
            val result = teamsRepository.teams(orgSlug, eventId, query())
            if (gen != generation) return@launch
            state.update {
                when (result) {
                    is AppResult.Success -> it.copy(
                        loading = false,
                        refreshing = false,
                        teams = result.data.teams.distinctBy { t -> t.id },
                        nextCursor = result.data.nextCursor,
                        counts = result.data.counts,
                        error = null,
                        forbidden = false,
                    )
                    is AppResult.Failure -> when {
                        result.error is AppError.Forbidden -> it.copy(
                            loading = false,
                            refreshing = false,
                            teams = emptyList(),
                            nextCursor = null,
                            error = null,
                            forbidden = true,
                        )
                        it.refreshing && it.teams.isNotEmpty() -> it.copy(refreshing = false, message = result.error.displayMessage)
                        else -> it.copy(
                            loading = false,
                            refreshing = false,
                            teams = emptyList(),
                            nextCursor = null,
                            error = result.error.displayMessage,
                        )
                    }
                }
            }
        }
    }

    /**
     * Asks to confirm [action] on [team]. An incomplete team can't be approved,
     * so Approve explains why instead (as the web's disabled button does).
     */
    fun ask(team: OrganiserTeamDto, action: TeamAction) {
        if (team.id in state.value.busyIds || action !in teamActions(team)) return
        if (action == TeamAction.Approve && team.incomplete) {
            state.update { it.copy(message = team.incompleteReason()) }
            return
        }
        state.update { it.copy(confirm = TeamConfirm(team, action)) }
    }

    fun dismissConfirm() = state.update { it.copy(confirm = null) }

    fun confirmAction() {
        val (team, action) = state.value.confirm ?: return
        state.update { it.copy(confirm = null, busyIds = it.busyIds + team.id) }
        viewModelScope.launch {
            val result = when (action) {
                TeamAction.Approve -> teamsRepository.approve(orgSlug, eventId, team.id)
                TeamAction.Decline -> teamsRepository.reject(orgSlug, eventId, team.id)
                TeamAction.Promote -> teamsRepository.promote(orgSlug, eventId, team.id)
            }
            when (result) {
                is AppResult.Success -> state.update { s ->
                    val before = s.teams.firstOrNull { it.id == team.id } ?: team
                    s.copy(
                        teams = s.teams.map { if (it.id == team.id) result.data else it },
                        counts = s.counts?.moved(before, result.data),
                        busyIds = s.busyIds - team.id,
                        message = successMessage(result.data, action),
                    )
                }
                is AppResult.Failure -> {
                    val error = result.error
                    state.update { it.copy(busyIds = it.busyIds - team.id, message = teamActionErrorMessage(error, team, action)) }
                    // Someone else changed or removed the team: show what's there now.
                    val stale = (error is AppError.Conflict && error.code == null) || (error is AppError.NotFound)
                    if (stale) reload(refreshing = true)
                }
            }
        }
    }

    /** A guest changed elsewhere (checked in from their detail): mirror it on their team's member row. */
    fun onMemberUpdated(guest: GuestDto) {
        state.update { s ->
            s.copy(
                teams = s.teams.map { team ->
                    if (team.members.none { it.rsvpId == guest.rsvpId }) {
                        team
                    } else {
                        team.copy(members = team.members.map { m -> if (m.rsvpId == guest.rsvpId) m.copy(checkedIn = guest.checkedInAt != null) else m })
                    }
                },
            )
        }
    }

    fun messageShown() = state.update { it.copy(message = null) }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}

/** The whole-event counts after one team went from [before] to [after]. */
internal fun TeamFilterCountsDto.moved(before: OrganiserTeamDto, after: OrganiserTeamDto): TeamFilterCountsDto {
    fun TeamFilterCountsDto.bump(status: String, by: Int) = when (status) {
        RsvpStatus.CONFIRMED -> copy(confirmed = (confirmed + by).coerceAtLeast(0))
        RsvpStatus.WAITLISTED -> copy(waitlisted = (waitlisted + by).coerceAtLeast(0))
        RsvpStatus.PENDING_APPROVAL -> copy(pendingApproval = (pendingApproval + by).coerceAtLeast(0))
        RsvpStatus.REJECTED -> copy(rejected = (rejected + by).coerceAtLeast(0))
        else -> this
    }
    var next = this
    if (before.status != after.status) next = next.bump(before.status, -1).bump(after.status, +1)
    if (before.incomplete != after.incomplete) next = next.copy(incomplete = (next.incomplete + if (after.incomplete) 1 else -1).coerceAtLeast(0))
    if (before.lookingForMembers != after.lookingForMembers) {
        next = next.copy(looking = (next.looking + if (after.lookingForMembers) 1 else -1).coerceAtLeast(0))
    }
    return next
}
