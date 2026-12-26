package com.twilighty.yuyu.core.data

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.JudgingRepositoryImpl
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.JudgeScoresSavedDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import com.twilighty.yuyu.core.network.model.SaveJudgeScoresRequest
import com.twilighty.yuyu.core.network.model.SubmitJudgeReviewRequest
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JudgingRepositoryTest {
    /** Calls the repository made, by method name with their arguments (the trailing continuation dropped). */
    private val calls = mutableListOf<Pair<String, List<Any?>>>()
    private var answer: (String) -> Any = { ApiEnvelope(ok = true, data = JudgeSubmissionPageDto(judgingStatus = "OPEN")) }

    // A suspend function answered without suspending: the proxy returns the value directly.
    private val api = Proxy.newProxyInstance(YuyuMobileApi::class.java.classLoader, arrayOf(YuyuMobileApi::class.java)) { _, method, args ->
        calls += method.name to args.orEmpty().dropLast(1)
        answer(method.name)
    } as YuyuMobileApi

    private val repository = JudgingRepositoryImpl(api)

    @Test
    fun searchIsTrimmedCappedAndOmittedWhenBlank() = runTest {
        repository.submissions("o", "e", "todo", "  bus  ", cursor = "c1")
        repository.submissions("o", "e", "all", "   ", cursor = null)
        repository.submissions("o", "e", "all", "x".repeat(150), cursor = null)
        assertEquals(listOf("o", "e", "todo", "bus", "c1"), calls[0].second)
        assertNull(calls[1].second[3])
        assertEquals(100, (calls[2].second[3] as String).length)
    }

    @Test
    fun saveSendsScoresAndOnlyAChangedComment() = runTest {
        answer = { ApiEnvelope(ok = true, data = JudgeScoresSavedDto(scored = 1, total = 2)) }
        val result = repository.saveScores("o", "e", "p1", listOf(JudgeScoreDto("c1", 3)), comment = null)
        assertTrue(result is AppResult.Success)
        val body = calls.single().second[3] as SaveJudgeScoresRequest
        assertEquals(listOf(JudgeScoreDto("c1", 3)), body.scores)
        assertNull(body.comment)
        repository.saveScores("o", "e", "p1", emptyList(), comment = "y".repeat(2500))
        assertEquals(2000, (calls.last().second[3] as SaveJudgeScoresRequest).comment?.length)
    }

    @Test
    fun submitLeavesOutEmptyScores() = runTest {
        answer = { ApiEnvelope<Unit>(ok = false, error = error(ApiErrorCode.INCOMPLETE_SCORES, "Score every criterion before submitting your review.")) }
        val result = repository.submitReview("o", "e", "p1", emptyList(), comment = "Nice")
        val body = calls.single().second[3] as SubmitJudgeReviewRequest
        assertNull(body.scores)
        assertEquals("Nice", body.comment)
        val error = (result as AppResult.Failure).error as AppError.Conflict
        assertEquals(ApiErrorCode.INCOMPLETE_SCORES, error.code)
        assertEquals("Score every criterion before submitting your review.", error.message)
    }

    @Test
    fun refusalsKeepTheirCodes() = runTest {
        answer = { ApiEnvelope<Unit>(ok = false, error = error(ApiErrorCode.JUDGING_CLOSED, "Judging is not open.")) }
        val closed = repository.saveScores("o", "e", "p1", listOf(JudgeScoreDto("c1", 1)), null) as AppResult.Failure
        assertEquals(ApiErrorCode.JUDGING_CLOSED, (closed.error as AppError.Conflict).code)

        answer = { ApiEnvelope<Unit>(ok = false, error = error(ApiErrorCode.NOT_VISIBLE, "Not found.")) }
        val hidden = repository.submission("o", "e", "p1") as AppResult.Failure
        assertEquals(ApiErrorCode.NOT_VISIBLE, (hidden.error as AppError.NotFound).code)
    }

    private fun error(code: String, message: String) = buildJsonObject {
        put("code", code)
        put("message", message)
    }
}
