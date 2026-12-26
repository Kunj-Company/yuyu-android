package com.twilighty.yuyu.feature.checkin.lists

import com.twilighty.yuyu.core.network.model.CheckInListDto
import com.twilighty.yuyu.core.network.model.CheckInRoomDto
import com.twilighty.yuyu.core.network.model.ListCheckInResultDto
import com.twilighty.yuyu.core.network.model.ListGuestDto
import com.twilighty.yuyu.feature.checkin.domain.CheckInTime
import com.twilighty.yuyu.feature.checkin.domain.LookupGuest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the organiser desk checks people in to. Entry is the door (and the default). */
sealed interface CheckInTarget {
    data object Entry : CheckInTarget

    /** A custom list ("Swag") or a session's list. */
    data class InList(val listId: String, val name: String) : CheckInTarget

    /** Room mode: the server sends each scan to the session open in the room. */
    data class InRoom(val trackId: String, val name: String) : CheckInTarget
}

/** The result of a list or room check-in. Show [message] as it is. */
data class ListCheckInResult(
    val listId: String,
    val listName: String,
    val rsvpId: String,
    val displayName: String,
    val email: String?,
    val status: String,
    val alreadyCheckedIn: Boolean,
    /** In to the list; the earlier time when [alreadyCheckedIn]. */
    val checkedInAt: String,
    /** Entry check-in, which list check-ins never change. */
    val entryCheckedInAt: String?,
    /** "Checked in to Swag" or "Already checked in to Swag at 10:42". */
    val message: String,
    /** Room mode: the session the server chose. */
    val sessionTitle: String? = null,
)

internal fun ListCheckInResultDto.toResult() = ListCheckInResult(
    listId = listId,
    listName = listName,
    rsvpId = rsvpId,
    displayName = displayName,
    email = email,
    status = status,
    alreadyCheckedIn = alreadyCheckedIn,
    checkedInAt = checkedInAt,
    entryCheckedInAt = entryCheckedInAt,
    message = message,
    sessionTitle = session?.title?.takeIf { it.isNotBlank() },
)

/** A list lookup row in the shared search panel; "checked in" there means in this list. */
internal fun ListGuestDto.toLookup() = LookupGuest(rsvpId, displayName, email, status, listCheckedInAt)

/** The event's lists and rooms, split the way the chooser shows them. */
data class CheckInTargets(
    /** The organiser's own lists, in their order. */
    val lists: List<CheckInListDto> = emptyList(),
    /** Session lists, by live start (the server's order). */
    val sessions: List<CheckInListDto> = emptyList(),
    val rooms: List<CheckInRoomDto> = emptyList(),
) {
    val isEmpty: Boolean get() = lists.isEmpty() && sessions.isEmpty() && rooms.isEmpty()

    companion object {
        fun of(all: List<CheckInListDto>, rooms: List<CheckInRoomDto>) = CheckInTargets(
            lists = all.filter { it.session == null },
            sessions = all.filter { it.session != null },
            rooms = rooms,
        )
    }
}

/** Collected / eligible with a progress fraction, never above 1. */
internal data class ListProgress(val collected: Int, val eligible: Int) {
    val fraction: Float get() = if (eligible <= 0) 0f else (collected.toFloat() / eligible).coerceIn(0f, 1f)
    val value: String get() = "$collected / $eligible"
}

internal val CheckInListDto.progress: ListProgress get() = ListProgress(collected, eligible)

/** Plain words for the chooser and desk headers. Times are in the phone's zone, as elsewhere at the door. */
internal object ListText {
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

    /** `2031-03-06` → "Thu 6 Mar". */
    fun day(isoDate: String?): String? = isoDate?.let { runCatching { day.format(LocalDate.parse(it)) }.getOrNull() }

    fun timeRange(start: String?, end: String?): String? {
        val from = CheckInTime.time(start) ?: return null
        val to = CheckInTime.time(end) ?: return from
        return "$from – $to"
    }

    /** "Main Hall · 9:00 AM – 10:00 AM", "Thu 6 Mar · Only after entry check-in"… */
    fun listDetails(list: CheckInListDto): String = listOfNotNull(
        list.session?.let { session -> listOfNotNull(session.trackName, timeRange(session.startDateTime, session.endDateTime)).joinToString(" · ") },
        day(list.eventDay),
        if (list.requiresEntryCheckIn) "Only after entry check-in" else null,
    ).joinToString(" · ")

    fun collected(list: CheckInListDto): String = "${list.collected} / ${list.eligible}"

    fun roomNow(room: CheckInRoomDto): String = room.current?.let { "Now: ${it.title}" }
        ?: room.next?.let { next -> "Nothing open now · Next: ${next.title}${CheckInTime.time(next.startDateTime)?.let { " at $it" } ?: ""}" }
        ?: "No more sessions"
}
