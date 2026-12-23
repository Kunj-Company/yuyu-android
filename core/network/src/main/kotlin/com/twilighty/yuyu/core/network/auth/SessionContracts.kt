package com.twilighty.yuyu.core.network.auth

import com.twilighty.yuyu.core.network.model.SessionDto
import okhttp3.HttpUrl

/** The Yuyu server the user picked at runtime (implemented in `:core:data`). */
interface ServerUrlProvider {
    /** Normalised base URL ending in `/`, or null before setup. Must be fast (in-memory). */
    fun currentServer(): HttpUrl?
}

/**
 * Token access for the network layer (implemented in `:core:data` by the
 * encrypted session store). Reads must be fast and non-blocking (in-memory).
 */
interface SessionTokenStore {
    fun accessToken(): String?
    fun refreshToken(): String?

    /**
     * Persist a rotated session from `/auth/refresh` that replaced [previousRefreshToken],
     * on disk first, before anything uses it (the old refresh token is spent: the
     * server revokes the whole session if it is ever sent again). Returns false and
     * stores nothing when the stored session is no longer the one that was refreshed
     * (the user signed out or in meanwhile).
     */
    suspend fun onRefreshed(previousRefreshToken: String, session: SessionDto): Boolean

    /**
     * [rejectedRefreshToken] was refused (or there was none): clear the session if it
     * is still the stored one, and broadcast sign-out once, with a reason.
     */
    suspend fun onSessionInvalid(rejectedRefreshToken: String?)

    /**
     * A refresh with [spentRefreshToken] reached the server but its answer was lost, so
     * the token may already be exchanged and must never be sent again: sign out locally,
     * like [onSessionInvalid], with its own reason.
     */
    suspend fun onRefreshLost(spentRefreshToken: String) = onSessionInvalid(spentRefreshToken)
}
