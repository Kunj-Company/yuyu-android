package com.twilighty.yuyu.feature.checkin

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.core.network.model.ListGuestDto
import com.twilighty.yuyu.feature.checkin.lists.ListCheckInFlow
import com.twilighty.yuyu.feature.checkin.lists.ListDeskViewModel
import com.twilighty.yuyu.feature.checkin.lists.ListSheetState
import com.twilighty.yuyu.feature.checkin.scanner.ScannerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListDeskViewModelTest {
    private val main = UnconfinedTestDispatcher()
    private val repo = FakeCheckInListsRepository()
    private val entry = FakeCheckInRepository()
    private val connectivity = FakeConnectivity(initial = true)
    private val code = "https://yuyu.example/ticket/tkABCDEFGH123"

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(listId: String = "list1") = ListDeskViewModel(
        SavedStateHandle(mapOf("orgSlug" to "civic-tech", "eventId" to "ev1", "listId" to listId, "listName" to "Swag")),
        repo,
        connectivity,
    )

    @Test
    fun headerShowsCollectedAndFollowsCheckIns() = runTest(main) {
        val vm = viewModel()
        assertEquals(42, vm.uiState.value.list?.collected)
        assertEquals(120, vm.uiState.value.list?.eligible)

        vm.onScanned(code)
        assertTrue(vm.uiState.value.sheet is ListSheetState.Done)
        assertEquals(listOf("list-code", "list1", code, false), repo.checkIns.single())
        assertEquals(43, vm.uiState.value.list?.collected)

        vm.undo()
        assertEquals(listOf("list1" to "r1"), repo.undos)
        assertEquals(42, vm.uiState.value.list?.collected)
    }

    @Test
    fun notRegisteredIsShownLikeAtEntry() = runTest(main) {
        repo.checkInResults += AppResult.Failure(AppError.Conflict("This pass isn't registered for this event.", ApiErrorCode.NOT_REGISTERED))
        val vm = viewModel()
        vm.submitCode("PASS-123")
        assertEquals(ListSheetState.Blocked("Can't check in", "This pass isn't registered for this event."), vm.uiState.value.sheet)
    }

    @Test
    fun offlineScansNeverReachTheServerOrTheEntryQueue() = runTest(main) {
        connectivity.online.value = false
        val vm = viewModel()
        assertEquals(false, vm.uiState.value.online)
        vm.onScanned(code)
        assertEquals(ListCheckInFlow.OFFLINE_TITLE, (vm.uiState.value.sheet as ListSheetState.Blocked).title)
        assertTrue(repo.checkIns.isEmpty())
        // The list desk has no access to the entry queue at all; nothing appears there.
        assertTrue(entry.pending.value.isEmpty() && entry.recorded.isEmpty())
    }

    @Test
    fun searchingAListAndPickingAGuestChecksThemIn() = runTest(main) {
        repo.lookupResult = AppResult.Success(listOf(ListGuestDto("r7", "Grace Hopper", "grace@example.org", "CONFIRMED", null, "2031-03-06T09:59:00Z")))
        val vm = viewModel()
        vm.onLookupQuery("grace")
        advanceTimeBy(301)
        assertEquals(listOf("grace"), repo.lookups)
        val row = vm.uiState.value.lookup.results.single()
        assertEquals("r7", row.rsvpId)
        assertEquals("in the list", "2031-03-06T09:59:00Z", row.checkedInAt)

        vm.checkInGuest("r7")
        assertEquals(listOf("list-rsvp", "list1", "r7", false), repo.checkIns.single())
    }

    @Test
    fun anArchivedListSaysSo() = runTest(main) {
        repo.listsResult = AppResult.Success(CheckInListsDto("2031-03-06T09:52:00Z"))
        val vm = viewModel()
        assertTrue(vm.uiState.value.listGone)
        assertEquals("Swag", vm.uiState.value.title)
    }

    @Test
    fun forbiddenShowsNoAccess() = runTest(main) {
        repo.listsResult = AppResult.Failure(AppError.Forbidden())
        val vm = viewModel()
        assertEquals(ScannerViewModel.NO_ACCESS, vm.uiState.value.noAccessMessage)
    }

    @Test
    fun comingBackOnlineRefreshesTheHeader() = runTest(main) {
        connectivity.online.value = false
        val vm = viewModel()
        val before = repo.listsCalls
        connectivity.online.value = true
        assertEquals(before + 1, repo.listsCalls)
        assertEquals(true, vm.uiState.value.online)
    }
}
