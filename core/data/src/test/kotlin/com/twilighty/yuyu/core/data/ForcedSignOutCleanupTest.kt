package com.twilighty.yuyu.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.twilighty.yuyu.core.data.crypto.AesGcmSecretCipher
import com.twilighty.yuyu.core.data.session.AccountDataWiper
import com.twilighty.yuyu.core.data.session.ForcedSignOutCleanup
import com.twilighty.yuyu.core.data.session.SessionStore
import com.twilighty.yuyu.core.data.sync.OfflineCheckInGuard
import com.twilighty.yuyu.core.network.model.SessionDto
import com.twilighty.yuyu.core.network.model.UserDto
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A session the server ends takes the account's local data with it, once, keeping unsent check-ins. */
class ForcedSignOutCleanupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmSecretCipher { key }

    private class RecordingWiper : AccountDataWiper {
        val calls = mutableListOf<Boolean>()
        override suspend fun wipe(keepCheckInData: Boolean) {
            calls += keepCheckInData
        }
    }

    /** The check-in guard has its own tests (OfflineRosterTest); here it must only not break the wipe. */
    private val noGuard = dagger.Lazy<OfflineCheckInGuard> { error("no check-in guard in this test") }

    private fun dto(refresh: String) = SessionDto(
        accessToken = "yma_$refresh",
        accessTokenExpiresAt = "2030-01-01T00:15:00Z",
        refreshToken = "ymr_$refresh",
        refreshTokenExpiresAt = "2030-03-01T00:00:00Z",
        user = UserDto(id = "u1", email = "ada@example.test"),
    )

    @Test
    fun wipesAsSoonAsTheServerEndsTheSession() = runTest {
        val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = SessionStore(PreferenceDataStoreFactory.create(scope = io) { File(tmp.root, "live.preferences_pb") }, cipher)
        val wiper = RecordingWiper()
        val cleanup = ForcedSignOutCleanup(store, wiper, noGuard, backgroundScope)
        cleanup.start()
        store.saveSignedIn(dto("a"))
        yield()

        store.onSessionInvalid("ymr_a")
        var tries = 0
        while (store.accountWipePending() && tries++ < 300) {
            yield()
            Thread.sleep(10)
        }

        assertEquals(listOf(true), wiper.calls)
        io.cancel()
    }

    @Test
    fun aSessionEndedInABackgroundProcessIsWipedAtTheNextStart() = runTest {
        val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.create(scope = io) { File(tmp.root, "cold.preferences_pb") }
        // A background sync ended the session; nobody was listening.
        SessionStore(dataStore, cipher).apply {
            saveSignedIn(dto("a"))
            onSessionInvalid("ymr_a")
        }

        // Next start: a fresh store and cleanup find the marker.
        val store = SessionStore(dataStore, cipher)
        store.load()
        val wiper = RecordingWiper()
        val cleanup = ForcedSignOutCleanup(store, wiper, noGuard, backgroundScope)
        cleanup.runPending()
        cleanup.runPending()

        assertEquals(listOf(true), wiper.calls)
        assertFalse(store.accountWipePending())
        io.cancel()
    }

    @Test
    fun anExplicitSignOutNeedsNoForcedWipe() = runTest {
        val io = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store = SessionStore(PreferenceDataStoreFactory.create(scope = io) { File(tmp.root, "explicit.preferences_pb") }, cipher)
        store.saveSignedIn(dto("a"))
        store.clear()
        val wiper = RecordingWiper()
        ForcedSignOutCleanup(store, wiper, noGuard, backgroundScope).runPending()
        assertEquals(emptyList<Boolean>(), wiper.calls)
        io.cancel()
    }
}
