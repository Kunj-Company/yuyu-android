package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

/*
 * Personal agenda (contract 1.8.0, docs/MOBILE_API.md "Personal agenda"):
 * one of the caller's own registrations. Session ids are those in
 * `PublicEvent.schedule`. Older servers answer 404: check
 * [com.twilighty.yuyu.core.network.capability.MobileFeature.AGENDA] first.
 * Starring on an event that isn't live, or with personal agendas turned off,
 * is CONFLICT.
 */

/** `GET …/agenda`, and the answer to star (PUT) and unstar (DELETE). */
@Serializable
data class AgendaDto(
    /** False (with no sessions) while the event isn't live or agendas are off: nothing can be starred then. */
    val open: Boolean = false,
    /** Starred, published sessions at live times, soonest first. */
    val sessions: List<AgendaSessionDto> = emptyList(),
)

@Serializable
data class AgendaSessionDto(
    val id: String,
    val slug: String = "",
    val title: String,
    val type: String = "",
    val trackName: String = "",
    /** Live start and end: the planned times moved by [delayMinutes]. */
    val startDateTime: String,
    val endDateTime: String,
    val delayMinutes: Int = 0,
    val speakers: List<String> = emptyList(),
    /** Ids of the other starred sessions that overlap this one at live times. */
    val clashesWith: List<String> = emptyList(),
)
