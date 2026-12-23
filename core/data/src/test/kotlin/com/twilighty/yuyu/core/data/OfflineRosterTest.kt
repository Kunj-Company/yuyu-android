package com.twilighty.yuyu.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.data.crypto.sha256Hex
import com.twilighty.yuyu.core.data.repository.AuthRepository
import com.twilighty.yuyu.core.data.repository.CheckInRepositoryImpl
import com.twilighty.yuyu.core.data.repository.OfflineCodeMatch
import com.twilighty.yuyu.core.data.repository.SessionState
import com.twilighty.yuyu.core.data.repository.WaitingCheckIns
import com.twilighty.yuyu.core.data.sync.CheckInSyncScheduler
import com.twilighty.yuyu.core.data.sync.OfflineCheckInGuard
import com.twilighty.yuyu.core.data.sync.OfflineCheckInOwner
import com.twilighty.yuyu.core.database.YuyuDatabase
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.model.ApiEnvelope
import com.twilighty.yuyu.core.network.model.RosterDto
import com.twilighty.yuyu.core.network.model.SyncCheckInsRequest
import com.twilighty.yuyu.core.network.model.SyncCheckInsResultDto
import java.lang.reflect.Proxy
import java.time.Instant
import javax.inject.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The offline roster against a real (in-memory) Room database: contract 1.4.0
 * hashes, event-group passes, per-day check-in (1.1.0), older servers, and the
 * roster and queue staying with the account that owns them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineRosterTest {
    private lateinit var db: YuyuDatabase
    private var rosterJson = ""
    private val syncRequests = mutableListOf<SyncCheckInsRequest>()
    private var userId: String? = "u1"
    private val scheduled = mutableListOf<String>()

    private val scheduler = object : CheckInSyncScheduler(Provider { error("no WorkManager in tests") }) {
        override fun schedule() {
            scheduled += "now"
        }

        override fun scheduleAfter(seconds: Long) {
            scheduled += "after $seconds"
        }
    }

    private val api = Proxy.newProxyInstance(YuyuMobileApi::class.java.classLoader, arrayOf(YuyuMobileApi::class.java)) { proxy, method, args ->
        when (method.name) {
            "checkInRoster" -> NetworkJson.decodeFromString(ApiEnvelope.serializer(RosterDto.serializer()), rosterJson)
            "syncCheckIns" -> {
                val request = args!![2] as SyncCheckInsRequest
                syncRequests += request
                ApiEnvelope(ok = true, data = SyncCheckInsResultDto(syncedIds = request.checkIns.map { it.rsvpId }))
            }
            "toString" -> "FakeApi"
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.get(0)
            else -> error("Unexpected call: ${method.name}")
        }
    } as YuyuMobileApi

    private lateinit var repository: CheckInRepositoryImpl

    private val ticket = "tkSecretToken0123456789"
    private val pass = "yyp_" + "A".repeat(30)
    private val otherPass = "yyp_" + "B".repeat(30)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), YuyuDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = CheckInRepositoryImpl(api, db.rosterDao(), db.pendingCheckInDao(), scheduler, OfflineCheckInOwner.of("ada@example.test") { userId })
    }

    @After
    fun tearDown() = db.close()

    private fun row(id: String, extra: String) =
        """{"rsvpId":"$id","displayName":"Guest $id","email":"$id@example.org","status":"CONFIRMED","checkedInAt":null,
           "registeredAt":"2027-03-01T09:00:00.000Z","isGuest":false$extra,"checkInDetails":[],"registrationDetails":[]}"""

    private fun roster(rows: List<String>, extra: String = "") =
        """{"ok":true,"data":{"generatedAt":"2027-03-06T08:00:00.000Z"$extra,"rows":[${rows.joinToString(",")}]}}"""

    /** Every text column of every saved table, to prove no raw bearer value reached the disk. */
    private fun savedText(): String = buildString {
        for (table in listOf("roster_rows", "roster_meta", "pending_check_ins")) {
            db.openHelper.readableDatabase.query("SELECT * FROM $table").use { c ->
                while (c.moveToNext()) for (i in 0 until c.columnCount) append(runCatching { c.getString(i) }.getOrNull()).append('|')
            }
        }
    }

    @Test
    fun serverHashesAreStoredAndMatchedAndRawCodesNeverReachTheDisk() = runTest {
        rosterJson = roster(
            listOf(
                // Contract 1.4.0: hashes plus the deprecated raw values.
                row("r1", ""","ticketToken":"$ticket","ticketTokenHash":"${sha256Hex(ticket)}""""),
                row("r2", ""","ticketToken":"tkOtherToken987654321","ticketTokenHash":"${sha256Hex("tkOtherToken987654321")}","passScanCode":"$pass","passScanCodeHash":"${sha256Hex(pass)}""""),
                // A future server that has dropped the raw fields.
                row("r3", ""","ticketTokenHash":"${sha256Hex("tkHashOnly0000000000")}""""),
            ),
            extra = ""","isGrouped":true""",
        )
        assertEquals(3, (repository.downloadRoster("org", "ev1") as AppResult.Success).data.count)

        val disk = savedText()
        listOf(ticket, "tkOtherToken987654321", pass).forEach { assertFalse("raw code on disk", disk.contains(it)) }

        // Any form the server accepts resolves to the same guest.
        listOf(ticket, "https://yuyu.example/ticket/$ticket", "/ticket/$ticket?src=qr").forEach {
            assertEquals(it, "r1", repository.findOfflineByCode("ev1", it)?.rsvpId)
        }
        assertEquals("r3", repository.findOfflineByCode("ev1", "tkHashOnly0000000000")?.rsvpId)
        // Event-group pass QR, raw or as a link.
        assertEquals("r2", (repository.matchOfflineCode("ev1", pass) as OfflineCodeMatch.Found).guest.rsvpId)
        assertEquals("r2", repository.findOfflineByCode("ev1", "https://yuyu.example/p/$pass")?.rsvpId)
        // A pass this list doesn't have, at a grouped event: only the server can decide.
        assertEquals(OfflineCodeMatch.PassNeedsConnection, repository.matchOfflineCode("ev1", otherPass))
        // An unknown ticket is simply not found.
        assertEquals(OfflineCodeMatch.NotFound, repository.matchOfflineCode("ev1", "tkUnknownToken000000"))
    }

    @Test
    fun anOlderServerWithoutHashesStillMatchesAndPassesOutsideAGroupAreNotFound() = runTest {
        rosterJson = roster(listOf(row("r1", ""","ticketToken":"$ticket""""), row("r2", ""","ticketToken":"tkOther000000000000","passScanCode":"$pass"""")))
        repository.downloadRoster("org", "ev1")

        assertFalse(savedText().contains(ticket))
        assertEquals("r1", repository.findOfflineByCode("ev1", ticket)?.rsvpId)
        assertEquals("r2", repository.findOfflineByCode("ev1", pass)?.rsvpId)
        // No `isGrouped`: an unknown pass is just not found.
        assertEquals(OfflineCodeMatch.NotFound, repository.matchOfflineCode("ev1", otherPass))
        // A malformed server hash is ignored in favour of hashing the raw token.
        rosterJson = roster(listOf(row("r1", ""","ticketToken":"$ticket","ticketTokenHash":"NOT-A-HASH"""")))
        repository.downloadRoster("org", "ev1")
        assertEquals("r1", repository.findOfflineByCode("ev1", ticket)?.rsvpId)
    }

    @Test
    fun perDayRostersCheckPeopleInForTodaysDay() = runTest {
        rosterJson = roster(
            listOf(row("r1", ""","ticketTokenHash":"${sha256Hex(ticket)}","dayCheckIns":{"2027-03-06":"2027-03-06T09:30:00.000Z"}""")),
            extra = ""","dailyCheckIn":true,"checkInDays":[{"date":"2027-03-06","number":1,"label":"Day 1"},{"date":"2027-03-07","number":2,"label":"Day 2"}],
                "rosterDay":"2027-03-06","timezone":"Asia/Kolkata","checkInDayStartMinute":240""",
        )
        // Day 1, 10:00 in Kolkata: already in for today.
        repository.clock = { Instant.parse("2027-03-06T04:30:00Z") }
        repository.downloadRoster("org", "ev1")
        val day1 = repository.findOfflineByCode("ev1", ticket)!!
        assertEquals("2027-03-06", day1.checkInDay)
        assertEquals("2027-03-06T09:30:00.000Z", day1.checkedInAt)

        // Day 2, 03:00 in Kolkata: before the 04:00 day start, so still day 1.
        repository.clock = { Instant.parse("2027-03-06T21:30:00Z") }
        assertEquals("2027-03-06", repository.findOfflineByCode("ev1", ticket)!!.checkInDay)

        // Day 2 after 04:00: not in yet today, so they can be checked in again.
        repository.clock = { Instant.parse("2027-03-07T03:30:00Z") }
        val day2 = repository.findOfflineByCode("ev1", ticket)!!
        assertEquals("2027-03-07", day2.checkInDay)
        assertNull(day2.checkedInAt)
        repository.recordOfflineCheckIn("org", "ev1", "r1", force = false)
        assertNotNull(repository.findOfflineByCode("ev1", ticket)!!.checkedInAt)
        val queued = db.pendingCheckInDao().forEvent("ev1").single()
        assertEquals("2027-03-07", queued.day)
        assertEquals("u1", queued.ownerUserId)

        // The sync sends the day it was queued for.
        repository.syncPending("org", "ev1")
        assertEquals("2027-03-07", syncRequests.single().checkIns.single().day)
        assertTrue(db.pendingCheckInDao().forEvent("ev1").isEmpty())

        // Undo of an unsynced day-2 entry clears only day 2.
        repository.recordOfflineCheckIn("org", "ev1", "r1", force = false)
        assertTrue(repository.undoOfflineCheckIn("ev1", "r1"))
        assertNull(repository.findOfflineByCode("ev1", ticket)!!.checkedInAt)
        repository.clock = { Instant.parse("2027-03-06T04:30:00Z") }
        assertEquals("2027-03-06T09:30:00.000Z", repository.findOfflineByCode("ev1", ticket)!!.checkedInAt)
    }

    @Test
    fun anotherAccountSigningInNeverLosesOrSendsTheFirstAccountsCheckIns() = runTest {
        rosterJson = roster(listOf(row("r1", ""","ticketTokenHash":"${sha256Hex(ticket)}""""), row("r2", ""","ticketTokenHash":"${sha256Hex("tk2222222222")}"""")))
        repository.downloadRoster("org", "ev1")
        repository.recordOfflineCheckIn("org", "ev1", "r1", force = false)
        assertEquals("ada@example.test", db.pendingCheckInDao().all().single().ownerLabel)
        val guard = guard(this)

        // The session ended without an explicit sign-out: the guest list goes, the queue stays.
        guard.onAccount(OfflineCheckInGuard.Account.None)
        assertEquals(0, db.rosterDao().count("ev1"))
        assertEquals(1, db.pendingCheckInDao().forEvent("ev1").size)

        // Someone else signs in: u1's queued check-in is kept, shown as waiting for u1, and never sent as u2.
        userId = "u2"
        guard.onAccount(OfflineCheckInGuard.Account.User("u2", "grace@example.test"))
        assertEquals(1, db.pendingCheckInDao().all().size)
        assertTrue(repository.observePending("ev1").first().isEmpty())
        assertEquals(listOf(WaitingCheckIns("u1", "ada@example.test", 1)), repository.observeWaitingForOtherAccounts("ev1").first())
        repository.downloadRoster("org", "ev1")
        repository.recordOfflineCheckIn("org", "ev1", "r2", force = false)
        repository.syncAllPending()
        assertEquals(listOf(listOf("r2")), syncRequests.map { r -> r.checkIns.map { it.rsvpId } })
        // u2 can't discard u1's entries by accident from their own queue, only on an explicit request.
        assertEquals(0, repository.discardWaiting("ev1", "u2"))
        assertEquals(1, db.pendingCheckInDao().all().size)

        // u1 signs back in: their entry is theirs again and syncs.
        userId = "u1"
        scheduled.clear()
        guard.onAccount(OfflineCheckInGuard.Account.User("u1", "ada@example.test"))
        assertEquals(listOf("now"), scheduled)
        repository.syncAllPending()
        assertEquals(listOf("r1"), syncRequests.last().checkIns.map { it.rsvpId })
        assertTrue(db.pendingCheckInDao().all().isEmpty())
    }

    @Test
    fun discardingAnotherAccountsCheckInsTakesAnExplicitRequest() = runTest {
        repository.recordOfflineCheckIn("org", "ev1", "r1", force = false)
        userId = "u2"
        assertEquals(1, repository.observeWaitingForOtherAccounts("ev1").first().single().count)
        assertEquals(1, repository.discardWaiting("ev1", "u1"))
        assertTrue(db.pendingCheckInDao().all().isEmpty())
    }

    private suspend fun enqueuePreUpgrade() = db.pendingCheckInDao().enqueue(
        PendingCheckInEntity(
            orgSlug = "org", eventId = "ev1", rsvpId = "r9", checkedInAt = "2027-03-06T10:00:00Z", force = false,
            createdAt = 1, clientMutationId = "legacy-0001", ownerUserId = PendingCheckInEntity.OWNER_PRE_UPGRADE,
        ),
    )

    @Test
    fun preUpgradeCheckInsBelongToTheSessionThatSurvivedTheUpgrade() = runTest {
        enqueuePreUpgrade()
        val guard = guard(this)
        guard.onAccount(OfflineCheckInGuard.Account.Unknown)
        guard.onAccount(OfflineCheckInGuard.Account.User("u1", "ada@example.test"))
        assertEquals("u1", db.pendingCheckInDao().all().single().ownerUserId)
    }

    @Test
    fun preUpgradeCheckInsWithNoSurvivingSessionWaitForAnExplicitChoice() = runTest {
        enqueuePreUpgrade()
        val guard = guard(this)
        // Nobody was signed in after the upgrade; then someone signs in.
        guard.onAccount(OfflineCheckInGuard.Account.None)
        guard.onAccount(OfflineCheckInGuard.Account.User("u1", "ada@example.test"))
        val row = db.pendingCheckInDao().all().single()
        assertEquals(PendingCheckInEntity.OWNER_UNKNOWN, row.ownerUserId)
        repository.syncAllPending()
        assertTrue("never sent without a choice", syncRequests.isEmpty())
        assertTrue(repository.observeWaitingForOtherAccounts("ev1").first().single().unknownAccount)

        // The person chooses to send them as their own.
        assertEquals(1, repository.claimUnknownWaiting("ev1"))
        repository.syncAllPending()
        assertEquals(listOf("r9"), syncRequests.single().checkIns.map { it.rsvpId })
    }

    @Test
    fun theGuardIgnoresTheLoadingStateAndClearsGuestListsWhenSignedOut() = runTest {
        rosterJson = roster(listOf(row("r1", ""","ticketTokenHash":"${sha256Hex(ticket)}"""")))
        repository.downloadRoster("org", "ev1")
        val state = MutableStateFlow<SessionState>(SessionState.Loading)
        val guard = guard(backgroundScope, state)
        guard.start()
        advanceUntilIdle()
        assertEquals("loading leaves the list alone", 1, db.rosterDao().count("ev1"))
        state.value = SessionState.SignedOut("https://yuyu.example/".toHttpUrl())
        // Room runs its queries on its own threads: let the guard's collector finish.
        var cleared = false
        repeat(100) {
            if (!cleared) {
                advanceUntilIdle()
                cleared = db.rosterDao().count("ev1") == 0
                if (!cleared) Thread.sleep(20)
            }
        }
        assertTrue(cleared)
    }

    @Test
    fun downloadingARosterNeedsASignedInAccount() = runTest {
        userId = null
        rosterJson = roster(listOf(row("r1", ""","ticketTokenHash":"${sha256Hex(ticket)}"""")))
        assertTrue(repository.downloadRoster("org", "ev1") is AppResult.Failure)
        assertEquals(0, db.rosterDao().count("ev1"))
    }

    private fun guard(scope: CoroutineScope, state: Flow<SessionState> = flowOf(SessionState.Loading)) = OfflineCheckInGuard(
        Proxy.newProxyInstance(AuthRepository::class.java.classLoader, arrayOf(AuthRepository::class.java)) { _, method, _ ->
            if (method.name == "getSessionState") state else error("Unexpected auth call: ${method.name}")
        } as AuthRepository,
        db.rosterDao(),
        db.pendingCheckInDao(),
        scheduler,
        scope,
    )
}
