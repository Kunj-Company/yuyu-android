package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.onSuccess
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.model.MyTeamDto
import com.twilighty.yuyu.core.network.model.RegistrationDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The caller's own team on team events (`Registration.team` and
 * `GET /me/registrations/:rsvpId/team`; on every supported server). Names
 * only: management stays on the website. The offline ticket cache doesn't
 * keep teams, so the last known ones are held here, in memory, until the
 * account's local data is cleared.
 */
interface MyTeamRepository {
    /** Last known team per rsvpId (solo registrations are absent). */
    val teams: StateFlow<Map<String, MyTeamDto>>

    /** Takes the teams from a fresh `GET /me/registrations` (replaces what was known). */
    fun remember(registrations: List<RegistrationDto>)

    /** `GET /me/registrations/:rsvpId/team`: the team, or null for a solo registration. */
    suspend fun refresh(rsvpId: String): AppResult<MyTeamDto?>
}

@Singleton
class MyTeamRepositoryImpl @Inject constructor(private val api: YuyuMobileApi) : MyTeamRepository {
    private val state = MutableStateFlow<Map<String, MyTeamDto>>(emptyMap())
    override val teams: StateFlow<Map<String, MyTeamDto>> = state.asStateFlow()

    override fun remember(registrations: List<RegistrationDto>) {
        state.value = registrations.mapNotNull { reg -> reg.team?.let { reg.rsvpId to it } }.toMap()
    }

    override suspend fun refresh(rsvpId: String): AppResult<MyTeamDto?> =
        apiCall { api.myRegistrationTeam(rsvpId) }.let { result ->
            when (result) {
                is AppResult.Success -> AppResult.Success(result.data.team)
                is AppResult.Failure -> result
            }
        }.onSuccess { team ->
            state.update { if (team != null) it + (rsvpId to team) else it - rsvpId }
        }

    internal fun clear() {
        state.value = emptyMap()
    }

    /** Forgets every team when the account's local data is cleared. */
    class Cleaner @Inject constructor(private val repository: MyTeamRepositoryImpl) : LocalDataCleaner {
        override suspend fun clear() = repository.clear()
    }
}
