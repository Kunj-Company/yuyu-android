package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.model.OrganiserTeamDto
import com.twilighty.yuyu.core.network.model.TeamPageDto
import com.twilighty.yuyu.core.network.model.TeamStatusFilter
import javax.inject.Inject
import javax.inject.Singleton

data class TeamQuery(
    /** See [TeamStatusFilter]. */
    val status: String = TeamStatusFilter.ALL,
    val search: String? = null,
    val cursor: String? = null,
    val limit: Int? = null,
)

/**
 * Teams on a `TEAM` event (docs/MOBILE_API.md "Teams (`TEAM` events)"), the web
 * Guests → Teams view. Every route needs the registrations permission on the
 * server; a check-in-only helper gets FORBIDDEN. On every server since before
 * contract 1.6.0, so no capability check.
 */
interface TeamsRepository {
    suspend fun teams(orgSlug: String, eventId: String, query: TeamQuery = TeamQuery()): AppResult<TeamPageDto>
    suspend fun approve(orgSlug: String, eventId: String, teamId: String): AppResult<OrganiserTeamDto>
    suspend fun reject(orgSlug: String, eventId: String, teamId: String): AppResult<OrganiserTeamDto>
    suspend fun promote(orgSlug: String, eventId: String, teamId: String): AppResult<OrganiserTeamDto>
}

@Singleton
class TeamsRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
) : TeamsRepository {
    override suspend fun teams(orgSlug: String, eventId: String, query: TeamQuery) = apiCall {
        // The server takes up to 100 characters of search.
        api.teams(orgSlug, eventId, query.status, query.search?.trim()?.take(MAX_SEARCH)?.ifEmpty { null }, query.cursor, query.limit)
    }
    override suspend fun approve(orgSlug: String, eventId: String, teamId: String) = apiCall { api.approveTeam(orgSlug, eventId, teamId) }
    override suspend fun reject(orgSlug: String, eventId: String, teamId: String) = apiCall { api.rejectTeam(orgSlug, eventId, teamId) }
    override suspend fun promote(orgSlug: String, eventId: String, teamId: String) = apiCall { api.promoteTeam(orgSlug, eventId, teamId) }

    private companion object {
        const val MAX_SEARCH = 100
    }
}
