package com.twilighty.yuyu.core.database

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every shipped schema version must upgrade to the current one without losing
 * the offline data people rely on at the door: cached tickets, the offline
 * roster and, above all, check-ins still waiting to sync. The database is never
 * built with a destructive fallback, so a missing migration would crash the app
 * on start; this test fails first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), YuyuDatabase::class.java)

    /** The version YuyuDatabase declares; its schema JSON must be committed. */
    private val latest: Int by lazy {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), YuyuDatabase::class.java).build()
        try {
            db.openHelper.readableDatabase.version
        } finally {
            db.close()
        }
    }

    @Test
    fun everyVersionUpgradesToTheLatestKeepingOfflineData() = runTest {
        for (from in 1 until latest) {
            val name = "$from-$dbName"
            helper.createDatabase(name, from).use { db ->
                db.execSQL(
                    "INSERT INTO cached_tickets (rsvpId, status, checkedInAt, registeredAt, canCancel, encryptedTicketToken, " +
                        "isUpcoming, eventId, eventSlug, eventTitle, coverImageUrl, startDateTime, endDateTime, timezone, location, " +
                        "mapLinkUrl, isOnline, accentColor, eventStatus, orgSlug, orgName, orgLogoUrl, instanceId, cachedAt) VALUES " +
                        "('r1', 'CONFIRMED', NULL, '2030-01-01T00:00:00Z', 1, 'c2VhbGVk', 1, 'e1', 'spring', 'Spring', NULL, " +
                        "'2030-05-10T17:00:00Z', NULL, 'Europe/London', NULL, NULL, 0, NULL, 'PUBLISHED', 'org', 'Org', NULL, NULL, 1)",
                )
                db.execSQL(
                    "INSERT INTO roster_rows (eventId, rsvpId, orgSlug, displayName, email, status, checkedInAt, registeredAt, " +
                        "isGuest, ticketTokenSha256, checkInDetailsJson, registrationDetailsJson, generatedAt) VALUES " +
                        "('e1', 'r2', 'org', 'Grace', NULL, 'CONFIRMED', NULL, '2030-01-01T00:00:00Z', 0, 'ab', '[]', '[]', '2030-01-01T00:00:00Z')",
                )
                db.execSQL(
                    "INSERT INTO pending_check_ins (orgSlug, eventId, rsvpId, checkedInAt, force, createdAt, clientMutationId, attempts, lastError) " +
                        "VALUES ('org', 'e1', 'r2', '2030-05-10T17:04:00Z', 0, 5, 'm-1', 0, NULL)",
                )
            }
            helper.runMigrationsAndValidate(name, latest, true).close()

            // The app's own database (with its auto-migrations) opens the upgraded file and reads the rows.
            val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), YuyuDatabase::class.java, name)
                .allowMainThreadQueries()
                .build()
            try {
                assertEquals("c2VhbGVk", db.cachedTicketDao().get("r1")?.encryptedTicketToken)
                assertEquals(listOf("m-1"), db.pendingCheckInDao().all().map { it.clientMutationId })
                assertEquals(1, db.pendingCheckInDao().observeTotalCount().first())
                assertNull(db.cachedScheduleDao().get("org", "e1"))
                // Guest lists from before version 4 carry no owning account, so 3 -> 4 clears them on
                // purpose (Migration3To4); they are downloaded again before doors open.
                assertEquals(0, db.rosterDao().count("e1"))
            } finally {
                db.close()
            }
        }
    }
}
