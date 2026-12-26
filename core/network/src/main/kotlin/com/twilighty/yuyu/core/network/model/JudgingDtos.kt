package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

/*
 * The hackathon judge workspace (docs/MOBILE_API.md "Judging"), on servers
 * since before contract 1.6.0. Open it when `myPermissions.judge` is true on
 * an organiser event, or for an event in `GET /me` `judging`. Refusals:
 * JUDGING_CLOSED and INCOMPLETE_SCORES (409, `AppError.Conflict` with that
 * `code`) and NOT_VISIBLE (404, `AppError.NotFound` with that `code`) for a
 * project this judge may not score; see [ApiErrorCode].
 */

/** One rubric criterion: scores run 0..[maxScore]. */
@Serializable
data class JudgingCriterionDto(
    val id: String,
    val name: String,
    val description: String = "",
    val weight: Int = 1,
    val maxScore: Int = 0,
)

/** `GET …/judging/criteria`. */
@Serializable
data class JudgingCriteriaDto(
    /** See [JudgingStatus]. */
    val judgingStatus: String,
    val criteria: List<JudgingCriterionDto> = emptyList(),
)

/** This judge's own progress on a project. */
@Serializable
data class JudgeReviewStateDto(
    /** See [MyReviewStatus]. */
    val status: String = MyReviewStatus.NONE,
    val scoredCriteria: Int = 0,
)

@Serializable
data class JudgeSubmissionLinksDto(
    val repo: String? = null,
    val demo: String? = null,
    val video: String? = null,
)

/** A project as a judge sees it: content and the entrant's display name only. */
@Serializable
data class JudgeSubmissionDto(
    val id: String,
    val title: String,
    val summary: String = "",
    val links: JudgeSubmissionLinksDto = JudgeSubmissionLinksDto(),
    /** The team's name, or a solo entrant's first name and last initial. */
    val entrantName: String,
    /** Only for a team entrant. */
    val teamName: String? = null,
    val myReview: JudgeReviewStateDto = JudgeReviewStateDto(),
)

@Serializable
data class JudgeCountsDto(
    val all: Int = 0,
    val todo: Int = 0,
    val inProgress: Int = 0,
    val reviewed: Int = 0,
)

/** `GET …/judging/submissions`: 25 a page, oldest submission first. */
@Serializable
data class JudgeSubmissionPageDto(
    val judgingStatus: String,
    val submissions: List<JudgeSubmissionDto> = emptyList(),
    val nextCursor: String? = null,
    val counts: JudgeCountsDto = JudgeCountsDto(),
)

@Serializable
data class JudgeScoreDto(val criterionId: String, val score: Int)

/** `GET …/judging/submissions/:id` and the result of submitting a review. */
@Serializable
data class JudgeSubmissionDetailDto(
    val judgingStatus: String,
    val criteria: List<JudgingCriterionDto> = emptyList(),
    val submission: JudgeSubmissionDto,
    val myScores: List<JudgeScoreDto> = emptyList(),
    /** This judge's own private comment; null before one is saved. */
    val myComment: String? = null,
    val mySubmittedAt: String? = null,
)

/** `GET …/judging/next`: [next] is null when nothing is left or judging isn't open. */
@Serializable
data class JudgeNextDto(
    val next: JudgeSubmissionDetailDto? = null,
    val remaining: Int = 0,
)

/** `PUT …/judging/submissions/:id/scores`. */
@Serializable
data class JudgeScoresSavedDto(
    val scored: Int = 0,
    val total: Int = 0,
    val myReview: JudgeReviewStateDto = JudgeReviewStateDto(),
)

/**
 * `PUT …/scores`: saves some or all scores (at most 100) and, when [comment]
 * is given, the private comment as a draft, without submitting.
 */
@Serializable
data class SaveJudgeScoresRequest(
    val scores: List<JudgeScoreDto>,
    val comment: String? = null,
)

/**
 * `POST …/review`: saves [scores] first (when given), then submits once every
 * criterion is scored (else INCOMPLETE_SCORES). A null [comment] keeps the
 * saved draft comment.
 */
@Serializable
data class SubmitJudgeReviewRequest(
    val scores: List<JudgeScoreDto>? = null,
    val comment: String? = null,
)

/** `filter` query values for `GET …/judging/submissions` (default all). */
object JudgeSubmissionFilter {
    const val ALL = "all"
    const val TODO = "todo"
    const val IN_PROGRESS = "inProgress"
    const val REVIEWED = "reviewed"
}

/** `judgingStatus` values. Strings, so a new value never crashes parsing. */
object JudgingStatus {
    const val NOT_STARTED = "NOT_STARTED"
    const val OPEN = "OPEN"
    const val CLOSED = "CLOSED"
}

/** [JudgeReviewStateDto.status] values. */
object MyReviewStatus {
    const val NONE = "NONE"
    const val DRAFT = "DRAFT"
    const val SUBMITTED = "SUBMITTED"
}
