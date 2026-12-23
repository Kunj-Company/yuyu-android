package com.twilighty.yuyu.core.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInRepository
import com.twilighty.yuyu.core.data.server.ServerStore
import com.twilighty.yuyu.core.data.session.SessionStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** Enqueues the offline check-in sync whenever the device is online. */
@Singleton
open class CheckInSyncScheduler @Inject constructor(
    private val workManager: Provider<WorkManager>,
) {
    /** Sync as soon as there is a connection. */
    open fun schedule() {
        workManager.get().enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request(0))
    }

    /**
     * Sync again after [seconds] (the server's Retry-After): it was out of
     * allowance and the rest of the queue is still waiting. Separate unique
     * work from [schedule]; `APPEND_OR_REPLACE` queues the retry behind a
     * "later" sync that is running right now (the usual caller), so a running
     * sync is never cancelled by its own retry.
     */
    open fun scheduleAfter(seconds: Long) {
        workManager.get().enqueueUniqueWork(LATER_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request(seconds.coerceAtLeast(1)))
    }

    private fun request(delaySeconds: Long) = OneTimeWorkRequestBuilder<CheckInSyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .apply { if (delaySeconds > 0) setInitialDelay(delaySeconds, TimeUnit.SECONDS) }
        .build()

    companion object {
        const val WORK_NAME = "offline-check-in-sync"
        const val LATER_WORK_NAME = "offline-check-in-sync-later"
    }
}

@HiltWorker
class CheckInSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: CheckInRepository,
    private val serverStore: ServerStore,
    private val sessionStore: SessionStore,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // A background start has no UI to load the server and session first.
        if (serverStore.server.value == null) serverStore.load()
        sessionStore.load()
        return when (val result = repository.syncAllPending()) {
            is AppResult.Success -> Result.success()
            is AppResult.Failure -> checkInSyncOutcome(result.error)
        }
    }
}

/** What the background sync does after a failed run. Nothing queued is touched in any case. */
internal fun checkInSyncOutcome(error: AppError): ListenableWorker.Result = when (error) {
    is AppError.Network, is AppError.Server -> ListenableWorker.Result.retry()
    // The repository already scheduled a retry after the server's Retry-After.
    is AppError.RateLimited -> ListenableWorker.Result.success()
    // Signed out / permission lost: keep the queue for the organiser to see, stop retrying.
    // Signing in again as the same account schedules a new sync (OfflineCheckInGuard).
    else -> ListenableWorker.Result.failure()
}
