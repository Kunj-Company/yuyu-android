package com.twilighty.yuyu.feature.checkin

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.core.network.model.GuestDto
import com.twilighty.yuyu.feature.checkin.walkin.WalkInEntryViewModel
import com.twilighty.yuyu.feature.checkin.walkin.WalkInPhase
import com.twilighty.yuyu.feature.checkin.walkin.WalkInRules
import com.twilighty.yuyu.feature.checkin.walkin.WalkInViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WalkInViewModelTest {
    private val walkIns = FakeWalkInRepository()
    private val checkIns = LookupCheckInRepository()
    private val events = FakeEvents(AppResult.Success(eventDetail()))
    private val connectivity = FakeConnectivity(initial = true)
    private val args = mapOf("orgSlug" to "civic-tech", "eventId" to "ev1")

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun form() = WalkInViewModel(SavedStateHandle(args), walkIns, checkIns, connectivity)
    private fun entry() = WalkInEntryViewModel(SavedStateHandle(args), walkIns, events, connectivity)

    private fun WalkInViewModel.fill(name: String = "Sam Rivera", email: String = "sam@example.com", size: String? = "M") {
        onNameChange(name)
        onEmailChange(email)
        if (size != null) onAnswersChange(uiState.value.answers.copy(text = mapOf("tshirt_size" to size)))
    }

    // ---- Entry on the desk -------------------------------------------------------------------

    @Test
    fun entryShowsPlacesWhenTheServerAndEventTakeWalkIns() = runTest {
        val state = entry().uiState.value
        assertTrue(state.visible)
        assertEquals(118, state.placesTaken)
        assertEquals(120, state.capacity)
        assertTrue(state.canAdd)
    }

    @Test
    fun entryHiddenOnOlderServersAndWhenTheAnswerIsUnknown() = runTest {
        walkIns.support = FeatureSupport.UNSUPPORTED
        assertFalse(entry().uiState.value.visible)
        assertEquals(0, walkIns.formCalls)

        walkIns.support = FeatureSupport.UNKNOWN
        val vm = entry()
        assertFalse(vm.uiState.value.visible)
        // UNKNOWN isn't final: the next refresh asks again.
        walkIns.support = FeatureSupport.SUPPORTED
        vm.refresh()
        assertTrue(vm.uiState.value.visible)
    }

    @Test
    fun entryHiddenWithoutCheckInPermissionOrWhenTheEventDoesNotTakeWalkIns() = runTest {
        events.result = AppResult.Success(eventDetail(checkIn = false))
        assertFalse(entry().uiState.value.visible)
        assertEquals(0, walkIns.formCalls)

        events.result = AppResult.Success(eventDetail())
        walkIns.formResult = AppResult.Success(walkInForm(available = false))
        assertFalse(entry().uiState.value.visible)
    }

    @Test
    fun entryFullOffersAddingOnlyToPeopleWhoMayOverride() = runTest {
        walkIns.formResult = AppResult.Success(walkInForm(placesTaken = 120, full = true))
        assertFalse(entry().uiState.value.canAdd)
        walkIns.formResult = AppResult.Success(walkInForm(placesTaken = 120, full = true, canOverride = true))
        assertTrue(entry().uiState.value.canAdd)
    }

    @Test
    fun entryOfflineCantAddAndRefreshesWhenBackOnline() = runTest {
        val vm = entry()
        assertEquals(1, walkIns.formCalls)
        connectivity.online.value = false
        assertTrue(vm.uiState.value.visible)
        assertFalse(vm.uiState.value.canAdd)
        vm.refresh()
        assertEquals(1, walkIns.formCalls)

        walkIns.formResult = AppResult.Success(walkInForm(placesTaken = 119))
        connectivity.online.value = true
        assertEquals(2, walkIns.formCalls)
        assertEquals(119, vm.uiState.value.placesTaken)
        assertTrue(vm.uiState.value.canAdd)
    }

    // ---- The form ----------------------------------------------------------------------------

    @Test
    fun loadsTheAskAtTheDoorQuestions() = runTest {
        val state = form().uiState.value
        assertEquals(WalkInPhase.Form, state.phase)
        assertEquals(listOf("tshirt_size"), state.questions.map { it.key })
        assertEquals("118 of 120 places taken", state.placesLabel)
    }

    @Test
    fun unavailableEventSaysSo() = runTest {
        walkIns.formResult = AppResult.Success(walkInForm(available = false))
        assertEquals(WalkInPhase.Unavailable, form().uiState.value.phase)
    }

    @Test
    fun validatesNameEmailAndRequiredQuestionsBeforeSending() = runTest {
        val vm = form()
        vm.onEmailChange("not-an-email")
        vm.submit()
        val state = vm.uiState.value
        assertEquals("Enter a name.", state.nameError)
        assertEquals("Enter a valid email, or leave it empty.", state.emailError)
        assertEquals("Please choose an option.", state.errors["tshirt_size"])
        assertTrue(walkIns.adds.isEmpty())
    }

    @Test
    fun addsAndChecksInWithTheResultEmailAndPlaces() = runTest {
        val vm = form()
        vm.fill(name = "  Sam Rivera ", email = "sam@example.com")
        vm.submit()

        val request = walkIns.adds.single()
        assertEquals("Sam Rivera", request.name)
        assertEquals("sam@example.com", request.email)
        assertEquals(mapOf("tshirt_size" to JsonPrimitive("M")), request.answers)
        assertFalse(request.overrideCapacity)
        // Per-day events: the server picks today, as for every check-in from this desk.
        assertNull(request.day)

        val state = vm.uiState.value
        assertEquals(WalkInPhase.Added, state.phase)
        assertNotNull(state.added)
        val added = state.added!!
        assertEquals("Sam Rivera", added.guest.displayName)
        assertEquals("2027-03-01T10:12:00.000Z", added.checkedInAt)
        assertTrue(added.emailed)
        assertEquals("119 of 120 places taken", state.placesLabel)
    }

    @Test
    fun emailIsOptional() = runTest {
        val vm = form()
        vm.fill(email = "")
        vm.submit()
        assertNull(walkIns.adds.single().email)
        assertEquals(WalkInPhase.Added, vm.uiState.value.phase)
    }

    @Test
    fun capacityFullOffersAddAnywayToPeopleWhoMayOverride() = runTest {
        walkIns.formResult = AppResult.Success(walkInForm(canOverride = true))
        walkIns.addResults.addLast(AppResult.Failure(AppError.Conflict("Full: 120 of 120 places taken.", ApiErrorCode.CAPACITY_FULL)))
        val vm = form()
        vm.fill()
        vm.submit()
        var state = vm.uiState.value
        assertEquals(WalkInPhase.Form, state.phase)
        assertTrue(state.full)
        assertEquals("Full: 120 of 120 places taken.", state.formError)
        assertEquals("Add over capacity", state.submitLabel)
        assertTrue(state.canSubmit)

        // Asks first, then sends the override.
        vm.submit()
        assertTrue(vm.uiState.value.confirmOverride)
        assertEquals(1, walkIns.adds.size)
        vm.confirmOverride()
        assertTrue(walkIns.adds.last().overrideCapacity)
        state = vm.uiState.value
        assertEquals(WalkInPhase.Added, state.phase)
        assertFalse(state.confirmOverride)
    }

    @Test
    fun capacityFullWithoutOverrideExplainsAndCantSubmit() = runTest {
        walkIns.addResults.addLast(AppResult.Failure(AppError.Conflict("Full: 120 of 120 places taken.", ApiErrorCode.CAPACITY_FULL)))
        val vm = form()
        vm.fill()
        vm.submit()
        val state = vm.uiState.value
        assertTrue(state.full)
        assertFalse(state.canSubmit)
        vm.submit()
        assertFalse(vm.uiState.value.confirmOverride)
        assertEquals(1, walkIns.adds.size)
        assertTrue(vm.uiState.value.formError!!.contains(WalkInRules.ASK_A_MANAGER))
    }

    @Test
    fun alreadyRegisteredEmailSuggestsOpeningThatRegistration() = runTest {
        val message = "This email is already registered for this event. Search for them to check them in."
        walkIns.addResults.addLast(AppResult.Failure(AppError.Conflict(message)))
        checkIns.rows = listOf(
            GuestDto("r9", "Sam Rivera", "SAM@example.com", "CONFIRMED", registeredAt = "2027-02-01T10:00:00Z"),
            GuestDto("r10", "Samantha Rivers", "samantha@example.com", "CONFIRMED", registeredAt = "2027-02-01T10:00:00Z"),
        )
        val vm = form()
        vm.fill()
        vm.submit()
        val state = vm.uiState.value
        assertEquals(message, state.formError)
        assertTrue(state.alreadyRegistered)
        assertEquals(listOf("sam@example.com"), checkIns.lookups)
        assertEquals("r9", state.existingGuest?.rsvpId)

        // Changing the email drops the suggestion.
        vm.onEmailChange("sam2@example.com")
        assertNull(vm.uiState.value.existingGuest)
        assertFalse(vm.uiState.value.alreadyRegistered)
    }

    @Test
    fun otherConflictsShowTheServerMessage() = runTest {
        walkIns.addResults.addLast(AppResult.Failure(AppError.Conflict("This event doesn't take walk-ins at the door.")))
        val vm = form()
        vm.fill()
        vm.submit()
        assertEquals("This event doesn't take walk-ins at the door.", vm.uiState.value.formError)
        assertFalse(vm.uiState.value.alreadyRegistered)
    }

    @Test
    fun serverFieldErrorsLandInline() = runTest {
        walkIns.addResults.addLast(
            AppResult.Failure(
                AppError.InvalidRequest(
                    "Check the highlighted fields.",
                    mapOf("name" to listOf("Keep the name to 200 characters."), "answers.tshirt_size" to listOf("Choose a listed size.")),
                ),
            ),
        )
        walkIns.addResults.addLast(AppResult.Failure(AppError.InvalidRequest("T-shirt size is required.")))
        val vm = form()
        vm.fill()
        vm.submit()
        var state = vm.uiState.value
        assertEquals("Keep the name to 200 characters.", state.nameError)
        assertEquals("Choose a listed size.", state.errors["tshirt_size"])
        assertNull(state.formError)

        vm.onNameChange("Sam Rivera")
        vm.onAnswersChange(state.answers.copy(text = mapOf("tshirt_size" to "L")))
        vm.submit()
        state = vm.uiState.value
        // A single message naming a question lands on that question.
        assertEquals("T-shirt size is required.", state.errors["tshirt_size"])
        assertNull(state.formError)
    }

    @Test
    fun offlineNeverSendsOrQueues() = runTest {
        val vm = form()
        vm.fill()
        connectivity.online.value = false
        assertFalse(vm.uiState.value.canSubmit)
        vm.submit()
        assertTrue(walkIns.adds.isEmpty())
        assertEquals(WalkInRules.NEEDS_CONNECTION, vm.uiState.value.formError)
        assertTrue(checkIns.base.pending.value.isEmpty())

        connectivity.online.value = true
        assertNull(vm.uiState.value.formError)
    }

    @Test
    fun droppedConnectionSaysToCheckBeforeTryingAgain() = runTest {
        walkIns.addResults.addLast(AppResult.Failure(AppError.Network()))
        val vm = form()
        vm.fill()
        vm.submit()
        assertEquals(WalkInRules.CONNECTION_DROPPED, vm.uiState.value.formError)
        assertTrue(checkIns.base.pending.value.isEmpty())
    }

    @Test
    fun undoRemovesTheWalkInAndAddAnotherStartsAFreshForm() = runTest {
        val vm = form()
        vm.fill()
        vm.submit()
        walkIns.formResult = AppResult.Success(walkInForm(placesTaken = 118))
        vm.undo()
        assertEquals(listOf("cm1walkin00000000000"), checkIns.base.undos)
        var state = vm.uiState.value
        assertEquals(WalkInPhase.Removed, state.phase)
        assertEquals("Sam Rivera", state.removedName)
        assertEquals(118, state.placesTaken)

        vm.addAnother()
        state = vm.uiState.value
        assertEquals(WalkInPhase.Form, state.phase)
        assertEquals("", state.name)
        assertTrue(state.answers.text.isEmpty())
    }

    @Test
    fun undoFailureKeepsTheResult() = runTest {
        checkIns.base.undoResult = AppResult.Failure(AppError.Conflict("Check-in can't be undone."))
        val vm = form()
        vm.fill()
        vm.submit()
        vm.undo()
        val added = vm.uiState.value.added
        assertEquals("Check-in can't be undone.", added?.undoError)
        assertEquals(false, added?.undoing)
    }
}
