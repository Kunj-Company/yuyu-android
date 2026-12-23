package com.twilighty.yuyu.core.data

import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.repository.CheckInRepositoryImpl
import com.twilighty.yuyu.core.data.sync.CheckInSyncScheduler
import com.twilighty.yuyu.core.data.sync.OfflineCheckInOwner
import com.twilighty.yuyu.core.database.dao.PendingCheckInDao
import com.twilighty.yuyu.core.database.dao.RosterDao
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.SyncCheckInsRequest
import com.twilighty.yuyu.core.network.model.SyncCheckInsResultDto
import com.twilighty.yuyu.core.network.model.SyncFailureDto
import java.lang.reflect.Proxy
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response
import javax.inject.Provider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The server accepts 1–500 check-ins per `POST …/check-in/sync`; the queue must go up in batches. */
class CheckInSyncBatchingTest {
    private class InMemoryPendingDao(rows: List<PendingCheckInEntity>) : PendingCheckInDao {
        val rows = rows.toMutableList()
        override fun observeForEvent(eventId: String): Flow<List<PendingCheckInEntity>> = flowOf(rows.filter { it.eventId == eventId })
        override fun observeTotalCount(): Flow<Int> = flowOf(rows.size)
        override suspend fun all() = rows.sortedBy { it.createdAt }
        override suspend fun forEvent(eventId: String) = rows.filter { it.eventId == eventId }.sortedBy { it.createdAt }
        override suspend fun enqueue(checkIn: PendingCheckInEntity): Long {
            rows += checkIn
            return rows.size.toLong()
        }
        override suspend fun remove(eventId: String, rsvpIds: List<String>) {
            rows.removeAll { it.eventId == eventId && it.rsvpId in rsvpIds }
        }
        override suspend fun markFailed(eventId: String, rsvpId: String, error: String?) {
            val i = rows.indexOfFirst { it.eventId == eventId && it.rsvpId == rsvpId }
            if (i >= 0) rows[i] = rows[i].copy(attempts = rows[i].attempts + 1, lastError = error)
        }
        override suspend fun clear() = rows.clear()
        override suspend fun removeByMutationIds(mutationIds: List<String>) {
            rows.removeAll { it.clientMutationId in mutationIds }
        }
        override suspend fun removeOne(eventId: String, rsvpId: String, day: String): Int {
            val before = rows.size
            rows.removeAll { it.eventId == eventId && it.rsvpId == rsvpId && it.day == day }
            return before - rows.size
        }
        override suspend fun markFailedByMutationId(mutationId: String, error: String?) {
            val i = rows.indexOfFirst { it.clientMutationId == mutationId }
            if (i >= 0) rows[i] = rows[i].copy(attempts = rows[i].attempts + 1, lastError = error)
        }
        override suspend fun resolvePreUpgrade(ownerUserId: String, ownerLabel: String) {
            rows.replaceAll { if (it.ownerUserId == PendingCheckInEntity.OWNER_PRE_UPGRADE) it.copy(ownerUserId = ownerUserId, ownerLabel = ownerLabel) else it }
        }
        override suspend fun reassign(eventId: String, fromOwner: String, toOwner: String, toLabel: String): Int {
            var n = 0
            rows.replaceAll { if (it.eventId == eventId && it.ownerUserId == fromOwner) it.copy(ownerUserId = toOwner, ownerLabel = toLabel).also { n++ } else it }
            return n
        }
        override suspend fun deleteOwnedBy(eventId: String, ownerUserId: String): Int {
            val before = rows.size
            rows.removeAll { it.eventId == eventId && it.ownerUserId == ownerUserId }
            return before - rows.size
        }
    }

    /** Fake server: rsvp ids divisible by 7 fail, by 5 are already checked in, the rest sync. */
    private class FakeServer {
        val requests = mutableListOf<SyncCheckInsRequest>()
        var failOnRequest: Int? = null

        /** Writes left in the per-user allowance; items beyond it come back "Too many check-ins to sync…". */
        var allowance = Int.MAX_VALUE

        /** Answer the whole request with 429 and this Retry-After. */
        var rateLimitRetryAfter: String? = null

        /** Answer like a per-day event: settled entries by mutation id, failures with their ids. */
        var perDay = false

        val api: YuyuMobileApi = Proxy.newProxyInstance(
            YuyuMobileApi::class.java.classLoader,
            arrayOf(YuyuMobileApi::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "syncCheckIns" -> {
                    val request = args!![2] as SyncCheckInsRequest
                    requests += request
                    rateLimitRetryAfter?.let { retryAfter ->
                        val body = """{"ok":false,"error":{"code":"RATE_LIMITED","message":"Too many requests."}}"""
                        throw HttpException(
                            Response.error<Any>(
                                body.toResponseBody(),
                                okhttp3.Response.Builder()
                                    .code(429).message("Too Many Requests").protocol(Protocol.HTTP_1_1)
                                    .header("Retry-After", retryAfter)
                                    .request(Request.Builder().url("https://yuyu.example/").build())
                                    .build(),
                            ),
                        )
                    }
                    if (requests.size == failOnRequest) {
                        ApiEnvelope<SyncCheckInsResultDto>(
                            ok = false,
                            error = buildJsonObject {
                                put("code", "INTERNAL_ERROR")
                                put("message", "Something broke.")
                            },
                        )
                    } else {
                        val n = { id: String -> id.removePrefix("r").toInt() }
                        val synced = mutableListOf<String>()
                        val already = mutableListOf<String>()
                        val failed = mutableListOf<SyncFailureDto>()
                        val completed = mutableListOf<String>()
                        for (item in request.checkIns) {
                            val id = item.rsvpId
                            val mutation = item.clientMutationId.takeIf { perDay }
                            when {
                                n(id) % 7 == 0 -> failed += SyncFailureDto(id, "Not eligible", mutation, item.day)
                                n(id) % 5 == 0 -> {
                                    already += id
                                    completed += item.clientMutationId!!
                                }
                                allowance <= 0 -> failed += SyncFailureDto(id, OVER, mutation, item.day)
                                else -> {
                                    allowance--
                                    synced += id
                                    completed += item.clientMutationId!!
                                }
                            }
                        }
                        ApiEnvelope(ok = true, data = SyncCheckInsResultDto(synced, already, failed, completed.takeIf { perDay }))
                    }
                }
                "toString" -> "FakeYuyuMobileApi"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                else -> error("Unexpected call: ${method.name}")
            }
        } as YuyuMobileApi
    }

    /** Sync never reads the roster except its (absent) per-day facts. */
    private val unusedRosterDao = Proxy.newProxyInstance(
        RosterDao::class.java.classLoader,
        arrayOf(RosterDao::class.java),
    ) { _, method, _ -> if (method.name == "meta") null else error("Unexpected roster call: ${method.name}") } as RosterDao

    /** Records retries instead of using WorkManager. */
    private class RecordingScheduler : CheckInSyncScheduler(Provider { error("WorkManager is not used by sync") }) {
        val later = mutableListOf<Long>()
        override fun schedule() = Unit
        override fun scheduleAfter(seconds: Long) {
            later += seconds
        }
    }

    private val scheduler = RecordingScheduler()
    private val owner = OfflineCheckInOwner.of { "u1" }

    private fun repository(server: FakeServer, dao: PendingCheckInDao) =
        CheckInRepositoryImpl(server.api, unusedRosterDao, dao, scheduler, owner)

    private fun queue(count: Int, eventId: String = "ev1") = (1..count).map { i ->
        PendingCheckInEntity(
            orgSlug = "org",
            eventId = eventId,
            rsvpId = "r$i",
            checkedInAt = "2026-10-21T10:00:00Z",
            force = false,
            createdAt = i.toLong(),
            clientMutationId = if (eventId == "ev1") "mutation-$i" else "$eventId-mutation-$i",
            ownerUserId = "u1",
        )
    }

    @Test
    fun theQueueGoesUpInBatchesOfAHundredAndEveryResultIsApplied() = runTest {
        val total = 253
        val dao = InMemoryPendingDao(queue(total) + queue(3, eventId = "other"))
        val server = FakeServer()
        val repository = repository(server, dao)

        val result = repository.syncPending("org", "ev1")

        assertEquals(listOf(100, 100, 53), server.requests.map { it.checkIns.size })
        assertTrue(server.requests.all { it.checkIns.size <= CheckInRepositoryImpl.MAX_SYNC_BATCH })
        val sent = server.requests.flatMap { r -> r.checkIns.map { it.rsvpId } }
        assertEquals((1..total).map { "r$it" }, sent) // in queue order, each once
        assertEquals((1..total).map { "mutation-$it" }, server.requests.flatMap { r -> r.checkIns.map { it.clientMutationId } })
        // Whole-event entries never send `day` (older servers refuse unknown keys).
        assertTrue(server.requests.flatMap { it.checkIns }.all { it.day == null })

        val data = (result as AppResult.Success).data
        val failedIds = (1..total).filter { it % 7 == 0 }.map { "r$it" }
        assertEquals(failedIds, data.failed.map { it.rsvpId })
        assertEquals((1..total).filter { it % 7 != 0 && it % 5 == 0 }.map { "r$it" }, data.alreadyCheckedInIds)
        assertEquals(total - failedIds.size - data.alreadyCheckedInIds.size, data.syncedIds.size)

        // Only the failed rows remain for this event, each marked once; the other event is untouched.
        val left = dao.forEvent("ev1")
        assertEquals(failedIds, left.map { it.rsvpId })
        assertTrue(left.all { it.attempts == 1 && it.lastError == "Not eligible" })
        assertEquals(3, dao.forEvent("other").size)
        assertTrue(scheduler.later.isEmpty())
    }

    @Test
    fun failedBatchStopsTheSyncAndKeepsTheRestQueued() = runTest {
        val dao = InMemoryPendingDao(queue(253))
        val server = FakeServer().apply { failOnRequest = 2 }
        val repository = repository(server, dao)

        val result = repository.syncPending("org", "ev1")

        assertTrue((result as AppResult.Failure).error is AppError.Server)
        assertEquals(2, server.requests.size) // no third batch after the error
        // The first batch was applied; batches two and three are still queued, untouched.
        val firstBatchFailed = (1..100).filter { it % 7 == 0 }.map { "r$it" }
        val left = dao.forEvent("ev1")
        assertEquals(firstBatchFailed + (101..253).map { "r$it" }, left.map { it.rsvpId })
        assertTrue(left.filter { it.rsvpId.removePrefix("r").toInt() > 100 }.all { it.attempts == 0 && it.lastError == null })

        // The retry sends only what is left, with the same idempotency keys.
        server.failOnRequest = null
        server.requests.clear()
        val retry = repository.syncPending("org", "ev1")
        assertTrue(retry is AppResult.Success)
        assertEquals(listOf(100, left.size - 100), server.requests.map { it.checkIns.size })
        assertEquals(left.map { it.rsvpId }, server.requests.flatMap { r -> r.checkIns.map { it.rsvpId } })
        assertEquals(left.map { it.clientMutationId }, server.requests.flatMap { r -> r.checkIns.map { it.clientMutationId } })
    }

    @Test
    fun itemsOverTheServersAllowanceStayQueuedUntouchedAndARetryIsScheduled() = runTest {
        val dao = InMemoryPendingDao(queue(400))
        val server = FakeServer().apply { allowance = 100 }
        val repository = repository(server, dao)

        val result = repository.syncPending("org", "ev1")

        // The second batch ran out of allowance, so the third and fourth were never sent.
        assertEquals(listOf(100, 100), server.requests.map { it.checkIns.size })
        assertTrue(result is AppResult.Success)
        assertEquals(listOf(CheckInRepositoryImpl.RATE_LIMIT_RETRY_SECONDS), scheduler.later)
        // Nothing was dropped: every entry the server didn't settle is still queued,
        // and the ones it had no allowance for carry no error or attempt.
        val left = dao.forEvent("ev1")
        val over = left.filter { it.lastError == null }
        assertTrue(over.all { it.attempts == 0 })
        assertEquals((1..200).count { it % 7 == 0 } + over.size, left.size)
        assertTrue(over.map { it.rsvpId.removePrefix("r").toInt() }.containsAll((201..400).toList()))

        // A minute later the rest goes up, with the same keys.
        server.allowance = Int.MAX_VALUE
        server.requests.clear()
        repository.syncPending("org", "ev1")
        val keys = server.requests.flatMap { r -> r.checkIns.map { it.clientMutationId } }
        assertTrue(keys.containsAll(over.map { it.clientMutationId }))
        assertEquals((1..400).filter { it % 7 == 0 }.map { "r$it" }, dao.forEvent("ev1").map { it.rsvpId })
    }

    @Test
    fun aWholeRequest429KeepsTheQueueAndRetriesAfterRetryAfter() = runTest {
        val dao = InMemoryPendingDao(queue(30))
        val server = FakeServer().apply { rateLimitRetryAfter = "90" }
        val repository = repository(server, dao)

        val result = repository.syncPending("org", "ev1")

        val error = (result as AppResult.Failure).error as AppError.RateLimited
        assertEquals(90L, error.retryAfterSeconds)
        assertEquals(listOf(90L), scheduler.later)
        assertEquals(30, dao.forEvent("ev1").size)
        assertTrue(dao.forEvent("ev1").all { it.attempts == 0 && it.lastError == null })

        // The background sync stops at the first 429 instead of hitting the server for every event.
        dao.rows += queue(2, eventId = "ev2")
        server.requests.clear()
        val all = repository.syncAllPending()
        assertTrue((all as AppResult.Failure).error is AppError.RateLimited)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun perDayAnswersClearTheQueuePerEntry() = runTest {
        // r1 queued for two days; r14 fails (divisible by 7) on one day.
        fun entry(rsvp: String, day: String, at: Long) = PendingCheckInEntity(
            orgSlug = "org", eventId = "ev1", rsvpId = rsvp, checkedInAt = "2027-03-0${day.last()}T10:00:00Z", force = false,
            createdAt = at, clientMutationId = "m-$rsvp-$day", day = "2027-03-0${day.last()}", ownerUserId = "u1",
        )
        val dao = InMemoryPendingDao(listOf(entry("r1", "d6", 1), entry("r1", "d7", 2), entry("r14", "d6", 3)))
        val server = FakeServer().apply { perDay = true }
        val repository = repository(server, dao)

        val result = repository.syncPending("org", "ev1") as AppResult.Success

        assertEquals(listOf("2027-03-06", "2027-03-07", "2027-03-06"), server.requests.single().checkIns.map { it.day })
        assertEquals(listOf("m-r1-d6", "m-r1-d7"), result.data.completedMutationIds)
        val left = dao.forEvent("ev1").single()
        assertEquals("m-r14-d6", left.clientMutationId)
        assertEquals("Not eligible", left.lastError)
    }

    @Test
    fun anotherAccountsQueueIsNeverSent() = runTest {
        val mine = queue(2)
        val unknown = queue(1).map { it.copy(rsvpId = "r3", clientMutationId = "mutation-3", createdAt = 3, ownerUserId = PendingCheckInEntity.OWNER_UNKNOWN) }
        val theirs = queue(1).map { it.copy(rsvpId = "r4", clientMutationId = "mutation-4", ownerUserId = "u2", createdAt = 4) }
        val dao = InMemoryPendingDao(mine + unknown + theirs)
        val server = FakeServer()

        repository(server, dao).syncPending("org", "ev1")
        repository(server, dao).syncAllPending()

        // Only u1's own entries go up; the unknown account's and u2's stay, untouched.
        assertEquals(listOf("r1", "r2"), server.requests.single().checkIns.map { it.rsvpId })
        assertEquals(listOf("r3", "r4"), dao.forEvent("ev1").map { it.rsvpId })

        // Signed out: nothing is sent and nothing is dropped.
        server.requests.clear()
        val signedOut = CheckInRepositoryImpl(server.api, unusedRosterDao, dao, scheduler, OfflineCheckInOwner.of { null })
        assertTrue((signedOut.syncPending("org", "ev1") as AppResult.Failure).error is AppError.Unauthenticated)
        assertTrue(server.requests.isEmpty())
        assertEquals(listOf("r3", "r4"), dao.forEvent("ev1").map { it.rsvpId })
    }

    @Test
    fun runningOutOfAllowanceStopsTheWholeRunAcrossEvents() = runTest {
        val dao = InMemoryPendingDao(queue(150) + queue(20, eventId = "ev2").map { it.copy(createdAt = it.createdAt + 1_000) })
        val server = FakeServer().apply { allowance = 50 }

        val result = repository(server, dao).syncAllPending()

        // ev1's second batch was refused for allowance: ev2 is not tried in this run.
        assertTrue(result is AppResult.Success)
        assertEquals(1, server.requests.size)
        assertEquals(20, dao.forEvent("ev2").size)
        assertEquals(listOf(CheckInRepositoryImpl.RATE_LIMIT_RETRY_SECONDS), scheduler.later)
    }

    private companion object {
        const val OVER = "Too many check-ins to sync at once. The rest will sync in a minute."
    }
}
