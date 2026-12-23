package com.twilighty.yuyu.core.data.util

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Server rules the offline desk has to apply on its own, ported from
 * `lib/passPaths.ts`, `lib/checkInDays.ts` and `lib/offline-checkin.client.ts`
 * (docs/MOBILE_API.md "Roster token hashes" and "Per-day check-in").
 */
object OfflineCheckInRules {
    private val SCAN_CODE = Regex("^yyp_[A-Za-z0-9_-]{26,40}$")
    private val HEX_SHA256 = Regex("^[0-9a-f]{64}$")
    private val DAY = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /** Server default when a roster carries no `checkInDayStartMinute` (04:00). */
    const val DEFAULT_DAY_START_MINUTE = 240
    private const val MAX_DAY_START_MINUTE = 720

    /** An event-group pass QR (`isScanCodeShape`): only these are matched against pass hashes. */
    fun isScanCodeShape(value: String): Boolean = SCAN_CODE.matches(value)

    /** A server-sent hash is used only when it is exactly lowercase hex SHA-256; anything else is ignored. */
    fun isSha256Hex(value: String?): Boolean = value != null && HEX_SHA256.matches(value)

    fun isDay(value: String?): Boolean = value != null && DAY.matches(value)

    /**
     * The operating day [instant] falls on in [timeZone]: its local date, or the
     * day before when it is earlier than [dayStartMinute] past midnight
     * (`operatingDayOf`). Null for an unknown zone.
     */
    fun operatingDay(instant: Instant, timeZone: String, dayStartMinute: Int?): String? {
        val zone = try {
            ZoneId.of(timeZone)
        } catch (e: DateTimeException) {
            return null
        }
        val local = ZonedDateTime.ofInstant(instant, zone)
        val minutes = local.hour * 60 + local.minute
        val start = (dayStartMinute ?: DEFAULT_DAY_START_MINUTE).coerceIn(0, MAX_DAY_START_MINUTE)
        val date = if (minutes < start) local.toLocalDate().minusDays(1) else local.toLocalDate()
        return date.toString()
    }

    /**
     * The event day a scan at [now] counts for, clamped to [days] like the
     * server's `currentCheckInDay` (before the first day → day 1; after the
     * last → the last day). Null when the roster has no per-day check-in.
     */
    fun checkInDay(days: List<String>, timeZone: String?, dayStartMinute: Int?, now: Instant): String? {
        if (days.isEmpty() || timeZone == null) return null
        val today = operatingDay(now, timeZone, dayStartMinute) ?: return null
        if (today <= days.first()) return days.first()
        return days.firstOrNull { it == today } ?: days.last()
    }
}
