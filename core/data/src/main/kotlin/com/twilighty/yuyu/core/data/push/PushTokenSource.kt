package com.twilighty.yuyu.core.data.push

/**
 * This phone's push token. `:app` implements it with Firebase Cloud Messaging;
 * builds made without Firebase settings report [isAvailable] false and never
 * register. Tokens are bearer values: never log or persist them.
 */
interface PushTokenSource {
    /** False when this build can't receive notifications (no Firebase settings). */
    val isAvailable: Boolean

    /** The current registration token, or null when it can't be had right now. */
    suspend fun token(): String?

    /**
     * Forgets this phone's token and stops its automatic renewal (sign-out), so
     * the next account to sign in registers a fresh one.
     */
    suspend fun deleteToken()
}
