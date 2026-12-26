package com.twilighty.yuyu.core.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.twilighty.yuyu.core.common.result.AppResult
import com.twilighty.yuyu.core.common.result.onSuccess
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.network.NetworkJson
import com.twilighty.yuyu.core.network.api.YuyuMobileApi
import com.twilighty.yuyu.core.network.capability.MobileFeature
import com.twilighty.yuyu.core.network.capability.ServerCapabilities
import com.twilighty.yuyu.core.network.error.apiCall
import com.twilighty.yuyu.core.network.model.AgendaDto
import javax.inject.Inject
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.flow.first

/**
 * Personal agenda (contract 1.8.0, docs/MOBILE_API.md "Personal agenda"): the
 * sessions a person starred for one of their own registrations, at live times
 * with clashes. Older servers don't have it: check [isAvailable] before
 * showing anything. Every answer is kept in [AgendaCache] so the agenda opens
 * offline, like tickets do.
 */
interface AgendaRepository {
    /**
     * True only when the server is known to have personal agendas. An answer
     * that couldn't be had (offline, server busy) is false and asked again next time.
     */
    suspend fun isAvailable(): Boolean

    /** `GET …/agenda`; a successful answer replaces the offline copy. */
    suspend fun agenda(rsvpId: String): AppResult<AgendaDto>

    /** The last agenda seen for [rsvpId] on this phone, or null. */
    suspend fun cachedAgenda(rsvpId: String): AgendaDto?

    /** Stars a `PublicEvent.schedule` session; CONFLICT when the event isn't live or agendas are off. */
    suspend fun star(rsvpId: String, sessionId: String): AppResult<AgendaDto>

    /** Unstars a session (works on an event that is no longer live too). */
    suspend fun unstar(rsvpId: String, sessionId: String): AppResult<AgendaDto>
}

@Singleton
class AgendaRepositoryImpl @Inject constructor(
    private val api: YuyuMobileApi,
    private val capabilities: ServerCapabilities,
    private val cache: AgendaCache,
) : AgendaRepository {
    override suspend fun isAvailable(): Boolean = capabilities.supports(MobileFeature.AGENDA)

    override suspend fun agenda(rsvpId: String): AppResult<AgendaDto> =
        apiCall { api.agenda(rsvpId) }.onSuccess { cache.put(rsvpId, it) }

    override suspend fun cachedAgenda(rsvpId: String): AgendaDto? = cache.get(rsvpId)

    override suspend fun star(rsvpId: String, sessionId: String): AppResult<AgendaDto> =
        apiCall { api.starAgendaSession(rsvpId, sessionId) }.onSuccess { cache.put(rsvpId, it) }

    override suspend fun unstar(rsvpId: String, sessionId: String): AppResult<AgendaDto> =
        apiCall { api.unstarAgendaSession(rsvpId, sessionId) }.onSuccess { cache.put(rsvpId, it) }
}

/** The agenda cache's own DataStore file (not secret: session titles and times). */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class AgendaPrefs

/**
 * Offline copies of agendas, one per registration. They belong to the
 * signed-in account, so [AgendaCacheCleaner] removes them with the account's
 * other data on every kind of sign-out and on a server change.
 */
interface AgendaCache {
    suspend fun get(rsvpId: String): AgendaDto?
    suspend fun put(rsvpId: String, agenda: AgendaDto)
    suspend fun clear()
}

class DataStoreAgendaCache @Inject constructor(
    @param:AgendaPrefs private val prefs: DataStore<Preferences>,
) : AgendaCache {
    override suspend fun get(rsvpId: String): AgendaDto? {
        val raw = runCatching { prefs.data.first()[key(rsvpId)] }.getOrNull() ?: return null
        // A copy written by another version that no longer parses is simply not there.
        return runCatching { NetworkJson.decodeFromString(AgendaDto.serializer(), raw) }.getOrNull()
    }

    override suspend fun put(rsvpId: String, agenda: AgendaDto) {
        runCatching {
            prefs.edit { prefs ->
                // A closed agenda has nothing to show offline; don't keep it.
                if (agenda.open) prefs[key(rsvpId)] = NetworkJson.encodeToString(AgendaDto.serializer(), agenda) else prefs.remove(key(rsvpId))
            }
        }
    }

    override suspend fun clear() {
        prefs.edit { it.clear() }
    }

    private fun key(rsvpId: String) = stringPreferencesKey("agenda:$rsvpId")
}

/** Removes every offline agenda when the account's local data is cleared. */
class AgendaCacheCleaner @Inject constructor(private val cache: AgendaCache) : LocalDataCleaner {
    override suspend fun clear() = cache.clear()
}
