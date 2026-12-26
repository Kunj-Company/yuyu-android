package com.twilighty.yuyu.push

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.twilighty.yuyu.MainActivity
import com.twilighty.yuyu.R
import com.twilighty.yuyu.core.common.dispatchers.ApplicationScope
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.network.model.PushCategory
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One incoming push notification, as the server sent it. */
data class IncomingPush(
    val title: String,
    val body: String?,
    /** `data.url`: a path on [origin]'s server. */
    val path: String?,
    val kind: String?,
    /** `data.tag`: a repeat with the same tag replaces the earlier notification. */
    val tag: String?,
    /** The signed-in server the notification arrived for ([PushLinks.origin]). */
    val origin: String,
)

/**
 * Shows push notifications that arrive while the app is open (Android shows
 * the others itself, with the same tag, so a repeat replaces either) and keeps
 * the channels named in the server's words.
 */
@Singleton
class PushNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: PushRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    @Volatile
    private var started = false

    /** Call once at app start, after [FirebasePush.initialize]. */
    fun start() {
        if (started || !FirebasePush.isInitialized) return
        started = true
        PushChannels.ensure(context)
        scope.launch {
            repository.categories.collect { if (it.isNotEmpty()) PushChannels.ensure(context, it) }
        }
    }

    fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun show(push: IncomingPush) {
        if (!canNotify()) return
        val channel = PushChannels.channelFor(push.kind)
        PushChannels.ensure(context, repository.categories.value.ifEmpty { PushChannels.DEFAULT_CATEGORIES })
        val tag = push.tag?.takeIf { it.isNotBlank() }?.take(MAX_TAG) ?: "yuyu-${SystemClock.uptimeMillis()}"
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(push.title)
            .setAutoCancel(true)
            .setPriority(
                if (channel == PushCategory.ESSENTIAL) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setContentIntent(contentIntent(push, tag))
        if (!push.body.isNullOrBlank()) {
            builder.setContentText(push.body).setStyle(NotificationCompat.BigTextStyle().bigText(push.body))
        }
        try {
            // Id 0 with the tag, as FCM uses for the notifications Android shows itself.
            NotificationManagerCompat.from(context).notify(tag, NOTIFICATION_ID, builder.build())
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post: nothing to do.
        }
    }

    private fun contentIntent(push: IncomingPush, tag: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(PushLinks.ACTION_OPEN)
            .setPackage(context.packageName)
            .putExtra(PushLinks.EXTRA_ORIGIN, push.origin)
            .apply {
                push.path?.let { putExtra(PushLinks.EXTRA_URL, it) }
                push.kind?.let { putExtra(PushLinks.EXTRA_KIND, it) }
            }
        return PendingIntent.getActivity(
            context,
            tag.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Removes the push notifications on show (sign-out): they belong to the account that signed out. */
    fun cancelAll() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val pushChannels = PushChannels.DEFAULT_CATEGORIES.map { it.key }.toSet() + PushChannels.OTHER
        runCatching {
            manager.activeNotifications
                .filter { it.notification.channelId in pushChannels }
                .forEach { manager.cancel(it.tag, it.id) }
        }
    }

    private companion object {
        const val NOTIFICATION_ID = 0
        const val MAX_TAG = 200
    }
}

/** Sign-out (forced or not) clears the signed-out account's notifications. */
class PushNotificationsCleaner @Inject constructor(
    private val notifier: PushNotifier,
) : LocalDataCleaner {
    override suspend fun clear() = notifier.cancelAll()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PushNotificationsModule {
    @Binds
    @IntoSet
    abstract fun bindsPushNotificationsCleaner(impl: PushNotificationsCleaner): LocalDataCleaner
}
