package com.twilighty.yuyu.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.twilighty.yuyu.core.network.model.PushCategory
import com.twilighty.yuyu.core.network.model.PushCategoryDto

/**
 * One notification channel per notification category, so people can also
 * tune each kind in Android's settings. Channel ids are the category keys
 * themselves; a category this version doesn't know goes to [OTHER].
 */
object PushChannels {
    /** Notifications whose category and kind this version doesn't know. */
    const val OTHER = "other"

    /**
     * The server's wording ([PushCategoryDto]) as of contract 1.10.0, used until
     * `GET me/push-devices` has been loaded once.
     */
    val DEFAULT_CATEGORIES: List<PushCategoryDto> = listOf(
        PushCategoryDto(
            PushCategory.ESSENTIAL,
            "Your registrations",
            "Approved or off the waitlist, an event cancelled or moved, a session you starred moved or running late.",
        ),
        PushCategoryDto(
            PushCategory.EVENT_MESSAGES,
            "Messages from organisers",
            "Short messages the organisers of your events send to their guests.",
        ),
        PushCategoryDto(
            PushCategory.ORG_ANNOUNCEMENTS,
            "Organisations you follow",
            "A new event from an organisation you follow, when its organisers announce it.",
        ),
        PushCategoryDto(
            PushCategory.ORGANISER,
            "For organisers",
            "New sign-ups waiting for your approval, at most once an hour per event.",
        ),
    )

    private val KNOWN = setOf(PushCategory.ESSENTIAL, PushCategory.EVENT_MESSAGES, PushCategory.ORG_ANNOUNCEMENTS, PushCategory.ORGANISER)

    private const val OTHER_NAME = "Other notifications"
    private const val OTHER_DESCRIPTION = "Notifications from your Yuyu server that aren't in a category above."

    /** The category a notification's `kind` belongs to (docs/PUSH_NOTIFICATIONS.md "What is pushed"). */
    fun categoryFor(kind: String?): String? = when (kind) {
        "registration-approved", "event-cancelled", "event-moved", "session-moved" -> PushCategory.ESSENTIAL
        "event-message" -> PushCategory.EVENT_MESSAGES
        "follower-new-event" -> PushCategory.ORG_ANNOUNCEMENTS
        "approval-digest" -> PushCategory.ORGANISER
        else -> null
    }

    /** The channel to post a notification of [kind] in. */
    fun channelFor(kind: String?): String = categoryFor(kind) ?: OTHER

    /** The channel for a message: the server's [category] when this version knows it, else by [kind]. */
    fun channelFor(category: String?, kind: String?): String = category?.takeIf { it in KNOWN } ?: channelFor(kind)

    /** `essential` interrupts (heads-up); the rest arrive quietly in the shade with a sound. */
    fun importanceFor(channelId: String): Int =
        if (channelId == PushCategory.ESSENTIAL) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT

    /**
     * Creates the channels, or renames them to the server's [categories] wording.
     * Android keeps the importance a person chose; only the name and description change.
     */
    fun ensure(context: Context, categories: List<PushCategoryDto> = DEFAULT_CATEGORIES) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // Only the known categories get a channel; one a newer server adds goes to OTHER.
        val known = categories.filter { it.key in KNOWN }.distinctBy { it.key }
        val channels = known.map { category ->
            val fallback = DEFAULT_CATEGORIES.first { it.key == category.key }
            NotificationChannel(category.key, category.label.ifBlank { fallback.label }, importanceFor(category.key)).apply {
                description = category.description.ifBlank { fallback.description }
            }
        } + NotificationChannel(OTHER, OTHER_NAME, importanceFor(OTHER)).apply { description = OTHER_DESCRIPTION }
        runCatching { manager.createNotificationChannels(channels) }
    }
}
