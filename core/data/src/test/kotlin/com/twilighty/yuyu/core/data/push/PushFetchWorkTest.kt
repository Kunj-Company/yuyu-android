package com.twilighty.yuyu.core.data.push

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.twilighty.yuyu.core.common.result.AppError
import java.util.concurrent.TimeUnit
import javax.inject.Provider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The periodic background fetch: how it is scheduled and cancelled, and what each fetch outcome does to it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushFetchWorkTest {
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: PushFetchScheduler

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setMinimumLoggingLevel(Log.DEBUG).setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        scheduler = PushFetchScheduler(Provider { workManager })
    }

    private fun infos() = workManager.getWorkInfosForUniqueWork(PushFetchScheduler.WORK_NAME).get()

    @Test
    fun everyFifteenMinutesWithAConnectionAndExponentialBackoff() {
        val request = scheduler.request()
        assertEquals(TimeUnit.MINUTES.toMillis(15), request.workSpec.intervalDuration)
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, request.workSpec.backoffPolicy)
        assertEquals(TimeUnit.SECONDS.toMillis(30), request.workSpec.backoffDelayDuration)
    }

    @Test
    fun schedulingTwiceKeepsOneFetch() {
        scheduler.schedule()
        val first = infos().single()
        assertEquals(WorkInfo.State.ENQUEUED, first.state)
        assertEquals(TimeUnit.MINUTES.toMillis(15), first.periodicityInfo?.repeatIntervalMillis)
        scheduler.schedule()
        // KEEP: the scheduled fetch (and its timing) stays as it was.
        assertEquals(first.id, infos().single().id)
    }

    @Test
    fun signingOutCancelsIt() {
        scheduler.schedule()
        scheduler.cancel()
        assertEquals(WorkInfo.State.CANCELLED, infos().single().state)
    }

    @Test
    fun onlyPassingFailuresAreRetried() {
        assertEquals(ListenableWorker.Result.success(), pushWorkResult(PushFetchOutcome.Fetched(3)))
        assertEquals(ListenableWorker.Result.retry(), pushWorkResult(PushFetchOutcome.Failed(AppError.Network(), transient = true)))
        assertEquals(ListenableWorker.Result.success(), pushWorkResult(PushFetchOutcome.Failed(AppError.Forbidden(), transient = false)))
        // Retry-After is honoured by the fetcher itself, so the work isn't retried early.
        assertEquals(ListenableWorker.Result.success(), pushWorkResult(PushFetchOutcome.Wait(Long.MAX_VALUE)))
        assertEquals(ListenableWorker.Result.success(), pushWorkResult(PushFetchOutcome.NotRegistered))
        assertEquals(ListenableWorker.Result.success(), pushWorkResult(PushFetchOutcome.SignedOut))
    }
}
