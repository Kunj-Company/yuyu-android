package com.twilighty.yuyu.feature.judging.scoring

import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.core.network.model.JudgingCriterionDto

/**
 * The judge's scores for one project against the rubric (pure, so it is unit
 * tested). Only whole numbers in 0..maxScore for criteria still in the rubric
 * are kept; the server re-validates every score.
 */
data class ScoreSheet(
    val criteria: List<JudgingCriterionDto>,
    val scores: Map<String, Int> = emptyMap(),
) {
    val scoredCount: Int get() = criteria.count { it.id in scores }

    /** Every criterion has a score, so the review can be submitted. */
    val complete: Boolean get() = criteria.isNotEmpty() && scoredCount == criteria.size

    /** Criteria still without a score, in rubric order. */
    val unscored: List<JudgingCriterionDto> get() = criteria.filter { it.id !in scores }

    val total: Int get() = criteria.sumOf { scores[it.id] ?: 0 }

    val maxTotal: Int get() = criteria.sumOf { it.maxScore.coerceAtLeast(0) }

    /** Entered scores to send, in rubric order. */
    fun toDtos(): List<JudgeScoreDto> = criteria.mapNotNull { c -> scores[c.id]?.let { JudgeScoreDto(c.id, it) } }

    /** Sets [criterionId] to [score], ignoring unknown criteria and out-of-range values. */
    fun with(criterionId: String, score: Int): ScoreSheet {
        val criterion = criteria.firstOrNull { it.id == criterionId } ?: return this
        if (score !in 0..criterion.maxScore) return this
        return copy(scores = scores + (criterionId to score))
    }

    companion object {
        fun from(criteria: List<JudgingCriterionDto>, myScores: List<JudgeScoreDto>): ScoreSheet {
            val max = criteria.associate { it.id to it.maxScore }
            val valid = myScores.filter { s -> max[s.criterionId]?.let { s.score in 0..it } == true }
            return ScoreSheet(criteria, valid.associate { it.criterionId to it.score })
        }
    }
}
