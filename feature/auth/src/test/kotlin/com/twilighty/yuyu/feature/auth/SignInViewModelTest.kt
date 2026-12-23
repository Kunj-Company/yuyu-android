package com.twilighty.yuyu.feature.auth

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.repository.ServerInfo
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.data.session.SignOutReason
import com.twilighty.yuyu.core.network.model.AuthConfigDto
import com.twilighty.yuyu.core.network.model.GoogleSignInConfigDto
import com.twilighty.yuyu.core.network.model.UserDto
import com.twilighty.yuyu.feature.auth.signin.SignInStep
import com.twilighty.yuyu.feature.auth.signin.SignInViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SignInViewModelTest {
    private class FakeAuth : AuthRepository {
        val calls = mutableListOf<Triple<String, String, String?>>()
        var next: (String?) -> AppResult<UserDto> = { AppResult.Success(UserDto("u1")) }
        var config = AuthConfigDto(googleSignIn = GoogleSignInConfigDto(enabled = true, webClientId = "web.apps.googleusercontent.com"))
        override val sessionState: Flow<SessionState> = flowOf(SessionState.Loading)
        override val forcedSignOuts: SharedFlow<Unit> = MutableSharedFlow()
        override suspend fun initialize() = Unit
        override suspend fun probeServer(url: HttpUrl): AppResult<ServerInfo> = error("unused")
        override suspend fun selectServer(url: HttpUrl) = Unit
        override suspend fun clearServer() = Unit
        override suspend fun authConfig(): AppResult<AuthConfigDto> = AppResult.Success(config)
        override suspend fun signIn(email: String, password: String, totp: String?): AppResult<UserDto> {
            calls += Triple(email, password, totp)
            return next(totp)
        }
        var googleResult: AppResult<UserDto> = AppResult.Success(UserDto("u1"))
        val notice = MutableStateFlow<SignOutReason?>(null)
        override val signOutNotice: StateFlow<SignOutReason?> = notice
        override fun dismissSignOutNotice() {
            notice.value = null
        }
        override suspend fun signInWithGoogle(idToken: String): AppResult<UserDto> = googleResult
        override suspend fun signOut() = Unit
        override suspend fun signOutEverywhere(): AppResult<Unit> = AppResult.Success(Unit)
        override fun webUrl(path: String): String = "https://yuyu.example/$path"
    }

    private val auth = FakeAuth()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun mfaRequiredMovesToCodeStepThenSendsTheCode() = runTest {
        auth.next = { totp -> if (totp == null) AppResult.Failure(AppError.MfaRequired()) else AppResult.Success(UserDto("u1")) }
        val vm = SignInViewModel(auth)
        assertTrue(vm.uiState.value.googleEnabled)

        vm.onEmailChange("ada@example.test")
        vm.onPasswordChange("correct horse")
        vm.submit()
        assertEquals(SignInStep.Mfa, vm.uiState.value.step)
        assertNull(vm.uiState.value.error)

        vm.onCodeChange("123456")
        vm.submit()
        assertEquals(Triple("ada@example.test", "correct horse", "123456"), auth.calls.last())
        assertFalse(vm.uiState.value.submitting)
    }

    @Test
    fun wrongCodeOnCodeStepShowsCodeMessageNotPasswordMessage() = runTest {
        // The server answers a wrong code with INVALID_REQUEST "Email or password is incorrect."
        auth.next = { totp ->
            if (totp == null) AppResult.Failure(AppError.MfaRequired())
            else AppResult.Failure(AppError.InvalidRequest("Email or password is incorrect."))
        }
        val vm = SignInViewModel(auth)
        vm.onEmailChange("ada@example.test")
        vm.onPasswordChange("correct horse")
        vm.submit()
        assertEquals(SignInStep.Mfa, vm.uiState.value.step)

        vm.onCodeChange("000000")
        vm.submit()
        assertEquals(SignInStep.Mfa, vm.uiState.value.step)
        assertEquals("That code didn't work. Check your authenticator app and try again.", vm.uiState.value.error)
        assertEquals("", vm.code)
        assertFalse(vm.uiState.value.submitting)

        vm.toggleRecoveryCode()
        vm.onCodeChange("abcd-efgh")
        vm.submit()
        assertEquals("That recovery code didn't work. Check it and try again.", vm.uiState.value.error)
    }

    @Test
    fun wrongPasswordOnCredentialsStepKeepsServerMessage() = runTest {
        auth.next = { AppResult.Failure(AppError.InvalidRequest("Email or password is incorrect.")) }
        val vm = SignInViewModel(auth)
        vm.onEmailChange("ada@example.test")
        vm.onPasswordChange("wrong")
        vm.submit()
        assertEquals(SignInStep.Credentials, vm.uiState.value.step)
        assertEquals("Email or password is incorrect.", vm.uiState.value.error)
    }

    @Test
    fun rateLimitShowsRetryTime() = runTest {
        auth.next = { AppResult.Failure(AppError.RateLimited(retryAfterSeconds = 120)) }
        val vm = SignInViewModel(auth)
        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("x")
        vm.submit()
        assertEquals("Too many attempts. Try again in 2 min.", vm.uiState.value.error)
    }

    @Test
    fun googleHiddenWithoutClientId() = runTest {
        auth.config = AuthConfigDto(googleSignIn = GoogleSignInConfigDto(enabled = true, webClientId = null))
        assertFalse(SignInViewModel(auth).uiState.value.googleEnabled)
    }

    @Test
    fun rateLimitPausesSubmittingUntilRetryAfterWithoutRetrying() = runTest {
        auth.next = { AppResult.Failure(AppError.RateLimited("Too many sign-in attempts. Try again shortly.", 90)) }
        val vm = SignInViewModel(auth)
        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("x")
        vm.submit()
        assertEquals("Too many attempts. Try again in 2 min.", vm.uiState.value.error)
        assertTrue(vm.uiState.value.paused)
        assertFalse(vm.canSubmit())

        // Tapping again or typing during the wait sends nothing and keeps the wait on screen.
        vm.submit()
        vm.onPasswordChange("y")
        assertEquals(1, auth.calls.size)
        assertEquals("Too many attempts. Try again in 2 min.", vm.uiState.value.error)

        advanceTimeBy(91_000)
        assertFalse(vm.uiState.value.paused)
        assertNull(vm.uiState.value.error)
        assertTrue(vm.canSubmit())
        assertEquals(1, auth.calls.size)
    }

    @Test
    fun codeLockoutShowsTheServersWaitAndPausesCodeEntry() = runTest {
        auth.next = { totp ->
            if (totp == null) {
                AppResult.Failure(AppError.MfaRequired())
            } else {
                AppResult.Failure(AppError.RateLimited("Too many incorrect codes. Try again in 5 minutes.", 300))
            }
        }
        val vm = SignInViewModel(auth)
        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("x")
        vm.submit()
        vm.onCodeChange("123456")
        vm.submit()
        assertEquals(SignInStep.Mfa, vm.uiState.value.step)
        assertEquals("Too many incorrect codes. Try again in 5 minutes.", vm.uiState.value.error)
        assertFalse(vm.canSubmit())
        advanceTimeBy(301_000)
        assertTrue(vm.canSubmit())
    }

    @Test
    fun googleRefusedByTheServerShowsWhyAndReloadsItsSettings() = runTest {
        val vm = SignInViewModel(auth)
        assertTrue(vm.uiState.value.googleEnabled)
        // The server stopped offering Google sign-in to the apps.
        auth.config = AuthConfigDto(googleSignIn = GoogleSignInConfigDto(enabled = false, webClientId = null))
        auth.googleResult = AppResult.Failure(AppError.Forbidden("Google sign-in is not available on this Yuyu instance."))
        vm.onGoogleIdToken("id-token")
        assertEquals("Google sign-in is not available on this Yuyu instance.", vm.uiState.value.error)
        assertFalse(vm.uiState.value.googleSubmitting)
        assertFalse(vm.uiState.value.googleEnabled)
    }

    @Test
    fun wrongCredentialsShowTheGenericMessage() = runTest {
        auth.next = { AppResult.Failure(AppError.InvalidRequest("Email or password is incorrect.")) }
        val vm = SignInViewModel(auth)
        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("x")
        vm.submit()
        assertEquals("Email or password is incorrect.", vm.uiState.value.error)
        assertFalse(vm.uiState.value.paused)
        assertTrue(vm.canSubmit())
    }

    @Test
    fun sessionEndedByTheServerIsExplainedUntilTheNextSignIn() = runTest {
        auth.notice.value = SignOutReason.Expired
        val vm = SignInViewModel(auth)
        assertEquals("Your sign-in has expired. Sign in again to continue.", vm.uiState.value.notice)
        auth.notice.value = SignOutReason.Ended
        assertTrue(vm.uiState.value.notice!!.startsWith("You've been signed out."))

        vm.onEmailChange("a@b.c")
        vm.onPasswordChange("x")
        vm.submit()
        assertNull(vm.uiState.value.notice)
        assertNull(auth.notice.value)
    }

    @Test
    fun googleSignInLimitPausesTheGoogleButtonToo() = runTest {
        auth.googleResult = AppResult.Failure(AppError.RateLimited("Too many sign-in attempts. Try again shortly.", 30))
        val vm = SignInViewModel(auth)
        vm.onGoogleIdToken("id-token")
        assertTrue(vm.uiState.value.paused)
        assertEquals("Too many attempts. Try again in 30 s.", vm.uiState.value.error)
        advanceTimeBy(31_000)
        assertFalse(vm.uiState.value.paused)
    }
}
