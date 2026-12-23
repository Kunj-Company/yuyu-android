package com.twilighty.yuyu.core.data

import androidx.work.ListenableWorker
import com.twilighty.yuyu.core.common.result.AppError
import com.twilighty.yuyu.core.data.sync.checkInSyncOutcome
import com.twilighty.yuyu.core.data.util.OfflineCheckInRules
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The server's day and pass rules (lib/checkInDays.ts, lib/passPaths.ts) as the offline desk applies them. */
class OfflineCheckInRulesTest {
    private fun day(instant: String, zone: String = "Europe/London", start: Int? = 240) =
        OfflineCheckInRules.operatingDay(Instant.parse(instant), zone, start)

    @Test
    fun operatingDayFollowsTheLocalClockAcrossDaylightSavingChanges() {
        // 28 March 2027: London moves from GMT to BST at 01:00 UTC.
        assertEquals("2027-03-27", day("2027-03-28T02:59:00Z")) // 03:59 BST, before the 04:00 day start
        assertEquals("2027-03-28", day("2027-03-28T03:00:00Z")) // 04:00 BST
        // 31 October 2027: back to GMT at 01:00 UTC.
        assertEquals("2027-10-30", day("2027-10-31T03:59:00Z")) // 03:59 GMT
        assertEquals("2027-10-31", day("2027-10-31T04:00:00Z")) // 04:00 GMT
    }

    @Test
    fun dayStartIsClampedAndDefaultsLikeTheServer() {
        assertEquals("2027-03-27", day("2027-03-28T02:59:00Z", start = null)) // default 240
        assertEquals("2027-03-28", day("2027-03-28T00:30:00Z", zone = "UTC", start = -5)) // clamped to 0
        assertEquals("2027-03-27", day("2027-03-28T11:59:00Z", zone = "UTC", start = 5_000)) // clamped to 720
        assertEquals("2027-03-28", day("2027-03-28T12:00:00Z", zone = "UTC", start = 5_000))
    }

    @Test
    fun anUnknownZoneGivesNoDay() {
        assertNull(day("2027-03-28T12:00:00Z", zone = "Mars/Olympus_Mons"))
        assertNull(OfflineCheckInRules.checkInDay(listOf("2027-03-28"), "Mars/Olympus_Mons", 240, Instant.parse("2027-03-28T12:00:00Z")))
        assertNull(OfflineCheckInRules.checkInDay(emptyList(), "UTC", 240, Instant.parse("2027-03-28T12:00:00Z")))
        assertNull(OfflineCheckInRules.checkInDay(listOf("2027-03-28"), null, 240, Instant.parse("2027-03-28T12:00:00Z")))
    }

    @Test
    fun checkInDayIsClampedToTheEventsDays() {
        val days = listOf("2027-03-06", "2027-03-07", "2027-03-09")
        fun at(instant: String) = OfflineCheckInRules.checkInDay(days, "UTC", 0, Instant.parse(instant))
        assertEquals("2027-03-06", at("2027-03-01T12:00:00Z")) // before day 1
        assertEquals("2027-03-07", at("2027-03-07T12:00:00Z"))
        assertEquals("2027-03-09", at("2027-03-08T12:00:00Z")) // a date between event days: the last day, as on the server
        assertEquals("2027-03-09", at("2027-04-01T12:00:00Z")) // after the last day
    }

    @Test
    fun shapesMatchTheServer() {
        assertTrue(OfflineCheckInRules.isScanCodeShape("yyp_" + "a".repeat(26)))
        assertFalse(OfflineCheckInRules.isScanCodeShape("yyp_" + "a".repeat(25)))
        assertFalse(OfflineCheckInRules.isScanCodeShape("yyp_" + "a".repeat(41)))
        assertFalse(OfflineCheckInRules.isScanCodeShape("YYP_" + "a".repeat(30)))
        assertTrue(OfflineCheckInRules.isSha256Hex("a".repeat(64)))
        assertFalse(OfflineCheckInRules.isSha256Hex("A".repeat(64)))
        assertFalse(OfflineCheckInRules.isSha256Hex(null))
    }

    @Test
    fun backgroundSyncOutcomeKeepsRetryingOnlyWhenItCanHelp() {
        assertEquals(ListenableWorker.Result.retry(), checkInSyncOutcome(AppError.Network()))
        assertEquals(ListenableWorker.Result.retry(), checkInSyncOutcome(AppError.Server()))
        // A retry after Retry-After is already scheduled.
        assertEquals(ListenableWorker.Result.success(), checkInSyncOutcome(AppError.RateLimited(retryAfterSeconds = 60)))
        assertEquals(ListenableWorker.Result.failure(), checkInSyncOutcome(AppError.Unauthenticated()))
        assertEquals(ListenableWorker.Result.failure(), checkInSyncOutcome(AppError.Forbidden()))
    }
}
