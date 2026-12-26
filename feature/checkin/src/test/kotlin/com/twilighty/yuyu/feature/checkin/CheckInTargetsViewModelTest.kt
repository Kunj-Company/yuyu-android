package com.twilighty.yuyu.feature.checkin

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.feature.checkin.lists.CheckInTargetsViewModel
import com.twilighty.yuyu.feature.checkin.lists.ListText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CheckInTargetsViewModelTest {
    private val main = UnconfinedTestDispatcher()
    private val repo = FakeCheckInListsRepository()
    private val connectivity = FakeConnectivity(initial = true)

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = CheckInTargetsViewModel(SavedStateHandle(mapOf("orgSlug" to "civic-tech", "eventId" to "ev1")), repo, connectivity)

    @Test
    fun listsSessionsAndRoomsAreOfferedWhenTheServerHasThem() = runTest(main) {
        val state = viewModel().uiState.value
        assertTrue(state.available)
        assertEquals(listOf("list1"), state.targets.lists.map { it.id })
        assertEquals(listOf("sessionList1"), state.targets.sessions.map { it.id })
        assertEquals(listOf("track1"), state.targets.rooms.map { it.id })
    }

    @Test
    fun anOlderServerShowsNothingAndIsNotAskedForLists() = runTest(main) {
        repo.listsSupport = FeatureSupport.UNSUPPORTED
        val state = viewModel().uiState.value
        assertFalse(state.available)
        assertEquals(0, repo.listsCalls)
    }

    @Test
    fun roomsNeedTheirOwnFeature() = runTest(main) {
        repo.roomsSupport = FeatureSupport.UNKNOWN
        val state = viewModel().uiState.value
        assertTrue(state.available)
        assertTrue(state.targets.rooms.isEmpty())
    }

    @Test
    fun anEventWithoutListsOrRoomsShowsNothing() = runTest(main) {
        repo.listsResult = AppResult.Success(CheckInListsDto("2031-03-06T09:52:00Z"))
        assertFalse(viewModel().uiState.value.available)
    }

    @Test
    fun withoutCheckInAccessNothingIsShown() = runTest(main) {
        repo.listsResult = AppResult.Failure(AppError.Forbidden())
        assertFalse(viewModel().uiState.value.available)
    }

    @Test
    fun anUnknownAnswerIsAskedAgainWhenBackOnline() = runTest(main) {
        connectivity.online.value = false
        repo.listsSupport = FeatureSupport.UNKNOWN
        val vm = viewModel()
        assertFalse(vm.uiState.value.available)
        assertFalse(vm.uiState.value.online)

        repo.listsSupport = FeatureSupport.SUPPORTED
        connectivity.online.value = true
        assertTrue(vm.uiState.value.available)
        assertEquals(2, repo.supportCalls)
    }

    @Test
    fun aFailedRefreshKeepsTheLastChoices() = runTest(main) {
        val vm = viewModel()
        repo.listsResult = AppResult.Failure(AppError.Network())
        vm.refresh()
        assertTrue(vm.uiState.value.available)
        assertEquals(AppError.Network().message, vm.uiState.value.error)
    }

    @Test
    fun listDetailsReadPlainly() {
        val session = listDto("s", "Keynote", session = true)
        assertTrue(ListText.listDetails(session).startsWith("Main Hall · "))
        assertEquals("Thu 6 Mar", ListText.day("2031-03-06"))
        assertEquals("Only after entry check-in", ListText.listDetails(listDto().copy(requiresEntryCheckIn = true)))
        assertEquals("42 / 120", ListText.collected(listDto()))
        assertEquals("Now: Opening keynote", ListText.roomNow(roomDto()))
        assertTrue(ListText.roomNow(roomDto(current = null, next = roomSession(title = "Lunch"))).startsWith("Nothing open now · Next: Lunch at "))
    }
}
