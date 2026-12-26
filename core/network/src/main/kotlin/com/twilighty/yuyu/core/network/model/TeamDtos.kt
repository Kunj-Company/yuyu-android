package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Teams on TEAM events (docs/MOBILE_API.md "Teams (`TEAM` events)" and
 * `GET /me/registrations/:rsvpId/team`). On servers since before contract
 * 1.6.0, so no capability check is needed. Organisers see full names but
 * never emails, answers, tokens or team links: open
 * `GET …/guests/:rsvpId` with a member's [OrganiserTeamMemberDto.rsvpId] for
 * contact details.
 */

/** `GET /me/registrations/:rsvpId/team`: the caller's own team, or null for a solo registration. */
@Serializable
data class MyTeamResultDto(val team: MyTeamDto? = null)

/** `Team`, as an organiser sees it (`GET …/teams` rows and the result of approve, reject and promote). */
@Serializable
data class OrganiserTeamDto(
    val id: String,
    val name: String,
    /** CONFIRMED | WAITLISTED | PENDING_APPROVAL | REJECTED, see [RsvpStatus]. */
    val status: String,
    val size: Int = 0,
    val minSize: Int? = null,
    val maxSize: Int? = null,
    /** Below [minSize]: such a team can't be approved (TEAM_INCOMPLETE). */
    val incomplete: Boolean = false,
    val lookingForMembers: Boolean = false,
    val leaderDisplayName: String? = null,
    val members: List<OrganiserTeamMemberDto> = emptyList(),
)

@Serializable
data class OrganiserTeamMemberDto(
    val rsvpId: String,
    val displayName: String,
    val isLeader: Boolean = false,
    val checkedIn: Boolean = false,
)

/** `GET …/teams`: oldest team first. [counts] cover the whole event, whatever the filter. */
@Serializable
data class TeamPageDto(
    val teams: List<OrganiserTeamDto> = emptyList(),
    val nextCursor: String? = null,
    val counts: TeamFilterCountsDto = TeamFilterCountsDto(),
)

/** Team counts per [TeamStatusFilter] value (the server's keys are upper case). */
@Serializable
data class TeamFilterCountsDto(
    @SerialName("ALL") val all: Int = 0,
    @SerialName("CONFIRMED") val confirmed: Int = 0,
    @SerialName("WAITLISTED") val waitlisted: Int = 0,
    @SerialName("PENDING_APPROVAL") val pendingApproval: Int = 0,
    @SerialName("REJECTED") val rejected: Int = 0,
    @SerialName("INCOMPLETE") val incomplete: Int = 0,
    @SerialName("LOOKING") val looking: Int = 0,
)

/** `status` query values for `GET …/teams` (default ALL). */
object TeamStatusFilter {
    const val ALL = "ALL"
    const val CONFIRMED = "CONFIRMED"
    const val WAITLISTED = "WAITLISTED"
    const val PENDING_APPROVAL = "PENDING_APPROVAL"
    const val REJECTED = "REJECTED"
    const val INCOMPLETE = "INCOMPLETE"
    const val LOOKING = "LOOKING"
}

/** [MyTeamDto.role] values. */
object TeamRole {
    const val LEADER = "LEADER"
    const val MEMBER = "MEMBER"
}
