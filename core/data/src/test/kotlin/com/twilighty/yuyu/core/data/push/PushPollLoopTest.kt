package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The foreground loop: at once, then every minute, at once when woken; backs off and honours Retry-After. */
@OptIn(ExperimentalCoroutinesApi::class)
class PushPollLoopTest {
    private val session = FakeSession()
    private val repository = FakePushRepository()
    private val store = MemoryPullStore().apply {
        accountKey = ACCOUNT
        device = "d1"
    }
    private val trigger = PushFetchTrigger()

    private fun TestScope.startLoop() {
        val clock = { testScheduler.currentTime }
        val registrar = PushRegistrar(session, repository, store, RecordingScheduler(), trigger, backgroundScope)
        val fetcher = PushFetcher(session, repository, store, registrar, RecordingPresenter(), clock)
        val loop = PushPollLoop(fetcher, trigger, session, clock)
        backgroundScope.launch { loop.run() }
        runCurrent()
    }

    private val fetches get() = repository.fetches.size

    @Test
    fun fetchesAtOnceThenEveryMinute() = runTest {
        startLoop()
        assertEquals(1, fetches)
        advanceTimeBy(59_000)
        assertEquals(1, fetches)
        advanceTimeBy(1_001)
        assertEquals(2, fetches)
        advanceTimeBy(60_000)
        assertEquals(3, fetches)
    }

    @Test
    fun aWakeUpFetchesAtOnce() = runTest {
        startLoop()
        advanceTimeBy(10_000)
        trigger.wake()
        runCurrent()
        assertEquals(2, fetches)
        // The minute starts again from the wake-up.
        advanceTimeBy(59_000)
        assertEquals(2, fetches)
        advanceTimeBy(1_001)
        assertEquals(3, fetches)
    }

    @Test
    fun signedOutItWaitsAndSigningInFetchesAtOnce() = runTest {
        session.key.value = null
        startLoop()
        advanceTimeBy(5 * 60_000)
        assertEquals(0, fetches)
        session.key.value = ACCOUNT
        runCurrent()
        assertEquals(1, fetches)
    }

    @Test
    fun signingOutStopsTheLoop() = runTest {
        startLoop()
        session.key.value = null
        advanceTimeBy(5 * 60_000)
        assertEquals(1, fetches)
    }

    @Test
    fun failuresBackOff() = runTest {
        repository.messageAnswers.addLast(AppResult.Failure(AppError.Network()))
        startLoop()
        assertEquals(1, fetches)
        advanceTimeBy(60_001)
        assertEquals(2, fetches)
        // Second failure in a row: two minutes.
        advanceTimeBy(119_000)
        assertEquals(2, fetches)
        advanceTimeBy(1_001)
        assertEquals(3, fetches)
        // Then four.
        advanceTimeBy(240_001)
        assertEquals(4, fetches)
    }

    @Test
    fun retryAfterIsWaitedOut() = runTest {
        repository.messageAnswers.addLast(AppResult.Failure(AppError.RateLimited(retryAfterSeconds = 300)))
        repository.messageAnswers.addLast(AppResult.Success(emptyList()))
        startLoop()
        assertEquals(1, fetches)
        advanceTimeBy(299_000)
        assertEquals(1, fetches)
        advanceTimeBy(1_001)
        assertEquals(2, fetches)
    }

    @Test
    fun delays() {
        val now = 1_000_000L
        assertEquals(60_000L, PushPollLoop.nextPollDelayMillis(PushFetchOutcome.Fetched(0), 0, now))
        assertEquals(60_000L, PushPollLoop.nextPollDelayMillis(PushFetchOutcome.NotRegistered, 0, now))
        val failed = PushFetchOutcome.Failed(AppError.Server(), transient = true)
        assertEquals(60_000L, PushPollLoop.nextPollDelayMillis(failed, 1, now))
        assertEquals(120_000L, PushPollLoop.nextPollDelayMillis(failed, 2, now))
        assertEquals(15 * 60_000L, PushPollLoop.nextPollDelayMillis(failed, 9, now))
        // A short Retry-After still waits the interval; a long one is honoured.
        assertEquals(60_000L, PushPollLoop.nextPollDelayMillis(PushFetchOutcome.Wait(now + 5_000), 0, now))
        assertEquals(600_000L, PushPollLoop.nextPollDelayMillis(PushFetchOutcome.Wait(now + 600_000), 0, now))
    }
}
