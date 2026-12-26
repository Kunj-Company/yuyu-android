package com.twilighty.yuyu.core.data.push

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.twilighty.yuyu.core.data.di.SettingsPrefs
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * Device-level push settings (not the account's: those live on the server).
 * Kept across sign-outs, so a phone whose owner said "Not now" is not asked
 * again after someone else signs in.
 */
@Singleton
class PushPreferences @Inject constructor(
    @param:SettingsPrefs private val dataStore: DataStore<Preferences>,
) {
    /** Whether the app already asked for notification permission on its own. */
    val permissionAsked: Flow<Boolean> = dataStore.data
        .map { it[KEY_PERMISSION_ASKED] == true }
        .catch { emit(false) }

    suspend fun markPermissionAsked() {
        runCatching { dataStore.edit { it[KEY_PERMISSION_ASKED] = true } }
    }

    private companion object {
        val KEY_PERMISSION_ASKED = booleanPreferencesKey("push_permission_asked")
    }
}
