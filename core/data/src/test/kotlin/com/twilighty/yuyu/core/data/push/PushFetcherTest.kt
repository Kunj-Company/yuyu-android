package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import java.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fetch → show → acknowledge, with dedupe, expiry, Retry-After and the session rules. */
class PushFetcherTest {
    private var now = Instant.parse("2026-12-26T12:00:00Z").toEpochMilli()
    private val session = FakeSession()
    private val repository = FakePushRepository()
    private val store = MemoryPullStore().apply {
        accountKey = ACCOUNT
        device = "d1"
    }
    private val scheduler = RecordingScheduler()
    private val presenter = RecordingPresenter()

    private fun TestScope.fetcher(): PushFetcher {
        val registrar = PushRegistrar(session, repository, store, scheduler, PushFetchTrigger(), backgroundScope)
        return PushFetcher(session, repository, store, registrar, presenter) { now }
    }

    private fun answer(vararg messages: com.twilighty.yuyu.core.network.model.PushMessageDto) {
        repository.messageAnswers.addLast(AppResult.Success(messages.toList()))
    }

    @Test
    fun showsEachMessageOnItsServerAndAcknowledgesThem() = runTest {
        answer(message("m1"), message("m2", tag = "event-e1"))
        val outcome = fetcher().fetch()
        assertEquals(PushFetchOutcome.Fetched(2), outcome)
        assertEquals(listOf("d1"), repository.fetches)
        assertEquals(listOf("m1", "m2"), presenter.shown.map { it.id })
        assertEquals("event-e1", presenter.shown[1].tag)
        assertEquals(listOf(session.server, session.server), presenter.servers)
        assertEquals(listOf("d1" to listOf("m1", "m2")), repository.acks)
    }

    @Test
    fun aMessageFetchedAgainIsNotShownTwice() = runTest {
        // The first acknowledgement got lost: the server sends m1 again with a new one.
        repository.ackResult = AppResult.Failure(AppError.Network())
        answer(message("m1"))
        answer(message("m1"), message("m2"))
        val fetcher = fetcher()
        fetcher.fetch()
        repository.ackResult = AppResult.Success(Unit)
        assertEquals(PushFetchOutcome.Fetched(1), fetcher.fetch())
        assertEquals(listOf("m1", "m2"), presenter.shown.map { it.id })
        // Both are acknowledged again, the repeat included.
        assertEquals(listOf("m1", "m2"), repository.acks.last().second)
    }

    @Test
    fun theSameIdTwiceInOneAnswerIsShownOnce() = runTest {
        answer(message("m1"), message("m1"))
        assertEquals(PushFetchOutcome.Fetched(1), fetcher().fetch())
        assertEquals(listOf("m1"), repository.acks.single().second)
    }

    @Test
    fun anExpiredMessageIsAcknowledgedButNotShown() = runTest {
        answer(message("old", expiresAt = "2026-12-26T11:59:59.000Z"), message("new"))
        assertEquals(PushFetchOutcome.Fetched(1), fetcher().fetch())
        assertEquals(listOf("new"), presenter.shown.map { it.id })
        assertEquals(listOf("old", "new"), repository.acks.single().second)
        // Only unexpired ids are remembered.
        assertEquals(setOf("new"), store.seen.keys)
    }

    @Test
    fun rememberedIdsArePrunedOnceTheyExpire() = runTest {
        answer(message("m1", expiresAt = "2026-12-26T13:00:00.000Z"))
        answer(message("m2", expiresAt = "2026-12-27T13:00:00.000Z"))
        val fetcher = fetcher()
        fetcher.fetch()
        assertEquals(setOf("m1"), store.seen.keys)
        now = Instant.parse("2026-12-26T14:00:00Z").toEpochMilli()
        fetcher.fetch()
        assertEquals(setOf("m2"), store.seen.keys)
    }

    @Test
    fun withNotificationsOffMessagesAreStillAcknowledged() = runTest {
        presenter.allowed = false
        answer(message("m1"), message("m2"))
        assertEquals(PushFetchOutcome.Fetched(0), fetcher().fetch())
        assertEquals(listOf("m1", "m2"), repository.acks.single().second)
        assertEquals(setOf("m1", "m2"), store.seen.keys)
    }

    @Test
    fun nothingIsAskedWithoutASession() = runTest {
        session.key.value = null
        assertEquals(PushFetchOutcome.SignedOut, fetcher().fetch())
        assertTrue(repository.fetches.isEmpty())
    }

    @Test
    fun nothingIsAskedWithoutARegisteredDevice() = runTest {
        store.device = null
        assertEquals(PushFetchOutcome.NotRegistered, fetcher().fetch())
        assertTrue(repository.fetches.isEmpty())
    }

    @Test
    fun anotherAccountsDeviceIsNotUsed() = runTest {
        session.key.value = "https://yuyu.example/ u2"
        assertEquals(PushFetchOutcome.NotRegistered, fetcher().fetch())
        assertTrue(repository.fetches.isEmpty())
    }

    @Test
    fun retryAfterIsHonoured() = runTest {
        repository.messageAnswers.addLast(AppResult.Failure(AppError.RateLimited(retryAfterSeconds = 120)))
        val fetcher = fetcher()
        val until = now + 120_000
        assertEquals(PushFetchOutcome.Wait(until), fetcher.fetch())
        assertEquals(until, store.notBefore)

        // Before the wait is over, nothing is asked.
        now += 60_000
        assertEquals(PushFetchOutcome.Wait(until), fetcher.fetch())
        assertEquals(1, repository.fetches.size)

        // After it, the next fetch goes out.
        repository.messageAnswers.clear()
        now += 61_000
        assertEquals(PushFetchOutcome.Fetched(0), fetcher.fetch())
        assertEquals(2, repository.fetches.size)
    }

    @Test
    fun aRateLimitWithoutRetryAfterWaitsAMinute() = runTest {
        repository.messageAnswers.addLast(AppResult.Failure(AppError.RateLimited()))
        assertEquals(PushFetchOutcome.Wait(now + 60_000), fetcher().fetch())
    }

    @Test
    fun aRateLimitedAcknowledgementWaitsToo() = runTest {
        answer(message("m1"))
        repository.ackResult = AppResult.Failure(AppError.RateLimited(retryAfterSeconds = 30))
        assertEquals(PushFetchOutcome.Fetched(1), fetcher().fetch())
        assertEquals(now + 30_000, store.notBefore)
    }

    @Test
    fun aDeviceTheServerDoesntKnowStopsFetching() = runTest {
        repository.messageAnswers.addLast(AppResult.Failure(AppError.NotFound()))
        assertEquals(PushFetchOutcome.NotRegistered, fetcher().fetch())
        assertNull(store.device)
        assertEquals(1, scheduler.cancelled)
    }

    @Test
    fun failuresSayWhetherToRetrySoon() = runTest {
        val fetcher = fetcher()
        repository.messageAnswers.addLast(AppResult.Failure(AppError.Network()))
        assertEquals(PushFetchOutcome.Failed(AppError.Network(), transient = true), fetcher.fetch())
        repository.messageAnswers.clear()
        repository.messageAnswers.addLast(AppResult.Failure(AppError.Forbidden()))
        assertEquals(PushFetchOutcome.Failed(AppError.Forbidden(), transient = false), fetcher.fetch())
        repository.messageAnswers.clear()
        repository.messageAnswers.addLast(AppResult.Failure(AppError.Unauthenticated()))
        assertEquals(PushFetchOutcome.SignedOut, fetcher.fetch())
        assertTrue(presenter.shown.isEmpty())
        assertTrue(repository.acks.isEmpty())
    }

    @Test
    fun anEmptyQueueNeedsNoAcknowledgement() = runTest {
        assertEquals(PushFetchOutcome.Fetched(0), fetcher().fetch())
        assertTrue(repository.acks.isEmpty())
    }
}
