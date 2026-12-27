package com.twilighty.yuyu.core.data.push

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The persisted device id, shown-message ids and Retry-After wait. */
class PullNotificationStoreTest {
    private fun TestScope.store(): DataStorePullNotificationStore {
        val dir = Files.createTempDirectory("pull").toFile()
        return DataStorePullNotificationStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(dir, "settings.preferences_pb") },
        )
    }

    @Test
    fun theDeviceBelongsToOneAccount() = runTest {
        val store = store()
        store.setDeviceId(ACCOUNT, "d1")
        assertEquals("d1", store.deviceId(ACCOUNT))
        assertNull(store.deviceId("https://other.example/ u1"))
        assertNull(store.deviceId("https://yuyu.example/ u2"))
    }

    @Test
    fun anotherAccountStartsAfresh() = runTest {
        val store = store()
        store.setDeviceId(ACCOUNT, "d1")
        store.markSeen(mapOf("m1" to Long.MAX_VALUE), 0)
        store.setNotBefore(500)
        store.setDeviceId("https://yuyu.example/ u2", "d9")
        assertTrue(store.seenIds().isEmpty())
        assertEquals(0L, store.notBeforeMillis())
    }

    @Test
    fun seenIdsArePrunedByExpiry() = runTest {
        val store = store()
        store.markSeen(mapOf("old" to 1_000L, "new" to 5_000L), nowMillis = 0)
        assertEquals(setOf("old", "new"), store.seenIds())
        store.markSeen(mapOf("newer" to 9_000L), nowMillis = 2_000)
        assertEquals(setOf("new", "newer"), store.seenIds())
    }

    @Test
    fun atMostSoManyIdsAreKeptThoseExpiringLast() {
        val seen = (1..(MAX_SEEN_IDS + 10)).associate { "m$it" to it.toLong() * 1000 }
        val kept = pruneSeen(seen, nowMillis = 0)
        assertEquals(MAX_SEEN_IDS, kept.size)
        assertTrue("m${MAX_SEEN_IDS + 10}" in kept)
        assertTrue("m1" !in kept)
    }

    @Test
    fun clearingForgetsEverything() = runTest {
        val store = store()
        store.setDeviceId(ACCOUNT, "d1")
        store.markSeen(mapOf("m1" to Long.MAX_VALUE), 0)
        store.setNotBefore(500)
        store.clear()
        assertNull(store.deviceId(ACCOUNT))
        assertTrue(store.seenIds().isEmpty())
        assertEquals(0L, store.notBeforeMillis())
    }

    @Test
    fun forgettingTheDeviceKeepsTheSeenIds() = runTest {
        val store = store()
        store.setDeviceId(ACCOUNT, "d1")
        store.markSeen(mapOf("m1" to Long.MAX_VALUE), 0)
        store.clearDevice()
        assertNull(store.deviceId(ACCOUNT))
        assertEquals(setOf("m1"), store.seenIds())
    }
}
