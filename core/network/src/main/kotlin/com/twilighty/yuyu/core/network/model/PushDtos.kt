package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

/*
 * Notifications in the app. Push devices arrived in contract 1.10.0
 * (docs/MOBILE_API.md "GET /me/push-devices"); the Android app pulls its
 * notifications (PROVISIONAL contract 1.11.0, see [PushMessageDto]) instead of
 * receiving them through a push service. Older servers answer 404: check
 * [com.twilighty.yuyu.core.network.capability.MobileFeature.PULL_NOTIFICATIONS]
 * first, then register only when [PushAvailabilityDto.android] is true (the
 * server answers CONFLICT otherwise). A registered phone is bound to this app
 * session, one per session: register again after every sign-in (the server
 * returns the same device for the same session).
 */

/** `GET /me/push-devices`. */
@Serializable
data class PushDevicesDto(
    val available: PushAvailabilityDto = PushAvailabilityDto(),
    /** Every category, with the server's wording to show. */
    val categories: List<PushCategoryDto> = emptyList(),
    /** The account's browsers and phones; never an endpoint or token. */
    val devices: List<PushDeviceDto> = emptyList(),
)

/** Which app channels this server has turned on. */
@Serializable
data class PushAvailabilityDto(
    val android: Boolean = false,
    val ios: Boolean = false,
)

@Serializable
data class PushCategoryDto(
    /** See [PushCategory]. */
    val key: String,
    val label: String,
    val description: String = "",
)

@Serializable
data class PushDeviceDto(
    val id: String,
    /** See [PushPlatform]. */
    val platform: String,
    /** Such as "Firefox on Android" or "Pixel 8 (Android app)". */
    val label: String? = null,
    val createdAt: String,
    val lastSuccessAt: String? = null,
    /** Categories this device turned off; see [PushCategory]. */
    val mutedCategories: List<String> = emptyList(),
    /** Registered by the app session making the request. */
    val thisApp: Boolean = false,
)

/** `POST /me/push-devices` and `PATCH /me/push-devices/:deviceId`. */
@Serializable
data class PushDeviceResultDto(val device: PushDeviceDto)

/**
 * `POST /me/push-devices` for a pull device (provisional 1.11.0): no token,
 * the device is bound to the calling session. [deviceName] (at most 120
 * characters) defaults to the session's device name.
 */
@Serializable
data class RegisterPushDeviceRequest(
    val platform: String = MOBILE_PLATFORM,
    val deviceName: String? = null,
)

/**
 * One queued notification for a pull device
 * (`GET /me/push-devices/:deviceId/messages`, PROVISIONAL contract 1.11.0).
 * The server has already applied the device's muted categories and dropped
 * what belongs to an ended session. Delivery is at least once: a message comes
 * back on every fetch until it is acknowledged or [expiresAt] passes, so show
 * each [id] once.
 */
@Serializable
data class PushMessageDto(
    val id: String,
    /** What it is about, such as `registration-approved` (server `lib/push/kinds.ts`). */
    val kind: String = "",
    /** See [PushCategory]: the notification channel. */
    val category: String = "",
    val title: String,
    val body: String = "",
    /** Where tapping it goes: a path on this server. */
    val url: String? = null,
    /** A repeat with the same tag replaces the earlier notification. */
    val tag: String? = null,
    val createdAt: String? = null,
    /** ISO-8601 instant; past it the message is stale and is not shown. */
    val expiresAt: String? = null,
)

/** `GET /me/push-devices/:deviceId/messages`: oldest first, at most about 50. */
@Serializable
data class PushMessagesDto(val messages: List<PushMessageDto> = emptyList())

/** `POST /me/push-devices/:deviceId/messages/ack`: `data` is null. */
@Serializable
data class AckPushMessagesRequest(val ids: List<String>)

/** `PATCH /me/push-devices/:deviceId`: replaces the categories the device turned off. */
@Serializable
data class UpdatePushCategoriesRequest(val mutedCategories: List<String>)

/** Push category keys. Strings, so a new category never crashes parsing. */
object PushCategory {
    const val ESSENTIAL = "essential"
    const val EVENT_MESSAGES = "event_messages"
    const val ORG_ANNOUNCEMENTS = "org_announcements"
    const val ORGANISER = "organiser"
}

/** [PushDeviceDto.platform] values. */
object PushPlatform {
    const val WEB = "web"
    const val ANDROID = "android"
    const val IOS = "ios"
}
