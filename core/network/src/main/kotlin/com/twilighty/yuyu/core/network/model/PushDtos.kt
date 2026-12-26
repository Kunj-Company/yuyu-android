package com.twilighty.yuyu.core.network.model

import kotlinx.serialization.Serializable

/*
 * Push notifications in the app (contract 1.10.0, docs/MOBILE_API.md
 * "GET /me/push-devices"). Older servers answer 404: check
 * [com.twilighty.yuyu.core.network.capability.MobileFeature.PUSH_DEVICES]
 * first, then register only when [PushAvailabilityDto.android] is true (the
 * server answers CONFLICT otherwise). A registered phone lasts as long as this
 * app session: register again after every sign-in and whenever FCM hands the
 * app a new token. Notifications carry `data.url` (a path on this server to
 * open), `kind` and `tag`; never a token.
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
 * `POST /me/push-devices`. [token] is the FCM registration token, a bearer
 * value: never log it. [deviceName] (at most 120 characters) defaults to the
 * session's device name.
 */
@Serializable
data class RegisterPushDeviceRequest(
    val token: String,
    val platform: String = MOBILE_PLATFORM,
    val deviceName: String? = null,
) {
    override fun toString(): String = "RegisterPushDeviceRequest(platform=$platform, deviceName=$deviceName)"
}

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
