package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.time.EventTimeFormatter
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.network.model.PushMessageDto
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl

/** Shows a pulled message as a local notification (`:app` implements it). */
interface PulledNotificationPresenter {
    /**
     * Posts [message], which arrived for the signed-in [server]. False when it
     * couldn't be shown (Android's notification permission denied or turned off).
     */
    fun show(message: PushMessageDto, server: HttpUrl): Boolean
}

/** Wakes the foreground loop for an immediate fetch (after registering, say). */
@Singleton
class PushFetchTrigger @Inject constructor() {
    private val channel = Channel<Unit>(Channel.CONFLATED)

    fun wake() {
        channel.trySend(Unit)
    }

    /** Suspends until the next [wake] (one pending wake is kept). */
    suspend fun awaitWake() = channel.receive()
}

/** What one fetch came to. */
sealed interface PushFetchOutcome {
    /** Fetched and acknowledged; [shown] notifications were posted. */
    data class Fetched(val shown: Int) : PushFetchOutcome

    /** No session: nothing was asked. */
    data object SignedOut : PushFetchOutcome

    /** This phone isn't registered for the account (yet, or any more): nothing was asked. */
    data object NotRegistered : PushFetchOutcome

    /** The server asked to wait (Retry-After) until [untilMillis]; nothing was asked before then. */
    data class Wait(val untilMillis: Long) : PushFetchOutcome

    /** The fetch failed; [transient] failures (offline, server trouble) are worth retrying soon. */
    data class Failed(val error: AppError, val transient: Boolean) : PushFetchOutcome
}

/**
 * Fetches this phone's queued notifications, shows each once, and
 * acknowledges them (provisional contract 1.11.0). Shared by the background
 * worker and the foreground loop; one fetch at a time.
 *
 * - Never asks without a session, before a Retry-After wait is over, or
 *   without a registered device.
 * - Delivery is at least once, so ids already handled are remembered until
 *   they expire ([PullNotificationStore.markSeen]) and never shown twice.
 * - Messages past `expiresAt` are not shown.
 * - Every fetched id is acknowledged, shown or not: duplicates, expired ones,
 *   and those Android refused to post because notifications are off for the
 *   app. A message the person can't see now would otherwise come back on
 *   every fetch until it expires, keeping the queue full for nothing; turning
 *   notifications on later shows the next messages, not a backlog of stale ones.
 */
@Singleton
class PushFetcher internal constructor(
    private val session: PushSessionSource,
    private val repository: PushRepository,
    private val store: PullNotificationStore,
    private val registrar: PushRegistrar,
    private val presenter: PulledNotificationPresenter,
    private val clock: () -> Long,
) {
    @Inject
    constructor(
        session: PushSessionSource,
        repository: PushRepository,
        store: PullNotificationStore,
        registrar: PushRegistrar,
        presenter: PulledNotificationPresenter,
    ) : this(session, repository, store, registrar, presenter, System::currentTimeMillis)

    private val mutex = Mutex()

    /** One fetch → show → acknowledge round. Never throws (except cancellation). */
    suspend fun fetch(): PushFetchOutcome = mutex.withLock {
        val account = session.signedInAccount() ?: return@withLock PushFetchOutcome.SignedOut
        val notBefore = store.notBeforeMillis()
        if (clock() < notBefore) return@withLock PushFetchOutcome.Wait(notBefore)
        val deviceId = store.deviceId(account.key) ?: return@withLock PushFetchOutcome.NotRegistered

        val messages = when (val result = repository.messages(deviceId)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return@withLock failed(result.error)
        }
        if (messages.isEmpty()) return@withLock PushFetchOutcome.Fetched(0)

        val now = clock()
        val seen = store.seenIds()
        val handled = LinkedHashMap<String, Long>()
        var shown = 0
        for (message in messages) {
            if (message.id.isBlank() || message.id in handled) continue
            val expiry = EventTimeFormatter.parseInstant(message.expiresAt)?.toEpochMilli() ?: (now + DEFAULT_TTL_MILLIS)
            handled[message.id] = expiry
            if (message.id in seen || expiry <= now || message.title.isBlank()) continue
            if (runCatching { presenter.show(message, account.server) }.getOrDefault(false)) shown++
        }
        store.markSeen(handled, now)

        val ack = repository.ack(deviceId, handled.keys.toList())
        if (ack is AppResult.Failure && ack.error is AppError.RateLimited) {
            // Shown and remembered already: the next fetch after the wait acknowledges them.
            rateLimited(ack.error as AppError.RateLimited)
        }
        PushFetchOutcome.Fetched(shown)
    }

    private suspend fun failed(error: AppError): PushFetchOutcome = when (error) {
        is AppError.RateLimited -> rateLimited(error)
        is AppError.NotFound -> {
            // Removed on the website (or the session's device is gone): stop until it registers again.
            registrar.deviceGone()
            PushFetchOutcome.NotRegistered
        }
        is AppError.Unauthenticated, is AppError.NoServer -> PushFetchOutcome.SignedOut
        is AppError.Network, is AppError.Server -> PushFetchOutcome.Failed(error, transient = true)
        else -> PushFetchOutcome.Failed(error, transient = false)
    }

    private suspend fun rateLimited(error: AppError.RateLimited): PushFetchOutcome.Wait {
        val seconds = error.retryAfterSeconds?.takeIf { it > 0 } ?: DEFAULT_RETRY_AFTER_SECONDS
        val until = clock() + seconds * 1000
        store.setNotBefore(until)
        return PushFetchOutcome.Wait(until)
    }

    internal companion object {
        /** A 429 without Retry-After waits this long. */
        const val DEFAULT_RETRY_AFTER_SECONDS = 60L

        /** How long an id without `expiresAt` is remembered. */
        const val DEFAULT_TTL_MILLIS = 7 * 24 * 60 * 60 * 1000L
    }
}
