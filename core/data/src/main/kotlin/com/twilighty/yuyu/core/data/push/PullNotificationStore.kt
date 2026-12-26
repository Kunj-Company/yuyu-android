package com.twilighty.yuyu.core.data.push

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.twilighty.yuyu.core.data.di.SettingsPrefs
import com.twilighty.yuyu.core.network.NetworkJson
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable

/**
 * What pulling notifications keeps on the phone: this account's device id, the
 * ids of recent messages already shown (so an unacknowledged message fetched
 * again isn't shown twice), and the server's Retry-After. Nothing here is
 * secret; all of it goes with the account on sign-out ([clear]).
 */
interface PullNotificationStore {
    /** The device registered for [accountKey] (`<server> <userId>`), or null. */
    suspend fun deviceId(accountKey: String): String?

    suspend fun setDeviceId(accountKey: String, deviceId: String)

    /** Forgets the device (the server no longer knows it). */
    suspend fun clearDevice()

    /** Ids of messages already handled whose expiry hasn't passed. */
    suspend fun seenIds(): Set<String>

    /** Records handled messages ([expiries]: id to its expiry in epoch millis) and drops the expired ones. */
    suspend fun markSeen(expiries: Map<String, Long>, nowMillis: Long)

    /** Don't ask the server before this time (epoch millis; 0 when free to ask). */
    suspend fun notBeforeMillis(): Long

    suspend fun setNotBefore(millis: Long)

    /** Sign-out or server change: forget everything. */
    suspend fun clear()
}

@Serializable
internal data class PullState(
    val accountKey: String? = null,
    val deviceId: String? = null,
    /** Message id to its expiry (epoch millis). */
    val seen: Map<String, Long> = emptyMap(),
    val notBefore: Long = 0,
)

@Singleton
class DataStorePullNotificationStore @Inject constructor(
    @param:SettingsPrefs private val dataStore: DataStore<Preferences>,
) : PullNotificationStore {
    private suspend fun read(): PullState {
        val encoded = runCatching { dataStore.data.first()[KEY] }.getOrNull() ?: return PullState()
        return runCatching { NetworkJson.decodeFromString(PullState.serializer(), encoded) }.getOrDefault(PullState())
    }

    private suspend fun update(transform: (PullState) -> PullState) {
        runCatching {
            dataStore.edit { prefs ->
                val current = prefs[KEY]
                    ?.let { runCatching { NetworkJson.decodeFromString(PullState.serializer(), it) }.getOrNull() }
                    ?: PullState()
                prefs[KEY] = NetworkJson.encodeToString(PullState.serializer(), transform(current))
            }
        }
    }

    override suspend fun deviceId(accountKey: String): String? =
        read().takeIf { it.accountKey == accountKey }?.deviceId

    override suspend fun setDeviceId(accountKey: String, deviceId: String) = update {
        // Another account's ids and wait don't carry over.
        if (it.accountKey == accountKey) it.copy(deviceId = deviceId) else PullState(accountKey = accountKey, deviceId = deviceId)
    }

    override suspend fun clearDevice() = update { it.copy(deviceId = null) }

    override suspend fun seenIds(): Set<String> = read().seen.keys

    override suspend fun markSeen(expiries: Map<String, Long>, nowMillis: Long) = update {
        it.copy(seen = pruneSeen(it.seen + expiries, nowMillis))
    }

    override suspend fun notBeforeMillis(): Long = read().notBefore

    override suspend fun setNotBefore(millis: Long) = update { it.copy(notBefore = millis) }

    override suspend fun clear() {
        runCatching { dataStore.edit { it.remove(KEY) } }
    }

    private companion object {
        val KEY = stringPreferencesKey("pull_notifications")
    }
}

/** At most this many ids are remembered (a fetch returns about 50). */
internal const val MAX_SEEN_IDS = 500

/** Keeps the ids whose expiry hasn't passed, at most [MAX_SEEN_IDS] (those expiring last). */
internal fun pruneSeen(seen: Map<String, Long>, nowMillis: Long): Map<String, Long> =
    seen.filterValues { it > nowMillis }
        .entries.sortedByDescending { it.value }
        .take(MAX_SEEN_IDS)
        .associate { it.key to it.value }
