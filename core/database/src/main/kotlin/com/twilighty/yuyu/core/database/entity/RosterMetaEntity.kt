package com.twilighty.yuyu.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Roster-wide facts of one event's offline guest list: who downloaded it (so
 * another account signing in on this phone never sees or uses it), whether
 * pass QR codes can match, and what is needed to work out the check-in day
 * offline (contract 1.1.0). Rows in [RosterRowEntity] share its [eventId].
 */
@Entity(tableName = "roster_meta")
data class RosterMetaEntity(
    @PrimaryKey val eventId: String,
    val orgSlug: String,
    /** User id of the account that downloaded the roster. */
    val ownerUserId: String,
    val generatedAt: String,
    /** The event is in an event group: a pass-shaped code that matches no row must be checked online. */
    val isGrouped: Boolean,
    val dailyCheckIn: Boolean,
    /** JSON array of `{ date, number, label }`; null without per-day check-in. */
    val checkInDaysJson: String?,
    /** The day rows' `checkedInAt` describes. */
    val rosterDay: String?,
    val timezone: String?,
    val checkInDayStartMinute: Int?,
)
