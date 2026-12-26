package com.twilighty.yuyu.feature.judging

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.feature.judging.scoring.ScoringScreen
import com.twilighty.yuyu.feature.judging.scoring.ScoringViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScoringScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val repo = FakeJudgingRepository()

    private fun show() {
        val viewModel = ScoringViewModel(repo, CoroutineScope(Dispatchers.Unconfined))
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                ScoringScreen(orgSlug = "civic-tech", eventId = "e1", submissionId = "p1", onBack = {}, viewModel = viewModel)
            }
        }
        compose.waitForIdle()
    }

    private fun scrollTo(text: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
    }

    @Test
    fun tappingAScoreShowsItAndTheRunningTotal() {
        show()
        compose.onNodeWithText("Project p1").assertIsDisplayed()
        scrollTo("Who does it help?")
        compose.onNodeWithText("Not scored · weight 3").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("9 out of 10"))
        compose.onNodeWithContentDescription("9 out of 10").performClick()
        compose.onNodeWithText("9 / 10 · weight 3").assertExists()
        compose.onNodeWithText("9 / 15").assertIsDisplayed()
        compose.onNodeWithText("1 of 2 scored").assertIsDisplayed()
    }

    @Test
    fun submittingTooEarlyMarksTheUnscoredCriterion() {
        show()
        compose.onNodeWithText("Submit review").performClick()
        compose.waitForIdle()
        scrollTo("Does it work?")
        compose.onAllNodesWithText("Score this criterion").onFirst().assertExists()
    }

    @Test
    fun closedJudgingIsReadOnly() {
        repo.details["p1"] = AppResult.Success(detail(status = "CLOSED"))
        show()
        compose.onNodeWithText("Judging is closed").assertIsDisplayed()
        compose.onNodeWithText("Submit review").assertDoesNotExist()
    }
}
