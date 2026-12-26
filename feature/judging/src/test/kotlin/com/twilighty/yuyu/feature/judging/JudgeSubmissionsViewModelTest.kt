package com.twilighty.yuyu.feature.judging

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.JudgeCountsDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import com.twilighty.yuyu.core.network.model.JudgingCriteriaDto
import com.twilighty.yuyu.feature.judging.list.JudgeFilter
import com.twilighty.yuyu.feature.judging.list.JudgeSubmissionsViewModel
import com.twilighty.yuyu.feature.judging.list.ListBlock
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
class JudgeSubmissionsViewModelTest : MainDispatcherTest() {
    private val repo = FakeJudgingRepository()

    private fun started() = JudgeSubmissionsViewModel(repo).also { it.start("civic-tech", "e1") }

    @Test
    fun firstLoadReadsTheListTheTotalsAndTheRubric() = runTest {
        val state = started().uiState.value
        assertFalse(state.loading)
        assertEquals(listOf("a", "b", "c"), state.submissions.map { it.id })
        assertEquals(ListCall("all", "", null), repo.listCalls.single())
        assertEquals(2, state.criteriaCount)
        assertEquals("OPEN", state.judgingStatus)
        assertEquals(JudgeCountsDto(3, 2, 1, 1), state.counts)
        assertTrue(state.canScore)
        assertTrue(state.showScoreNext)
        assertFalse(state.allReviewed)
    }

    @Test
    fun filtersAreSentToTheServer() = runTest {
        val vm = started()
        vm.setFilter(JudgeFilter.ToScore)
        vm.setFilter(JudgeFilter.InProgress)
        vm.setFilter(JudgeFilter.Reviewed)
        vm.setFilter(JudgeFilter.Reviewed)
        assertEquals(listOf("all", "todo", "inProgress", "reviewed"), repo.listCalls.map { it.filter })
        // The rubric is read once, not per filter.
        assertEquals(1, repo.criteriaCalls)
        assertEquals(2, JudgeFilter.ToScore.count(vm.uiState.value.counts))
    }

    @Test
    fun searchWaitsForTypingToPause() = runTest {
        val vm = started()
        vm.onQueryChange("b")
        vm.onQueryChange("bu")
        vm.onQueryChange("bus")
        advanceTimeBy(299)
        runCurrent()
        assertEquals(1, repo.listCalls.size)
        advanceTimeBy(2)
        runCurrent()
        assertEquals("bus", repo.listCalls.last().query)
        vm.onQueryChange("y".repeat(140))
        assertEquals(100, vm.uiState.value.query.length)
    }

    @Test
    fun pagingFollowsTheCursorAndDropsDuplicates() = runTest {
        repo.page = { call ->
            when (call.cursor) {
                null -> AppResult.Success(JudgeSubmissionPageDto("OPEN", listOf(project("1"), project("2")), nextCursor = "c2", counts = JudgeCountsDto(4, 4)))
                else -> AppResult.Success(JudgeSubmissionPageDto("OPEN", listOf(project("2"), project("3")), nextCursor = null, counts = JudgeCountsDto(4, 3)))
            }
        }
        val vm = started()
        assertTrue(vm.uiState.value.hasMore)
        vm.loadMore()
        assertEquals(listOf("1", "2", "3"), vm.uiState.value.submissions.map { it.id })
        assertFalse(vm.uiState.value.hasMore)
        assertEquals(3, vm.uiState.value.counts.todo)
        vm.loadMore()
        assertEquals(2, repo.listCalls.size)
    }

    @Test
    fun frozenOrEmptyRubricHidesScoreNext() = runTest {
        repo.page = { AppResult.Success(JudgeSubmissionPageDto("CLOSED", listOf(project("a")), counts = JudgeCountsDto(1, 1))) }
        repo.criteriaResult = AppResult.Success(JudgingCriteriaDto("CLOSED", Rubric))
        val closed = started().uiState.value
        assertFalse(closed.canScore)
        assertFalse(closed.showScoreNext)

        repo.page = { AppResult.Success(JudgeSubmissionPageDto("OPEN", listOf(project("a")), counts = JudgeCountsDto(1, 1))) }
        repo.criteriaResult = AppResult.Success(JudgingCriteriaDto("OPEN", emptyList()))
        val noRubric = started().uiState.value
        assertEquals(0, noRubric.criteriaCount)
        assertFalse(noRubric.showScoreNext)
    }

    @Test
    fun everyReviewSubmittedIsAllCaughtUp() = runTest {
        repo.page = { AppResult.Success(JudgeSubmissionPageDto("OPEN", listOf(project("a", "SUBMITTED", 2)), counts = JudgeCountsDto(all = 1, reviewed = 1))) }
        val state = started().uiState.value
        assertTrue(state.allReviewed)
        assertFalse(state.showScoreNext)
    }

    @Test
    fun notAJudgingEventOrNoPermissionBlocksTheList() = runTest {
        repo.page = { AppResult.Failure(AppError.NotFound()) }
        assertEquals(ListBlock.NotFound, started().uiState.value.blocked)
        repo.page = { AppResult.Failure(AppError.Forbidden()) }
        assertEquals(ListBlock.Forbidden, started().uiState.value.blocked)
    }

    @Test
    fun aFailedRefreshKeepsTheListAndSaysWhy() = runTest {
        val vm = started()
        repo.page = { AppResult.Failure(AppError.Network()) }
        vm.refresh()
        val state = vm.uiState.value
        assertEquals(3, state.submissions.size)
        assertNull(state.error)
        assertEquals("You're offline or the server can't be reached.", state.message)
    }

    @Test
    fun emptyTextFollowsTheView() = runTest {
        repo.page = { AppResult.Success(JudgeSubmissionPageDto("OPEN", emptyList(), counts = JudgeCountsDto(all = 2, reviewed = 2))) }
        val vm = started()
        vm.setFilter(JudgeFilter.ToScore)
        assertEquals("Nothing left to score. Every review is submitted.", vm.uiState.value.emptyText())
        vm.onQueryChange("zzz")
        assertEquals("No projects match that search.", vm.uiState.value.emptyText())
    }
}
