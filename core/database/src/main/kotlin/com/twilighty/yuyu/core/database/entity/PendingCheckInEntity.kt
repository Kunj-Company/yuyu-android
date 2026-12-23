package com.twilighty.yuyu.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A check-in recorded offline, waiting for `POST …/check-in/sync`. One per
 * person, or per person and [day] for per-day events. Queued check-ins are
 * never dropped by a failed sync or a change of account: they stay until the
 * server settles them, or until someone explicitly discards them.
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
    /**
     * User id of the account that queued it. Only that account ever sends it.
     * Rows saved before owners were recorded carry [OWNER_PRE_UPGRADE] until the
     * app learns whose they are, or [OWNER_UNKNOWN] when it can't tell.
     */
    @ColumnInfo(defaultValue = "") val ownerUserId: String = "",
    /** How to name that account to the person holding the phone (its email). */
    @ColumnInfo(defaultValue = "") val ownerLabel: String = "",
) {
    companion object {
        /** Set by the 3 → 4 migration on rows queued before owners were recorded. */
        const val OWNER_PRE_UPGRADE = "legacy:pre-upgrade"

        /** The account that queued it can't be known: kept, never sent, until someone decides. */
        const val OWNER_UNKNOWN = "legacy:unknown"
    }
}
