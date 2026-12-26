package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

/*
 * Check-in lists and room mode (contract 1.9.0, docs/MOBILE_API.md "Check-in
 * lists and rooms"). Older servers answer 404 for every route here: check
 * [com.twilighty.yuyu.core.network.capability.MobileFeature.CHECK_IN_LISTS]
 * (and CHECK_IN_ROOMS) with ServerCapabilities before showing them. Lists
 * are set up on the web; the app only checks guests in and out of them, and
 * list check-ins never change entry check-in or the live ticket. Not
 * available offline.
 *
 * Check-in requests reuse [CheckInRequest] (exactly one of rawInput/rsvpId,
 * plus force); undo reuses [RsvpIdRequest].
 */

/** `GET …/check-in/lists`. Refresh about once a minute while a room screen is open. */
@Serializable
data class CheckInListsDto(
    val generatedAt: String,
    /** Open lists: the organiser's own (in their order), then session lists by live start. */
    val lists: List<CheckInListDto> = emptyList(),
    /** Rooms (programme tracks) with at least one tracked, published session. */
    val rooms: List<CheckInRoomDto> = emptyList(),
)

@Serializable
data class CheckInListDto(
    val id: String,
    val name: String,
    /** Guests must be checked in at entry first (on [eventDay] for per-day events). */
    val requiresEntryCheckIn: Boolean = false,
    /** Per-day check-in: the day (`YYYY-MM-DD`) this list belongs to; null for any day. */
    val eventDay: String? = null,
    /** Guests checked in to the list. */
    val collected: Int = 0,
    /** Confirmed guests, or those already checked in at entry when the list requires it. */
    val eligible: Int = 0,
    /** Set on a session list; null on the organiser's own lists. */
    val session: CheckInListSessionDto? = null,
)

/** A session list's programme session, at live times (delays included). */
@Serializable
data class CheckInListSessionDto(
    val id: String,
    /** The room (programme track). */
    val trackId: String,
    val trackName: String,
    val startDateTime: String,
    val endDateTime: String,
)

/** A room. Use [id] with `POST …/check-in/rooms/{trackId}`. */
@Serializable
data class CheckInRoomDto(
    val id: String,
    val name: String,
    /** The session a scan here goes to at [CheckInListsDto.generatedAt], or null. */
    val current: RoomSessionDto? = null,
    /** The next session to open in this room, or null. */
    val next: RoomSessionDto? = null,
)

/** A session as room mode sees it: scans go to it from [opensAt] (15 minutes before its live start) to its live end. */
@Serializable
data class RoomSessionDto(
    val listId: String,
    val sessionId: String,
    val title: String,
    val startDateTime: String,
    val endDateTime: String,
    val opensAt: String,
)

/**
 * `POST …/check-in/lists/:listId` and `POST …/check-in/rooms/:trackId`. Show
 * [message] as is. Undo with [listId] (also after a room check-in).
 */
@Serializable
data class ListCheckInResultDto(
    val listId: String,
    val listName: String,
    val rsvpId: String,
    val displayName: String,
    val email: String? = null,
    /** See [RsvpStatus]. */
    val status: String,
    val alreadyCheckedIn: Boolean = false,
    /** When the guest was checked in to the list (the earlier time when [alreadyCheckedIn]). */
    val checkedInAt: String,
    /** Entry check-in, unchanged by list check-ins; for per-day events, entry on the list's day (or today). */
    val entryCheckedInAt: String? = null,
    /** "Checked in to Swag" or "Already checked in to Swag at 10:42", in the event's time zone. */
    val message: String,
    /** Room mode only: the session the server chose for this scan. */
    val session: ListCheckInSessionDto? = null,
)

@Serializable
data class ListCheckInSessionDto(val id: String, val title: String)

/** A guest as a list desk sees them (lookup rows). */
@Serializable
data class ListGuestDto(
    val rsvpId: String,
    val displayName: String,
    val email: String? = null,
    val status: String,
    val entryCheckedInAt: String? = null,
    val listCheckedInAt: String? = null,
)

/** `GET …/check-in/lists/:listId/lookup?q=` (2–200 characters, at most 12 rows). */
@Serializable
data class ListLookupDto(val rows: List<ListGuestDto> = emptyList())

/** A `GET …/lists/:listId/guests` row: [ListGuestDto] plus [eligible]. */
@Serializable
data class ListRosterGuestDto(
    val rsvpId: String,
    val displayName: String,
    val email: String? = null,
    val status: String,
    val entryCheckedInAt: String? = null,
    val listCheckedInAt: String? = null,
    /** Counted in the list's [CheckInListDto.eligible]. */
    val eligible: Boolean = false,
)

/** `GET …/check-in/lists/:listId/guests`: 100 a page, in registration order. */
@Serializable
data class ListRosterDto(
    val guests: List<ListRosterGuestDto> = emptyList(),
    val nextCursor: String? = null,
    /** Filter counts under the current search; first page only (null with a cursor). */
    val counts: ListRosterCountsDto? = null,
)

@Serializable
data class ListRosterCountsDto(
    val all: Int = 0,
    val collected: Int = 0,
    val notCollected: Int = 0,
)

/** `filter` query values for `GET …/check-in/lists/:listId/guests` (default all). */
object ListGuestFilter {
    const val ALL = "all"
    const val COLLECTED = "collected"
    const val NOT_COLLECTED = "notCollected"
}
