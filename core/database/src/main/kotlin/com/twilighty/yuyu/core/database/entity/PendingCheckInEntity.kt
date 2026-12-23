package com.twilighty.yuyu.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A check-in recorded offline, waiting for `POST …/check-in/sync`. One per
 * person, or per person and [day] for per-day events. Queued check-ins are
 * never dropped by a failed sync: they stay until the server settles them.
 */
@Entity(
    tableName = "pending_check_ins",
    indices = [Index(value = ["eventId", "rsvpId", "day"], unique = true), Index(value = ["clientMutationId"])],
)
data class PendingCheckInEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val orgSlug: String,
    val eventId: String,
    val rsvpId: String,
    /** ISO-8601 UTC time the guest was admitted at the door. */
    val checkedInAt: String,
    val force: Boolean,
    val createdAt: Long,
    /** Idempotency key sent with the sync so a retried upload never double-counts. */
    val clientMutationId: String,
    val attempts: Int = 0,
    /** Last server error for this row (from `failed[]`), shown to the organiser. */
    val lastError: String? = null,
    /** Per-day events (contract 1.1.0): the event day (`YYYY-MM-DD`); "" for whole-event check-in. */
    @ColumnInfo(defaultValue = "") val day: String = "",
    /** User id of the account that queued it; "" for rows queued before this was recorded. */
    @ColumnInfo(defaultValue = "") val ownerUserId: String = "",
)
