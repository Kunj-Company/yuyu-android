package com.twilighty.yuyu.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import com.twilighty.yuyu.core.data.crypto.AesGcmSecretCipher
import com.twilighty.yuyu.core.data.crypto.SecretCipher
import com.twilighty.yuyu.core.data.crypto.decryptFromBase64
import com.twilighty.yuyu.core.data.crypto.encryptToBase64
import com.twilighty.yuyu.core.data.session.SessionStore
import com.twilighty.yuyu.core.data.session.SignOutReason
import com.twilighty.yuyu.core.data.session.StoredSession
import com.twilighty.yuyu.core.network.model.SessionDto
import com.twilighty.yuyu.core.network.model.UserDto
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Keystore only exists on devices, so these tests drive the same
 * AES-GCM code path with a software key ([AesGcmSecretCipher]).
 */
class SessionStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmSecretCipher { key }

    private val session = StoredSession(
        accessToken = "yma_access",
        accessTokenExpiresAt = "2030-01-01T00:15:00Z",
        refreshToken = "ymr_refresh",
        refreshTokenExpiresAt = "2030-03-01T00:00:00Z",
        user = UserDto(id = "u1", name = "Ada", email = "ada@example.test"),
    )

    @Test
    fun cipherRoundTripsAndUsesAFreshIv() {
        val a = cipher.encryptToBase64("ymr_refresh")
        val b = cipher.encryptToBase64("ymr_refresh")
        assertNotEquals(a, b)
        assertEquals("ymr_refresh", cipher.decryptFromBase64(a))
        assertFalse(a.contains("ymr_"))
    }

    @Test
    fun tamperedOrForeignCiphertextIsRejected() {
        val encrypted = java.util.Base64.getDecoder().decode(cipher.encryptToBase64("secret"))
        encrypted[encrypted.size - 1] = (encrypted.last().toInt() xor 1).toByte()
        assertNull(cipher.decryptFromBase64(java.util.Base64.getEncoder().encodeToString(encrypted)))
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNull(AesGcmSecretCipher { otherKey }.decryptFromBase64(cipher.encryptToBase64("secret")))
    }

    @Test
    fun sessionPersistsEncryptedAndReloads() = runTest {
        val file = File(tmp.root, "session.preferences_pb")
        val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val store1 = PreferenceDataStoreFactory.create(scope = scope1) { file }
        SessionStore(store1, cipher).save(session)

        // What is on disk is ciphertext only.
        val raw = store1.data.first()[stringPreferencesKey("session_v1")]!!
        assertFalse(raw.contains("yma_access"))
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("ymr_refresh"))
        scope1.cancel()

        // A new process (new DataStore + store) decrypts the same session.
        val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val reloaded = SessionStore(PreferenceDataStoreFactory.create(scope = scope2) { file }, cipher)
        assertEquals(session, reloaded.load())
        assertEquals("yma_access", reloaded.accessToken())
        assertEquals("ymr_refresh", reloaded.refreshToken())

        reloaded.onSessionInvalid("ymr_refresh")
        assertNull(reloaded.accessToken())
        assertNull(reloaded.session.value)
        scope2.cancel()
    }

    @Test
    fun undecryptableSessionLoadsAsSignedOut() = runTest {
        val file = File(tmp.root, "broken.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        SessionStore(dataStore, cipher).save(session)
        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        assertNull(SessionStore(dataStore, AesGcmSecretCipher { otherKey }).load())
        scope.cancel()
    }

    @Test
    fun keystoreFailureKeepsTheSessionInMemoryInsteadOfCrashing() = runTest {
        val file = File(tmp.root, "keystore-broken.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val broken = object : SecretCipher {
            override fun encrypt(plaintext: ByteArray): ByteArray = throw java.security.ProviderException("Keystore unavailable")
            override fun decrypt(ciphertext: ByteArray): ByteArray = throw java.security.ProviderException("Keystore unavailable")
        }
        val store = SessionStore(PreferenceDataStoreFactory.create(scope = scope) { file }, broken)
        store.save(session)
        // A token refresh saves the new session; a failing Keystore must not throw out of it.
        store.onRefreshed(
            "ymr_refresh",
            com.twilighty.yuyu.core.network.model.SessionDto(
                accessToken = "yma_new",
                accessTokenExpiresAt = "2030-01-01T00:15:00Z",
                refreshToken = "ymr_new",
                refreshTokenExpiresAt = "2030-03-01T00:00:00Z",
                user = session.user,
            ),
        )
        assertEquals("yma_new", store.accessToken())
        assertEquals("yma_new", store.load()?.accessToken)
        scope.cancel()
    }

    private fun dto(refresh: String, deviceToken: String?, email: String = "Ada@Example.test", expiresAt: String = "2030-03-01T00:00:00Z") = SessionDto(
        accessToken = "yma_$refresh",
        accessTokenExpiresAt = "2030-01-01T00:15:00Z",
        refreshToken = "ymr_$refresh",
        refreshTokenExpiresAt = expiresAt,
        user = UserDto(id = "u1", name = "Ada", email = email),
        deviceToken = deviceToken,
    )

    private fun newStore(name: String): Pair<SessionStore, CoroutineScope> {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = File(tmp.root, "$name.preferences_pb")
        return SessionStore(PreferenceDataStoreFactory.create(scope = scope) { file }, cipher) to scope
    }

    @Test
    fun deviceTokenIsKeptPerAccountEncryptedAndOutlivesSignOut() = runTest {
        val file = File(tmp.root, "device.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        val store = SessionStore(dataStore, cipher)
        store.saveSignedIn(dto("a", "ykd_first"))
        assertEquals("ykd_first", store.deviceTokenFor(" ada@example.test "))
        assertNull(store.deviceTokenFor("someone@example.test"))
        // Encrypted on disk.
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains("ykd_first"))

        // A refresh brings a fresh token, which replaces the old one.
        assertTrue(store.onRefreshed("ymr_a", dto("b", "ykd_second")))
        assertEquals("ykd_second", store.deviceTokenFor("ada@example.test"))
        // An older server sends none: the one we have is kept.
        assertTrue(store.onRefreshed("ymr_b", dto("c", null)))
        assertEquals("ykd_second", store.deviceTokenFor("ada@example.test"))

        // Signing out (or being signed out) keeps it; a new process still has it.
        store.clear()
        assertNull(store.session.value)
        assertEquals("ykd_second", SessionStore(dataStore, cipher).deviceTokenFor("ada@example.test"))

        // "Sign out everywhere" forgets it.
        store.forgetDeviceToken("ADA@example.test")
        assertNull(store.deviceTokenFor("ada@example.test"))

        // Tokens belong to one server: the same server again keeps them, another drops them.
        store.keepDeviceTokensOnlyFor("https://events.example.test/")
        store.saveSignedIn(dto("d", "ykd_third"))
        store.keepDeviceTokensOnlyFor("https://events.example.test/")
        assertEquals("ykd_third", store.deviceTokenFor("ada@example.test"))
        store.keepDeviceTokensOnlyFor("https://other.example.test/")
        assertNull(store.deviceTokenFor("ada@example.test"))
        scope.cancel()
    }

    @Test
    fun aSessionThatCannotBeSavedIsNotLeftOnDiskToBeReplayed() = runTest {
        val file = File(tmp.root, "keystore-fails-later.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { file }
        var failing = false
        val flaky = object : SecretCipher {
            override fun encrypt(plaintext: ByteArray): ByteArray =
                if (failing) throw java.security.ProviderException("Keystore unavailable") else cipher.encrypt(plaintext)
            override fun decrypt(ciphertext: ByteArray): ByteArray = cipher.decrypt(ciphertext)
        }
        val store = SessionStore(dataStore, flaky)
        store.saveSignedIn(dto("a", null))
        assertEquals("ymr_a", SessionStore(dataStore, cipher).load()?.refreshToken)

        // The refresh exchanged ymr_a; the new session can't be written.
        failing = true
        assertTrue(store.onRefreshed("ymr_a", dto("b", null)))
        assertEquals("ymr_b", store.refreshToken())
        // A restart finds no session rather than the spent ymr_a.
        assertNull(SessionStore(dataStore, cipher).load())
        scope.cancel()
    }

    @Test
    fun anEndedSessionLeavesAWipeMarkerUntilItsDataIsGone() = runTest {
        val (store, scope) = newStore("wipe-marker")
        store.saveSignedIn(dto("a", null))
        assertFalse(store.accountWipePending())
        store.onRefreshLost("ymr_a")
        assertNull(store.session.value)
        assertEquals(SignOutReason.Interrupted, store.signOutNotice.value)
        assertTrue(store.accountWipePending())
        store.accountWipeDone()
        assertFalse(store.accountWipePending())
        scope.cancel()
    }

    @Test
    fun refreshIsKeptOnlyForTheSessionThatWasRefreshed() = runTest {
        val (store, scope) = newStore("stale-refresh")
        // Signed out while the refresh was in flight: nothing comes back to life.
        assertFalse(store.onRefreshed("ymr_a", dto("b", "ykd_x")))
        assertNull(store.session.value)
        // Signed in again meanwhile: the old refresh's result does not replace the new session.
        store.saveSignedIn(dto("new", null))
        assertFalse(store.onRefreshed("ymr_old", dto("b", null)))
        assertEquals("ymr_new", store.refreshToken())
        scope.cancel()
    }

    @Test
    fun sessionEndedByTheServerSaysWhyOnce() = runTest {
        val (store, scope) = newStore("notice")
        store.saveSignedIn(dto("a", null))
        // A rejection of an older token never ends the current session.
        store.onSessionInvalid("ymr_other")
        assertEquals("ymr_a", store.refreshToken())
        assertNull(store.signOutNotice.value)

        store.onSessionInvalid("ymr_a")
        assertNull(store.session.value)
        assertEquals(SignOutReason.Ended, store.signOutNotice.value)
        // Nothing left to end: no second notice or event.
        store.dismissSignOutNotice()
        store.onSessionInvalid(null)
        assertNull(store.signOutNotice.value)

        store.saveSignedIn(dto("b", null, expiresAt = "2020-01-01T00:00:00Z"))
        store.onSessionInvalid("ymr_b")
        assertEquals(SignOutReason.Expired, store.signOutNotice.value)
        // Signing in again clears it.
        store.saveSignedIn(dto("c", null))
        assertNull(store.signOutNotice.value)
        scope.cancel()
    }
}
