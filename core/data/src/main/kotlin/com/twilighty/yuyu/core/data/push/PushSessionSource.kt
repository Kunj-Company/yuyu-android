package com.twilighty.yuyu.core.data.push

import com.twilighty.yuyu.core.data.server.ServerStore
import com.twilighty.yuyu.core.data.session.SessionStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import okhttp3.HttpUrl

/** The signed-in account as push registration and incoming notifications see it. */
interface PushSessionSource {
    /**
     * `<server> <userId>` while signed in, null while signed out. Changes on
     * every sign-in (signing out in between makes it null), not on a token refresh.
     */
    val accountKey: Flow<String?>

    /**
     * The server of the signed-in session, or null when signed out. Loads the
     * stored server and session first when this process hasn't yet (a token
     * renewal or a notification that started the app in the background).
     */
    suspend fun signedInServer(): HttpUrl?
}

@Singleton
class StoredPushSession @Inject constructor(
    private val sessionStore: SessionStore,
    private val serverStore: ServerStore,
) : PushSessionSource {
    override val accountKey: Flow<String?> =
        combine(serverStore.server, sessionStore.session) { server, session ->
            if (server != null && session != null) "$server ${session.user.id}" else null
        }.distinctUntilChanged()

    override suspend fun signedInServer(): HttpUrl? {
        val server = serverStore.server.value ?: serverStore.load() ?: return null
        return if (sessionStore.load() != null) server else null
    }
}
