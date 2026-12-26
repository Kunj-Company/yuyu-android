package com.twilighty.yuyu.feature.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.push.PushPreferences
import com.twilighty.yuyu.core.data.push.PushRegistrar
import com.twilighty.yuyu.core.data.push.PushSessionSource
import com.twilighty.yuyu.core.data.push.PushTokenSource
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import com.twilighty.yuyu.core.network.model.PushAvailabilityDto
import com.twilighty.yuyu.core.network.model.PushCategoryDto
import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushDevicesDto
import com.twilighty.yuyu.feature.auth.notifications.NotificationsContent
import com.twilighty.yuyu.feature.auth.notifications.NotificationsStatus
import com.twilighty.yuyu.feature.auth.notifications.NotificationsViewModel
import com.twilighty.yuyu.feature.auth.notifications.statusFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
    private val serverCategories = listOf(
        PushCategoryDto("essential", "Your registrations", "Approved or off the waitlist."),
        PushCategoryDto("event_messages", "Messages from organisers", "Short messages."),
    )
    private val phone = PushDeviceDto(id = "d1", platform = "android", label = "Pixel 8 (Android app)", createdAt = "2026-12-20T08:15:00.000Z", thisApp = true)
    private val browser = PushDeviceDto(id = "d2", platform = "web", label = "Firefox on Linux", createdAt = "2026-11-30T19:02:00.000Z", mutedCategories = listOf("event_messages"))

    private inner class FakeRepository : PushRepository {
        var support = FeatureSupport.SUPPORTED
        var android = true
        var devices = listOf(phone, browser)
        var loadFailure: AppError? = null
        var patchFailure: AppError? = null
        var removeFailure: AppError? = null
        val patches = mutableListOf<Pair<String, List<String>>>()
        val removed = mutableListOf<String>()
        var registers = 0
        override suspend fun featureSupport() = support
        override suspend fun devices(): AppResult<PushDevicesDto> =
            loadFailure?.let { AppResult.Failure(it) }
                ?: AppResult.Success(PushDevicesDto(PushAvailabilityDto(android = android), serverCategories, devices))
        override suspend fun register(token: String): AppResult<PushDeviceDto> {
            registers++
            devices = listOf(phone) + devices
            return AppResult.Success(phone)
        }
        override suspend fun setMutedCategories(deviceId: String, muted: List<String>): AppResult<PushDeviceDto> {
            patches += deviceId to muted
            return patchFailure?.let { AppResult.Failure(it) } ?: AppResult.Success(phone.copy(mutedCategories = muted))
        }
        override suspend fun removeDevice(deviceId: String): AppResult<Unit> {
            removed += deviceId
            return removeFailure?.let { AppResult.Failure(it) } ?: AppResult.Success(Unit)
        }
        override val categories: StateFlow<List<PushCategoryDto>> = MutableStateFlow(emptyList())
    }

    private class FakeTokens(override val isAvailable: Boolean) : PushTokenSource {
        override suspend fun token(): String = "fcm-token"
        override suspend fun deleteToken() = Unit
    }

    private object SignedIn : PushSessionSource {
        override val accountKey: Flow<String?> = flowOf("https://yuyu.example/ u1")
        override suspend fun signedInServer(): HttpUrl = "https://yuyu.example/".toHttpUrl()
    }

    private object EmptyPrefs : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = transform(emptyPreferences())
    }

    private val repository = FakeRepository()
    private val scope = CoroutineScope(SupervisorJob())

    private fun viewModel(buildSupported: Boolean = true): NotificationsViewModel {
        val tokens = FakeTokens(buildSupported)
        return NotificationsViewModel(repository, PushRegistrar(SignedIn, repository, tokens, scope), tokens, PushPreferences(EmptyPrefs))
    }

    private val NotificationsViewModel.ready get() = uiState.value.content as NotificationsContent.Ready

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun splitsThisPhoneFromTheOtherDevices() = runTest {
        val vm = viewModel()
        assertEquals(phone, vm.ready.thisPhone)
        assertEquals(listOf(browser), vm.ready.otherDevices)
        assertEquals(serverCategories, vm.ready.categories)
        assertNull(statusFor(vm.ready, registering = false, osEnabled = true))
    }

    @Test
    fun anOlderServerSaysSo() = runTest {
        repository.support = FeatureSupport.UNSUPPORTED
        assertEquals(NotificationsContent.ServerUnsupported, viewModel().uiState.value.content)
    }

    @Test
    fun anUnreachableServerShowsAnErrorToRetry() = runTest {
        repository.support = FeatureSupport.UNKNOWN
        val vm = viewModel()
        assertTrue(vm.uiState.value.content is NotificationsContent.Error)
        repository.support = FeatureSupport.SUPPORTED
        vm.retry()
        assertTrue(vm.uiState.value.content is NotificationsContent.Ready)
    }

    @Test
    fun aBuildWithoutFirebaseStillListsTheOtherDevices() = runTest {
        repository.devices = listOf(browser)
        val vm = viewModel(buildSupported = false)
        assertEquals(NotificationsStatus.BuildUnsupported, statusFor(vm.ready, registering = false, osEnabled = true))
        assertEquals(listOf(browser), vm.ready.otherDevices)
        assertEquals(0, repository.registers)
    }

    @Test
    fun theServerChannelOffIsExplained() = runTest {
        repository.android = false
        repository.devices = listOf(browser)
        val vm = viewModel()
        assertEquals(NotificationsStatus.ChannelOff, statusFor(vm.ready, registering = false, osEnabled = true))
        assertEquals(0, repository.registers)
    }

    @Test
    fun androidsPermissionOffIsExplained() = runTest {
        val vm = viewModel()
        assertEquals(NotificationsStatus.OsDisabled, statusFor(vm.ready, registering = false, osEnabled = false))
    }

    @Test
    fun aPhoneMissingFromTheListIsRegisteredOnce() = runTest {
        repository.devices = listOf(browser)
        val vm = viewModel()
        assertEquals(1, repository.registers)
        assertEquals(phone, vm.ready.thisPhone)
    }

    @Test
    fun turningACategoryOffMutesItForThisPhoneOnly() = runTest {
        val vm = viewModel()
        vm.setCategoryEnabled("event_messages", false)
        assertEquals(listOf("d1" to listOf("event_messages")), repository.patches)
        assertEquals(listOf("event_messages"), vm.ready.thisPhone?.mutedCategories)
        vm.setCategoryEnabled("event_messages", true)
        assertEquals(emptyList<String>(), vm.ready.thisPhone?.mutedCategories)
        assertNull(vm.uiState.value.savingCategory)
    }

    @Test
    fun aFailedSwitchGoesBackAndSaysWhy() = runTest {
        repository.patchFailure = AppError.Network()
        val vm = viewModel()
        vm.setCategoryEnabled("essential", false)
        assertEquals(emptyList<String>(), vm.ready.thisPhone?.mutedCategories)
        assertEquals(AppError.Network().message, vm.uiState.value.message)
    }

    @Test
    fun removingAnotherDeviceAsksFirst() = runTest {
        val vm = viewModel()
        vm.askRemove(browser)
        assertEquals(browser, vm.uiState.value.confirmRemove)
        assertEquals(emptyList<String>(), repository.removed)
        vm.confirmRemove()
        assertEquals(listOf("d2"), repository.removed)
        assertEquals(emptyList<PushDeviceDto>(), vm.ready.otherDevices)
        assertNull(vm.uiState.value.confirmRemove)
        assertEquals("Firefox on Linux removed.", vm.uiState.value.message)
    }

    @Test
    fun aFailedRemovalKeepsTheDevice() = runTest {
        repository.removeFailure = AppError.Server()
        val vm = viewModel()
        vm.askRemove(browser)
        vm.confirmRemove()
        assertEquals(listOf(browser), vm.ready.otherDevices)
        assertEquals(AppError.Server().message, vm.uiState.value.message)
    }

    @Test
    fun aFailedRefreshKeepsWhatIsShown() = runTest {
        val vm = viewModel()
        repository.loadFailure = AppError.Network()
        vm.refresh()
        assertEquals(listOf(browser), vm.ready.otherDevices)
        assertEquals(AppError.Network().message, vm.uiState.value.message)
    }
}
