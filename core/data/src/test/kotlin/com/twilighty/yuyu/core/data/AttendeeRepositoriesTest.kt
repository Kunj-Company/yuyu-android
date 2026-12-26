package com.twilighty.yuyu.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.AgendaCacheCleaner
import com.twilighty.yuyu.core.data.repository.AgendaRepositoryImpl
import com.twilighty.yuyu.core.data.repository.DataStoreAgendaCache
import com.twilighty.yuyu.core.data.repository.FollowOutcome
import com.twilighty.yuyu.core.data.repository.FollowingRepositoryImpl
import com.twilighty.yuyu.core.data.repository.MyTeamRepositoryImpl
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.auth.ServerUrlProvider
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.model.AgendaDto
import com.twilighty.yuyu.core.network.model.AgendaSessionDto
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.EventSummaryDto
import com.twilighty.yuyu.core.network.model.FollowResultDto
import com.twilighty.yuyu.core.network.model.FollowedOrganisationDto
import com.twilighty.yuyu.core.network.model.FollowingDto
import com.twilighty.yuyu.core.network.model.MyTeamDto
import com.twilighty.yuyu.core.network.model.MyTeamResultDto
import com.twilighty.yuyu.core.network.model.OrgRefDto
import com.twilighty.yuyu.core.network.model.RegistrationDto
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response

/** My team, personal agenda and following: caching, gating and clean-up on sign-out. */
class AttendeeRepositoriesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @After
    fun tearDown() = scope.cancel()

    /** A fake server: [routes] says which OPTIONS probes succeed; answers are set per test. */
    private class FakeServer {
        var routes = true
        var agenda: ApiEnvelope<AgendaDto> = ApiEnvelope(ok = true, data = AgendaDto())
        var following: List<FollowedOrganisationDto> = emptyList()
        var followStatus = "following"
        var team: MyTeamDto? = null
        val calls = mutableListOf<String>()

        val api: YuyuMobileApi = Proxy.newProxyInstance(YuyuMobileApi::class.java.classLoader, arrayOf(YuyuMobileApi::class.java)) { _, method, args ->
            calls += method.name
            when (method.name) {
                "routeOptions" -> if (routes) Response.success(204, Unit) else Response.error<Unit>(404, "".toResponseBody())
                "agenda", "starAgendaSession", "unstarAgendaSession" -> agenda
                "following" -> ApiEnvelope(ok = true, data = FollowingDto(following))
                "follow" -> ApiEnvelope(ok = true, data = FollowResultDto(followStatus))
                "unfollow" -> ApiEnvelope<kotlinx.serialization.json.JsonElement>(ok = true, data = JsonNull)
                "myRegistrationTeam" -> ApiEnvelope(ok = true, data = MyTeamResultDto(team))
                else -> error("unexpected ${method.name} ${args?.size}")
            }
        } as YuyuMobileApi
    }

    private val server = FakeServer()
    private val capabilities = ServerCapabilities(server.api, object : ServerUrlProvider {
        override fun currentServer() = "https://yuyu.example/".toHttpUrl()
    })

    private fun agendaCache() = DataStoreAgendaCache(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "agenda.preferences_pb") })

    private val sessionA = AgendaSessionDto("s1", title = "Opening keynote", startDateTime = "2030-05-04T09:00:00.000Z", endDateTime = "2030-05-04T09:45:00.000Z")

    @Test
    fun agendaIsSavedForOfflineAndClearedWithTheAccount() = runTest {
        val cache = agendaCache()
        val repo = AgendaRepositoryImpl(server.api, capabilities, cache)
        server.agenda = ApiEnvelope(ok = true, data = AgendaDto(open = true, sessions = listOf(sessionA)))

        assertTrue(repo.isAvailable())
        assertEquals(listOf("s1"), (repo.agenda("r1") as AppResult.Success).data.sessions.map { it.id })
        assertEquals("Opening keynote", repo.cachedAgenda("r1")?.sessions?.single()?.title)

        // A star answer replaces the saved copy too.
        server.agenda = ApiEnvelope(ok = true, data = AgendaDto(open = true))
        repo.unstar("r1", "s1")
        assertEquals(emptyList<AgendaSessionDto>(), repo.cachedAgenda("r1")?.sessions)

        // A closed agenda has nothing to show offline.
        server.agenda = ApiEnvelope(ok = true, data = AgendaDto(open = false))
        repo.agenda("r1")
        assertNull(repo.cachedAgenda("r1"))

        server.agenda = ApiEnvelope(ok = true, data = AgendaDto(open = true, sessions = listOf(sessionA)))
        repo.agenda("r2")
        AgendaCacheCleaner(cache).clear()
        assertNull(repo.cachedAgenda("r2"))
    }

    @Test
    fun aRefusedStarKeepsTheSavedAgenda() = runTest {
        val cache = agendaCache()
        val repo = AgendaRepositoryImpl(server.api, capabilities, cache)
        server.agenda = ApiEnvelope(ok = true, data = AgendaDto(open = true, sessions = listOf(sessionA)))
        repo.agenda("r1")
        server.agenda = ApiEnvelope(
            ok = false,
            error = buildJsonObject {
                put("code", "CONFLICT")
                put("message", "Personal agendas aren't available for this event.")
            },
        )
        val result = repo.star("r1", "s2")
        assertEquals(AppError.Conflict("Personal agendas aren't available for this event."), (result as AppResult.Failure).error)
        assertEquals(listOf("s1"), repo.cachedAgenda("r1")?.sessions?.map { it.id })
    }

    @Test
    fun featuresAreHiddenOnOlderServers() = runTest {
        server.routes = false
        assertFalse(AgendaRepositoryImpl(server.api, capabilities, agendaCache()).isAvailable())
        assertFalse(FollowingRepositoryImpl(server.api, capabilities).isAvailable())
    }

    @Test
    fun followingIsLoadedOnceAndForgottenOnSignOut() = runTest {
        val repo = FollowingRepositoryImpl(server.api, capabilities)
        server.following = listOf(FollowedOrganisationDto("riverside-makers", "Riverside Makers", null, "2026-11-02T09:30:00.000Z"))

        assertEquals(AppResult.Success(true), repo.isFollowing("riverside-makers"))
        assertEquals(AppResult.Success(false), repo.isFollowing("harbour-coders"))
        assertEquals(1, server.calls.count { it == "following" })

        server.followStatus = "following"
        assertEquals(AppResult.Success(FollowOutcome.Following), repo.follow("harbour-coders"))
        assertEquals(setOf("riverside-makers", "harbour-coders"), repo.followedSlugs.value)

        // A confirmation email changes nothing yet.
        server.followStatus = "confirmation_sent"
        assertEquals(AppResult.Success(FollowOutcome.ConfirmationSent), repo.follow("third-org"))
        assertFalse("third-org" in repo.followedSlugs.value.orEmpty())

        assertEquals(AppResult.Success(Unit), repo.unfollow("riverside-makers"))
        assertEquals(setOf("harbour-coders"), repo.followedSlugs.value)

        FollowingRepositoryImpl.Cleaner(repo).clear()
        assertNull(repo.followedSlugs.value)
    }

    @Test
    fun teamsComeFromRegistrationsAndTheTeamRoute() = runTest {
        val repo = MyTeamRepositoryImpl(server.api)
        val team = MyTeamDto("t1", "Byte Club", "LEADER", 3, 4)
        repo.remember(listOf(registration("r1", team), registration("r2", null)))
        assertEquals(mapOf("r1" to team), repo.teams.value)

        server.team = team.copy(size = 4)
        assertEquals(4, (repo.refresh("r2") as AppResult.Success).data?.size)
        assertEquals(setOf("r1", "r2"), repo.teams.value.keys)

        // Left the team on the web: now a solo registration.
        server.team = null
        assertEquals(AppResult.Success(null), repo.refresh("r1"))
        assertEquals(setOf("r2"), repo.teams.value.keys)

        MyTeamRepositoryImpl.Cleaner(repo).clear()
        assertTrue(repo.teams.value.isEmpty())
    }

    private fun registration(rsvpId: String, team: MyTeamDto?) = RegistrationDto(
        rsvpId = rsvpId,
        status = "CONFIRMED",
        registeredAt = "2030-01-01T00:00:00.000Z",
        event = EventSummaryDto("e1", "jam", "Game jam", startDateTime = "2030-05-04T09:00:00.000Z", organisation = OrgRefDto("org", "Org")),
        team = team,
    )
}
