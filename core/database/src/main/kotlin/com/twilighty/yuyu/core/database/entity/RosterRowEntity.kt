package com.twilighty.yuyu.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

/**
 * One guest of an offline check-in roster (`GET …/check-in/roster`), per event.
 * No ticket token or pass QR is stored: [ticketTokenSha256] and
 * [passScanCodeSha256] (lowercase hex SHA-256, contract 1.4.0) let a scanned
 * code be matched offline without keeping a bearer secret on disk.
 * Detail lists are JSON arrays of `{label,value}`.
 */
@Entity(
    tableName = "roster_rows",
    primaryKeys = ["eventId", "rsvpId"],
    indices = [
        Index(value = ["eventId", "ticketTokenSha256"]),
        Index(value = ["eventId", "passScanCodeSha256"]),
        Index(value = ["eventId", "displayName"]),
    ],
)
data class RosterRowEntity(
    val eventId: String,
    val rsvpId: String,
    val orgSlug: String,
    val displayName: String,
    val email: String?,
    val status: String,
    /** Per-day events: the check-in on the roster's day; [dayCheckInsJson] has every day. */
    val checkedInAt: String?,
    val registeredAt: String,
    val isGuest: Boolean,
    val ticketTokenSha256: String?,
    val checkInDetailsJson: String,
    val registrationDetailsJson: String,
    /** Server `generatedAt` of the roster download this row came from. */
    val generatedAt: String,
    /** Event-group pass QR, SHA-256 (lowercase hex); null for ordinary registrations. */
    @ColumnInfo(defaultValue = "NULL") val passScanCodeSha256: String? = null,
    /** Per-day check-in (contract 1.1.0): JSON `{ "YYYY-MM-DD": "<time>" }`; null otherwise. */
    @ColumnInfo(defaultValue = "NULL") val dayCheckInsJson: String? = null,
)
