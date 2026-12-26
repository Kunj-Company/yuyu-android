package com.twilighty.yuyu.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.twilighty.yuyu.core.data.push.PushRegistrar
import com.twilighty.yuyu.core.data.push.PushSessionSource
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Receives FCM token renewals and the notifications that arrive while the app
 * is open. (While it is closed, Android shows the notification itself from the
 * message's title and body, with its tag; tapping it starts [com.twilighty.yuyu.MainActivity]
 * with the payload's `url` and `kind`, see [PushLinks].) Tokens are never logged.
 */
@AndroidEntryPoint
class YuyuMessagingService : FirebaseMessagingService() {
    @Inject
    lateinit var registrar: PushRegistrar

    @Inject
    lateinit var session: PushSessionSource

    @Inject
    lateinit var notifier: PushNotifier

    override fun onNewToken(token: String) {
        if (!FirebasePush.isInitialized) return
        registrar.onNewToken(token)
    }

    /** Runs on a background thread, which may block briefly. */
    override fun onMessageReceived(message: RemoteMessage) {
        if (!FirebasePush.isInitialized) return
        val data = message.data
        val title = message.notification?.title ?: data["title"]
        if (title.isNullOrBlank()) return
        // Only for the account signed in now: a late message for someone who signed out is dropped.
        val server = runBlocking { withTimeoutOrNull(SESSION_TIMEOUT_MILLIS) { session.signedInServer() } } ?: return
        notifier.show(
            IncomingPush(
                title = title,
                body = message.notification?.body ?: data["body"],
                path = data[PushLinks.EXTRA_URL],
                kind = data[PushLinks.EXTRA_KIND],
                tag = data["tag"] ?: message.notification?.tag,
                origin = PushLinks.origin(server),
            ),
        )
    }

    private companion object {
        const val SESSION_TIMEOUT_MILLIS = 3_000L
    }
}
