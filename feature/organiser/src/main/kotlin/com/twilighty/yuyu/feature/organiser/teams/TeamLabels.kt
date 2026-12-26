package com.twilighty.yuyu.feature.organiser.teams

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.core.network.model.TeamFilterCountsDto
import com.twilighty.yuyu.core.network.model.TeamStatusFilter
import com.twilighty.yuyu.feature.organiser.common.RsvpStatus

/*
 * Pure helpers for the organiser Teams view, worded as the web Guests → Teams
 * list (components/event-dashboard/guests/teamList.ts on the server).
 */

/** The status chips, with the web's labels; [count] reads the server's whole-event counts. */
enum class TeamFilter(val label: String, val apiValue: String) {
    All("All", TeamStatusFilter.ALL),
    Going("Going", TeamStatusFilter.CONFIRMED),
    Waitlist("Waitlist", TeamStatusFilter.WAITLISTED),
    Pending("To approve", TeamStatusFilter.PENDING_APPROVAL),
    Declined("Declined", TeamStatusFilter.REJECTED),
    Incomplete("Incomplete", TeamStatusFilter.INCOMPLETE),
    Looking("Looking for members", TeamStatusFilter.LOOKING),
    ;

    fun count(counts: TeamFilterCountsDto): Int = when (this) {
        All -> counts.all
        Going -> counts.confirmed
        Waitlist -> counts.waitlisted
        Pending -> counts.pendingApproval
        Declined -> counts.rejected
        Incomplete -> counts.incomplete
        Looking -> counts.looking
    }

    /** Whether [team] belongs under this chip. */
    fun matches(team: OrganiserTeamDto): Boolean = when (this) {
        All -> true
        Going -> team.status == RsvpStatus.CONFIRMED
        Waitlist -> team.status == RsvpStatus.WAITLISTED
        Pending -> team.status == RsvpStatus.PENDING_APPROVAL
        Declined -> team.status == RsvpStatus.REJECTED
        Incomplete -> team.incomplete
        Looking -> team.lookingForMembers
    }
}

/** Whole-team status changes. Teams only ever change status together. */
enum class TeamAction { Approve, Decline, Promote }

/** What a team's card offers, as on the web: approve or decline a pending team, give a waitlisted team a place or decline it. */
fun teamActions(team: OrganiserTeamDto): List<TeamAction> = when (team.status) {
    RsvpStatus.PENDING_APPROVAL -> listOf(TeamAction.Approve, TeamAction.Decline)
    RsvpStatus.WAITLISTED -> listOf(TeamAction.Promote, TeamAction.Decline)
    else -> emptyList()
}

/** "3 people · 2 to 5", "1 person · up to 4", "4 people · exactly 4", "2 people". */
fun teamSizeLabel(size: Int, minSize: Int?, maxSize: Int?): String {
    val people = "$size ${if (size == 1) "person" else "people"}"
    if (maxSize == null) return if (minSize != null && minSize > 1) "$people · at least $minSize" else people
    if (minSize != null && minSize > 1) return "$people · " + if (minSize == maxSize) "exactly $maxSize" else "$minSize to $maxSize"
    return "$people · up to $maxSize"
}

fun OrganiserTeamDto.sizeLabel(): String = teamSizeLabel(size, minSize, maxSize)

/** "2 of 3 checked in", or null when nobody has arrived. */
fun OrganiserTeamDto.checkInLabel(): String? {
    val checkedIn = members.count { it.checkedIn }
    return if (checkedIn > 0) "$checkedIn of ${members.size} checked in" else null
}

/** Why an incomplete team's Approve is unavailable. */
fun OrganiserTeamDto.incompleteReason(): String =
    minSize?.let { "Can't be approved yet: this team needs at least $it ${if (it == 1) "person" else "people"}." }
        ?: "Can't be approved yet: this team is below the minimum team size."

data class TeamConfirmCopy(val title: String, val body: String, val confirmLabel: String, val danger: Boolean)

/** Confirmation wording: every member is emailed, so each whole-team change asks first. */
fun confirmCopy(team: OrganiserTeamDto, action: TeamAction): TeamConfirmCopy {
    val everyone = when (team.size) {
        1 -> "Its member"
        2 -> "Both members"
        else -> "All ${team.size} members"
    }
    return when (action) {
        TeamAction.Approve -> TeamConfirmCopy(
            title = "Approve ${team.name}?",
            body = "$everyone get a place and are emailed their tickets. The team takes one place.",
            confirmLabel = "Approve team",
            danger = false,
        )
        TeamAction.Promote -> TeamConfirmCopy(
            title = "Give ${team.name} a place?",
            body = "The team comes off the waitlist. $everyone get a place and are emailed their tickets.",
            confirmLabel = "Give a place",
            danger = false,
        )
        TeamAction.Decline -> TeamConfirmCopy(
            title = "Decline ${team.name}?",
            body = "Everyone in ${team.name} will be told they don't have a place.",
            confirmLabel = "Decline team",
            danger = true,
        )
    }
}

fun successMessage(team: OrganiserTeamDto, action: TeamAction): String = when (action) {
    TeamAction.Approve -> "${team.name} approved"
    TeamAction.Promote -> "${team.name} has a place"
    TeamAction.Decline -> "${team.name} declined"
}

/**
 * A refused whole-team change in plain words. TEAM_INCOMPLETE and plain
 * CONFLICT keep the server's message (it names the sizes, or that another
 * organiser changed the team); CAPACITY_FULL says what to do next.
 */
fun teamActionErrorMessage(error: AppError, team: OrganiserTeamDto, action: TeamAction): String = when {
    error is AppError.Conflict && error.code == ApiErrorCode.TEAM_INCOMPLETE ->
        error.message.ifBlank { team.incompleteReason() }
    error is AppError.Conflict && error.code == ApiErrorCode.CAPACITY_FULL ->
        "The event is full, so ${team.name} can't " + (if (action == TeamAction.Approve) "be approved" else "have a place") +
            " yet. Free a place first, or raise the capacity on the website."
    error is AppError.Conflict ->
        error.message.ifBlank { "This team was changed by someone else." } + " The list has been refreshed."
    error is AppError.Forbidden -> "Only people who manage registrations can change teams."
    error is AppError.NotFound -> "This team no longer exists. The list has been refreshed."
    else -> error.displayMessage
}

/** A guest refused with TEAM_MEMBER: their team's place changes as a whole. */
fun teamMemberMessage(guestName: String, teamName: String?): String =
    "$guestName is in ${teamName ?: "a team"}, so their place changes with the whole team. Approve, decline or give a place in Teams."
