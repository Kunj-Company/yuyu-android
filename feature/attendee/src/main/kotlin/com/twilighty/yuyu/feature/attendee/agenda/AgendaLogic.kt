package com.twilighty.yuyu.feature.attendee.agenda

import androidx.compose.runtime.Immutable
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.core.network.model.RsvpStatus
import java.time.Instant

/**
 * Stars on the event's programme for one registration (docs/FEATURES.md
 * "Personal agenda"). Only shown while [open]: the event is live and its
 * organisers turned personal agendas on. [pending] are sessions whose star is
 * on its way to the server; they show their new state already (optimistic)
 * and go back if the server refuses.
 */
@Immutable
data class AgendaStars(
    val rsvpId: String,
    val open: Boolean,
    val starred: Set<String> = emptySet(),
    val pending: Set<String> = emptySet(),
) {
    val count: Int get() = starred.size

    /** The optimistic state while [sessionId] goes to the server. */
    fun toggled(sessionId: String): AgendaStars {
        val star = sessionId !in starred
        return copy(starred = if (star) starred + sessionId else starred - sessionId, pending = pending + sessionId)
    }

    /**
     * The server's answer for [sessionId]. Other changes still on their way
     * keep their optimistic state, so a quick second tap isn't undone.
     */
    fun settled(sessionId: String, agenda: AgendaDto): AgendaStars {
        val others = pending - sessionId
        var next = agenda.sessions.map { it.id }.toSet()
        for (id in others) next = if (id in starred) next + id else next - id
        return copy(open = agenda.open, starred = next, pending = others)
    }

    /** The server refused [sessionId]'s change: put its star back as it was. */
    fun rolledBack(sessionId: String): AgendaStars {
        val wasStarred = sessionId !in starred
        return copy(starred = if (wasStarred) starred + sessionId else starred - sessionId, pending = pending - sessionId)
    }

    companion object {
        fun from(rsvpId: String, agenda: AgendaDto) = AgendaStars(rsvpId, agenda.open, agenda.sessions.map { it.id }.toSet())
    }
}

/** Registrations that have an agenda: any that isn't declined or cancelled (series dates answer `open: false`). */
internal fun hasAgenda(status: String?): Boolean = status != null && status != RsvpStatus.CANCELLED && status != RsvpStatus.REJECTED

/** One starred session in "My agenda", at live times, with the titles of the starred sessions it clashes with. */
@Immutable
data class AgendaItem(
    val id: String,
    val title: String,
    val type: String?,
    val trackName: String?,
    val start: Instant?,
    val end: Instant?,
    val delayMinutes: Int,
    val speakers: List<String>,
    val clashesWith: List<String>,
) {
    val clashes: Boolean get() = clashesWith.isNotEmpty()
}

/** The agenda's sessions soonest first (the server sends them so; sorted again to be sure). */
internal fun agendaItems(agenda: AgendaDto): List<AgendaItem> {
    val titles = agenda.sessions.associate { it.id to it.title }
    return agenda.sessions
        .map { s ->
            AgendaItem(
                id = s.id,
                title = s.title,
                type = s.type.takeIf { it.isNotBlank() },
                trackName = s.trackName.takeIf { it.isNotBlank() },
                start = EventTimeFormatter.parseInstant(s.startDateTime),
                end = EventTimeFormatter.parseInstant(s.endDateTime),
                delayMinutes = s.delayMinutes,
                speakers = s.speakers,
                // Ids of sessions this agenda doesn't list (unstarred meanwhile) are dropped.
                clashesWith = s.clashesWith.mapNotNull { titles[it] },
            )
        }
        .sortedWith(compareBy(nullsLast()) { it.start })
}

/** "Clashes with Building robots together" / "Clashes with A and B" / "Clashes with A, B and C". */
internal fun clashLabel(titles: List<String>): String = "Clashes with " + when (titles.size) {
    0 -> ""
    1 -> titles[0]
    else -> titles.dropLast(1).joinToString(", ") + " and " + titles.last()
}

/** The session to point at on the ticket: the first that hasn't ended yet (null once all have). */
internal fun nextAgendaItem(items: List<AgendaItem>, now: Instant = Instant.now()): AgendaItem? =
    items.firstOrNull { (it.end ?: it.start)?.isAfter(now) ?: true }

/** A starring or agenda failure, worded for a snackbar. */
internal fun agendaErrorMessage(error: AppError): String = when (error) {
    is AppError.Network -> "You're offline. Try again when you're connected."
    else -> error.displayMessage
}
