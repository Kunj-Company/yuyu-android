package com.twilighty.yuyu.feature.organiser

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.EventPermissionsDto
import com.twilighty.yuyu.core.network.model.JudgingEventDto
import com.twilighty.yuyu.core.network.model.MeDto
import com.twilighty.yuyu.core.network.model.OrgRefDto
import com.twilighty.yuyu.core.network.model.UserDto
import com.twilighty.yuyu.feature.organiser.event.EventHomeViewModel
import com.twilighty.yuyu.feature.organiser.home.OrganiserHomeViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ways into the judge workspace from the Organise tab. */
class JudgingEntryTest : MainDispatcherTest() {
    private fun judged(id: String) = JudgingEventDto(OrgRefDto("makers", "Makers"), id, "Hack $id", judgingStatus = "OPEN")

    @Test
    fun aJudgeOnlyPersonSeesTheirJudgingEventsWithoutAnOrganisation() = runTest {
        // A JUDGE-only grant is neither a membership nor a collaboration: only GET /me `judging` lists it.
        val me = MeDto(UserDto("u1"), judging = listOf(judged("e1"), judged("e2"), judged("e2")))
        val vm = OrganiserHomeViewModel(FakeMeRepository(me), FakeEventsRepository(), FakePreferences(), FakeWebLinks)
        vm.start(null)
        val state = vm.uiState.value
        assertFalse(state.loadingOrgs)
        assertTrue(state.orgs.isEmpty())
        assertNull(state.selectedOrg)
        assertEquals(2, state.judgingEvents)
    }

    @Test
    fun theEventHubOffersJudgingOnlyWithTheJudgePermission() = runTest {
        val events = FakeEventsRepository()
        events.detail = AppResult.Success(eventDetail(permissions = AllPermissions.copy(judge = true)))
        val judge = EventHomeViewModel(events, FakeWebLinks, FakeScheduleRepository()).also { it.start("civic-tech", "e1") }
        assertTrue(judge.uiState.value.actions.judge)

        events.detail = AppResult.Success(eventDetail(permissions = EventPermissionsDto(checkIn = true)))
        val helper = EventHomeViewModel(events, FakeWebLinks, FakeScheduleRepository()).also { it.start("civic-tech", "e1") }
        assertFalse(helper.uiState.value.actions.judge)
    }
}
