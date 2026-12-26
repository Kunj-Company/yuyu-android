package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

@Serializable
data class MeDto(
    val user: UserDto,
    val organisations: List<OrgSummaryDto> = emptyList(),
    val collaborations: List<CollaborationDto> = emptyList(),
    /** Hackathon events the user judges through a JUDGE grant: how judge-only accounts find the judge workspace. */
    val judging: List<JudgingEventDto> = emptyList(),
)

/**
 * `Me.judging[]` (`JudgingEvent`). Every field has a default: a slip in it
 * must never fail `/me` (sign-in); the judging screens skip rows without an
 * event id or organisation.
 */
@Serializable
data class JudgingEventDto(
    val organisation: OrgRefDto? = null,
    val eventId: String = "",
    val eventTitle: String = "",
    val startDateTime: String? = null,
    val endDateTime: String? = null,
    val timezone: String = "UTC",
    /** NOT_STARTED | OPEN | CLOSED | PUBLISHED (strings, so new values never crash parsing). */
    val judgingStatus: String? = null,
)

@Serializable
data class OrgSummaryDto(
    val id: String,
    val slug: String,
    val name: String,
    val logoUrl: String? = null,
    /** OWNER | ADMIN | MEMBER, see [OrgRole]. */
    val role: String,
)

@Serializable
data class CollaborationDto(
    val organisation: OrgRefDto,
    val eventId: String,
    val eventTitle: String,
    /** Event permission names, e.g. CHECK_IN, MANAGE_REGISTRATIONS. */
    val permissions: List<String> = emptyList(),
)

@Serializable
data class OrgRefDto(
    val slug: String,
    val name: String,
    val logoUrl: String? = null,
)

@Serializable
data class UpdateMeRequest(val name: String)

@Serializable
data class RegistrationsDto(
    val upcoming: List<RegistrationDto> = emptyList(),
    val past: List<RegistrationDto> = emptyList(),
    val certificates: List<CertificateDto> = emptyList(),
)

@Serializable
data class RegistrationDto(
    val rsvpId: String,
    val status: String,
    val checkedInAt: String? = null,
    val registeredAt: String,
    val canCancel: Boolean = false,
    /** Only for CONFIRMED registrations. Secret: never log it. */
    val ticketToken: String? = null,
    val event: EventSummaryDto,
    val instanceId: String? = null,
    /** The caller's own team on a team event; absent otherwise. */
    val team: MyTeamDto? = null,
) {
    override fun toString(): String = "RegistrationDto(rsvpId=$rsvpId, status=$status, event=${event.id})"
}

@Serializable
data class CertificateDto(
    val eventTitle: String,
    val organisationName: String,
    val issuedAt: String,
    val certificateUrl: String,
)

/**
 * `MyTeam`: the caller's own team (names only). Every field has a default so
 * a slip in it never fails `/me/registrations` (Tickets).
 */
@Serializable
data class MyTeamDto(
    val id: String = "",
    val name: String = "",
    /** LEADER | MEMBER. */
    val role: String = "",
    val size: Int = 0,
    val maxSize: Int? = null,
    val members: List<TeamMemberDto> = emptyList(),
)

@Serializable
data class TeamMemberDto(val displayName: String = "", val isLeader: Boolean = false)
