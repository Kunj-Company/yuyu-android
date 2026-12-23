package com.twilighty.yuyu.feature.attendee

import androidx.lifecycle.SavedStateHandle
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.model.FeedbackFormDto
import com.twilighty.yuyu.core.network.model.FeedbackSubmitResultDto
import com.twilighty.yuyu.core.network.model.UserDto
import com.twilighty.yuyu.feature.attendee.feedback.FeedbackViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Feedback follows the event's audience; certificates go to the registration they belong to (December 2026 server). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeedbackViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val events = FakePublicEventsRepository()
    private val certificateForm = FeedbackFormDto(title = "How was it?", open = true, certificatesEnabled = true)
    private val ada = UserDto("u1", name = "Ada Lovelace", email = "ada@example.org")

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(user: UserDto? = ada, ticketToken: String? = null): FeedbackViewModel {
        val args = mutableMapOf<String, Any?>("orgSlug" to "civic-tech", "eventSlug" to "spring-hack-night")
        if (ticketToken != null) args["ticketToken"] = ticketToken
        return FeedbackViewModel(SavedStateHandle(args), events, FakeAuthRepository(user), FakeCertificateStore())
    }

    private fun guestEvent() = Fixtures.publicEvent().let { it.copy(registration = it.registration.copy(myRsvp = null)) }

    @Test
    fun signedInWithOwnRegistrationNeedsNoEmailAndGetsTheCertificate() {
        events.feedback = AppResult.Success(certificateForm)
        events.feedbackResult = AppResult.Success(FeedbackSubmitResultDto(certificateToken = "c".repeat(64)))
        val vm = viewModel()
        val s = vm.uiState.value
        assertTrue(s.signedIn)
        assertTrue(s.ownRegistration)
        assertFalse(s.emailNeeded)
        vm.submit()
        val request = events.feedbackRequests.single()
        assertNull(request.ticketToken)
        assertEquals("ada@example.org", request.email)
        assertNotNull(vm.uiState.value.certificateUrl)
        assertNull(vm.uiState.value.certificateNote)
    }

    @Test
    fun guestTypedEmailGetsANeutralEmailedLinkNote() {
        events.event = AppResult.Success(guestEvent())
        events.feedback = AppResult.Success(certificateForm)
        val vm = viewModel(user = null)
        assertTrue(vm.uiState.value.emailNeeded)
        vm.submit()
        assertTrue(events.feedbackRequests.isEmpty())
        assertNotNull(vm.uiState.value.emailError)
        vm.onEmailChange("Grace@Example.org")
        vm.submit()
        assertEquals("grace@example.org", events.feedbackRequests.single().email)
        val s = vm.uiState.value
        assertTrue(s.submitted)
        assertNull(s.certificateUrl)
        assertTrue(s.certificateNote!!.contains("grace@example.org"))
    }

    @Test
    fun personalLinkSendsTheTicketTokenInsteadOfAnEmail() {
        events.event = AppResult.Success(guestEvent())
        events.feedback = AppResult.Success(certificateForm)
        val vm = viewModel(user = null, ticketToken = "tkPERSONALfeedback_01")
        assertTrue(vm.uiState.value.personalLink)
        assertFalse(vm.uiState.value.emailNeeded)
        vm.submit()
        val request = events.feedbackRequests.single()
        assertEquals("tkPERSONALfeedback_01", request.ticketToken)
        assertNull(request.email)
        assertFalse(request.toString().contains("tkPERSONAL"))
    }

    @Test
    fun checkedInOnlyNoticeExplainsTheMissingCertificate() {
        events.feedback = AppResult.Success(certificateForm)
        events.feedbackResult = AppResult.Success(FeedbackSubmitResultDto(certificateToken = null, certificateNotice = "checked-in-only"))
        val vm = viewModel()
        vm.submit()
        assertTrue(vm.uiState.value.certificateNote!!.contains("checked in"))
        // A notice this app doesn't know still says there's no certificate.
        events.feedbackResult = AppResult.Success(FeedbackSubmitResultDto(certificateToken = null, certificateNotice = "something-new"))
        val vm2 = viewModel()
        vm2.submit()
        assertEquals("There's no certificate for you this time.", vm2.uiState.value.certificateNote)
    }

    @Test
    fun invitationOnlyFormFromAPersonalLinkFallsBackToTheWebsite() {
        events.feedback = AppResult.Failure(AppError.NotFound())
        val vm = viewModel(user = null, ticketToken = "tkPERSONALfeedback_01")
        val s = vm.uiState.value
        assertTrue(s.closed)
        assertEquals("https://yuyu.example/civic-tech/spring-hack-night/feedback?t=tkPERSONALfeedback_01", s.webFormUrl)
        // Without a personal link there is nothing to open.
        assertNull(viewModel(user = null).uiState.value.webFormUrl)
    }

    @Test
    fun serverAskingForAnEmailShowsTheField() {
        events.feedback = AppResult.Success(certificateForm)
        events.feedbackResult = AppResult.Failure(AppError.InvalidRequest("Enter the email you registered with, so we can send you the certificate."))
        val vm = viewModel(user = UserDto("u2", name = "No Mail", email = null))
        assertFalse(vm.uiState.value.emailNeeded)
        vm.submit()
        val s = vm.uiState.value
        assertTrue(s.emailNeeded)
        assertTrue(s.emailError!!.startsWith("Enter the email"))
        assertFalse(s.submitting)
    }

    @Test
    fun rateLimitSaysWhenToTryAgain() {
        events.feedback = AppResult.Success(certificateForm)
        events.feedbackResult = AppResult.Failure(AppError.RateLimited("Too many attempts.", 120))
        val vm = viewModel()
        vm.submit()
        assertEquals("Too many attempts. Try again in 2 minutes.", vm.uiState.value.formError)
    }
}
