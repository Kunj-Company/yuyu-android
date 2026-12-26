package com.twilighty.yuyu.core.data

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.push.PushRegistrar
import com.twilighty.yuyu.core.data.push.PushRegistrationResult
import com.twilighty.yuyu.core.data.push.PushSessionSource
import com.twilighty.yuyu.core.data.push.PushSignOutCleaner
import com.twilighty.yuyu.core.data.push.PushTokenSource
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.PushAvailabilityDto
import com.twilighty.yuyu.core.network.model.PushCategoryDto
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When this phone registers for push, and that sign-out forgets its token. */
@OptIn(ExperimentalCoroutinesApi::class)
class PushRegistrarTest {
    private class FakeSession : PushSessionSource {
        val key = MutableStateFlow<String?>(null)
        var server: HttpUrl? = "https://yuyu.example/".toHttpUrl()
        override val accountKey = key
        override suspend fun signedInServer(): HttpUrl? = server.takeIf { key.value != null }
    }

    private class FakeTokens(override var isAvailable: Boolean = true) : PushTokenSource {
        var current: String? = "fcm-token-1"
        var deleted = 0
        override suspend fun token(): String? = current
        override suspend fun deleteToken() {
            deleted++
            current = null
        }
    }

    private class FakeRepository : PushRepository {
        var support = FeatureSupport.SUPPORTED
        var android = true
        var devicesResult: AppResult<PushDevicesDto>? = null
        var registerResult: AppResult<PushDeviceDto> = AppResult.Success(device())
        val registered = mutableListOf<String>()
        var deviceLoads = 0
        override suspend fun featureSupport() = support
        override suspend fun devices(): AppResult<PushDevicesDto> {
            deviceLoads++
            return devicesResult ?: AppResult.Success(PushDevicesDto(available = PushAvailabilityDto(android = android)))
        }
        override suspend fun register(token: String): AppResult<PushDeviceDto> {
            registered += token
            return registerResult
        }
        override suspend fun setMutedCategories(deviceId: String, muted: List<String>) = error("unused")
        override suspend fun removeDevice(deviceId: String) = error("unused")
        override val categories: StateFlow<List<PushCategoryDto>> = MutableStateFlow(emptyList())

        companion object {
            fun device() = PushDeviceDto(id = "d1", platform = "android", createdAt = "2026-12-20T08:15:00.000Z", thisApp = true)
        }
    }

    private val session = FakeSession().apply { key.value = "https://yuyu.example/ u1" }
    private val tokens = FakeTokens()
    private val repository = FakeRepository()

    private fun kotlinx.coroutines.test.TestScope.registrar() = PushRegistrar(session, repository, tokens, backgroundScope)

    @Test
    fun registersTheCurrentTokenWhenTheServerHasAppNotificationsOn() = runTest {
        val registrar = registrar()
        assertEquals(PushRegistrationResult.Registered, registrar.register())
        assertEquals(listOf("fcm-token-1"), repository.registered)
        assertTrue(registrar.registered.value)
    }

    @Test
    fun aBuildWithoutFirebaseNeverAsksTheServer() = runTest {
        tokens.isAvailable = false
        assertEquals(PushRegistrationResult.BuildUnsupported, registrar().register())
        assertEquals(0, repository.deviceLoads)
        assertEquals(emptyList<String>(), repository.registered)
    }

    @Test
    fun nothingIsRegisteredWhileSignedOut() = runTest {
        session.key.value = null
        assertEquals(PushRegistrationResult.SignedOut, registrar().register())
        assertEquals(emptyList<String>(), repository.registered)
    }

    @Test
    fun anOlderServerIsNotAskedForDevices() = runTest {
        repository.support = FeatureSupport.UNSUPPORTED
        assertEquals(PushRegistrationResult.ServerUnsupported, registrar().register())
        assertEquals(0, repository.deviceLoads)
    }

    @Test
    fun anUnknownAnswerIsTriedAgainLater() = runTest {
        repository.support = FeatureSupport.UNKNOWN
        assertEquals(PushRegistrationResult.Failed, registrar().register())
        assertEquals(emptyList<String>(), repository.registered)
    }

    @Test
    fun theAndroidChannelOffMeansNoRegistration() = runTest {
        repository.android = false
        val registrar = registrar()
        assertEquals(PushRegistrationResult.ChannelOff, registrar.register())
        assertEquals(emptyList<String>(), repository.registered)
        assertFalse(registrar.registered.value)
    }

    @Test
    fun aConflictWhileRegisteringMeansTheChannelWasJustTurnedOff() = runTest {
        repository.registerResult = AppResult.Failure(AppError.Conflict("App notifications are off."))
        assertEquals(PushRegistrationResult.ChannelOff, registrar().register())
    }

    @Test
    fun noTokenYetIsAFailureToRetry() = runTest {
        tokens.current = null
        assertEquals(PushRegistrationResult.Failed, registrar().register())
        assertEquals(emptyList<String>(), repository.registered)
    }

    @Test
    fun aNewTokenFromFirebaseIsRegisteredAsIs() = runTest {
        val registrar = registrar()
        registrar.onNewToken("fcm-token-2")
        runCurrent()
        assertEquals(listOf("fcm-token-2"), repository.registered)
    }

    @Test
    fun registersOnStartAndAfterEverySignIn() = runTest {
        session.key.value = null
        val registrar = registrar()
        registrar.start()
        runCurrent()
        assertEquals(emptyList<String>(), repository.registered)

        session.key.value = "https://yuyu.example/ u1"
        runCurrent()
        assertEquals(1, repository.registered.size)

        // Signing out and in again (same account) registers again: the server tied the old phone to the old session.
        session.key.value = null
        runCurrent()
        session.key.value = "https://yuyu.example/ u1"
        runCurrent()
        assertEquals(2, repository.registered.size)
    }

    @Test
    fun signingOutDeletesTheTokenAndResetsThePermissionMoment() = runTest {
        val registrar = registrar()
        registrar.register()
        PushSignOutCleaner(dagger.Lazy { registrar }).clear()
        assertFalse(registrar.registered.value)
        runCurrent()
        assertEquals(1, tokens.deleted)
        assertFalse(registrar.registered.value)
    }

    @Test
    fun signingOutInABuildWithoutFirebaseTouchesNothing() = runTest {
        tokens.isAvailable = false
        registrar().onSignedOut()
        runCurrent()
        assertEquals(0, tokens.deleted)
    }
}
