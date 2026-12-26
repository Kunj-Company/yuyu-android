package com.twilighty.yuyu.feature.judging

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.JudgeNextDto
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.JudgingCriteriaDto
import com.twilighty.yuyu.feature.judging.scoring.NothingToScore
import com.twilighty.yuyu.feature.judging.scoring.SaveState
import com.twilighty.yuyu.feature.judging.scoring.ScoringViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScoringViewModelTest : MainDispatcherTest() {
    private val repo = FakeJudgingRepository()

    private fun vm(submissionId: String? = "p1") =
        ScoringViewModel(repo, CoroutineScope(SupervisorJob() + dispatcher)).also { it.start("civic-tech", "e1", submissionId) }

    private fun TestScope.passAutosaveDelay() {
        advanceTimeBy(801)
        runCurrent()
    }

    @Test
    fun loadsTheProjectWithOnlyValidSavedScores() = runTest {
        repo.details["p1"] = AppResult.Success(
            detail(scores = listOf(JudgeScoreDto("impact", 8), JudgeScoreDto("gone", 3), JudgeScoreDto("execution", 9)), comment = "Strong"),
        )
        val state = vm().uiState.value
        assertFalse(state.loading)
        assertEquals(mapOf("impact" to 8), state.sheet.scores)
        assertEquals("Strong", state.comment)
        assertEquals(8, state.sheet.total)
        assertEquals(15, state.sheet.maxTotal)
        assertEquals(SaveState.Idle, state.save)
        assertFalse(state.readOnly)
    }

    @Test
    fun changesAutosaveOnceTappingPauses() = runTest {
        val vm = vm()
        vm.setScore("impact", 4)
        vm.setScore("impact", 6)
        assertEquals(SaveState.Pending, vm.uiState.value.save)
        advanceTimeBy(799)
        runCurrent()
        assertTrue(repo.saves.isEmpty())
        passAutosaveDelay()
        // One save with the latest value; the untouched comment isn't sent.
        assertEquals(listOf(SaveCall("p1", listOf(JudgeScoreDto("impact", 6)), null)), repo.saves)
        assertEquals(SaveState.Saved, vm.uiState.value.save)
        assertEquals("DRAFT", vm.uiState.value.detail?.submission?.myReview?.status)
    }

    @Test
    fun commentIsSentOnlyWhenItChangedAndCappedAt2000() = runTest {
        val vm = vm()
        vm.setComment("x".repeat(2100))
        assertEquals(2000, vm.uiState.value.comment.length)
        passAutosaveDelay()
        assertEquals(2000, repo.saves.single().comment?.length)
        vm.setScore("execution", 3)
        passAutosaveDelay()
        assertNull(repo.saves.last().comment)
        assertEquals(listOf(JudgeScoreDto("execution", 3)), repo.saves.last().scores)
    }

    @Test
    fun aChangeDuringASaveIsSavedAfterIt() = runTest {
        val gate = CompletableDeferred<Unit>()
        repo.saveGate = gate
        val vm = vm()
        vm.setScore("impact", 5)
        passAutosaveDelay()
        assertEquals(SaveState.Saving, vm.uiState.value.save)
        vm.setScore("execution", 2)
        passAutosaveDelay()
        // The second save waits for the first.
        assertEquals(1, repo.saves.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, repo.saves.size)
        assertEquals(listOf(JudgeScoreDto("impact", 5), JudgeScoreDto("execution", 2)), repo.saves.last().scores)
        assertEquals(SaveState.Saved, vm.uiState.value.save)
    }

    @Test
    fun offlineSaveKeepsChangesAndRetries() = runTest {
        repo.saveResult = { AppResult.Failure(AppError.Network()) }
        val vm = vm()
        vm.setScore("impact", 7)
        passAutosaveDelay()
        val failed = vm.uiState.value.save as SaveState.Failed
        assertTrue(failed.offline)
        assertEquals(7, vm.uiState.value.sheet.scores["impact"])
        assertTrue(vm.uiState.value.hasUnsavedChanges)

        repo.saveResult = { AppResult.Success(com.twilighty.yuyu.core.network.model.JudgeScoresSavedDto(1, 2)) }
        vm.retrySave()
        runCurrent()
        assertEquals(2, repo.saves.size)
        assertEquals(SaveState.Saved, vm.uiState.value.save)
    }

    @Test
    fun leavingWithAFailedSaveAsksFirst() = runTest {
        repo.saveResult = { AppResult.Failure(AppError.Network()) }
        val vm = vm()
        vm.setScore("impact", 7)
        passAutosaveDelay()
        assertFalse(vm.onLeave())
        assertTrue(vm.uiState.value.confirmLeave)
        vm.discardChanges()
        assertFalse(vm.uiState.value.confirmLeave)
    }

    @Test
    fun judgingClosedFreezesTheScores() = runTest {
        repo.saveResult = { AppResult.Failure(AppError.Conflict("Judging is not open.", ApiErrorCode.JUDGING_CLOSED)) }
        val vm = vm()
        vm.setScore("impact", 7)
        passAutosaveDelay()
        val state = vm.uiState.value
        assertTrue(state.readOnly)
        assertEquals("Judging is not open.", state.frozenMessage)
        assertEquals(SaveState.Idle, state.save)
        vm.setScore("impact", 2)
        assertEquals(7, vm.uiState.value.sheet.scores["impact"])
    }

    @Test
    fun scoresAreReadOnlyUnlessJudgingIsOpen() = runTest {
        repo.details["p1"] = AppResult.Success(detail(status = "NOT_STARTED"))
        val vm = vm()
        assertTrue(vm.uiState.value.readOnly)
        vm.setScore("impact", 3)
        vm.setComment("hi")
        vm.submit()
        passAutosaveDelay()
        assertTrue(vm.uiState.value.sheet.scores.isEmpty())
        assertTrue(repo.saves.isEmpty() && repo.submits.isEmpty())
    }

    @Test
    fun aProjectThisJudgeMayNotScoreIsNotFound() = runTest {
        val vm = vm("hidden")
        assertTrue(vm.uiState.value.notFound)
        assertNull(vm.uiState.value.detail)
    }

    @Test
    fun submittingTooEarlyPointsAtTheUnscoredCriteria() = runTest {
        val vm = vm()
        vm.setScore("impact", 5)
        vm.submit()
        val state = vm.uiState.value
        assertTrue(repo.submits.isEmpty())
        assertTrue(state.showUnscored)
        assertEquals("execution", state.scrollToCriterion)
        assertEquals(listOf("execution"), state.sheet.unscored.map { it.id })
    }

    @Test
    fun serverIncompleteScoresPointsAtUnscoredCriteria() = runTest {
        repo.submitResult = { AppResult.Failure(AppError.Conflict("Score every criterion before submitting your review.", ApiErrorCode.INCOMPLETE_SCORES)) }
        // The rubric grew on the server meanwhile.
        val grown = Rubric + com.twilighty.yuyu.core.network.model.JudgingCriterionDto("design", "Design", maxScore = 5)
        val vm = vm()
        vm.setScore("impact", 5)
        vm.setScore("execution", 4)
        repo.details["p1"] = AppResult.Success(detail(scores = listOf(JudgeScoreDto("impact", 5), JudgeScoreDto("execution", 4)), criteria = grown))
        vm.submit()
        runCurrent()
        val state = vm.uiState.value
        assertFalse(state.submitting)
        assertTrue(state.showUnscored)
        assertEquals("design", state.scrollToCriterion)
        assertEquals("Score every criterion before submitting your review.", state.message)
    }

    @Test
    fun submittingSendsEveryScoreAndOpensTheNextProject() = runTest {
        repo.details["p1"] = AppResult.Success(detail(comment = "Good"))
        repo.nextResults.addLast(AppResult.Success(JudgeNextDto(detail("p2"), remaining = 4)))
        val vm = vm()
        vm.setScore("impact", 9)
        vm.setScore("execution", 5)
        vm.submit()
        runCurrent()
        assertEquals(listOf(SaveCall("p1", listOf(JudgeScoreDto("impact", 9), JudgeScoreDto("execution", 5)), "Good")), repo.submits)
        // The pending autosave was folded into the submit.
        passAutosaveDelay()
        assertTrue(repo.saves.isEmpty())
        val state = vm.uiState.value
        assertEquals("p2", state.detail?.submission?.id)
        assertEquals(4, state.remaining)
        assertTrue(state.sheet.scores.isEmpty())
        assertEquals("Review submitted. Next up: “Project p2” (4 left to score).", state.message)
    }

    @Test
    fun submittingTheLastProjectSaysAllCaughtUp() = runTest {
        val vm = vm()
        vm.setScore("impact", 9)
        vm.setScore("execution", 5)
        vm.submit()
        runCurrent()
        assertTrue(vm.uiState.value.allDone)
        assertEquals("Review submitted. You've reviewed every project you can score.", vm.uiState.value.message)
    }

    @Test
    fun aSubmittedReviewChangesOnlyWithUpdateReview() = runTest {
        repo.details["p1"] = AppResult.Success(
            detail(scores = listOf(JudgeScoreDto("impact", 9), JudgeScoreDto("execution", 5)), submittedAt = "2030-05-10T20:00:00Z"),
        )
        val vm = vm()
        assertTrue(vm.uiState.value.submitted)
        vm.setScore("impact", 6)
        passAutosaveDelay()
        assertTrue(repo.saves.isEmpty())
        assertEquals(SaveState.Unsaved, vm.uiState.value.save)
        assertFalse(vm.onLeave())

        vm.dismissLeave()
        vm.submit()
        runCurrent()
        assertEquals(6, repo.submits.single().scores.first { it.criterionId == "impact" }.score)
        assertEquals("Review updated.", vm.uiState.value.message)
        assertEquals(SaveState.Saved, vm.uiState.value.save)
        // No move to another project after an update.
        assertEquals(0, repo.nextCalls)
        assertTrue(vm.onLeave())
    }

    @Test
    fun offlineSubmitKeepsTheReviewOnScreen() = runTest {
        repo.submitResult = { AppResult.Failure(AppError.Network()) }
        val vm = vm()
        vm.setScore("impact", 9)
        vm.setScore("execution", 5)
        vm.submit()
        runCurrent()
        val state = vm.uiState.value
        assertFalse(state.submitting)
        assertFalse(state.submitted)
        assertTrue(state.save is SaveState.Failed)
        assertEquals("You're offline. Submit again when you're back online.", state.message)
    }

    @Test
    fun scoreNextOpensTheServersPick() = runTest {
        repo.nextResults.addLast(AppResult.Success(JudgeNextDto(detail("p7"), remaining = 3)))
        val state = vm(submissionId = null).uiState.value
        assertEquals("p7", state.detail?.submission?.id)
        assertEquals(3, state.remaining)
    }

    @Test
    fun scoreNextWithNothingLeftSaysWhy() = runTest {
        val open = vm(submissionId = null).uiState.value
        assertEquals(NothingToScore(judgingOpen = true), open.nothingToScore)

        repo.criteriaResult = AppResult.Success(JudgingCriteriaDto("CLOSED", Rubric))
        val closed = vm(submissionId = null).uiState.value
        assertEquals(NothingToScore(judgingOpen = false), closed.nothingToScore)
    }

    @Test
    fun loadErrorsOfferARetry() = runTest {
        repo.details["p1"] = AppResult.Failure(AppError.Network())
        val vm = vm()
        assertEquals("You're offline or the server can't be reached.", vm.uiState.value.error)
        repo.details["p1"] = AppResult.Success(detail())
        vm.retry()
        assertNull(vm.uiState.value.error)
        assertEquals("p1", vm.uiState.value.detail?.submission?.id)
    }
}
