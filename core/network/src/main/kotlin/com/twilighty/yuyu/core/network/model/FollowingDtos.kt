package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

/*
 * Following organisations (docs/MOBILE_API.md "GET /me/following"). New in
 * the server release that carries contract 1.10.0, although the contract's
 * version notes don't list it: check
 * [com.twilighty.yuyu.core.network.capability.MobileFeature.FOLLOWING] first.
 * Follow and unfollow are idempotent, NOT_FOUND for an unknown organisation
 * and rate limited per user.
 */

/** `GET /me/following`. */
@Serializable
data class FollowingDto(val organisations: List<FollowedOrganisationDto> = emptyList())

@Serializable
data class FollowedOrganisationDto(
    val slug: String,
    val name: String,
    val logoUrl: String? = null,
    val followingSince: String,
)

/** `PUT /me/following/:orgSlug`. */
@Serializable
data class FollowResultDto(
    /** See [FollowStatus]. */
    val status: String,
)

/** [FollowResultDto.status] values. */
object FollowStatus {
    /** A verified account follows at once. */
    const val FOLLOWING = "following"

    /** A confirmation link went to the account's address; nothing changes until it is opened. */
    const val CONFIRMATION_SENT = "confirmation_sent"
}
