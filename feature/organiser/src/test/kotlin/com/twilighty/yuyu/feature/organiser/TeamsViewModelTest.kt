package com.twilighty.yuyu.feature.organiser

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.TeamPageDto
import com.twilighty.yuyu.feature.organiser.teams.TeamAction
import com.twilighty.yuyu.feature.organiser.teams.TeamFilter
import com.twilighty.yuyu.feature.organiser.teams.TeamsViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TeamsViewModelTest : MainDispatcherTest() {
    private val teams = FakeTeamsRepository()

    private fun started(): TeamsViewModel = TeamsViewModel(teams).also { it.start("civic-tech", "e1") }

    private fun TeamsViewModel.team(id: String) = uiState.value.teams.first { it.id == id }

    @Test
    fun loadsFirstPageWithWholeEventCounts() = runTest {
        val vm = started()
        val state = vm.uiState.value
        assertFalse(state.loading)
        assertEquals(listOf("p", "w", "c"), state.teams.map { it.id })
        assertEquals(3, state.counts?.all)
        assertEquals(1, TeamFilter.Pending.count(state.counts!!))
        assertEquals("ALL", teams.queries.single().status)
        assertNull(teams.queries.single().search)
    }

    @Test
    fun doesNothingBeforeStart() = runTest {
        val vm = TeamsViewModel(teams)
        vm.refresh()
        vm.retry()
        assertTrue(teams.queries.isEmpty())
    }

    @Test
    fun filtersAreSentWithTheServersValues() = runTest {
        val vm = started()
        TeamFilter.entries.drop(1).forEach(vm::setFilter)
        assertEquals(
            listOf("ALL", "CONFIRMED", "WAITLISTED", "PENDING_APPROVAL", "REJECTED", "INCOMPLETE", "LOOKING"),
            teams.queries.map { it.status },
        )
        assertTrue(vm.uiState.value.filtersActive)
    }

    @Test
    fun searchIsDebouncedAndTrimmed() = runTest {
        val vm = started()
        vm.onQueryChange("ro")
        vm.onQueryChange("robo ")
        advanceTimeBy(299)
        runCurrent()
        assertEquals(1, teams.queries.size)
        advanceTimeBy(2)
        runCurrent()
        assertEquals("robo", teams.queries.last().search)
    }

    @Test
    fun pagingFollowsTheCursorAndSkipsDuplicates() = runTest {
        teams.pages = { q ->
            when (q.cursor) {
                null -> AppResult.Success(TeamPageDto(listOf(team("a"), team("b")), nextCursor = "c1"))
                "c1" -> AppResult.Success(TeamPageDto(listOf(team("b"), team("c")), nextCursor = null))
                else -> error("unexpected cursor")
            }
        }
        val vm = started()
        assertTrue(vm.uiState.value.hasMore)
        vm.loadMore()
        assertEquals(listOf("a", "b", "c"), vm.uiState.value.teams.map { it.id })
        assertFalse(vm.uiState.value.hasMore)
        vm.loadMore()
        assertEquals(2, teams.queries.size)
    }

    @Test
    fun forbiddenShowsThePermissionStateNotAnError() = runTest {
        teams.pages = { AppResult.Failure(AppError.Forbidden("You do not have permission to manage attendees.")) }
        val vm = started()
        val state = vm.uiState.value
        assertTrue(state.forbidden)
        assertNull(state.error)
        assertTrue(state.teams.isEmpty())
    }

    @Test
    fun offlineShowsAnErrorAndRetryRecovers() = runTest {
        teams.pages = { AppResult.Failure(AppError.Network()) }
        val vm = started()
        assertEquals(AppError.Network().message, vm.uiState.value.error)
        teams.pages = { AppResult.Success(TeamPageDto(listOf(team("a")))) }
        vm.retry()
        assertNull(vm.uiState.value.error)
        assertEquals(1, vm.uiState.value.teams.size)
    }

    @Test
    fun approvingAsksFirstThenUpdatesTheTeamAndCounts() = runTest {
        val vm = started()
        vm.ask(vm.team("p"), TeamAction.Approve)
        assertEquals(TeamAction.Approve, vm.uiState.value.confirm?.action)
        assertTrue(teams.calls.isEmpty())

        vm.confirmAction()
        assertEquals(listOf("approve:p"), teams.calls)
        assertEquals("CONFIRMED", vm.team("p").status)
        val counts = vm.uiState.value.counts!!
        assertEquals(0, counts.pendingApproval)
        assertEquals(2, counts.confirmed)
        assertEquals(3, counts.all)
        assertEquals("Team p approved", vm.uiState.value.message)
        assertNull(vm.uiState.value.confirm)
    }

    @Test
    fun dismissingTheConfirmationChangesNothing() = runTest {
        val vm = started()
        vm.ask(vm.team("w"), TeamAction.Decline)
        vm.dismissConfirm()
        vm.confirmAction()
        assertTrue(teams.calls.isEmpty())
    }

    @Test
    fun onlyActionsTheTeamsStatusAllowsCanBeAsked() = runTest {
        val vm = started()
        vm.ask(vm.team("c"), TeamAction.Decline)
        vm.ask(vm.team("p"), TeamAction.Promote)
        vm.ask(vm.team("w"), TeamAction.Approve)
        assertNull(vm.uiState.value.confirm)
        vm.ask(vm.team("w"), TeamAction.Promote)
        vm.confirmAction()
        assertEquals(listOf("promote:w"), teams.calls)
        assertEquals("Team w has a place", vm.uiState.value.message)
    }

    @Test
    fun anIncompleteTeamExplainsInsteadOfAsking() = runTest {
        teams.pages = { AppResult.Success(TeamPageDto(listOf(team("i", incomplete = true, size = 1, minSize = 3)))) }
        val vm = started()
        vm.ask(vm.team("i"), TeamAction.Approve)
        assertNull(vm.uiState.value.confirm)
        assertEquals("Can't be approved yet: this team needs at least 3 people.", vm.uiState.value.message)
        // Declining an incomplete team is still allowed.
        vm.ask(vm.team("i"), TeamAction.Decline)
        assertEquals(TeamAction.Decline, vm.uiState.value.confirm?.action)
    }

    @Test
    fun teamIncompleteFromTheServerKeepsItsMessage() = runTest {
        val serverText = "This team is incomplete (1 of at least 3 members), so it can't be approved yet."
        teams.actionResult = { _, _ -> AppResult.Failure(AppError.Conflict(serverText, ApiErrorCode.TEAM_INCOMPLETE)) }
        val vm = started()
        vm.ask(vm.team("p"), TeamAction.Approve)
        vm.confirmAction()
        assertEquals(serverText, vm.uiState.value.message)
        assertEquals("PENDING_APPROVAL", vm.team("p").status)
        assertTrue(vm.uiState.value.busyIds.isEmpty())
        assertEquals(1, teams.queries.size)
    }

    @Test
    fun capacityFullSaysWhatToDoNext() = runTest {
        teams.actionResult = { _, _ -> AppResult.Failure(AppError.Conflict("Event is still at capacity.", ApiErrorCode.CAPACITY_FULL)) }
        val vm = started()
        vm.ask(vm.team("w"), TeamAction.Promote)
        vm.confirmAction()
        assertEquals(
            "The event is full, so Team w can't have a place yet. Free a place first, or raise the capacity on the website.",
            vm.uiState.value.message,
        )
        assertEquals("WAITLISTED", vm.team("w").status)
    }

    @Test
    fun aPlainConflictShowsTheServerMessageAndRefreshes() = runTest {
        teams.actionResult = { _, _ -> AppResult.Failure(AppError.Conflict("This team was changed by another organiser.")) }
        val vm = started()
        vm.ask(vm.team("p"), TeamAction.Decline)
        vm.confirmAction()
        assertEquals("This team was changed by another organiser. The list has been refreshed.", vm.uiState.value.message)
        assertEquals(2, teams.queries.size)
    }

    @Test
    fun showTeamResetsTheFilterAndSearchesByName() = runTest {
        val vm = started()
        vm.setFilter(TeamFilter.Declined)
        vm.showTeam("Robo Rangers")
        val state = vm.uiState.value
        assertEquals(TeamFilter.All, state.filter)
        assertEquals("Robo Rangers", state.query)
        assertEquals("ALL", teams.queries.last().status)
        assertEquals("Robo Rangers", teams.queries.last().search)
    }

    @Test
    fun aMemberCheckedInElsewhereShowsOnTheirTeam() = runTest {
        val vm = started()
        assertFalse(vm.team("p").members.first().checkedIn)
        vm.onMemberUpdated(guest("p-1", checkedInAt = "2030-05-10T17:05:00Z"))
        assertTrue(vm.team("p").members.first().checkedIn)
    }
}
