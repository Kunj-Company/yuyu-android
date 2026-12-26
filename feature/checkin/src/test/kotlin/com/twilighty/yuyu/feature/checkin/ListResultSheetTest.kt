package com.twilighty.yuyu.feature.checkin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.feature.checkin.lists.ListResultSheetContent
import com.twilighty.yuyu.feature.checkin.lists.ListSheetState
import com.twilighty.yuyu.feature.checkin.lists.toResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListResultSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var forces = 0
    private var undos = 0
    private var dismissals = 0

    private fun show(initial: ListSheetState): (ListSheetState) -> Unit {
        var state by mutableStateOf(initial)
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                ListResultSheetContent(state, onForce = { forces++ }, onUndo = { undos++ }, onDismiss = { dismissals++ })
            }
        }
        return { state = it }
    }

    private fun clickButton(label: String) =
        compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()

    @Test
    fun successShowsTheServersMessageAndTheEntryTime() {
        val update = show(ListSheetState.Done(listResult().toResult()))
        compose.onNodeWithText("Checked in to Swag").assertIsDisplayed()
        compose.onNodeWithText("Ada Lovelace").assertIsDisplayed()
        compose.onNodeWithText("Entry check-in at", substring = true).assertIsDisplayed()
        clickButton("Undo")
        assertEquals(1, undos)
        clickButton("Next guest")
        assertEquals(1, dismissals)

        update(ListSheetState.Done(listResult(entry = null).toResult(), undoing = true))
        compose.onNodeWithText("Not checked in at entry").assertIsDisplayed()
        compose.onNode(hasText("Next guest") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun roomResultsNameTheSession() {
        show(ListSheetState.Done(listResult("sessionList1", "Opening keynote", session = "Opening keynote").toResult()))
        compose.onNodeWithText("Session: Opening keynote").assertIsDisplayed()
    }

    @Test
    fun alreadyInTheListUsesTheWarningPanel() {
        show(ListSheetState.Already(listResult(already = true).toResult()))
        compose.onNodeWithText("Already checked in to Swag at 10:00").assertIsDisplayed()
        compose.onNodeWithText("Nothing changed.").assertIsDisplayed()
    }

    @Test
    fun theWaitlistOffersLetInAnyway() {
        show(ListSheetState.NeedsForce("Guest is on the waitlist."))
        compose.onNodeWithText("On the waitlist").assertIsDisplayed()
        compose.onNodeWithText("Guest is on the waitlist.").assertIsDisplayed()
        clickButton("Let in anyway")
        assertEquals(1, forces)
        clickButton("Scan again")
        assertEquals(1, dismissals)
    }

    @Test
    fun blockedAndUndone() {
        val update = show(ListSheetState.Blocked("Nothing open in this room", "Next: Building with sensors at 10:05."))
        compose.onNodeWithText("Nothing open in this room").assertIsDisplayed()
        compose.onNodeWithText("Next: Building with sensors at 10:05.").assertIsDisplayed()
        update(ListSheetState.Undone("Ada Lovelace", "Swag"))
        compose.onNodeWithText("Removed from Swag", substring = true).assertIsDisplayed()
    }
}
