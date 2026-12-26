package com.twilighty.yuyu.feature.auth.notifications

import com.twilighty.yuyu.core.network.model.PushDeviceDto
import com.twilighty.yuyu.core.network.model.PushPlatform
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** "Firefox on Linux", or what kind of device it is when the server has no description. */
internal fun deviceTitle(device: PushDeviceDto): String = device.label?.trim()?.ifEmpty { null } ?: when (device.platform) {
    PushPlatform.WEB -> "A browser"
    PushPlatform.ANDROID -> "An Android phone"
    PushPlatform.IOS -> "An iPhone or iPad"
    else -> "A device"
}

/** "Added 20 Dec 2026 · Last notification 24 Dec 2026" (dates in the phone's time zone). */
internal fun deviceDetails(device: PushDeviceDto, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    val added = formatDate(device.createdAt, zone, locale)?.let { "Added $it" }
    val last = device.lastSuccessAt?.let { formatDate(it, zone, locale) }?.let { "Last notification $it" } ?: "No notifications yet"
    return listOfNotNull(added, last).joinToString(" · ")
}

private fun formatDate(iso: String, zone: ZoneId, locale: Locale): String? = runCatching {
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(Instant.parse(iso).atZone(zone))
}.getOrNull()
