package com.twilighty.yuyu.feature.organiser

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInRepository
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.GuestDetailDto
import com.twilighty.yuyu.feature.organiser.guests.GuestDetailViewModel
import java.lang.reflect.Proxy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GuestDetailViewModelTest : MainDispatcherTest() {
    private val guests = FakeGuestsRepository()
    private val events = FakeEventsRepository()

    /** Check-in isn't used here; any call fails the test. */
    private val checkIn = Proxy.newProxyInstance(
        CheckInRepository::class.java.classLoader,
        arrayOf(CheckInRepository::class.java),
    ) { _, method, _ -> error("unused: ${method.name}") } as CheckInRepository

    private fun detail(status: String, teamName: String? = null) = GuestDetailDto(
        rsvpId = "r1",
        displayName = "Ada",
        status = status,
        registeredAt = "2030-04-10T10:00:00Z",
        teamName = teamName,
    )

    private fun started(status: String = "REJECTED", teamName: String? = null): GuestDetailViewModel {
        guests.detail = { AppResult.Success(detail(status, teamName)) }
        return GuestDetailViewModel(guests, events, checkIn).also { it.start("civic-tech", "e1", "r1") }
    }

    @Test
    fun aDeclinedSoloGuestCanBeReacceptedByAdmins() = runTest {
        val vm = started()
        assertTrue(vm.uiState.value.actions.reaccept)
        assertFalse(vm.uiState.value.actions.approveDecline)
    }

    @Test
    fun checkInOnlyHelpersCantReaccept() = runTest {
        events.detail = AppResult.Success(eventDetail(permissions = CheckInOnly))
        val vm = started()
        assertFalse(vm.uiState.value.actions.reaccept)
        vm.askReaccept(true)
        assertFalse(vm.uiState.value.confirmReaccept)
    }

    @Test
    fun reacceptAsksFirstAndSaysTheGuestIsGoing() = runTest {
        val vm = started()
        vm.askReaccept(true)
        assertTrue(vm.uiState.value.confirmReaccept)
        assertTrue(guests.calls.isEmpty())
        vm.confirmReaccept()
        assertEquals(listOf("reaccept:r1"), guests.calls)
        val state = vm.uiState.value
        assertEquals("CONFIRMED", state.guest?.status)
        assertEquals("Ada is re-accepted and going. They've been emailed their ticket.", state.message)
        assertEquals("CONFIRMED", state.updated?.status)
        assertFalse(state.actions.reaccept)
    }

    @Test
    fun reacceptOnAFullEventSaysWaitlisted() = runTest {
        guests.reacceptResult = { id -> AppResult.Success(guest(id, "WAITLISTED")) }
        val vm = started()
        vm.askReaccept(true)
        vm.confirmReaccept()
        assertEquals("WAITLISTED", vm.uiState.value.guest?.status)
        assertEquals("Ada is re-accepted. The event is full, so they're on the waitlist and have been told.", vm.uiState.value.message)
    }

    @Test
    fun reacceptRefusalsShowTheServerMessage() = runTest {
        guests.reacceptResult = { AppResult.Failure(AppError.Conflict("Only declined registrations can be re-accepted.")) }
        val vm = started()
        vm.askReaccept(true)
        vm.confirmReaccept()
        assertEquals("Only declined registrations can be re-accepted.", vm.uiState.value.message)
        assertEquals("REJECTED", vm.uiState.value.guest?.status)
        assertFalse(vm.uiState.value.busy)
    }

    @Test
    fun teamMemberRefusalOffersTeamsInsteadOfAMessage() = runTest {
        guests.reacceptResult = { AppResult.Failure(AppError.Conflict("Change the whole team.", ApiErrorCode.TEAM_MEMBER)) }
        val vm = started()
        vm.askReaccept(true)
        vm.confirmReaccept()
        val refusal = vm.uiState.value.teamRefusal
        assertEquals("Ada", refusal?.guestName)
        assertNull(vm.uiState.value.message)
        vm.teamRefusalShown()
        assertNull(vm.uiState.value.teamRefusal)
    }

    @Test
    fun teamMemberRefusalOnApproveRollsBack() = runTest {
        guests.lifecycleResult = { _, _ -> AppResult.Failure(AppError.Conflict("Change the whole team.", ApiErrorCode.TEAM_MEMBER)) }
        // A pending guest without a team name (as an older list might show) can still be refused.
        val vm = started(status = "PENDING_APPROVAL")
        vm.approve()
        assertEquals("PENDING_APPROVAL", vm.uiState.value.guest?.status)
        assertEquals(null, vm.uiState.value.teamRefusal?.teamName)
        assertEquals("Ada", vm.uiState.value.teamRefusal?.guestName)
    }

    @Test
    fun aTeamMemberIsSentToTeamsNotOfferedIndividualActions() = runTest {
        val vm = started(status = "PENDING_APPROVAL", teamName = "Robo Rangers")
        val actions = vm.uiState.value.actions
        assertFalse(actions.approveDecline)
        assertTrue(actions.manageInTeams)
        assertEquals("Robo Rangers", vm.uiState.value.guest?.teamName)
    }

    @Test
    fun aMemberOfADeclinedTeamCantBeReaccepted() = runTest {
        val vm = started(status = "REJECTED", teamName = "Robo Rangers")
        val actions = vm.uiState.value.actions
        assertFalse(actions.reaccept)
        assertFalse(actions.manageInTeams)
        assertTrue(actions.declinedWithTeam)
        vm.askReaccept(true)
        assertFalse(vm.uiState.value.confirmReaccept)
    }
}
