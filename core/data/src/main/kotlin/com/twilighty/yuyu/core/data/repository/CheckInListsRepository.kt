package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.map
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.error.apiCallUnit
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.core.network.model.CheckInRequest
import com.twilighty.yuyu.core.network.model.ListCheckInResultDto
import com.twilighty.yuyu.core.network.model.ListGuestDto
import com.twilighty.yuyu.core.network.model.ListRosterDto
import com.twilighty.yuyu.core.network.model.RsvpIdRequest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Check-in lists and room mode at the signed-in desk (contract 1.9.0,
 * docs/MOBILE_API.md "Check-in lists and rooms"). Every call needs the event
 * `checkIn` permission (FORBIDDEN without it). Older servers don't have these
 * routes: ask [listsSupport] / [roomsSupport] before showing anything.
 *
 * List check-in is online only: nothing here touches the offline roster or
 * the entry check-in queue, and list check-ins never change entry check-in.
 */
interface CheckInListsRepository {
    /** Whether the server has check-in lists. Show lists only for [FeatureSupport.SUPPORTED]. */
    suspend fun listsSupport(): FeatureSupport

    /** Whether the server has room mode. Show rooms only for [FeatureSupport.SUPPORTED]. */
    suspend fun roomsSupport(): FeatureSupport

    /** The event's open lists and its rooms with the current and next session. Uses the `search` rate limit. */
    suspend fun lists(orgSlug: String, eventId: String): AppResult<CheckInListsDto>

    /**
     * Checks the guest whose ticket or pass is [rawInput] in to [listId].
     * [AppError.NeedsForce] for the waitlist (retry with [force]); [AppError.Conflict]
     * when not eligible (code `NOT_REGISTERED` for a pass registered elsewhere).
     */
    suspend fun checkInToListByCode(orgSlug: String, eventId: String, listId: String, rawInput: String, force: Boolean = false): AppResult<ListCheckInResultDto>
    suspend fun checkInToListByRsvp(orgSlug: String, eventId: String, listId: String, rsvpId: String, force: Boolean = false): AppResult<ListCheckInResultDto>

    /** Removes the guest from the list. [AppError.Conflict] when they weren't in it. */
    suspend fun undo(orgSlug: String, eventId: String, listId: String, rsvpId: String): AppResult<Unit>

    /** Name or email search in one list; [query] 2–200 characters, at most 12 rows. */
    suspend fun lookup(orgSlug: String, eventId: String, listId: String, query: String): AppResult<List<ListGuestDto>>

    /**
     * One page (100) of the list's guests. [filter] is a `ListGuestFilter` value;
     * `counts` come with the first page only (no [cursor]).
     */
    suspend fun guests(orgSlug: String, eventId: String, listId: String, filter: String, query: String?, cursor: String?): AppResult<ListRosterDto>

    /**
     * Room mode: the server picks the session open in room [trackId] now, from its
     * own clock. [AppError.Conflict] with code `NO_SESSION` when nothing is open.
     * Undo with the result's `listId`.
     */
    suspend fun checkInToRoomByCode(orgSlug: String, eventId: String, trackId: String, rawInput: String, force: Boolean = false): AppResult<ListCheckInResultDto>
    suspend fun checkInToRoomByRsvp(orgSlug: String, eventId: String, trackId: String, rsvpId: String, force: Boolean = false): AppResult<ListCheckInResultDto>
}

@Singleton
class CheckInListsRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
    private val capabilities: ServerCapabilities,
) : CheckInListsRepository {
    override suspend fun listsSupport() = capabilities.check(MobileFeature.CHECK_IN_LISTS)

    override suspend fun roomsSupport() = capabilities.check(MobileFeature.CHECK_IN_ROOMS)

    override suspend fun lists(orgSlug: String, eventId: String) = apiCall { api.checkInLists(orgSlug, eventId) }

    override suspend fun checkInToListByCode(orgSlug: String, eventId: String, listId: String, rawInput: String, force: Boolean) =
        apiCall { api.checkInToList(orgSlug, eventId, listId, CheckInRequest(rawInput = rawInput.trim(), force = force)) }

    override suspend fun checkInToListByRsvp(orgSlug: String, eventId: String, listId: String, rsvpId: String, force: Boolean) =
        apiCall { api.checkInToList(orgSlug, eventId, listId, CheckInRequest(rsvpId = rsvpId, force = force)) }

    override suspend fun undo(orgSlug: String, eventId: String, listId: String, rsvpId: String) =
        apiCallUnit { api.undoListCheckIn(orgSlug, eventId, listId, RsvpIdRequest(rsvpId)) }

    override suspend fun lookup(orgSlug: String, eventId: String, listId: String, query: String): AppResult<List<ListGuestDto>> {
        val q = query.trim()
        if (q.length < MIN_LOOKUP) return AppResult.Failure(AppError.InvalidRequest("Type at least 2 letters to search."))
        return apiCall { api.listLookup(orgSlug, eventId, listId, q.take(MAX_LOOKUP)) }.map { it.rows }
    }

    override suspend fun guests(orgSlug: String, eventId: String, listId: String, filter: String, query: String?, cursor: String?) =
        apiCall {
            api.listGuests(
                orgSlug,
                eventId,
                listId,
                filter = filter,
                query = query?.trim()?.take(MAX_ROSTER_QUERY)?.takeIf { it.isNotEmpty() },
                cursor = cursor,
            )
        }

    override suspend fun checkInToRoomByCode(orgSlug: String, eventId: String, trackId: String, rawInput: String, force: Boolean) =
        apiCall { api.checkInToRoom(orgSlug, eventId, trackId, CheckInRequest(rawInput = rawInput.trim(), force = force)) }

    override suspend fun checkInToRoomByRsvp(orgSlug: String, eventId: String, trackId: String, rsvpId: String, force: Boolean) =
        apiCall { api.checkInToRoom(orgSlug, eventId, trackId, CheckInRequest(rsvpId = rsvpId, force = force)) }

    internal companion object {
        const val MIN_LOOKUP = 2
        const val MAX_LOOKUP = 200
        const val MAX_ROSTER_QUERY = 100
    }
}
