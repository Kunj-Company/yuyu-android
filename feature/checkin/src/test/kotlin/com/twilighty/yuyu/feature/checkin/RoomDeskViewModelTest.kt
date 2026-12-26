package com.twilighty.yuyu.feature.checkin

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.CheckInListsDto
import com.twilighty.yuyu.feature.checkin.lists.ListSheetState
import com.twilighty.yuyu.feature.checkin.lists.RoomDeskViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
class RoomDeskViewModelTest {
    private val main = UnconfinedTestDispatcher()
    private val repo = FakeCheckInListsRepository()
    private val connectivity = FakeConnectivity(initial = true)

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = RoomDeskViewModel(
        SavedStateHandle(mapOf("orgSlug" to "civic-tech", "eventId" to "ev1", "trackId" to "track1", "roomName" to "Main Hall")),
        repo,
        connectivity,
    )

    @Test
    fun showsNowAndNextFromTheServer() = runTest(main) {
        val vm = viewModel()
        val state = vm.uiState.value
        assertEquals("Opening keynote", state.room?.current?.title)
        assertEquals("sessionList1", state.currentList?.id)
        assertEquals("2031-03-06T09:52:00Z", state.generatedAt)
    }

    @Test
    fun scansGoToTheRoomAndUndoToTheSessionsList() = runTest(main) {
        val vm = viewModel()
        vm.onScanned("tk-room")
        val done = vm.uiState.value.sheet as ListSheetState.Done
        assertEquals("Opening keynote", done.result.sessionTitle)
        assertEquals(listOf("room-code", "track1", "tk-room", false), repo.checkIns.single())
        assertEquals(11, vm.uiState.value.currentList?.collected)

        vm.undo()
        assertEquals(listOf("sessionList1" to "r1"), repo.undos)
        assertEquals(10, vm.uiState.value.currentList?.collected)
    }

    @Test
    fun nothingOpenShowsTheServersMessage() = runTest(main) {
        val message = "Nothing is open in Main Hall right now. Next: Building with sensors at 10:05."
        repo.checkInResults += AppResult.Failure(AppError.Conflict(message, ApiErrorCode.NO_SESSION))
        val vm = viewModel()
        vm.submitCode("tk-room")
        assertEquals(ListSheetState.Blocked("Nothing open in this room", message), vm.uiState.value.sheet)
    }

    @Test
    fun aSessionTheScreenDidntShowMakesItReadTheRoomAgain() = runTest(main) {
        val vm = viewModel()
        val before = repo.listsCalls
        repo.checkInResults += AppResult.Success(listResult("otherList", "Building with sensors", session = "Building with sensors"))
        vm.onScanned("tk-room")
        assertEquals(before + 1, repo.listsCalls)
    }

    @Test
    fun refreshesAboutOnceAMinuteWhileShown() = runTest(main) {
        val vm = viewModel()
        val before = repo.listsCalls
        val poll = backgroundScope.launch { vm.pollRoom() }
        assertEquals(before + 1, repo.listsCalls)
        advanceTimeBy(RoomDeskViewModel.REFRESH_INTERVAL_MILLIS + 1)
        assertEquals(before + 2, repo.listsCalls)
        poll.cancel()
    }

    @Test
    fun aRoomWithoutSessionsAnyMoreSaysSo() = runTest(main) {
        repo.listsResult = AppResult.Success(CheckInListsDto("2031-03-06T09:52:00Z"))
        val vm = viewModel()
        assertTrue(vm.uiState.value.roomGone)
        assertNull(vm.uiState.value.currentList)
    }
}
