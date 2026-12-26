package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Add walk-in (contract 1.7.0, docs/MOBILE_API.md "Check-in"): individual
 * events outside an event group whose entry takes walk-ins. Older servers
 * answer 404: check [com.twilighty.yuyu.core.network.capability.MobileFeature.WALK_INS]
 * first. Both routes need `myPermissions.checkIn`.
 */

/** `GET …/check-in/walk-ins`. When [available] is false the rest is empty: hide Add walk-in. */
@Serializable
data class WalkInFormDto(
    val available: Boolean = false,
    /** The questions the organiser marked "Ask at the door". */
    val questions: List<RegistrationFieldDto> = emptyList(),
    val placesTaken: Int? = null,
    val capacity: Int? = null,
    val full: Boolean = false,
    /** This person manages registrations and may add someone although the event is full. */
    val canOverride: Boolean = false,
)

/**
 * `POST …/check-in/walk-ins` (201). A full event answers CAPACITY_FULL
 * ([com.twilighty.yuyu.core.common.result.AppError.Conflict] with that code):
 * retry with [overrideCapacity] only when [WalkInFormDto.canOverride]. An
 * email already registered for the event is CONFLICT: check that person in
 * instead.
 */
@Serializable
data class AddWalkInRequest(
    val name: String,
    /** Optional; with an email the person is sent their ticket. */
    val email: String? = null,
    /** Answers to [WalkInFormDto.questions], keyed by field key. */
    val answers: Map<String, JsonElement>? = null,
    val overrideCapacity: Boolean = false,
    /** Per-day check-in only: the event day (`YYYY-MM-DD`); null means today. */
    val day: String? = null,
)

/** The person is registered, confirmed and checked in. The ticket token is never returned. */
@Serializable
data class WalkInAddedDto(
    val result: CheckInResultDto,
    val placesTaken: Int = 0,
    val capacity: Int? = null,
    /** The ticket was sent to the email given. */
    val emailed: Boolean = false,
)
