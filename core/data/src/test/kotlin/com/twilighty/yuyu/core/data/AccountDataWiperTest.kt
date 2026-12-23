package com.twilighty.yuyu.core.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.data.session.RoomAccountDataWiper
import com.twilighty.yuyu.core.database.YuyuDatabase
import com.twilighty.yuyu.core.database.entity.CachedTicketEntity
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The one cleanup path: account data goes; unsent check-ins stay unless the person chose to lose them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountDataWiperTest {
    private lateinit var db: YuyuDatabase
    private var cleaned = 0
    private val cleaner = object : LocalDataCleaner {
        override suspend fun clear() {
            cleaned++
        }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), YuyuDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seed() {
        db.cachedTicketDao().upsertAll(
            listOf(
                CachedTicketEntity(
                    rsvpId = "r1", status = "CONFIRMED", checkedInAt = null, registeredAt = "2027-03-01T09:00:00Z", canCancel = true,
                    encryptedTicketToken = null, isUpcoming = true, eventId = "ev1", eventSlug = "ev", eventTitle = "Event",
                    coverImageUrl = null, startDateTime = "2027-03-06T09:00:00Z", endDateTime = null, timezone = "UTC",
                    location = null, mapLinkUrl = null, isOnline = false, accentColor = null, eventStatus = null,
                    orgSlug = "org", orgName = "Org", orgLogoUrl = null, instanceId = null, cachedAt = 0,
                ),
            ),
        )
        // Another account's check-in, scanned offline and not sent yet.
        db.pendingCheckInDao().enqueue(
            PendingCheckInEntity(
                orgSlug = "org", eventId = "ev1", rsvpId = "r9", checkedInAt = "2027-03-06T09:30:00Z", force = false,
                createdAt = 1, clientMutationId = "m1", ownerUserId = "u2", ownerLabel = "bo@example.test",
            ),
        )
    }

    @Test
    fun aSessionThatEndedKeepsEveryAccountsUnsentCheckIns() = runTest {
        seed()
        RoomAccountDataWiper(db, setOf(cleaner)).wipe(keepCheckInData = true)
        assertTrue(db.cachedTicketDao().get("r1") == null)
        assertEquals(listOf("r9"), db.pendingCheckInDao().all().map { it.rsvpId })
        assertEquals(1, cleaned)
    }

    @Test
    fun aConfirmedSignOutClearsEverything() = runTest {
        seed()
        RoomAccountDataWiper(db, setOf(cleaner)).wipe(keepCheckInData = false)
        assertTrue(db.cachedTicketDao().get("r1") == null)
        assertTrue(db.pendingCheckInDao().all().isEmpty())
        assertEquals(1, cleaned)
    }
}
