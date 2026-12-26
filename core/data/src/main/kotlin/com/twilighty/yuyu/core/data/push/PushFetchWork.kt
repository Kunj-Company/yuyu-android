package com.twilighty.yuyu.core.data.push

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * The background fetch: unique periodic work every 15 minutes (Android's
 * shortest period; it may run later while the phone is idle), only with a
 * connection, with exponential backoff after a failure. Scheduled while
 * signed in to a server that sends the app notifications ([PushRegistrar]);
 * cancelled on sign-out and server change.
 */
@Singleton
open class PushFetchScheduler @Inject constructor(
    private val workManager: Provider<WorkManager>,
) {
    /** Keeps an already scheduled fetch (and its timing) as it is. */
    open fun schedule() {
        workManager.get().enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request())
    }

    open fun cancel() {
        workManager.get().cancelUniqueWork(WORK_NAME)
    }

    internal fun request(): PeriodicWorkRequest = PeriodicWorkRequestBuilder<PushFetchWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
        .build()

    companion object {
        const val WORK_NAME = "pull-notifications"
        const val INTERVAL_MINUTES = 15L
        const val BACKOFF_SECONDS = 30L
    }
}

@HiltWorker
class PushFetchWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val fetcher: PushFetcher,
    private val scheduler: PushFetchScheduler,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val outcome = fetcher.fetch()
        // No session any more (it ended while the app was closed): nothing to fetch for.
        if (outcome is PushFetchOutcome.SignedOut) scheduler.cancel()
        return pushWorkResult(outcome)
    }
}

/**
 * What the periodic work does after a fetch. A Retry-After wait is honoured
 * by the fetcher (it doesn't ask before then), so it counts as done.
 */
internal fun pushWorkResult(outcome: PushFetchOutcome): ListenableWorker.Result = when (outcome) {
    is PushFetchOutcome.Failed -> if (outcome.transient) ListenableWorker.Result.retry() else ListenableWorker.Result.success()
    is PushFetchOutcome.Fetched, is PushFetchOutcome.Wait, PushFetchOutcome.NotRegistered, PushFetchOutcome.SignedOut ->
        ListenableWorker.Result.success()
}
