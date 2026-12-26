package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.data.repository.PushRepositoryImpl
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.network.capability.FeatureSupport
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one registration attempt came to. */
enum class PushRegistrationResult {
    Registered,
    SignedOut,

    /** The server can't send the app notifications to pull (older than the pull contract). */
    ServerUnsupported,

    /** The server's Android channel is off (`available.android` false). */
    ChannelOff,

    /** Couldn't tell or couldn't finish (offline, server busy): try again later. */
    Failed,
}

/**
 * Keeps this phone registered with the signed-in account
 * (`POST me/push-devices` with no token, provisional contract 1.11.0). The
 * server binds the device to the app session, one per session, and returns
 * the same device when asked again, so the phone registers once per process
 * and account: after every sign-in and on each app start with a session; only
 * when the server has pulled notifications and its Android channel is on.
 * Registering keeps the device id ([PullNotificationStore]), schedules the
 * background fetch ([PushFetchScheduler]) and wakes the foreground loop. The
 * server deletes the device on logout, logout-all and session revocation; on
 * sign-out or a server change the app stops fetching and forgets the device
 * ([PushSignOutCleaner], run by the one sign-out cleanup path).
 */
@Singleton
class PushRegistrar @Inject constructor(
    private val session: PushSessionSource,
    private val repository: PushRepository,
    private val store: PullNotificationStore,
    private val scheduler: PushFetchScheduler,
    private val trigger: PushFetchTrigger,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val registeredState = MutableStateFlow(false)

    /** The account this process registered for; registering again for it needs no request. */
    @Volatile
    private var registeredKey: String? = null

    @Volatile
    private var started = false

    /**
     * True once this phone registered in this process, until sign-out: the
     * moment to ask for the notification permission.
     */
    val registered: StateFlow<Boolean> = registeredState.asStateFlow()

    /** Call once at app start. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            session.accountKey.collect { key -> if (key != null) runCatching { register() } }
        }
    }

    /**
     * Registers this phone for the signed-in account. Without [force], an
     * account this process already registered for is left as it is (no
     * request). Never throws (except cancellation).
     */
    suspend fun register(force: Boolean = false): PushRegistrationResult = mutex.withLock {
        val account = session.signedInAccount() ?: return@withLock PushRegistrationResult.SignedOut
        if (!force && registeredKey == account.key && store.deviceId(account.key) != null) {
            return@withLock PushRegistrationResult.Registered
        }
        when (repository.featureSupport()) {
            FeatureSupport.SUPPORTED -> Unit
            FeatureSupport.UNSUPPORTED -> {
                stopFetching()
                return@withLock PushRegistrationResult.ServerUnsupported
            }
            FeatureSupport.UNKNOWN -> return@withLock PushRegistrationResult.Failed
        }
        val devices = when (val result = repository.devices()) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return@withLock PushRegistrationResult.Failed
        }
        if (!devices.available.android) {
            stopFetching()
            return@withLock PushRegistrationResult.ChannelOff
        }
        when (val result = repository.register()) {
            is AppResult.Success -> {
                // Signed out (or into another account) while the request was out: not this account's any more.
                if (session.signedInAccount()?.key != account.key) return@withLock PushRegistrationResult.SignedOut
                store.setDeviceId(account.key, result.data.id)
                registeredKey = account.key
                registeredState.value = true
                scheduler.schedule()
                trigger.wake()
                PushRegistrationResult.Registered
            }
            is AppResult.Failure -> if (result.error is AppError.Conflict) {
                // The channel was turned off between the two calls.
                stopFetching()
                PushRegistrationResult.ChannelOff
            } else {
                PushRegistrationResult.Failed
            }
        }
    }

    /**
     * The server no longer knows this phone (removed on the website): stop
     * fetching until the next sign-in or app start registers it again.
     */
    suspend fun deviceGone() = mutex.withLock { stopFetching() }

    private suspend fun stopFetching() {
        registeredKey = null
        registeredState.value = false
        runCatching { scheduler.cancel() }
        store.clearDevice()
    }

    /** The session ended (or the server changed): stop fetching for it. Returns at once. */
    fun onSignedOut() {
        registeredKey = null
        registeredState.value = false
        runCatching { scheduler.cancel() }
    }
}

/**
 * Runs on every sign-out and server change, forced or not (see
 * [LocalDataCleaner]): cancels the background fetch and forgets the device,
 * the shown-message ids and any Retry-After wait.
 */
class PushSignOutCleaner @Inject constructor(
    private val registrar: dagger.Lazy<PushRegistrar>,
    private val store: PullNotificationStore,
) : LocalDataCleaner {
    override suspend fun clear() {
        registrar.get().onSignedOut()
        store.clear()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PushDataModule {
    @Binds
    abstract fun bindsPushRepository(impl: PushRepositoryImpl): PushRepository

    @Binds
    abstract fun bindsPushSessionSource(impl: StoredPushSession): PushSessionSource

    @Binds
    abstract fun bindsPullNotificationStore(impl: DataStorePullNotificationStore): PullNotificationStore

    @Binds
    @IntoSet
    abstract fun bindsPushSignOutCleaner(impl: PushSignOutCleaner): LocalDataCleaner
}
