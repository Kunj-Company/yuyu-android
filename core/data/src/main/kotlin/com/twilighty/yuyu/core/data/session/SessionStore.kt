package com.twilighty.yuyu.core.data.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.twilighty.yuyu.core.data.crypto.SecretCipher
import com.twilighty.yuyu.core.data.crypto.decryptFromBase64
import com.twilighty.yuyu.core.data.crypto.encryptToBase64
import com.twilighty.yuyu.core.data.di.SessionPrefs
import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.auth.SessionTokenStore
import com.twilighty.yuyu.core.network.model.SessionDto
import com.twilighty.yuyu.core.network.model.UserDto
import java.time.Instant
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** The persisted session. Tokens are secrets: never log this object. */
@Serializable
data class StoredSession(
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: String,
    val user: UserDto,
) {
    override fun toString(): String = "StoredSession(user=${user.id})"

    companion object {
        fun from(dto: SessionDto) = StoredSession(
            accessToken = dto.accessToken,
            accessTokenExpiresAt = dto.accessTokenExpiresAt,
            refreshToken = dto.refreshToken,
            refreshTokenExpiresAt = dto.refreshTokenExpiresAt,
            user = dto.user,
        )
    }
}

/** Why the session ended without the person signing out, shown once on the sign-in screen. */
enum class SignOutReason {
    /** The session reached its end (180 days after sign-in at most). */
    Expired,

    /** The server refused the session: signed out elsewhere, password changed, or revoked. */
    Ended,

    /** A token refresh reached the server but its answer was lost, so the session can't be continued safely. */
    Interrupted,
}

/**
 * Encrypted session persistence: the whole session JSON is sealed with
 * AES-GCM ([SecretCipher], Android Keystore key) and the ciphertext is kept in
 * a Preferences DataStore that is excluded from backups. Tokens are mirrored
 * in memory so OkHttp interceptors can read them without blocking.
 *
 * Writes are serialised and go to disk before memory, so a rotated refresh
 * token is never used before it is saved. If it cannot be saved, the old
 * (now spent) copy is removed from disk rather than sent again after a restart.
 *
 * Device tokens (when the server supplies them) live next to the session,
 * sealed the same way, one per account email, for one server at a time. They
 * outlive sign-out and "Change server" back to the same server, and are
 * dropped when a different server is chosen or after "Sign out everywhere".
 *
 * When the session ends without the person signing out, a marker is written
 * in the same disk write that removes it, so the account's local data is wiped
 * even if that happens in a background process ([accountWipePending]).
 */
@Singleton
class SessionStore @Inject constructor(
    @param:SessionPrefs private val dataStore: DataStore<Preferences>,
    private val cipher: SecretCipher,
) : SessionTokenStore {
    private val state = MutableStateFlow<StoredSession?>(null)
    private val loadMutex = Mutex()
    private val writeMutex = Mutex()

    @Volatile
    private var loaded = false

    private val signedOut = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val notice = MutableStateFlow<SignOutReason?>(null)

    val session: StateFlow<StoredSession?> = state.asStateFlow()

    /** Emits when the session ended without the person signing out, after it was cleared. */
    val signedOutEvents: SharedFlow<Unit> = signedOut.asSharedFlow()

    /** Why the session last ended that way, until [dismissSignOutNotice]. */
    val signOutNotice: StateFlow<SignOutReason?> = notice.asStateFlow()

    /** Reads the encrypted session from disk once. Call before the first API request. */
    suspend fun load(): StoredSession? = loadMutex.withLock {
        if (!loaded) {
            // An unreadable store means "signed out", never a crash at launch.
            val encoded = runCatching { dataStore.data.first()[KEY_SESSION] }.getOrNull()
            state.value = encoded
                ?.let { cipher.decryptFromBase64(it) }
                ?.let { runCatching { NetworkJson.decodeFromString(StoredSession.serializer(), it) }.getOrNull() }
            loaded = true
        }
        state.value
    }

    /**
     * Persists [session], then keeps it in memory. If the Keystore or disk fails
     * the session still works until the app closes (the user signs in again
     * next time) instead of crashing, e.g. inside a token refresh.
     */
    suspend fun save(session: StoredSession) = writeMutex.withLock { saveLocked(session, null) }

    /** A new session from sign-in: stores it and this account's device token in one write. */
    suspend fun saveSignedIn(dto: SessionDto) = writeMutex.withLock {
        saveLocked(StoredSession.from(dto), dto)
        notice.value = null
    }

    suspend fun updateUser(user: UserDto) {
        writeMutex.withLock { state.value?.let { saveLocked(it.copy(user = user), null) } }
    }

    /** Signs out locally. Device tokens stay (see the class comment). */
    suspend fun clear() = writeMutex.withLock {
        runCatching { dataStore.edit { it.remove(KEY_SESSION) } }
        state.value = null
        loaded = true
    }

    override fun accessToken(): String? = state.value?.accessToken

    override fun refreshToken(): String? = state.value?.refreshToken

    override suspend fun onRefreshed(previousRefreshToken: String, session: SessionDto): Boolean = writeMutex.withLock {
        if (state.value?.refreshToken != previousRefreshToken) return@withLock false
        saveLocked(StoredSession.from(session), session)
        true
    }

    override suspend fun onSessionInvalid(rejectedRefreshToken: String?) = endSession(rejectedRefreshToken, lost = false)

    override suspend fun onRefreshLost(spentRefreshToken: String) = endSession(spentRefreshToken, lost = true)

    private suspend fun endSession(refreshToken: String?, lost: Boolean) {
        val ended = writeMutex.withLock {
            // No session (already signed out): nothing to end, nothing to announce.
            val current = state.value ?: return@withLock false
            // A newer session (signed in again meanwhile) is not the one that ended.
            if (refreshToken != null && current.refreshToken != refreshToken) return@withLock false
            runCatching {
                dataStore.edit {
                    it.remove(KEY_SESSION)
                    it[KEY_WIPE_PENDING] = true
                }
            }
            state.value = null
            loaded = true
            notice.value = when {
                lost -> SignOutReason.Interrupted
                current.hasExpired() -> SignOutReason.Expired
                else -> SignOutReason.Ended
            }
            true
        }
        if (ended) signedOut.tryEmit(Unit)
    }

    fun dismissSignOutNotice() {
        notice.value = null
    }

    /** True when a session ended without the person signing out and its local data is not wiped yet. */
    suspend fun accountWipePending(): Boolean =
        runCatching { dataStore.data.first()[KEY_WIPE_PENDING] }.getOrNull() == true

    /** The signed-out account's local data has been wiped. */
    suspend fun accountWipeDone() = writeMutex.withLock {
        runCatching { dataStore.edit { it.remove(KEY_WIPE_PENDING) } }
        Unit
    }

    /** The device token kept for [email] on the current server, or null. Never log it. */
    suspend fun deviceTokenFor(email: String): String? =
        decodeTokens(runCatching { dataStore.data.first()[KEY_DEVICE_TOKENS] }.getOrNull())[normalise(email)]

    /** Forgets the device token for [email] (it was retired on the server). */
    suspend fun forgetDeviceToken(email: String) = writeMutex.withLock {
        runCatching {
            dataStore.edit { prefs ->
                val tokens = decodeTokens(prefs[KEY_DEVICE_TOKENS]) - normalise(email)
                if (tokens.isEmpty()) prefs.remove(KEY_DEVICE_TOKENS) else prefs[KEY_DEVICE_TOKENS] = encodeTokens(tokens)
            }
        }
        Unit
    }

    /**
     * Device tokens belong to one server: when [server] is not the one they were
     * kept for, they are dropped. Choosing the same server again keeps them.
     */
    suspend fun keepDeviceTokensOnlyFor(server: String) = writeMutex.withLock {
        runCatching {
            dataStore.edit { prefs ->
                if (prefs[KEY_DEVICE_TOKENS_SERVER] != server) {
                    prefs.remove(KEY_DEVICE_TOKENS)
                    prefs[KEY_DEVICE_TOKENS_SERVER] = server
                }
            }
        }
        Unit
    }

    /** Session and (from [dto]) the account's device token, in one disk write, then memory. */
    private suspend fun saveLocked(session: StoredSession, dto: SessionDto?) {
        val persisted = runCatching {
            val encrypted = cipher.encryptToBase64(NetworkJson.encodeToString(StoredSession.serializer(), session))
            val token = dto?.deviceToken?.takeIf { it.isNotBlank() }
            val email = dto?.user?.email?.takeIf { it.isNotBlank() }?.let(::normalise)
            dataStore.edit { prefs ->
                prefs[KEY_SESSION] = encrypted
                if (token != null && email != null) {
                    val tokens = decodeTokens(prefs[KEY_DEVICE_TOKENS])
                    if (tokens[email] != token) {
                        // Newest last; keep a few accounts so a shared phone doesn't grow this forever.
                        val updated = (tokens - email + (email to token)).entries.toList().takeLast(MAX_DEVICE_TOKENS)
                        prefs[KEY_DEVICE_TOKENS] = encodeTokens(updated.associate { it.key to it.value })
                    }
                }
            }
        }.isSuccess
        // Never leave a spent refresh token on disk to be sent again after a restart.
        if (!persisted) runCatching { dataStore.edit { it.remove(KEY_SESSION) } }
        state.value = session
        loaded = true
    }

    private fun decodeTokens(encoded: String?): Map<String, String> =
        encoded
            ?.let { cipher.decryptFromBase64(it) }
            ?.let { runCatching { NetworkJson.decodeFromString(DEVICE_TOKENS, it) }.getOrNull() }
            .orEmpty()

    private fun encodeTokens(tokens: Map<String, String>): String =
        cipher.encryptToBase64(NetworkJson.encodeToString(DEVICE_TOKENS, tokens))

    private fun StoredSession.hasExpired(): Boolean =
        runCatching { !Instant.parse(refreshTokenExpiresAt).isAfter(Instant.now()) }.getOrDefault(false)

    private fun normalise(email: String) = email.trim().lowercase(Locale.ROOT)

    private companion object {
        val KEY_SESSION = stringPreferencesKey("session_v1")
        val KEY_DEVICE_TOKENS = stringPreferencesKey("device_tokens_v1")
        val KEY_DEVICE_TOKENS_SERVER = stringPreferencesKey("device_tokens_server_v1")
        val KEY_WIPE_PENDING = booleanPreferencesKey("account_wipe_pending_v1")
        val DEVICE_TOKENS = MapSerializer(String.serializer(), String.serializer())
        const val MAX_DEVICE_TOKENS = 5
    }
}
