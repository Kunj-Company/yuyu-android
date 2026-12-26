package com.twilighty.yuyu.core.data.repository

import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.model.JudgeNextDto
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.JudgeScoresSavedDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDetailDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import com.twilighty.yuyu.core.network.model.JudgingCriteriaDto
import com.twilighty.yuyu.core.network.model.SaveJudgeScoresRequest
import com.twilighty.yuyu.core.network.model.SubmitJudgeReviewRequest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The hackathon judge workspace (docs/MOBILE_API.md "Judging"). Stateless on
 * purpose: projects, scores and private comments are never cached on the
 * phone, so nothing outlives the screen (or the session) that loaded it.
 *
 * Refusals arrive as typed errors: `AppError.Conflict` with code
 * JUDGING_CLOSED or INCOMPLETE_SCORES, and `AppError.NotFound` (code
 * NOT_VISIBLE for a project this judge may not score).
 */
interface JudgingRepository {
    /** One page (25) of the projects this judge may score, oldest first, with totals that ignore [query]. */
    suspend fun submissions(orgSlug: String, eventId: String, filter: String, query: String?, cursor: String?): AppResult<JudgeSubmissionPageDto>

    /** "Score next project", picked on the server. */
    suspend fun next(orgSlug: String, eventId: String): AppResult<JudgeNextDto>

    suspend fun criteria(orgSlug: String, eventId: String): AppResult<JudgingCriteriaDto>

    suspend fun submission(orgSlug: String, eventId: String, submissionId: String): AppResult<JudgeSubmissionDetailDto>

    /** Saves a draft; [comment] null leaves the saved comment as it is. */
    suspend fun saveScores(
        orgSlug: String,
        eventId: String,
        submissionId: String,
        scores: List<JudgeScoreDto>,
        comment: String?,
    ): AppResult<JudgeScoresSavedDto>

    /** Saves [scores] first, then submits the review; [comment] null keeps the saved draft comment. */
    suspend fun submitReview(
        orgSlug: String,
        eventId: String,
        submissionId: String,
        scores: List<JudgeScoreDto>,
        comment: String?,
    ): AppResult<JudgeSubmissionDetailDto>
}

@Singleton
class JudgingRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
) : JudgingRepository {
    override suspend fun submissions(orgSlug: String, eventId: String, filter: String, query: String?, cursor: String?) = apiCall {
        api.judgeSubmissions(
            orgSlug,
            eventId,
            filter = filter,
            query = query?.trim()?.take(MAX_QUERY_LENGTH)?.ifEmpty { null },
            cursor = cursor,
        )
    }

    override suspend fun next(orgSlug: String, eventId: String) = apiCall { api.judgeNext(orgSlug, eventId) }

    override suspend fun criteria(orgSlug: String, eventId: String) = apiCall { api.judgingCriteria(orgSlug, eventId) }

    override suspend fun submission(orgSlug: String, eventId: String, submissionId: String) =
        apiCall { api.judgeSubmission(orgSlug, eventId, submissionId) }

    override suspend fun saveScores(
        orgSlug: String,
        eventId: String,
        submissionId: String,
        scores: List<JudgeScoreDto>,
        comment: String?,
    ) = apiCall {
        api.saveJudgeScores(orgSlug, eventId, submissionId, SaveJudgeScoresRequest(scores.take(MAX_SCORES), comment?.take(MAX_COMMENT_LENGTH)))
    }

    override suspend fun submitReview(
        orgSlug: String,
        eventId: String,
        submissionId: String,
        scores: List<JudgeScoreDto>,
        comment: String?,
    ) = apiCall {
        api.submitJudgeReview(
            orgSlug,
            eventId,
            submissionId,
            SubmitJudgeReviewRequest(scores.take(MAX_SCORES).ifEmpty { null }, comment?.take(MAX_COMMENT_LENGTH)),
        )
    }

    companion object {
        /** The server's limit on a private comment. */
        const val MAX_COMMENT_LENGTH = 2000

        /** The server's limit on a search. */
        const val MAX_QUERY_LENGTH = 100

        /** The server accepts at most 100 scores in one request. */
        private const val MAX_SCORES = 100
    }
}
