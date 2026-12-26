package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.model.AddWalkInRequest
import com.twilighty.yuyu.core.network.model.WalkInAddedDto
import com.twilighty.yuyu.core.network.model.WalkInFormDto
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Add walk-in at the door (contract 1.7.0, docs/MOBILE_API.md "Check-in"):
 * register, confirm and check in someone who didn't register, in one server
 * transaction. Online only: nothing is queued, because places are counted on
 * the server at the moment each person is added.
 */
interface WalkInRepository {
    /** Whether this server has walk-ins ([MobileFeature.WALK_INS]); hide Add walk-in unless SUPPORTED. */
    suspend fun support(): FeatureSupport

    /** The Add walk-in form: availability, Ask at the door questions, places taken and the override right. */
    suspend fun form(orgSlug: String, eventId: String): AppResult<WalkInFormDto>

    /**
     * Adds and checks in [request]'s person. A full event fails with `AppError.Conflict`
     * code CAPACITY_FULL; an email already registered (or walk-ins off, the event not
     * open) with a plain `AppError.Conflict`. The ticket token is never returned.
     */
    suspend fun add(orgSlug: String, eventId: String, request: AddWalkInRequest): AppResult<WalkInAddedDto>
}

@Singleton
class WalkInRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
    private val capabilities: ServerCapabilities,
) : WalkInRepository {
    override suspend fun support(): FeatureSupport = capabilities.check(MobileFeature.WALK_INS)

    override suspend fun form(orgSlug: String, eventId: String) = apiCall { api.walkInForm(orgSlug, eventId) }

    override suspend fun add(orgSlug: String, eventId: String, request: AddWalkInRequest): AppResult<WalkInAddedDto> {
        val body = request.copy(
            name = request.name.trim(),
            email = request.email?.trim()?.takeIf { it.isNotEmpty() },
            answers = request.answers?.takeIf { it.isNotEmpty() },
        )
        return apiCall { api.addWalkIn(orgSlug, eventId, body) }
    }
}
