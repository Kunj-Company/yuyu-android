package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

@Serializable
data class CheckInResultDto(
    val rsvpId: String,
    val displayName: String,
    val email: String? = null,
    val status: String,
    val alreadyCheckedIn: Boolean = false,
    val checkedInAt: String? = null,
    val checkInDetails: List<LabelValueDto> = emptyList(),
    val registrationDetails: List<LabelValueDto> = emptyList(),
    /** Contract 1.1.0, per-day events only: the day [alreadyCheckedIn] and [checkedInAt] describe. */
    val checkInDay: CheckInDayDto? = null,
    /** Contract 1.1.0, per-day events only: the first entry on any day. */
    val firstCheckedInAt: String? = null,
    /** Contract 1.2.0, event-group activities only: a note for staff, never a block. */
    val notAtMainEntryToday: Boolean = false,
    /** Team events: the guest's team. */
    val teamName: String? = null,
)

/** Contract 1.1.0: one day of a multi-day event with per-day check-in. */
@Serializable
data class CheckInDayDto(
    val date: String,
    val number: Int = 0,
    val label: String = "",
)

/** `{ "ok": true }` or `{ "ok": false, "reason", "needsForce", "blocked"? }`. */
@Serializable
data class CheckInGateDto(
    val ok: Boolean,
    val reason: String? = null,
    val needsForce: Boolean = false,
    val blocked: Boolean? = null,
)

/** `CheckInResult & { gate }`. */
@Serializable
data class CheckInPreviewDto(
    val rsvpId: String,
    val displayName: String,
    val email: String? = null,
    val status: String,
    val alreadyCheckedIn: Boolean = false,
    val checkedInAt: String? = null,
    val checkInDetails: List<LabelValueDto> = emptyList(),
    val registrationDetails: List<LabelValueDto> = emptyList(),
    val gate: CheckInGateDto = CheckInGateDto(ok = true),
    val checkInDay: CheckInDayDto? = null,
    val firstCheckedInAt: String? = null,
    val notAtMainEntryToday: Boolean = false,
    val teamName: String? = null,
)

/** Exactly one of [rawInput] / [rsvpId]. */
@Serializable
data class CheckInPreviewRequest(
    val rawInput: String? = null,
    val rsvpId: String? = null,
) {
    init {
        require((rawInput == null) != (rsvpId == null)) { "Provide exactly one of rawInput or rsvpId" }
    }
}

/** Exactly one of [rawInput] / [rsvpId]. */
@Serializable
data class CheckInRequest(
    val rawInput: String? = null,
    val rsvpId: String? = null,
    val force: Boolean = false,
) {
    init {
        require((rawInput == null) != (rsvpId == null)) { "Provide exactly one of rawInput or rsvpId" }
    }
}

@Serializable
data class RsvpIdRequest(val rsvpId: String)

@Serializable
data class LookupRowsDto(val rows: List<GuestDto> = emptyList())

/** With per-day check-in (contract 1.1.0) [checkedIn] and [recent] are for [checkInDay] (today). */
@Serializable
data class CheckInStatsDto(
    val confirmed: Int = 0,
    val checkedIn: Int = 0,
    val recent: List<RecentCheckInDto> = emptyList(),
    val checkInDay: CheckInDayDto? = null,
    /** Per-day check-in only: people checked in on at least one day. */
    val checkedInAnyDay: Int? = null,
    val days: List<CheckInDayCountDto> = emptyList(),
)

/** Per-day check-in: one event day with how many people are checked in for it. */
@Serializable
data class CheckInDayCountDto(
    val date: String,
    val number: Int = 0,
    val label: String = "",
    val checkedIn: Int = 0,
)

@Serializable
data class RecentCheckInDto(
    val rsvpId: String,
    val displayName: String,
    val checkedInAt: String,
)

/**
 * `GET …/check-in/roster`. Every field after [rows] is optional so rosters from
 * older servers (contract 1.0.0) still decode: [isGrouped] arrived with event
 * groups, the per-day fields with contract 1.1.0.
 */
@Serializable
data class RosterDto(
    val generatedAt: String,
    val rows: List<RosterRowDto> = emptyList(),
    /** Present (true) only for events in an event group: pass QR codes can match rows. */
    val isGrouped: Boolean = false,
    /** Contract 1.1.0: rows' [RosterRowDto.checkedInAt] is then the check-in on [rosterDay]. */
    val dailyCheckIn: Boolean = false,
    val checkInDays: List<CheckInDayDto> = emptyList(),
    val rosterDay: String? = null,
    /** IANA zone used to work out "today" offline. */
    val timezone: String? = null,
    /** Local minute a new check-in day starts (240 = 04:00). */
    val checkInDayStartMinute: Int? = null,
)

/**
 * `Guest & { ticketToken, ticketTokenHash, passScanCode?, passScanCodeHash?, … }`.
 *
 * Contract 1.4.0 adds the SHA-256 hashes and deprecates the raw [ticketToken]
 * and [passScanCode]: the app stores and matches only hashes, hashing the raw
 * value itself only for an older server that sends no hash. Raw values are
 * bearer capabilities and are never persisted or logged.
 */
@Serializable
data class RosterRowDto(
    val rsvpId: String,
    val displayName: String,
    val email: String? = null,
    val status: String,
    val checkedInAt: String? = null,
    val registeredAt: String,
    val isGuest: Boolean = false,
    /** Deprecated (1.4.0): hashed in memory only when [ticketTokenHash] is missing (older server). */
    val ticketToken: String? = null,
    val ticketTokenHash: String? = null,
    /** Deprecated (1.4.0) like [ticketToken]. */
    val passScanCode: String? = null,
    val passScanCodeHash: String? = null,
    /** Contract 1.1.0, per-day events: `{ "YYYY-MM-DD": "<time>" }` for each day checked in. */
    val dayCheckIns: Map<String, String>? = null,
    val checkInDetails: List<LabelValueDto> = emptyList(),
    val registrationDetails: List<LabelValueDto> = emptyList(),
) {
    override fun toString(): String = "RosterRowDto(rsvpId=$rsvpId, status=$status)"
}

@Serializable
data class SyncCheckInsRequest(val checkIns: List<OfflineCheckInDto>)

@Serializable
data class OfflineCheckInDto(
    val rsvpId: String,
    val checkedInAt: String,
    val force: Boolean = false,
    /** Idempotency key (8–128 chars): a UUID generated when the check-in was queued. */
    val clientMutationId: String? = null,
    /**
     * Contract 1.1.0, per-day events only: the day chosen when scanning. Older
     * servers refuse unknown keys, so it is sent only for a per-day roster
     * (which only a 1.1.0+ server produces) and omitted (null) otherwise.
     */
    val day: String? = null,
)

@Serializable
data class SyncCheckInsResultDto(
    val syncedIds: List<String> = emptyList(),
    val alreadyCheckedInIds: List<String> = emptyList(),
    val failed: List<SyncFailureDto> = emptyList(),
    /** Contract 1.1.0, per-day events only: queued entries that are done, by clientMutationId. */
    val completedMutationIds: List<String>? = null,
)

/** [clientMutationId] and [day] come back for per-day events only (contract 1.1.0). */
@Serializable
data class SyncFailureDto(
    val rsvpId: String,
    val error: String,
    val clientMutationId: String? = null,
    val day: String? = null,
)
