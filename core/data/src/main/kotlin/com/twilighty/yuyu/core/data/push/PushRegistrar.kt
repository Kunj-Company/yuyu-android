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

    /** This build has no Firebase settings. */
    BuildUnsupported,

    /** The server is older than contract 1.10.0. */
    ServerUnsupported,

    /** The server's Android channel is off (`available.android` false). */
    ChannelOff,

    /** Couldn't tell or couldn't finish (offline, server busy, no token yet): try again later. */
    Failed,
}

/**
 * Keeps this phone registered for push with the signed-in account
 * (`POST me/push-devices`, contract 1.10.0). The server ties the phone to the
 * app session, so it registers after every sign-in, on each app start with a
 * session, and whenever Firebase hands out a new token ([onNewToken]); only
 * when this build has Firebase settings, the server has the routes and its
 * Android channel is on. The server deletes the phone on logout, logout-all
 * and session revocation; on sign-out the app also deletes its token
 * ([onSignedOut], run by the one sign-out cleanup path) so the next account
 * registers a fresh one. Tokens are never logged.
 */
@Singleton
class PushRegistrar @Inject constructor(
    private val session: PushSessionSource,
    private val repository: PushRepository,
    private val tokens: PushTokenSource,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val registeredState = MutableStateFlow(false)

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

    /** Firebase replaced the token: register the new one (if signed in). */
    fun onNewToken(token: String) {
        scope.launch { runCatching { register(token) } }
    }

    /** Registers this phone, with [knownToken] or the current token. Never throws (except cancellation). */
    suspend fun register(knownToken: String? = null): PushRegistrationResult = mutex.withLock {
        if (!tokens.isAvailable) return@withLock PushRegistrationResult.BuildUnsupported
        if (session.signedInServer() == null) return@withLock PushRegistrationResult.SignedOut
        when (repository.featureSupport()) {
            FeatureSupport.SUPPORTED -> Unit
            FeatureSupport.UNSUPPORTED -> return@withLock PushRegistrationResult.ServerUnsupported
            FeatureSupport.UNKNOWN -> return@withLock PushRegistrationResult.Failed
        }
        val devices = when (val result = repository.devices()) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return@withLock PushRegistrationResult.Failed
        }
        if (!devices.available.android) return@withLock PushRegistrationResult.ChannelOff
        val token = knownToken?.takeIf { it.isNotBlank() } ?: tokens.token() ?: return@withLock PushRegistrationResult.Failed
        when (val result = repository.register(token)) {
            is AppResult.Success -> {
                registeredState.value = true
                PushRegistrationResult.Registered
            }
            // The channel was turned off between the two calls.
            is AppResult.Failure -> if (result.error is AppError.Conflict) PushRegistrationResult.ChannelOff else PushRegistrationResult.Failed
        }
    }

    /**
     * The session ended: forget the token so nothing more is registered for this
     * account. Returns at once: deleting the token talks to Firebase, and the
     * sign-out cleanup must not wait on the network (nor be cut short by the
     * signed-in screens closing). A registration in flight is refused by the
     * server anyway, as it has no session any more.
     */
    fun onSignedOut() {
        registeredState.value = false
        // Under the lock, so the next sign-in's registration waits for the old token to go.
        if (tokens.isAvailable) scope.launch { mutex.withLock { runCatching { tokens.deleteToken() } } }
    }
}

/** Runs [PushRegistrar.onSignedOut] on every sign-out, forced or not (see [LocalDataCleaner]). */
class PushSignOutCleaner @Inject constructor(
    private val registrar: dagger.Lazy<PushRegistrar>,
) : LocalDataCleaner {
    override suspend fun clear() = registrar.get().onSignedOut()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PushDataModule {
    @Binds
    abstract fun bindsPushRepository(impl: PushRepositoryImpl): PushRepository

    @Binds
    abstract fun bindsPushSessionSource(impl: StoredPushSession): PushSessionSource

    @Binds
    @IntoSet
    abstract fun bindsPushSignOutCleaner(impl: PushSignOutCleaner): LocalDataCleaner
}
