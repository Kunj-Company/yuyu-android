package com.twilighty.yuyu.feature.auth.signin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.session.SignOutReason
import com.twilighty.yuyu.core.network.model.AuthConfigDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SignInStep { Credentials, Mfa }

data class SignInUiState(
    val config: AuthConfigDto? = null,
    val configLoading: Boolean = true,
    val step: SignInStep = SignInStep.Credentials,
    val useRecoveryCode: Boolean = false,
    val submitting: Boolean = false,
    val googleSubmitting: Boolean = false,
    val error: String? = null,
    val emailError: String? = null,
    val passwordError: String? = null,
    val needsEmailVerification: Boolean = false,
    val serverLabel: String = "",
    /** Why the server signed this person out (session ended or expired), shown until they act. */
    val notice: String? = null,
    /**
     * The server asked us to wait (sign-in limit, or too many wrong codes): submitting
     * stays off until it ends, so nothing retries automatically. [error] says how long.
     */
    val paused: Boolean = false,
) {
    val googleEnabled: Boolean get() = config?.googleSignIn?.enabled == true && !config.googleSignIn.webClientId.isNullOrBlank()
}

@HiltViewModel
class SignInViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val state = MutableStateFlow(SignInUiState(serverLabel = authRepository.webUrl("")?.removeSuffix("/").orEmpty()))
    val uiState: StateFlow<SignInUiState> = state.asStateFlow()

    private var pauseJob: Job? = null

    init {
        loadConfig()
        viewModelScope.launch {
            authRepository.signOutNotice.collect { reason -> state.update { it.copy(notice = reason?.let(this@SignInViewModel::signOutMessage)) } }
        }
    }

    fun loadConfig() {
        state.update { it.copy(configLoading = true) }
        viewModelScope.launch {
            val result = authRepository.authConfig()
            state.update {
                it.copy(configLoading = false, config = (result as? AppResult.Success)?.data ?: it.config)
            }
        }
    }

    // Text input lives in snapshot state (not the StateFlow) so fast typing is never dropped.
    var email by mutableStateOf("")
        private set
    var password by mutableStateOf("")
        private set
    var code by mutableStateOf("")
        private set

    fun canSubmit(s: SignInUiState = state.value): Boolean = !s.submitting && !s.paused && when (s.step) {
        SignInStep.Credentials -> email.isNotBlank() && password.isNotEmpty()
        SignInStep.Mfa -> code.isNotBlank()
    }

    fun onEmailChange(value: String) {
        email = value
        clearErrors()
    }

    fun onPasswordChange(value: String) {
        password = value
        clearErrors()
    }

    fun onCodeChange(value: String) {
        code = value.take(32)
        clearErrors()
    }

    private fun clearErrors() {
        val s = state.value
        // While paused the error says how long to wait: keep it on screen.
        if (!s.paused && (s.error != null || s.emailError != null || s.passwordError != null)) {
            state.update { it.copy(error = null, emailError = null, passwordError = null) }
        }
    }

    fun toggleRecoveryCode() {
        code = ""
        state.update { it.copy(useRecoveryCode = !it.useRecoveryCode, error = null) }
    }

    /** Back from the code step keeps the email but clears the password. */
    fun backToCredentials() {
        code = ""
        password = ""
        state.update { it.copy(step = SignInStep.Credentials, error = null) }
    }

    fun submit() {
        val s = state.value
        if (!canSubmit(s)) return
        dismissNotice()
        state.update { it.copy(submitting = true, error = null, needsEmailVerification = false) }
        viewModelScope.launch {
            val totp = if (s.step == SignInStep.Mfa) code else null
            when (val result = authRepository.signIn(email, password, totp)) {
                // Success: the session store updates and the app swaps to the signed-in UI.
                is AppResult.Success -> {
                    password = ""
                    code = ""
                    state.update { it.copy(submitting = false) }
                }
                is AppResult.Failure -> handleError(result.error)
            }
        }
    }

    fun onGoogleIdToken(idToken: String) {
        if (state.value.paused) return
        dismissNotice()
        state.update { it.copy(googleSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = authRepository.signInWithGoogle(idToken)) {
                is AppResult.Success -> state.update { it.copy(googleSubmitting = false) }
                is AppResult.Failure -> {
                    val error = result.error
                    state.update {
                        it.copy(googleSubmitting = false, error = googleErrorMessage(error), paused = it.paused || error is AppError.RateLimited)
                    }
                    if (error is AppError.RateLimited) pauseFor(error.retryAfterSeconds)
                    // Refused because the server no longer offers Google sign-in (for example it
                    // lacks the app's client ids): reload its settings so the button goes away.
                    if (error is AppError.Forbidden) loadConfig()
                }
            }
        }
    }

    private fun googleErrorMessage(error: AppError): String = when (error) {
        is AppError.RateLimited -> waitMessage(error)
        else -> error.message
    }

    private fun dismissNotice() {
        if (state.value.notice != null) authRepository.dismissSignOutNotice()
    }

    fun onGoogleError(message: String) = state.update { it.copy(error = message) }

    private fun handleError(error: AppError) {
        val onCodeStep = state.value.step == SignInStep.Mfa
        // The server reports a wrong code as INVALID_REQUEST "Email or password is
        // incorrect." (the email and password were already accepted to reach this
        // step), so on the code step treat it as a rejected code.
        val codeRejected = onCodeStep && error is AppError.InvalidRequest && error.fieldErrors.isEmpty()
        if (error is AppError.MfaRequired || codeRejected) code = ""
        state.update { s ->
            when {
                error is AppError.MfaRequired -> s.copy(
                    submitting = false,
                    // A code was sent and rejected again: stay on the step and say so.
                    error = if (s.step == SignInStep.Mfa) codeRejectedMessage(s.useRecoveryCode) else null,
                    step = SignInStep.Mfa,
                )
                codeRejected -> s.copy(submitting = false, error = codeRejectedMessage(s.useRecoveryCode))
                error is AppError.EmailVerificationRequired -> s.copy(submitting = false, error = error.message, needsEmailVerification = true)
                error is AppError.InvalidRequest -> s.copy(
                    submitting = false,
                    error = error.message.takeIf { error.fieldErrors.isEmpty() },
                    emailError = error.fieldErrors["email"]?.firstOrNull(),
                    passwordError = error.fieldErrors["password"]?.firstOrNull(),
                )
                error is AppError.RateLimited -> s.copy(submitting = false, error = waitMessage(error), paused = true)
                else -> s.copy(submitting = false, error = error.message)
            }
        }
        if (error is AppError.RateLimited) pauseFor(error.retryAfterSeconds)
    }

    /**
     * The server's own text when it names the wait (the code lockout says "Try again in
     * 5 minutes."), otherwise the generic text with the Retry-After time.
     */
    private fun waitMessage(error: AppError.RateLimited): String {
        val secs = error.retryAfterSeconds
        if (secs == null || NAMES_A_WAIT.containsMatchIn(error.message)) return error.message
        return "Too many attempts. Try again in ${if (secs >= 60) "${(secs + 59) / 60} min" else "$secs s"}."
    }

    /** Turns submitting off until the server's wait is over. Never retries by itself. */
    private fun pauseFor(retryAfterSeconds: Long?) {
        val seconds = (retryAfterSeconds ?: DEFAULT_PAUSE_SECONDS).coerceIn(1, MAX_PAUSE_SECONDS)
        pauseJob?.cancel()
        pauseJob = viewModelScope.launch {
            delay(seconds * 1000)
            state.update { it.copy(paused = false, error = null) }
        }
    }

    private fun signOutMessage(reason: SignOutReason): String = when (reason) {
        SignOutReason.Expired -> "Your sign-in has expired. Sign in again to continue."
        SignOutReason.Ended -> "You've been signed out. This happens after a password change or " +
            "\"Sign out everywhere\". Sign in again to continue."
        SignOutReason.Interrupted -> "The connection dropped while your sign-in was being renewed, so you've been " +
            "signed out to keep your account safe. Sign in again to continue."
    }

    private fun codeRejectedMessage(recoveryCode: Boolean) =
        if (recoveryCode) {
            "That recovery code didn't work. Check it and try again."
        } else {
            "That code didn't work. Check your authenticator app and try again."
        }

    fun webUrl(path: String): String? = authRepository.webUrl(path)

    fun changeServer() {
        viewModelScope.launch { authRepository.clearServer() }
    }

    private companion object {
        const val DEFAULT_PAUSE_SECONDS = 30L
        const val MAX_PAUSE_SECONDS = 60L * 60
        val NAMES_A_WAIT = Regex("""\bin \d""")
    }
}
