package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Every mobile response: `{ "ok": true, "data": ... }` or
 * `{ "ok": false, "error": { "code", "message", "fieldErrors"? } }`.
 *
 * [error] stays a raw [JsonElement] because the reused web endpoints
 * (`/api/feedback`, `/api/check-in/station`, `/api/rsvp`) send a plain string
 * instead of an object; [com.twilighty.yuyu.core.network.error.ApiErrorParser]
 * understands both shapes.
 */
@Serializable
data class ApiEnvelope<T>(
    val ok: Boolean,
    val data: T? = null,
    val error: JsonElement? = null,
    /** Only on `/api/check-in/station` failures: a status override is possible. */
    val needsForce: Boolean? = null,
)

@Serializable
data class ApiErrorBody(
    val code: String? = null,
    val message: String? = null,
    val fieldErrors: Map<String, List<String>>? = null,
)

/**
 * Mobile API error codes (docs/MOBILE_API.md "Conventions", contract 1.10.0).
 * Codes the app doesn't know yet are mapped from the HTTP status instead, so a
 * new code never crashes or hides the server's message.
 */
object ApiErrorCode {
    const val INVALID_REQUEST = "INVALID_REQUEST"
    const val UNAUTHENTICATED = "UNAUTHENTICATED"
    const val MFA_REQUIRED = "MFA_REQUIRED"
    const val EMAIL_VERIFICATION_REQUIRED = "EMAIL_VERIFICATION_REQUIRED"
    const val FORBIDDEN = "FORBIDDEN"
    const val NOT_FOUND = "NOT_FOUND"
    const val CONFLICT = "CONFLICT"
    const val NEEDS_FORCE = "NEEDS_FORCE"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val TEAM_REQUIRED = "TEAM_REQUIRED"

    /** 409: `POST /rsvp` on an event in an event group; register on the group's web page. */
    const val PASS_REQUIRED = "PASS_REQUIRED"

    /** 409: check-in scan or preview of a valid event-group pass that isn't registered for this event. */
    const val NOT_REGISTERED = "NOT_REGISTERED"

    /**
     * 409 team, capacity and judging refusals (organiser, walk-in and judge
     * flows). Parsed to `AppError.Conflict` with this `code`; CAPACITY_FULL
     * also answers a walk-in on a full event (retry with overrideCapacity).
     */
    const val TEAM_MEMBER = "TEAM_MEMBER"
    const val TEAM_INCOMPLETE = "TEAM_INCOMPLETE"
    const val CAPACITY_FULL = "CAPACITY_FULL"
    const val JUDGING_CLOSED = "JUDGING_CLOSED"
    const val INCOMPLETE_SCORES = "INCOMPLETE_SCORES"

    /** 404: a project this judge may not score. */
    const val NOT_VISIBLE = "NOT_VISIBLE"

    /** 409 (contract 1.9.0): a room-mode check-in when nothing is open in the room; the message names the next session. */
    const val NO_SESSION = "NO_SESSION"
    const val INTERNAL_ERROR = "INTERNAL_ERROR"
}

/** RSVP statuses as sent by the server. Kept as strings so new values never crash parsing. */
object RsvpStatus {
    const val CONFIRMED = "CONFIRMED"
    const val WAITLISTED = "WAITLISTED"
    const val PENDING_APPROVAL = "PENDING_APPROVAL"
    const val REJECTED = "REJECTED"
    const val CANCELLED = "CANCELLED"
}

/** Organisation roles. */
object OrgRole {
    const val OWNER = "OWNER"
    const val ADMIN = "ADMIN"
    const val MEMBER = "MEMBER"
}

/** `{ "label", "value" }` pairs used by check-in details and guest answers. */
@Serializable
data class LabelValueDto(val label: String, val value: String)
