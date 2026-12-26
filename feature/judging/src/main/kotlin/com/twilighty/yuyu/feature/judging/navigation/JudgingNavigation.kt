package com.twilighty.yuyu.feature.judging.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.twilighty.yuyu.feature.judging.events.JudgingEventsScreen
import com.twilighty.yuyu.feature.judging.list.JudgeSubmissionsScreen
import com.twilighty.yuyu.feature.judging.scoring.ScoringScreen
import kotlinx.serialization.Serializable

/** Events the person judges through a Judge invitation (`GET /me` `judging`). */
@Serializable
data object JudgingEventsRoute

/** One event's projects to score, with this judge's progress. [eventTitle] is shown when known. */
@Serializable
data class JudgeSubmissionsRoute(val orgSlug: String, val eventId: String, val eventTitle: String? = null)

/** Scoring one project; [submissionId] null starts with "Score next project". */
@Serializable
data class JudgeScoringRoute(val orgSlug: String, val eventId: String, val submissionId: String? = null)

fun NavController.navigateToJudgingEvents() = navigate(JudgingEventsRoute)

fun NavController.navigateToJudgeSubmissions(orgSlug: String, eventId: String, eventTitle: String? = null) =
    navigate(JudgeSubmissionsRoute(orgSlug, eventId, eventTitle))

fun NavController.navigateToJudgeScoring(orgSlug: String, eventId: String, submissionId: String?) =
    navigate(JudgeScoringRoute(orgSlug, eventId, submissionId))

/** Registers the judge workspace. Owned by `:feature:judging`. */
fun NavGraphBuilder.judgingGraph(navController: NavController) {
    composable<JudgingEventsRoute> {
        JudgingEventsScreen(
            onBack = navController::popBackStack,
            onOpenEvent = { org, event, title -> navController.navigateToJudgeSubmissions(org, event, title) },
        )
    }
    composable<JudgeSubmissionsRoute> { entry ->
        val route = entry.toRoute<JudgeSubmissionsRoute>()
        JudgeSubmissionsScreen(
            orgSlug = route.orgSlug,
            eventId = route.eventId,
            eventTitle = route.eventTitle,
            onBack = navController::popBackStack,
            onOpenSubmission = { id -> navController.navigateToJudgeScoring(route.orgSlug, route.eventId, id) },
            onScoreNext = { navController.navigateToJudgeScoring(route.orgSlug, route.eventId, null) },
        )
    }
    composable<JudgeScoringRoute> { entry ->
        val route = entry.toRoute<JudgeScoringRoute>()
        ScoringScreen(
            orgSlug = route.orgSlug,
            eventId = route.eventId,
            submissionId = route.submissionId,
            onBack = navController::popBackStack,
        )
    }
}
