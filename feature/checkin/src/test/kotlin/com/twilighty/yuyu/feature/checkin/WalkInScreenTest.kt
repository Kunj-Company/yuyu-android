package com.twilighty.yuyu.feature.checkin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.twilighty.yuyu.core.designsystem.theme.YuyuTheme
import com.twilighty.yuyu.core.forms.fieldTag
import com.twilighty.yuyu.feature.checkin.domain.GuestPreview
import com.twilighty.yuyu.feature.checkin.domain.LookupGuest
import com.twilighty.yuyu.feature.checkin.walkin.AddedWalkIn
import com.twilighty.yuyu.feature.checkin.walkin.WalkInContent
import com.twilighty.yuyu.feature.checkin.walkin.WalkInEntryCard
import com.twilighty.yuyu.feature.checkin.walkin.WalkInEntryState
import com.twilighty.yuyu.feature.checkin.walkin.WalkInUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WalkInScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var submits = 0
    private var undos = 0
    private var another = 0
    private var backs = 0
    private val opened = mutableListOf<String>()

    private val formState = WalkInUiState(loading = false, questions = listOf(tshirtQuestion), placesTaken = 118, capacity = 120)

    private fun show(initial: WalkInUiState): (WalkInUiState) -> Unit {
        var state by mutableStateOf(initial)
        compose.setContent {
            YuyuTheme(darkTheme = false) {
                WalkInContent(
                    state = state,
                    onBack = { backs++ },
                    onRetry = {},
                    onNameChange = {},
                    onEmailChange = {},
                    onAnswersChange = {},
                    onSubmit = { submits++ },
                    onConfirmOverride = {},
                    onDismissOverride = {},
                    onUndo = { undos++ },
                    onAddAnother = { another++ },
                    onOpenGuest = { opened += it },
                )
            }
        }
        return { state = it }
    }

    private fun clickButton(label: String) =
        compose.onNode(hasText(label) and hasClickAction()).performClick()

    @Test
    fun formShowsPlacesNameEmailAndTheAskAtTheDoorQuestions() {
        show(formState)
        compose.onNodeWithText("118 of 120 places taken").assertIsDisplayed()
        compose.onNodeWithTag("walk-in-name").assertExists()
        compose.onNodeWithTag("walk-in-email").assertExists()
        compose.onNodeWithTag(fieldTag("tshirt_size")).assertExists()
        compose.onNodeWithText("XL").assertExists()
        compose.onNodeWithTag("walk-in-submit").assertIsEnabled().performClick()
        assertEquals(1, submits)
    }

    @Test
    fun fullEventOffersAddOverCapacityOnlyWithTheRight() {
        val update = show(formState.copy(placesTaken = 120, full = true, canOverride = true, formError = "Full: 120 of 120 places taken."))
        compose.onNodeWithText("Full", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Full: 120 of 120 places taken.").assertIsDisplayed()
        compose.onNode(hasText("Add over capacity") and hasClickAction()).assertIsEnabled()

        update(formState.copy(placesTaken = 120, full = true, canOverride = false))
        compose.onNodeWithTag("walk-in-submit").assertIsNotEnabled()
    }

    @Test
    fun overrideAsksForConfirmationNotingItIsRecorded() {
        show(formState.copy(name = "Sam Rivera", placesTaken = 120, full = true, canOverride = true, confirmOverride = true))
        compose.onNodeWithText("Add over capacity?").assertIsDisplayed()
        compose.onNodeWithText("recorded in the audit log", substring = true).assertIsDisplayed()
    }

    @Test
    fun alreadyRegisteredOffersToOpenThatRegistration() {
        show(
            formState.copy(
                email = "sam@example.com",
                formError = "This email is already registered for this event. Search for them to check them in.",
                alreadyRegistered = true,
                existingGuest = LookupGuest("r9", "Sam Rivera", "sam@example.com", "CONFIRMED", null),
            ),
        )
        compose.onNodeWithText("already registered", substring = true).assertIsDisplayed()
        clickButton("Open Sam Rivera's registration")
        assertEquals(listOf("r9"), opened)
    }

    @Test
    fun offlineSaysWalkInsNeedAConnection() {
        show(formState.copy(online = false))
        compose.onNodeWithText("Walk-ins need a connection", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("walk-in-submit").assertIsNotEnabled()
    }

    @Test
    fun addedShowsTheCheckInResultEmailAndPlaces() {
        val guest = GuestPreview("w1", "Sam Rivera", "sam@example.com", "CONFIRMED", alreadyCheckedIn = false, checkedInAt = "2027-03-01T10:12:00Z")
        val update = show(formState.copy(placesTaken = 119, added = AddedWalkIn(guest, "2027-03-01T10:12:00Z", "sam@example.com", emailed = true)))
        compose.onNodeWithText("Checked in").assertIsDisplayed()
        compose.onNodeWithText("Sam Rivera").assertIsDisplayed()
        compose.onNodeWithText("Ticket emailed to sam@example.com.").assertExists()
        compose.onNodeWithText("119 of 120 places taken").assertExists()
        clickButton("Undo")
        assertEquals(1, undos)
        clickButton("Add another walk-in")
        assertEquals(1, another)
        clickButton("Next guest")
        assertEquals(1, backs)

        update(formState.copy(added = AddedWalkIn(guest, null, null, emailed = false)))
        compose.onNodeWithText("No email given, so no ticket was sent.").assertExists()
    }

    @Test
    fun entryCardShowsPlacesAndFullState() {
        var state by mutableStateOf(WalkInEntryState(visible = true, placesTaken = 18, capacity = null))
        var adds = 0
        compose.setContent { YuyuTheme(darkTheme = false) { WalkInEntryCard(state, onAddWalkIn = { adds++ }) } }
        compose.onNodeWithText("18 in").assertIsDisplayed()
        compose.onNodeWithTag("add-walk-in").assertIsEnabled().performClick()
        assertEquals(1, adds)

        state = WalkInEntryState(visible = true, placesTaken = 20, capacity = 20, full = true)
        compose.onNodeWithText("20 of 20 places taken").assertIsDisplayed()
        compose.onNodeWithTag("add-walk-in").assertIsNotEnabled()

        state = state.copy(online = false, full = false)
        compose.onNodeWithText("Walk-ins need a connection", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("add-walk-in").assertIsNotEnabled()
    }
}
