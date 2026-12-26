package com.twilighty.yuyu.feature.checkin

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInListsRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.CheckInListDto
import com.twilighty.yuyu.core.network.model.CheckInListSessionDto
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.core.network.model.CheckInRoomDto
import com.twilighty.yuyu.core.network.model.ListCheckInResultDto
import com.twilighty.yuyu.core.network.model.ListCheckInSessionDto
import com.twilighty.yuyu.core.network.model.ListGuestDto
import com.twilighty.yuyu.core.network.model.ListRosterCountsDto
import com.twilighty.yuyu.core.network.model.ListRosterDto
import com.twilighty.yuyu.core.network.model.ListRosterGuestDto
import com.twilighty.yuyu.core.network.model.RoomSessionDto

internal fun listDto(id: String = "list1", name: String = "Swag", collected: Int = 42, eligible: Int = 120, session: Boolean = false) =
    CheckInListDto(
        id = id,
        name = name,
        collected = collected,
        eligible = eligible,
        session = if (session) CheckInListSessionDto("s-$id", "track1", "Main Hall", "2031-03-06T09:00:00Z", "2031-03-06T10:00:00Z") else null,
    )

internal fun roomSession(listId: String = "sessionList1", title: String = "Opening keynote") =
    RoomSessionDto(listId, "s-$listId", title, "2031-03-06T09:00:00Z", "2031-03-06T10:00:00Z", "2031-03-06T08:45:00Z")

internal fun roomDto(id: String = "track1", current: RoomSessionDto? = roomSession(), next: RoomSessionDto? = null) =
    CheckInRoomDto(id, "Main Hall", current, next)

internal fun listResult(
    listId: String = "list1",
    listName: String = "Swag",
    rsvpId: String = "r1",
    already: Boolean = false,
    session: String? = null,
    entry: String? = "2031-03-06T08:30:00Z",
) = ListCheckInResultDto(
    listId = listId,
    listName = listName,
    rsvpId = rsvpId,
    displayName = "Ada Lovelace",
    email = "ada@example.org",
    status = "CONFIRMED",
    alreadyCheckedIn = already,
    checkedInAt = "2031-03-06T10:00:00Z",
    entryCheckedInAt = entry,
    message = if (already) "Already checked in to $listName at 10:00" else "Checked in to $listName",
    session = session?.let { ListCheckInSessionDto("s1", it) },
)

internal fun rosterGuest(rsvpId: String, inList: String? = null, eligible: Boolean = true) =
    ListRosterGuestDto(rsvpId, "Guest $rsvpId", "$rsvpId@example.org", "CONFIRMED", "2031-03-06T08:30:00Z", inList, eligible)

/** In-memory [CheckInListsRepository] recording every call. */
internal class FakeCheckInListsRepository : CheckInListsRepository {
    var listsSupport = FeatureSupport.SUPPORTED
    var roomsSupport = FeatureSupport.SUPPORTED
    var listsResult: AppResult<CheckInListsDto> = AppResult.Success(
        CheckInListsDto("2031-03-06T09:52:00Z", listOf(listDto(), listDto("sessionList1", "Opening keynote", 10, 96, session = true)), listOf(roomDto())),
    )
    val checkInResults = ArrayDeque<AppResult<ListCheckInResultDto>>()
    var undoResult: AppResult<Unit> = AppResult.Success(Unit)
    var lookupResult: AppResult<List<ListGuestDto>> = AppResult.Success(emptyList())

    /** Pages by cursor (null = first page). */
    val pages = mutableMapOf<String?, AppResult<ListRosterDto>>(
        null to AppResult.Success(
            ListRosterDto(listOf(rosterGuest("r1"), rosterGuest("r2", inList = "2031-03-06T09:00:00Z")), "c2", ListRosterCountsDto(150, 1, 149)),
        ),
    )

    var listsCalls = 0
    var supportCalls = 0

    /** (kind, target id, rawInput or rsvpId, force). */
    val checkIns = mutableListOf<List<Any?>>()
    val undos = mutableListOf<Pair<String, String>>()
    val lookups = mutableListOf<String>()

    /** (filter, query, cursor). */
    val guestCalls = mutableListOf<Triple<String, String?, String?>>()

    override suspend fun listsSupport(): FeatureSupport {
        supportCalls++
        return listsSupport
    }

    override suspend fun roomsSupport() = roomsSupport

    override suspend fun lists(orgSlug: String, eventId: String): AppResult<CheckInListsDto> {
        listsCalls++
        return listsResult
    }

    private fun next(default: ListCheckInResultDto) = checkInResults.removeFirstOrNull() ?: AppResult.Success(default)

    override suspend fun checkInToListByCode(orgSlug: String, eventId: String, listId: String, rawInput: String, force: Boolean): AppResult<ListCheckInResultDto> {
        checkIns += listOf("list-code", listId, rawInput, force)
        return next(listResult(listId))
    }

    override suspend fun checkInToListByRsvp(orgSlug: String, eventId: String, listId: String, rsvpId: String, force: Boolean): AppResult<ListCheckInResultDto> {
        checkIns += listOf("list-rsvp", listId, rsvpId, force)
        return next(listResult(listId, rsvpId = rsvpId))
    }

    override suspend fun undo(orgSlug: String, eventId: String, listId: String, rsvpId: String): AppResult<Unit> {
        undos += listId to rsvpId
        return undoResult
    }

    override suspend fun lookup(orgSlug: String, eventId: String, listId: String, query: String): AppResult<List<ListGuestDto>> {
        lookups += query
        return lookupResult
    }

    override suspend fun guests(orgSlug: String, eventId: String, listId: String, filter: String, query: String?, cursor: String?): AppResult<ListRosterDto> {
        guestCalls += Triple(filter, query?.takeIf { it.isNotBlank() }, cursor)
        return pages[cursor] ?: AppResult.Success(ListRosterDto())
    }

    override suspend fun checkInToRoomByCode(orgSlug: String, eventId: String, trackId: String, rawInput: String, force: Boolean): AppResult<ListCheckInResultDto> {
        checkIns += listOf("room-code", trackId, rawInput, force)
        return next(listResult("sessionList1", "Opening keynote", session = "Opening keynote"))
    }

    override suspend fun checkInToRoomByRsvp(orgSlug: String, eventId: String, trackId: String, rsvpId: String, force: Boolean): AppResult<ListCheckInResultDto> {
        checkIns += listOf("room-rsvp", trackId, rsvpId, force)
        return next(listResult("sessionList1", "Opening keynote", rsvpId = rsvpId, session = "Opening keynote"))
    }
}
