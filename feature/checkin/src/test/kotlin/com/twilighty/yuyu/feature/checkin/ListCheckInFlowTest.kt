package com.twilighty.yuyu.feature.checkin

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.ApiErrorCode
import com.twilighty.yuyu.feature.checkin.domain.FeedbackKind
import com.twilighty.yuyu.feature.checkin.domain.LookupGuest
import com.twilighty.yuyu.feature.checkin.flow.CheckInFlow
import com.twilighty.yuyu.feature.checkin.lists.ListCheckInFlow
import com.twilighty.yuyu.feature.checkin.lists.ListCheckInResult
import com.twilighty.yuyu.feature.checkin.lists.ListCheckInTarget
import com.twilighty.yuyu.feature.checkin.lists.ListSheetState
import com.twilighty.yuyu.feature.checkin.lists.toResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ListCheckInFlowTest {
    private val code = "https://yuyu.example/ticket/tkABCDEFGH123"

    private class FakeTarget : ListCheckInTarget {
        val answers = ArrayDeque<AppResult<ListCheckInResult>>()
        val calls = mutableListOf<Triple<String?, String?, Boolean>>()
        val undos = mutableListOf<Pair<String, String>>()
        var undoResult: AppResult<Unit> = AppResult.Success(Unit)
        val searches = mutableListOf<String>()
        var rows = listOf(LookupGuest("r1", "Ada Lovelace", "ada@example.org", "CONFIRMED", null))

        override suspend fun checkIn(rawInput: String?, rsvpId: String?, force: Boolean): AppResult<ListCheckInResult> {
            calls += Triple(rawInput, rsvpId, force)
            return answers.removeFirstOrNull() ?: AppResult.Success(listResult(rsvpId = rsvpId ?: "r1").toResult())
        }

        override suspend fun undo(listId: String, rsvpId: String): AppResult<Unit> {
            undos += listId to rsvpId
            return undoResult
        }

        override val lookup: suspend (String) -> AppResult<List<LookupGuest>> = { q ->
            searches += q
            AppResult.Success(rows)
        }
    }

    private val target = FakeTarget()
    private var offline = false
    private val counts = mutableListOf<Pair<String, Int>>()
    private val failures = mutableListOf<AppError>()

    private fun TestScope.flow() = ListCheckInFlow(
        scope = backgroundScope,
        target = target,
        isOffline = { offline },
        onCountChange = { id, delta -> counts += id to delta },
        onFailure = { failures += it },
        clock = { testScheduler.currentTime },
    )

    private fun TestScope.feedbackOf(flow: ListCheckInFlow): MutableList<FeedbackKind> {
        val events = mutableListOf<FeedbackKind>()
        backgroundScope.launch { flow.feedback.collect { events += it } }
        runCurrent()
        return events
    }

    @Test
    fun aScanChecksInAtOnceAndUndoRemovesIt() = runTest {
        val flow = flow()
        val feedback = feedbackOf(flow)

        flow.onScanned(code)
        runCurrent()
        val done = flow.sheet.value as ListSheetState.Done
        assertEquals("Checked in to Swag", done.result.message)
        assertEquals("2031-03-06T08:30:00Z", done.result.entryCheckedInAt)
        assertEquals(listOf(Triple(code, null, false)), target.calls)
        assertEquals(listOf("list1" to 1), counts)
        assertEquals(listOf(FeedbackKind.Valid), feedback)

        flow.undo()
        runCurrent()
        assertEquals(listOf("list1" to "r1"), target.undos)
        assertEquals(ListSheetState.Undone("Ada Lovelace", "Swag"), flow.sheet.value)
        assertEquals(listOf("list1" to 1, "list1" to -1), counts)

        flow.dismiss()
        assertEquals(ListSheetState.Hidden, flow.sheet.value)
    }

    @Test
    fun alreadyInTheListChangesNothing() = runTest {
        target.answers += AppResult.Success(listResult(already = true).toResult())
        val flow = flow()
        val feedback = feedbackOf(flow)
        flow.submitCode("  tk123  ")
        runCurrent()
        val already = flow.sheet.value as ListSheetState.Already
        assertEquals("Already checked in to Swag at 10:00", already.result.message)
        assertEquals("tk123", target.calls.single().first)
        assertTrue("no count change", counts.isEmpty())
        assertEquals(listOf(FeedbackKind.Already), feedback)
    }

    @Test
    fun theWaitlistIsLetInWithTheSameScanAndForce() = runTest {
        target.answers += AppResult.Failure(AppError.NeedsForce("Guest is on the waitlist."))
        val flow = flow()
        flow.onScanned(code)
        runCurrent()
        assertEquals(ListSheetState.NeedsForce("Guest is on the waitlist."), flow.sheet.value)

        flow.force()
        runCurrent()
        assertEquals(listOf(Triple(code, null, false), Triple(code, null, true)), target.calls)
        assertTrue(flow.sheet.value is ListSheetState.Done)
    }

    @Test
    fun anOverrideThatStillNeedsForceShowsTheMessageInsteadOfLooping() = runTest {
        target.answers += AppResult.Failure(AppError.NeedsForce("Guest is on the waitlist."))
        target.answers += AppResult.Failure(AppError.NeedsForce("Still waitlisted."))
        val flow = flow()
        flow.checkInGuest("r9")
        runCurrent()
        flow.force()
        runCurrent()
        val state = flow.sheet.value as ListSheetState.NeedsForce
        assertEquals("Still waitlisted.", state.error)
        assertEquals(false, state.submitting)
        assertEquals(Triple(null, "r9", true), target.calls.last())
    }

    @Test
    fun refusalsShowTheServersMessage() = runTest {
        val flow = flow()
        val feedback = feedbackOf(flow)
        val cases = listOf(
            AppError.Conflict("Check this guest in at entry before marking them for Lunch.") to "Can't check in",
            AppError.Conflict("This pass isn't registered for this event.", ApiErrorCode.NOT_REGISTERED) to "Can't check in",
            AppError.Conflict("Nothing is open in Main Hall. Next: Keynote at 10:05.", ApiErrorCode.NO_SESSION) to "Nothing open in this room",
            AppError.NotFound("Ticket not found.") to "Ticket not found",
        )
        cases.forEachIndexed { i, (error, title) ->
            target.answers += AppResult.Failure(error)
            flow.submitCode("code-$i")
            runCurrent()
            assertEquals(ListSheetState.Blocked(title, error.message), flow.sheet.value)
            flow.dismiss()
        }
        assertEquals(List(cases.size) { FeedbackKind.Invalid }, feedback)
        assertTrue("nothing counted", counts.isEmpty())
    }

    @Test
    fun offlineScansAreRefusedAndNeverSent() = runTest {
        offline = true
        val flow = flow()
        flow.onScanned(code)
        runCurrent()
        assertEquals(ListSheetState.Blocked(ListCheckInFlow.OFFLINE_TITLE, ListCheckInFlow.OFFLINE_MESSAGE), flow.sheet.value)
        assertTrue("no request while offline", target.calls.isEmpty())
    }

    @Test
    fun aLostConnectionSaysNothingWasSaved() = runTest {
        target.answers += AppResult.Failure(AppError.Network())
        val flow = flow()
        flow.onScanned(code)
        runCurrent()
        assertEquals(ListSheetState.Blocked(ListCheckInFlow.OFFLINE_TITLE, ListCheckInFlow.OFFLINE_MESSAGE), flow.sheet.value)
        assertTrue(ListCheckInFlow.OFFLINE_MESSAGE.contains("nothing was saved"))
    }

    @Test
    fun undoOfflineIsRefusedWithoutARequest() = runTest {
        val flow = flow()
        flow.onScanned(code)
        runCurrent()
        offline = true
        flow.undo()
        runCurrent()
        assertEquals(ListCheckInFlow.OFFLINE_UNDO, (flow.sheet.value as ListSheetState.Done).undoError)
        assertTrue(target.undos.isEmpty())
    }

    @Test
    fun theSameCodeIsNotSentTwiceWhileItsResultShows() = runTest {
        val flow = flow()
        flow.onScanned(code)
        runCurrent()
        flow.onScanned(code)
        flow.onScanned("another")
        runCurrent()
        assertEquals(1, target.calls.size)
    }

    @Test
    fun searchWaitsForTypingAndMarksGuestsCheckedIn() = runTest {
        val flow = flow()
        flow.onLookupQuery("a")
        flow.onLookupQuery("ad")
        flow.onLookupQuery("ada")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(listOf("ada"), target.searches)
        assertEquals("r1", flow.lookup.value.results.single().rsvpId)
        assertNull(flow.lookup.value.results.single().checkedInAt)

        flow.checkInGuest("r1")
        runCurrent()
        assertEquals(Triple(null, "r1", false), target.calls.single())
        assertEquals("2031-03-06T10:00:00Z", flow.lookup.value.results.single().checkedInAt)
    }

    @Test
    fun fastModeClearsASuccessAfterAMoment() = runTest {
        val flow = flow()
        flow.fastMode = true
        flow.onScanned(code)
        runCurrent()
        assertTrue(flow.sheet.value is ListSheetState.Done)
        advanceTimeBy(CheckInFlow.FAST_MODE_RESULT_MILLIS + 1)
        runCurrent()
        assertEquals(ListSheetState.Hidden, flow.sheet.value)
    }
}
