package com.twilighty.yuyu.core.data.push

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The foreground fetch: while the app is on screen ([run] is started and
 * cancelled with the app's lifecycle), fetch at once, then about every
 * minute, and at once when [PushFetchTrigger] wakes it (after registering).
 * Signing in starts it again for the new account; signed out it waits.
 * Failures back off (doubling, up to 15 minutes) and a Retry-After is honoured.
 */
@Singleton
class PushPollLoop internal constructor(
    private val fetcher: PushFetcher,
    private val trigger: PushFetchTrigger,
    private val session: PushSessionSource,
    private val clock: () -> Long,
) {
    @Inject
    constructor(fetcher: PushFetcher, trigger: PushFetchTrigger, session: PushSessionSource) :
        this(fetcher, trigger, session, System::currentTimeMillis)

    /** Runs until cancelled. */
    suspend fun run() {
        session.accountKey.collectLatest { key ->
            if (key == null) return@collectLatest
            var failures = 0
            while (true) {
                val outcome = fetcher.fetch()
                failures = if (outcome is PushFetchOutcome.Failed) failures + 1 else 0
                withTimeoutOrNull(nextPollDelayMillis(outcome, failures, clock())) { trigger.awaitWake() }
            }
        }
    }

    internal companion object {
        const val INTERVAL_MILLIS = 60_000L
        const val MAX_BACKOFF_MILLIS = 15 * 60_000L

        /**
         * How long to wait after [outcome]: the interval; after [failures]
         * failures in a row the interval doubled for each (at most 15 minutes);
         * the server's Retry-After when it is longer than the interval.
         */
        fun nextPollDelayMillis(outcome: PushFetchOutcome, failures: Int, nowMillis: Long): Long = when (outcome) {
            is PushFetchOutcome.Failed -> {
                val doublings = (failures - 1).coerceIn(0, 10)
                (INTERVAL_MILLIS shl doublings).coerceAtMost(MAX_BACKOFF_MILLIS)
            }
            is PushFetchOutcome.Wait -> (outcome.untilMillis - nowMillis).coerceAtLeast(INTERVAL_MILLIS)
            is PushFetchOutcome.Fetched, PushFetchOutcome.NotRegistered, PushFetchOutcome.SignedOut -> INTERVAL_MILLIS
        }
    }
}
