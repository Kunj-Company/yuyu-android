package com.twilighty.yuyu.feature.judging

import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.network.model.JudgeReviewStateDto
import com.twilighty.yuyu.core.network.model.JudgeScoreDto
import com.twilighty.yuyu.feature.judging.common.judgingStatusNotice
import com.twilighty.yuyu.feature.judging.common.linkHost
import com.twilighty.yuyu.feature.judging.common.reviewChip
import com.twilighty.yuyu.feature.judging.common.scoreNextMessage
import com.twilighty.yuyu.feature.judging.scoring.ScoreSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreSheetTest {
    @Test
    fun keepsOnlyWholeScoresInRangeForCurrentCriteria() {
        val sheet = ScoreSheet.from(Rubric, listOf(JudgeScoreDto("impact", 11), JudgeScoreDto("execution", 5), JudgeScoreDto("old", 1)))
        assertEquals(mapOf("execution" to 5), sheet.scores)
        assertEquals(1, sheet.scoredCount)
        assertEquals(listOf("impact"), sheet.unscored.map { it.id })
        assertFalse(sheet.complete)
    }

    @Test
    fun withIgnoresUnknownCriteriaAndOutOfRangeScores() {
        val sheet = ScoreSheet(Rubric)
        assertEquals(sheet, sheet.with("nope", 1))
        assertEquals(sheet, sheet.with("execution", 6))
        assertEquals(sheet, sheet.with("execution", -1))
        val done = sheet.with("execution", 0).with("impact", 10)
        assertTrue(done.complete)
        assertEquals(10, done.total)
        assertEquals(15, done.maxTotal)
        // Rubric order, whatever order the scores were entered in.
        assertEquals(listOf(JudgeScoreDto("impact", 10), JudgeScoreDto("execution", 0)), done.toDtos())
    }

    @Test
    fun anEmptyRubricIsNeverComplete() {
        assertFalse(ScoreSheet(emptyList()).complete)
    }

    @Test
    fun reviewChipMatchesTheWeb() {
        assertEquals("Review submitted" to StatusTone.Success, reviewChip(JudgeReviewStateDto("SUBMITTED", 2), 2))
        assertEquals("1 of 2 scored" to StatusTone.Warning, reviewChip(JudgeReviewStateDto("DRAFT", 1), 2))
        assertEquals("2 of 2 scored" to StatusTone.Warning, reviewChip(JudgeReviewStateDto("DRAFT", 5), 2))
        assertEquals("Draft" to StatusTone.Warning, reviewChip(JudgeReviewStateDto("DRAFT", 0), 2))
        assertEquals("Not started" to StatusTone.Neutral, reviewChip(JudgeReviewStateDto("NONE", 0), 2))
        assertEquals("3 scored" to StatusTone.Warning, reviewChip(JudgeReviewStateDto("DRAFT", 3), null))
    }

    @Test
    fun scoresAreFrozenUnlessJudgingIsOpen() {
        assertNull(judgingStatusNotice("OPEN"))
        assertNull(judgingStatusNotice(null))
        assertEquals("Judging has not started", judgingStatusNotice("NOT_STARTED")?.title)
        assertEquals("Judging is closed", judgingStatusNotice("CLOSED")?.title)
        assertNotNull(judgingStatusNotice("PUBLISHED"))
    }

    @Test
    fun linksAndMessages() {
        assertEquals("github.com", linkHost("https://www.github.com/byte/bus"))
        assertEquals("not a url", linkHost("not a url"))
        assertEquals("Review submitted. Next up: “Bus” (this is the last one).", scoreNextMessage("Bus", 1))
        assertEquals("Review submitted. Next up: “Bus” (2 left to score).", scoreNextMessage("Bus", 2))
    }
}
