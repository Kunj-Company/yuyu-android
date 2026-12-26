package com.twilighty.yuyu.feature.judging

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.JudgingEventDto
import com.twilighty.yuyu.core.network.model.MeDto
import com.twilighty.yuyu.core.network.model.OrgRefDto
import com.twilighty.yuyu.core.network.model.UserDto
import com.twilighty.yuyu.feature.judging.events.JudgingEventsViewModel
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class JudgingEventsViewModelTest : MainDispatcherTest() {
    private fun event(id: String, status: String, start: String = "2030-05-10T17:00:00Z") =
        JudgingEventDto(OrgRefDto("makers", "Makers"), id, "Hack $id", start, null, "Asia/Kolkata", status)

    private fun me(vararg events: JudgingEventDto) = MeDto(UserDto("u1"), judging = events.toList())

    @Test
    fun listsJudgedEventsWithOpenJudgingFirst() = runTest {
        val repo = FakeMeRepository(AppResult.Success(me(event("closed", "CLOSED"), event("open", "OPEN"), event("soon", "NOT_STARTED"))))
        val vm = JudgingEventsViewModel(repo).also { it.start() }
        val state = vm.uiState.value
        assertFalse(state.loading)
        assertEquals(listOf("open", "soon", "closed"), state.events.map { it.eventId })
    }

    @Test
    fun malformedRowsAreDroppedAndCloserEventsComeFirst() {
        val now = Instant.parse("2030-05-01T00:00:00Z")
        val sorted = JudgingEventsViewModel.sorted(
            listOf(
                event("later", "OPEN", "2030-09-01T00:00:00Z"),
                event("", "OPEN"),
                JudgingEventDto(organisation = null, eventId = "orphan", judgingStatus = "OPEN"),
                event("sooner", "OPEN", "2030-05-02T00:00:00Z"),
                event("sooner", "OPEN", "2030-05-02T00:00:00Z"),
            ),
            now,
        )
        assertEquals(listOf("sooner", "later"), sorted.map { it.eventId })
    }

    @Test
    fun offlineShowsTheLastLoadedListWithAMessage() = runTest {
        val repo = FakeMeRepository(AppResult.Failure(AppError.Network()))
        repo.seed(me(event("open", "OPEN")))
        val state = JudgingEventsViewModel(repo).also { it.start() }.uiState.value
        assertEquals(listOf("open"), state.events.map { it.eventId })
        assertNull(state.error)
        assertEquals("You're offline or the server can't be reached.", state.message)
    }

    @Test
    fun offlineWithNothingLoadedIsAnError() = runTest {
        val repo = FakeMeRepository(AppResult.Failure(AppError.Network()))
        val state = JudgingEventsViewModel(repo).also { it.start() }.uiState.value
        assertEquals("You're offline or the server can't be reached.", state.error)
    }
}
