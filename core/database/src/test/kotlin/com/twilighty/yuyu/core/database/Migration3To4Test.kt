package com.twilighty.yuyu.core.database

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.twilighty.yuyu.core.database.entity.PendingCheckInEntity
import java.io.File
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A real version-3 database file (built from the committed `3.json`, as the
 * released app created it) opened by the current [YuyuDatabase]: Room runs
 * the 3 → 4 auto-migration and its spec, then validates the result against
 * version 4. Queued check-ins must survive; old guest lists are dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Migration3To4Test {
    private lateinit var file: File

    @Before
    fun setUp() {
        file = File.createTempFile("yuyu-v3-", ".db").also { it.delete() }
    }

    @After
    fun tearDown() {
        listOf("", "-journal", "-wal", "-shm").forEach { File(file.path + it).delete() }
    }

    private fun schema(version: Int): JSONObject {
        val relative = "schemas/com.twilighty.yuyu.core.database.YuyuDatabase/$version.json"
        val candidates = listOf(File(relative), File("core/database/$relative"))
        return JSONObject(candidates.first { it.exists() }.readText()).getJSONObject("database")
    }

    private fun createVersion3() {
        val v3 = schema(3)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = v3.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = v3.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL(
                "INSERT INTO roster_rows (eventId, rsvpId, orgSlug, displayName, email, status, checkedInAt, registeredAt, " +
                    "isGuest, ticketTokenSha256, checkInDetailsJson, registrationDetailsJson, generatedAt) VALUES " +
                    "('e1', 'r2', 'org', 'Grace', NULL, 'CONFIRMED', NULL, '2030-01-01T00:00:00Z', 0, 'ab', '[]', '[]', '2030-01-01T00:00:00Z')",
            )
            db.execSQL(
                "INSERT INTO pending_check_ins (orgSlug, eventId, rsvpId, checkedInAt, force, createdAt, clientMutationId, attempts, lastError) " +
                    "VALUES ('org', 'e1', 'r2', '2030-05-10T17:04:00Z', 0, 5, 'm-1', 2, 'Not eligible')",
            )
            db.version = 3
        }
    }

    @Test
    fun version3UpgradesKeepingQueuedCheckInsAndDroppingOldGuestLists() = runTest {
        createVersion3()
        val db = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), YuyuDatabase::class.java, file.path)
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(4, db.openHelper.writableDatabase.version)
            val queued = db.pendingCheckInDao().all().single()
            assertEquals("m-1", queued.clientMutationId)
            assertEquals(2, queued.attempts)
            assertEquals("Not eligible", queued.lastError)
            assertEquals("", queued.day)
            // Nobody knows yet whose it is: OfflineCheckInGuard settles that at the next start.
            assertEquals(PendingCheckInEntity.OWNER_PRE_UPGRADE, queued.ownerUserId)
            // Version 3 lists lack pass fingerprints and per-day facts: asked to download again.
            assertEquals(0, db.rosterDao().count("e1"))
            assertNull(db.rosterDao().meta("e1"))
            // One entry per person and day from now on.
            db.pendingCheckInDao().enqueue(queued.copy(id = 0, day = "2030-05-11", clientMutationId = "m-2"))
            assertEquals(2, db.pendingCheckInDao().forEvent("e1").size)
        } finally {
            db.close()
        }
    }
}
