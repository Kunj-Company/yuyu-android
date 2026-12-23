package com.twilighty.yuyu.feature.attendee.feedback

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.displayMessage
import com.twilighty.yuyu.core.common.result.getOrNull
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.repository.PublicEventsRepository
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.network.model.CertificateNotice
import com.twilighty.yuyu.core.network.model.FeedbackFormDto
import com.twilighty.yuyu.core.network.model.FeedbackSubmitRequest
import com.twilighty.yuyu.core.network.model.FeedbackSubmitResultDto
import com.twilighty.yuyu.core.network.model.PublicEventDto
import com.twilighty.yuyu.core.network.model.RsvpStatus
import com.twilighty.yuyu.feature.attendee.common.CertificateStore
import com.twilighty.yuyu.feature.attendee.form.AnswerState
import com.twilighty.yuyu.feature.attendee.form.FormLogic
import com.twilighty.yuyu.feature.attendee.form.FormRules
import com.twilighty.yuyu.feature.attendee.navigation.FeedbackRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Immutable
data class FeedbackUiState(
    val loading: Boolean = true,
    val loadError: String? = null,
    val offline: Boolean = false,
    val closed: Boolean = false,
    val form: FeedbackFormDto? = null,
    val event: PublicEventDto? = null,
    val answers: AnswerState = AnswerState(),
    val errors: Map<String, String> = emptyMap(),
    val email: String = "",
    val emailError: String? = null,
    val formError: String? = null,
    val submitting: Boolean = false,
    val submitted: Boolean = false,
    /** Absolute certificate JPEG URL when one was issued. */
    val certificateUrl: String? = null,
    /** Why there is no certificate on the thank-you screen ("emailed a link", "checked-in guests only"). */
    val certificateNote: String? = null,
    val certificateBusy: Boolean = false,
    val certificateSaved: Boolean = false,
    val message: String? = null,
    /** Signed in: the form is sent with the bearer token (invite-only events, own certificate). */
    val signedIn: Boolean = false,
    /** Opened from a personal feedback link (`?t=`): the guest is identified by their ticket. */
    val personalLink: Boolean = false,
    /** The signed-in user has a confirmed registration here, so the server finds the certificate without an email. */
    val ownRegistration: Boolean = false,
    /**
     * The mobile form endpoint answered 404 for a personal link: it takes no
     * ticket token, so an invite-only event's form opens only on the website
     * (or the form has closed). The URL, which holds the token, is built on tap
     * by [FeedbackViewModel.webFormUrl] and never kept in this state.
     */
    val webFormAvailable: Boolean = false,
    /** Server asked for an email even though the app hid the field: show it. */
    val emailRequested: Boolean = false,
) {
    /** Certificate forms ask for an email only when neither a personal link nor the user's own registration identifies them. */
    val emailNeeded: Boolean
        get() = form?.certificatesEnabled == true && !personalLink && (!ownRegistration || emailRequested)
}

@HiltViewModel
class FeedbackViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: PublicEventsRepository,
    private val authRepository: AuthRepository,
    private val certificateStore: CertificateStore,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<FeedbackRoute>()
    /** From a personal link; dropped when the server says the link no longer works. */
    private var ticketToken: String? = route.ticketToken?.takeIf { it.isNotBlank() }
    private val state = MutableStateFlow(FeedbackUiState(personalLink = ticketToken != null))
    val uiState: StateFlow<FeedbackUiState> = state.asStateFlow()
    private val rules = FormRules.Feedback

    private val shareUris = MutableStateFlow<Uri?>(null)
    val pendingShare: StateFlow<Uri?> = shareUris.asStateFlow()

    init {
        load()
    }

    fun load() {
        state.update { it.copy(loading = true, loadError = null, webFormAvailable = false) }
        viewModelScope.launch {
            val user = (authRepository.sessionState.firstOrNull { it !is SessionState.Loading } as? SessionState.SignedIn)?.user
            // Both calls carry the bearer token when signed in (the feedback form follows the event's audience).
            val eventCall = async { repository.event(route.orgSlug, route.eventSlug) }
            when (val result = repository.feedbackForm(route.orgSlug, route.eventSlug)) {
                is AppResult.Success -> {
                    val detail = eventCall.await().getOrNull()
                    val own = user != null && detail?.registration?.myRsvp?.status == RsvpStatus.CONFIRMED
                    state.update {
                        it.copy(
                            loading = false,
                            form = result.data,
                            event = detail?.event,
                            closed = !result.data.open,
                            signedIn = user != null,
                            ownRegistration = own,
                            email = it.email.ifEmpty { user?.email.orEmpty() },
                        )
                    }
                }
                is AppResult.Failure -> {
                    eventCall.cancel()
                    val notFound = result.error is AppError.NotFound
                    state.update {
                        it.copy(
                            loading = false,
                            loadError = result.error.message,
                            offline = result.error is AppError.Network,
                            closed = notFound,
                            signedIn = user != null,
                            // An invite-only event's form opens with the personal link on the website.
                            webFormAvailable = notFound && ticketToken != null,
                        )
                    }
                }
            }
        }
    }

    /** The website's form for the personal link (holds the ticket token: open it, never log it). */
    fun webFormUrl(): String? {
        val token = ticketToken ?: return null
        return authRepository.webUrl("${route.orgSlug}/${route.eventSlug}/feedback")
            ?.toHttpUrlOrNull()?.newBuilder()?.addQueryParameter("t", token)?.build()?.toString()
    }

    fun onAnswersChange(answers: AnswerState) = state.update { s ->
        val fields = s.form?.fields.orEmpty()
        val changed = fields.map { it.key }.filter { key ->
            listOf(s.answers.text[key], s.answers.multi[key], s.answers.bools[key]) != listOf(answers.text[key], answers.multi[key], answers.bools[key])
        }.toSet()
        s.copy(answers = answers, errors = s.errors - changed, formError = null)
    }

    fun onEmailChange(value: String) = state.update { it.copy(email = value.trim(), emailError = null) }

    fun submit() {
        val s = state.value
        val form = s.form ?: return
        if (s.submitting) return
        val errors = FormLogic.validate(form.fields, s.answers, rules)
        val emailError = when {
            !s.emailNeeded -> null
            s.email.isBlank() -> "Enter the email you registered with to get your certificate."
            !EMAIL.matches(s.email) -> "Enter a valid email address, like name@example.com."
            else -> null
        }
        if (errors.isNotEmpty() || emailError != null) {
            state.update { it.copy(errors = errors, emailError = emailError) }
            return
        }
        state.update { it.copy(submitting = true, formError = null) }
        // Same body as the web form. On a certificate form the personal link's
        // ticket (or, server-side, the bearer user's own registration) identifies
        // the guest; the email is only the fallback the server mails a link to.
        val token = ticketToken
        val email = s.email.trim().lowercase().takeIf { form.certificatesEnabled && token == null && it.isNotEmpty() }
        val request = FeedbackSubmitRequest(
            orgSlug = route.orgSlug,
            eventSlug = route.eventSlug,
            email = email,
            answers = FormLogic.buildPayload(form.fields, s.answers, rules),
            ticketToken = token,
        )
        viewModelScope.launch {
            when (val result = repository.submitFeedback(request)) {
                is AppResult.Success -> state.update {
                    it.copy(
                        submitting = false,
                        submitted = true,
                        certificateUrl = result.data.certificateToken?.takeIf { t -> t.isNotBlank() }?.let(repository::certificateUrl),
                        certificateNote = certificateNote(form, result.data, email),
                    )
                }
                is AppResult.Failure -> {
                    // A stale personal link fails every time: stop sending it and ask for the email instead.
                    if (token != null && result.error.message.startsWith(STALE_PERSONAL_LINK)) ticketToken = null
                    state.update { applyServerError(it, form, result.error) }
                }
            }
        }
    }

    private fun certificateNote(form: FeedbackFormDto, result: FeedbackSubmitResultDto, email: String?): String? = when {
        !result.certificateToken.isNullOrBlank() -> null
        result.certificateNotice == CertificateNotice.CHECKED_IN_ONLY ->
            "This event gives certificates only to guests who checked in, so there's no certificate for you this time."
        // Any other notice a newer server sends: no certificate, without guessing why.
        result.certificateNotice != null -> "There's no certificate for you this time."
        form.certificatesEnabled && email != null ->
            "If $email belongs to a confirmed registration, we've emailed it a link to get your certificate. It can take a few minutes."
        else -> null
    }

    internal fun applyServerError(s: FeedbackUiState, form: FeedbackFormDto, error: AppError): FeedbackUiState {
        val message = error.displayMessage
        val key = FormLogic.fieldForServerMessage(form.fields, message)
        return when {
            key != null -> s.copy(submitting = false, errors = mapOf(key to message))
            s.personalLink && message.startsWith(STALE_PERSONAL_LINK) -> s.copy(
                submitting = false,
                personalLink = false,
                emailRequested = true,
                formError = if (form.certificatesEnabled) "$message Or enter the email you registered with." else message,
            )
            // The certificate needs an address (also when the app had hidden the field).
            form.certificatesEnabled && !s.personalLink && message.contains("email", ignoreCase = true) ->
                s.copy(submitting = false, emailRequested = true, emailError = message)
            // Older servers: a typed email that matched no confirmed registration.
            message.startsWith("Certificate verification") ->
                s.copy(submitting = false, emailRequested = true, emailError = "We couldn't find a confirmed registration for this email.")
            else -> s.copy(submitting = false, formError = message)
        }
    }

    fun saveCertificate() {
        val url = state.value.certificateUrl ?: return
        state.update { it.copy(certificateBusy = true) }
        viewModelScope.launch {
            when (val r = certificateStore.saveToGallery(url, state.value.form?.title ?: route.eventSlug)) {
                is AppResult.Success -> state.update { it.copy(certificateBusy = false, certificateSaved = true, message = "Certificate saved to Pictures/Yuyu.") }
                is AppResult.Failure -> state.update { it.copy(certificateBusy = false, message = r.error.displayMessage) }
            }
        }
    }

    fun shareCertificate() {
        val url = state.value.certificateUrl ?: return
        state.update { it.copy(certificateBusy = true) }
        viewModelScope.launch {
            when (val r = certificateStore.prepareShare(url, state.value.form?.title ?: route.eventSlug)) {
                is AppResult.Success -> {
                    shareUris.value = r.data
                    state.update { it.copy(certificateBusy = false) }
                }
                is AppResult.Failure -> state.update { it.copy(certificateBusy = false, message = r.error.displayMessage) }
            }
        }
    }

    fun onShareHandled() {
        shareUris.value = null
    }

    fun onMessageShown() = state.update { it.copy(message = null) }

    private companion object {
        /** Start of the server's answer for a personal link whose ticket no longer matches (lib/feedback.ts). */
        const val STALE_PERSONAL_LINK = "This personal feedback link no longer works"
        val EMAIL = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
    }
}
