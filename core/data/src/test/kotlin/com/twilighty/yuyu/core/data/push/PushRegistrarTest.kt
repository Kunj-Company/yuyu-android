package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When this phone registers as a pull device, and what registering and signing out start and stop. */
@OptIn(ExperimentalCoroutinesApi::class)
class PushRegistrarTest {
    private val session = FakeSession()
    private val repository = FakePushRepository()
    private val store = MemoryPullStore()
    private val scheduler = RecordingScheduler()
    private val trigger = PushFetchTrigger()

    private fun TestScope.registrar() = PushRegistrar(session, repository, store, scheduler, trigger, backgroundScope)

    @Test
    fun registeringKeepsTheDeviceForThisAccountAndStartsFetching() = runTest {
        val registrar = registrar()
        assertEquals(PushRegistrationResult.Registered, registrar.register())
        assertEquals(1, repository.registers)
        assertEquals("d1", store.deviceId(ACCOUNT))
        assertTrue(registrar.registered.value)
        assertEquals(1, scheduler.scheduled)
    }

    @Test
    fun registeringWakesTheForegroundLoop() = runTest {
        registrar().register()
        // The wake is pending: the loop's next wait ends at once.
        trigger.awaitWake()
    }

    @Test
    fun theSameAccountIsRegisteredOncePerProcess() = runTest {
        val registrar = registrar()
        registrar.register()
        assertEquals(PushRegistrationResult.Registered, registrar.register())
        assertEquals(1, repository.registers)
        // Asking explicitly (Notifications → Try again) asks the server again.
        assertEquals(PushRegistrationResult.Registered, registrar.register(force = true))
        assertEquals(2, repository.registers)
    }

    @Test
    fun nothingIsRegisteredWhileSignedOut() = runTest {
        session.key.value = null
        assertEquals(PushRegistrationResult.SignedOut, registrar().register())
        assertEquals(0, repository.registers)
        assertEquals(0, scheduler.scheduled)
    }

    @Test
    fun aServerWithoutPulledNotificationsIsNotAskedAndNothingIsFetched() = runTest {
        repository.support = FeatureSupport.UNSUPPORTED
        assertEquals(PushRegistrationResult.ServerUnsupported, registrar().register())
        assertEquals(0, repository.deviceLoads)
        assertEquals(0, scheduler.scheduled)
        assertEquals(1, scheduler.cancelled)
    }

    @Test
    fun anUnknownAnswerIsTriedAgainLater() = runTest {
        repository.support = FeatureSupport.UNKNOWN
        assertEquals(PushRegistrationResult.Failed, registrar().register())
        assertEquals(0, repository.registers)
    }

    @Test
    fun theAndroidChannelOffMeansNoRegistrationAndNoFetching() = runTest {
        store.setDeviceId(ACCOUNT, "old")
        repository.android = false
        val registrar = registrar()
        assertEquals(PushRegistrationResult.ChannelOff, registrar.register())
        assertEquals(0, repository.registers)
        assertFalse(registrar.registered.value)
        assertNull(store.deviceId(ACCOUNT))
        assertEquals(1, scheduler.cancelled)
    }

    @Test
    fun aConflictWhileRegisteringMeansTheChannelWasJustTurnedOff() = runTest {
        repository.registerResult = AppResult.Failure(AppError.Conflict("App notifications are off."))
        assertEquals(PushRegistrationResult.ChannelOff, registrar().register())
        assertEquals(0, scheduler.scheduled)
    }

    @Test
    fun aFailedRegistrationIsRetriedNextTime() = runTest {
        repository.registerResult = AppResult.Failure(AppError.Network())
        val registrar = registrar()
        assertEquals(PushRegistrationResult.Failed, registrar.register())
        repository.registerResult = AppResult.Success(FakePushRepository.device())
        assertEquals(PushRegistrationResult.Registered, registrar.register())
        assertEquals(2, repository.registers)
    }

    @Test
    fun signingOutWhileRegisteringKeepsNothing() = runTest {
        repository.onRegister = { session.key.value = null }
        assertEquals(PushRegistrationResult.SignedOut, registrar().register())
        assertNull(store.device)
        assertEquals(0, scheduler.scheduled)
    }

    @Test
    fun registersOnStartAndAfterEverySignIn() = runTest {
        session.key.value = null
        val registrar = registrar()
        registrar.start()
        runCurrent()
        assertEquals(0, repository.registers)

        session.key.value = ACCOUNT
        runCurrent()
        assertEquals(1, repository.registers)

        // Signing out and in again (same account) registers again: the old device went with the old session.
        session.key.value = null
        PushSignOutCleaner(dagger.Lazy { registrar }, store).clear()
        runCurrent()
        session.key.value = ACCOUNT
        runCurrent()
        assertEquals(2, repository.registers)
    }

    @Test
    fun signingOutStopsFetchingAndForgetsEverything() = runTest {
        val registrar = registrar()
        registrar.register()
        store.seen["m1"] = Long.MAX_VALUE
        store.notBefore = 123
        PushSignOutCleaner(dagger.Lazy { registrar }, store).clear()
        assertFalse(registrar.registered.value)
        assertEquals(1, scheduler.cancelled)
        assertNull(store.device)
        assertTrue(store.seen.isEmpty())
        assertEquals(0L, store.notBefore)
    }

    @Test
    fun aDeviceRemovedOnTheWebsiteStopsFetchingUntilItRegistersAgain() = runTest {
        val registrar = registrar()
        registrar.register()
        registrar.deviceGone()
        assertNull(store.device)
        assertEquals(1, scheduler.cancelled)
        assertFalse(registrar.registered.value)
        // The next registration (app start, sign-in, Try again) asks the server again.
        registrar.register()
        assertEquals(2, repository.registers)
    }
}
