package com.twilighty.yuyu.core.data.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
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

/** Why the server ended a session, shown once on the sign-in screen. */
enum class SignOutReason {
    /** The session reached its end (180 days after sign-in at most). */
    Expired,

    /** The server refused the session: signed out elsewhere, password changed, or revoked. */
    Ended,
}

/**
 * Encrypted session persistence: the whole session JSON is sealed with
 * AES-GCM ([SecretCipher], Android Keystore key) and the ciphertext is kept in
 * a Preferences DataStore that is excluded from backups. Tokens are mirrored
 * in memory so OkHttp interceptors can read them without blocking.
 *
 * Writes are serialised and go to disk before memory, so a rotated refresh
 * token is never used before it is saved. If it cannot be saved, the old
 * (now spent) copy is removed from disk rather than replayed after a restart.
 *
 * Known-device tokens (contract 1.6.0) live next to the session, sealed the
 * same way, one per account email. They outlive sign-out (they let the same
 * person sign in again while others are trying the account) and are removed
 * only with the account: changing or forgetting the server, or "sign out
 * everywhere", which retires them on the server anyway.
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

    /** Emits when the server rejected the session (refresh failed) and it was cleared. */
    val signedOutEvents: SharedFlow<Unit> = signedOut.asSharedFlow()

    /** Why the server last ended the session, until [dismissSignOutNotice]. */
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
    suspend fun save(session: StoredSession) = writeMutex.withLock { saveLocked(session) }

    /** A new session from sign-in: stores it and this account's device token. */
    suspend fun saveSignedIn(dto: SessionDto) = writeMutex.withLock {
        saveLocked(StoredSession.from(dto))
        rememberDeviceTokenLocked(dto)
        notice.value = null
    }

    suspend fun updateUser(user: UserDto) {
        writeMutex.withLock { state.value?.let { saveLocked(it.copy(user = user)) } }
    }

    /** Signs out locally. Device tokens stay (see the class comment). */
    suspend fun clear() = writeMutex.withLock { clearLocked() }

    override fun accessToken(): String? = state.value?.accessToken

    override fun refreshToken(): String? = state.value?.refreshToken

    override suspend fun onRefreshed(previousRefreshToken: String, session: SessionDto): Boolean = writeMutex.withLock {
        if (state.value?.refreshToken != previousRefreshToken) return@withLock false
        saveLocked(StoredSession.from(session))
        rememberDeviceTokenLocked(session)
        true
    }

    override suspend fun onSessionInvalid(rejectedRefreshToken: String?) {
        val ended = writeMutex.withLock {
            // No session (already signed out): nothing to end, nothing to announce.
            val current = state.value ?: return@withLock false
            // A newer session (signed in again meanwhile) is not the one that was refused.
            if (rejectedRefreshToken != null && current.refreshToken != rejectedRefreshToken) return@withLock false
            clearLocked()
            notice.value = if (current.hasExpired()) SignOutReason.Expired else SignOutReason.Ended
            true
        }
        if (ended) signedOut.tryEmit(Unit)
    }

    fun dismissSignOutNotice() {
        notice.value = null
    }

    /** The device token kept for [email] on this server, or null. Never log it. */
    suspend fun deviceTokenFor(email: String): String? = readDeviceTokens()[normalise(email)]

    /** Forgets the device token for [email] (it was retired on the server). */
    suspend fun forgetDeviceToken(email: String) = writeMutex.withLock {
        writeDeviceTokensLocked(readDeviceTokens() - normalise(email))
    }

    /** Forgets every device token: the account and its server were removed from the app. */
    suspend fun forgetAllDeviceTokens() = writeMutex.withLock {
        runCatching { dataStore.edit { it.remove(KEY_DEVICE_TOKENS) } }
        Unit
    }

    private suspend fun saveLocked(session: StoredSession) {
        val persisted = runCatching {
            val encrypted = cipher.encryptToBase64(NetworkJson.encodeToString(StoredSession.serializer(), session))
            dataStore.edit { it[KEY_SESSION] = encrypted }
        }.isSuccess
        // Never leave a spent refresh token on disk to be replayed after a restart.
        if (!persisted) runCatching { dataStore.edit { it.remove(KEY_SESSION) } }
        state.value = session
        loaded = true
    }

    private suspend fun clearLocked() {
        runCatching { dataStore.edit { it.remove(KEY_SESSION) } }
        state.value = null
        loaded = true
    }

    private suspend fun rememberDeviceTokenLocked(dto: SessionDto) {
        val token = dto.deviceToken?.takeIf { it.isNotBlank() } ?: return
        val email = dto.user.email?.takeIf { it.isNotBlank() } ?: return
        val key = normalise(email)
        // Newest last; keep a few accounts so a shared phone doesn't grow this forever.
        val updated = (readDeviceTokens() - key + (key to token)).entries.toList().takeLast(MAX_DEVICE_TOKENS)
        writeDeviceTokensLocked(updated.associate { it.key to it.value })
    }

    private suspend fun readDeviceTokens(): Map<String, String> =
        runCatching { dataStore.data.first()[KEY_DEVICE_TOKENS] }.getOrNull()
            ?.let { cipher.decryptFromBase64(it) }
            ?.let { runCatching { NetworkJson.decodeFromString(DEVICE_TOKENS, it) }.getOrNull() }
            .orEmpty()

    private suspend fun writeDeviceTokensLocked(tokens: Map<String, String>) {
        runCatching {
            if (tokens.isEmpty()) {
                dataStore.edit { it.remove(KEY_DEVICE_TOKENS) }
            } else {
                val encrypted = cipher.encryptToBase64(NetworkJson.encodeToString(DEVICE_TOKENS, tokens))
                dataStore.edit { it[KEY_DEVICE_TOKENS] = encrypted }
            }
        }
    }

    private fun StoredSession.hasExpired(): Boolean =
        runCatching { !Instant.parse(refreshTokenExpiresAt).isAfter(Instant.now()) }.getOrDefault(false)

    private fun normalise(email: String) = email.trim().lowercase(Locale.ROOT)

    private companion object {
        val KEY_SESSION = stringPreferencesKey("session_v1")
        val KEY_DEVICE_TOKENS = stringPreferencesKey("device_tokens_v1")
        val DEVICE_TOKENS = MapSerializer(String.serializer(), String.serializer())
        const val MAX_DEVICE_TOKENS = 5
    }
}
