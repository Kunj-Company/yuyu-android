package com.twilighty.yuyu.feature.judging.common

import com.twilighty.yuyu.core.designsystem.component.StatusTone
import com.twilighty.yuyu.core.network.model.JudgeReviewStateDto
import com.twilighty.yuyu.core.network.model.JudgingStatus
import com.twilighty.yuyu.core.network.model.MyReviewStatus
import java.net.URI

/*
 * Words and small rules shared by the judging screens, kept in step with the
 * web judge workspace (components/event-dashboard/judging/judgeProgress.ts).
 */

/** A notice with a title and a body. */
data class Notice(val title: String, val body: String)

/** Banner for a judging status that isn't OPEN: scores are frozen. Null while judging is open. */
fun judgingStatusNotice(status: String?): Notice? = when (status) {
    null, JudgingStatus.OPEN -> null
    JudgingStatus.NOT_STARTED -> Notice(
        "Judging has not started",
        "You can read the projects now. Scores are frozen until the organisers open judging.",
    )
    JudgingStatus.CLOSED -> Notice("Judging is closed", "Scores and reviews are final and can no longer be changed.")
    else -> Notice("Scores are frozen", "Judging isn't open, so scores and reviews can't be changed.")
}

/** When the rubric is empty there is nothing to score. */
val NoRubricNotice = Notice("No rubric yet", "The organisers have not added judging criteria, so there is nothing to score yet.")

/** Progress label and tone for one project in the list. */
fun reviewChip(review: JudgeReviewStateDto, criteriaCount: Int?): Pair<String, StatusTone> {
    if (review.status == MyReviewStatus.SUBMITTED) return "Review submitted" to StatusTone.Success
    val scored = if (criteriaCount != null) review.scoredCriteria.coerceAtMost(criteriaCount) else review.scoredCriteria
    return when {
        scored > 0 && criteriaCount != null -> "$scored of $criteriaCount scored" to StatusTone.Warning
        scored > 0 -> "$scored scored" to StatusTone.Warning
        review.status == MyReviewStatus.DRAFT -> "Draft" to StatusTone.Warning
        else -> "Not started" to StatusTone.Neutral
    }
}

/** Short status for an event the person judges. */
fun judgingStatusChip(status: String?): Pair<String, StatusTone> = when (status) {
    JudgingStatus.OPEN -> "Judging open" to StatusTone.Success
    JudgingStatus.NOT_STARTED -> "Not started" to StatusTone.Neutral
    JudgingStatus.CLOSED -> "Closed" to StatusTone.Neutral
    else -> "Judging" to StatusTone.Neutral
}

/** A short label for a project link: the host name, without "www.". */
fun linkHost(url: String): String =
    runCatching { URI(url).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotBlank() } ?: url

/** "12 left to score", "1 left to score". */
fun leftToScore(remaining: Int): String = if (remaining == 1) "1 left to score" else "$remaining left to score"

/** What a submitted review moving on to the next project says. */
fun scoreNextMessage(nextTitle: String?, remaining: Int): String {
    if (nextTitle == null) return "Review submitted. You've reviewed every project you can score."
    val left = if (remaining <= 1) "this is the last one" else leftToScore(remaining)
    return "Review submitted. Next up: “$nextTitle” ($left)."
}
