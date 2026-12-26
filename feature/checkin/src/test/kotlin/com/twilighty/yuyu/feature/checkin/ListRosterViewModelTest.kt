package com.twilighty.yuyu.feature.checkin

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ListRosterCountsDto
import com.twilighty.yuyu.core.network.model.ListRosterDto
import com.twilighty.yuyu.feature.checkin.lists.ListRosterViewModel
import com.twilighty.yuyu.feature.checkin.lists.RosterFilter
import com.twilighty.yuyu.feature.checkin.lists.RosterForce
import com.twilighty.yuyu.feature.checkin.lists.rosterSupporting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListRosterViewModelTest {
    private val main = UnconfinedTestDispatcher()
    private val repo = FakeCheckInListsRepository()
    private val connectivity = FakeConnectivity(initial = true)

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = ListRosterViewModel(
        SavedStateHandle(mapOf("orgSlug" to "civic-tech", "eventId" to "ev1", "listId" to "list1", "listName" to "Swag")),
        repo,
        connectivity,
    )

    @Test
    fun firstPageCarriesTheCountsAndMorePagesFollow() = runTest(main) {
        repo.pages["c2"] = AppResult.Success(ListRosterDto(listOf(rosterGuest("r3")), nextCursor = null))
        val vm = viewModel()
        val first = vm.uiState.value
        assertEquals(listOf("r1", "r2"), first.guests.map { it.rsvpId })
        assertEquals(ListRosterCountsDto(150, 1, 149), first.counts)
        assertTrue(first.canLoadMore)

        vm.loadMore()
        val more = vm.uiState.value
        assertEquals(listOf("r1", "r2", "r3"), more.guests.map { it.rsvpId })
        assertNull(more.nextCursor)
        assertEquals("counts stay from the first page", ListRosterCountsDto(150, 1, 149), more.counts)
        assertEquals(Triple("all", null, "c2"), repo.guestCalls.last())
    }

    @Test
    fun filtersAndSearchReloadFromTheFirstPage() = runTest(main) {
        val vm = viewModel()
        vm.setFilter(RosterFilter.NotCollected)
        assertEquals(Triple("notCollected", null, null), repo.guestCalls.last())

        vm.onQuery("ad")
        vm.onQuery("ada")
        advanceTimeBy(ListRosterViewModel.SEARCH_DEBOUNCE_MILLIS + 1)
        assertEquals(Triple("notCollected", "ada", null), repo.guestCalls.last())
        assertEquals(3, repo.guestCalls.size)
    }

    @Test
    fun checkInAndUndoFromTheRoster() = runTest(main) {
        val vm = viewModel()
        vm.checkIn("r1")
        assertEquals(listOf("list-rsvp", "list1", "r1", false), repo.checkIns.single())
        val row = vm.uiState.value.guests.first { it.rsvpId == "r1" }
        assertEquals("2031-03-06T10:00:00Z", row.listCheckedInAt)
        assertEquals(ListRosterCountsDto(150, 2, 148), vm.uiState.value.counts)
        assertEquals("Checked in to Swag", vm.uiState.value.message)

        vm.undo("r1")
        assertEquals(listOf("list1" to "r1"), repo.undos)
        assertNull(vm.uiState.value.guests.first { it.rsvpId == "r1" }.listCheckedInAt)
        assertEquals(ListRosterCountsDto(150, 1, 149), vm.uiState.value.counts)
    }

    @Test
    fun theWaitlistAsksBeforeLettingIn() = runTest(main) {
        repo.checkInResults += AppResult.Failure(AppError.NeedsForce("Guest is on the waitlist."))
        val vm = viewModel()
        vm.checkIn("r1")
        assertEquals(RosterForce("r1", "Guest r1", "Guest is on the waitlist."), vm.uiState.value.confirmForce)

        vm.confirmForce()
        assertNull(vm.uiState.value.confirmForce)
        assertEquals(listOf("list-rsvp", "list1", "r1", true), repo.checkIns.last())
    }

    @Test
    fun aRefusalIsShownAsIs() = runTest(main) {
        repo.checkInResults += AppResult.Failure(AppError.Conflict("Check this guest in at entry before marking them for Lunch."))
        val vm = viewModel()
        vm.checkIn("r1")
        assertEquals("Check this guest in at entry before marking them for Lunch.", vm.uiState.value.message)
        assertTrue(vm.uiState.value.busy.isEmpty())
    }

    @Test
    fun offlineChangesNothing() = runTest(main) {
        val vm = viewModel()
        connectivity.online.value = false
        vm.checkIn("r1")
        assertTrue(repo.checkIns.isEmpty())
        assertEquals(ListRosterViewModel.OFFLINE, vm.uiState.value.message)
    }

    @Test
    fun rowsUseTheWebsWords() {
        assertEquals("Not collected · r1@example.org", rosterSupporting(rosterGuest("r1")))
        assertEquals(
            "Not checked in at entry · r1@example.org",
            rosterSupporting(rosterGuest("r1", eligible = false).copy(entryCheckedInAt = null)),
        )
        assertEquals("Not eligible · r1@example.org", rosterSupporting(rosterGuest("r1", eligible = false)))
        assertTrue(rosterSupporting(rosterGuest("r1", inList = "2031-03-06T09:00:00Z")).startsWith("Collected "))
    }
}
