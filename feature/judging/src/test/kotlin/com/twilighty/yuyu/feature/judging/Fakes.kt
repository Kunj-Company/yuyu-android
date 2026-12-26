package com.twilighty.yuyu.feature.judging

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CachedRegistrations
import com.twilighty.yuyu.core.data.repository.JudgingRepository
import com.twilighty.yuyu.core.data.repository.MeRepository
import com.twilighty.yuyu.core.network.model.JudgeCountsDto
import com.twilighty.yuyu.core.network.model.JudgeNextDto
import com.twilighty.yuyu.core.network.model.JudgeReviewStateDto
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.JudgeScoresSavedDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDetailDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionDto
import com.twilighty.yuyu.core.network.model.JudgeSubmissionPageDto
import com.twilighty.yuyu.core.network.model.JudgingCriteriaDto
import com.twilighty.yuyu.core.network.model.JudgingCriterionDto
import com.twilighty.yuyu.core.network.model.MeDto
import com.twilighty.yuyu.core.network.model.RegistrationDto
import com.twilighty.yuyu.core.network.model.RegistrationsDto
import com.twilighty.yuyu.core.network.model.UserDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

val Rubric = listOf(
    JudgingCriterionDto("impact", "Impact", "Who does it help?", weight = 3, maxScore = 10),
    JudgingCriterionDto("execution", "Execution", "Does it work?", weight = 2, maxScore = 5),
)

fun project(id: String, status: String = "NONE", scored: Int = 0, team: String? = null) = JudgeSubmissionDto(
    id = id,
    title = "Project $id",
    summary = "Summary $id",
    entrantName = team ?: "Ada L.",
    teamName = team,
    myReview = JudgeReviewStateDto(status, scored),
)

fun detail(
    id: String = "p1",
    status: String = "OPEN",
    scores: List<JudgeScoreDto> = emptyList(),
    comment: String? = null,
    submittedAt: String? = null,
    criteria: List<JudgingCriterionDto> = Rubric,
) = JudgeSubmissionDetailDto(
    judgingStatus = status,
    criteria = criteria,
    submission = project(id, if (submittedAt != null) "SUBMITTED" else if (scores.isNotEmpty()) "DRAFT" else "NONE", scores.size),
    myScores = scores,
    myComment = comment,
    mySubmittedAt = submittedAt,
)

data class SaveCall(val submissionId: String, val scores: List<JudgeScoreDto>, val comment: String?)

data class ListCall(val filter: String, val query: String?, val cursor: String?)

class FakeJudgingRepository : JudgingRepository {
    val listCalls = mutableListOf<ListCall>()
    var page: (ListCall) -> AppResult<JudgeSubmissionPageDto> = {
        AppResult.Success(
            JudgeSubmissionPageDto(
                judgingStatus = "OPEN",
                submissions = listOf(project("a"), project("b", "DRAFT", 1), project("c", "SUBMITTED", 2)),
                counts = JudgeCountsDto(all = 3, todo = 2, inProgress = 1, reviewed = 1),
            ),
        )
    }
    var criteriaResult: AppResult<JudgingCriteriaDto> = AppResult.Success(JudgingCriteriaDto("OPEN", Rubric))
    var criteriaCalls = 0

    var details: MutableMap<String, AppResult<JudgeSubmissionDetailDto>> = mutableMapOf("p1" to AppResult.Success(detail()))
    var nextResults = ArrayDeque<AppResult<JudgeNextDto>>()
    var nextCalls = 0

    val saves = mutableListOf<SaveCall>()
    var saveResult: (SaveCall) -> AppResult<JudgeScoresSavedDto> = { call ->
        AppResult.Success(JudgeScoresSavedDto(call.scores.size, Rubric.size, JudgeReviewStateDto("DRAFT", call.scores.size)))
    }

    /** When set, saves wait for it before answering. */
    var saveGate: CompletableDeferred<Unit>? = null

    val submits = mutableListOf<SaveCall>()
    var submitResult: (SaveCall) -> AppResult<JudgeSubmissionDetailDto> = { call ->
        AppResult.Success(detail(call.submissionId, scores = call.scores, comment = call.comment, submittedAt = "2030-05-10T20:00:00Z"))
    }

    override suspend fun submissions(orgSlug: String, eventId: String, filter: String, query: String?, cursor: String?): AppResult<JudgeSubmissionPageDto> {
        val call = ListCall(filter, query, cursor)
        listCalls += call
        return page(call)
    }

    override suspend fun next(orgSlug: String, eventId: String): AppResult<JudgeNextDto> {
        nextCalls++
        return nextResults.removeFirstOrNull() ?: AppResult.Success(JudgeNextDto(next = null, remaining = 0))
    }

    override suspend fun criteria(orgSlug: String, eventId: String): AppResult<JudgingCriteriaDto> {
        criteriaCalls++
        return criteriaResult
    }

    override suspend fun submission(orgSlug: String, eventId: String, submissionId: String): AppResult<JudgeSubmissionDetailDto> =
        details[submissionId] ?: AppResult.Failure(AppError.NotFound("Not found.", "NOT_VISIBLE"))

    override suspend fun saveScores(orgSlug: String, eventId: String, submissionId: String, scores: List<JudgeScoreDto>, comment: String?): AppResult<JudgeScoresSavedDto> {
        val call = SaveCall(submissionId, scores, comment)
        saves += call
        saveGate?.await()
        return saveResult(call)
    }

    override suspend fun submitReview(orgSlug: String, eventId: String, submissionId: String, scores: List<JudgeScoreDto>, comment: String?): AppResult<JudgeSubmissionDetailDto> {
        val call = SaveCall(submissionId, scores, comment)
        submits += call
        return submitResult(call)
    }
}

class FakeMeRepository(var next: AppResult<MeDto>) : MeRepository {
    private val state = MutableStateFlow<MeDto?>(null)
    override val me: StateFlow<MeDto?> = state

    fun seed(me: MeDto) {
        state.value = me
    }

    override suspend fun refreshMe(): AppResult<MeDto> = next.also { if (it is AppResult.Success) state.value = it.data }
    override suspend fun updateName(name: String): AppResult<UserDto> = error("unused")
    override suspend fun registrations(): AppResult<RegistrationsDto> = error("unused")
    override fun cachedRegistrations(): Flow<CachedRegistrations> = emptyFlow()
    override suspend fun cachedRegistration(rsvpId: String): RegistrationDto? = null
    override suspend fun cancelRegistration(rsvpId: String): AppResult<Unit> = error("unused")
}
