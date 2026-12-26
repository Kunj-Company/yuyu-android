package com.twilighty.yuyu.feature.organiser

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.GuestPageDto
import com.twilighty.yuyu.feature.organiser.guests.GuestRowActions
import com.twilighty.yuyu.feature.organiser.guests.GuestsView
import com.twilighty.yuyu.feature.organiser.guests.GuestsViewModel
import com.twilighty.yuyu.feature.organiser.guests.OpenTeamsRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The guest list on team events: the People / Teams switch and team members' rows. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuestsTeamsTest : MainDispatcherTest() {
    private val guests = FakeGuestsRepository()
    private val events = FakeEventsRepository()

    private fun started(): GuestsViewModel = GuestsViewModel(guests, events).also { it.start("civic-tech", "e1") }

    @Test
    fun teamsSwitchShowsOnTeamEventsForAdmins() = runTest {
        events.detail = AppResult.Success(eventDetail(registrationMode = "TEAM"))
        val vm = started()
        assertTrue(vm.uiState.value.showTeams)
        vm.setView(GuestsView.Teams)
        assertEquals(GuestsView.Teams, vm.uiState.value.view)
    }

    @Test
    fun noTeamsSwitchOnIndividualEvents() = runTest {
        events.detail = AppResult.Success(eventDetail(registrationMode = "INDIVIDUAL"))
        val vm = started()
        assertFalse(vm.uiState.value.showTeams)
        vm.setView(GuestsView.Teams)
        assertEquals(GuestsView.People, vm.uiState.value.view)
    }

    @Test
    fun checkInOnlyHelpersDontSeeTeams() = runTest {
        events.detail = AppResult.Success(eventDetail(permissions = CheckInOnly, registrationMode = "TEAM"))
        val vm = started()
        assertTrue(vm.uiState.value.isTeamEvent)
        assertFalse(vm.uiState.value.showTeams)
        vm.openTeams("Robo Rangers")
        assertEquals(GuestsView.People, vm.uiState.value.view)
        assertNull(vm.uiState.value.openTeams)
    }

    @Test
    fun guestsWithTeamsMarkATeamEventOnOlderServers() = runTest {
        guests.pages = { AppResult.Success(GuestPageDto(listOf(guest("a", teamName = "Robo Rangers")))) }
        val vm = started()
        assertTrue(vm.uiState.value.showTeams)
    }

    @Test
    fun teamMembersAreManagedInTeams() {
        val pending = GuestRowActions.of(guest("a", "PENDING_APPROVAL", teamName = "Robo Rangers"), canManage = true)
        assertFalse(pending.approveDecline)
        assertTrue(pending.manageInTeams)
        assertTrue(pending.remove)
        val waitlisted = GuestRowActions.of(guest("a", "WAITLISTED", teamName = "Robo Rangers"), canManage = true)
        assertFalse(waitlisted.promote)
        assertTrue(waitlisted.manageInTeams)
        val declined = GuestRowActions.of(guest("a", "REJECTED", teamName = "Robo Rangers"), canManage = true)
        assertFalse(declined.reaccept)
        assertFalse(declined.manageInTeams)
        assertTrue(declined.declinedWithTeam)
        assertFalse(GuestRowActions.of(guest("a", "CONFIRMED", teamName = "Robo Rangers"), canManage = true).manageInTeams)
        assertFalse(GuestRowActions.of(guest("a", "PENDING_APPROVAL", teamName = "Robo Rangers"), canManage = false).manageInTeams)
    }

    @Test
    fun declinedSoloGuestsCanBeReaccepted() {
        assertTrue(GuestRowActions.of(guest("a", "REJECTED"), canManage = true).reaccept)
        assertFalse(GuestRowActions.of(guest("a", "REJECTED"), canManage = false).reaccept)
        assertFalse(GuestRowActions.of(guest("a", "PENDING_APPROVAL"), canManage = true).reaccept)
    }

    @Test
    fun openTeamsSwitchesAndAsksForTheTeam() = runTest {
        events.detail = AppResult.Success(eventDetail(registrationMode = "TEAM"))
        val vm = started()
        vm.openTeams("Robo Rangers")
        assertEquals(GuestsView.Teams, vm.uiState.value.view)
        assertEquals(OpenTeamsRequest("Robo Rangers"), vm.uiState.value.openTeams)
        vm.openTeamsHandled()
        assertNull(vm.uiState.value.openTeams)
    }

    @Test
    fun teamMemberRefusalRollsBackAndOffersTeams() = runTest {
        guests.pages = { AppResult.Success(GuestPageDto(listOf(guest("b", "PENDING_APPROVAL", name = "Ada")))) }
        guests.lifecycleResult = { _, _ -> AppResult.Failure(AppError.Conflict("Change the whole team.", ApiErrorCode.TEAM_MEMBER)) }
        val vm = started()
        vm.approve(vm.uiState.value.guests.single())
        val state = vm.uiState.value
        assertEquals("PENDING_APPROVAL", state.guests.single().status)
        assertEquals("Ada", state.teamRefusal?.guestName)
        assertNull(state.message)
        assertTrue(state.showTeams)
        vm.teamRefusalShown()
        assertNull(vm.uiState.value.teamRefusal)
    }
}
