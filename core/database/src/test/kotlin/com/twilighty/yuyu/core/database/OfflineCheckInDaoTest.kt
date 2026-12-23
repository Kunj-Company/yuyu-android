package com.twilighty.yuyu.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import com.twilighty.yuyu.core.database.entity.RosterMetaEntity
import com.twilighty.yuyu.core.database.entity.RosterRowEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OfflineCheckInDaoTest {
    private lateinit var db: YuyuDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), YuyuDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun row(rsvpId: String, name: String, hash: String?) = RosterRowEntity(
        eventId = "e1", rsvpId = rsvpId, orgSlug = "org", displayName = name, email = "$rsvpId@example.test",
        status = "CONFIRMED", checkedInAt = null, registeredAt = "2030-01-01T00:00:00Z", isGuest = false,
        ticketTokenSha256 = hash, checkInDetailsJson = "[]", registrationDetailsJson = "[]", generatedAt = "2030-01-02T00:00:00Z",
    )

    @Test
    fun rosterReplaceSearchAndTokenLookup() = runTest {
        val dao = db.rosterDao()
        dao.replaceRoster("e1", listOf(row("r1", "Ada", "h1"), row("r2", "Grace", "h2")))
        assertEquals("r2", dao.findByTokenHash("e1", "h2")?.rsvpId)
        assertNull(dao.findByTokenHash("e2", "h2"))
        assertEquals(listOf("Grace"), dao.search("e1", "gra").map { it.displayName })
        dao.markCheckedIn("e1", "r1", "2030-01-03T10:00:00Z")
        assertEquals("2030-01-03T10:00:00Z", dao.find("e1", "r1")?.checkedInAt)
        dao.replaceRoster("e1", listOf(row("r3", "Linus", null)))
        assertEquals(1, dao.count("e1"))
    }

    @Test
    fun pendingQueueKeepsFirstScanAndRemovesSynced() = runTest {
        val dao = db.pendingCheckInDao()
        fun pending(rsvp: String, at: String) = PendingCheckInEntity(
            orgSlug = "org", eventId = "e1", rsvpId = rsvp, checkedInAt = at, force = false,
            createdAt = 1, clientMutationId = "mutation-$rsvp-$at",
        )
        dao.enqueue(pending("r1", "10:00"))
        dao.enqueue(pending("r1", "10:05"))
        dao.enqueue(pending("r2", "10:06"))
        assertEquals(listOf("10:00", "10:06"), dao.forEvent("e1").map { it.checkedInAt })
        dao.markFailed("e1", "r2", "Not on the guest list")
        assertEquals("Not on the guest list", dao.forEvent("e1").first { it.rsvpId == "r2" }.lastError)
        dao.remove("e1", listOf("r1"))
        assertEquals(1, dao.observeTotalCount().first())
    }

    @Test
    fun perDayQueueAllowsOneEntryPerPersonAndDayAndClearsByMutationId() = runTest {
        val dao = db.pendingCheckInDao()
        fun pending(rsvp: String, day: String, owner: String = "u1") = PendingCheckInEntity(
            orgSlug = "org", eventId = "e1", rsvpId = rsvp, checkedInAt = "2030-01-0${day.last()}T10:00:00Z", force = false,
            createdAt = 1, clientMutationId = "m-$rsvp-$day", day = day, ownerUserId = owner,
        )
        dao.enqueue(pending("r1", "2030-01-01"))
        dao.enqueue(pending("r1", "2030-01-02"))
        assertEquals(-1L, dao.enqueue(pending("r1", "2030-01-02").copy(clientMutationId = "again-0001")))
        assertEquals(2, dao.forEvent("e1").size)

        dao.markFailedByMutationId("m-r1-2030-01-02", "You can't check in for a future day.")
        assertEquals(1, dao.forEvent("e1").first { it.day == "2030-01-02" }.attempts)
        dao.removeByMutationIds(listOf("m-r1-2030-01-01"))
        assertEquals(listOf("2030-01-02"), dao.forEvent("e1").map { it.day })
        assertEquals(1, dao.removeOne("e1", "r1", "2030-01-02"))
        assertEquals(0, dao.removeOne("e1", "r1", "2030-01-02"))
    }

    @Test
    fun anotherAccountsRosterIsDeletedAndQueueOwnersAreKeptOrChangedOnRequest() = runTest {
        val roster = db.rosterDao()
        fun meta(eventId: String, owner: String) = RosterMetaEntity(
            eventId = eventId, orgSlug = "org", ownerUserId = owner, generatedAt = "2030-01-02T00:00:00Z", isGrouped = false,
            dailyCheckIn = false, checkInDaysJson = null, rosterDay = null, timezone = null, checkInDayStartMinute = null,
        )
        roster.replaceRoster(meta("e1", "u1"), listOf(row("r1", "Ada", "h1").copy(passScanCodeSha256 = "p1")))
        roster.replaceRoster(meta("e2", "u2"), listOf(row("r2", "Grace", "h2").copy(eventId = "e2")))
        assertEquals("r1", roster.findByPassHash("e1", "p1")?.rsvpId)
        roster.deleteNotOwnedBy("u1")
        assertEquals(1, roster.count("e1"))
        assertEquals(0, roster.count("e2"))
        assertNull(roster.meta("e2"))

        val queue = db.pendingCheckInDao()
        fun pending(rsvp: String, owner: String) = PendingCheckInEntity(
            orgSlug = "org", eventId = "e1", rsvpId = rsvp, checkedInAt = "10:00", force = false, createdAt = 1,
            clientMutationId = "m-$rsvp-0000", ownerUserId = owner,
        )
        queue.enqueue(pending("r1", "u1"))
        queue.enqueue(pending("r2", "u2"))
        queue.enqueue(pending("r3", PendingCheckInEntity.OWNER_PRE_UPGRADE))
        queue.resolvePreUpgrade(PendingCheckInEntity.OWNER_UNKNOWN, "")
        assertEquals(1, queue.reassign("e1", PendingCheckInEntity.OWNER_UNKNOWN, "u1", "ada@example.test"))
        assertEquals(listOf("r1" to "u1", "r2" to "u2", "r3" to "u1"), queue.all().map { it.rsvpId to it.ownerUserId })
        assertEquals(1, queue.deleteOwnedBy("e1", "u2"))
        assertEquals(listOf("r1", "r3"), queue.all().map { it.rsvpId })

        roster.clearAll()
        assertEquals(0, roster.count("e1"))
        assertNull(roster.meta("e1"))
    }
}
