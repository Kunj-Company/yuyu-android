package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.data.server.ServerStore
import com.twilighty.yuyu.core.data.session.SessionStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import okhttp3.HttpUrl

/** The signed-in account: its [server] and `<server> <userId>` as [key]. */
data class PushAccount(val server: HttpUrl, val key: String)

/** The signed-in account as notification registration and fetching see it. */
interface PushSessionSource {
    /**
     * `<server> <userId>` while signed in, null while signed out. Changes on
     * every sign-in (signing out in between makes it null), not on a token refresh.
     */
    val accountKey: Flow<String?>

    /**
     * The signed-in account, or null when signed out. Loads the stored server
     * and session first when this process hasn't yet (a background fetch that
     * started the app).
     */
    suspend fun signedInAccount(): PushAccount?
}

@Singleton
class StoredPushSession @Inject constructor(
    private val sessionStore: SessionStore,
    private val serverStore: ServerStore,
) : PushSessionSource {
    override val accountKey: Flow<String?> =
        combine(serverStore.server, sessionStore.session) { server, session ->
            if (server != null && session != null) accountKey(server, session.user.id) else null
        }.distinctUntilChanged()

    override suspend fun signedInAccount(): PushAccount? {
        val server = serverStore.server.value ?: serverStore.load() ?: return null
        val session = sessionStore.load() ?: return null
        return PushAccount(server, accountKey(server, session.user.id))
    }

    private fun accountKey(server: HttpUrl, userId: String) = "$server $userId"
}
