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
import com.twilighty.yuyu.core.data.push.PulledNotificationPresenter
import com.twilighty.yuyu.core.data.repository.PushRepository
import com.twilighty.yuyu.core.data.session.LocalDataCleaner
import com.twilighty.yuyu.core.network.model.PushCategory
import com.twilighty.yuyu.core.network.model.PushMessageDto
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
import okhttp3.HttpUrl

/** One notification to post, from a message pulled from the server. */
data class IncomingPush(
    val title: String,
    val body: String?,
    /** The message's `url`: a path on [origin]'s server. */
    val path: String?,
    val kind: String?,
    /** The message's category ([PushCategory]): its channel. */
    val category: String? = null,
    /** A repeat with the same tag replaces the earlier notification. */
    val tag: String?,
    /** The signed-in server the message was fetched from ([PushLinks.origin]). */
    val origin: String,
)

/**
 * Posts the notifications pulled from the server ([PulledNotificationPresenter])
 * and keeps the channels named in the server's words.
 */
@Singleton
class PushNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: PushRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) : PulledNotificationPresenter {
    @Volatile
    private var started = false

    /** Call once at app start. */
    fun start() {
        if (started) return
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

    override fun show(message: PushMessageDto, server: HttpUrl): Boolean = show(
        IncomingPush(
            title = message.title,
            body = message.body,
            path = message.url,
            kind = message.kind,
            category = message.category,
            tag = message.tag,
            origin = PushLinks.origin(server),
        ),
    )

    /** Posts [push]; false when Android won't show it (notifications off for the app). */
    fun show(push: IncomingPush): Boolean {
        if (!canNotify()) return false
        val channel = PushChannels.channelFor(push.category, push.kind)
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
        return try {
            // The tag identifies the notification (id 0): a repeat with the same tag replaces it.
            NotificationManagerCompat.from(context).notify(tag, NOTIFICATION_ID, builder.build())
            true
        } catch (e: SecurityException) {
            // Permission revoked between the check and the post.
            false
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

    /** Removes the notifications on show (sign-out): they belong to the account that signed out. */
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
