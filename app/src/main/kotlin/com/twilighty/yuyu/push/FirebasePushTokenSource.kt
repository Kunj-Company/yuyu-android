package com.twilighty.yuyu.push

import com.google.android.gms.tasks.Task
import com.google.firebase.messaging.FirebaseMessaging
import com.twilighty.yuyu.core.data.push.PushTokenSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** [PushTokenSource] on Firebase Cloud Messaging. The token is never logged. */
@Singleton
class FirebasePushTokenSource @Inject constructor() : PushTokenSource {
    override val isAvailable: Boolean
        get() = FirebasePush.isInitialized

    override suspend fun token(): String? {
        if (!isAvailable) return null
        return try {
            val messaging = FirebaseMessaging.getInstance()
            // Keeps the token renewed (onNewToken) while this session is registered.
            messaging.isAutoInitEnabled = true
            withTimeoutOrNull(TIMEOUT_MILLIS) { messaging.token.awaitOrNull() }?.takeIf { it.isNotBlank() }
        } catch (e: RuntimeException) {
            null
        }
    }

    override suspend fun deleteToken() {
        if (!isAvailable) return
        try {
            val messaging = FirebaseMessaging.getInstance()
            messaging.isAutoInitEnabled = false
            withTimeoutOrNull(TIMEOUT_MILLIS) { messaging.deleteToken().awaitOrNull() }
        } catch (e: RuntimeException) {
            // Offline or Play services missing: the server already deleted the device with the session.
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
    }
}

/** The task's result, or null when it failed or was cancelled. */
private suspend fun <T> Task<T>.awaitOrNull(): T? = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        cont.resume(if (task.isSuccessful) task.result else null)
    }
}
